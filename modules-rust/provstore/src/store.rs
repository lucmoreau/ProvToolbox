//! The store: recording a bean, in one transaction, and answering its outputs.

use crate::bean;
use crate::{install, relations};
use crate::error::{Error, Result};
use crate::line::{self, Hashed, SHA3_512};
use crate::pool::{Pool, Pooled};
use crate::value::Value;
use provstore_api::descriptor::{Catalogue, Composite, Simple, Template};
use provstore_api::TemplateInput;
use serde_json::{json, Map, Value as Json};
use std::collections::HashMap;
use std::sync::Arc;
use tokio_postgres::types::{FromSql, ToSql, Type};
use tokio_postgres::Row;

const IS_A: &str = "isA";
const ID: &str = "ID";
const ELEMENTS: &str = "__elements";
const CONSISTS_OF: &str = "consistsOf";
/// The unique index that a repeated submission key violates.
pub(crate) const SUBMISSION_KEY_INDEX: &str = "record_index_submission_key";
const SAVEPOINT: &str = "provstore_record";

/// Where the database is, and how many connections the store keeps to it.
#[derive(Debug, Clone)]
pub struct StoreConfig {
    pub postgres: tokio_postgres::Config,
    pub connections: usize,
    /// The principals that may read every record.
    pub readers: Vec<String>,
    /// The directories of the named queries, in the order they are looked in; none, and the store has no named queries.
    pub queries: Option<Vec<std::path::PathBuf>>,
}

impl StoreConfig {
    /// From a PostgreSQL connection string: `host=localhost port=5432 user=... dbname=...`, or a `postgresql://` URL.
    pub fn new(connection: &str) -> Result<StoreConfig> {
        let postgres = connection.parse().map_err(|e| Error::Invalid(format!("the connection string is not one: {e}")))?;
        Ok(StoreConfig { postgres, connections: 8, readers: Vec::new(), queries: None })
    }

    /// The principals that may read every record, whoever made it. None by default.
    pub fn readers<S: Into<String>>(mut self, readers: impl IntoIterator<Item = S>) -> StoreConfig {
        self.readers = readers.into_iter().map(Into::into).collect();
        self
    }

    /// The directories of the named queries (`.sql` files), in the order they are looked in.
    pub fn queries<P: Into<std::path::PathBuf>>(mut self, directories: impl IntoIterator<Item = P>) -> StoreConfig {
        self.queries = Some(directories.into_iter().map(Into::into).collect());
        self
    }

    pub fn connections(mut self, connections: usize) -> StoreConfig {
        self.connections = connections;
        self
    }
}

/// Who submits a record, and under which key, if any.
#[derive(Debug, Clone, PartialEq)]
pub struct Submission {
    pub principal: String,
    pub key: Option<String>,
}

impl Submission {
    /// A submission by a principal, without a key.
    pub fn by(principal: impl Into<String>) -> Submission {
        Submission { principal: principal.into(), key: None }
    }

    /// The same, under a key: a second submission under the key records nothing, and is answered as the first was.
    pub fn key(mut self, key: impl Into<String>) -> Submission {
        self.key = Some(key.into());
        self
    }
}

/// The answer to a submission.
#[derive(Debug, Clone, PartialEq)]
pub struct Recorded<T> {
    /// The bean of outputs: the record's identifier, and those the store allocated for its outputs.
    pub outputs: T,
    /// The record's identifier.
    pub id: i32,
    /// The SHA3-512 of the record, as stored with it.
    pub hash: Option<String>,
    /// True if the key had been used: nothing was recorded, and this is the first answer again.
    pub replayed: bool,
    /// True if, moreover, the values sent this time are not those of the record: the key is trusted, as in the Java store, and
    /// the first answer is given all the same; the store logs it.
    pub differs: bool,
}

pub(crate) struct Inner {
    pub(crate) catalogue: Catalogue,
    /// A template's table to its fully qualified name.
    pub(crate) by_table: HashMap<String, String>,
    pub(crate) readers: std::collections::HashSet<String>,
    pub(crate) queries: Option<Vec<std::path::PathBuf>>,
    /// The text that is run for a named query, by its text with its places open.
    pub(crate) named: std::sync::Mutex<HashMap<String, String>>,
    pub(crate) pool: Arc<Pool>,
}

/// What [`Store::audit`] answers.
#[derive(Debug, Clone, PartialEq)]
pub struct Audit {
    /// The hash kept in `record_index` when the record was made.
    pub kept: Option<String>,
    /// The hash of the record as its table holds it now.
    pub computed: String,
}

impl Audit {
    pub fn intact(&self) -> bool {
        self.kept.as_deref() == Some(self.computed.as_str())
    }
}

