//! Named queries: `.sql` files that the operator keeps on a path, asked for by name, with parameters.
//!
//! A file has `:name` placeholders, and may declare defaults in its header, a line each: `-- :depth default 100`. The Java service
//! writes each value into the text, as a quoted literal. This store finds the placeholders by the same reading of the text (a
//! literal, a comment and a cast `::` are passed over; a name matches whole), and **binds** the values instead. A value is bound as
//! text and converted, in the query, to the type that PostgreSQL deduces for its place, which is what PostgreSQL does with a quoted
//! literal: `:id` in `WHERE id = :id` is an integer, in both stores.
//!
//! The answer is that of the Java service: the names of the columns, then the rows.

use crate::error::{Error, Result};
use crate::pool::Pooled;
use crate::store::Store;
use crate::value::{java_double, java_float};
use serde_json::{Map, Value as Json};
use std::collections::HashMap;
use std::path::PathBuf;
use tokio_postgres::types::{FromSql, Type};

/// A value of an answer, of the types that the Java service answers as JSON.
#[derive(Debug, Clone, PartialEq)]
pub enum Cell {
    Null,
    Bool(bool),
    Int(i64),
    Float(f32),
    Double(f64),
    /// A `numeric`, in the digits that the Java service writes (`12.50`, `1E-8`), or `NaN`.
    Decimal(String),
    Text(String),
    /// A `timestamptz`, a `timestamp` or a `date`: milliseconds since 1970, a `timestamp` and a `date` being read as UTC.
    Millis(i64),
    /// A `json` or a `jsonb`, as its text.
    Json { binary: bool, text: String },
    Bytes(Vec<u8>),
}

/// The answer of a named query.
#[derive(Debug, Clone, PartialEq)]
pub struct Table {
    pub columns: Vec<String>,
    pub rows: Vec<Vec<Cell>>,
}

fn jackson_string(text: &str, out: &mut String) {
    out.push('"');
    for c in text.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            '\u{8}' => out.push_str("\\b"),
            '\u{c}' => out.push_str("\\f"),
            c if (c as u32) < 0x20 => out.push_str(&format!("\\u{:04X}", c as u32)),
            c => out.push(c),
        }
    }
    out.push('"');
}

fn base64(bytes: &[u8]) -> String {
    const ALPHABET: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::new();
    for chunk in bytes.chunks(3) {
        let n = (u32::from(chunk[0]) << 16) | (u32::from(*chunk.get(1).unwrap_or(&0)) << 8) | u32::from(*chunk.get(2).unwrap_or(&0));
        for k in 0..4 {
            if k <= chunk.len() {
                out.push(ALPHABET[((n >> (18 - 6 * k)) & 63) as usize] as char);
            } else {
                out.push('=');
            }
        }
    }
    out
}

impl Cell {
    fn write(&self, out: &mut String) {
        match self {
            Cell::Null => out.push_str("null"),
            Cell::Bool(b) => out.push_str(if *b { "true" } else { "false" }),
            Cell::Int(i) => out.push_str(&i.to_string()),
            // a number that JSON has no form for is a text, as in the Java service
            Cell::Float(f) if !f.is_finite() => jackson_string(&java_float(*f), out),
            Cell::Float(f) => out.push_str(&java_float(*f)),
            Cell::Double(d) if !d.is_finite() => jackson_string(&java_double(*d), out),
            Cell::Double(d) => out.push_str(&java_double(*d)),
            Cell::Decimal(d) if d.as_bytes().last().is_some_and(u8::is_ascii_digit) => out.push_str(d),
            Cell::Decimal(d) => jackson_string(d, out),
            Cell::Text(t) => jackson_string(t, out),
            Cell::Millis(m) => out.push_str(&m.to_string()),
            // the Java service answers the JDBC driver's object for a JSON value, with these three properties
            Cell::Json { binary, text } => {
                out.push_str(if *binary { "{\"type\":\"jsonb\",\"value\":" } else { "{\"type\":\"json\",\"value\":" });
                jackson_string(text, out);
                out.push_str(",\"null\":true}");
            }
            Cell::Bytes(b) => jackson_string(&base64(b), out),
        }
    }

