//! The service of a catalogue: its records as PROV documents over HTTP, the same bytes as the Java service makes of the same records in
//! the same database, for each principal; and what it says of a record that has no document.
//!
//! These tests need PostgreSQL, and for the comparison the Maven build of `modules-services2/service-templates-core`; without them
//! they say so and pass.

#[path = "../../provstore/tests/common/mod.rs"]
mod common;
#[path = "../../provstore-server/tests/support/mod.rs"]
mod support;

use common::driver::{java, records, script};
use provstore::descriptor::Template;
use provstore_server::Config;
use serde_json::{json, Value as Json};
use support::{call, get, post, submit, PRINCIPAL};

const PLEAD: &str = "org.openprovenance.prov.template.library.plead.";

fn settings() -> Config {
    Config { access: provstore_server::Access::Proxy, principal_header: Some(PRINCIPAL.into()), readers: vec!["rita".into()], ..support::config() }
}

/// An answer against the Java store's to the same question: the same document, or refused by both.
fn compare(what: &str, by_java: &Json, format: &str, answer: &support::Answer) -> bool {
    match by_java.get(format).and_then(Json::as_str) {
        Some(expected) => {
            assert_eq!(answer.status, 200, "{what}: {}", answer.body);
            assert_eq!(answer.header("Content-Type"), Some(if format == "provn" { "text/provenance-notation;charset=UTF-8" } else { "application/ld+json" }));
            assert_eq!(answer.body, expected, "{what}.{format}");
            true
        }
        None => {
            assert_eq!(answer.status, 500, "{what}: the Java service refuses it: {by_java}, and not this server: {}", answer.body);
            false
        }
    }
}

#[test]
fn a_record_is_the_document_of_the_java_service_for_each_principal() {
    support::run(a_record_is_the_document_of_the_java_service_for_each_principal_);
}

async fn a_record_is_the_document_of_the_java_service_for_each_principal_() {
    for name in ["plead", "ptm", "datatypes"] {
        let database = format!("service_{name}");
        let Some((config, catalogue)) = common::installed(&database, common::library(name)) else { return };
        let steps = script(&catalogue, "service");
        let Some(first) = java(&database, name, &steps) else { return };
        let made = records(&steps, &first);
        let client = common::client(&database).await;
        // bob is granted a record of joe; and, where there is a composite, a composite with one of its elements
        let mut granted = vec![made.iter().find(|(fqn, _, p)| p == "joe" && matches!(catalogue.templates[fqn], Template::Simple(_))).map(|(fqn, id, _)| (catalogue.templates[fqn].name().to_string(), *id as i32)).unwrap()];
        for (fqn, id, _) in &made {
            if let Template::Composite(composite) = &catalogue.templates[fqn] {
                let element: i32 = client.query_one(&format!("SELECT min(simple) FROM {} WHERE composite = $1", composite.linker), &[&(*id as i32)]).await.unwrap().get(0);
                granted.push((composite.name.clone(), *id as i32));
                granted.push((catalogue.elements_of(composite).name.clone(), element));
            }
        }
        for (table, id) in &granted {
            client.execute("INSERT INTO access_control(record, authorized) SELECT id, 'bob' FROM record_index WHERE table_name = $1 AND key = $2", &[table, id]).await.unwrap();
        }
        let mut asked = vec![json!({"op": "readers", "readers": ["rita"], "principal": "rita"})];
        for principal in ["joe", "ann", "bob", "rita", "zoe"] {
            asked.extend(made.iter().map(|(fqn, id, _)| json!({"op": "document", "template": fqn, "id": id, "principal": principal})));
            asked.push(json!({"op": "document", "template": made[0].0, "id": 100_000, "principal": principal}));
        }
        let by_java = java(&database, name, &json!(asked)).unwrap();
        let mut running = support::start(config, &catalogue, settings()).await;
        let mut server = support::Conversation::open(&running.address).await;
        let mut said: std::collections::BTreeMap<&str, (usize, usize, usize)> = Default::default();
        for (step, j) in asked.iter().zip(&by_java).skip(1) {
            let principal = step["principal"].as_str().unwrap();
            let count = said.entry(principal).or_default();
            for format in ["jsonld", "provn"] {
                let path = format!("/template/{}/{}.{format}", step["template"].as_str().unwrap(), step["id"]);
                let answer = server.ask("GET", &path, principal, "").await;
                match compare(&format!("{name}, {principal}, {path}"), j, format, &answer) {
                    false => count.2 += 1,
                    true if format == "provn" && !answer.body.contains("(") => count.1 += 1,
                    true => count.0 += 1,
                }
            }
        }
        assert_eq!(said["zoe"].0, (asked.len() - 1) / 5, "zoe may read nothing: {said:?}");
        assert!(said["joe"].0 > said["bob"].0 && said["rita"].0 > said["joe"].0, "{said:?}");
        eprintln!("[catalogue-tests] {name}: {} records, by principal the documents (with statements or in PROV-JSONLD, without statements in PROV-N, refused by both): {said:?}", made.len());
        running.stop().await;
    }
}

