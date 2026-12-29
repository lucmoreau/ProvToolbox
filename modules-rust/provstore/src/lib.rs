//! A provenance store for the records of compiled provenance templates.
//!
//! The store is generic: it knows a catalogue by its [descriptor], which the template compiler writes,
//! and by the SQL that the compiler generates for it. See `docs/design/RUST-PROVENANCE-STORE-DESIGN.md`.

mod bean;
pub mod blocking;
pub mod database;
pub mod error;
mod install;
pub mod line;
mod pool;
pub mod traversal;
pub mod named;
pub mod query;
mod relations;
pub mod renewal;
pub mod sha3;
pub mod store;
pub mod value;

pub use provstore_api::descriptor;
pub use provstore_api::TemplateInput;
/// The client of PostgreSQL that the store uses: its rows, its types and its errors, in the version that [`Database`] has.
pub use tokio_postgres as postgres;

pub use database::{Connection, Database};
pub use error::{Error, Result};
pub use named::{Cell, Table};
pub use traversal::{Bounds, Edge, Node, Traversal};
pub use renewal::{Left, LeftHash, Renewal, Renewed};
pub use query::{Entry, Recent, Record, Retrieved, Search, Verification};
pub use store::{Audit, Recorded, Store, StoreConfig, Submission, Transaction};
