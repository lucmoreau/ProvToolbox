use crate::error::ModelError;
use crate::model::{Admission, Attribute, AttributeKind, Attributes, Bundle, Document, Item, Kind, QualifiedName, Statement, Value};
use crate::namespace::Namespace;
use crate::{number, time, PROV_NS, XSD_NS};

/// A value of a record, with its type: what Java's builders pass as `Object`
#[derive(Clone, Debug, PartialEq)]
pub enum Datum {
    Int(i32),
    Long(i64),
    Float(f32),
    Double(f64),
    Bool(bool),
    Text(String),
    Name(QualifiedName),
}

impl Datum {
    /// Java's `toString()`
    pub fn text(&self) -> String {
        match self {
            Datum::Int(i) => i.to_string(),
            Datum::Long(i) => i.to_string(),
            Datum::Float(f) => number::float(*f),
            Datum::Double(d) => number::double(*d),
            Datum::Bool(b) => b.to_string(),
            Datum::Text(s) => s.clone(),
            Datum::Name(name) => name.written(),
        }
    }

    /// `ValueConverter.getXsdType`
    pub fn datatype(&self) -> QualifiedName {
        QualifiedName::xsd(match self {
            Datum::Int(_) => "int",
            Datum::Long(_) => "long",
            Datum::Float(_) => "float",
            Datum::Double(_) => "double",
            Datum::Bool(_) => "boolean",
            Datum::Text(_) => "string",
            Datum::Name(_) => return QualifiedName::prov("QUALIFIED_NAME"),
        })
    }
}

macro_rules! datum_from {
    ($($from:ty => $variant:ident),*) => { $(impl From<$from> for Datum { fn from(value: $from) -> Self { Datum::$variant(value.into()) } })* };
}
datum_from!(i32 => Int, i64 => Long, f32 => Float, f64 => Double, bool => Bool, String => Text, &str => Text, QualifiedName => Name);

type Name<'a> = Option<&'a QualifiedName>;
type Made = Result<Statement, ModelError>;

/// What makes the parts of a document: the methods of Java's `ProvFactory` that the builders of templates call, under the same names.
/// An absent argument is `None`; Java's shorter forms of a method are not repeated.
#[derive(Clone, Copy, Debug, Default)]
pub struct Factory;

impl Factory {
    pub fn new_document(&self) -> Document {
        Document::default()
    }

    pub fn new_named_bundle(&self, id: QualifiedName, namespace: Namespace, statements: Vec<Statement>) -> Bundle {
        Bundle { id, statements, namespace }
    }

    pub fn new_namespace(&self) -> Namespace {
        Namespace::new()
    }

    pub fn new_qualified_name(&self, namespace: &str, local: &str, prefix: Option<&str>) -> QualifiedName {
        QualifiedName::new(namespace, local, prefix)
    }

    /// The time that a text gives: see [`time::iso_time`]
    pub fn new_iso_time(&self, text: &str) -> Result<String, ModelError> {
        time::iso_time(text)
    }

    /// An attribute, with the type of its value unless another is given
    pub fn new_attribute(&self, element: QualifiedName, value: impl Into<Datum>, datatype: Option<QualifiedName>) -> Attribute {
        let value = value.into();
        let datatype = datatype.unwrap_or_else(|| value.datatype());
        let value = match value {
            Datum::Name(name) => Value::Name(name),
            value if datatype.is(XSD_NS, "string") => Value::Lang { value: value.text(), lang: None },
            value => Value::Text(value.text()),
        };
        Attribute { kind: AttributeKind::of(&element), element, value, datatype }
    }

    /// An attribute whose value is a text in a language
    pub fn new_lang_attribute(&self, element: QualifiedName, value: &str, lang: &str) -> Attribute {
        let value = Value::Lang { value: value.to_string(), lang: Some(lang.to_string()) };
        Attribute { kind: AttributeKind::of(&element), element, value, datatype: QualifiedName::new(PROV_NS, "InternationalizedString", Some("prov")) }
    }

    pub fn new_entity(&self, id: Name, attributes: Vec<Attribute>) -> Made {
        statement(Kind::Entity, id, &[], &[], attributes)
    }

    pub fn new_activity(&self, id: Name, start: Option<String>, end: Option<String>, attributes: Vec<Attribute>) -> Made {
        statement(Kind::Activity, id, &[], &[start, end], attributes)
    }