    /// The value as JSON. A decimal with more digits than a double holds loses them here, and not in [`Table::body`].
    pub fn to_json(&self) -> Json {
        let mut text = String::new();
        self.write(&mut text);
        serde_json::from_str(&text).unwrap_or(Json::Null)
    }
}

impl Table {
    /// The answer as the Java service writes it, character for character: an array, of the array of the columns' names, then of
    /// an array for each row.
    pub fn body(&self) -> String {
        let mut out = String::from("[[");
        for (k, column) in self.columns.iter().enumerate() {
            if k > 0 {
                out.push(',');
            }
            jackson_string(column, &mut out);
        }
        out.push(']');
        for row in &self.rows {
            out.push_str(",[");
            for (k, cell) in row.iter().enumerate() {
                if k > 0 {
                    out.push(',');
                }
                cell.write(&mut out);
            }
            out.push(']');
        }
        out.push(']');
        out
    }

    /// The rows as objects by column; of two columns of one name, the last.
    pub fn objects(&self) -> Vec<Json> {
        self.rows.iter().map(|row| Json::Object(self.columns.iter().cloned().zip(row.iter().map(Cell::to_json)).collect::<Map<_, _>>())).collect()
    }
}

/// `BigDecimal.toString` of a `numeric` in PostgreSQL's binary form.
fn decimal(raw: &[u8]) -> Option<String> {
    let field = |k: usize| raw.get(2 * k..2 * k + 2).map(|b| i16::from_be_bytes([b[0], b[1]]));
    let (count, weight, sign, scale) = (field(0)? as usize, i32::from(field(1)?), field(2)? as u16, field(3)? as usize);
    match sign {
        0xC000 => return Some("NaN".into()),
        0xD000 => return Some("Infinity".into()),
        0xF000 => return Some("-Infinity".into()),
        _ => {}
    }
    let digit = |k: i32| if k >= 0 && (k as usize) < count { field(4 + k as usize).map(|d| d as u32) } else { Some(0) };
    // the group of exponent e, in base 10,000, is the digit of index weight - e; the digits before the point, then `scale` after it
    let mut unscaled = String::new();
    for e in (0..=weight).rev() {
        unscaled.push_str(&format!("{:04}", digit(weight - e)?));
    }
    let mut fraction = String::new();
    let mut e = -1;
    while fraction.len() < scale {
        fraction.push_str(&format!("{:04}", digit(weight - e)?));
        e -= 1;
    }
    fraction.truncate(scale);
    unscaled.push_str(&fraction);
    let digits = unscaled.trim_start_matches('0');
    let digits = if digits.is_empty() { "0" } else { digits };
    let negative = sign == 0x4000 && digits != "0";
    let adjusted = digits.len() as i64 - 1 - scale as i64;
    let mut out = String::from(if negative { "-" } else { "" });
    if scale == 0 {
        out.push_str(digits);
    } else if adjusted >= -6 {
        if digits.len() > scale {
            out.push_str(&digits[..digits.len() - scale]);
            out.push('.');
            out.push_str(&digits[digits.len() - scale..]);
        } else {
            out.push_str("0.");
            out.push_str(&"0".repeat(scale - digits.len()));
            out.push_str(digits);
        }
    } else {
        out.push_str(&digits[..1]);
        if digits.len() > 1 {
            out.push('.');
            out.push_str(&digits[1..]);
        }
        out.push_str(&format!("E{adjusted}"));
    }
    Some(out)
}

const MICROS_1970_TO_2000: i64 = 946_684_800_000_000;

