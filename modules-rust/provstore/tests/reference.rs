//! Every line and every hash that the Java store computes is reproduced.
//!
//! `tests/reference/hashes.json` is written by a test of the Java store (`HashReferenceTest`, in
//! `modules-services2/service-templates-core`), by the code that hashes a record there; that test fails when the file is out of date.

use provstore::descriptor::{Catalogue, Simple, Template};
use provstore::line::{hash_composite, hash_simple, line};
use provstore::value::{java_double, java_float, java_instant, Value};
use serde_json::Value as Json;

fn reference() -> Json {
    serde_json::from_str(include_str!("reference/hashes.json")).expect("the reference is JSON")
}

fn catalogues(reference: &Json) -> Vec<Catalogue> {
    reference["descriptors"].as_object().unwrap().values().map(|d| Catalogue::from_json(&d.to_string()).expect("a descriptor")).collect()
}

fn simple<'a>(catalogues: &'a [Catalogue], template: &str) -> &'a Simple {
    catalogues.iter().find_map(|c| c.simple(template)).unwrap_or_else(|| panic!("no simple template {template}"))
}

fn bits(hex: &Json) -> u64 {
    u64::from_str_radix(hex.as_str().unwrap(), 16).unwrap()
}

fn value(typed: &Json) -> Value {
    if typed.is_null() {
        return Value::Null;
    }
    let (kind, v) = typed.as_object().unwrap().iter().next().unwrap();
    match kind.as_str() {
        "int" => Value::Int(v.as_i64().unwrap() as i32),
        "text" => Value::Text(v.as_str().unwrap().to_string()),
        "bool" => Value::Bool(v.as_bool().unwrap()),
        "double" => Value::Double(f64::from_bits(bits(v))),
        "timestamp" => Value::Timestamp(v.as_i64().unwrap()),
        other => panic!("a value of kind {other}"),
    }
}

fn values(list: &Json) -> Vec<Value> {
    list.as_array().unwrap().iter().map(value).collect()
}

#[test]
fn every_value_is_written_as_java_writes_it() {
    let reference = reference();
    let (mut doubles, mut floats, mut longs, mut times) = (0, 0, 0, 0);
    for case in reference["values"].as_array().unwrap() {
        let text = case["text"].as_str().unwrap();
        if let Some(b) = case.get("double") {
            assert_eq!(java_double(f64::from_bits(bits(b))), text, "the double of bits {b}");
            doubles += 1;
        } else if let Some(b) = case.get("float") {
            assert_eq!(java_float(f32::from_bits(bits(b) as u32)), text, "the float of bits {b}");
            floats += 1;
        } else if let Some(l) = case.get("long") {
            assert_eq!(Value::Long(l.as_str().unwrap().parse().unwrap()).text().unwrap().unwrap(), text);
            longs += 1;
        } else if let Some(t) = case.get("timestamp") {
            assert_eq!(java_instant(t.as_i64().unwrap()).unwrap(), text, "the time {t}");
            times += 1;
        } else {
            panic!("a case of no known kind: {case}");
        }
    }
    assert!(doubles > 800 && floats > 350 && longs == 6 && times > 200, "{doubles} doubles, {floats} floats, {longs} longs, {times} times");
}

#[test]
fn every_line_and_hash_of_a_record_is_reproduced() {
    let reference = reference();
    let catalogues = catalogues(&reference);
    let records = reference["records"].as_array().unwrap();
    for case in records {
        let template = case["template"].as_str().unwrap();
        let id = case["id"].as_i64().unwrap() as i32;
        let line = line(template, simple(&catalogues, template), &values(&case["values"])).unwrap();
        assert_eq!(line, case["line"].as_str().unwrap(), "the line of record {id}");
        let hashed = hash_simple(id, &line);
        assert_eq!(hashed.csv, case["csv"].as_str().unwrap(), "what is hashed for record {id}");
        assert_eq!(hashed.hash, case["hash"].as_str().unwrap(), "the hash of record {id}");
    }
    assert!(records.len() > 60, "{} records", records.len());
}

#[test]
fn every_hash_of_a_composite_is_reproduced() {
    let reference = reference();
    let catalogues = catalogues(&reference);
    let composites = reference["composites"].as_array().unwrap();
    let mut sizes = Vec::new();
    for case in composites {
        let template = case["template"].as_str().unwrap();
        let id = case["id"].as_i64().unwrap() as i32;
        let Some(Template::Composite(composite)) = catalogues.iter().find_map(|c| c.templates.get(template)) else { panic!("no composite {template}") };
        assert_eq!(composite.consists_of, case["element"].as_str().unwrap());
        let element = simple(&catalogues, &composite.consists_of);
        let lines: Vec<String> = case["elements"].as_array().unwrap().iter().map(|e| line(&composite.consists_of, element, &values(e)).unwrap()).collect();
        let hashed = hash_composite(id, template, &lines).expect("a composite with elements");
        assert_eq!(hashed.csv, case["csv"].as_str().unwrap(), "what is hashed for composite {id}");
        assert_eq!(hashed.hash, case["hash"].as_str().unwrap(), "the hash of composite {id}");
        sizes.push(lines.len());
    }
    assert_eq!(sizes, [4, 2, 1, 300]);
    assert!(hash_composite(1, "t", &[]).is_none());
}
