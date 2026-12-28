//! The openprov terms: attributes of a relation that ProvToolbox writes under a short name

use crate::model::{AttributeKind, Kind, Statement};
use crate::OPENPROV_NS;

/// The terms of a kind of relation: their short name, and their name in the namespace
fn terms(kind: Kind) -> &'static [(&'static str, &'static str)] {
    match kind {
        Kind::WasAttributedTo => &[
            ("activity", "hadActivity"),
            ("association", "hadAssociation"),
            ("generation", "hadGeneration"),
            ("invalidation", "hadInvalidation"),
            ("entityDerivation", "hadEntityDerivation"),
            ("agentDerivation", "hadAgentDerivation"),
        ],
        Kind::QualifiedHadMember => &[
            ("activity", "hadActivity"),
            ("generation", "hadGeneration"),
            ("usage", "hadUsage"),
            ("collectionGeneration", "hadCollectionGeneration"),
            ("itemGeneration", "hadItemGeneration"),
        ],
        Kind::QualifiedSpecializationOf => &[("previousEntity", "hadPreviousEntity"), ("derivation", "hadDerivation"), ("specialization", "hadSpecialization")],
        Kind::WasInformedBy => &[("entity", "hadEntity"), ("generation", "hadGeneration"), ("usage", "hadUsage")],
        Kind::WasStartedBy | Kind::WasEndedBy => &[("generation", "hadGeneration")],
        _ => &[],
    }
}

/// The short name of a term, given either name
pub(crate) fn short_name(kind: Kind, local: &str) -> Option<&'static str> {
    let terms = terms(kind);
    terms.iter().find(|(_, name)| *name == local).or_else(|| terms.iter().find(|(short, _)| *short == local)).map(|(short, _)| *short)
}

/// Whether a statement has an attribute of the namespace, known as a term or not
pub(crate) fn is_used_by(statement: &Statement) -> bool {
    statement.attributes.of(AttributeKind::Other).iter().any(|attribute| *attribute.element.namespace == *OPENPROV_NS)
}
