//! PROV-N, as Java's `NotationConstructor` writes it

use crate::error::ModelError;
use crate::model::{Attribute, AttributeKind, Bundle, Document, Item, Kind, QualifiedName, Statement, Value};
use crate::namespace::Namespace;
use crate::{openprov, OPENPROV_NS, PROVEXT_NS, PROV_NS, XSD_NS};
use std::fmt::Write;
use std::sync::Arc;

type Written = Result<String, ModelError>;

/// The document in PROV-N. Its namespaces are [up to date](Document::update_namespaces).
pub fn write(document: &Document) -> Written {
    let namespace = with_extensions(document);
    let mut out = format!("document\n{}", declarations(&namespace));
    for item in &document.items {
        if let Item::Statement(statement) = item {
            write_statement(statement, &namespace, &mut out)?;
        }
    }
    let parent = Arc::new(namespace);
    for item in &document.items {
        if let Item::Bundle(Bundle { id, statements, namespace }) = item {
            writeln!(out, "bundle {}\n{}", namespace.write(id)?, declarations(namespace)).expect("a string takes any text");
            let mut inside = namespace.clone();
            inside.parent = Some(parent.clone());
            for statement in statements {
                write_statement(statement, &inside, &mut out)?;
            }
            out.push_str("endBundle\n");
        }
    }
    out.push_str("endDocument\n");
    Ok(out)
}

/// The document's namespaces, with the prefixes `provext` and `openprov` where a statement needs them
fn with_extensions(document: &Document) -> Namespace {
    let mut missing = vec![];
    if document.statements().any(is_extended) && !document.namespace.declares("provext") {
        missing.push(("provext", PROVEXT_NS));
    }
    if document.statements().any(openprov::is_used_by) && !document.namespace.declares("openprov") {
        missing.push(("openprov", OPENPROV_NS));
    }
    if missing.is_empty() {
        return document.namespace.clone();
    }
    let mut namespace = document.namespace.copy();
    missing.into_iter().for_each(|(prefix, uri)| namespace.register(Some(prefix), uri));
    namespace
}

/// A relation that PROV gives neither an identifier nor attributes, and that has some. A label does not count.
fn is_extended(statement: &Statement) -> bool {
    use AttributeKind::*;
    matches!(statement.kind, Kind::QualifiedSpecializationOf | Kind::QualifiedAlternateOf | Kind::QualifiedHadMember)
        && (statement.id.is_some() || statement.attributes.in_order(&[Type, Value, Location, Role, Other]).next().is_some())
}

fn declarations(namespace: &Namespace) -> String {
    let mut out = namespace.default_namespace().map_or(String::new(), |default| format!("default <{default}>\n"));
    for (prefix, uri) in namespace.prefixes() {
        if prefix != "_" && prefix != "prov" && !(prefix == "xsd" && uri == XSD_NS) {
            writeln!(out, "prefix {prefix} <{uri}>").expect("a string takes any text");
        }
    }
    out
}

