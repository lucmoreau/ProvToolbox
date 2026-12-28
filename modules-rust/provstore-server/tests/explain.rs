//! The explanation of a record, asked of a program: here a stand-in, which keeps what it is sent and answers as the test says.
//! These tests need PostgreSQL; without it they say so and pass.

#[path = "../../provstore/tests/common/mod.rs"]
mod common;
mod support;

use common::driver::bean;
use provstore::descriptor::{Catalogue, Template};
use provstore_server::Config;
use serde_json::{json, Value as Json};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use support::{call, get, submit, Answer, PRINCIPAL};
use tokio::io::{AsyncReadExt, AsyncWriteExt};

const PLEAD: &str = "org.openprovenance.prov.template.library.plead.";

/// What the stand-in answers to `/explain`.
#[derive(Clone)]
enum Said {
    /// This status, type and body.
    Answer(u16, &'static str, String),
    /// A redirection to another path of its own.
    Redirection,
    /// The head of an answer, and less of the body than it states.
    Cut,
    /// Nothing, and the connection stays open.
    Nothing,
}

#[derive(Debug, Clone)]
struct Asked {
    path: String,
    /// The headers, their names in lower case.
    headers: Vec<(String, String)>,
    body: Vec<u8>,
}

impl Asked {
    fn header(&self, name: &str) -> Option<&str> {
        self.headers.iter().find(|(n, _)| n == name).map(|(_, v)| v.as_str())
    }
    fn json(&self) -> Json {
        serde_json::from_slice(&self.body).unwrap()
    }
}

#[derive(Clone)]
struct StandIn {
    says: Arc<Mutex<Said>>,
    healthy: Arc<Mutex<bool>>,
    asked: Arc<Mutex<Vec<Asked>>>,
}

impl StandIn {
    async fn start() -> (StandIn, String) {
        let stand_in = StandIn { says: Arc::new(Mutex::new(Said::Answer(200, "text/plain", "explained".into()))), healthy: Arc::new(Mutex::new(true)), asked: Arc::default() };
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let address = format!("http://{}", listener.local_addr().unwrap());
        let serving = stand_in.clone();
        tokio::spawn(async move {
            while let Ok((stream, _)) = listener.accept().await {
                tokio::spawn(serving.clone().one(stream));
            }
        });
        (stand_in, address)
    }

    async fn one(self, mut stream: tokio::net::TcpStream) {
        let mut buffer = Vec::new();
        let (head, length) = loop {
            let mut chunk = [0u8; 16384];
            match stream.read(&mut chunk).await {
                Ok(n) if n > 0 => buffer.extend_from_slice(&chunk[..n]),
                _ => return,
            }
            let Some(at) = buffer.windows(4).position(|w| w == b"\r\n\r\n") else { continue };
            let head = String::from_utf8_lossy(&buffer[..at]).into_owned();
            let length = head.lines().find_map(|l| l.to_lowercase().strip_prefix("content-length: ").and_then(|v| v.parse::<usize>().ok())).unwrap_or(0);
            if buffer.len() >= at + 4 + length {
                buffer.drain(..at + 4);
                break (head, length);
            }
        };
        let path = head.split(' ').nth(1).unwrap().to_string();
        let headers = head.lines().skip(1).filter_map(|l| l.split_once(": ")).map(|(n, v)| (n.to_lowercase(), v.to_string())).collect();
        let health = path == "/health";
        self.asked.lock().unwrap().push(Asked { path, headers, body: buffer[..length].to_vec() });
        let says = if health { Said::Answer(if *self.healthy.lock().unwrap() { 200 } else { 503 }, "text/plain", String::new()) } else { self.says.lock().unwrap().clone() };
        let answer = match says {
            Said::Answer(status, kind, body) => format!("HTTP/1.1 {status} X\r\nContent-Type: {kind}\r\nContent-Length: {}\r\n\r\n{body}", body.len()),
            Said::Redirection => "HTTP/1.1 307 X\r\nLocation: /elsewhere\r\nContent-Length: 0\r\n\r\n".into(),
            Said::Cut => "HTTP/1.1 200 X\r\nContent-Type: text/plain\r\nContent-Length: 100\r\n\r\nonly this".into(),
            Said::Nothing => {
                tokio::time::sleep(Duration::from_secs(60)).await;
                return;
            }
        };
        let _ = stream.write_all(answer.as_bytes()).await;
        let _ = stream.shutdown().await;
    }