#[test]
fn lists_variables_and_live_nodes_are_the_documents_of_the_java_service() {
    support::run(lists_variables_and_live_nodes_are_the_documents_of_the_java_service_);
}

async fn lists_variables_and_live_nodes_are_the_documents_of_the_java_service_() {
    for name in ["plead", "ptm", "datatypes"] {
        let database = format!("nodes_{name}");
        let Some((config, catalogue)) = common::installed(&database, common::library(name)) else { return };
        let steps = script(&catalogue, "nodes");
        let Some(first) = java(&database, name, &steps) else { return };
        let mut running = support::start(config, &catalogue, settings()).await;
        let mut made = records(&steps, &first);
        made.extend(common::driver::chains(&running.server.store, &catalogue, &database).await.into_iter().map(|(fqn, id, p)| (fqn, i64::from(id), p)));
        let mut asked = vec![json!({"op": "readers", "readers": ["rita"], "principal": "rita"})];
        for principal in ["joe", "rita", "zoe"] {
            // all the records; the first ones, one of them twice and one that is not there; none
            let key = |(fqn, id, _): &(String, i64, String)| json!({"isA": fqn, "ID": id});
            let mut some: Vec<Json> = made.iter().take(9).rev().map(key).collect();
            some.extend([key(&made[3]), json!({"isA": made[0].0, "ID": 100_000})]);
            for list in [made.iter().map(key).collect(), some, vec![]] {
                asked.push(json!({"op": "document", "key": list, "principal": principal}));
            }
            for (fqn, id, _) in &made {
                let variables: Vec<&str> = match &catalogue.templates[fqn] {
                    Template::Simple(simple) => simple.variables.iter().map(|v| v.name.as_str()).collect(),
                    Template::Composite(composite) => catalogue.elements_of(composite).variables.iter().map(|v| v.name.as_str()).collect(),
                };
                asked.extend(variables.iter().chain(&["nothing"]).map(|variable| json!({"op": "node", "template": fqn, "id": id, "variable": variable, "principal": principal})));
            }
            for relation in &catalogue.search {
                // (beyond 30 records that mention a node, neither service says which are taken)
                asked.extend((1..=12).chain([100_000]).map(|id| json!({"op": "live_node", "relation": relation, "id": id, "principal": principal})));
            }
        }
        let by_java = java(&database, name, &json!(asked)).unwrap();
        let mut server = support::Conversation::open(&running.address).await;
        let mut said: std::collections::BTreeMap<String, [usize; 5]> = Default::default();
        for (step, j) in asked.iter().zip(&by_java).skip(1) {
            let (principal, op) = (step["principal"].as_str().unwrap(), step["op"].as_str().unwrap());
            let count = said.entry(op.to_string()).or_default();
            for format in ["jsonld", "provn"] {
                let (path, answer) = match op {
                    "document" => (format!("/templates.{format}"), server.ask("POST", &format!("/templates.{format}"), principal, &json!({"key": step["key"]}).to_string()).await),
                    "node" => {
                        let path = format!("/template/{}/{}/{}.{format}", step["template"].as_str().unwrap(), step["id"], step["variable"].as_str().unwrap());
                        (path.clone(), server.ask("GET", &path, principal, "").await)
                    }
                    _ => {
                        let path = format!("/live/{}/{}.{format}", step["relation"].as_str().unwrap(), step["id"]);
                        (path.clone(), server.ask("GET", &path, principal, "").await)
                    }
                };
                if j.get("error").is_some() && matches!(step["template"].as_str().map(|t| &catalogue.templates[t]), Some(Template::Composite(_))) {
                    // the Java service fails for every variable of a composite: here it is that of the elements
                    assert!(answer.status == 200 || answer.status == 400, "{name}, {principal}, {path}: {}", answer.body);
                    count[4] += 1;
                } else if j.get("error").is_some() && op != "document" {
                    // the Java service fails for a variable without value, and for one that names nothing: here a document without statements, and 400
                    let empty = answer.status == 200 && if format == "provn" { !answer.body.contains("(") } else { answer.body.contains("\"@graph\"") && !answer.body.contains("\"@id\"") };
                    assert!(empty || answer.status == 400, "{name}, {principal}, {path}: {j}\n{} {}", answer.status, answer.body);
                    count[if empty { 2 } else { 3 }] += 1;
                } else {
                    assert!(compare(&format!("{name}, {principal}, {path}"), j, format, &answer), "{path}");
                    count[usize::from(format == "provn" && !answer.body.contains("("))] += 1;
                }
            }
        }
        eprintln!("[catalogue-tests] {name}: {} records; the same documents, the same without statements, and where Java fails, without statements, or refused, and for a composite: {said:?}", made.len());
        running.stop().await;
    }
}

