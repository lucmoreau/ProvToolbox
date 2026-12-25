//! What the builders generated for a catalogue's templates share: the trait by which a service asks for the document of a record, and
//! the functions that the generated code calls.

use crate::context::Context;
use crate::error::ModelError;
use crate::factory::Datum;
use crate::model::{Document, QualifiedName};
use serde::de::{Deserialize, DeserializeOwned};
use std::fmt;

/// The values of a record, by the names of the template's variables
pub type Values = serde_json::Map<String, serde_json::Value>;

/// The documents of a catalogue: implemented by the crate that the template compiler generates for it
pub trait Documents: Send + Sync {
    /// The document of a record of a template, named in full: the template, with the values in the place of its variables
    fn document(&self, template: &str, values: &Values, cx: &Context) -> Result<Document, DocumentError>;

    /// The name that a variable of a template gives to an entity, an activity or an agent of the record's document; none if the
    /// variable has no value, and an error if it is not a variable that gives a name
    fn name(&self, template: &str, values: &Values, variable: &str, cx: &Context) -> Result<Option<QualifiedName>, DocumentError>;
}

/// Why a record has no document. The message names the variable, and never holds its value, so that it can be logged.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum DocumentError {
    /// The catalogue has no builder for this template
    UnknownTemplate,
    /// This is not a variable that names a node
    NotAName(String),
    /// The value of this variable is not of its type
    WrongType(String),
    /// This variable has no value, and the document cannot be made without it
    Missing(String),
    /// The value of this variable cannot be used where the template has it
    Refused(String, ModelError),
    /// A statement cannot be made
    Statement(ModelError),
}

impl fmt::Display for DocumentError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            DocumentError::UnknownTemplate => write!(f, "the catalogue makes no document for this template"),
            DocumentError::NotAName(variable) => write!(f, "{variable} is not a variable of this template that names an entity, an activity or an agent"),
            DocumentError::WrongType(variable) => write!(f, "the value of {variable} is not of the type of this variable"),
            DocumentError::Missing(variable) => write!(f, "{variable} has no value, and the document needs one"),
            DocumentError::Refused(variable, error) => write!(f, "the value of {variable} cannot be used: {error}"),
            DocumentError::Statement(error) => write!(f, "{error}"),
        }
    }
}

impl std::error::Error for DocumentError {}

impl From<ModelError> for DocumentError {
    fn from(error: ModelError) -> Self {
        DocumentError::Statement(error)
    }
}

/// The value of a variable: `None` when it is absent, or null
pub fn value<T: DeserializeOwned>(values: &Values, variable: &str) -> Result<Option<T>, DocumentError> {
    values.get(variable).map_or(Ok(None), |value| Option::<T>::deserialize(value).map_err(|_| DocumentError::WrongType(variable.to_string())))
}

/// The name that a variable gives, through `parse`
pub fn named<T>(variable: &str, value: Option<T>, parse: impl FnOnce(T) -> Result<QualifiedName, ModelError>) -> Result<Option<QualifiedName>, DocumentError> {
    value.map(parse).transpose().map_err(|error| DocumentError::Refused(variable.to_string(), error))
}

/// The name of something that cannot be without one
pub fn given(variable: &str, name: Option<&QualifiedName>) -> Result<QualifiedName, DocumentError> {
    name.cloned().ok_or_else(|| DocumentError::Missing(variable.to_string()))
}

/// The time that a variable gives
pub fn time(variable: &str, value: Option<&Datum>) -> Result<Option<String>, DocumentError> {
    value.map(|value| crate::time::iso_time(&value.text())).transpose().map_err(|error| DocumentError::Refused(variable.to_string(), error))
}

/// A value used as the name of an attribute
pub fn name(variable: &str, value: &Datum) -> Result<QualifiedName, DocumentError> {
    match value {
        Datum::Name(name) => Ok(name.clone()),
        _ => Err(DocumentError::WrongType(variable.to_string())),
    }
}

/// Whether the variable on which a statement depends is true: as Java reads it, `true` in any case of letters. Without a value the
/// document is refused, as Java's builder does (T79).
pub fn is_true(variable: &str, value: Option<&Datum>) -> Result<bool, DocumentError> {
    value.map(|value| value.text().eq_ignore_ascii_case("true")).ok_or_else(|| DocumentError::Missing(variable.to_string()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn a_value_is_read_with_its_type_and_an_error_does_not_show_it() {
        let values = json!({"n": 12, "s": "secret", "none": null, "f": 1.5, "big": 5_000_000_000i64});
        let values = values.as_object().unwrap();
        assert_eq!(value::<i32>(values, "n"), Ok(Some(12)));
        assert_eq!(value::<i32>(values, "none"), Ok(None));
        assert_eq!(value::<i32>(values, "absent"), Ok(None));
        assert_eq!(value::<f64>(values, "f"), Ok(Some(1.5)));
        assert_eq!(value::<i64>(values, "big"), Ok(Some(5_000_000_000)));
        for error in [value::<i32>(values, "s").unwrap_err(), time("s", Some(&Datum::from("secret"))).unwrap_err(), name("s", &Datum::from("secret")).unwrap_err()] {
            assert!(error.to_string().contains("s ") && !error.to_string().contains("secret"), "{error}");
        }
        assert_eq!(value::<i32>(values, "big"), Err(DocumentError::WrongType("big".into())));
    }

    #[test]
    fn a_double_is_read_from_json_exactly() {
        let values: Values = serde_json::from_str(r#"{"x": 509.49291967036925}"#).unwrap();
        assert_eq!(value::<f64>(&values, "x").unwrap().map(|x| Datum::from(x).text()), Some("509.49291967036925".to_string()));
    }

    #[test]
    fn a_condition_is_true_as_java_reads_it() {
        for (value, expected) in [(Datum::from(true), true), (Datum::from("TRUE"), true), (Datum::from("yes"), false), (Datum::from(1), false)] {
            assert_eq!(is_true("x", Some(&value)), Ok(expected));
        }
        assert_eq!(is_true("x", None), Err(DocumentError::Missing("x".into())));
    }
}
