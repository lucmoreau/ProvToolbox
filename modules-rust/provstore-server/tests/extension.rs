//! Calls of an application's own: who asks, the headers, the limits, the database, the start (`RUST-SERVER-EXTENSIONS-DESIGN.md`, §7).
//!
//! The extension is `support/letters.rs`. What needs a session is in `signin.rs`. These tests need PostgreSQL, and without it they say so
//! and pass.

#[path = "../../provstore/tests/common/mod.rs"]
mod common;
#[path = "support/letters.rs"]
mod letters;
#[path = "support/signer.rs"]
mod signer;
mod support;

use common::driver::bean;
use letters::{Letters, LARGEST, MIB};
use provstore::descriptor::{Catalogue, Template};
use provstore::{Store, StoreConfig};
use provstore_server::{Access, Config, Extension, Limits, Server};
use serde_json::json;
use std::sync::Arc;
use std::time::{Duration, Instant};
use support::{call, get, request, start_with, Answer, Running, PRINCIPAL};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpStream;

fn proxy() -> Config {
    Config { access: Access::Proxy, principal_header: Some(PRINCIPAL.into()), readers: vec!["rita".into()], ..support::config() }
}

/// The catalogue plead in a database of its own, with the table of the letters.
fn installed(database: &str) -> Option<(StoreConfig, Catalogue)> {
    let made = common::installed(database, common::library("plead"))?;
    common::cluster()?.sql(database, letters::SQL);
    Some(made)
}

async fn started(made: &(StoreConfig, Catalogue), config: Config, limits: Limits) -> Running {
    start_with(made.0.clone(), &made.1, config, vec![Arc::new(Letters { limits, ..Letters::default() })]).await
}

fn protected(answer: &Answer) {
    let one = |name: &str| {
        let all = answer.headers(name);
        assert_eq!(all.len(), 1, "{name}: {answer:?}");
        all[0].to_string()
    };
    assert_eq!((one("Letters-Version").as_str(), one("X-Content-Type-Options").as_str()), ("1", "nosniff"));
    assert!(answer.headers("Content-Security-Policy").contains(&"script-src 'none'; object-src 'none'; base-uri 'none'"), "{answer:?}");
    assert_eq!(answer.header("Access-Control-Allow-Origin"), None);
}

#[test]
fn who_asks_is_told_to_the_extension() {
    support::run(who_asks_is_told_to_the_extension_);
}