fn supported(ty: &Type) -> bool {
    [
        Type::BOOL, Type::INT2, Type::INT4, Type::INT8, Type::OID, Type::FLOAT4, Type::FLOAT8, Type::NUMERIC, Type::TEXT, Type::VARCHAR, Type::BPCHAR,
        Type::NAME, Type::UNKNOWN, Type::TIMESTAMP, Type::TIMESTAMPTZ, Type::DATE, Type::TIME, Type::JSON, Type::JSONB, Type::UUID, Type::BYTEA,
    ]
    .contains(ty)
}

impl<'a> FromSql<'a> for Cell {
    fn from_sql(ty: &Type, raw: &'a [u8]) -> std::result::Result<Cell, Box<dyn std::error::Error + Sync + Send>> {
        let short = || -> Box<dyn std::error::Error + Sync + Send> { format!("a value of type {ty} that is not one").into() };
        let fixed = |n: usize| raw.get(..n).filter(|_| raw.len() == n).ok_or_else(short);
        Ok(match *ty {
            Type::BOOL => Cell::Bool(fixed(1)?[0] != 0),
            Type::INT2 => Cell::Int(i16::from_be_bytes(fixed(2)?.try_into()?).into()),
            Type::INT4 => Cell::Int(i32::from_be_bytes(fixed(4)?.try_into()?).into()),
            Type::OID => Cell::Int(u32::from_be_bytes(fixed(4)?.try_into()?).into()),
            Type::INT8 => Cell::Int(i64::from_be_bytes(fixed(8)?.try_into()?)),
            Type::FLOAT4 => Cell::Float(f32::from_be_bytes(fixed(4)?.try_into()?)),
            Type::FLOAT8 => Cell::Double(f64::from_be_bytes(fixed(8)?.try_into()?)),
            Type::NUMERIC => Cell::Decimal(decimal(raw).ok_or_else(short)?),
            Type::TIMESTAMP | Type::TIMESTAMPTZ => Cell::Millis((i64::from_be_bytes(fixed(8)?.try_into()?).checked_add(MICROS_1970_TO_2000).ok_or_else(short)?).div_euclid(1000)),
            Type::DATE => Cell::Millis((i64::from(i32::from_be_bytes(fixed(4)?.try_into()?)) + 10_957) * 86_400_000),
            Type::TIME => {
                let seconds = i64::from_be_bytes(fixed(8)?.try_into()?).div_euclid(1_000_000);
                Cell::Text(format!("{:02}:{:02}:{:02}", seconds / 3600, seconds / 60 % 60, seconds % 60))
            }
            Type::JSON => Cell::Json { binary: false, text: std::str::from_utf8(raw)?.to_string() },
            Type::JSONB => Cell::Json { binary: true, text: std::str::from_utf8(raw.get(1..).ok_or_else(short)?)?.to_string() },
            Type::UUID => {
                let hex: String = fixed(16)?.iter().map(|b| format!("{b:02x}")).collect();
                Cell::Text(format!("{}-{}-{}-{}-{}", &hex[..8], &hex[8..12], &hex[12..16], &hex[16..20], &hex[20..]))
            }
            Type::BYTEA => Cell::Bytes(raw.to_vec()),
            _ => Cell::Text(std::str::from_utf8(raw)?.to_string()),
        })
    }

    fn from_sql_null(_: &Type) -> std::result::Result<Cell, Box<dyn std::error::Error + Sync + Send>> {
        Ok(Cell::Null)
    }

    fn accepts(ty: &Type) -> bool {
        supported(ty)
    }
}

/// A piece of the text of a query.
#[derive(Debug, PartialEq)]
enum Piece {
    Text(String),
    /// `:name`, where the name has a value.
    Parameter(String),
}

/// A query's text, read as the Java service reads it.
#[derive(Debug)]
pub(crate) struct Reading {
    pieces: Vec<Piece>,
    /// The names that look like parameters and have no value: left in the text, as the Java service leaves them.
    pub(crate) without_value: Vec<String>,
}

fn is_word(c: char) -> bool {
    c.is_alphanumeric() || c == '_'
}

