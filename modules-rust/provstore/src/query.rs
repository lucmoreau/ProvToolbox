//! Reading records: one record, the latest, a search, the records that mention a node, and hashes. Every question is asked by a
//! principal, and answered with what that principal may see.
//!
//! Access is that of the Java service (`RecordAccess`): a principal sees the records it made (`record_index.principal`), those
//! granted to it (`access_control`), and all of them if it is a reader of the store's configuration. Two questions are narrower,
//! in the Java service and so here: the latest records, and the hash kept for a record, are those of the principal's own records.

use crate::descriptor::{Composite, Simple, Template};
use crate::error::{Error, Result};
use crate::line;
use crate::pool::Pooled;
use crate::store::{unsupported, values, Store};
use crate::value::{java_instant, Value};
use serde::Serialize;
use serde_json::{json, Map, Value as Json};

/// A record of a simple template, as its table holds it.
#[derive(Debug, Clone, PartialEq)]
pub struct Record {
    pub template: String,
    pub id: i32,
    /// Its values by variable; a variable that is not stored is absent, a variable without value is null. A time is an instant in text.
    pub values: Map<String, Json>,
    /// Its line: what the hash covers, and what the Java service answers for `/template/{template}/{id}.csv`.
    pub line: String,
}

/// What [`Store::get`] answers: a record, or the elements of a composite in the order they were sent.
#[derive(Debug, Clone, PartialEq)]
pub struct Retrieved {
    pub template: String,
    pub id: i32,
    pub records: Vec<Record>,
    /// The record is a composite that has other elements, which the principal may not see.
    pub partial: bool,
}

impl Retrieved {
    /// The lines of the records, each ended by a line break: the body of the Java service's CSV answer.
    pub fn csv(&self) -> String {
        self.records.iter().map(|r| format!("{}\n", r.line)).collect()
    }
}

/// What to search: the records that have a node of a base relation (a file, an activity, an agent, …), made in a period.
#[derive(Debug, Clone, Default, PartialEq, Serialize, serde::Deserialize)]
pub struct Search {
    pub base_relation: String,
    /// Records made after this time, as PostgreSQL reads a time; all if none.
    #[serde(default)]
    pub from_date: Option<String>,
    #[serde(default)]
    pub to_date: Option<String>,
    /// The latest ones, at most; all if none. In JSON, a number, or its text as the field of a page gives it (an empty one: none), as
    /// the Java service reads it.
    #[serde(default, deserialize_with = "number_or_text")]
    pub limit: Option<i64>,
}

fn number_or_text<'de, D: serde::Deserializer<'de>>(deserializer: D) -> std::result::Result<Option<i64>, D::Error> {
    #[derive(serde::Deserialize)]
    #[serde(untagged)]
    enum Given {
        Number(i64),
        Text(String),
    }
    match <Option<Given> as serde::Deserialize>::deserialize(deserializer).map_err(|_| serde::de::Error::custom("limit is a whole number"))? {
        None => Ok(None),
        Some(Given::Number(n)) => Ok(Some(n)),
        Some(Given::Text(text)) if text.trim().is_empty() => Ok(None),
        Some(Given::Text(text)) => text.trim().parse().map(Some).map_err(|_| serde::de::Error::custom("limit is a whole number")),
    }
}

/// A record found by a search, as the Java service describes it (`RecordEntry2`).
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Entry {
    /// The identifier of the record, in the table of its template.
    pub key: i32,
    /// For a record that mentions a node: the variable by which it does.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub property: Option<String>,
    pub base_relation: String,
    /// When the node was made, as an instant.
    pub created_at: String,
    /// The table of the record's template; for the composite that a record is an element of, the composite's full name.
    pub table_name: String,
    /// The identifier of the node.
    pub id: i32,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub principal: Option<String>,
    /// Those the record is granted to.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub authorized: Option<Vec<String>>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub hash: Option<Json>,
}

/// One of the latest records of a principal, with its row of `record_index`.
#[derive(Debug, Clone, PartialEq)]
pub struct Recent {
    /// The identifier of its row of `record_index`.
    pub overall_id: i32,
    pub record: Record,
    table: String,
    columns: Vec<(String, Json)>,
}

