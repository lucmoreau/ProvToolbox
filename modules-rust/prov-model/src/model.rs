use crate::java::{hash_of, HashMap, HashSet, JavaHash};
use crate::namespace::Namespace;
use crate::{PROV_NS, XSD_NS};
use std::sync::Arc;

/// A name: a namespace and a local part. The prefix is how the name is written; it does not take part in equality.
#[derive(Clone, Debug)]
pub struct QualifiedName {
    pub namespace: Arc<str>,
    pub local: Arc<str>,
    pub prefix: Option<Arc<str>>,
}

impl QualifiedName {
    pub fn new(namespace: &str, local: &str, prefix: Option<&str>) -> Self {
        QualifiedName { namespace: namespace.into(), local: local.into(), prefix: prefix.map(Into::into) }
    }

    pub(crate) fn prov(local: &str) -> Self {
        Self::new(PROV_NS, local, Some("prov"))
    }

    pub(crate) fn xsd(local: &str) -> Self {
        Self::new(XSD_NS, local, Some("xsd"))
    }

    /// Whether this is the name `local` of `namespace`
    pub fn is(&self, namespace: &str, local: &str) -> bool {
        *self.local == *local && *self.namespace == *namespace
    }

    /// The IRI that the name stands for
    pub fn iri(&self) -> String {
        format!("{}{}", self.namespace, self.local)
    }

    /// The name with its own prefix
    pub(crate) fn written(&self) -> String {
        match &self.prefix {
            Some(prefix) => format!("{prefix}:{}", self.local),
            None => self.local.to_string(),
        }
    }
}

impl PartialEq for QualifiedName {
    fn eq(&self, other: &Self) -> bool {
        self.local == other.local && self.namespace == other.namespace
    }
}

impl Eq for QualifiedName {}

impl std::hash::Hash for QualifiedName {
    fn hash<H: std::hash::Hasher>(&self, state: &mut H) {
        self.local.hash(state);
        self.namespace.hash(state);
    }
}

impl JavaHash for QualifiedName {
    fn java_hash(&self) -> i32 {
        hash_of(&[self.local.java_hash(), self.namespace.java_hash()])
    }
}

/// The value of an attribute. What is neither a name nor a text of type `xsd:string` is kept as Java's `toString()` writes it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Value {
    Name(QualifiedName),
    /// A text, with its language if it has one
    Lang { value: String, lang: Option<String> },
    /// The text of a value of another type
    Text(String),
}

impl JavaHash for Value {
    fn java_hash(&self) -> i32 {
        match self {
            Value::Name(name) => name.java_hash(),
            Value::Lang { value, lang } => hash_of(&[value.java_hash(), lang.as_ref().map_or(0, |l| l.java_hash())]),
            Value::Text(text) => text.java_hash(),
        }
    }
}

/// The attributes that PROV gives a meaning to, and the others
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum AttributeKind {
    Label,
    Type,
    Value,
    Location,
    Role,
    Other,
}

