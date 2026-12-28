use crate::model::{AttributeKind, Kind};
use std::fmt;

/// Why a document cannot be made. The message never contains a value of the record, so that it can be logged.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ModelError {
    /// A name `prefix:local` whose prefix is not declared
    UnknownPrefix,
    /// A name without prefix, where no default namespace is declared
    NoDefaultNamespace,
    /// A text that is not a time of XML Schema
    NotATime,
    /// An attribute that this kind of statement cannot have
    AttributeRefused(Kind, AttributeKind),
    /// A name of a namespace that no prefix stands for: the document's namespaces were not gathered
    UndeclaredNamespace,
    /// An attribute `dot:size` that is not a number: the document cannot be drawn
    NotASize,
    /// A name with `\u` and not four hexadecimal digits after it: the document cannot be drawn
    NotAnEscape,
    /// An attribute that refers to another statement, and whose value is no name: the document cannot be drawn in a qualified layout
    NotAReference,
}

impl fmt::Display for ModelError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            ModelError::UnknownPrefix => write!(f, "a name has a prefix that is not declared"),
            ModelError::NoDefaultNamespace => write!(f, "a name has no prefix, and there is no default namespace"),
            ModelError::NotATime => write!(f, "a value is not a time of XML Schema, such as 2026-07-01T10:00:00Z"),
            ModelError::AttributeRefused(kind, attribute) => write!(f, "the statement {kind:?} cannot have the attribute {attribute:?}"),
            ModelError::UndeclaredNamespace => write!(f, "a name belongs to a namespace that has no prefix in the document"),
            ModelError::NotASize => write!(f, "an attribute dot:size is not a number"),
            ModelError::NotAnEscape => write!(f, "a name has an escape without its four hexadecimal digits"),
            ModelError::NotAReference => write!(f, "an attribute that refers to another statement has a value that is not a name"),
        }
    }
}

impl std::error::Error for ModelError {}