impl Recent {
    /// The record as the Java service answers it for `/template/{table}/records/{count}.json`: the columns of its row by their
    /// names in the table, a time as milliseconds since 1970, with `id`, `table_name` and `overall_id`.
    pub fn row(&self) -> Json {
        let mut row = Map::new();
        row.insert("id".into(), json!(self.record.id));
        row.insert("table_name".into(), json!(self.table));
        row.insert("overall_id".into(), json!(self.overall_id));
        for (column, value) in &self.columns {
            row.insert(column.clone(), value.clone());
        }
        Json::Object(row)
    }
}

/// What [`Store::verify`] answers.
#[derive(Debug, Clone, PartialEq)]
pub struct Verification {
    /// The hash of the record as its table holds it now.
    pub computed: String,
    /// The text that is hashed: the record's identifier and its line.
    pub csv: String,
    /// The hash kept when the principal made the record; none if the principal did not make it.
    pub kept: Option<String>,
}

impl Verification {
    /// The record is as it was made. False also when no hash is kept for the principal.
    pub fn intact(&self) -> bool {
        self.kept.as_deref() == Some(self.computed.as_str())
    }
}

fn to_json(value: &Value) -> Result<Json> {
    Ok(match value {
        Value::Null => Json::Null,
        Value::Int(i) => json!(i),
        Value::Long(l) => json!(l),
        Value::Double(d) => json!(d),
        Value::Float(f) => json!(f),
        Value::Bool(b) => json!(b),
        Value::Text(t) => json!(t),
        Value::Timestamp(micros) => json!(java_instant(*micros).map_err(unsupported)?),
    })
}

fn record(template: &str, simple: &Simple, id: i32, read: &[Value]) -> Result<Record> {
    let mut values = Map::new();
    for (v, value) in simple.variables.iter().zip(read).filter(|(v, _)| v.stored) {
        values.insert(v.name.clone(), to_json(value)?);
    }
    Ok(Record { template: template.to_string(), id, values, line: line::line(template, simple, read).map_err(unsupported)? })
}

/// A name that goes into the text of a query: letters, digits and underscores only, as in the Java service.
fn relation_name(relation: &str) -> Result<&str> {
    let mut chars = relation.chars();
    let first = chars.next().is_some_and(|c| c.is_ascii_alphabetic() || c == '_');
    if first && chars.all(|c| c.is_ascii_alphanumeric() || c == '_') {
        Ok(relation)
    } else {
        Err(Error::Invalid(format!("not the name of a relation: {relation}")))
    }
}

impl Store {
    fn is_reader(&self, principal: &str) -> bool {
        self.inner.readers.contains(principal)
    }

    /// The condition that a row `t` of a table of records is visible to the principal `$2`; nothing for a reader.
    fn visible(&self, principal: &str, table: &str) -> String {
        if self.is_reader(principal) {
            return String::new();
        }
        format!(
            " AND EXISTS (SELECT 1 FROM record_index ri LEFT JOIN access_control ac ON ac.record = ri.id AND ac.authorized = $2::text \
             WHERE ri.key = t.id AND ri.table_name = '{table}' AND ri.principal IS NOT NULL AND (ri.principal = $2::text OR ac.record IS NOT NULL))"
        )
    }

    async fn simple_record(&self, connection: &mut Pooled, template: &str, simple: &Simple, id: i32, principal: &str) -> Result<Option<Record>> {
        // ($2 is in the text for a reader too, so that the statement has the same parameters)
        let sql = format!(
            "SELECT {} FROM {} t WHERE t.id = $1 AND $2::text IS NOT NULL{}",
            crate::store::columns(simple, "t"),
            simple.name,
            self.visible(principal, &simple.name)
        );
        let rows = connection.query(&sql, &[&id, &principal]).await?;
        rows.first().map(|row| record(template, simple, id, &values(row, simple, 0)?)).transpose()
    }

