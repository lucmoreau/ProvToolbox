//! The builders that the template compiler generates in Rust, against those it generates in Java: for the same records, the same bytes.
//! The records and Java's files come from `java/Builders.java`, which `mvn -Prust test` runs; the variable `CATALOGUE_DOCUMENTS` names the file.

use prov_model::{merge, Context, DocumentError, Documents};
use serde_json::Value as Json;
use std::sync::atomic::{AtomicU64, Ordering};

fn catalogues() -> [&'static dyn Documents; 4] {
    [
        &plead_catalogue::documents::CatalogueDocuments,
        &datatypes_catalogue::documents::CatalogueDocuments,
        &pg_catalogue::documents::CatalogueDocuments,
        &ptm_catalogue::documents::CatalogueDocuments,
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
            assert_eq!(prov_model::provn::write(document).unwrap(), set[which]["provn"].as_str().unwrap(), "{which}: {:#}", set["records"]);
        }
    }
    println!("{made} documents are the same, {refused} records are refused by both");
    assert!(made > 0);
}