/// A provenance store, for one catalogue, on one database. Cheap to clone; to be shared.
#[derive(Clone)]
pub struct Store {
    pub(crate) inner: Arc<Inner>,
}

/// Several submissions in one transaction: all are recorded when it is committed, none if it is dropped before.
pub struct Transaction {
    inner: Arc<Inner>,
    connection: Pooled,
}

/// A `timestamptz` as PostgreSQL sends it: microseconds since 2000-01-01T00:00:00Z.
struct Micros(i64);

impl<'a> FromSql<'a> for Micros {
    fn from_sql(_: &Type, raw: &'a [u8]) -> std::result::Result<Micros, Box<dyn std::error::Error + Sync + Send>> {
        Ok(Micros(i64::from_be_bytes(raw.try_into()?)))
    }
    fn accepts(ty: &Type) -> bool {
        *ty == Type::TIMESTAMPTZ
    }
}

/// From 1970 to 2000, in microseconds.
const EPOCH_2000: i64 = 946_684_800_000_000;

fn identifier(what: &str, name: &str) -> Result<()> {
    let ok = !name.is_empty() && name.len() <= 63 && name.chars().all(|c| c.is_ascii_alphanumeric() || c == '_') && !name.starts_with(|c: char| c.is_ascii_digit());
    if ok {
        Ok(())
    } else {
        Err(Error::Catalogue(format!("{what} {name:?} of the descriptor is not a name this store puts in a statement")))
    }
}

fn type_name(variable: &str, name: &str) -> Result<()> {
    if !name.is_empty() && name.chars().all(|c| c.is_ascii_alphanumeric() || c == '_' || c == ' ') {
        Ok(())
    } else {
        Err(Error::Catalogue(format!("the type {name:?} of {variable} in the descriptor is not a name this store puts in a statement")))
    }
}

impl Store {
    /// Opens the store on a database in which the catalogue's SQL is installed, and checks that the insert functions there are those
    /// that the descriptor describes: a store never writes with another catalogue's idea of the tables.
    pub async fn connect(config: StoreConfig, catalogue: Catalogue) -> Result<Store> {
        let mut by_table = HashMap::new();
        for (name, template) in &catalogue.templates {
            identifier("the template name", template.name())?;
            by_table.insert(template.name().to_string(), name.clone());
            match template {
                Template::Simple(s) => {
                    for v in &s.variables {
                        identifier("the column", &v.sql)?;
                        type_name(&v.name, &v.sql_type)?;
                    }
                    relations::check(name, s)?;
                }
                Template::Composite(c) => identifier("the linker table", &c.linker)?,
            }
        }
        let inner = Arc::new(Inner { catalogue, by_table, readers: config.readers.into_iter().collect(), queries: config.queries, named: Default::default(), pool: Pool::new(config.postgres, config.connections) });
        let mut connection = inner.pool.get().await?;
        install::verify(&mut connection, &inner.catalogue).await?;
        drop(connection);
        Ok(Store { inner })
    }

    /// Installs a catalogue in a database: the tables of PROV relations, the catalogue's SQL script (the one that the template
    /// compiler wrote with the descriptor; a generated crate has it as `catalogue::SQL`), and the indexes of the unique variables.
    /// Then what the Java service installs when it starts: the functions, tables and indexes of traversals.
    /// All of it or nothing; installing again changes no data. To be done by the keeper of the database, before
    /// [`Store::connect`], which only checks. On a database where the catalogue's script was already run by hand, an empty
    /// script installs the rest.
    pub async fn install(config: &StoreConfig, catalogue: &Catalogue, catalogue_sql: &str) -> Result<()> {
        for template in catalogue.templates.values() {
            identifier("the template name", template.name())?;
            if let Template::Simple(s) = template {
                for v in &s.variables {
                    identifier("the column", &v.sql)?;
                }
            }
        }
        let pool = Pool::new(config.postgres.clone(), 1);
        let mut connection = pool.get().await?;
        let installed = install::install(&mut connection, catalogue, catalogue_sql).await;
        connection.discard = true;
        installed
    }

    /// The hash that the store keeps for a record, and the hash of the record as its table holds it now: equal, unless the
    /// Asks the database a question that needs no table: an error if it cannot be reached.
    pub async fn ping(&self) -> Result<()> {
        self.inner.pool.get().await?.query("SELECT 1", &[]).await.map(|_| ())
    }