    /// The elements of a composite that the principal may see, and whether there are others.
    async fn composite_records(&self, connection: &mut Pooled, composite: &Composite, element: &Simple, id: i32, principal: &str) -> Result<Option<(Vec<Record>, bool)>> {
        // the composite itself must be visible; then each of its elements, which is a record with its own row of record_index
        let sql = format!("SELECT 1 FROM {} t WHERE t.id = $1 AND $2::text IS NOT NULL{}", composite.name, self.visible(principal, &composite.name));
        if connection.query(&sql, &[&id, &principal]).await?.is_empty() {
            return Ok(None);
        }
        let sql = format!(
            "SELECT t.id, {} FROM {} t JOIN {} l ON l.simple = t.id WHERE l.composite = $1 AND $2::text IS NOT NULL{} ORDER BY l.id",
            crate::store::columns(element, "t"),
            element.name,
            composite.linker,
            self.visible(principal, &element.name)
        );
        let rows = connection.query(&sql, &[&id, &principal]).await?;
        let records = rows.iter().map(|row| record(&composite.consists_of, element, row.get(0), &values(row, element, 1)?)).collect::<Result<Vec<_>>>()?;
        let partial = !self.is_reader(principal) && {
            let all: i64 = connection.query(&format!("SELECT count(*) FROM {} WHERE composite = $1", composite.linker), &[&id]).await?[0].get(0);
            all > records.len() as i64
        };
        Ok(Some((records, partial)))
    }

    async fn retrieve(&self, connection: &mut Pooled, template: &str, id: i32, principal: &str) -> Result<Option<Retrieved>> {
        let found = match self.inner.catalogue.templates.get(template).ok_or_else(|| Error::UnknownTemplate(format!("no template {template} in this catalogue")))? {
            Template::Simple(simple) => self.simple_record(connection, template, simple, id, principal).await?.map(|r| (vec![r], false)),
            Template::Composite(composite) => self.composite_records(connection, composite, self.inner.catalogue.elements_of(composite), id, principal).await?,
        };
        Ok(found.map(|(records, partial)| Retrieved { template: template.to_string(), id, records, partial }))
    }

    /// A record, or a composite with its elements in the order they were sent; none if there is no such record, or if the principal
    /// may not see it (the two are not told apart).
    pub async fn get(&self, template: &str, id: i32, principal: &str) -> Result<Option<Retrieved>> {
        let mut connection = self.inner.pool.get().await?;
        self.retrieve(&mut connection, template, id, principal).await
    }

    fn table_of_template(&self, relation: &str) -> Result<&Template> {
        relation_name(relation)?;
        self.inner.by_table.get(relation).and_then(|fqn| self.inner.catalogue.templates.get(fqn)).ok_or_else(|| Error::Invalid(format!("no template has the table {relation}")))
    }

    /// The identifiers of the latest records that the principal made, of the template that has this table; the latest first.
    /// All of them if `count` is 0.
    pub async fn recent(&self, table: &str, count: i64, principal: &str) -> Result<Vec<i32>> {
        self.table_of_template(table)?;
        let mut connection = self.inner.pool.get().await?;
        let sql = format!(
            "SELECT rel.id FROM {table} AS rel JOIN record_index AS idx ON rel.id = idx.key \
             WHERE idx.table_name = '{table}' AND idx.principal = $1::text ORDER BY rel.id DESC LIMIT $2::bigint"
        );
        let limit: Option<i64> = (count > 0).then_some(count);
        Ok(connection.query(&sql, &[&principal, &limit]).await?.iter().map(|r| r.get(0)).collect())
    }

    /// The latest records that the principal made, of a simple template, as [`Store::recent`] counts them; the latest first.
    pub async fn recent_records(&self, table: &str, count: i64, principal: &str) -> Result<Vec<Recent>> {
        let (template, simple) = match self.table_of_template(table)? {
            Template::Simple(simple) => (&self.inner.by_table[table], simple),
            Template::Composite(_) => return Err(Error::Invalid(format!("{table} is the table of a composite: its elements are records of {table}'s template"))),
        };
        let mut connection = self.inner.pool.get().await?;
        let sql = format!(
            "SELECT rel.id, idx.id, {} FROM {table} AS rel JOIN record_index AS idx ON rel.id = idx.key \
             WHERE idx.table_name = '{table}' AND idx.principal = $1::text ORDER BY rel.id DESC LIMIT $2::bigint",
            crate::store::columns(simple, "rel")
        );
        let limit: Option<i64> = (count > 0).then_some(count);
        let rows = connection.query(&sql, &[&principal, &limit]).await?;
        rows.iter()
            .map(|row| {
                let read = values(row, simple, 2)?;
                // a column of the table by its name there; a variable that is not stored has a column all the same, which is empty
                let columns = simple
                    .variables
                    .iter()
                    .zip(&read)
                    .map(|(v, value)| {
                        let json = match value {
                            Value::Timestamp(micros) => json!(micros.div_euclid(1000)),
                            other => to_json(other)?,
                        };
                        Ok((v.sql.to_lowercase(), json))
                    })
                    .collect::<Result<Vec<_>>>()?;
                Ok(Recent { overall_id: row.get(1), record: record(template, simple, row.get(0), &read)?, table: table.to_string(), columns })
            })
            .collect()
    }