/// The defaults that a query declares: lines `-- :name default value`, from the first column, the value being one word.
pub(crate) fn defaults(sql: &str) -> Vec<(String, String)> {
    let mut found = Vec::new();
    for line in sql.lines() {
        let Some(rest) = line.strip_prefix("--") else { continue };
        let Some(rest) = rest.trim_start().strip_prefix(':') else { continue };
        let name: String = rest.chars().take_while(|c| c.is_ascii_alphanumeric() || *c == '_').collect();
        let rest = &rest[name.len()..];
        let Some(after) = rest.trim_start().strip_prefix("default") else { continue };
        let value = after.trim();
        // a blank after the name and after `default`, and one word of value
        if !name.is_empty() && rest.starts_with(char::is_whitespace) && after.starts_with(char::is_whitespace) && !value.is_empty() && !value.contains(char::is_whitespace) {
            found.push((name, value.to_string()));
        }
    }
    found
}

/// How the refusal of a query that wrote begins; a query asked by its name is named in it.
const TRIED_TO_WRITE: &str = "the query tried to write";

/// The line by which a query declares that it makes temporary tables.
pub const TEMPORARY_TABLES: &str = "@temporary-tables";

/// Whether a query declares that it makes temporary tables, by a line of its own: `-- @temporary-tables`. A comment to the Java
/// service, which runs every query in a transaction that may write.
pub(crate) fn temporary_tables(sql: &str) -> bool {
    sql.lines().any(|line| line.strip_prefix("--").is_some_and(|rest| rest.trim() == TEMPORARY_TABLES))
}

/// The pieces of a query: its text, and the placeholders of the names that have a value.
pub(crate) fn read(sql: &str, has_value: &dyn Fn(&str) -> bool) -> Reading {
    let chars: Vec<char> = sql.chars().collect();
    let (mut pieces, mut text, mut without_value) = (Vec::new(), String::new(), Vec::new());
    let n = chars.len();
    let mut i = 0;
    let through = |text: &mut String, from: usize, to: usize| text.extend(&chars[from..to.min(n)]);
    while i < n {
        let (c, next) = (chars[i], chars.get(i + 1).copied());
        if c == '\'' {
            // a literal, through its closing quote; '' is a quote within it
            let mut j = i + 1;
            while j < n {
                if chars[j] == '\'' {
                    if chars.get(j + 1) == Some(&'\'') {
                        j += 2;
                        continue;
                    }
                    break;
                }
                j += 1;
            }
            through(&mut text, i, j + 1);
            i = (j + 1).min(n);
        } else if c == '-' && next == Some('-') {
            let j = (i..n).find(|&j| chars[j] == '\n').unwrap_or(n);
            through(&mut text, i, j);
            i = j;
        } else if c == '/' && next == Some('*') {
            let j = (i + 2..n.saturating_sub(1)).find(|&j| chars[j] == '*' && chars[j + 1] == '/').map_or(n, |j| j + 2);
            through(&mut text, i, j);
            i = j;
        } else if c == ':' && next == Some(':') {
            text.push_str("::");
            i += 2;
        } else if c == ':' {
            let j = (i + 1..n).find(|&j| !is_word(chars[j])).unwrap_or(n);
            let name: String = chars[i + 1..j].iter().collect();
            if !name.is_empty() && has_value(&name) {
                pieces.push(Piece::Text(std::mem::take(&mut text)));
                pieces.push(Piece::Parameter(name));
            } else {
                if !name.is_empty() && !without_value.contains(&name) {
                    without_value.push(name);
                }
                through(&mut text, i, j);
            }
            i = j;
        } else {
            text.push(c);
            i += 1;
        }
    }
    pieces.push(Piece::Text(text));
    Reading { pieces, without_value }
}

impl Reading {
    /// The names of the placeholders, one for each place.
    fn places(&self) -> Vec<&str> {
        self.pieces.iter().filter_map(|p| if let Piece::Parameter(name) = p { Some(name.as_str()) } else { None }).collect()
    }