    /// record was changed behind the store. For the keeper of the store: no principal is asked. None if there is no such record.
    pub async fn audit(&self, template: &str, id: i32) -> Result<Option<Audit>> {
        let inner = &self.inner;
        let mut connection = inner.pool.get().await?;
        let (table, hashed) = match inner.catalogue.templates.get(template).ok_or_else(|| Error::UnknownTemplate(format!("no template {template} in this catalogue")))? {
            Template::Simple(simple) => match inner.read_simple(&mut connection, simple, id).await? {
                Some(values) => (&simple.name, line::hash_simple(id, &line::line(template, simple, &values).map_err(unsupported)?)),
                None => return Ok(None),
            },
            Template::Composite(composite) => {
                let element = inner.catalogue.elements_of(composite);
                let read = inner.read_elements(&mut connection, composite, element, id).await?;
                let lines = read.iter().map(|(_, values)| line::line(&composite.consists_of, element, values)).collect::<std::result::Result<Vec<_>, _>>().map_err(unsupported)?;
                match line::hash_composite(id, template, &lines) {
                    Some(hashed) => (&composite.name, hashed),
                    None => return Ok(None),
                }
            }
        };
        let rows = connection.query("SELECT hash ->> 'SHA3-512' FROM record_index WHERE key = $1 AND table_name = $2 ORDER BY id", &[&id, table]).await?;
        Ok(Some(Audit { kept: rows.first().and_then(|r| r.get(0)), computed: hashed.hash }))
    }

    pub fn catalogue(&self) -> &Catalogue {
        &self.inner.catalogue
    }

    /// Records a bean given as JSON, whose `isA` names its template, in a transaction of its own.
    pub async fn record_json(&self, bean: &Json, submission: &Submission) -> Result<Recorded<Json>> {
        // the transaction's own statements go with the first and the last of the record's, not each on its own
        let mut connection = self.inner.pool.get().await?;
        connection.discard = true;
        let mut transaction = Transaction { inner: self.inner.clone(), connection };
        let recorded = transaction.record_in(bean, submission, "BEGIN; ", "; COMMIT").await?;
        transaction.connection.discard = false;
        Ok(recorded)
    }

    /// Records a bean of inputs, and answers its bean of outputs.
    pub async fn record<I: TemplateInput>(&self, inputs: &I, submission: &Submission) -> Result<Recorded<I::Outputs>> {
        typed::<I>(self.record_json(&to_json(inputs)?, submission).await?)
    }

    /// Begins a transaction, for several submissions that are recorded together or not at all.
    pub async fn begin(&self) -> Result<Transaction> {
        let mut connection = self.inner.pool.get().await?;
        connection.batch("BEGIN").await?;
        connection.discard = true;
        Ok(Transaction { inner: self.inner.clone(), connection })
    }
}

fn to_json<I: TemplateInput>(inputs: &I) -> Result<Json> {
    let bean = serde_json::to_value(inputs).map_err(|e| Error::Invalid(format!("{}: the bean is not JSON: {e}", I::TEMPLATE)))?;
    match bean.get(IS_A).and_then(Json::as_str) {
        Some(is_a) if is_a == I::TEMPLATE => Ok(bean),
        other => Err(Error::Invalid(format!("a bean of {} says it is a {}", I::TEMPLATE, other.unwrap_or("record of no template")))),
    }
}

fn typed<I: TemplateInput>(recorded: Recorded<Json>) -> Result<Recorded<I::Outputs>> {
    let outputs = serde_json::from_value(recorded.outputs)
        .map_err(|e| Error::Catalogue(format!("{}: the answer is not the bean of outputs of this template: {e}", I::TEMPLATE)))?;
    Ok(Recorded { outputs, id: recorded.id, hash: recorded.hash, replayed: recorded.replayed, differs: recorded.differs })
}

impl Transaction {
    /// Records a bean given as JSON. If it fails, what it did is undone, and the transaction can go on.
    pub async fn record_json(&mut self, bean: &Json, submission: &Submission) -> Result<Recorded<Json>> {
        self.record_in(bean, submission, "", "").await
    }

    /// Records a bean; `open` is sent before the savepoint and `close` after its release, in the same messages: the beginning
    /// and the end of a transaction of one record. A record that fails leaves the transaction open, undone to the savepoint.
    async fn record_in(&mut self, bean: &Json, submission: &Submission, open: &str, close: &str) -> Result<Recorded<Json>> {
        let inner = self.inner.clone();
        let prepared = inner.prepare(bean)?;
        self.connection.batch(&format!("{open}SAVEPOINT {SAVEPOINT}")).await?;
        match inner.insert(&mut self.connection, &prepared, submission).await {
            Ok(recorded) => {
                self.connection.batch(&format!("RELEASE SAVEPOINT {SAVEPOINT}{close}")).await?;
                Ok(recorded)
            }
            Err(Failure::KeyUsed) => {
                self.connection.batch(&format!("ROLLBACK TO SAVEPOINT {SAVEPOINT}")).await?;
                let key = submission.key.as_deref().expect("a key was violated, so there is one");
                let replayed = inner.replay(&mut self.connection, &prepared, key).await?;
                if replayed.differs {
                    log::warn!("the submission key {key:?} had been used, for other values: nothing recorded, and the answer is that of record {} all the same", replayed.id);
                } else {
                    log::info!("the submission key {key:?} had been used: nothing recorded, and the answer is that of record {} again", replayed.id);
                }
                if let Some(end) = close.strip_prefix("; ") {
                    self.connection.batch(end).await?;
                }
                Ok(replayed)
            }
            Err(Failure::Other(e)) => {
                self.connection.batch(&format!("ROLLBACK TO SAVEPOINT {SAVEPOINT}")).await?;
                Err(e)
            }
        }
    }

