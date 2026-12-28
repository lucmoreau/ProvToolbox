//! A bean, given as JSON, checked against its template and turned into what the insert functions take.
//!
//! No value is ever written into the text of a statement: a simple record's values are parameters, each sent as a text that
//! PostgreSQL converts to its column's type, and a composite's elements are one JSON parameter.

use crate::error::{Error, Result};
use provstore_api::descriptor::{Simple, Variable};
use serde_json::{Map, Value as Json};

/// The keys of a bean that are not variables of its template.
const IS_A: &str = "isA";
const ID: &str = "ID";

/// A value of a bean, checked against its variable.
enum Checked {
    Missing,
    Number(serde_json::Number),
    Bool(bool),
    Text(String),
}

/// The template cannot be recorded by this store: it has a value whose hash the store cannot compute as the Java store does.
pub(crate) fn supported(template: &str, simple: &Simple) -> Result<()> {
    for v in &simple.variables {
        let known = match v.java_type.as_str() {
            "Integer" | "Long" | "Double" | "Float" | "Boolean" => v.conversion.is_none(),
            "String" => matches!(v.conversion.as_deref(), Some("nullableTEXT" | "nonNullableTEXT" | "timestamptz")),
            _ => false,
        };
        if !known {
            return Err(Error::Unsupported(format!(
                "{template}: the variable {} is a {}{}, which this store does not record",
                v.name,
                v.java_type,
                v.conversion.as_deref().map(|c| format!(" stored as {c}")).unwrap_or_default()
            )));
        }
    }
    Ok(())
}

fn check(template: &str, v: &Variable, json: Option<&Json>) -> Result<Checked> {
    let wrong = |expected: &str, found: &Json| Error::Invalid(format!("{template}: {} is {found}, and must be {expected}", v.name));
    let json = match json {
        None | Some(Json::Null) => {
            if v.conversion.as_deref() == Some("nonNullableTEXT") {
                return Err(Error::Invalid(format!("{template}: {} is missing, and must be a text", v.name)));
            }
            return Ok(Checked::Missing);
        }
        Some(j) => j,
    };
    Ok(match v.java_type.as_str() {
        "Integer" => match json.as_i64() {
            Some(i) if i32::try_from(i).is_ok() => Checked::Number(i.into()),
            _ => return Err(wrong("an integer of 32 bits", json)),
        },
        "Long" => match json.as_i64() {
            Some(i) => Checked::Number(i.into()),
            None => return Err(wrong("an integer of 64 bits", json)),
        },
        "Double" | "Float" => match json {
            Json::Number(n) => Checked::Number(n.clone()),
            _ => return Err(wrong("a number", json)),
        },
        "Boolean" => match json {
            Json::Bool(b) => Checked::Bool(*b),
            _ => return Err(wrong("true or false", json)),
        },
        _ => match json {
            Json::String(s) => Checked::Text(s.clone()),
            _ => return Err(wrong("a text", json)),
        },
    })
}

/// The bean has no field but `isA`, `ID` and its template's variables.
fn known_fields(template: &str, simple: &Simple, bean: &Map<String, Json>) -> Result<()> {
    match bean.keys().find(|k| *k != IS_A && *k != ID && !simple.variables.iter().any(|v| v.name == **k)) {
        Some(unknown) => Err(Error::Invalid(format!("{template}: no variable {unknown}"))),
        None => Ok(()),
    }
}

/// The refusal of a record that gives no value to a variable that must have one, in the words of the Java store.
fn no_value(simple: &Simple, variable: &str) -> Error {
    Error::Invalid(format!("The variable {variable} has no value, in a record of template {}", simple.name))
}

/// Every compulsory variable of the template has a value in the bean; and, in an element of a composite, every variable that the
/// elements share has a token. In the order in which the Java store checks them.
fn compulsory(simple: &Simple, sharing: &[String], bean: &Map<String, Json>) -> Result<()> {
    let absent = |name: &str| matches!(bean.get(name), None | Some(Json::Null));
    if let Some(v) = simple.variables.iter().find(|v| v.compulsory && v.input && absent(&v.name)) {
        return Err(no_value(simple, &v.name));
    }
    match sharing.iter().find(|shared| absent(shared)) {
        Some(shared) => Err(no_value(simple, shared)),
        None => Ok(()),
    }
}

/// The variables that are parameters of a simple template's insert function, in their order.
pub(crate) fn parameters(simple: &Simple) -> impl Iterator<Item = &Variable> {
    simple.variables.iter().filter(|v| v.input && v.stored)
}

/// The values of a simple bean, as the texts of its insert function's parameters. A missing text is an empty one, as in the Java store.
pub(crate) fn simple_parameters(template: &str, simple: &Simple, bean: &Map<String, Json>) -> Result<Vec<Option<String>>> {
    known_fields(template, simple, bean)?;
    compulsory(simple, &[], bean)?;
    parameters(simple)
        .map(|v| {
            Ok(match check(template, v, bean.get(&v.name))? {
                Checked::Missing => (v.conversion.as_deref() == Some("nullableTEXT")).then(String::new),
                Checked::Number(n) => Some(n.to_string()),
                Checked::Bool(b) => Some(b.to_string()),
                Checked::Text(t) => Some(t),
            })
        })
        .collect()
}

/// An element of a composite, as the JSON object of its row type: its inputs, and the tokens of the outputs that elements share.
pub(crate) fn element(template: &str, simple: &Simple, sharing: &[String], bean: &Map<String, Json>) -> Result<Json> {
    known_fields(template, simple, bean)?;
    // (a token for each shared variable: the insert function joins the elements to the identifiers of their tokens, and an element
    // without one would be left out)
    compulsory(simple, sharing, bean)?;
    let mut row = Map::new();
    for v in simple.variables.iter().filter(|v| v.stored) {
        let given = (v.input || sharing.contains(&v.name)).then(|| bean.get(&v.name)).flatten();
        let value = match check(template, v, given)? {
            Checked::Missing if v.input && v.conversion.as_deref() == Some("nullableTEXT") => Json::String(String::new()),
            Checked::Missing => Json::Null,
            Checked::Number(n) => Json::Number(n),
            Checked::Bool(b) => Json::Bool(b),
            Checked::Text(t) => Json::String(t),
        };
        row.insert(v.sql.to_lowercase(), value);
    }
    Ok(Json::Object(row))
}
