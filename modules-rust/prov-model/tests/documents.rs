//! Documents against what Java writes of them (`java/Documents.java`). The variable `PROV_MODEL_DOCUMENTS` names another file than the
//! one of the repository. The neutral form has the times as they are written, so the zone of this process does not count.

use prov_model::*;
use serde_json::Value as Json;

fn text(json: &Json) -> Option<String> {
    json.as_str().map(str::to_string)
}

fn name(json: &Json) -> Option<QualifiedName> {
    json.as_array().map(|n| QualifiedName::new(n[0].as_str().unwrap(), n[1].as_str().unwrap(), n[2].as_str()))
}

fn kind(name: &str) -> Kind {
    use Kind::*;
    let kinds = [
        Entity, Activity, Agent, Used, WasGeneratedBy, WasInvalidatedBy, WasStartedBy, WasEndedBy, WasDerivedFrom, WasAssociatedWith, WasAttributedTo, ActedOnBehalfOf,
        WasInformedBy, WasInfluencedBy, SpecializationOf, QualifiedSpecializationOf, AlternateOf, QualifiedAlternateOf, HadMember, QualifiedHadMember,
    ];
    kinds.into_iter().find(|kind| format!("{kind:?}") == name).unwrap_or_else(|| panic!("the kind {name}"))
}

fn attribute(json: &Json) -> Attribute {
    let element = name(&json[0]).unwrap();
    let value = match &json[2] {
        Json::String(text) => Value::Text(text.clone()),
        value if value["name"].is_array() => Value::Name(name(&value["name"]).unwrap()),
        value => Value::Lang { value: text(&value["text"]).unwrap(), lang: text(&value["lang"]) },
    };
    Attribute { kind: AttributeKind::of(&element), element, value, datatype: name(&json[1]).unwrap() }
}

fn statement(json: &Json) -> Statement {
    let mut names = json["names"].as_array().unwrap().iter().map(name);
    let mut attributes = Attributes::default();
    json["attributes"].as_array().unwrap().iter().for_each(|a| attributes.push(attribute(a)));
    Statement {
        kind: kind(json["kind"].as_str().unwrap()),
        id: names.next().unwrap(),
        arguments: names.collect(),
        times: json["times"].as_array().unwrap().iter().map(text).collect(),
        attributes,
    }
}

fn document(json: &Json) -> Document {
    let mut document = Document::default();
    for item in json.as_array().unwrap() {
        if item["kind"] == "Bundle" {
            let statements = item["statements"].as_array().unwrap().iter().map(statement).collect();
            document.add(Bundle { id: name(&item["names"][0]).unwrap(), statements, namespace: Namespace::new() });
        } else {
            document.add(statement(item));
        }
    }
    document.update_namespaces();
    document
}

fn sets() -> Vec<Json> {
    let file = std::env::var("PROV_MODEL_DOCUMENTS").unwrap_or_else(|_| concat!(env!("CARGO_MANIFEST_DIR"), "/tests/reference/documents.json").to_string());
    let text = std::fs::read_to_string(&file).unwrap_or_else(|e| panic!("{file}: {e}"));
    let sets: Vec<Json> = serde_json::from_str(&text).unwrap();
    assert!(!sets.is_empty());
    sets
}

/// A format, and how a document is written in it; `None` if it cannot be, and Java's file is then `null`
type Format<'a> = (&'a str, fn(&Document) -> Option<String>);
const FORMATS: [Format; 6] = [
    ("jsonld", |d| Some(jsonld::write(d))),
    ("provn", |d| Some(provn::write(d).unwrap())),
    ("dot", |d| dot::write(d).ok()),
    ("dot-whole", |d| dot::write_as(d, dot::Layout::Plain, None).ok()),
    ("qualified", |d| dot::write_as(d, dot::Layout::Qualified, Some(20)).ok()),
    ("qualified-inv", |d| dot::write_as(d, dot::Layout::QualifiedInvalidation, Some(20)).ok()),
];

/// Compares what `made` gives of each set with what Java wrote, shows the first difference, and counts them
fn compare(which: &str, made: impl Fn(&[Document]) -> Document, formats: &[Format]) {
    let sets = sets();
    let mut wrong = vec![];
    for (i, set) in sets.iter().enumerate() {
        let documents: Vec<Document> = set["documents"].as_array().unwrap().iter().map(document).collect();
        let made = made(&documents);
        for (format, write) in formats {
            let (written, expected) = (write(&made), set[which][format].as_str());
            if written.is_none() || expected.is_none() {
                if written.is_some() || expected.is_some() {
                    wrong.push(format!("set {i}, {which}.{format}: refused by {}", if written.is_none() { "Rust only" } else { "Java only" }));
                }
                continue;
            }
            let (written, expected) = (written.unwrap(), expected.unwrap());
            if written != expected {
                let line = written.lines().zip(expected.lines()).position(|(a, b)| a != b).unwrap_or(0);
                let at = |text: &str| text.lines().nth(line).unwrap_or("").to_string();
                wrong.push(format!("set {i}, {which}.{format}, line {}\n  rust {}\n  java {}", line + 1, at(&written), at(expected)));
            }
        }
    }
    assert!(wrong.is_empty(), "{} of {} differ:\n{}", wrong.len(), sets.len() * formats.len(), wrong[..wrong.len().min(3)].join("\n"));
    println!("{} files of {which} are the same", sets.len() * formats.len());
}

#[test]
fn documents_are_written_as_in_java() {
    compare("direct", |documents| documents[0].clone(), &FORMATS);
}

#[test]
fn merged_documents_are_written_as_in_java() {
    compare("merged", |documents| merge(documents), &FORMATS);
}

#[test]
fn five_thousand_records_are_merged() {
    let name = |kind: &str, i: usize| QualifiedName::new("http://a.org/", &format!("{kind}/{i}"), Some("a"));
    let document = |i: usize| {
        let (entity, activity, agent) = (name("e", i), name("a", 0), name("g", 0));
        let mut document = Factory.new_document();
        document.add(Factory.new_entity(Some(&entity), vec![]).unwrap());
        document.add(Factory.new_used(None, Some(&activity), Some(&entity), None, vec![]).unwrap());
        document.add(Factory.new_was_associated_with(Some(&name("w", 0)), Some(&activity), Some(&agent), Some(&entity), vec![]).unwrap());
        document
    };
    let documents: Vec<Document> = (0..5000).map(document).collect();
    let start = std::time::Instant::now();
    let merged = merge(&documents);
    assert_eq!(merged.items.len(), 15_000);
    println!("merged in {:?}", start.elapsed());
}
