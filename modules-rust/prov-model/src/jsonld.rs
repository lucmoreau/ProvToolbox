//! PROV-JSONLD, laid out as Java's Jackson does with its pretty printer

use crate::java::HashMap;
use crate::model::{Attribute, Document, Item, Kind, QualifiedName, Statement, Value};
use crate::namespace::Namespace;
use crate::{openprov, OPENPROV_NS, PROV_NS, XSD_NS};
use std::fmt::Write;

const CONTEXT: &str = "https://openprovenance.org/prov-jsonld/context.jsonld";
const OPENPROV_CONTEXT: &str = "https://openprovenance.org/ns/openprov.jsonld";

/// The document in PROV-JSONLD. Its namespaces are [up to date](Document::update_namespaces).
pub fn write(document: &Document) -> String {
    let context = if document.statements().any(openprov::is_used_by) { OPENPROV_CONTEXT } else { CONTEXT };
    let context_of = |namespace: &Namespace| {
        let mut prefixes = HashMap::copy_of(namespace.prefixes());
        if let Some(default) = namespace.default_namespace() {
            prefixes.insert("@base".to_string(), default.to_string());
        }
        let prefixes = prefixes.iter().map(|(prefix, namespace)| (prefix.clone(), text(namespace))).collect();
        Json::Array(vec![Json::Object(prefixes), text(context)])
    };
    let graph = document.items.iter().map(|item| match item {
        Item::Statement(statement) => of_statement(statement),
        Item::Bundle(bundle) => Json::Object(vec![
            ("@type".to_string(), text("Bundle")),
            ("@context".to_string(), context_of(&bundle.namespace)),
            ("@id".to_string(), name(&bundle.id)),
            ("@graph".to_string(), Json::Array(bundle.statements.iter().map(of_statement).collect())),
        ]),
    });
    let graph = Json::Array(graph.collect());
    let mut result = String::new();
    Json::Object(vec![("@context".to_string(), context_of(&document.namespace)), ("@graph".to_string(), graph)]).write(0, &mut result);
    result
}

fn text(text: &str) -> Json {
    Json::Text(text.to_string())
}

fn name(name: &QualifiedName) -> Json {
    Json::Text(name.written())
}

fn class(kind: Kind) -> &'static str {
    match kind {
        Kind::Entity => "Entity",
        Kind::Activity => "Activity",
        Kind::Agent => "Agent",
        Kind::Used => "Usage",
        Kind::WasGeneratedBy => "Generation",
        Kind::WasInvalidatedBy => "Invalidation",
        Kind::WasStartedBy => "Start",
        Kind::WasEndedBy => "End",
        Kind::WasDerivedFrom => "Derivation",
        Kind::WasAssociatedWith => "Association",
        Kind::WasAttributedTo => "Attribution",
        Kind::ActedOnBehalfOf => "Delegation",
        Kind::WasInformedBy => "Communication",
        Kind::WasInfluencedBy => "Influence",
        Kind::SpecializationOf | Kind::QualifiedSpecializationOf => "Specialization",
        Kind::AlternateOf | Kind::QualifiedAlternateOf => "Alternate",
        Kind::HadMember | Kind::QualifiedHadMember => "Membership",
    }
}

fn of_statement(statement: &Statement) -> Json {
    let kind = statement.kind;
    let mut members = vec![("@type".to_string(), text(class(kind)))];
    if let Some(id) = &statement.id {
        members.push(("@id".to_string(), name(id)));
    }
    for (property, argument) in kind.arguments().iter().zip(&statement.arguments) {
        if let Some(argument) = argument {
            members.push((property.to_string(), name(argument)));
        }
    }
    if matches!(kind, Kind::HadMember | Kind::QualifiedHadMember) {
        members.push(("entity".to_string(), Json::Array(statement.arguments[1..].iter().flatten().map(name).collect())));
    }
    for (property, time) in kind.times().iter().zip(&statement.times) {
        if let Some(time) = time {
            members.push((property.to_string(), text(time)));
        }
    }
    for (element, values) in statement.attributes.indexed().iter() {
        let term = if *element.namespace == *OPENPROV_NS { openprov::short_name(kind, &element.local) } else { None };
        // a compact property has names as its values, not objects with an @id
        let (property, compact) = match term {
            Some(term) => (term.to_string(), true),
            None if *element.namespace == *PROV_NS => (element.local.to_string(), matches!(&*element.local, "type" | "location" | "role")),
            None => (element.written(), false),
        };
        members.push((property, Json::Array(values.iter().map(|attribute| of_value(attribute, compact)).collect())));
    }
    Json::Object(members)
}

fn of_value(attribute: &Attribute, compact: bool) -> Json {
    let mut members = match &attribute.value {
        Value::Name(value) if compact => return name(value),
        Value::Name(value) => return Json::Object(vec![("@id".to_string(), name(value))]),
        Value::Text(value) => vec![("@value".to_string(), text(value))],
        Value::Lang { value, lang } => {
            let mut members = vec![("@value".to_string(), text(value))];
            members.extend(lang.iter().map(|lang| ("@language".to_string(), text(lang))));
            members
        }
    };
    let datatype = &attribute.datatype;
    if !datatype.is(XSD_NS, "string") && !datatype.is(PROV_NS, "InternationalizedString") {
        // Java writes the word null for a type of the default namespace
        members.push(("@type".to_string(), Json::Text(format!("{}:{}", datatype.prefix.as_deref().unwrap_or("null"), datatype.local))));
    }
    Json::Object(members)
}

/// What a document needs of JSON
enum Json {
    Text(String),
    Array(Vec<Json>),
    Object(Vec<(String, Json)>),
}

impl Json {
    /// Jackson's `DefaultPrettyPrinter`: the members of an object on lines of their own, the elements of an array on one line
    fn write(&self, depth: usize, out: &mut String) {
        match self {
            Json::Text(text) => write_string(text, out),
            Json::Array(elements) if elements.is_empty() => out.push_str("[ ]"),
            Json::Array(elements) => {
                out.push_str("[ ");
                for (i, element) in elements.iter().enumerate() {
                    if i > 0 {
                        out.push_str(", ");
                    }
                    element.write(depth, out);
                }
                out.push_str(" ]");
            }
            Json::Object(members) if members.is_empty() => out.push_str("{ }"),
            Json::Object(members) => {
                out.push('{');
                for (i, (key, value)) in members.iter().enumerate() {
                    out.push_str(if i > 0 { ",\n" } else { "\n" });
                    out.push_str(&"  ".repeat(depth + 1));
                    write_string(key, out);
                    out.push_str(" : ");
                    value.write(depth + 1, out);
                }
                out.push('\n');
                out.push_str(&"  ".repeat(depth));
                out.push('}');
            }
        }
    }
}

/// Jackson's escapes: hexadecimal in upper case, and a character beyond U+FFFF as two of them
fn write_string(text: &str, out: &mut String) {
    out.push('"');
    for c in text.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            '\u{8}' => out.push_str("\\b"),
            '\u{c}' => out.push_str("\\f"),
            c if (c as u32) < 32 || (c as u32) > 0xffff => {
                for unit in c.encode_utf16(&mut [0; 2]) {
                    write!(out, "\\u{unit:04X}").expect("a string takes any text");
                }
            }
            c => out.push(c),
        }
    }
    out.push('"');
}
