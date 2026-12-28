//! The descriptors that the compiler writes for the catalogues of prov-template-library are read, whole: a field this crate does not
//! know is an error, so the compiler and this crate cannot drift apart unnoticed.
//!
//! The descriptors are written by the Maven build of `modules-template/prov-template-library`; without them, the tests say so and pass.

use provstore_api::descriptor::{Catalogue, DescriptorError, Template};
use std::path::PathBuf;

fn descriptor(catalogue: &str) -> Option<String> {
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../modules-template/prov-template-library/target/template_library/template_library_cli/src/main/resources")
        .join(format!("prov-template-library-{catalogue}.catalogue.json"));
    match std::fs::read_to_string(&path) {
        Ok(s) => Some(s),
        Err(_) => {
            eprintln!("[provstore-api] no descriptor at {}: build prov-template-library first; not tested", path.display());
            None
        }
    }
}

#[test]
fn the_library_s_descriptors_are_read() {
    for (name, simple, composite) in [("plead", 6, 1), ("ptm", 3, 0), ("pg", 2, 0), ("datatypes", 3, 1)] {
        let Some(json) = descriptor(name) else { return };
        let c = Catalogue::from_json(&json).unwrap_or_else(|e| panic!("{name}: {e}"));
        let simples = c.templates.values().filter(|t| matches!(t, Template::Simple(_))).count();
        assert_eq!((simples, c.templates.len() - simples), (simple, composite), "{name}");
        assert_eq!(c.sql_file.as_deref(), Some(format!("prov-template-library-{name}.sql").as_str()));
        for t in c.templates.values() {
            if let Template::Simple(s) = t {
                assert!(!s.variables.is_empty() && s.nodes.iter().all(|p| s.variables[*p - 1].node), "{}: nodes", s.name);
                for (from, to) in &s.successors {
                    assert!(*from >= 1 && *from <= s.variables.len() && to.iter().all(|p| *p >= 1 && *p <= s.variables.len()), "{}: positions", s.name);
                }
            }
        }
        // written back, it is the same document
        let again = Catalogue::from_json(&serde_json::to_string(&c).unwrap()).unwrap();
        assert_eq!(c, again);
    }
}

#[test]
fn a_composite_names_its_elements_template() {
    let Some(json) = descriptor("plead") else { return };
    let c = Catalogue::from_json(&json).unwrap();
    let Template::Composite(k) = &c.templates["org.openprovenance.prov.template.library.plead.PleadTransformingComposite"] else { panic!("not a composite") };
    assert_eq!(c.elements_of(k).name, "plead_transforming");
    assert_eq!(k.sharing, ["transformed_file", "transforming"]);
    assert_eq!(k.linker, "plead_transforming_composite_linker");
}

#[test]
fn another_version_an_unknown_field_and_a_dangling_composite_are_refused() {
    let Some(json) = descriptor("plead") else { return };
    let mut v: serde_json::Value = serde_json::from_str(&json).unwrap();
    v["descriptor_version"] = 2.into();
    assert!(matches!(Catalogue::from_json(&v.to_string()), Err(DescriptorError::Version { found: 2, read: 1 })));

    let mut v: serde_json::Value = serde_json::from_str(&json).unwrap();
    v["templates"]["org.openprovenance.prov.template.library.plead.PleadTraining"]["surprise"] = true.into();
    assert!(matches!(Catalogue::from_json(&v.to_string()), Err(DescriptorError::Json(_))));

    let mut v: serde_json::Value = serde_json::from_str(&json).unwrap();
    v["templates"].as_object_mut().unwrap().remove("org.openprovenance.prov.template.library.plead.PleadTransforming");
    let e = Catalogue::from_json(&v.to_string()).unwrap_err();
    assert!(matches!(e, DescriptorError::Dangling { .. }), "{e}");
    assert!(e.to_string().contains("PleadTransformingComposite"));
}
