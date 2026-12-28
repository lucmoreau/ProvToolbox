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

/// The error of a [`Recorder`], and of the generated traits that record a bean.
pub type BoxError = Box<dyn std::error::Error + Send + Sync>;

/// What records a bean given as JSON, and answers its outputs as JSON: a store, seen from a program that is not asynchronous.
///
/// A generated crate adapts any `Recorder` to its own trait `InputOutputProcessor` (`catalogue::store::StoreProcessor`), for the
/// code that is written against that trait.
pub trait Recorder {
    /// Records the bean, whose `isA` names its template, and answers the bean of its outputs.
    fn record_json(&mut self, bean: serde_json::Value) -> Result<serde_json::Value, BoxError>;
}

/// Records a typed bean with a [`Recorder`].
pub fn record<R: Recorder + ?Sized, I: TemplateInput>(recorder: &mut R, bean: &I) -> Result<I::Outputs, BoxError> {
    let outputs = recorder.record_json(serde_json::to_value(bean)?)?;
    Ok(serde_json::from_value(outputs)?)
}