    pub async fn record<I: TemplateInput>(&mut self, inputs: &I, submission: &Submission) -> Result<Recorded<I::Outputs>> {
        typed::<I>(self.record_json(&to_json(inputs)?, submission).await?)
    }

    pub async fn commit(mut self) -> Result<()> {
        self.connection.batch("COMMIT").await?;
        self.connection.discard = false;
        Ok(())
    }

    pub async fn rollback(mut self) -> Result<()> {
        self.connection.batch("ROLLBACK").await?;
        self.connection.discard = false;
        Ok(())
    }
}

/// A bean that has been checked, ready to be inserted.
enum Prepared<'a> {
    Simple { template: &'a str, simple: &'a Simple, parameters: Vec<Option<String>> },
    Composite { template: &'a str, composite: &'a Composite, element: &'a Simple, elements: Vec<Json> },
}

impl Prepared<'_> {
    fn template(&self) -> &str {
        match self {
            Prepared::Simple { template, .. } | Prepared::Composite { template, .. } => template,
        }
    }
}

enum Failure {
    /// The submission key is that of an earlier submission.
    KeyUsed,
    Other(Error),
}

impl From<Error> for Failure {
    fn from(e: Error) -> Failure {
        Failure::Other(e)
    }
}

impl Inner {
    /// Checks a bean against its template; nothing is sent to the database for a bean that fails here.
    fn prepare<'a>(&'a self, bean: &Json) -> Result<Prepared<'a>> {
        let object = bean.as_object().ok_or_else(|| Error::Invalid("a record is a JSON object".into()))?;
        let is_a = object.get(IS_A).and_then(Json::as_str).ok_or_else(|| Error::UnknownTemplate(format!("a record without {IS_A}")))?;
        let (template, found) = self
            .catalogue
            .templates
            .get_key_value(is_a)
            .ok_or_else(|| Error::UnknownTemplate(format!("no template {is_a} in this catalogue (the {IS_A} of a record)")))?;
        match found {
            Template::Simple(simple) => {
                bean::supported(template, simple)?;
                Ok(Prepared::Simple { template, simple, parameters: bean::simple_parameters(template, simple, object)? })
            }
            Template::Composite(composite) => {
                let element = self.catalogue.elements_of(composite);
                bean::supported(&composite.consists_of, element)?;
                let sent = object.get(ELEMENTS).and_then(Json::as_array).ok_or_else(|| Error::Invalid(format!("{template}: a composite record without {ELEMENTS}")))?;
                if sent.is_empty() {
                    return Err(Error::Invalid(format!("{template}: a composite record without elements")));
                }
                let mut elements = Vec::with_capacity(sent.len());
                for e in sent {
                    let e = e.as_object().ok_or_else(|| Error::Invalid(format!("{template}: an element is a JSON object")))?;
                    match e.get(IS_A).and_then(Json::as_str) {
                        Some(is) if is == composite.consists_of => {}
                        Some(is) if !self.catalogue.templates.contains_key(is) => {
                            return Err(Error::UnknownTemplate(format!("no template {is} in this catalogue (the {IS_A} of an element of a {template})")));
                        }
                        other => {
                            return Err(Error::Invalid(format!(
                                "{template}: an element is a {}, and must be a {}",
                                other.unwrap_or("record of no template"),
                                composite.consists_of
                            )));
                        }
                    }
                    elements.push(bean::element(&composite.consists_of, element, &composite.sharing, e)?);
                }
                Ok(Prepared::Composite { template, composite, element, elements })
            }
        }
    }

    /// Inserts the record and its rows of `record_index` in one statement, then reads it back, hashes it, and keeps the hash.
    async fn insert(&self, connection: &mut Pooled, prepared: &Prepared<'_>, submission: &Submission) -> std::result::Result<Recorded<Json>, Failure> {
        let (principal, key) = (&submission.principal, &submission.key);
        let key_used = |e: tokio_postgres::Error| match Error::violated(&e) {
            Some(("23505", Some(SUBMISSION_KEY_INDEX))) if key.is_some() => Failure::KeyUsed,
            _ => Failure::Other(e.into()),
        };
        match prepared {
            Prepared::Simple { template, simple, parameters } => {
                let arguments: Vec<String> =
                    bean::parameters(simple).enumerate().map(|(i, v)| format!("input_{} => ${}::text::{}", v.sql.to_lowercase(), i + 1, v.sql_type)).collect();
                let n = parameters.len();
                if simple.variables.iter().any(|v| v.unique && v.stored) {
                    return self.insert_unique(connection, template, simple, parameters, &arguments.join(", "), submission).await;
                }
                let sql = format!(
                    "WITH r AS (SELECT * FROM insert_{name}({arguments})), \
                     i AS (INSERT INTO record_index(key, table_name, principal, submission_key) SELECT id, '{name}', ${p}::text, ${k}::text FROM r RETURNING id) \
                     SELECT r.id, i.id FROM r, i",
                    name = simple.name,
                    arguments = arguments.join(", "),
                    p = n + 1,
                    k = n + 2
                );
                let mut params: Vec<&(dyn ToSql + Sync)> = parameters.iter().map(|p| p as &(dyn ToSql + Sync)).collect();
                params.push(principal);
                params.push(key);
                let rows = connection.try_query(&sql, &params).await.map_err(key_used)?;
                let row = one(&rows, template)?;
                let (id, index): (i32, i32) = (row.get(0), row.get(1));
                let values = self.read_simple(connection, simple, id).await?.ok_or_else(|| Error::Catalogue(format!("{template}: the record {id} just inserted is not in its table")))?;
                let hashed = line::hash_simple(id, &line::line(template, simple, &values).map_err(unsupported)?);
                relations::write(connection, template, simple, &[(id, &values)]).await?;
                self.keep_hash(connection, index, &hashed).await?;
                Ok(Recorded { outputs: answer(template, simple, id, &values)?, id, hash: Some(hashed.hash), replayed: false, differs: false })
            }
            Prepared::Composite { template, composite, element, elements } => {
                let sql = format!(
                    "WITH r AS (SELECT * FROM insert_{c}_and_linker((\
                         SELECT array_agg(e.x ORDER BY e.o) \
                         FROM (SELECT jsonb_populate_record(null::{e}_type, t.j) AS x, t.o FROM jsonb_array_elements($1::jsonb) WITH ORDINALITY AS t(j, o)) e))), \
                     a AS (INSERT INTO record_index(key, table_name, principal) SELECT id, '{e}', $2::text FROM r RETURNING id, key), \
                     b AS (INSERT INTO record_index(key, table_name, principal, submission_key) SELECT DISTINCT parent, '{c}', $2::text, $3::text FROM r RETURNING id) \
                     SELECT DISTINCT r.parent, count(*) OVER (), b.id, (SELECT array_agg(a.key) FROM a), (SELECT array_agg(a.id) FROM a) FROM r, b",
                    c = composite.name,
                    e = element.name
                );
                let sent = Json::Array(elements.clone());
                let rows = connection.try_query(&sql, &[&sent, principal, key]).await.map_err(key_used)?;
                let row = one(&rows, template)?;
                let (id, inserted, index): (i32, i64, i32) = (row.get(0), row.get(1), row.get(2));
                if inserted != elements.len() as i64 {
                    return Err(Error::Catalogue(format!("{template}: {} elements were sent, and {inserted} were inserted", elements.len())).into());
                }
                let read = self.read_elements(connection, composite, element, id).await?;
                let lines = read.iter().map(|(_, values)| line::line(&composite.consists_of, element, values)).collect::<std::result::Result<Vec<_>, _>>().map_err(unsupported)?;
                let hashed = line::hash_composite(id, template, &lines).expect("a composite has elements");
                // each element is a record of its template, with its own hash, in its own row of record_index
                let (keys, rows): (Vec<i32>, Vec<i32>) = (row.get(3), row.get(4));
                let index_of: HashMap<i32, i32> = keys.into_iter().zip(rows).collect();
                let mut element_rows = Vec::with_capacity(read.len());
                let mut element_hashes = Vec::with_capacity(read.len());
                for ((element_id, _), line) in read.iter().zip(&lines) {
                    element_rows.push(*index_of.get(element_id).ok_or_else(|| Error::Catalogue(format!("{template}: its element {element_id} has no row in record_index")))?);
                    element_hashes.push(line::hash_simple(*element_id, line).record().to_string());
                }
                connection
                    .execute("UPDATE record_index x SET hash = u.hash::jsonb FROM unnest($1::int[], $2::text[]) AS u(id, hash) WHERE x.id = u.id", &[&element_rows, &element_hashes])
                    .await?;
                // each element has its relations, as a record of its template has
                let records: Vec<(i32, &[Value])> = read.iter().map(|(id, values)| (*id, values.as_slice())).collect();
                relations::write(connection, &composite.consists_of, element, &records).await?;
                self.keep_hash(connection, index, &hashed).await?;
                Ok(Recorded { outputs: self.composite_answer(template, composite, element, id, &read, true)?, id, hash: Some(hashed.hash), replayed: false, differs: false })
            }
        }
    }

    /// As [`Self::insert`], for a record that has a unique value. A value that is registered again is answered with the record of its
    /// first registration: its relations are there already, and are not written again; and it has one row of `record_index` for each
    /// principal who registered it. The row is added only when it is known to be wanted, so that a role that may delete nothing can
    /// record. The record's other rows tell: they are read by a statement of its own, after the insert function, which waited
    /// for a registration of the same value under way, so that the rows of that one are seen.
    async fn insert_unique(
        &self,
        connection: &mut Pooled,
        template: &str,
        simple: &Simple,
        parameters: &[Option<String>],
        arguments: &str,
        submission: &Submission,
    ) -> std::result::Result<Recorded<Json>, Failure> {
        let (principal, key) = (&submission.principal, &submission.key);
        let params: Vec<&(dyn ToSql + Sync)> = parameters.iter().map(|p| p as &(dyn ToSql + Sync)).collect();
        let rows = connection.query(&format!("SELECT id FROM insert_{}({arguments})", simple.name), &params).await?;
        let id: i32 = one(&rows, template)?.get(0);
        let values = self.read_simple(connection, simple, id).await?.ok_or_else(|| Error::Catalogue(format!("{template}: the record {id} just inserted is not in its table")))?;
        let hashed = line::hash_simple(id, &line::line(template, simple, &values).map_err(unsupported)?);
        let earlier = connection
            .query(
                "SELECT count(*), count(*) FILTER (WHERE principal = $3::text), EXISTS (SELECT 1 FROM record_index WHERE submission_key = $4::text) \
                 FROM record_index WHERE key = $1 AND table_name = $2",
                &[&id, &simple.name, principal, key],
            )
            .await?;
        let (all, own, used): (i64, i64, bool) = (earlier[0].get(0), earlier[0].get(1), earlier[0].get(2));
        if used {
            return Err(Failure::KeyUsed);
        }
        if all == 0 {
            relations::write(connection, template, simple, &[(id, &values)]).await?;
        }
        if own == 0 {
            let added = connection
                .try_query("INSERT INTO record_index(key, table_name, principal, submission_key) VALUES ($1, $2, $3::text, $4::text) RETURNING id", &[&id, &simple.name, principal, key])
                .await
                .map_err(|e| match Error::violated(&e) {
                    Some(("23505", Some(SUBMISSION_KEY_INDEX))) if key.is_some() => Failure::KeyUsed,
                    _ => Failure::Other(e.into()),
                })?;
            self.keep_hash(connection, one(&added, template)?.get(0), &hashed).await?;
        }
        Ok(Recorded { outputs: answer(template, simple, id, &values)?, id, hash: Some(hashed.hash), replayed: false, differs: false })
    }

    /// The answer to a submission whose key had been used: that of the record that has the key.
    async fn replay(&self, connection: &mut Pooled, prepared: &Prepared<'_>, key: &str) -> Result<Recorded<Json>> {
        let rows = connection.query("SELECT key, table_name, hash::text FROM record_index WHERE submission_key = $1::text", &[&key]).await?;
        let row = rows.first().ok_or_else(|| Error::Catalogue(format!("the submission key {key:?} is refused as used, and no record has it")))?;
        let (id, table, hash): (i32, String, Option<String>) = (row.get(0), row.get(1), row.get(2));
        let hash = hash.and_then(|h| serde_json::from_str::<Json>(&h).ok()).and_then(|h| h.get(SHA3_512).and_then(Json::as_str).map(String::from));
        let held = self.by_table.get(&table).map(String::as_str);
        if held != Some(prepared.template()) {
            return Err(Error::ReshapedResend(format!(
                "the submission key {key:?} names a record of {}; this resend is a {}: a re-shaped resend is refused, never answered with the first response",
                held.unwrap_or(&table),
                prepared.template()
            )));
        }
        let (outputs, differs) = match prepared {
            Prepared::Simple { template, simple, parameters } => {
                let values = self.read_simple(connection, simple, id).await?.ok_or_else(|| Error::Catalogue(format!("the record {id} of {template}, which has the key {key:?}, is gone")))?;
                // are the values sent now those of the record? PostgreSQL compares, each as its column's type
                let same: Vec<String> = bean::parameters(simple)
                    .enumerate()
                    .map(|(i, v)| format!("t.{} IS NOT DISTINCT FROM ${}::text::{}", v.sql.to_lowercase(), i + 2, v.sql_type))
                    .collect();
                let sql = format!("SELECT {} FROM {} t WHERE t.id = $1", if same.is_empty() { "true".to_string() } else { same.join(" AND ") }, simple.name);
                let mut params: Vec<&(dyn ToSql + Sync)> = vec![&id];
                params.extend(parameters.iter().map(|p| p as &(dyn ToSql + Sync)));
                let same: bool = one(&connection.query(&sql, &params).await?, template)?.get(0);
                (answer(template, simple, id, &values)?, !same)
            }
            Prepared::Composite { template, composite, element, elements } => {
                let read = self.read_elements(connection, composite, element, id).await?;
                if read.len() != elements.len() {
                    return Err(Error::ReshapedResend(format!(
                        "submission key '{key}' names a composite of {} element(s); this resend carries {} — a re-shaped resend is refused, never answered with the first response",
                        read.len(),
                        elements.len()
                    )));
                }
                // the inputs of each element, against those of the element recorded at its place
                let inputs: Vec<String> = bean::parameters(element).map(|v| v.sql.to_lowercase()).collect();
                let same = if inputs.is_empty() {
                    true
                } else {
                    let sql = format!(
                        "SELECT coalesce(bool_and(ROW({held}) IS NOT DISTINCT FROM ROW({sent})), false) \
                         FROM (SELECT jsonb_populate_record(null::{e}_type, t.j) AS x, t.o FROM jsonb_array_elements($2::jsonb) WITH ORDINALITY AS t(j, o)) s \
                         JOIN (SELECT t.*, row_number() OVER (ORDER BY l.id) AS o FROM {e} t JOIN {linker} l ON l.simple = t.id WHERE l.composite = $1) h ON h.o = s.o",
                        held = inputs.iter().map(|c| format!("h.{c}")).collect::<Vec<_>>().join(", "),
                        sent = inputs.iter().map(|c| format!("(s.x).{c}")).collect::<Vec<_>>().join(", "),
                        e = element.name,
                        linker = composite.linker
                    );
                    one(&connection.query(&sql, &[&id, &Json::Array(elements.clone())]).await?, template)?.get(0)
                };
                (self.composite_answer(template, composite, element, id, &read, false)?, !same)
            }
        };
        Ok(Recorded { outputs, id, hash, replayed: true, differs })
    }

    /// The answer for a composite. The first time, it has what the row of the composite's table has (the number of its elements,
    /// their template) and the class of the elements' answers; the answer to a key that is used again has the elements only: so
    /// it is in the Java store, whose answers these are.
    fn composite_answer(&self, template: &str, composite: &Composite, element: &Simple, id: i32, read: &[(i32, Vec<Value>)], first: bool) -> Result<Json> {
        let mut outputs = Map::new();
        outputs.insert(IS_A.into(), json!(template));
        outputs.insert(ID.into(), json!(id));
        let elements = read.iter().map(|(id, values)| answer(&composite.consists_of, element, *id, values)).collect::<Result<Vec<_>>>()?;
        if first {
            outputs.insert("count".into(), json!(elements.len()));
            outputs.insert("type".into(), json!(composite.consists_of));
            if let Some(class) = &element.outputs_class {
                outputs.insert(CONSISTS_OF.into(), json!(class));
            }
        }
        outputs.insert(ELEMENTS.into(), Json::Array(elements));
        Ok(Json::Object(outputs))
    }

    /// Keeps the hash of a record in the row of `record_index` that this submission made, and in no other: a unique value that is
    /// registered by several principals has a row for each, and two submissions that wrote each other's rows would wait for each other.
    async fn keep_hash(&self, connection: &mut Pooled, index: i32, hashed: &Hashed) -> Result<()> {
        let updated = connection.execute("UPDATE record_index SET hash = $1::text::jsonb WHERE id = $2", &[&hashed.record().to_string(), &index]).await?;
        if updated != 1 {
            return Err(Error::Catalogue(format!("the row {index} of record_index, just inserted, is not there")));
        }
        Ok(())
    }


    /// The values of a record, in the order of its template's variables; none if there is no such record.
    pub(crate) async fn read_simple(&self, connection: &mut Pooled, simple: &Simple, id: i32) -> Result<Option<Vec<Value>>> {
        let sql = format!("SELECT {} FROM {} t WHERE t.id = $1", columns(simple, "t"), simple.name);
        let rows = connection.query(&sql, &[&id]).await?;
        rows.first().map(|row| values(row, simple, 0)).transpose()
    }

    /// The elements of a composite, in the order they were sent: their identifiers and their values.
    pub(crate) async fn read_elements(&self, connection: &mut Pooled, composite: &Composite, element: &Simple, id: i32) -> Result<Vec<(i32, Vec<Value>)>> {
        let sql = format!(
            "SELECT t.id, {} FROM {} t JOIN {} l ON l.simple = t.id WHERE l.composite = $1 ORDER BY l.id",
            columns(element, "t"),
            element.name,
            composite.linker
        );
        connection.query(&sql, &[&id]).await?.iter().map(|row| Ok((row.get::<_, i32>(0), values(row, element, 1)?))).collect()
    }
}

