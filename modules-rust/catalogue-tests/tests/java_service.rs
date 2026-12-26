//! The Java service and this server, over HTTP on one database, asked for the same documents: the status, the type and the body.
//!
//! These tests need PostgreSQL, Graphviz and the Maven build of `modules-services2/service-templates-core`, which has the program that
//! runs the Java service (`StoreServiceDriver`); without them they say so and pass. Both servers write times in the zone of the
//! machine, so the tests are run with several values of `TZ`.

#[path = "../../provstore/tests/common/mod.rs"]
mod common;
#[path = "../../provstore-server/tests/support/mod.rs"]
mod support;

use common::driver::{bean, chains};
use provstore::descriptor::{Catalogue, Template};
use provstore::StoreConfig;
use provstore_server::Config;
use serde_json::{json, Value as Json};
use std::collections::{BTreeMap, HashSet};
use std::path::PathBuf;
use std::process::{Child, Command, Stdio};
use std::time::Instant;
use support::PRINCIPAL;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpStream;

const LIBRARY: &str = "org.openprovenance.prov.template.library.";
const PROV_API: &str = "https://prov.example/api";

/// The Java service, on a port of its own; it ends with this value.
struct JavaService {
    child: Child,
    address: String,
}

impl Drop for JavaService {
    fn drop(&mut self) {
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

/// Starts the Java service on a database of the cluster, which it installs its catalogue in. None if it is not built.
fn java_service(database: &str, catalogue: &str) -> Option<JavaService> {
    let cluster = common::cluster()?;
    let module = common::repository().join("modules-services2/service-templates-core/target");
    let driver = module.join("test-classes/org/openprovenance/prov/service/core/StoreServiceDriver.class");
    let (Ok(dependencies), true) = (std::fs::read_to_string(module.join("test.classpath")), driver.is_file()) else {
        eprintln!("[catalogue-tests] no {}: build the tests of modules-services2/service-templates-core with Maven first; the Java service is not compared", driver.display());
        return None;
    };
    let java = std::env::var_os("JAVA_HOME").map(|home| PathBuf::from(home).join("bin/java")).filter(|j| j.is_file()).unwrap_or_else(|| "java".into());
    let directory = PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join(format!("java_{database}_{}", std::process::id()));
    std::fs::create_dir_all(&directory).unwrap();
    let file = |name: &str, content: Json| {
        let file = directory.join(name);
        std::fs::write(&file, content.to_string()).unwrap();
        file
    };
    let url = format!("jdbc:postgresql://127.0.0.1:{}/{database}?sslmode=disable", cluster.port);
    let template = file("template.json", json!({"catalogue.package": format!("{LIBRARY}{catalogue}"), "jdbc.url": url, "jdbc.pool.size": 4, "sql.initializer": format!("prov-template-library-{catalogue}.sql")}));
    let storage = file("storage.json", json!({"index": "none", "storage": "none", "autodelete": false}));
    let security = file("security.json", json!({"readers": ["rita"]}));
    let (ready, log) = (directory.join("ready"), directory.join("service.log"));
    let _ = std::fs::remove_file(&ready);
    let output = std::fs::File::create(&log).unwrap();
    // (the model is that of this repository, and not of the last installation; the SQL is that which the tests of the store install)
    let classpath = [
        module.join("test-classes"), module.join("classes"), common::repository().join("modules-core/prov-model/target/classes"),
        common::repository().join("modules-template/prov-template-library/target/template_library/template_library_cli/src/main/resources"),
    ];
    let classpath = classpath.iter().map(|p| std::fs::canonicalize(p).unwrap().display().to_string()).collect::<Vec<_>>().join(":");
    let mut child = Command::new(java)
        .args(["-cp", &format!("{classpath}:{}", dependencies.trim()), "org.openprovenance.prov.service.core.StoreServiceDriver", "0", PRINCIPAL])
        .arg(&ready)
        .env("TEMPLATE_CONFIG", template).env("PROV_STORAGE_CONFIG", storage).env("TPL_SECURITY_CONFIG", security)
        .env("TPL_DB_USER", common::USER).env("TPL_DB_PASS", "").env("PROV_API", PROV_API)
        .stdin(Stdio::piped()).stdout(output.try_clone().unwrap()).stderr(output)
        .spawn().expect("java runs");
    let started = Instant::now();
    loop {
        if let Some(port) = std::fs::read_to_string(&ready).ok().filter(|port| !port.is_empty()) {
            eprintln!("[catalogue-tests] the Java service is there in {:?}", started.elapsed());
            return Some(JavaService { child, address: format!("127.0.0.1:{port}") });
        }
        let ended = child.try_wait().unwrap();
        if ended.is_some() || started.elapsed().as_secs() > 90 {
            let _ = child.kill();
            let said = std::fs::read_to_string(&log).unwrap_or_default();
            panic!("the Java service did not start ({ended:?}):\n{}", said.chars().rev().take(6000).collect::<Vec<_>>().into_iter().rev().collect::<String>());
        }
        std::thread::sleep(std::time::Duration::from_millis(100));
    }
}

#[derive(Debug, Clone, PartialEq)]
struct Answer {
    status: u16,
    content_type: Option<String>,
    body: String,
}

/// A kept connection to either server: the Java service sends a document in chunks.
struct Asker {
    stream: TcpStream,
    buffer: Vec<u8>,
    prefix: &'static str,
}

impl Asker {
    async fn new(address: &str, prefix: &'static str) -> Asker {
        Asker { stream: TcpStream::connect(address).await.unwrap(), buffer: Vec::new(), prefix }
    }

    async fn more(&mut self) {
        let mut chunk = [0u8; 65536];
        let n = self.stream.read(&mut chunk).await.unwrap();
        assert!(n > 0, "the server closed the connection");
        self.buffer.extend_from_slice(&chunk[..n]);
    }

    async fn line(&mut self) -> String {
        loop {
            if let Some(at) = self.buffer.windows(2).position(|w| w == b"\r\n") {
                let line = String::from_utf8_lossy(&self.buffer[..at]).into_owned();
                self.buffer.drain(..at + 2);
                return line;
            }
            self.more().await;
        }
    }

    async fn bytes(&mut self, n: usize) -> Vec<u8> {
        while self.buffer.len() < n {
            self.more().await;
        }
        self.buffer.drain(..n).collect()
    }

    async fn ask(&mut self, question: &Question) -> Answer {
        let mut headers = Vec::new();
        headers.extend(question.principal.as_deref().map(|p| (PRINCIPAL, p)));
        headers.extend(question.accept.map(|a| ("Accept", a)));
        if question.body.is_some() {
            headers.push(("Content-Type", "application/json"));
        }
        let body = question.body.as_ref().map(Json::to_string).unwrap_or_default();
        let method = if question.body.is_some() { "POST" } else { "GET" };
        self.stream.write_all(&support::request(method, &format!("{}{}", self.prefix, question.path), &headers, &body)).await.unwrap();
        let status = self.line().await.split(' ').nth(1).unwrap().parse().unwrap();
        let (mut length, mut content_type, mut chunked) = (0, None, false);
        loop {
            let line = self.line().await;
            let Some((name, value)) = line.split_once(':') else { break };
            match (name.to_lowercase().as_str(), value.trim()) {
                ("content-length", value) => length = value.parse().unwrap(),
                ("content-type", value) => content_type = Some(value.to_string()),
                ("transfer-encoding", value) => chunked = value == "chunked",
                _ => {}
            }
        }
        let mut body = self.bytes(length).await;
        while chunked {
            let size = usize::from_str_radix(self.line().await.trim(), 16).unwrap();
            body.extend(self.bytes(size).await);
            self.line().await;
            chunked = size > 0;
        }
        Answer { status, content_type, body: String::from_utf8(body).unwrap() }
    }
}

struct Question {
    /// What is asked, to count the answers by.
    of: &'static str,
    path: String,
    principal: Option<String>,
    accept: Option<&'static str>,
    body: Option<Json>,
}

fn settings() -> Config {
    Config { access: provstore_server::Access::Proxy, principal_header: Some(PRINCIPAL.into()), readers: vec!["rita".into()], prov_api: PROV_API.into(), max_body: 64 * 1024 * 1024, ..support::config() }
}

/// The two servers on a new database; the Java service makes its tables, then the store of this server installs its own beside.
async fn both(database: &str, name: &str) -> Option<(JavaService, support::Running, Catalogue)> {
    let generated = common::library(name)?;
    let cluster = common::cluster()?;
    if !Command::new("dot").arg("-V").stderr(Stdio::null()).status().is_ok_and(|s| s.success()) {
        eprintln!("[catalogue-tests] not tested: no program dot (Graphviz)");
        return None;
    }
    cluster.create(database);
    let java = java_service(database, name)?;
    let catalogue = Catalogue::from_json(&generated.descriptor).unwrap();
    let config = StoreConfig::new(&cluster.connection(database)).unwrap();
    common::install(&config, &catalogue, &std::fs::read_to_string(&generated.sql).unwrap());
    let running = support::start(config, &catalogue, settings()).await;
    Some((java, running, catalogue))
}

/// Records of every template, made by both servers, one after the other.
async fn records(database: &str, java: &JavaService, running: &support::Running, catalogue: &Catalogue) -> Vec<(String, i64, String)> {
    let mut made: Vec<(String, i64, String)> = Vec::new();
    let mut n = 0;
    for (fqn, template) in &catalogue.templates {
        for (k, principal) in ["joe", "ann", "joe", "ann"].into_iter().enumerate() {
            n += 10;
            let body = match template {
                Template::Simple(simple) => bean(fqn, simple, n, k >= 2),
                Template::Composite(composite) => {
                    let element = catalogue.elements_of(composite);
                    let elements: Vec<Json> = (0..3).map(|e| {
                        let mut bean = bean(&composite.consists_of, element, n + e, e == 1);
                        composite.sharing.iter().for_each(|shared| bean[shared] = json!(-1));
                        bean
                    }).collect();
                    json!({"isA": fqn, "__elements": elements})
                }
            };
            let (address, path) = if k % 2 == 0 { (&java.address, "/provapi/statements") } else { (&running.address, "/statements") };
            let mut asker = Asker::new(address, "").await;
            let body = json!([body]).to_string();
            let headers = [(PRINCIPAL, principal), ("Content-Type", support::TEMPLATE_JSON), ("Accept", support::TEMPLATE_JSON)];
            asker.stream.write_all(&support::request("POST", path, &headers, &body)).await.unwrap();
            let status = asker.line().await;
            assert!(status.contains(" 200"), "{path}: {status}");
            made.push((fqn.clone(), 0, principal.into()));
        }
    }
    made.clear();
    chains(&running.server.store, catalogue, database).await;
    // (each answer was not read: the records are those of the index)
    let client = common::client(database).await;
    let by_table: BTreeMap<&str, &String> = catalogue.templates.iter().map(|(fqn, t)| (t.name(), fqn)).collect();
    for row in client.query("SELECT table_name::text, key, principal::text FROM record_index ORDER BY id", &[]).await.unwrap() {
        made.push((by_table[row.get::<_, &str>(0)].clone(), i64::from(row.get::<_, i32>(1)), row.get(2)));
    }
    // bob is granted one record of joe
    client.execute("INSERT INTO access_control(record, authorized) SELECT min(id), 'bob' FROM record_index WHERE principal = 'joe'", &[]).await.unwrap();
    made
}

fn questions(catalogue: &Catalogue, made: &[(String, i64, String)]) -> Vec<Question> {
    let mut all: Vec<Question> = Vec::new();
    let mut ask = |of, path: String, principal: &str, accept, body| all.push(Question { of, path, principal: Some(principal.to_string()).filter(|p| p != "nobody"), accept, body });
    for principal in ["joe", "ann", "bob", "rita", "zoe", "nobody"] {
        for (fqn, id, _) in made {
            for extension in ["jsonld", "provn"] {
                ask("a record", format!("/template/{fqn}/{id}.{extension}"), principal, None, None);
            }
        }
        ask("a record that is not there", format!("/template/{}/100000.provn", made[0].0), principal, None, None);
        for relation in &catalogue.search {
            for id in (1..=6).chain([100_000]) {
                for extension in [".jsonld", ".provn"] {
                    ask("a live node", format!("/live/{relation}/{id}{extension}"), principal, None, None);
                }
            }
        }
        let list = json!({"key": made.iter().rev().take(40).map(|(fqn, id, _)| json!({"isA": fqn, "ID": id})).collect::<Vec<_>>()});
        for extension in ["jsonld", "provn", "svg"] {
            ask("a list", format!("/templates.{extension}"), principal, None, Some(list.clone()));
            ask("an empty list", format!("/templates.{extension}"), principal, None, Some(json!({"key": []})));
        }
    }
    // drawings, and the variables: of some records of each template, for who may read them all
    let mut taken = BTreeMap::<&String, usize>::new();
    for (fqn, id, _) in made {
        let n = taken.entry(fqn).or_default();
        *n += 1;
        if *n > 4 {
            continue;
        }
        ask("a drawing", format!("/template/{fqn}/{id}.svg"), "rita", None, None);
        if let Template::Simple(simple) = &catalogue.templates[fqn] {
            for variable in simple.variables.iter().map(|v| v.name.as_str()).chain(["nothing"]) {
                for extension in ["", ".jsonld", ".provn"] {
                    ask("a variable", format!("/template/{fqn}/{id}/{variable}{extension}"), "rita", None, None);
                }
            }
        }
    }
    for relation in &catalogue.search {
        ask("a drawing", format!("/live/{relation}/1.svg"), "rita", None, None);
    }
    // a node by what the request accepts: at its own address, or as the variable of a record
    let (fqn, id, _) = made.iter().find(|(fqn, _, _)| matches!(catalogue.templates[fqn], Template::Simple(_))).unwrap();
    let Template::Simple(simple) = &catalogue.templates[fqn] else { unreachable!() };
    let nodes = catalogue.search.iter().map(|relation| format!("/live/{relation}/1")).chain(simple.variables.iter().filter(|v| catalogue.search.contains(&v.name)).map(|v| format!("/template/{fqn}/{id}/{}", v.name)));
    for node in nodes {
        for accept in ["text/provenance-notation", "application/ld+json", "image/svg+xml", "text/html", "application/ld+json, text/provenance-notation", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8", "*/*", "application/json", "text/plain", "application/*", "text/plain, image/*", "text/provenance-notation;q=0.1, application/ld+json;q=0.9", "application/ld+json, text/provenance-notation;q=0.1"] {
            ask("by what is accepted", node.clone(), "rita", Some(accept), None);
            ask("by the extension, whatever is accepted", format!("{node}.provn"), "rita", Some(accept), None);
        }
    }
    // what is refused
    let (fqn, id, _) = &made[0];
    for path in [format!("/template/{fqn}/{id}.txt"), format!("/template/{fqn}/{id}.json"), "/template/no.such.Template/1.provn".into(), format!("/template/{fqn}/one.provn"), "/live/nothing/1.provn".into(), "/live/nothing/one.provn".into()] {
        ask("a refusal", path, "rita", None, None);
    }
    for body in [json!({"key": [{"isA": "no.such.Template", "ID": 1}]}), json!([]), json!({"key": [{"isA": fqn}]})] {
        ask("a refusal", "/templates.provn".into(), "rita", None, Some(body));
    }
    all
}

#[test]
fn the_same_documents_as_the_java_service() {
    support::run(the_same_documents_as_the_java_service_);
}

async fn the_same_documents_as_the_java_service_() {
    for name in ["plead", "ptm", "datatypes"] {
        let database = format!("http_{name}");
        let Some((java, mut running, catalogue)) = both(&database, name).await else { return };
        let made = records(&database, &java, &running, &catalogue).await;
        let (mut by_java, mut by_rust) = (Asker::new(&java.address, "/provapi").await, Asker::new(&running.address, "").await);
        let mut same: BTreeMap<(&str, u16), usize> = BTreeMap::new();
        let mut differ: BTreeMap<(&str, u16, u16), usize> = BTreeMap::new();
        let mut bodies = HashSet::new();
        for question in questions(&catalogue, &made) {
            let (j, r) = (by_java.ask(&question).await, by_rust.ask(&question).await);
            if j == r {
                *same.entry((question.of, j.status)).or_default() += 1;
                bodies.insert(j.body);
                continue;
            }
            // the differences that are ruled or stated (the design, §8.1), and no other
            let known = match (question.of, j.status, r.status) {
                // the Java service fails, and its answer has the exception; here the request is said to be wrong
                ("a refusal", 500, 400) | ("a variable", 500, 400) => true,
                // a variable without value: the document of no node
                ("a variable", 500, 200) => !r.body.contains("(") && !r.body.contains("\"@id\""),
                // refused by both, in other words
                ("a refusal", 400, 400) | ("a refusal", 404, 404) | ("by what is accepted", 406, 406) => true,
                // a key without an identifier, which the Java service drops
                ("a refusal", 200, 400) => question.path == "/templates.provn",
                // an address that says the format, for a client that does not accept it
                ("by the extension, whatever is accepted", 406, 200) => true,
                _ => false,
            };
            let cut = |text: &str| text.chars().take(2000).collect::<String>();
            assert!(known, "{name}, {}: {:?} {} {:?}\njava: {} {:?} {}\nhere: {} {:?} {}", question.of, question.principal, question.path, question.accept, j.status, j.content_type, cut(&j.body), r.status, r.content_type, cut(&r.body));
            *differ.entry((question.of, j.status, r.status)).or_default() += 1;
        }
        eprintln!("[catalogue-tests] {name}, {}: {} records; the same answers: {same:?}; {} different bodies among them; the known differences: {differ:?}", std::env::var("TZ").unwrap_or_else(|_| "the zone of the machine".into()), made.len(), bodies.len());
        assert!(same[&("a record", 200)] >= made.len() * 12 && bodies.len() > 100);
        running.stop().await;
    }
}

/// How long each server takes for a composite of 5,000 elements, and that they answer the same.
#[test]
fn a_composite_of_five_thousand_elements() {
    support::run(a_composite_of_five_thousand_elements_);
}

async fn a_composite_of_five_thousand_elements_() {
    let Some((java, mut running, catalogue)) = both("http_large", "plead").await else { return };
    let (fqn, composite) = catalogue.templates.iter().find_map(|(fqn, t)| if let Template::Composite(c) = t { Some((fqn, c)) } else { None }).unwrap();
    let element = catalogue.elements_of(composite);
    let elements: Vec<Json> = (0..5000).map(|e| {
        let mut bean = bean(&composite.consists_of, element, e, e % 2 == 1);
        composite.sharing.iter().for_each(|shared| bean[shared] = json!(-1));
        bean
    }).collect();
    let started = Instant::now();
    let made = support::submit(&running.address, "joe", None, &json!([{"isA": fqn, "__elements": elements}])).await;
    assert_eq!(made.status, 200, "{}", made.body);
    let id = made.json()[0]["ID"].clone();
    eprintln!("[catalogue-tests] {fqn}, 5,000 elements: recorded in {:?}", started.elapsed());
    let (mut by_java, mut by_rust) = (Asker::new(&java.address, "/provapi").await, Asker::new(&running.address, "").await);
    for round in 1..=3 {
        for extension in ["jsonld", "provn"] {
            let question = Question { of: "", path: format!("/template/{fqn}/{id}.{extension}"), principal: Some("joe".into()), accept: None, body: None };
            let started = Instant::now();
            let j = by_java.ask(&question).await;
            let (java, started) = (started.elapsed(), Instant::now());
            let r = by_rust.ask(&question).await;
            eprintln!("[catalogue-tests] {extension}, {} bytes, round {round}: {java:?} by Java, {:?} here", r.body.len(), started.elapsed());
            assert!(j.status == 200 && j == r && r.body.len() > 500_000, "{} {}", j.status, r.status);
        }
    }
    running.stop().await;
}
