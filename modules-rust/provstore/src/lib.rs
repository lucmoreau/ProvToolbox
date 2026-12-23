//! A provenance store for the records of compiled provenance templates.
//!
//! The store is generic: it knows a catalogue by its [descriptor](provstore_api::descriptor), which the template compiler writes,
//! and by the SQL that the compiler generates for it. See `docs/design/RUST-PROVENANCE-STORE-DESIGN.md`.

pub mod line;
pub mod sha3;
pub mod value;

pub use provstore_api::descriptor;
pub use provstore_api::TemplateInput;
