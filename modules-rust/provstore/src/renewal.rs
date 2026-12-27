//! The hashes of a store that an earlier version filled, computed again (T85).
//!
//! Until 2.6.0, a record's line had a text in quotes only if its variable was marked `@escape` in the template; since 2.6.1 every text
//! that needs quotes has them, and that is the only line there is. So the hash kept for a record whose texts have a comma, a double quote
//! or a line break is no longer that of its line, though nobody changed the record.
//!
//! A hash is replaced here only if it is that of the record as it is now, in its former line: the record is then the one that was hashed.
//! Any other hash is left as it is, and told: the record was changed, or its hash was wrong from the start, and a new hash would hide it.
//! Which variables were marked is not in the descriptor: each choice of them is tried, among those that need quotes in this record. The former
//! line did not tell some records apart (`a,b` and `c`, or `a` and `b,c`), so a change from one to the other was not seen before, and is not here.

use crate::descriptor::Template;
use crate::error::Result;
use crate::line::{self, Hashed, SHA3_512};
use crate::store::{unsupported, Store};
use crate::value::Value;
use std::collections::BTreeSet;

/// Beyond this number of variables that need quotes in one record, only the line without any quotes is tried.
const MOST_VARIABLES: usize = 12;

/// How many rows of `record_index` are read at once, and written in one transaction.
const ROWS: i64 = 500;

/// What to do with the hashes that are those of a former line.
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct Renewal {
    /// Replace them; otherwise the store is only read.
    pub write: bool,
    /// Replace also those that a signed receipt covers, and remove the signature, which is of the former hash; otherwise they are left.
    pub drop_signatures: bool,
}

/// Why a hash is left as it is, though it is not that of the record's line.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Left {
    /// It is not that of the record as it is now, in any line: the record was changed, or the hash was never its own.
    NotOfTheRecord,
    /// The record is not in its table.
    NoRecord,
    /// It is that of the former line, and a signed receipt covers it.
    Signed,
}

/// A hash that is left: a row of `record_index`, and the record that it is of.
#[derive(Debug, Clone, PartialEq)]
pub struct LeftHash {
    pub index: i32,
    pub template: String,
    pub id: i32,
    pub why: Left,
}

/// What was found, in numbers of rows of `record_index`: a record has one for each principal who made it.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Renewed {
    /// The hash is that of the record's line.
    pub current: u64,
    /// The hash was that of the former line: replaced, or to be replaced if the store was only read.
    pub former: u64,
    /// The row has no hash.
    pub without: u64,
    /// The row is of a table that is of no template of this catalogue: not looked at.
    pub elsewhere: u64,
    pub left: Vec<LeftHash>,
}

/// The hash of what a record was before 2.6.1, if `kept` is one: `lines` writes the lines of the record with the variables named in quotes.
fn former(kept: &str, needing: &BTreeSet<&str>, hash: impl Fn(&BTreeSet<&str>) -> Result<Option<Hashed>>) -> Result<bool> {
    let needing: Vec<&str> = needing.iter().copied().collect();
    // (all of them in quotes is the line of today)
    let choices: u32 = if needing.len() > MOST_VARIABLES { 1 } else { (1 << needing.len()) - 1 };
    for choice in 0..choices {
        let quoted = needing.iter().enumerate().filter(|(k, _)| choice >> k & 1 == 1).map(|(_, name)| *name).collect();
        if hash(&quoted)?.is_some_and(|h| h.hash == kept) {
            return Ok(true);
        }
    }
    Ok(false)
}

