//! PROV documents in Rust, as ProvToolbox makes and writes them in Java.
//!
//! The template compiler of ProvToolbox generates, for each template, a builder: from the values of a record it makes a PROV
//! document, with the methods of a [`Factory`]. This crate is what these builders need, and no more: the [model](Document), its
//! [namespaces](Namespace), and the [context](Context) of an expansion. It does not read documents.
//!
//! # The same bytes as Java
//!
//! A document is written byte for byte as the Java modules write it, on JDK 19 or later. So the crate also reproduces the orders
//! of Java's hashed collections ([`java`]), its notation for numbers ([`number`]) and its reading of times ([`time`]).
//! What is known to differ:
//!
//! - **zones whose rules changed recently**: Java has its own tables, this crate reads the system's, and their editions may differ;
//! - **eight names or more in one bucket of a large hash table**: Java then changes the bucket's structure, and maybe its order.
//!   Only names chosen for it do that; the order changes, never the content.
//!
//! Design: `docs/design/RUST-PROV-DOCUMENTS-DESIGN.md`.

mod context;
pub mod documents;
pub mod dot;
mod error;
mod factory;
pub mod java;
pub mod jsonld;
mod merge;
mod model;
mod namespace;
pub mod number;
mod openprov;
pub mod provn;
pub mod time;

pub use context::Context;
pub use documents::{DocumentError, Documents};
pub use error::ModelError;
pub use factory::{Datum, Factory};
pub use merge::merge;
pub use model::{Attribute, AttributeKind, Attributes, Bundle, Document, Item, Kind, QualifiedName, Statement, Value};
pub use namespace::{escape_local_name, Namespace};

/// The namespace of PROV
pub const PROV_NS: &str = "http://www.w3.org/ns/prov#";
/// The namespace of XML Schema's types, as PROV documents write it
pub const XSD_NS: &str = "http://www.w3.org/2001/XMLSchema#";
/// The namespace of ProvToolbox's openprov terms
pub const OPENPROV_NS: &str = "https://openprovenance.org/ns/openprov#";
/// The namespace of the PROV-N extensions
pub const PROVEXT_NS: &str = "https://openprovenance.org/ns/provext#";
