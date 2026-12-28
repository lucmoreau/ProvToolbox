//! Installing a catalogue in a database, and checking on opening that it is there.
//!
//! Installing is explicit: a store that is opened changes no definition, and can run with a role that cannot create tables.

use crate::bean;
use crate::descriptor::{Catalogue, Simple, Template};
use crate::error::{Error, Result};
use crate::pool::Pooled;
use crate::relations;
use std::collections::{BTreeMap, BTreeSet, HashMap};

/// The tables of PROV relations: the script that the Java service runs when it starts, the same file.
pub const RELATIONS_SQL: &str = include_str!("../../../modules-services2/service-templates-core/src/main/sql/utils.sql");

/// The columns of the unique variables of a template, in the order of its variables.
fn unique_columns(simple: &Simple) -> Vec<String> {
    simple.variables.iter().filter(|v| v.unique && v.stored).map(|v| v.sql.to_lowercase()).collect()
}

/// The statement that creates the index of a template's unique variables: the one that the insert function of the template relies
/// on (`ON CONFLICT`), under the name that the Java service gives it.
fn unique_index(simple: &Simple) -> Option<String> {
    let columns = unique_columns(simple);
    if columns.is_empty() {
        return None;
    }
    Some(format!(
        "CREATE UNIQUE INDEX IF NOT EXISTS {table}_{name}_unique ON {table} ({list}) WHERE {present}",
        table = simple.name,
        name = columns.join("_"),
        list = columns.join(", "),
        present = columns.iter().map(|c| format!("{c} IS NOT NULL")).collect::<Vec<_>>().join(" AND ")
    ))
}

/// Installs a catalogue: the tables of relations, the catalogue's own script, the indexes of its unique variables. In one
/// transaction: all of it, or nothing. Installing again changes no data.
pub(crate) async fn install(connection: &mut Pooled, catalogue: &Catalogue, catalogue_sql: &str) -> Result<()> {
    connection.batch("BEGIN").await?;
    let done = async {
        // two installations at once would each drop and create the same types: one at a time
        connection.batch("SELECT pg_advisory_xact_lock(hashtext('provstore install'))").await?;
        connection.batch(RELATIONS_SQL).await?;
        connection.batch(catalogue_sql).await?;
        for script in crate::traversal::scripts(catalogue) {
            connection.batch(&script).await?;
        }
        for template in catalogue.templates.values() {
            if let Template::Simple(simple) = template {
                if let Some(index) = unique_index(simple) {
                    if !has_unique_index(connection, simple).await? {
                        connection.batch(&index).await?;
                    }
                }
            }
        }
        Ok::<(), Error>(())
    }
    .await;
    match done {
        Ok(()) => connection.batch("COMMIT").await,
        Err(e) => {
            connection.batch("ROLLBACK").await?;
            Err(e)
        }
    }
}

/// Whether the table of a template has a unique index on exactly its unique columns, whatever its name.
async fn has_unique_index(connection: &mut Pooled, simple: &Simple) -> Result<bool> {
    let mut columns = unique_columns(simple);
    columns.sort();
    let rows = connection
        .query(
            "SELECT 1 FROM pg_index i WHERE i.indrelid = to_regclass($1::text) AND i.indisunique AND \
             (SELECT array_agg(a.attname::text ORDER BY a.attname::text) FROM unnest(i.indkey::int2[]) k JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = k) = $2::text[]",
            &[&simple.name, &columns],
        )
        .await?;
    Ok(!rows.is_empty())
}

/// A parameter of a function, or a column of its answer: its name, its mode (`i`, or `t`), its type.
type Column = (String, String, String);

/// Where the latest version of a function first differs from what the descriptor says.
fn difference(found: &BTreeMap<u32, Vec<Column>>, expected: &[Column]) -> String {
    let said = |column: Option<&Column>| column.map_or("nothing more".to_string(), |(name, mode, sql_type)| format!("{} {name} {sql_type}", if mode == "i" { "the parameter" } else { "the answer" }));
    let latest = found.values().next_back().map(Vec::as_slice).unwrap_or_default();
    let at = (0..latest.len().max(expected.len())).find(|i| latest.get(*i) != expected.get(*i)).unwrap_or(0);
    let versions = if found.len() > 1 { format!("none of its {} versions is; the latest", found.len()) } else { "it".to_string() };
    format!("{versions} has {} where the descriptor says {}", said(latest.get(at)), said(expected.get(at)))
}