    fn base_relation<'a>(&self, relation: &'a str) -> Result<&'a str> {
        relation_name(relation)?;
        if self.inner.catalogue.search.iter().any(|r| r == relation) {
            Ok(relation)
        } else {
            Err(Error::Invalid(format!("records cannot be searched by {relation}: the catalogue has {}", self.inner.catalogue.search.join(", "))))
        }
    }

    /// The joins and the condition of the Java service's access control, on rows `search_record(key, table_name)`; `$n` is the principal.
    fn search_access(&self, principal: &str, n: usize) -> (String, String) {
        let joins = format!(
            " LEFT JOIN record_index ON record_index.key = search_record.key AND record_index.table_name = search_record.table_name AND record_index.principal IS NOT NULL \
             LEFT JOIN access_control ON access_control.record = record_index.id AND access_control.authorized = ${n}::text"
        );
        let condition = if self.is_reader(principal) { " WHERE TRUE".to_string() } else { format!(" WHERE (record_index.principal = ${n}::text OR access_control.record IS NOT NULL)") };
        (joins, condition)
    }

    /// The records that have a node of a base relation, the latest first. With `include_composite`, a record that is an element
    /// of a composite is preceded by an entry for the composite, once.
    pub async fn search(&self, search: &Search, principal: &str, include_composite: bool) -> Result<Vec<Entry>> {
        let relation = self.base_relation(&search.base_relation)?;
        let composites: Vec<(&String, &Composite)> = self
            .inner
            .catalogue
            .templates
            .iter()
            .filter_map(|(fqn, t)| match t {
                Template::Composite(c) if include_composite => Some((fqn, c)),
                _ => None,
            })
            .collect();
        // as the Java service composes it: for each composite, the composites that have the record's key as an element
        let mut parents = String::from("json_build_array(");
        let mut links = String::new();
        for (k, (fqn, composite)) in composites.iter().enumerate() {
            if k > 0 {
                parents.push(',');
            }
            parents.push_str(&format!("json_agg(link{n}.composite), '{fqn}'", n = k + 1));
            links.push_str(&format!(" LEFT JOIN {} AS link{n} ON search_record.key = link{n}.simple", composite.linker, n = k + 1));
        }
        parents.push(')');
        let (joins, condition) = self.search_access(principal, 3);
        let sql = format!(
            "SELECT search_record.id, (extract(epoch FROM search_record.created_at) * 1000000)::bigint, search_record.table_name, search_record.key, record_index.principal, \
             json_agg(ac2.authorized)::text, ({parents})::text, record_index.hash::text \
             FROM search_records_for_{relation}($1::text::timestamptz, $2::text::timestamptz) AS search_record{joins} \
             LEFT JOIN access_control AS ac2 ON ac2.record = record_index.id{links}{condition} AND $3::text IS NOT NULL \
             GROUP BY search_record.id, search_record.created_at, search_record.table_name, search_record.key, record_index.principal, record_index.hash \
             ORDER BY search_record.created_at DESC, search_record.key DESC LIMIT $4::bigint"
        );
        let mut connection = self.inner.pool.get().await?;
        let rows = connection.query(&sql, &[&search.from_date, &search.to_date, &principal, &search.limit]).await?;
        let mut entries = Vec::new();
        let mut seen = std::collections::HashSet::new();
        for row in &rows {
            let (id, created_at): (i32, i64) = (row.get(0), row.get(1));
            let created_at = java_instant(created_at).map_err(unsupported)?;
            let text = |n: usize| -> Result<Json> {
                match row.get::<_, Option<String>>(n) {
                    Some(t) => serde_json::from_str(&t).map_err(|e| Error::Catalogue(format!("a search answered what is not JSON: {e}"))),
                    None => Ok(Json::Null),
                }
            };
            let parents = text(6)?;
            if let (Some(parent), Some(name)) = (parents.get(0).and_then(|list| list.get(0)).and_then(Json::as_i64), parents.get(1).and_then(Json::as_str)) {
                if seen.insert(parent) {
                    entries.push(Entry { key: parent as i32, property: None, base_relation: relation.to_string(), created_at: created_at.clone(), table_name: name.to_string(), id, principal: None, authorized: None, hash: None });
                }
            }
            let authorized = match text(5)? {
                Json::Array(list) if list.first().is_some_and(Json::is_null) => Some(Vec::new()),
                Json::Array(list) => Some(list.iter().filter_map(|a| a.as_str().map(String::from)).collect()),
                _ => None,
            };
            let hash = Some(text(7)?).filter(|h| !h.is_null());
            entries.push(Entry { key: row.get(3), property: None, base_relation: relation.to_string(), created_at, table_name: row.get(2), id, principal: row.get(4), authorized, hash });
        }
        Ok(entries)
    }

    /// The records that mention a node: for each, its template's table and the variable by which it mentions the node.
    pub async fn mentioning(&self, relation: &str, id: i32, limit: Option<i64>, principal: &str) -> Result<Vec<Entry>> {
        let relation = self.base_relation(relation)?;
        let (joins, condition) = self.search_access(principal, 2);
        let sql = format!(
            "SELECT search_record.id, (extract(epoch FROM search_record.created_at) * 1000000)::bigint, search_record.table_name, search_record.property, search_record.key \
             FROM search_records_by_id_for_{relation}($1) AS search_record{joins}{condition} AND $2::text IS NOT NULL LIMIT $3::bigint"
        );
        let mut connection = self.inner.pool.get().await?;
        let rows = connection.query(&sql, &[&id, &principal, &limit]).await?;
        rows.iter()
            .map(|row| {
                Ok(Entry {
                    key: row.get(4),
                    property: row.get(3),
                    base_relation: relation.to_string(),
                    created_at: java_instant(row.get(1)).map_err(unsupported)?,
                    table_name: row.get(2),
                    id: row.get(0),
                    principal: None,
                    authorized: None,
                    hash: None,
                })
            })
            .collect()
    }

    /// The hash kept for a record that the principal made; none if there is no such record of the principal's.
    pub async fn hash(&self, template: &str, id: i32, principal: &str) -> Result<Option<String>> {
        let table = self.inner.catalogue.templates.get(template).ok_or_else(|| Error::UnknownTemplate(format!("no template {template} in this catalogue")))?.name();
        let mut connection = self.inner.pool.get().await?;
        let rows = connection
            .query("SELECT hash ->> 'SHA3-512' FROM record_index WHERE key = $1 AND principal = $2::text AND table_name = $3::text AND hash IS NOT NULL ORDER BY id", &[&id, &principal, &table])
            .await?;
        Ok(rows.last().and_then(|r| r.get(0)))
    }

    /// The hash of a record as its table holds it now, beside the hash kept when it was made: equal, unless the record was changed
    /// behind the store. None if there is no such record, or if the principal may not see it.
    pub async fn verify(&self, template: &str, id: i32, principal: &str) -> Result<Option<Verification>> {
        let mut connection = self.inner.pool.get().await?;
        let Some(retrieved) = self.retrieve(&mut connection, template, id, principal).await? else { return Ok(None) };
        let lines: Vec<String> = retrieved.records.iter().map(|r| r.line.clone()).collect();
        let computed = match &self.inner.catalogue.templates[template] {
            Template::Simple(_) => line::hash_simple(id, &lines[0]),
            Template::Composite(_) => match line::hash_composite(id, template, &lines) {
                Some(hashed) => hashed,
                None => return Ok(None),
            },
        };
        drop(connection);
        Ok(Some(Verification { computed: computed.hash, csv: computed.csv, kept: self.hash(template, id, principal).await? }))
    }
}