async fn who_asks_is_told_to_the_extension_() {
    let Some(made) = installed("ext_who") else { return };
    // a proxy: a reader, another principal, nobody
    let mut running = started(&made, Config { path_prefix: "/x/provapi".into(), ..proxy() }, Letters::default().limits).await;
    let address = running.address.clone();
    for (principal, reader) in [("rita", true), ("joe", false), ("", false)] {
        let who = get(&address, "/x/provapi/letters/who/a%2Fb//c/?q=1", principal).await;
        protected(&who);
        let said = if principal.is_empty() { "nil" } else { principal };
        assert_eq!(who.json(), json!({"principal": said, "reader": reader, "open": false, "path": ["who", "a/b", "c"], "method": "GET", "target": "/x/provapi/letters/who/a%2Fb//c/?q=1", "length": 0}));
        let read = get(&address, "/x/provapi/letters/1", principal).await;
        protected(&read);
        assert_eq!(read.status, if reader { 404 } else { 403 });
    }
    // every method is its own; what is not under the segment is the server's
    for method in ["DELETE", "PATCH", "OPTIONS"] {
        assert_eq!(call(&address, method, "/x/provapi/letters/who", &[], "").await.json()["method"], method);
    }
    for path in ["/letters/who", "/x/letters/who", "/x/provapi/lettersx", "/x/provapi/Letters/who"] {
        let other = get(&address, path, "rita").await;
        assert_eq!((other.status, other.header("Letters-Version"), other.header("Access-Control-Allow-Origin")), (404, None, Some("*")), "{path}");
    }
    running.stop().await;

    // nobody is asked
    let mut running = started(&made, support::config(), Letters::default().limits).await;
    let who = get(&running.address, "/letters/who", "rita").await.json();
    assert_eq!((&who["principal"], &who["reader"], &who["open"]), (&json!("nil"), &json!(false), &json!(true)));
    running.stop().await;

    // a bearer token
    let signer = signer::Signer::ed25519();
    let file = std::path::PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("keys-of-letters.json");
    std::fs::write(&file, json!({"keys": [signer.jwk("k")]}).to_string()).unwrap();
    let config = Config { access: Access::Token, bearer_keys: Some(file.to_str().unwrap().into()), bearer_role: Some("recorder".into()), readers: vec!["rita".into()], max_body: MIB, ..support::config() };
    let mut running = started(&made, config, Letters::default().limits).await;
    let expiry = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_secs() + 300;
    let bearer = |principal: &str, role: &str| format!("Bearer {}", signer.token("k", &json!({"exp": expiry, "preferred_username": principal, "realm_access": {"roles": [role]}})));
    let (rita, stranger) = (bearer("rita", "recorder"), bearer("rita", "other"));
    let who = call(&running.address, "GET", "/letters/who", &[("Authorization", &rita)], "").await;
    protected(&who);
    assert_eq!((&who.json()["principal"], &who.json()["reader"]), (&json!("rita"), &json!(true)));
    for (headers, status) in [(vec![], 401), (vec![("Authorization", stranger.as_str())], 403)] {
        // a body larger than max_body is refused before it is read: the server does not say that it can come
        for (length, expect) in [(0, None), (2 * MIB, Some("100-continue"))] {
            let mut stream = TcpStream::connect(&running.address).await.unwrap();
            let mut head = format!("PUT /letters/5 HTTP/1.1\r\nHost: store\r\nContent-Length: {length}\r\n");
            for (name, value) in headers.iter().copied().chain(expect.map(|e| ("Expect", e))) {
                head.push_str(&format!("{name}: {value}\r\n"));
            }
            stream.write_all(format!("{head}\r\n").as_bytes()).await.unwrap();
            let refused = support::read_answer(&mut stream).await.unwrap();
            assert_eq!(refused.status, status);
            protected(&refused);
            assert_eq!(refused.header("WWW-Authenticate").is_some(), status == 401);
        }
    }
    let large = "x".repeat(2 * MIB);
    assert_eq!(call(&running.address, "PUT", "/letters/5", &[("Authorization", &rita)], &large).await.status, 200);
    assert_eq!(call(&running.address, "GET", "/letters/5", &[("Authorization", &rita)], "").await.body, large);
    running.stop().await;
}

/// Sends all of a request without waiting, as a client does that does not expect to be refused; then reads the answer.
async fn sent_whole(address: &str, head: &str, length: usize) -> Result<Answer, String> {
    let mut stream = TcpStream::connect(address).await.unwrap();
    stream.write_all(head.as_bytes()).await.map_err(|e| e.to_string())?;
    let chunk = vec![b'x'; 256 * 1024];
    let mut left = length;
    while left > 0 {
        let n = left.min(chunk.len());
        stream.write_all(&chunk[..n]).await.map_err(|e| format!("{left} bytes before the end: {e}"))?;
        left -= n;
    }
    support::read_answer(&mut stream).await.ok_or_else(|| "no answer".into())
}

#[test]
fn a_body_has_the_limit_of_the_extension() {
    support::run(a_body_has_the_limit_of_the_extension_);
}