#[test]
fn the_type_of_a_document_and_what_is_refused() {
    support::run(the_type_of_a_document_and_what_is_refused_);
}

async fn the_type_of_a_document_and_what_is_refused_() {
    let Some((config, catalogue)) = common::installed("types", common::library("plead")) else { return };
    let mut running = support::start(config, &catalogue, settings()).await;
    let address = running.address.clone();
    let fqn = format!("{PLEAD}PleadTransforming");
    let record = json!({"isA": fqn, "filename": "a.csv", "file": 1, "method": 2, "n_rows": 3});
    let made = submit(&address, "joe", None, &json!([record])).await.json()[0].clone();
    let (id, file) = (made["ID"].clone(), made["transformed_file"].clone());
    // more records that mention the file than are read for its node
    let mut using = record.clone();
    using["file"] = file.clone();
    submit(&address, "joe", None, &json!(vec![using; 40])).await;
    let accepting = |path: String, accept: &'static str| {
        let address = address.clone();
        async move { call(&address, "GET", &path, &[(PRINCIPAL, "joe"), ("Accept", accept)], "").await }
    };
    let node = format!("/live/file/{file}");
    for (accept, media_type) in [("text/provenance-notation", "text/provenance-notation;charset=UTF-8"), ("application/ld+json, text/provenance-notation", "text/provenance-notation;charset=UTF-8"), ("application/*", "application/ld+json"), ("*/*", "application/ld+json")] {
        let answer = accepting(node.clone(), accept).await;
        assert_eq!((answer.status, answer.header("Content-Type")), (200, Some(media_type)), "{accept}");
        assert!(answer.body.contains(&format!("file:{file}")) && !answer.body.contains("method:2"), "{}", answer.body);
    }
    assert_eq!(accepting(node.clone(), "application/json").await.status, 406);
    // the address of a node is in the documents: it is followed as it is
    let document = accepting(format!("/template/{fqn}/{id}/method"), "text/provenance-notation").await;
    assert!(document.status == 200 && document.body.contains("provapi/live/method/") && document.body.contains("entity(method:2"), "{}", document.body);
    assert_eq!(document.body.matches("entity(").count(), 1);

    let of = |body: Json| { let address = address.clone(); async move { post(&address, "/templates.provn", "joe", &body).await } };
    assert_eq!(of(json!({"key": [{"isA": "no.such.Template", "ID": 1}]})).await.status, 400);
    assert_eq!(of(json!({"key": [{"isA": fqn}]})).await.status, 400);
    assert_eq!(of(json!([])).await.status, 400);
    assert_eq!(post(&address, "/templates.txt", "joe", &json!({"key": []})).await.status, 400);
    for (path, status) in [
        (format!("/template/{fqn}/{id}/filename"), 400),
        (format!("/template/{fqn}/{id}/nothing.provn"), 400),
        (format!("/template/{fqn}/{id}/method.txt"), 400),
        (format!("/template/{fqn}/one/method"), 404),
        ("/live/method/two".into(), 404),
        ("/live/nothing/1".into(), 400),
        ("/live/x;%20drop/1".into(), 400),
    ] {
        let answer = get(&address, &path, "joe").await;
        assert_eq!(answer.status, status, "{path}: {}", answer.body);
    }
    assert_eq!(call(&address, "POST", "/live/method/2", &[], "").await.status, 405);
    assert_eq!(call(&address, "GET", "/templates.provn", &[], "").await.status, 405);
    running.stop().await;
}