impl AttributeKind {
    pub fn of(element: &QualifiedName) -> Self {
        if *element.namespace != *PROV_NS {
            return AttributeKind::Other;
        }
        match &*element.local {
            "label" => AttributeKind::Label,
            "type" => AttributeKind::Type,
            "value" => AttributeKind::Value,
            "location" => AttributeKind::Location,
            "role" => AttributeKind::Role,
            _ => AttributeKind::Other,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Attribute {
    pub kind: AttributeKind,
    pub element: QualifiedName,
    pub value: Value,
    pub datatype: QualifiedName,
}

impl JavaHash for Attribute {
    fn java_hash(&self) -> i32 {
        let (value, datatype) = (self.value.java_hash(), self.datatype.java_hash());
        match self.kind {
            AttributeKind::Other => hash_of(&[value, datatype, self.element.java_hash()]),
            _ => hash_of(&[value, datatype]),
        }
    }
}

/// The attributes of a statement, a list for each [`AttributeKind`]
#[derive(Clone, Debug, Default)]
pub struct Attributes([Vec<Attribute>; 6]);

impl Attributes {
    pub fn of(&self, kind: AttributeKind) -> &[Attribute] {
        &self.0[kind as usize]
    }

    pub fn push(&mut self, attribute: Attribute) {
        self.0[attribute.kind as usize].push(attribute)
    }

    pub fn is_empty(&self) -> bool {
        self.0.iter().all(Vec::is_empty)
    }

    /// The attributes of the kinds given, in that order
    pub(crate) fn in_order<'a>(&'a self, kinds: &'a [AttributeKind]) -> impl Iterator<Item = &'a Attribute> {
        kinds.iter().flat_map(|kind| self.of(*kind))
    }

    /// The sets of values by name: what Java compares statements with, and the order in which it writes attributes in PROV-JSONLD
    pub(crate) fn indexed(&self) -> HashMap<QualifiedName, HashSet<Attribute>> {
        let mut others: HashMap<QualifiedName, Vec<Attribute>> = HashMap::new();
        for attribute in self.of(AttributeKind::Other) {
            match others.get_mut(&attribute.element) {
                Some(values) => values.push(attribute.clone()),
                None => others.insert(attribute.element.clone(), vec![attribute.clone()]),
            }
        }
        let mut result = HashMap::new();
        for (kind, name) in [
            (AttributeKind::Label, "label"),
            (AttributeKind::Type, "type"),
            (AttributeKind::Value, "value"),
            (AttributeKind::Location, "location"),
            (AttributeKind::Role, "role"),
        ] {
            if !self.of(kind).is_empty() {
                result.insert(QualifiedName::prov(name), HashSet::copy_of(self.of(kind).iter().cloned()));
            }
        }
        for (name, values) in others.iter() {
            result.insert(name.clone(), HashSet::copy_of(values.iter().cloned()));
        }
        result
    }
}

/// The kinds of statements. Those named `Qualified…` have an identifier and attributes, which PROV does not give to the relation.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    Entity,
    Activity,
    Agent,
    Used,
    WasGeneratedBy,
    WasInvalidatedBy,
    WasStartedBy,
    WasEndedBy,
    WasDerivedFrom,
    WasAssociatedWith,
    WasAttributedTo,
    ActedOnBehalfOf,
    WasInformedBy,
    WasInfluencedBy,
    SpecializationOf,
    QualifiedSpecializationOf,
    AlternateOf,
    QualifiedAlternateOf,
    HadMember,
    QualifiedHadMember,
}

impl Kind {
    pub fn is_element(self) -> bool {
        matches!(self, Kind::Entity | Kind::Activity | Kind::Agent)
    }

    /// What the [arguments](Statement::arguments) of the statement are. A membership has all its entities after the collection.
    pub fn arguments(self) -> &'static [&'static str] {
        match self {
            Kind::Entity | Kind::Activity | Kind::Agent => &[],
            Kind::Used => &["activity", "entity"],
            Kind::WasGeneratedBy | Kind::WasInvalidatedBy => &["entity", "activity"],
            Kind::WasStartedBy => &["activity", "trigger", "starter"],
            Kind::WasEndedBy => &["activity", "trigger", "ender"],
            Kind::WasDerivedFrom => &["generatedEntity", "usedEntity", "activity", "generation", "usage"],
            Kind::WasAssociatedWith => &["activity", "agent", "plan"],
            Kind::WasAttributedTo => &["entity", "agent"],
            Kind::ActedOnBehalfOf => &["delegate", "responsible", "activity"],
            Kind::WasInformedBy => &["informed", "informant"],
            Kind::WasInfluencedBy => &["influencee", "influencer"],
            Kind::SpecializationOf | Kind::QualifiedSpecializationOf => &["specificEntity", "generalEntity"],
            Kind::AlternateOf | Kind::QualifiedAlternateOf => &["alternate1", "alternate2"],
            Kind::HadMember | Kind::QualifiedHadMember => &["collection"],
        }
    }

    /// What the [times](Statement::times) of the statement are
    pub fn times(self) -> &'static [&'static str] {
        match self {
            Kind::Activity => &["startTime", "endTime"],
            Kind::Used | Kind::WasGeneratedBy | Kind::WasInvalidatedBy | Kind::WasStartedBy | Kind::WasEndedBy => &["time"],
            _ => &[],
        }
    }