async fn a_body_has_the_limit_of_the_extension_() {
    let Some(made) = installed("ext_body") else { return };
    let mut running = started(&made, proxy(), Letters::default().limits).await;
    let address = running.address.clone();
    let put = |path: &str, length: usize| format!("PUT {path} HTTP/1.1\r\nHost: store\r\n{PRINCIPAL}: rita\r\nContent-Length: {length}\r\n\r\n");
    // 50 MiB, kept as sent; and one byte more
    assert_eq!(sent_whole(&address, &put("/letters/1", LARGEST), LARGEST).await.unwrap().status, 200);
    let kept = common::client("ext_body").await.query_one("SELECT length(scan), scan = convert_to(repeat('x', length(scan)), 'UTF8') FROM letters.letter WHERE id = 1", &[]).await.unwrap();
    assert_eq!((kept.get::<_, i32>(0), kept.get::<_, bool>(1)), (LARGEST as i32, true));
    // refused, and the client that sends all of it all the same has the answer, each time
    for length in [LARGEST + 1, 60 * MIB, 90 * MIB] {
        for _ in 0..5 {
            let refused = sent_whole(&address, &put("/letters/2", length), length).await.unwrap_or_else(|e| panic!("{length}: {e}"));
            assert_eq!((refused.status, refused.body.as_str(), refused.header("Connection")), (413, "the body of a request is of 52428800 bytes at most", Some("close")));
            protected(&refused);
        }
    }
    // the server's own addresses keep max_body, and there too the answer is seen
    for length in [16 * MIB + 1, 60 * MIB] {
        let refused = sent_whole(&address, &format!("POST /statements HTTP/1.1\r\nHost: store\r\nContent-Length: {length}\r\n\r\n"), length).await.unwrap();
        assert_eq!((refused.status, refused.body.as_str(), refused.header("Letters-Version")), (413, "the body of a request is of 16777216 bytes at most", None));
    }
    // a body of no stated length; and no body, with neither header
    let chunked = sent_whole(&address, &format!("PUT /letters/3 HTTP/1.1\r\nHost: store\r\n{PRINCIPAL}: rita\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n0\r\n\r\n"), 0).await.unwrap();
    assert_eq!(chunked.status, 411);
    protected(&chunked);
    assert_eq!(sent_whole(&address, &format!("PUT /letters/4 HTTP/1.1\r\nHost: store\r\n{PRINCIPAL}: rita\r\n\r\n"), 0).await.unwrap().status, 200);
    let ids = common::client("ext_body").await.query("SELECT id FROM letters.letter ORDER BY id", &[]).await.unwrap();
    assert_eq!(ids.iter().map(|row| row.get::<_, i64>(0)).collect::<Vec<_>>(), [1, 4], "nothing of a refused body is kept");
    running.stop().await;

    // smaller than max_body
    let mut running = started(&made, proxy(), Limits { body: Some(10), ..Letters::default().limits }).await;
    assert_eq!(call(&running.address, "PUT", "/letters/6", &[(PRINCIPAL, "rita")], "0123456789").await.status, 200);
    assert_eq!(call(&running.address, "PUT", "/letters/7", &[(PRINCIPAL, "rita")], "0123456789a").await.status, 413);
    running.stop().await;
}

#[test]
fn a_client_that_does_not_end_is_left() {
    support::run(a_client_that_does_not_end_is_left_);
}

async fn a_client_that_does_not_end_is_left_() {
    let Some(made) = installed("ext_endless") else { return };
    let mut running = started(&made, proxy(), Letters::default().limits).await;
    let head = "PUT /letters/1 HTTP/1.1\r\nHost: store\r\nContent-Length: 99999999999\r\n\r\n";
    // one that sends as fast as it can is left after 256 MiB
    let flood = async {
        let mut stream = TcpStream::connect(&running.address).await.unwrap();
        stream.write_all(head.as_bytes()).await.unwrap();
        let (chunk, mut sent) = (vec![0u8; MIB], 0);
        while sent < 1024 && stream.write_all(&chunk).await.is_ok() {
            sent += 1;
        }
        assert!((255..400).contains(&sent), "{sent} MiB");
    };
    // one that sends little, and never ends, after 30 seconds; it had its answer, and the end of the server's side, at once
    let drip = async {
        let (begun, mut stream) = (Instant::now(), TcpStream::connect(&running.address).await.unwrap());
        stream.write_all(head.as_bytes()).await.unwrap();
        let mut answer = Vec::new();
        stream.read_to_end(&mut answer).await.unwrap();
        assert!(answer.starts_with(b"HTTP/1.1 413") && begun.elapsed() < Duration::from_secs(5));
        while stream.write_all(b"x").await.is_ok() {
            tokio::time::sleep(Duration::from_millis(200)).await;
            assert!(begun.elapsed() < Duration::from_secs(60));
        }
        assert!(begun.elapsed() > Duration::from_secs(25), "{:?}", begun.elapsed());
    };
    tokio::join!(flood, drip);
    running.stop().await;
}

