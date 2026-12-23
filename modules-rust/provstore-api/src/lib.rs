//! What a crate of compiled provenance templates and a provenance store share.
//!
//! The template compiler of ProvToolbox generates, for a catalogue of templates, a Rust crate of beans. With the cargo feature
//! `store`, that crate implements [`TemplateInput`] for each bean of inputs, and it always embeds the catalogue's
//! [descriptor](descriptor::Catalogue) as JSON. A store needs nothing else of a catalogue: it is not generated from it.

pub mod descriptor;

use serde::de::DeserializeOwned;
use serde::Serialize;

/// A bean of inputs of a template: recording it makes a record of [`TEMPLATE`](Self::TEMPLATE), and answers its
/// [`Outputs`](Self::Outputs), the identifiers that the store allocated.
///
/// Implemented by the generated crate of a catalogue, never by hand: the bean's JSON is the template's own, so that a store reads
/// it by the catalogue's descriptor.
pub trait TemplateInput: Serialize {
    /// The bean of outputs of the same template.
    type Outputs: DeserializeOwned;
    /// The fully qualified name of the template, as the bean's `isA` and the descriptor's key.
    const TEMPLATE: &'static str;
}