    /// What Java does with an attribute of this statement: keep it, drop it without a word, or refuse it
    pub(crate) fn admits(self, attribute: AttributeKind) -> Admission {
        use Admission::*;
        match attribute {
            AttributeKind::Label | AttributeKind::Type | AttributeKind::Other => Kept,
            AttributeKind::Value if self == Kind::Entity => Kept,
            AttributeKind::Value => Refused,
            AttributeKind::Location | AttributeKind::Role => match self {
                Kind::Entity | Kind::Activity | Kind::Agent if attribute == AttributeKind::Location => Kept,
                Kind::Used | Kind::WasGeneratedBy | Kind::WasInvalidatedBy | Kind::WasStartedBy | Kind::WasEndedBy => Kept,
                Kind::WasAssociatedWith if attribute == AttributeKind::Role => Kept,
                Kind::WasDerivedFrom | Kind::WasAttributedTo | Kind::ActedOnBehalfOf => Refused,
                _ => Dropped,
            },
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Admission {
    Kept,
    Dropped,
    Refused,
}

/// A statement of any [`Kind`]
#[derive(Clone, Debug)]
pub struct Statement {
    pub kind: Kind,
    pub id: Option<QualifiedName>,
    /// The names that the statement relates, in the order of [`Kind::arguments`]
    pub arguments: Vec<Option<QualifiedName>>,
    /// The times, in the order of [`Kind::times`], as they are written
    pub times: Vec<Option<String>>,
    pub attributes: Attributes,
}

/// As Java compares two statements of one class: attributes are sets
impl PartialEq for Statement {
    fn eq(&self, other: &Self) -> bool {
        if self.kind != other.kind || self.id != other.id || self.arguments != other.arguments || self.times != other.times {
            return false;
        }
        let (mine, theirs) = (self.attributes.indexed(), other.attributes.indexed());
        mine.len() == theirs.len() && mine.iter().all(|(name, values)| theirs.get(name) == Some(values))
    }
}

#[derive(Clone, Debug)]
pub struct Bundle {
    pub id: QualifiedName,
    pub statements: Vec<Statement>,
    pub namespace: Namespace,
}

#[derive(Clone, Debug)]
pub enum Item {
    Statement(Statement),
    Bundle(Bundle),
}

#[derive(Clone, Debug, Default)]
pub struct Document {
    pub items: Vec<Item>,
    pub namespace: Namespace,
}

impl Document {
    /// Declares the namespace of every name of the document, as Java's `ProvUtilities.updateNamespaces`: once, when the document is
    /// complete. The document's declarations hold for its bundles too.
    pub fn update_namespaces(&mut self) {
        self.namespace = Namespace::gathered(&self.items);
        for item in &mut self.items {
            if let Item::Bundle(bundle) = item {
                bundle.namespace.parent = Some(Arc::new(self.namespace.clone()));
            }
        }
    }

    /// The elements that have one of these names, and the document's namespaces: for each name in turn, the entities, the agents, then
    /// the activities. Of a document without bundles, as a [merged](crate::merge) one is.
    pub fn select(&self, names: &[QualifiedName]) -> Document {
        let elements = |name, kind| self.items.iter().filter(move |item| matches!(item, Item::Statement(statement) if statement.kind == kind && statement.id.as_ref() == Some(name)));
        let items = names.iter().flat_map(|name| [Kind::Entity, Kind::Agent, Kind::Activity].into_iter().flat_map(move |kind| elements(name, kind)));
        Document { items: items.cloned().collect(), namespace: self.namespace.clone() }
    }

    /// Every statement, those of the bundles included
    pub(crate) fn statements(&self) -> impl Iterator<Item = &Statement> {
        self.items.iter().flat_map(|item| match item {
            Item::Statement(statement) => std::slice::from_ref(statement),
            Item::Bundle(bundle) => &bundle.statements[..],
        })
    }
}