fn one<'a>(rows: &'a [Row], template: &str) -> Result<&'a Row> {
    match rows {
        [row] => Ok(row),
        _ => Err(Error::Catalogue(format!("{template}: the insert function answered {} rows, and must answer one", rows.len()))),
    }
}

pub(crate) fn unsupported(e: crate::value::ValueError) -> Error {
    Error::Unsupported(e.to_string())
}

/// The values of a row, in the order of the template's variables; a variable that is not stored has none.
/// The stored columns of a template, in the order of its variables, as columns of `alias`.
pub(crate) fn columns(simple: &Simple, alias: &str) -> String {
    simple.variables.iter().filter(|v| v.stored).map(|v| format!("{alias}.{}", v.sql.to_lowercase())).collect::<Vec<_>>().join(", ")
}

pub(crate) fn values(row: &Row, simple: &Simple, first: usize) -> Result<Vec<Value>> {
    let mut column = first;
    let mut values = Vec::with_capacity(simple.variables.len());
    for v in &simple.variables {
        if !v.stored {
            values.push(Value::Null);
            continue;
        }
        let ty = row.columns()[column].type_().clone();
        let read = |e: tokio_postgres::Error| Error::Catalogue(format!("the column {} of {} cannot be read: {e}", v.sql, simple.name));
        let value = if ty == Type::INT4 {
            row.try_get::<_, Option<i32>>(column).map_err(read)?.map(Value::Int)
        } else if ty == Type::INT8 {
            row.try_get::<_, Option<i64>>(column).map_err(read)?.map(Value::Long)
        } else if ty == Type::FLOAT8 {
            row.try_get::<_, Option<f64>>(column).map_err(read)?.map(Value::Double)
        } else if ty == Type::FLOAT4 {
            row.try_get::<_, Option<f32>>(column).map_err(read)?.map(Value::Float)
        } else if ty == Type::BOOL {
            row.try_get::<_, Option<bool>>(column).map_err(read)?.map(Value::Bool)
        } else if ty == Type::TEXT || ty == Type::VARCHAR {
            row.try_get::<_, Option<String>>(column).map_err(read)?.map(Value::Text)
        } else if ty == Type::TIMESTAMPTZ {
            match row.try_get::<_, Option<Micros>>(column).map_err(read)? {
                Some(Micros(m)) if m == i64::MAX || m == i64::MIN => {
                    return Err(Error::Unsupported(format!("the column {} of {} holds an infinite time, which this store does not hash", v.sql, simple.name)));
                }
                Some(Micros(m)) => Some(Value::Timestamp(m.checked_add(EPOCH_2000).ok_or_else(|| Error::Unsupported(format!("the time in {} is out of range", v.sql)))?)),
                None => None,
            }
        } else {
            return Err(Error::Unsupported(format!("the column {} of {} is a {ty}, which this store does not hash", v.sql, simple.name)));
        };
        values.push(value.unwrap_or(Value::Null));
        column += 1;
    }
    Ok(values)
}

/// The bean of outputs of a record: its template, its identifier, and each output that has a value.
fn answer(template: &str, simple: &Simple, id: i32, values: &[Value]) -> Result<Json> {
    let mut outputs = Map::new();
    outputs.insert(IS_A.into(), json!(template));
    outputs.insert(ID.into(), json!(id));
    for (v, value) in simple.variables.iter().zip(values).filter(|(v, _)| v.output) {
        let json = match value {
            Value::Null => continue,
            Value::Int(i) => json!(i),
            Value::Long(l) => json!(l),
            Value::Double(d) => json!(d),
            Value::Float(f) => json!(f),
            Value::Bool(b) => json!(b),
            Value::Text(t) => json!(t),
            Value::Timestamp(_) => json!(value.text().map_err(unsupported)?),
        };
        outputs.insert(v.name.clone(), json);
    }
    Ok(Json::Object(outputs))
}