    /// The text with each place written by `place`, which is given its number from 1.
    fn text(&self, place: &dyn Fn(usize) -> String) -> String {
        let (mut out, mut k) = (String::new(), 0);
        for piece in &self.pieces {
            match piece {
                Piece::Text(t) => out.push_str(t),
                Piece::Parameter(_) => {
                    k += 1;
                    out.push_str(&place(k));
                }
            }
        }
        out
    }
}

/// A parameter's value as the Java service reads it from the request: a text; a number or a boolean, in Java's writing of it.
fn text_of(name: &str, value: &Json) -> Result<Option<String>> {
    Ok(match value {
        Json::Null => None,
        Json::String(s) => Some(s.clone()),
        Json::Bool(b) => Some(b.to_string()),
        Json::Number(n) if n.is_f64() => Some(java_double(n.as_f64().unwrap_or_default())),
        Json::Number(n) => Some(n.to_string()),
        Json::Array(_) | Json::Object(_) => return Err(Error::Invalid(format!("the parameter {name} is not a text, a number or a boolean"))),
    })
}

fn quoted(name: &str) -> String {
    format!("\"{}\"", name.replace('"', "\"\""))
}

impl Store {
    fn query_paths(&self) -> Result<&[PathBuf]> {
        self.inner.queries.as_deref().ok_or_else(|| Error::NoSuchQuery("Query service is disabled".into()))
    }

    /// The names of the queries: the `.sql` files of the configured path, in order of name. None if the store has no path.
    pub fn queries(&self) -> Vec<String> {
        let mut names = std::collections::BTreeSet::new();
        for directory in self.inner.queries.as_deref().unwrap_or_default() {
            for entry in std::fs::read_dir(directory).into_iter().flatten().flatten() {
                if let Some(name) = entry.file_name().to_str().and_then(|f| f.strip_suffix(".sql")) {
                    if !name.starts_with('.') && entry.path().is_file() {
                        names.insert(name.to_string());
                    }
                }
            }
        }
        names.into_iter().collect()
    }

    /// The text of a query: of the first file of its name on the path.
    pub fn query_text(&self, name: &str) -> Result<String> {
        let paths = self.query_paths()?;
        // the name of a file of the path, and not a way out of it
        let plain = !name.is_empty() && !name.starts_with('.') && name.chars().all(|c| c.is_alphanumeric() || "_-. ".contains(c));
        paths
            .iter()
            .filter(|_| plain)
            .map(|directory| directory.join(format!("{name}.sql")))
            .find(|file| file.is_file())
            .and_then(|file| std::fs::read_to_string(&file).map_err(|e| log::warn!("the query {} cannot be read: {e}", file.display())).ok())
            .ok_or_else(|| Error::NoSuchQuery(format!("Query not found: {name}.sql")))
    }

    /// A named query, with its parameters: texts, numbers, booleans; null for no value. A parameter that is not given has the
    /// default that the query declares. The query is run in a transaction that can write nothing.
    pub async fn query(&self, name: &str, parameters: &Map<String, Json>) -> Result<Table> {
        let sql = self.query_text(name)?;
        self.query_sql(&sql, parameters).await.map_err(|e| match e {
            Error::Database { sqlstate, message } => Error::Database { sqlstate, message: format!("in the query {name}: {message}") },
            Error::Unsupported(message) if message.starts_with(TRIED_TO_WRITE) => Error::Unsupported(format!("the query {name}{}", &message["the query".len()..])),
            other => other,
        })
    }

