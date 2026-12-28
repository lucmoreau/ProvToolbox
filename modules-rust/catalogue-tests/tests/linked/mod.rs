//! The builders of the library's catalogues, for the servers of the tests; and the program of the catalogue plead.
#![allow(dead_code)]

use prov_model::Documents;
use provstore::descriptor::Catalogue;
use std::sync::Arc;

/// The builders of a catalogue of the library, by the package of its templates; none for another catalogue.
pub fn builders_of(catalogue: &Catalogue) -> Option<Arc<dyn Documents>> {
    let package = catalogue.templates.keys().next()?.strip_prefix("org.openprovenance.prov.template.library.")?.split('.').next()?;
    Some(match package {
        "plead" => Arc::new(plead_catalogue::documents::CatalogueDocuments),
        "ptm" => Arc::new(ptm_catalogue::documents::CatalogueDocuments),
        "datatypes" => Arc::new(datatypes_catalogue::documents::CatalogueDocuments),
        _ => return None,
    })
}

/// The program that the template compiler generates for the catalogue plead, built by cargo as a user builds it.
pub fn program() -> String {
    let target = std::path::PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("programs");
    let manifest = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../modules-template/prov-template-library/target/rust/plead/Cargo.toml");
    let built = std::process::Command::new(env!("CARGO")).args(["build", "--offline", "--features", "server", "--manifest-path"]).arg(manifest).arg("--target-dir").arg(&target).output().unwrap();
    assert!(built.status.success(), "{}", String::from_utf8_lossy(&built.stderr));
    target.join("debug/plead_catalogue_server").display().to_string()
}