#[test]
fn a_call_that_goes_wrong_spoils_nothing() {
    support::run(a_call_that_goes_wrong_spoils_nothing_);
}

async fn a_call_that_goes_wrong_spoils_nothing_() {
    let Some(made) = installed("ext_wrong") else { return };
    // one connection: what a call leaves behind, the next one meets
    let limits = Limits { connections: 1, time: Duration::from_millis(1500), ..Letters::default().limits };
    let mut running = started(&made, support::config(), limits).await;
    let address = running.address.clone();
    let other = common::client("ext_wrong").await;
    let session = || async { get(&address, "/letters/session", "").await.json() };
    let first = session().await;
    assert_eq!((&first, &first[2]), (&session().await, &json!("1500ms")), "a connection is used again, and has the time limit");

    // too long, in a statement: 504 in time, and the statement is ended
    let begun = Instant::now();
    let slow = get(&address, "/letters/slow", "").await;
    assert!(slow.status == 504 || slow.status == 503, "the call or its statement, whichever limit comes first: {slow:?}");
    assert!(begun.elapsed() < Duration::from_secs(4));
    protected(&slow);
    assert_eq!(get(&address, "/letters/session", "").await.status, 200);
    let running_still = || async { other.query_one("SELECT count(*) FROM pg_stat_activity WHERE query LIKE 'SELECT ''slow letter''%' AND state = 'active'", &[]).await.unwrap().get::<_, i64>(0) };
    tokio::time::sleep(Duration::from_millis(300)).await;
    assert_eq!(running_still().await, 0);
    // elsewhere, with a connection in hand
    let waiting = get(&address, "/letters/waiting", "").await;
    assert_eq!((waiting.status, &waiting.json()["error"]), (504, &json!("timeout")));
    protected(&waiting);

    // a panic
    let panicked = get(&address, "/letters/panic", "").await;
    assert_eq!((panicked.status, &panicked.json()["error"]), (500, &json!("failed")));
    assert!(!panicked.body.contains("foreseen"));
    protected(&panicked);

    // a transaction left open, by a return and by a panic: undone, and the next call has another connection
    for (path, status) in [("/letters/left", 200), ("/letters/left-by-panic", 500)] {
        let before = session().await;
        assert_eq!(call(&address, "PUT", path, &[], "").await.status, status);
        assert_ne!(session().await[0], before[0], "{path}");
    }
    assert_eq!(call(&address, "PUT", "/letters/two", &[], "").await.status, 200);
    let kept = other.query("SELECT id FROM letters.letter ORDER BY id", &[]).await.unwrap();
    assert_eq!(kept.iter().map(|row| row.get::<_, i64>(0)).collect::<Vec<_>>(), [101, 102]);
    // a session changed by SQL is not used again
    let before = session().await;
    assert_eq!(get(&address, "/letters/changed", "").await.status, 200);
    let after = session().await;
    assert!(after[0] != before[0] && after[1] == before[1], "{before} {after}");
    // an error of PostgreSQL, told by its constraint
    for status in [200, 409] {
        assert_eq!(call(&address, "PUT", "/letters/9", &[], "scan").await.status, status);
    }

    // the connection of the extension in use: the store records, and calls wait their turn
    let begun = Instant::now();
    let mut waiting = Vec::new();
    for _ in 0..2 {
        let address = address.clone();
        waiting.push(tokio::spawn(async move { get(&address, "/letters/half-a-second", "").await.status }));
    }
    tokio::time::sleep(Duration::from_millis(100)).await;
    let (template, simple) = made.1.templates.iter().find_map(|(fqn, t)| if let Template::Simple(s) = t { Some((fqn.clone(), s)) } else { None }).unwrap();
    let recorded = support::submit(&address, "joe", None, &bean(&template, simple, 1, false)).await;
    assert_eq!(recorded.status, 200, "{}", recorded.body);
    assert!(waiting.iter().any(|call| !call.is_finished()), "the store did not wait for the extension");
    for call in waiting {
        assert_eq!(call.await.unwrap(), 200);
    }
    assert!(begun.elapsed() >= Duration::from_secs(1), "one at a time");
    running.stop().await;
}