impl Store {
    /// Looks at every hash that the store keeps, and replaces those of a former line by those of the record's line, if `renewal` says so.
    /// For the keeper of the store: no principal is asked. To be done once, on a store that a version before 2.6.1 filled, after the catalogue
    /// is installed again; doing it again finds nothing more. The store may be in use: a hash is replaced only if it is still the one read.
    pub async fn renew_hashes(&self, renewal: Renewal) -> Result<Renewed> {
        let inner = &self.inner;
        let mut connection = inner.pool.get().await?;
        // (the Java service adds this column when it starts)
        let signatures = !connection.query("SELECT 1 FROM pg_attribute WHERE attrelid = to_regclass('record_index') AND attname = 'signature' AND NOT attisdropped", &[]).await?.is_empty();
        let rows_sql = format!(
            "SELECT id, table_name, key, hash ->> '{SHA3_512}', {} FROM record_index WHERE id > $1 ORDER BY id LIMIT $2",
            if signatures { "signature IS NOT NULL" } else { "false" }
        );
        let update = format!(
            "UPDATE record_index x SET hash = jsonb_set(x.hash, '{{{SHA3_512}}}', to_jsonb(u.computed)){} \
             FROM unnest($1::int[], $2::text[], $3::text[]) AS u(id, kept, computed) WHERE x.id = u.id AND x.hash ->> '{SHA3_512}' = u.kept",
            if signatures { ", signature = NULL" } else { "" }
        );
        let mut renewed = Renewed::default();
        let mut last = i32::MIN;
        loop {
            let rows = connection.query(&rows_sql, &[&last, &ROWS]).await?;
            let Some(end) = rows.last() else { return Ok(renewed) };
            last = end.get(0);
            let (mut indexes, mut kept_hashes, mut computed) = (Vec::new(), Vec::new(), Vec::new());
            for row in &rows {
                let (index, table, key, kept, signed): (i32, Option<String>, Option<i32>, Option<String>, bool) = (row.get(0), row.get(1), row.get(2), row.get(3), row.get(4));
                let Some(kept) = kept else {
                    renewed.without += 1;
                    continue;
                };
                let (Some(name), Some(id)) = (table.as_ref().and_then(|t| inner.by_table.get(t)), key) else {
                    renewed.elsewhere += 1;
                    continue;
                };
                // the elements of the record: one, itself, if its template is simple
                let (of, simple, elements): (&str, _, Vec<Vec<Value>>) = match &inner.catalogue.templates[name] {
                    Template::Simple(simple) => (name, simple, inner.read_simple(&mut connection, simple, id).await?.into_iter().collect()),
                    Template::Composite(composite) => {
                        let element = inner.catalogue.elements_of(composite);
                        (&composite.consists_of, element, inner.read_elements(&mut connection, composite, element, id).await?.into_iter().map(|(_, values)| values).collect())
                    }
                };
                let composite = matches!(inner.catalogue.templates[name], Template::Composite(_));
                let hash = |quoted: Option<&BTreeSet<&str>>| -> Result<Option<Hashed>> {
                    let lines = elements.iter().map(|values| line::line_quoting(of, simple, values, |variable| quoted.map_or(true, |q| q.contains(variable)))).collect::<std::result::Result<Vec<_>, _>>().map_err(unsupported)?;
                    Ok(if composite { line::hash_composite(id, name, &lines) } else { lines.first().map(|l| line::hash_simple(id, l)) })
                };
                let mut leave = |why| renewed.left.push(LeftHash { index, template: name.clone(), id, why });
                let Some(now) = hash(None)? else {
                    leave(Left::NoRecord);
                    continue;
                };
                if now.hash == kept {
                    renewed.current += 1;
                    continue;
                }
                let needing: BTreeSet<&str> = elements
                    .iter()
                    .flat_map(|values| simple.variables.iter().zip(values))
                    .filter(|(variable, value)| variable.logged && matches!(value, Value::Text(text) if line::needs_quotes(text)))
                    .map(|(variable, _)| variable.name.as_str())
                    .collect();
                if !former(&kept, &needing, |quoted| hash(Some(quoted)))? {
                    leave(Left::NotOfTheRecord);
                } else if signed && !renewal.drop_signatures {
                    leave(Left::Signed);
                } else {
                    renewed.former += 1;
                    indexes.push(index);
                    kept_hashes.push(kept);
                    computed.push(now.hash);
                }
            }
            if renewal.write && !indexes.is_empty() {
                connection.execute(&update, &[&indexes, &kept_hashes, &computed]).await?;
            }
        }
    }
}
