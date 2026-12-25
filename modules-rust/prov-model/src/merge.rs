//! Several documents in one, as Java's `IndexedDocument` makes it, which the template service answers with

use crate::java::{HashMap, HashSet, JavaHash};
use crate::model::{Attribute, AttributeKind, Document, Item, Kind, QualifiedName, Statement};

/// The order in which the relations of a merged document are written
const RELATIONS: [Kind; 16] = [
    Kind::Used,
    Kind::WasGeneratedBy,
    Kind::WasDerivedFrom,
    Kind::WasAssociatedWith,
    Kind::WasAttributedTo,
    Kind::WasInformedBy,
    Kind::SpecializationOf,
    Kind::QualifiedSpecializationOf,
    Kind::AlternateOf, // the qualified ones too
    Kind::HadMember,
    Kind::QualifiedHadMember,
    Kind::WasInvalidatedBy,
    Kind::WasStartedBy,
    Kind::WasEndedBy,
    Kind::ActedOnBehalfOf,
    Kind::WasInfluencedBy,
];

/// The documents in one. Bundles are flattened: their statements become the document's, and their identifiers are left out.
/// An entity, an activity or an agent is there once, with the attributes that all the documents give it. So is a relation, if it has an
/// identifier and the same arguments; without an identifier, only equal relations are one.
pub fn merge<'a>(documents: impl IntoIterator<Item = &'a Document>) -> Document {
    let mut elements: [HashMap<QualifiedName, Statement>; 3] = Default::default();
    let mut relations: [Relations; 16] = Default::default();
    for statement in documents.into_iter().flat_map(Document::statements) {
        let of_kind = match statement.kind {
            Kind::Entity => 0,
            Kind::Activity => 1,
            Kind::Agent => 2,
            kind => {
                let kind = if kind == Kind::QualifiedAlternateOf { Kind::AlternateOf } else { kind };
                let i = RELATIONS.iter().position(|relation| *relation == kind).expect("every relation is in the list");
                relations[i].add(statement);
                continue;
            }
        };
        let Some(id) = &statement.id else { continue };
        match elements[of_kind].get_mut(id) {
            Some(known) => known.add_attributes_of(statement),
            None => elements[of_kind].insert(id.clone(), statement.clone()),
        }
    }
    let elements = elements.iter().flat_map(|of_kind| of_kind.iter().map(|(_, statement)| statement));
    let statements = elements.chain(relations.iter().flat_map(Relations::iter));
    let mut result = Document { items: statements.map(|statement| Item::Statement(statement.clone())).collect(), ..Document::default() };
    result.update_namespaces();
    result
}

/// The relations of one kind
#[derive(Default)]
struct Relations {
    all: Vec<Statement>,
    /// where the relations are that have the same identifier and arguments
    places: std::collections::HashMap<Vec<Option<QualifiedName>>, Vec<usize>>,
    /// those without identifier, by their places in `all`
    anonymous: Vec<usize>,
    /// those with one: the same identifier may be given to relations of other arguments
    named: HashMap<QualifiedName, Vec<usize>>,
}

impl Relations {
    fn add(&mut self, statement: &Statement) {
        let key: Vec<_> = std::iter::once(&statement.id).chain(&statement.arguments).cloned().collect();
        let places = self.places.entry(key).or_default();
        let at = match places.iter().copied().find(|place| self.all[*place].equals_in_java(statement)) {
            Some(at) => at,
            None => {
                places.push(self.all.len());
                self.all.push(statement.clone());
                if statement.id.is_none() {
                    self.anonymous.push(self.all.len() - 1);
                }
                self.all.len() - 1
            }
        };
        let Some(id) = &statement.id else { return };
        let Some(places) = self.named.get_mut(id) else { return self.named.insert(id.clone(), vec![at]) };
        match places.iter().copied().find(|place| self.all[*place].relates_the_same_as(&self.all[at])) {
            Some(place) => {
                let statement = self.all[at].clone();
                self.all[place].add_attributes_of(&statement);
            }
            None => places.push(at),
        }
    }

    fn iter(&self) -> impl Iterator<Item = &Statement> {
        let named = self.named.iter().flat_map(|(_, places)| places);
        self.anonymous.iter().chain(named).map(|place| &self.all[*place])
    }
}

impl Statement {
    /// Java's `equals`, given the same identifier and arguments: PROV's `alternateOf` is equal to a qualified one that has nothing more.
    /// The converse is false in Java, so the order in which the two come matters.
    fn equals_in_java(&self, other: &Statement) -> bool {
        self == other || self.kind == Kind::AlternateOf && other.kind == Kind::QualifiedAlternateOf && other.attributes.is_empty()
    }

    /// Whether two relations of one identifier are one relation, whatever their attributes. Java does not look at every argument.
    fn relates_the_same_as(&self, other: &Statement) -> bool {
        let compared = match self.kind {
            Kind::WasAssociatedWith | Kind::ActedOnBehalfOf | Kind::WasStartedBy | Kind::WasEndedBy => 3,
            Kind::QualifiedHadMember => usize::MAX,
            _ => 2,
        };
        self.arguments.iter().take(compared).eq(other.arguments.iter().take(compared)) && self.times == other.times
    }

    fn add_attributes_of(&mut self, other: &Statement) {
        for kind in [AttributeKind::Label, AttributeKind::Location, AttributeKind::Role, AttributeKind::Type, AttributeKind::Other] {
            // Java adds a set of them, in the order of that set
            let added = HashSet::copy_of(other.attributes.of(kind).iter().cloned().map(Listed));
            for Listed(attribute) in added.iter() {
                if !self.attributes.of(kind).contains(attribute) {
                    self.attributes.push(attribute.clone());
                }
            }
        }
        if self.kind == Kind::Activity {
            for (time, other) in self.times.iter_mut().zip(&other.times) {
                if time.is_none() {
                    time.clone_from(other);
                }
            }
        }
        if self.kind == Kind::Entity && self.attributes.of(AttributeKind::Value).is_empty() {
            other.attributes.of(AttributeKind::Value).iter().for_each(|value| self.attributes.push(value.clone()));
        }
    }
}

/// An attribute as Java holds it in the list of its kind: a label is a text there, not an attribute, which changes its hash
#[derive(PartialEq, Eq)]
struct Listed(Attribute);

impl JavaHash for Listed {
    fn java_hash(&self) -> i32 {
        match self.0.kind {
            AttributeKind::Label => self.0.value.java_hash(),
            _ => self.0.java_hash(),
        }
    }
}
