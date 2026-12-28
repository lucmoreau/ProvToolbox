//! The builders that the template compiler generates in Rust, against those it generates in Java: for the same records, the same bytes.
//! The records and Java's files come from `java/Builders.java`, which `mvn test` runs (profile `rust`); the variable `CATALOGUE_DOCUMENTS` names the file.

use prov_model::{merge, Context, DocumentError, Documents};
use serde_json::Value as Json;
use std::sync::atomic::{AtomicU64, Ordering};

fn catalogues() -> [&'static dyn Documents; 5] {
    [
        &plead_catalogue::documents::CatalogueDocuments,
        &datatypes_catalogue::documents::CatalogueDocuments,
        &pg_catalogue::documents::CatalogueDocuments,
        &ptm_catalogue::documents::CatalogueDocuments,
        &forms_catalogue::documents::CatalogueDocuments,
    ]
}

/// A context whose new identifiers are counted from a number, as Java's were
fn context(variables: &Json, first: u64) -> Context {
    let next = AtomicU64::new(first);
    let context = Context::new("").with_identifiers(move || format!("00000000-0000-4000-8000-{:012}", next.fetch_add(1, Ordering::Relaxed)));
    variables.as_object().unwrap().iter().fold(context, |context, (name, value)| context.with_variable(name, value.as_str().unwrap()))
}

#[test]
fn a_record_gives_the_bytes_of_java() {
    let Ok(file) = std::env::var("CATALOGUE_DOCUMENTS") else {
        eprintln!("not tested: CATALOGUE_DOCUMENTS does not name the file that java/Builders.java writes");
        return;
    };
    let json: Json = serde_json::from_str(&std::fs::read_to_string(file).unwrap()).unwrap();
    let (mut made, mut refused) = (0, 0);
    for set in json["sets"].as_array().unwrap() {
        let mut documents = Vec::new();
        for record in set["records"].as_array().unwrap() {
            let context = context(&json["variables"], record["first"].as_u64().unwrap());
            let (template, values) = (record["template"].as_str().unwrap(), record["values"].as_object().unwrap());
            let document = catalogues().iter().map(|c| c.document(template, values, &context)).find(|d| !matches!(d, Err(DocumentError::UnknownTemplate))).unwrap_or_else(|| panic!("no builder of {template}"));
            match (document, record["refused"].as_bool().unwrap()) {
                (Ok(document), false) => documents.push(document),
                (Err(_), true) => refused += 1,
                (Ok(_), true) => panic!("Java refuses this record, and not Rust: {record:#}"),
                (Err(error), false) => panic!("{error}: {record:#}"),
            }
        }
        made += documents.len();
        let Some(first) = documents.first() else { continue };
        for (which, document) in [("direct", first), ("merged", &merge(&documents))] {
            assert_eq!(prov_model::jsonld::write(document), set[which]["jsonld"].as_str().unwrap(), "{which}: {:#}", set["records"]);
            assert_eq!(prov_model::dot::write(document).unwrap(), set[which]["dot"].as_str().unwrap(), "{which}: {:#}", set["records"]);
            assert_eq!(prov_model::provn::write(document).unwrap(), set[which]["provn"].as_str().unwrap(), "{which}: {:#}", set["records"]);
        }
    }
    println!("{made} documents are the same, {refused} records are refused by both");
    assert!(made > 0);
}

#[test]
fn a_bean_and_its_values_give_the_same_document() {
    use datatypes_catalogue::org::openprovenance::prov::template::library::datatypes::client::common::{dt_measuring_bean::DtMeasuringBean, dt_measuring_document::DtMeasuringDocument};
    let values = serde_json::json!({"isA": "dt_measuring", "measurement": 1, "sample": 2, "measuring": 3, "note": "a \"note\"", "quantity": 4, "reading": 1e7, "valid": false, "start": "2026-07-01T10:00:00Z"});
    let bean: DtMeasuringBean = serde_json::from_value(values.clone()).unwrap();
    let context = || context(&serde_json::json!({}), 7);
    let from_bean = prov_model::provn::write(&DtMeasuringDocument::from_bean(&context(), &bean).unwrap()).unwrap();
    assert_eq!(from_bean, prov_model::provn::write(&DtMeasuringDocument::from_values(&context(), values.as_object().unwrap()).unwrap()).unwrap());
    assert!(from_bean.contains("1.0E7") && from_bean.contains("activity(act:3,2026-07-01T"), "{from_bean}");
}

#[test]
fn a_transient_value_is_in_no_document() {
    let values = serde_json::json!({"secret_agent": 1, "secret": "dropped", "secret_key": "logged only", "match": 5, "type": "seen"});
    let variables = serde_json::json!({"game_ns": "http://game#", "pgo_ns": "http://pgo#", "prov_ns": prov_model::PROV_NS, "uuid_ns": "urn:uuid:"});
    let document = forms_catalogue::documents::CatalogueDocuments.document("org.openprovenance.prov.template.forms.FmTyping", values.as_object().unwrap(), &context(&variables, 0)).unwrap();
    for text in [prov_model::provn::write(&document).unwrap(), prov_model::jsonld::write(&document)] {
        assert!(text.contains("seen") && !text.contains("dropped") && !text.contains("logged only") && !text.contains("secret_key"), "{text}");
    }
}

/// A membership says that a member is there: without its member it is left out, in each of its forms, and the rest of the record stays (T81)
#[test]
fn a_membership_without_its_member_is_left_out() {
    let written = |values: Json| {
        let context = context(&serde_json::json!({"PROV_API": "http://localhost:8080"}), 0);
        prov_model::provn::write(&forms_catalogue::documents::CatalogueDocuments.document("org.openprovenance.prov.template.forms.FmQualifying", values.as_object().unwrap(), &context).unwrap()).unwrap()
    };
    let memberships = |text: &str| text.matches("hadMember(").count();
    assert_eq!(memberships(&written(serde_json::json!({"general": 1, "specific": 2, "other": 3, "membership": 4, "joined": "true"}))), 3);
    assert_eq!(memberships(&written(serde_json::json!({"general": 1, "specific": 2, "membership": 4, "joined": "true"}))), 2);
    assert_eq!(memberships(&written(serde_json::json!({"general": 1, "other": 3, "membership": 4, "joined": "true"}))), 1);
    let none = written(serde_json::json!({"general": 1, "membership": 4, "joined": "true"}));
    assert!(memberships(&none) == 0 && none.contains("entity(") , "{none}");
}
