//! The errors of the store: cases a caller can act on.

use std::fmt;

/// What went wrong.
#[derive(Debug, Clone, PartialEq)]
pub enum Error {
    /// `isA` names no template of the catalogue.
    UnknownTemplate(String),
    /// The bean cannot be a record of its template: a value of the wrong type, a missing text that must be there, a field the
    /// template does not have, a date that is not one, a value the table's constraints refuse.
    Invalid(String),
    /// The submission key names another submission: a record of another template, or a composite of another number of elements.
    ReshapedResend(String),
    /// No such record, or not one this principal may see: the two are not told apart, so as not to reveal the record.
    NotFound,
    /// No named query of this name, or no named queries at all: the message is the Java service's.
    NoSuchQuery(String),
    /// The template has a value of a type that this store does not write as the Java store does; it records nothing of it,
    /// rather than a record whose hash would differ.
    Unsupported(String),
    /// The catalogue's descriptor and the database do not agree: the database has another catalogue's functions, or none.
    Catalogue(String),
    /// PostgreSQL refused, with its SQLSTATE, or cannot be reached, without one.
    Database { sqlstate: Option<String>, message: String },
}

pub type Result<T> = std::result::Result<T, Error>;

impl Error {
    /// The HTTP status a server answers for this error.
    pub fn http_status(&self) -> u16 {
        match self {
            Error::UnknownTemplate(_) | Error::Invalid(_) => 400,
            Error::NotFound | Error::NoSuchQuery(_) => 404,
            Error::ReshapedResend(_) => 409,
            Error::Unsupported(_) => 501,
            Error::Catalogue(_) => 500,
            Error::Database { sqlstate: Some(_), .. } => 500,
            Error::Database { sqlstate: None, .. } => 503,
        }
    }

    /// The SQLSTATE and the constraint of a PostgreSQL error, when it is one.
    pub(crate) fn violated(e: &tokio_postgres::Error) -> Option<(&str, Option<&str>)> {
        e.as_db_error().map(|d| (d.code().code(), d.constraint()))
    }
}

impl From<tokio_postgres::Error> for Error {
    fn from(e: tokio_postgres::Error) -> Error {
        match e.as_db_error() {
            // a value that PostgreSQL cannot read as its column's type, or that a NOT NULL or CHECK constraint refuses
            Some(d) if d.code().code().starts_with("22") || ["23502", "23514"].contains(&d.code().code()) => Error::Invalid(d.message().to_string()),
            Some(d) => Error::Database { sqlstate: Some(d.code().code().to_string()), message: d.message().to_string() },
            None => Error::Database { sqlstate: None, message: e.to_string() },
        }
    }
}

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Error::UnknownTemplate(m) | Error::Invalid(m) | Error::ReshapedResend(m) | Error::Unsupported(m) | Error::Catalogue(m) | Error::NoSuchQuery(m) => f.write_str(m),
            Error::NotFound => f.write_str("no such record"),
            Error::Database { sqlstate: Some(s), message } => write!(f, "the database refused ({s}): {message}"),
            Error::Database { sqlstate: None, message } => write!(f, "the database cannot be reached: {message}"),
        }
    }
}

impl std::error::Error for Error {}