#[test]
fn an_answer_has_the_headers_that_it_should() {
    support::run(an_answer_has_the_headers_that_it_should_);
}

async fn an_answer_has_the_headers_that_it_should_() {
    let Some(made) = installed("ext_headers") else { return };
    support::keep_logs();
    let mut running = started(&made, support::config(), Letters::default().limits).await;
    let address = running.address.clone();
    let answer = get(&address, "/letters/headers", "").await;
    protected(&answer);
    assert_eq!((answer.status, answer.body.as_str(), answer.headers("Content-Length")), (200, "<script>", vec!["8"]));
    assert_eq!((answer.header("Transfer-Encoding"), answer.header("Connection"), answer.header("Injected"), answer.header("Lines")), (None, None, None, None));
    assert_eq!((answer.header("Said"), answer.header("Cache-Control")), (Some("one  Injected: two"), Some("max-age=60")));

    // answers without a body, on a connection that goes on
    call(&address, "PUT", "/letters/1", &[], "a scan").await;
    let mut stream = TcpStream::connect(&address).await.unwrap();
    for (method, path) in [("HEAD", "/letters/1"), ("GET", "/letters/nothing"), ("GET", "/letters/1")] {
        stream.write_all(&request(method, path, &[], "")).await.unwrap();
        let mut head = Vec::new();
        while !head.ends_with(b"\r\n\r\n") {
            head.push(stream.read_u8().await.unwrap());
        }
        let head = String::from_utf8(head).unwrap();
        let begins = if path == "/letters/nothing" { "HTTP/1.1 204 No Content\r\n" } else { "HTTP/1.1 200 OK\r\n" };
        assert!(head.starts_with(begins) && head.contains("Content-Length: 6") == (path == "/letters/1"), "{method} {path}: {head}");
    }
    let mut scan = [0u8; 6];
    stream.read_exact(&mut scan).await.unwrap();
    assert_eq!(&scan, b"a scan");
    assert_eq!(get(&address, "/letters/status", "").await.status, 500);

    // the log: one line for each request, what the extension says, and nothing that was sent
    call(&address, "PUT", "/letters/not-a-number-hidden?q=hidden", &[], "hidden").await;
    call(&address, "PUT", "/letters/1/2/hidden", &[], "hidden").await;
    sent_whole(&address, "PUT /letters/hidden HTTP/1.1\r\nHost: store\r\nTransfer-Encoding: chunked\r\n\r\n", 0).await.unwrap();
    let logs: Vec<String> = support::logs().into_iter().filter(|line| line.starts_with("INFO provstore_server") || line.starts_with("WARN provstore_server")).collect();
    assert!(logs.iter().any(|l| l.contains("PUT /letters/{id}  INFO forged -> 200 in ")), "{logs:#?}");
    assert!(logs.iter().any(|l| l.contains("PUT /letters/{id} -> 400 in ")) && logs.iter().any(|l| l.contains("PUT /letters -> 404 in ")) && logs.iter().any(|l| l.contains("PUT /letters -> 411, its body not read")), "{logs:#?}");
    assert!(logs.iter().all(|l| !l.contains("hidden") && !l.contains('\n')), "{logs:#?}");
    running.stop().await;
}