    fn says(&self, said: Said) {
        *self.says.lock().unwrap() = said;
    }

    /// What it was asked to explain since this was last looked at.
    fn asked(&self) -> Vec<Asked> {
        std::mem::take(&mut *self.asked.lock().unwrap()).into_iter().filter(|a| a.path != "/health").collect()
    }
}

/// The configuration of a server that has this explainer, with what `more` adds; and the digest of its descriptor, by another program's means.
fn configuration(name: &str, explainer: Option<&str>, more: Json) -> Config {
    let descriptor = std::path::PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join(format!("{name}.catalogue.json"));
    std::fs::write(&descriptor, &common::library("plead").unwrap().descriptor).unwrap();
    let mut all = json!({"database": "", "descriptor": descriptor, "listen": "127.0.0.1:0", "explainer": explainer, "access": "proxy", "principal_header": PRINCIPAL});
    all.as_object_mut().unwrap().extend(more.as_object().unwrap().clone());
    all.as_object_mut().unwrap().retain(|_, v| !v.is_null());
    Config::read(&all.to_string(), &|_| None).unwrap()
}

fn record_of(catalogue: &Catalogue, template: &str, n: i64) -> Json {
    let fqn = format!("{PLEAD}{template}");
    let Template::Simple(simple) = &catalogue.templates[&fqn] else { panic!() };
    bean(&fqn, simple, n, false)
}

fn element(n: i64) -> Json {
    json!({"isA": format!("{PLEAD}PleadTransforming"), "filename": format!("element-{n}"), "file": n, "transformed_file": -1, "transforming": -1})
}

fn unavailable(answer: &Answer, why: &str) {
    assert_eq!((answer.status, answer.json()), (503, json!({"error": "explanations unavailable"})), "{why}");
}

#[test]
fn a_record_is_explained_by_the_program_that_the_configuration_names() {
    support::run(a_record_is_explained_by_the_program_that_the_configuration_names_);
}

async fn a_record_is_explained_by_the_program_that_the_configuration_names_() {
    support::keep_logs();
    let Some((config, catalogue)) = common::installed("explained", common::library("plead")) else { return };
    let (stand_in, explainer) = StandIn::start().await;
    let mut running = support::start(config.clone(), &catalogue, configuration("explained", Some(&explainer), json!({"path_prefix": "/x/provapi", "explainer_max_answer": 5000, "readers": ["rita"]}))).await;
    let address = running.address.clone();
    let made = |principal: &'static str, record: Json| {
        let address = address.clone();
        async move {
            let answer = call(&address, "POST", "/x/provapi/statements", &[(PRINCIPAL, principal), ("Content-Type", support::TEMPLATE_JSON), ("Accept", support::TEMPLATE_JSON)], &record.to_string()).await;
            assert_eq!(answer.status, 200, "{}", answer.body);
            answer.json()[0]["ID"].as_i64().unwrap()
        }
    };
    let id = made("joe", record_of(&catalogue, "PleadTransforming", 7)).await;
    let composite = made("joe", json!({"isA": format!("{PLEAD}PleadTransformingComposite"), "__elements": [element(1), element(2), element(3)]})).await;
    let path = |template: &str, id: i64| format!("/x/provapi/explanation/template/{PLEAD}{template}/{id}");