#[test]
fn a_record_that_has_no_document_is_refused_and_its_values_are_not_said() {
    support::run(a_record_that_has_no_document_is_refused_and_its_values_are_not_said_);
}

async fn a_record_that_has_no_document_is_refused_and_its_values_are_not_said_() {
    let Some((config, catalogue)) = common::installed("no_document", common::library("plead")) else { return };
    support::keep_logs();
    let mut running = support::start(config, &catalogue, settings()).await;
    let fqn = format!("{PLEAD}PleadTransforming");
    let answer = submit(&running.address, "joe", None, &json!([{"isA": fqn, "filename": "kept secret.csv", "file": 1, "method": 2, "n_rows": 3, "start": "2024-03-01T10:20:30Z"}])).await;
    assert_eq!(answer.status, 200, "{}", answer.body);
    let id = answer.json()[0]["ID"].clone();
    let document = get(&running.address, &format!("/template/{fqn}/{id}.provn"), "joe").await;
    assert!(document.status == 200 && document.body.contains("kept secret.csv") && document.body.contains("http://localhost:8080/ems/provapi/live/"), "{}", document.body);
    // extensions that are not a document's; a template that is not of the catalogue
    assert_eq!(get(&running.address, &format!("/template/{fqn}/{id}.txt"), "joe").await.status, 400);
    assert_eq!(get(&running.address, "/template/no.such.Template/1.provn", "joe").await.status, 400);
    assert!(support::logs().iter().any(|l| l.contains(&format!("GET /template/{fqn}/{id}.provn -> 200"))));

    // a value that the database holds, and that is not of the template: a time that is none
    struct Broken;
    impl prov_model::Documents for Broken {
        fn document(&self, _: &str, values: &prov_model::documents::Values, _: &prov_model::Context) -> Result<prov_model::Document, prov_model::DocumentError> {
            prov_model::documents::time("filename", values["filename"].as_str().map(prov_model::Datum::from).as_ref()).map(|_| prov_model::Document::default())
        }
        fn name(&self, _: &str, _: &prov_model::documents::Values, _: &str, _: &prov_model::Context) -> Result<Option<prov_model::QualifiedName>, prov_model::DocumentError> {
            Ok(None)
        }
    }
    running.stop().await;
    let (config, _) = (provstore::StoreConfig::new(&common::cluster().unwrap().connection("no_document")).unwrap(), ());
    let store = provstore::Store::connect(config, catalogue.clone()).await.unwrap();
    let server = provstore_server::Server::new(store, settings()).unwrap().with_documents(std::sync::Arc::new(Broken)).unwrap();
    let request = provstore_server::http::Request { method: "GET".into(), target: format!("/template/{fqn}/{id}.provn"), headers: vec![(PRINCIPAL.to_lowercase(), "joe".into())], body: Vec::new() };
    let refused = server.answer(&request).await;
    let body = String::from_utf8(refused.body.clone()).unwrap();
    assert!(refused.status == 500 && body.contains("filename") && !body.contains("kept secret"), "{body}");
    let logs = support::logs();
    let ours: Vec<&String> = logs.iter().filter(|l| l.split(' ').nth(1).is_some_and(|target| target.starts_with("prov"))).collect();
    assert!(ours.iter().any(|l| l.starts_with("WARN ") && l.contains("the value of filename")) && !ours.iter().any(|l| l.contains("kept secret")), "{ours:#?}");
}

/// The program that is built for the catalogue: it installs its own SQL, needs no descriptor, and refuses another catalogue's.
#[test]
fn the_program_of_a_catalogue_installs_and_serves_without_a_file() {
    support::run(the_program_of_a_catalogue_installs_and_serves_without_a_file_);
}