    pub fn new_agent(&self, id: Name, attributes: Vec<Attribute>) -> Made {
        statement(Kind::Agent, id, &[], &[], attributes)
    }

    pub fn new_used(&self, id: Name, activity: Name, entity: Name, time: Option<String>, attributes: Vec<Attribute>) -> Made {
        statement(Kind::Used, id, &[activity, entity], &[time], attributes)
    }

    pub fn new_was_generated_by(&self, id: Name, entity: Name, activity: Name, time: Option<String>, attributes: Vec<Attribute>) -> Made {
        statement(Kind::WasGeneratedBy, id, &[entity, activity], &[time], attributes)
    }

    pub fn new_was_invalidated_by(&self, id: Name, entity: Name, activity: Name, time: Option<String>, attributes: Vec<Attribute>) -> Made {
        statement(Kind::WasInvalidatedBy, id, &[entity, activity], &[time], attributes)
    }

    #[allow(clippy::too_many_arguments)]
    pub fn new_was_derived_from(&self, id: Name, generated: Name, used: Name, activity: Name, generation: Name, usage: Name, attributes: Vec<Attribute>) -> Made {
        statement(Kind::WasDerivedFrom, id, &[generated, used, activity, generation, usage], &[], attributes)
    }

    pub fn new_was_associated_with(&self, id: Name, activity: Name, agent: Name, plan: Name, attributes: Vec<Attribute>) -> Made {
        statement(Kind::WasAssociatedWith, id, &[activity, agent, plan], &[], attributes)
    }

    pub fn new_was_attributed_to(&self, id: Name, entity: Name, agent: Name, attributes: Vec<Attribute>) -> Made {
        statement(Kind::WasAttributedTo, id, &[entity, agent], &[], attributes)
    }

    pub fn new_acted_on_behalf_of(&self, id: Name, delegate: Name, responsible: Name, activity: Name, attributes: Vec<Attribute>) -> Made {
        statement(Kind::ActedOnBehalfOf, id, &[delegate, responsible, activity], &[], attributes)
    }

    pub fn new_was_influenced_by(&self, id: Name, influencee: Name, influencer: Name, attributes: Vec<Attribute>) -> Made {
        statement(Kind::WasInfluencedBy, id, &[influencee, influencer], &[], attributes)
    }

    pub fn new_specialization_of(&self, specific: Name, general: Name) -> Made {
        statement(Kind::SpecializationOf, None, &[specific, general], &[], vec![])
    }

    pub fn new_qualified_specialization_of(&self, id: Name, specific: Name, general: Name, attributes: Vec<Attribute>) -> Made {
        statement(Kind::QualifiedSpecializationOf, id, &[specific, general], &[], attributes)
    }

    pub fn new_alternate_of(&self, alternate1: Name, alternate2: Name) -> Made {
        statement(Kind::AlternateOf, None, &[alternate1, alternate2], &[], vec![])
    }

    pub fn new_had_member(&self, collection: Name, entity: Name) -> Made {
        statement(Kind::HadMember, None, &[collection, entity], &[], vec![])
    }

    pub fn new_qualified_had_member(&self, id: Name, collection: Name, entities: &[Name], attributes: Vec<Attribute>) -> Made {
        statement(Kind::QualifiedHadMember, id, &[&[collection], entities].concat(), &[], attributes)
    }
}

fn statement(kind: Kind, id: Name, arguments: &[Name], times: &[Option<String>], attributes: Vec<Attribute>) -> Made {
    let mut kept = Attributes::default();
    for attribute in attributes {
        match kind.admits(attribute.kind) {
            // an entity has one value: the first
            Admission::Kept if attribute.kind == AttributeKind::Value && !kept.of(AttributeKind::Value).is_empty() => {}
            Admission::Kept => kept.push(attribute),
            Admission::Dropped => {}
            Admission::Refused => return Err(ModelError::AttributeRefused(kind, attribute.kind)),
        }
    }
    Ok(Statement { kind, id: id.cloned(), arguments: arguments.iter().map(|name| name.cloned()).collect(), times: times.to_vec(), attributes: kept })
}

impl Document {
    pub fn add(&mut self, item: impl Into<Item>) {
        self.items.push(item.into())
    }
}

impl From<Statement> for Item {
    fn from(statement: Statement) -> Self {
        Item::Statement(statement)
    }
}

impl From<Bundle> for Item {
    fn from(bundle: Bundle) -> Self {
        Item::Bundle(bundle)
    }
}
