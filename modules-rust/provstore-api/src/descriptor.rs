//! The descriptor of a catalogue, as the template compiler writes it (`<sql file>.catalogue.json`, and `catalogue.json` in the
//! generated crate): what a store must know of each template to record its beans and answer queries about them.
//!
//! Positions count the variables of a template from 1, in the order of [`Simple::variables`]; 0 is `isA`. They are the positions
//! of the tables that the compiler generates for Java (`__relations`, `__successors`, `__successors2`).

use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

/// The version of the descriptor's format that this crate reads.
pub const VERSION: u32 = 1;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct Catalogue {
    pub descriptor_version: u32,
    /// The catalogue's name, as its configuration gives it.
    pub name: Option<String>,
    pub root_package: Option<String>,
    /// The name of the SQL script that the compiler wrote for the catalogue.
    pub sql_file: Option<String>,
    /// The base relations that records can be searched by.
    #[serde(default)]
    pub search: Vec<String>,
    /// The tables of nodes (entities, activities, agents) of the catalogue.
    #[serde(default)]
    pub base_relations: Vec<String>,
    /// By fully qualified name.
    pub templates: BTreeMap<String, Template>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(tag = "kind", rename_all = "lowercase")]
pub enum Template {
    Simple(Simple),
    Composite(Composite),
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct Simple {
    /// The short name: the template's table, and the suffix of its insert function.
    pub name: String,
    /// The Java class of the bean of outputs; none for a catalogue without `integrator`.
    pub outputs_class: Option<String>,
    /// In the order of the record: of the table's type, of the CSV line.
    pub variables: Vec<Variable>,
    /// The positions of the variables that are nodes.
    pub nodes: Vec<usize>,
    /// The variable that holds the semantic type of the record, if any.
    pub semantic_type: Option<String>,
    /// PROV relation kind → label → positions of its arguments (-1 for an absent one).
    pub relations: BTreeMap<String, BTreeMap<String, Vec<i32>>>,
    /// Position → the positions it is derived from, transitively.
    #[serde(deserialize_with = "by_position")]
    pub successors: BTreeMap<usize, Vec<usize>>,
    /// Position → pairs (position, kind of relation), flattened.
    #[serde(deserialize_with = "by_position")]
    pub typed_successors: BTreeMap<usize, Vec<i32>>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct Composite {
    pub name: String,
    /// The Java class of the bean of outputs; none for a catalogue without `integrator`.
    pub outputs_class: Option<String>,
    /// The fully qualified name of the template of the elements.
    pub consists_of: String,
    /// The output variables whose identifiers the elements share: equal tokens in the request get one identifier.
    pub sharing: Vec<String>,
    /// The table that links the composite to its elements.
    pub linker: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(deny_unknown_fields)]
pub struct Variable {
    /// The name in the template, and the key in a bean's JSON.
    pub name: String,
    /// The column, and the suffix of the insert function's parameter (`input_<sql>`).
    pub sql: String,
    pub input: bool,
    pub output: bool,
    /// An entity, activity or agent, as opposed to a value.
    pub node: bool,
    /// The Java type of the value: `String`, `Integer`, `Long`, `Double`, `Float`, `Boolean`, ...
    #[serde(rename = "type")]
    pub java_type: String,
    pub sql_type: String,
    /// How a text is stored: `nullableTEXT`, `nonNullableTEXT`, `timestamptz`, `date`, `json`; none for a value that is not a text.
    pub conversion: Option<String>,
    /// The table of the node, or the relation a value refers to.
    pub table: Option<String>,
    /// False when a privacy annotation keeps the value out of the store: it has no column.
    pub stored: bool,
    /// False when a privacy annotation keeps the value out of the CSV line: its field is there, empty.
    pub logged: bool,
    pub unique: bool,
    /// `pseudonym`: the value is a pseudonym, made before it reaches a store, whose form the table checks; `transient`: the value
    /// is kept out of some places (see `stored` and `logged`). None for a variable without privacy annotation.
    pub privacy: Option<String>,
    pub compulsory: bool,
}

/// A table by position: JSON has the positions as texts, and a tagged enum is read through a buffer that keeps them so.
fn by_position<'de, D, V>(d: D) -> Result<BTreeMap<usize, V>, D::Error>
where
    D: serde::Deserializer<'de>,
    V: Deserialize<'de>,
{
    let texts = BTreeMap::<String, V>::deserialize(d)?;
    texts.into_iter().map(|(k, v)| k.parse::<usize>().map(|k| (k, v)).map_err(|_| serde::de::Error::custom(format!("{k} is not a position")))).collect()
}

/// A descriptor that cannot be used.
#[derive(Debug)]
pub enum DescriptorError {
    Json(serde_json::Error),
    /// Written by a compiler whose format this crate does not read.
    Version { found: u32, read: u32 },
    /// A composite whose elements' template is not a simple template of the catalogue.
    Dangling { composite: String, consists_of: String },
}

impl std::fmt::Display for DescriptorError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            DescriptorError::Json(e) => write!(f, "the catalogue descriptor is not readable: {e}"),
            DescriptorError::Version { found, read } => write!(f, "the catalogue descriptor has version {found}; this store reads version {read}"),
            DescriptorError::Dangling { composite, consists_of } => {
                write!(f, "the composite {composite} consists of {consists_of}, which is not a simple template of the catalogue")
            }
        }
    }
}

impl std::error::Error for DescriptorError {}

impl Catalogue {
    /// Reads a descriptor, and checks that it can be used.
    pub fn from_json(json: &str) -> Result<Catalogue, DescriptorError> {
        // the version first: another version may not have this one's fields
        #[derive(Deserialize)]
        struct Versioned {
            descriptor_version: u32,
        }
        let v: Versioned = serde_json::from_str(json).map_err(DescriptorError::Json)?;
        if v.descriptor_version != VERSION {
            return Err(DescriptorError::Version { found: v.descriptor_version, read: VERSION });
        }
        let c: Catalogue = serde_json::from_str(json).map_err(DescriptorError::Json)?;
        for (name, t) in &c.templates {
            if let Template::Composite(k) = t {
                if !matches!(c.templates.get(&k.consists_of), Some(Template::Simple(_))) {
                    return Err(DescriptorError::Dangling { composite: name.clone(), consists_of: k.consists_of.clone() });
                }
            }
        }
        Ok(c)
    }

    pub fn simple(&self, template: &str) -> Option<&Simple> {
        match self.templates.get(template) {
            Some(Template::Simple(s)) => Some(s),
            _ => None,
        }
    }

    /// The template of the elements of a composite.
    pub fn elements_of(&self, composite: &Composite) -> &Simple {
        self.simple(&composite.consists_of).expect("checked when the descriptor was read")
    }
}

impl Template {
    pub fn name(&self) -> &str {
        match self {
            Template::Simple(s) => &s.name,
            Template::Composite(c) => &c.name,
        }
    }
}
