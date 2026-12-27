//! The line of a record, and its digest.
//!
//! A record's line is its template's name and its values, in the order of the record, separated by commas; a text that has a comma,
//! a double quote or a line break is in double quotes, its own doubled. A missing value, an empty text, and a value that a privacy
//! annotation keeps out of the line are an empty field. The digest of a record is the SHA3-512 of its identifier, a comma, and its
//! line; of a composite of several elements, of `id,template,count` and then the line of each element on a line of its own.
//!
//! These are the lines and the digests of the Java store, to the letter: a record has one digest, whichever store keeps it.

use crate::sha3::sha3_512_hex;
use crate::value::{Value, ValueError};
use provstore_api::descriptor::Simple;

/// The name of the digest, as the store keeps it with a record: `{"SHA3-512": ...}`.
pub const SHA3_512: &str = "SHA3-512";

/// Whether a text is in double quotes in a line.
pub(crate) fn needs_quotes(text: &str) -> bool {
    text.contains([',', '"', '\n', '\r'])
}

/// A text as a field of a line.
pub fn escape(text: &str) -> std::borrow::Cow<'_, str> {
    if needs_quotes(text) {
        format!("\"{}\"", text.replace('"', "\"\"")).into()
    } else {
        text.into()
    }
}

/// The line of a record of a simple template, whose fully qualified name is `template`; `values` are in the order of its variables.
pub fn line(template: &str, simple: &Simple, values: &[Value]) -> Result<String, ValueError> {
    line_quoting(template, simple, values, |_| true)
}

/// The same, with quotes for the texts of some variables only, by their names: the line of a version before 2.6.1.
pub(crate) fn line_quoting(template: &str, simple: &Simple, values: &[Value], quotes: impl Fn(&str) -> bool) -> Result<String, ValueError> {
    assert_eq!(values.len(), simple.variables.len(), "{template}: a value for each variable");
    let mut line = String::from(template);
    for (variable, value) in simple.variables.iter().zip(values) {
        line.push(',');
        if !variable.logged {
            continue;
        }
        match value {
            Value::Text(text) if quotes(&variable.name) => line.push_str(&escape(text)),
            Value::Text(text) => line.push_str(text),
            other => {
                if let Some(text) = other.text()? {
                    line.push_str(&text);
                }
            }
        }
    }
    Ok(line)
}

/// What is hashed for a record, and its digest.
#[derive(Debug, Clone, PartialEq)]
pub struct Hashed {
    /// The text that is hashed.
    pub csv: String,
    /// Its SHA3-512, in hexadecimal.
    pub hash: String,
}

impl Hashed {
    fn of(csv: String) -> Hashed {
        let hash = sha3_512_hex(csv.as_bytes());
        Hashed { csv, hash }
    }

    /// The digest as the store keeps it with the record.
    pub fn record(&self) -> String {
        format!("{{\"{SHA3_512}\":\"{}\"}}", self.hash)
    }
}

/// The digest of the record `id` of a simple template.
pub fn hash_simple(id: i32, line: &str) -> Hashed {
    Hashed::of(format!("{id},{line}"))
}

/// The digest of the composite `id`, from the lines of its elements, in their order; none for a composite without element.
/// A composite of one element has the digest of that element alone, under the composite's identifier, as in the Java store.
pub fn hash_composite(id: i32, template: &str, lines: &[String]) -> Option<Hashed> {
    match lines {
        [] => None,
        [one] => Some(hash_simple(id, one)),
        several => {
            let mut csv = format!("{id},{template},{}", several.len());
            for line in several {
                csv.push('\n');
                csv.push_str(line);
            }
            Some(Hashed::of(csv))
        }
    }
}
