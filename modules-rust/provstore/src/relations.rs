//! The rows of the tables of PROV relations (`__PROV_DERIVATION`, `__PROV_USAGE`, …): for each record of a simple template, one row
//! for each relation that its template has between its variables. Written in the record's transaction, as the Java store does.

use crate::descriptor::Simple;
use crate::error::{Error, Result};
use crate::pool::Pooled;
use crate::value::Value;
use tokio_postgres::types::ToSql;

/// The kinds of relation that have a table, and the columns of their ends, in the order of the descriptor's positions.
/// The other kinds (attribution, influence, …) have none: nothing is written for them, as in the Java store.
pub(crate) const KINDS: &[(&str, &[&str])] = &[
    ("PROV_DERIVATION", &["generatedEntity", "usedEntity", "activity"]),
    ("PROV_GENERATION", &["entity", "activity"]),
    ("PROV_USAGE", &["activity", "entity"]),
    ("PROV_ASSOCIATION", &["activity", "agent", "plan"]),
    ("PROV_DELEGATION", &["delegate", "responsible", "activity"]),
    ("PROV_SPECIALIZATION", &["specificEntity", "generalEntity"]),
    ("PROV_MEMBERSHIP", &["collection", "entity"]),
];

pub(crate) fn ends(kind: &str) -> Option<&'static [&'static str]> {
    KINDS.iter().find(|(k, _)| *k == kind).map(|(_, ends)| *ends)
}

/// The table of a kind of relation.
pub(crate) fn table(kind: &str) -> String {
    format!("__{}", kind.to_lowercase())
}

/// The kinds of relation of a template that have a table.
pub(crate) fn kinds(simple: &Simple) -> impl Iterator<Item = (&String, &'static [&'static str])> {
    simple.relations.keys().filter_map(|kind| ends(kind).map(|e| (kind, e)))
}

/// Checks the relations of a template against its variables. A position is that of a variable, from 1, or -1 for an end that is absent.
pub(crate) fn check(template: &str, simple: &Simple) -> Result<()> {
    for (kind, ends) in kinds(simple) {
        for (label, positions) in &simple.relations[kind] {
            if positions.len() < ends.len() {
                return Err(Error::Catalogue(format!("{template}: the relation {kind} {label} has {} ends, and needs {}", positions.len(), ends.len())));
            }
            for &p in &positions[..ends.len()] {
                if p != -1 && usize::try_from(p).ok().and_then(|p| p.checked_sub(1)).and_then(|p| simple.variables.get(p)).is_none() {
                    return Err(Error::Catalogue(format!("{template}: the relation {kind} {label} has an end at position {p}, where the template has no variable")));
                }
            }
        }
    }
    Ok(())
}

/// The value of an end of a relation: an identifier, which the tables of relations hold as an integer. The variable may be a text
/// (a catalogue can have identifiers that are texts of digits): then its value must read as an integer. The Java store writes the
/// value as it is into its statement, which PostgreSQL then refuses unless it is a number; here the record is refused, in words.
fn end(simple: &Simple, values: &[Value], p: i32) -> Result<Option<i32>> {
    if p == -1 {
        return Ok(None);
    }
    let not_an_integer = |found: &dyn std::fmt::Display| {
        Error::Invalid(format!(
            "The variable {} is an end of a relation, in a record of template {}: its value must be an integer, and is {found}",
            simple.variables[(p - 1) as usize].name,
            simple.name
        ))
    };
    match &values[(p - 1) as usize] {
        Value::Null => Ok(None),
        Value::Int(i) => Ok(Some(*i)),
        Value::Long(l) => i32::try_from(*l).map(Some).map_err(|_| not_an_integer(l)),
        Value::Text(t) => match t.parse::<i32>() {
            Ok(i) if t.bytes().all(|b| b.is_ascii_digit() || b == b'-') => Ok(Some(i)),
            _ => Err(not_an_integer(&format_args!("{t:?}"))),
        },
        other => Err(not_an_integer(&format_args!("{other:?}"))),
    }
}

/// Whether the record gives no value to an end: nothing, or an empty text. False for an end that is absent.
fn empty(values: &[Value], p: i32) -> bool {
    if p == -1 {
        return false;
    }
    match &values[(p - 1) as usize] {
        Value::Null => true,
        Value::Text(t) => t.is_empty(),
        _ => false,
    }
}

/// Writes the rows of some records of one template: of a record, or of the elements of a composite. `values` are those of a
/// record, in the order of its variables. One statement for each kind of relation, whatever the number of records.
pub(crate) async fn write(connection: &mut Pooled, template: &str, simple: &Simple, records: &[(i32, &[Value])]) -> Result<()> {
    for (kind, ends) in kinds(simple) {
        // a column of numbers and a column of tables for each end, then the records' identifiers and the relations' labels
        let mut numbers: Vec<Vec<Option<i32>>> = vec![Vec::new(); ends.len()];
        let mut tables: Vec<Vec<Option<String>>> = vec![Vec::new(); ends.len()];
        let mut ids: Vec<i32> = Vec::new();
        let mut labels: Vec<&str> = Vec::new();
        for (id, values) in records {
            for (label, positions) in &simple.relations[kind] {
                let positions = &positions[..ends.len()];
                // nobody acts on behalf of nobody: no row without a delegate and a responsible
                if kind == "PROV_DELEGATION" && positions[..2].iter().any(|&p| empty(values, p)) {
                    continue;
                }
                for (k, &p) in positions.iter().enumerate() {
                    numbers[k].push(self::end(simple, values, p)?);
                    // the table of the end's variable; an empty text for a variable without table, nothing for an absent end
                    tables[k].push(if p == -1 { None } else { Some(simple.variables[(p - 1) as usize].table.clone().unwrap_or_default()) });
                }
                ids.push(*id);
                labels.push(label);
            }
        }
        if ids.is_empty() {
            continue;
        }
        let columns: String = ends.iter().map(|e| format!("{e}, {e}_rel, ")).collect();
        let (mut arrays, mut names) = (String::new(), String::new());
        let mut params: Vec<&(dyn ToSql + Sync)> = vec![&template];
        for end in 0..ends.len() {
            params.push(&numbers[end]);
            params.push(&tables[end]);
            arrays.push_str(&format!("${}::int[], ${}::text[], ", params.len() - 1, params.len()));
            names.push_str(&format!("n{end}, t{end}, "));
        }
        params.push(&ids);
        params.push(&labels);
        let sql = format!(
            "INSERT INTO {table} ({columns}template, template_id, rel) SELECT {names}$1::text, id, rel FROM unnest({arrays}${i}::int[], ${l}::text[]) AS u({names}id, rel)",
            table = table(kind),
            i = params.len() - 1,
            l = params.len()
        );
        connection.execute(&sql, &params).await?;
    }
    Ok(())
}