    /// A query from its text, as [`Store::query`] runs the text of a file.
    pub async fn query_sql(&self, sql: &str, parameters: &Map<String, Json>) -> Result<Table> {
        // the values: those given; and the declared default for a parameter that is not given, or given without value
        let mut values: HashMap<String, Option<String>> = HashMap::new();
        for (name, value) in parameters {
            values.insert(name.clone(), text_of(name, value)?);
        }
        for (name, default) in defaults(sql) {
            let value = values.entry(name).or_default();
            if value.is_none() {
                *value = Some(default);
            }
        }
        let reading = read(sql, &|name| values.contains_key(name));
        let places = reading.places();
        let bound: Vec<Option<&str>> = places.iter().map(|name| values[*name].as_deref()).collect();

        let mut connection = self.inner.pool.get().await?;
        let explain = |e: tokio_postgres::Error| -> Error {
            let syntax = e.as_db_error().is_some_and(|d| d.code().code() == "42601");
            match Error::from(e) {
                Error::Database { sqlstate, message } if syntax && !reading.without_value.is_empty() => Error::Invalid(format!(
                    "{message}; the query has :{}, with no value given and no default declared",
                    reading.without_value.join(", :")
                )),
                // PostgreSQL refuses a write in a transaction that is read only: creating a temporary table is one
                Error::Database { sqlstate: Some(state), message } if state == "25006" => Error::Unsupported(format!(
                    "{TRIED_TO_WRITE} ({message}), and a query is run in a transaction that is read only. A query that makes temporary tables says so by a line \
                     `-- {TEMPORARY_TABLES}`: it is then run in a transaction that may write, and that is rolled back at its end"
                )),
                other => other,
            }
        };
        let text = self.typed(&mut connection, &reading, places.len()).await.map_err(explain)?;
        let statement = connection.statement(&text).await.map_err(explain)?;
        if let Some(column) = statement.columns().iter().find(|c| !supported(c.type_())) {
            return Err(Error::Unsupported(format!(
                "the column {} is of type {}, which this store does not answer: convert it in the query, to text for instance",
                column.name(),
                column.type_()
            )));
        }
        let arguments: Vec<&(dyn tokio_postgres::types::ToSql + Sync)> = bound.iter().map(|v| v as &(dyn tokio_postgres::types::ToSql + Sync)).collect();
        // Read only, so that a query cannot change the store. PostgreSQL has no transaction that may write temporary tables only:
        // a query that declares them is run in one that may write, and nothing of it stays, since it is rolled back (T75 for
        // what a rollback does not undo).
        connection.batch(if temporary_tables(sql) { "BEGIN" } else { "BEGIN READ ONLY" }).await?;
        connection.discard = true;
        let rows = connection.try_query(&text, &arguments).await;
        connection.batch("ROLLBACK").await?;
        connection.discard = false;
        let rows = rows.map_err(explain)?;
        let columns: Vec<String> = statement.columns().iter().map(|c| c.name().to_string()).collect();
        let rows = rows
            .iter()
            .map(|row| (0..columns.len()).map(|k| row.try_get::<_, Cell>(k).map_err(|e| Error::Unsupported(format!("the column {}: {e}", columns[k])))).collect::<Result<Vec<_>>>())
            .collect::<Result<Vec<_>>>()?;
        Ok(Table { columns, rows })
    }

    /// The text to run: each place a bound text, converted to the type that PostgreSQL deduces for the place when it is left open.
    async fn typed(&self, connection: &mut Pooled, reading: &Reading, places: usize) -> std::result::Result<String, tokio_postgres::Error> {
        let open = reading.text(&|k| format!("${k}"));
        if let Some(text) = self.inner.named.lock().expect("the lock of the named queries").get(&open) {
            return Ok(text.clone());
        }
        // a place of which nothing says the type is a text, as a literal is: PostgreSQL names such a place, one at a time
        let mut texts = vec![false; places];
        let types = loop {
            let attempt = reading.text(&|k| if texts[k - 1] { format!("${k}::text") } else { format!("${k}") });
            match connection.prepare(&attempt).await {
                Ok(statement) => break statement.params().to_vec(),
                Err(e) => {
                    let undetermined = e.as_db_error().filter(|d| d.code().code() == "42P18").and_then(|d| {
                        let message = d.message();
                        let digits: String = message[message.find('$')? + 1..].chars().take_while(char::is_ascii_digit).collect();
                        digits.parse::<usize>().ok().filter(|k| (1..=places).contains(k) && !texts[k - 1])
                    });
                    match undetermined {
                        Some(k) => texts[k - 1] = true,
                        None => return Err(e),
                    }
                }
            }
        };
        let text = reading.text(&|k| match &types[k - 1] {
            ty if *ty == Type::TEXT || texts[k - 1] => format!("${k}::text"),
            ty => format!("CAST(${k}::text AS {}.{})", quoted(ty.schema()), quoted(ty.name())),
        });
        self.inner.named.lock().expect("the lock of the named queries").insert(open, text.clone());
        Ok(text)
    }
}