#[test]
fn a_start_is_refused_and_the_description_has_the_calls() {
    support::run(a_start_is_refused_and_the_description_has_the_calls_);
}

async fn a_start_is_refused_and_the_description_has_the_calls_() {
    let Some(made) = installed("ext_start") else { return };
    let Some(bare) = common::installed("ext_bare", common::library("plead")) else { return };
    let refused = |made: &(StoreConfig, Catalogue), extensions: Vec<Letters>| {
        let made = made.clone();
        async move {
            let store = Store::connect(made.0, made.1).await.unwrap();
            let extensions = extensions.into_iter().map(|letters| Arc::new(letters) as Arc<dyn Extension>).collect();
            Server::new(store, support::config()).unwrap().with_extensions(extensions).await.err()
        }
    };
    let named = |segment| Letters { segment, paths: vec![], ..Letters::default() };
    assert_eq!(refused(&made, vec![Letters::default(), Letters { schemas: vec!["Other"], ..named("notes-2") }]).await, None);
    // an address of the server, whatever its case at the first letter of the template: all those that it describes, and the sign-in's
    let store = Store::connect(made.0.clone(), made.1.clone()).await.unwrap();
    let mut plain = support::start(made.0.clone(), &made.1, support::config()).await;
    drop(store);
    let described = get(&plain.address, "/openapi.json", "").await;
    let own: std::collections::BTreeSet<String> = described.json()["paths"].as_object().unwrap().keys().map(|p| p.split('/').nth(1).unwrap().split('.').next().unwrap().to_string()).collect();
    for segment in own.iter().map(String::as_str).chain(["openapi.json", "explanation", "live", "templates", "signin", "callback", "signout", "session"]) {
        let segment: &'static str = Box::leak(segment.to_string().into_boxed_str());
        assert!(refused(&made, vec![named(segment)]).await.unwrap().contains("an address of the server"), "{segment}");
    }
    for segment in ["", "Letters", "let/ters", "letters.svg", "lettres-é"] {
        assert!(refused(&made, vec![named(segment)]).await.unwrap().contains("small letters"), "{segment}");
    }
    let limits = Letters::default().limits;
    for (extensions, said) in [
        (vec![Letters::default(), Letters::default()], "another extension"),
        (vec![Letters { limits: Limits { connections: 0, ..limits }, ..Letters::default() }], "one connection"),
        (vec![Letters { limits: Limits { time: Duration::ZERO, ..limits }, ..Letters::default() }], "some time"),
        (vec![Letters { marks: vec![("Two Words".into(), "x".into())], ..Letters::default() }], "Two Words"),
        (vec![Letters { marks: vec![("content-length".into(), "1".into())], ..Letters::default() }], "content-length"),
        (vec![Letters { paths: vec!["/lettersx"], ..Letters::default() }], "/lettersx"),
        (vec![Letters { paths: vec!["/health"], ..Letters::default() }], "/health"),
        (vec![Letters { schemas: vec!["Template"], ..Letters::default() }], "schema Template"),
        (vec![Letters::default(), named("notes")], "schema Letter"),
    ] {
        let why = refused(&made, extensions).await.unwrap();
        assert!(why.contains(said), "{said}: {why}");
    }
    assert!(refused(&bare, vec![Letters::default()]).await.unwrap().contains("install it first"));

    // the description: that of a server without an extension, and the calls
    let mut running = started(&made, support::config(), limits).await;
    let mut with = get(&running.address, "/openapi.json", "").await.json();
    assert!(with["paths"].as_object_mut().unwrap().remove("/letters/{id}").is_some() && with["components"]["schemas"].as_object_mut().unwrap().remove("Letter").is_some());
    assert_eq!(with, described.json());
    running.stop().await;
    plain.stop().await;
}