/// Checks that the database has what the store needs of the catalogue, as the descriptor describes it; the error names all that is
/// missing or different.
pub(crate) async fn verify(connection: &mut Pooled, catalogue: &Catalogue) -> Result<()> {
    let mut missing: Vec<String> = Vec::new();
    let mut different: Vec<String> = Vec::new();

    // tables and their columns
    let mut tables: Vec<(String, Vec<String>)> = vec![("record_index".into(), ["id", "key", "table_name", "principal", "hash", "created_at", "submission_key"].map(String::from).to_vec())];
    let mut kinds: BTreeSet<&str> = BTreeSet::new();
    for template in catalogue.templates.values() {
        match template {
            Template::Simple(s) => {
                let mut columns = vec!["id".to_string()];
                columns.extend(s.variables.iter().filter(|v| v.stored).map(|v| v.sql.to_lowercase()));
                tables.push((s.name.clone(), columns));
                kinds.extend(relations::kinds(s).map(|(kind, _)| kind.as_str()));
            }
            Template::Composite(c) => {
                tables.push((c.name.clone(), vec!["id".into()]));
                tables.push((c.linker.clone(), ["id", "composite", "simple"].map(String::from).to_vec()));
            }
        }
    }
    for kind in kinds {
        let mut columns: Vec<String> = ["template", "template_id", "rel"].map(String::from).to_vec();
        for end in relations::ends(kind).expect("a kind with a table") {
            columns.push(end.to_lowercase());
            columns.push(format!("{}_rel", end.to_lowercase()));
        }
        tables.push((relations::table(kind), columns));
    }
    for (table, columns) in &tables {
        let rows = connection.query("SELECT a.attname::text FROM pg_attribute a WHERE a.attrelid = to_regclass($1::text) AND a.attnum > 0 AND NOT a.attisdropped", &[table]).await?;
        if rows.is_empty() {
            missing.push(format!("the table {table}"));
            continue;
        }
        let found: BTreeSet<String> = rows.iter().map(|r| r.get(0)).collect();
        for column in columns.iter().filter(|c| !found.contains(*c)) {
            missing.push(format!("the column {column} of the table {table}"));
        }
    }
    let rows = connection.query("SELECT 1 FROM pg_indexes WHERE indexname = $1::text", &[&crate::store::SUBMISSION_KEY_INDEX]).await?;
    if rows.is_empty() {
        missing.push(format!("the index {}", crate::store::SUBMISSION_KEY_INDEX));
    }

    // the insert functions: their parameters and their answers, by name, order and type. A template that gained a parameter left
    // its former function behind, for PostgreSQL makes another one of the same name: each version is compared apart, and one of
    // them must be the descriptor's. It is the one that is called: a call names every parameter, with its type.
    const SIGNATURE: &str = "SELECT p.oid, coalesce(a.n::text, ''), coalesce(a.m::text, 'i'), coalesce(format_type(a.t, NULL), '') \
         FROM pg_proc p, unnest(p.proargnames, p.proargmodes, coalesce(p.proallargtypes, p.proargtypes::oid[])) WITH ORDINALITY AS a(n, m, t, o) \
         WHERE p.proname = $1::text AND pg_function_is_visible(p.oid) ORDER BY p.oid, a.o";
    let mut types: HashMap<String, Option<String>> = HashMap::new();
    for (name, template) in &catalogue.templates {
        let function = match template {
            Template::Simple(s) => format!("insert_{}", s.name),
            Template::Composite(c) => format!("insert_{}_and_linker", c.name),
        };
        let mut found: BTreeMap<u32, Vec<Column>> = BTreeMap::new();
        for r in connection.query(SIGNATURE, &[&function]).await? {
            found.entry(r.get(0)).or_default().push((r.get(1), r.get(2), r.get(3)));
        }
        if found.is_empty() {
            missing.push(format!("the function {function}"));
            continue;
        }
        match template {
            Template::Simple(s) => {
                let mut columns: Vec<(String, &str, &str)> = bean::parameters(s).map(|v| (format!("input_{}", v.sql.to_lowercase()), "i", v.sql_type.as_str())).collect();
                columns.push(("id".into(), "t", "integer"));
                columns.extend(s.variables.iter().filter(|v| v.output).map(|v| (v.sql.to_lowercase(), "t", v.sql_type.as_str())));
                if !s.variables.iter().any(|v| v.output) {
                    // the compiler gives a function without output one more column, so that it answers a table
                    columns.push(("__dummy_".into(), "t", "integer"));
                }
                let mut expected: Vec<Column> = Vec::new();
                for (column, mode, sql_type) in columns {
                    if !types.contains_key(sql_type) {
                        // the type as PostgreSQL names it; a type that the database does not have is named as the descriptor does
                        let rows = connection.query("SELECT format_type(to_regtype($1::text), NULL)", &[&sql_type]).await?;
                        types.insert(sql_type.to_string(), rows[0].get(0));
                    }
                    expected.push((column, mode.to_string(), types[sql_type].clone().unwrap_or_else(|| sql_type.to_string())));
                }
                if !found.values().any(|version| *version == expected) {
                    different.push(format!("the function {function} is not the one of the descriptor of {name}: {}", difference(&found, &expected)));
                }
                if !unique_columns(s).is_empty() && !has_unique_index(connection, s).await? {
                    missing.push(format!("the unique index of the table {} on {}", s.name, unique_columns(s).join(", ")));
                }
            }
            Template::Composite(_) => {
                let has = |version: &[Column], n: &str, m: &str| version.iter().any(|(name, mode, _)| name == n && mode == m);
                if !found.values().any(|version| has(version, "_records", "i") && has(version, "id", "t") && has(version, "parent", "t")) {
                    different.push(format!("the function {function} is not the one of the descriptor of {name}: it does not take _records and answer id and parent"));
                }
            }
        }
    }
    crate::traversal::verify(connection, catalogue, &mut missing, &mut different).await?;
    if missing.is_empty() && different.is_empty() {
        return Ok(());
    }
    let mut message = String::new();
    if !missing.is_empty() {
        message.push_str(&format!("the catalogue is not installed in the database, or not all of it: it has not {}", missing.join(", ")));
    }
    if !different.is_empty() {
        if !message.is_empty() {
            message.push_str("; ");
        }
        message.push_str(&format!("the database is of another catalogue, or of another version of it: {}", different.join("; ")));
    }
    Err(Error::Catalogue(message))
}