    // what the explainer is sent: the record as /record has it, the digest of the descriptor, and nothing of who asks
    for (kind, body) in [("application/json", "{\"text\":\"é\"}"), ("text/html; charset=utf-8", "<p>made</p>"), ("text/plain", "")] {
        stand_in.says(Said::Answer(200, kind, body.into()));
        let answer = call(&address, "GET", &path("PleadTransforming", id), &[(PRINCIPAL, "joe"), ("Accept", kind), ("Accept-PROV-explanation", "a,b"), ("Authorization", "Bearer of-joe")], "").await;
        assert_eq!((answer.status, answer.headers("Content-Type"), answer.body.as_str()), (200, vec![kind], body));
        let asked = stand_in.asked();
        assert_eq!(asked.len(), 1);
        let asked = &asked[0];
        assert_eq!((asked.path.as_str(), asked.header("content-type"), asked.header("accept"), asked.header("accept-prov-explanation")), ("/explain", Some("application/json"), Some(kind), Some("a,b")));
        assert!(asked.header("authorization").is_none() && !asked.headers.iter().any(|(n, v)| n.eq_ignore_ascii_case(PRINCIPAL) || v.contains("joe")), "{:?}", asked.headers);
        let sent = asked.json();
        let record = get(&address, &format!("/x/provapi/record/{PLEAD}PleadTransforming/{id}"), "joe").await.json();
        assert_eq!(sent["records"], json!([{"template": record["records"][0]["template"], "id": id, "values": record["records"][0]["values"]}]));
        assert_eq!((&sent["template"], &sent["id"]), (&json!(format!("{PLEAD}PleadTransforming")), &json!(id)));
        assert_eq!(sent.as_object().unwrap().len(), 4);
        let digest = std::process::Command::new("openssl").args(["dgst", "-sha256", "-r", &running.server.config.descriptor]).output();
        match digest {
            Ok(digest) if digest.status.success() => assert_eq!(sent["descriptor"], json!(format!("sha256:{}", String::from_utf8_lossy(&digest.stdout).split(' ').next().unwrap()))),
            _ => eprintln!("[provstore-server tests] no openssl: the digest of the descriptor is not compared"),
        }
    }

    // a composite: its elements, in the order of /record; those that the caller may see
    let client = common::client("explained").await;
    let elements = |asked: &[Asked]| asked[0].json()["records"].as_array().unwrap().iter().map(|r| r["values"]["filename"].as_str().unwrap().to_string()).collect::<Vec<_>>();
    for principal in ["joe", "rita"] {
        assert_eq!(get(&address, &path("PleadTransformingComposite", composite), principal).await.status, 200);
        let asked = stand_in.asked();
        assert_eq!(elements(&asked), ["element-1", "element-2", "element-3"], "{principal}");
        assert!(asked[0].json().get("partial").is_none(), "{principal}");
    }
    client.batch_execute(&format!("INSERT INTO access_control(record, authorized) SELECT id, 'bob' FROM record_index WHERE table_name = 'plead_transforming_composite' AND key = {composite}")).await.unwrap();
    client.batch_execute("INSERT INTO access_control(record, authorized) SELECT ri.id, 'bob' FROM record_index ri JOIN plead_transforming t ON t.id = ri.key WHERE ri.table_name = 'plead_transforming' AND t.filename = 'element-2'").await.unwrap();
    assert_eq!(get(&address, &path("PleadTransformingComposite", composite), "bob").await.status, 200);
    let asked = stand_in.asked();
    assert_eq!((elements(&asked), &asked[0].json()["partial"]), (vec!["element-2".to_string()], &json!(true)));
    // granted the others too, bob sees the whole
    client.batch_execute("INSERT INTO access_control(record, authorized) SELECT ri.id, 'bob' FROM record_index ri JOIN plead_transforming t ON t.id = ri.key WHERE ri.table_name = 'plead_transforming' AND t.filename IN ('element-1', 'element-3')").await.unwrap();
    assert_eq!(get(&address, &path("PleadTransformingComposite", composite), "bob").await.status, 200);
    let asked = stand_in.asked();
    assert!(elements(&asked).len() == 3 && asked[0].json().get("partial").is_none());

    // a record that another made, and one that is not there: the explainer is asked about no record, and the two are not told apart
    let mut said = Vec::new();
    for (principal, template, n) in [("zoe", "PleadTransforming", id), ("joe", "PleadTransforming", 999), ("zoe", "PleadTransformingComposite", composite)] {
        let answer = get(&address, &path(template, n), principal).await;
        let asked = stand_in.asked();
        assert!(asked[0].json().get("partial").is_none(), "nothing tells that there is a record");
        assert_eq!((asked.len(), &asked[0].json()["records"], &asked[0].json()["id"]), (1, &json!([]), &json!(n)));
        said.push((answer.status, answer.body));
    }
    assert!(said.iter().all(|s| *s == said[0]) && said[0].0 == 200, "{said:?}");