async fn the_program_of_a_catalogue_installs_and_serves_without_a_file_() {
    let Some(cluster) = common::cluster() else { return };
    let program = program!();
    cluster.create("own_program");
    let run = |arguments: &[&str], environment: &[(&str, &str)]| {
        let mut command = std::process::Command::new(&program);
        command.args(arguments).env("PROVSTORE_DATABASE", cluster.connection("own_program")).env("TZ", "Asia/Kolkata").env("PROVSTORE_ACCESS", "open").envs(environment.iter().copied()).stderr(std::process::Stdio::piped());
        command
    };
    // before it is installed, the catalogue is not found; then twice without harm
    assert_eq!(run(&[], &[("PROVSTORE_LISTEN", "127.0.0.1:0")]).output().unwrap().status.code(), Some(2));
    for _ in 0..2 {
        let installed = run(&["install"], &[]).output().unwrap();
        assert!(installed.status.success(), "{}", String::from_utf8_lossy(&installed.stderr));
    }
    let other = std::path::PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("other.catalogue.json");
    std::fs::write(&other, datatypes_catalogue::catalogue::DESCRIPTOR).unwrap();
    let refused = run(&[], &[("PROVSTORE_DESCRIPTOR", other.to_str().unwrap())]).output().unwrap();
    assert!(refused.status.code() == Some(2) && String::from_utf8_lossy(&refused.stderr).contains("is not that of the catalogue"), "{}", String::from_utf8_lossy(&refused.stderr));

    let port = std::net::TcpListener::bind("127.0.0.1:0").unwrap().local_addr().unwrap().port();
    let address = format!("127.0.0.1:{port}");
    let child = run(&[], &[("PROVSTORE_LISTEN", &address), ("PROVSTORE_PROV_API", "https://prov.example/api")]).spawn().unwrap();
    for _ in 0..100 {
        if tokio::net::TcpStream::connect(&address).await.is_ok() {
            break;
        }
        tokio::time::sleep(std::time::Duration::from_millis(100)).await;
    }
    let fqn = format!("{PLEAD}PleadTransforming");
    let answer = submit(&address, "joe", None, &json!([{"isA": fqn, "filename": "a.csv", "file": 1, "method": 2, "n_rows": 3, "start": "2024-03-01T10:20:30Z"}])).await;
    let document = get(&address, &format!("/template/{fqn}/{}.provn", answer.json()[0]["ID"]), "joe").await;
    let other = submit(&address, "joe", None, &json!([{"isA": fqn, "filename": "a, b.csv", "file": 1, "method": 2, "n_rows": 3, "start": "2024-03-01T10:20:30Z"}])).await.json()[0]["ID"].as_i64().unwrap() as i32;
    let line = get(&address, &format!("/rehash/template/{fqn}/{other}"), "joe").await.json()["csv"].as_str().unwrap().to_string();
    unsafe {
        libc::kill(child.id() as i32, libc::SIGTERM);
    }
    let said = String::from_utf8_lossy(&tokio::task::spawn_blocking(move || child.wait_with_output()).await.unwrap().unwrap().stderr).into_owned();
    // the names are under prov_api, and the times in the zone of the machine
    assert!(document.status == 200 && document.body.contains("https://prov.example/api/live/") && document.body.contains("2024-03-01T15:50:30.000+05:30"), "{}", document.body);
    assert!(said.contains("https://prov.example/api") && said.contains("IST +05:30"), "{said}");

    // the hash that a version before 2.6.1 kept, of the line without quotes: told, then replaced; an option that is not one does nothing
    let client = common::client("own_program").await;
    let kept = || async { client.query_one("SELECT hash ->> 'SHA3-512' FROM record_index WHERE table_name = 'plead_transforming' AND key = $1", &[&other]).await.unwrap().get::<_, String>(0) };
    let (today, former) = (kept().await, provstore::sha3::sha3_512_hex(line.replace("\"a, b.csv\"", "a, b.csv").as_bytes()));
    assert_ne!(today, former);
    client.execute("UPDATE record_index SET hash = jsonb_build_object('SHA3-512', $1::text) WHERE table_name = 'plead_transforming' AND key = $2", &[&former, &other]).await.unwrap();
    for (arguments, code, says, expected) in [
        (&["renew-hashes", "--wrote"][..], 2, "no option --wrote", &former),
        (&["renew-hashes"], 0, "1 hashes of the former line: to be replaced", &former),
        (&["renew-hashes", "--write"], 0, "1 hashes of the former line: replaced", &today),
        (&["renew-hashes", "--write"], 0, "0 hashes of the former line", &today),
    ] {
        let output = run(arguments, &[]).output().unwrap();
        let said = String::from_utf8_lossy(&output.stderr);
        assert!(output.status.code() == Some(code) && said.contains(says), "{arguments:?}: {said}");
        assert_eq!(&kept().await, expected, "{arguments:?}");
    }
}