/// The parameters of a query from pairs of a name and a value.
pub fn parameters<const N: usize>(pairs: [(&str, Json); N]) -> Map<String, Json> {
    pairs.into_iter().map(|(name, value)| (name.to_string(), value)).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_text_of_a_query_is_read_as_the_java_service_reads_it() {
        let given = |name: &str| ["a", "tenant", "x_1"].contains(&name);
        let reading = read("select :a, ':a', :a::int, x::text -- :a\n, /* :a */ :tenantFilter, :tenant, :x_1+1, a[1:n], ':", &given);
        assert_eq!(reading.places(), ["a", "a", "tenant", "x_1"]);
        assert_eq!(reading.without_value, ["tenantFilter", "n"]);
        assert_eq!(reading.text(&|k| format!("${k}")), "select $1, ':a', $2::int, x::text -- :a\n, /* :a */ :tenantFilter, $3, $4+1, a[1:n], ':");
        assert_eq!(read("/* :a", &given).places(), [] as [&str; 0]);
        assert_eq!(read("x 'it''s :a' :a", &given).places(), ["a"]);
        assert_eq!(read(":", &given).text(&|_| String::new()), ":");
    }

    /// The text that the Java service would run: each place a quoted literal, from this module's reading of the text.
    fn substituted(sql: &str, given: &[(&str, Option<&str>)]) -> String {
        let mut values: HashMap<String, Option<String>> = given.iter().map(|(k, v)| (k.to_string(), v.map(String::from))).collect();
        for (name, default) in defaults(sql) {
            let value = values.entry(name).or_default();
            if value.is_none() {
                *value = Some(default);
            }
        }
        let reading = read(sql, &|name| values.contains_key(name));
        let places = reading.places();
        reading.text(&|k| values[places[k - 1]].as_ref().map_or("NULL".into(), |v| format!("'{}'", v.replace('\'', "''"))))
    }

    /// The cases of the Java service's `QuerySubstitutionTest`, with its expected texts.
    #[test]
    fn the_cases_of_the_java_test_of_substitution() {
        assert_eq!(
            substituted("SELECT * FROM t WHERE a = :a AND b = :b", &[("a", Some("x :b y")), ("b", Some("') OR 1=1 OR ('"))]),
            "SELECT * FROM t WHERE a = 'x :b y' AND b = ''') OR 1=1 OR ('''"
        );
        assert_eq!(
            substituted("WHERE tenant = :tenant AND f = :tenantFilter AND d = :sinceDays AND s = :since", &[("tenant", Some("silubi")), ("tenantFilter", Some("F")), ("since", Some("S")), ("sinceDays", Some("30"))]),
            "WHERE tenant = 'silubi' AND f = 'F' AND d = '30' AND s = 'S'"
        );
        assert_eq!(substituted("WHERE a = :a AND b = :b", &[("b", Some("2 :a")), ("a", Some("1 :b"))]), "WHERE a = '1 :b' AND b = '2 :a'");
        let sql = "-- :since default 30\nSELECT 1 /* :since here */ FROM t WHERE e LIKE ':res.partner:%' AND s = :since AND r = :res";
        assert_eq!(substituted(sql, &[("res", Some("R"))]), "-- :since default 30\nSELECT 1 /* :since here */ FROM t WHERE e LIKE ':res.partner:%' AND s = '30' AND r = 'R'");
        assert_eq!(substituted("SELECT :x::text, y::int, 'a'::text FROM t WHERE x = :x", &[("x", Some("1"))]), "SELECT '1'::text, y::int, 'a'::text FROM t WHERE x = '1'");
        assert_eq!(substituted("WHERE n = :n AND v IS :v", &[("n", Some("O'Brien")), ("v", None)]), "WHERE n = 'O''Brien' AND v IS NULL");
        assert_eq!(substituted("WHERE a = :a", &[("a", Some("'; DROP TABLE t; --"))]), "WHERE a = '''; DROP TABLE t; --'");
        assert_eq!(substituted("SELECT :nobody, 'x' FROM t WHERE a = :a", &[("a", Some("A"))]), "SELECT :nobody, 'x' FROM t WHERE a = 'A'");
        assert_eq!(substituted("SELECT :nobody", &[]), "SELECT :nobody");
        let sql = "-- :tenant default all\n-- :since default 1970-01-01\nWHERE t = :tenant AND s = :since";
        assert_eq!(substituted(sql, &[("tenant", Some("silubi"))]), "-- :tenant default all\n-- :since default 1970-01-01\nWHERE t = 'silubi' AND s = '1970-01-01'");
    }

    #[test]
    fn defaults_are_declared_a_line_each() {
        let sql = "-- :id default 1\n--:t   default   none  \n  -- :indented default 1\n-- :two default a b\n-- :none default\nselect 1 -- :late default 2\n-- :depth default 100";
        assert_eq!(defaults(sql), [("id".to_string(), "1".to_string()), ("t".into(), "none".into()), ("depth".into(), "100".into())]);
    }

    #[test]
    fn temporary_tables_are_declared_by_a_line() {
        assert!(temporary_tables("-- The state\n--   @temporary-tables  \nselect * from f()"));
        assert!(temporary_tables("select 1\n--@temporary-tables"));
        for sql in ["select 1", "-- uses @temporary-tables here\nselect 1", "select '\n@temporary-tables'", "  -- @temporary-tables\nselect 1", "select 1 -- @temporary-tables"] {
            assert!(!temporary_tables(sql), "{sql}");
        }
    }

    #[test]
    fn a_numeric_is_written_as_java_writes_it() {
        // (digits, weight, sign, scale): 12.50; 1E-8; 1000; -0.5; 0.000; 100000000000000000000; NaN
        let raw = |digits: &[i16], weight: i16, sign: u16, scale: i16| -> Vec<u8> {
            let mut out = Vec::new();
            for field in [digits.len() as i16, weight, sign as i16, scale] {
                out.extend(field.to_be_bytes());
            }
            digits.iter().for_each(|d| out.extend(d.to_be_bytes()));
            out
        };
        assert_eq!(decimal(&raw(&[12, 5000], 0, 0, 2)).unwrap(), "12.50");
        assert_eq!(decimal(&raw(&[1], -2, 0, 8)).unwrap(), "1E-8");
        assert_eq!(decimal(&raw(&[1000], 0, 0, 0)).unwrap(), "1000");
        assert_eq!(decimal(&raw(&[5000], -1, 0x4000, 1)).unwrap(), "-0.5");
        assert_eq!(decimal(&raw(&[], 0, 0, 3)).unwrap(), "0.000");
        assert_eq!(decimal(&raw(&[1], 5, 0, 0)).unwrap(), "100000000000000000000");
        assert_eq!(decimal(&raw(&[], 0, 0xC000, 0)).unwrap(), "NaN");
        assert_eq!(decimal(&raw(&[1234, 5678], -3, 0, 20)).unwrap(), "1.23456780000E-9");
        assert_eq!(base64(b"ab"), "YWI=");
        assert_eq!(base64(b"abcd"), "YWJjZA==");
    }
}