    // what is not the address of a record: answered without the explainer
    for (method, path, status) in [
        ("GET", path("PleadNothing", 1), 404),
        ("GET", format!("/x/provapi/explanation/template/{PLEAD}PleadTransforming/one"), 404),
        ("GET", format!("/explanation/template/{PLEAD}PleadTransforming/{id}"), 404),
        ("POST", path("PleadTransforming", id), 405),
    ] {
        assert_eq!(call(&address, method, &path, &[(PRINCIPAL, "joe")], "").await.status, status, "{method} {path}");
    }
    assert!(stand_in.asked().is_empty());

    // a type that the explainer does not write: the caller's to correct, and said so
    stand_in.says(Said::Answer(406, "text/plain", "s3cr3t".into()));
    let answer = call(&address, "GET", &path("PleadTransforming", id), &[(PRINCIPAL, "joe"), ("Accept", "image/png")], "").await;
    assert_eq!((answer.status, &answer.json()["error"], stand_in.asked().len()), (406, &json!("not acceptable"), 1));

    // each failure of the explainer: 503, or 500 if it is of this record (Q29), asked once, and the reason in the log without a value of the record
    let failures = [
        (Said::Answer(409, "text/plain", "s3cr3t".into()), "another descriptor"),
        (Said::Answer(422, "text/plain", "s3cr3t".into()), "answered 422"),
        (Said::Answer(500, "text/plain", "s3cr3t".into()), "answered 500"),
        (Said::Answer(503, "text/plain", "s3cr3t".into()), "answered 503"),
        (Said::Answer(204, "text/plain", String::new()), "answered 204"),
        (Said::Redirection, "answered 307"),
        (Said::Cut, "was cut"),
        (Said::Answer(200, "text/plain", "x".repeat(5001)), "more than 5000 bytes"),
    ];
    for (failure, reason) in failures {
        stand_in.says(failure);
        let answer = get(&address, &path("PleadTransforming", id), "joe").await;
        if reason == "answered 422" || reason == "answered 500" {
            assert_eq!((answer.status, answer.json()), (500, json!({"error": "explanation failed"})), "{reason}");
        } else {
            unavailable(&answer, reason);
        }
        assert_eq!(stand_in.asked().iter().map(|a| a.path.clone()).collect::<Vec<_>>(), ["/explain"], "{reason}");
        let logs = support::logs();
        let line = logs.iter().rev().find(|l| l.contains("is not explained")).unwrap();
        assert!(line.starts_with("WARN ") && line.contains(reason) && line.contains(&format!("PleadTransforming/{id}")), "{line}");
    }
    stand_in.says(Said::Answer(200, "text/plain", "x".repeat(5000)));
    assert_eq!(get(&address, &path("PleadTransforming", id), "joe").await.body.len(), 5000);
    let filename = record_of(&catalogue, "PleadTransforming", 7)["filename"].as_str().unwrap().to_string();
    for line in support::logs().iter().filter(|l| l.split(' ').nth(1).is_some_and(|target| target.starts_with("provstore")) || !(l.starts_with("DEBUG ") || l.starts_with("TRACE "))) {
        assert!(!line.contains("s3cr3t") && !line.contains("element-") && !line.contains(&filename), "{line}");
    }
    running.stop().await;
}

#[test]
fn an_explainer_that_hangs_or_is_absent_leaves_the_rest_as_it_is() {
    support::run(an_explainer_that_hangs_or_is_absent_leaves_the_rest_as_it_is_);
}