fn write_statement(statement: &Statement, namespace: &Namespace, out: &mut String) -> Result<(), ModelError> {
    use AttributeKind::*;
    let id = statement.id.as_ref().map(|id| namespace.write(id)).transpose()?;
    let id_and = id.as_ref().map_or(String::new(), |id| format!("{id};"));
    let argument = |i: usize| -> Written { statement.arguments[i].as_ref().map_or(Ok("-".to_string()), |name| namespace.write(name)) };
    let time = |i: usize| statement.times[i].as_deref().unwrap_or("-");
    let attributes = statement.attributes.in_order(&[Type, Label, Location, Value, Role, Other]).map(|a| written_attribute(a, statement.kind, namespace)).collect::<Result<Vec<_>, _>>()?;
    let extension = if id.is_some() || !attributes.is_empty() { "provext:" } else { "" };
    let attributes = if attributes.is_empty() { String::new() } else { format!(",[{}]", attributes.join(", ")) };
    let element = || id.clone().unwrap_or_else(|| "-".to_string());
    // the arguments that every relation of two names has
    let two = |relation: &str, comma: &str| -> Written { Ok(format!("{relation}({id_and}{}{comma}{}", argument(0)?, argument(1)?)) };
    let start = match statement.kind {
        Kind::Entity => format!("entity({}", element()),
        Kind::Agent => format!("agent({}", element()),
        Kind::Activity => format!("activity({},{},{}", element(), time(0), time(1)),
        Kind::Used => format!("{},{}", two("used", ",")?, time(0)),
        Kind::WasGeneratedBy => format!("{},{}", two("wasGeneratedBy", ",")?, time(0)),
        Kind::WasInvalidatedBy => format!("{},{}", two("wasInvalidatedBy", ",")?, time(0)),
        Kind::WasStartedBy => format!("{},{},{}", two("wasStartedBy", ",")?, argument(2)?, time(0)),
        Kind::WasEndedBy => format!("{},{},{}", two("wasEndedBy", ",")?, argument(2)?, time(0)),
        Kind::WasDerivedFrom if statement.arguments[2..].iter().all(Option::is_none) => two("wasDerivedFrom", ", ")?,
        Kind::WasDerivedFrom => format!("{}, {}, {}, {}", two("wasDerivedFrom", ", ")?, argument(2)?, argument(3)?, argument(4)?),
        Kind::WasAssociatedWith => format!("{},{}", two("wasAssociatedWith", ",")?, argument(2)?),
        Kind::WasAttributedTo => two("wasAttributedTo", ", ")?,
        Kind::ActedOnBehalfOf => format!("{},{}", two("actedOnBehalfOf", ",")?, argument(2)?),
        Kind::WasInformedBy => two("wasInformedBy", ",")?,
        Kind::WasInfluencedBy => two("wasInfluencedBy", ",")?,
        Kind::SpecializationOf | Kind::QualifiedSpecializationOf => two(&format!("{extension}specializationOf"), ",")?,
        Kind::AlternateOf | Kind::QualifiedAlternateOf => two(&format!("{extension}alternateOf"), ",")?,
        Kind::HadMember | Kind::QualifiedHadMember => {
            // PROV-N relates one entity at a time
            for i in 1..statement.arguments.len() {
                writeln!(out, "{extension}hadMember({id_and}{},{}{attributes})", argument(0)?, argument(i)?).expect("a string takes any text");
            }
            return Ok(());
        }
    };
    writeln!(out, "{start}{attributes})").expect("a string takes any text");
    Ok(())
}

fn written_attribute(attribute: &Attribute, kind: Kind, namespace: &Namespace) -> Written {
    let element = &attribute.element;
    let term = if *element.namespace == *OPENPROV_NS { openprov::short_name(kind, &element.local) } else { None };
    let element = match term {
        Some(term) => namespace.write(&QualifiedName::new(OPENPROV_NS, term, Some("openprov")))?,
        None => namespace.write(element)?,
    };
    let datatype = || namespace.write(&attribute.datatype);
    let value = match &attribute.value {
        Value::Name(name) => format!("'{}'", namespace.write(name)?),
        Value::Lang { value, lang } => {
            let lang = lang.as_ref().map_or(String::new(), |lang| format!("@{lang}"));
            let datatype = if attribute.datatype.is(PROV_NS, "InternationalizedString") { String::new() } else { format!(" %% {}", datatype()?) };
            format!("\"{}\"{lang}{datatype}", on_one_line(value))
        }
        Value::Text(value) if value.contains('\n') => format!("\"\"\"{}\"\"\" %% {}", escaped(value), datatype()?),
        Value::Text(value) => format!("\"{}\" %% {}", on_one_line(value), datatype()?),
    };
    Ok(format!("{element} = {value}"))
}

fn escaped(text: &str) -> String {
    text.replace('\\', "\\\\").replace('"', "\\\"")
}

fn on_one_line(text: &str) -> String {
    escaped(text).replace('\n', "\\n").replace('\r', "\\r")
}