async fn an_explainer_that_hangs_or_is_absent_leaves_the_rest_as_it_is_() {
    let Some((config, catalogue)) = common::installed("hanging", common::library("plead")) else { return };
    let (stand_in, explainer) = StandIn::start().await;
    // one connection to the database: a call that kept it would stop everything else
    let settings = configuration("hanging", Some(&explainer), json!({"explainer_timeout": 3, "explainer_calls": 2}));
    let mut running = support::start(config.clone().connections(1), &catalogue, settings).await;
    let address = running.address.clone();
    let path = format!("/explanation/template/{PLEAD}PleadTransforming/1");
    assert_eq!(submit(&address, "joe", None, &record_of(&catalogue, "PleadTransforming", 1)).await.status, 200);

    stand_in.says(Said::Nothing);
    let started = Instant::now();
    let hanging: Vec<_> = (0..2)
        .map(|_| {
            let (address, path) = (address.clone(), path.clone());
            tokio::spawn(async move { get(&address, &path, "joe").await })
        })
        .collect();
    while stand_in.asked.lock().unwrap().iter().filter(|a| a.path == "/explain").count() < 2 {
        assert!(started.elapsed() < Duration::from_secs(2), "the two calls are made");
        tokio::time::sleep(Duration::from_millis(10)).await;
    }
    // meanwhile: one call more is refused at once; records are made and read
    unavailable(&get(&address, &path, "joe").await, "a third call");
    for n in 2..12 {
        assert_eq!(submit(&address, "joe", None, &record_of(&catalogue, "PleadTransforming", n)).await.status, 200);
        assert_eq!(get(&address, &format!("/record/{PLEAD}PleadTransforming/{n}"), "joe").await.status, 200);
    }
    assert_eq!(get(&address, "/health", "joe").await.status, 200);
    assert!(started.elapsed() < Duration::from_secs(3), "all that while the calls were under way: {:?}", started.elapsed());
    for call in hanging {
        unavailable(&call.await.unwrap(), "a call that hangs");
    }
    assert!((3..6).contains(&started.elapsed().as_secs()), "{:?}", started.elapsed());
    // and with the explainer well again, records are explained again
    stand_in.says(Said::Answer(200, "text/plain", "explained".into()));
    tokio::time::sleep(Duration::from_millis(300)).await;
    assert_eq!(get(&address, &path, "joe").await.body, "explained");
    running.stop().await;

    // no explainer there
    let absent = format!("http://127.0.0.1:{}", std::net::TcpListener::bind("127.0.0.1:0").unwrap().local_addr().unwrap().port());
    let mut running = support::start(config.clone(), &catalogue, configuration("absent", Some(&absent), json!({}))).await;
    unavailable(&get(&running.address, &path, "joe").await, "absent");
    assert_eq!(submit(&running.address, "joe", None, &record_of(&catalogue, "PleadTransforming", 20)).await.status, 200);
    assert_eq!(health(&running.address, "unavailable").await, 200);
    running.stop().await;

    // none configured
    let mut running = support::start(config, &catalogue, configuration("without", None, json!({}))).await;
    let answer = get(&running.address, &path, "joe").await;
    assert_eq!((answer.status, &answer.json()["error"]), (501, &json!("unsupported")));
    assert!(get(&running.address, "/health", "joe").await.json().get("explainer").is_none());
    running.stop().await;
}

/// Asks for the health of the server until it says this of the explainer; the status, which is never another.
async fn health(address: &str, expected: &str) -> u16 {
    for _ in 0..50 {
        let answer = get(address, "/health", "joe").await;
        assert_eq!(answer.status, 200);
        if answer.json()["explainer"] == json!(expected) {
            return answer.status;
        }
        assert_eq!(answer.json()["explainer"], json!("unknown"));
        tokio::time::sleep(Duration::from_millis(100)).await;
    }
    panic!("the health never says {expected}")
}

#[test]
fn the_health_says_whether_the_explainer_answers_and_a_request_without_a_token_is_not_explained() {
    support::run(the_health_says_whether_the_explainer_answers_and_a_request_without_a_token_is_not_explained_);
}

async fn the_health_says_whether_the_explainer_answers_and_a_request_without_a_token_is_not_explained_() {
    let Some((config, catalogue)) = common::installed("explainer_health", common::library("plead")) else { return };
    let (stand_in, explainer) = StandIn::start().await;
    let keys = std::path::PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("explainer-keys.json");
    std::fs::write(&keys, r#"{"kty": "OKP", "crv": "Ed25519", "x": "11qYAYKxCrfVS_7TyWQHOg7hcvPapiMlrwIaaPcHURo"}"#).unwrap();
    let mut running = support::start(config.clone(), &catalogue, configuration("health", Some(&explainer), json!({"bearer_keys": keys, "access": "token", "principal_header": null}))).await;
    assert_eq!(health(&running.address, "ok").await, 200);
    let refused = get(&running.address, &format!("/explanation/template/{PLEAD}PleadTransforming/1"), "joe").await;
    assert_eq!(refused.status, 401);
    assert!(stand_in.asked().is_empty());
    running.stop().await;

    *stand_in.healthy.lock().unwrap() = false;
    let mut running = support::start(config, &catalogue, configuration("health", Some(&explainer), json!({}))).await;
    assert_eq!(health(&running.address, "unavailable").await, 200);
    running.stop().await;
}
