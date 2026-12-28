//! The documents of a catalogue's records drawn over HTTP: what Graphviz makes of the text that the Java service gives it.
//!
//! These tests need PostgreSQL and Graphviz and, for the comparison, the Maven build of `modules-services2/service-templates-core`;
//! without them they say so and pass.

#[path = "../../provstore/tests/common/mod.rs"]
mod common;
#[path = "../../provstore-server/tests/support/mod.rs"]
mod support;

use common::driver::{java, records, script};
use provstore_server::Config;
use serde_json::{json, Value as Json};
use std::io::Write;
use std::process::{Command, Stdio};
use support::{call, get, post, submit, PRINCIPAL};

const PLEAD: &str = "org.openprovenance.prov.template.library.plead.";

fn settings() -> Config {
    Config { access: provstore_server::Access::Proxy, principal_header: Some(PRINCIPAL.into()), ..support::config() }
}

/// What the program `dot` draws, called as the Java service calls it; `None` if it refuses the text.
fn drawn(text: &str) -> Option<String> {
    let mut dot = Command::new("dot").arg("-Tsvg").stdin(Stdio::piped()).stdout(Stdio::piped()).stderr(Stdio::null()).spawn().unwrap();
    let mut input = dot.stdin.take().unwrap();
    let text = text.to_string();
    let writing = std::thread::spawn(move || input.write_all(text.as_bytes()));
    let ended = dot.wait_with_output().unwrap();
    let _ = writing.join().unwrap();
    ended.status.success().then(|| String::from_utf8(ended.stdout).unwrap())
}

fn graphviz() -> bool {
    let there = Command::new("dot").arg("-V").stderr(Stdio::null()).status().is_ok_and(|status| status.success());
    if !there {
        eprintln!("[catalogue-tests] not tested: no program dot (Graphviz)");
    }
    there
}

#[test]
fn a_drawing_is_that_of_the_java_service() {
    support::run(a_drawing_is_that_of_the_java_service_);
}

async fn a_drawing_is_that_of_the_java_service_() {
    if !graphviz() {
        return;
    }
    for name in ["plead", "ptm", "datatypes"] {
        let database = format!("drawn_{name}");
        let Some((config, catalogue)) = common::installed(&database, common::library(name)) else { return };
        let steps = script(&catalogue, "drawn");
        let Some(first) = java(&database, name, &steps) else { return };
        // (one drawing takes a tenth of a second: some records of each template)
        let mut made = records(&steps, &first);
        let mut taken = std::collections::HashMap::<String, usize>::new();
        made.retain(|(fqn, _, _)| { let n = taken.entry(fqn.clone()).or_default(); *n += 1; *n <= 3 });
        let mut asked: Vec<(String, Json, Json)> = Vec::new();
        for (fqn, id, principal) in &made {
            for layout in ["", "qualified.", "qualified-inv."] {
                asked.push((format!("/template/{fqn}/{id}.{layout}svg"), json!({"op": "document", "template": fqn, "id": id, "principal": principal}), Json::Null));
            }
        }
        // the node of a variable: one that has the name of a relation, of each record of a simple template
        for (fqn, id, principal) in &made {
            let provstore::descriptor::Template::Simple(simple) = &catalogue.templates[fqn] else { continue };
            for variable in simple.variables.iter().map(|v| v.name.as_str()).filter(|name| catalogue.search.iter().any(|relation| relation == name)).take(1) {
                asked.push((format!("/template/{fqn}/{id}/{variable}.svg"), json!({"op": "node", "template": fqn, "id": id, "variable": variable, "principal": principal}), Json::Null));
            }
        }
        let list = json!(made.iter().map(|(fqn, id, _)| json!({"isA": fqn, "ID": id})).collect::<Vec<_>>());
        for principal in ["joe", "zoe"] {
            for layout in ["", "qualified.", "qualified-inv."] {
                asked.push((format!("/templates.{layout}svg"), json!({"op": "document", "key": list, "principal": principal}), json!({"key": list})));
            }
        }
        for relation in &catalogue.search {
            asked.push((format!("/live/{relation}/1.svg"), json!({"op": "live_node", "relation": relation, "id": 1, "principal": "joe"}), Json::Null));
        }
        let by_java = java(&database, name, &json!(asked.iter().map(|(_, step, _)| step).collect::<Vec<_>>())).unwrap();
        let mut running = support::start(config, &catalogue, settings()).await;
        let (mut same, mut refused, mut nodes, mut qualified) = (0, 0, 0, 0);
        for ((path, step, body), j) in asked.iter().zip(&by_java) {
            let principal = step["principal"].as_str().unwrap();
            let answer = if body.is_null() { get(&running.address, path, principal).await } else { post(&running.address, path, principal, body).await };
            if step["op"] == "node" {
                nodes += usize::from(j["dot"].is_string());
                if j.get("error").is_some() {
                    // (a variable without value, for which the Java service fails: tests/service.rs)
                    assert!(answer.status == 200 || answer.status == 400, "{path}: {}", answer.body);
                    continue;
                }
            }
            let layout = if path.ends_with(".qualified.svg") { "qualified" } else if path.ends_with(".qualified-inv.svg") { "qualified-inv" } else { "dot" };
            qualified += usize::from(layout != "dot" && j[layout] != j["dot"]);
            match j[layout].as_str().and_then(drawn) {
                Some(expected) => {
                    assert_eq!((answer.status, answer.header("Content-Type")), (200, Some("image/svg+xml")), "{path}: {}", answer.body);
                    assert!(answer.body == expected, "{name}, {principal}, {path}:\n{}\n{expected}", answer.body);
                    same += 1;
                }
                None => {
                    assert_eq!(answer.status, 500, "{path}: {j}");
                    refused += 1;
                }
            }
        }
        eprintln!("[catalogue-tests] {name}: {same} drawings are the same ({nodes} of a variable, {qualified} in a qualified layout), {refused} are refused by both");
        assert!(same > made.len() / 2 && qualified > made.len());
        running.stop().await;
    }
}

#[test]
fn odd_values_large_documents_and_no_graphviz() {
    support::run(odd_values_large_documents_and_no_graphviz_);
}

async fn odd_values_large_documents_and_no_graphviz_() {
    if !graphviz() {
        return;
    }
    let Some((config, catalogue)) = common::installed("drawn_odd", common::library("plead")) else { return };
    support::keep_logs();
    let mut running = support::start(config.clone(), &catalogue, settings()).await;
    let address = running.address.clone();
    let fqn = format!("{PLEAD}PleadTransforming");
    let record = |filename: &str| json!({"isA": fqn, "filename": filename, "file": 1, "method": 2, "n_rows": 3});
    let path = |id: &Json, extension: &str| format!("/template/{fqn}/{id}{extension}");

    let odd = "a \"quoted\" <b>name</b> & two\nlines, \\ é 😀";
    let made = submit(&address, "joe", None, &json!([record(odd), record("kept secret \u{1}")])).await.json();
    let (odd, secret) = (&made[0]["ID"], &made[1]["ID"]);
    let svg = get(&address, &path(odd, ".svg"), "joe").await;
    assert_eq!(svg.status, 200, "{}", svg.body);
    assert!(svg.body.contains("&lt;b&gt;name&lt;/b&gt; &amp; two") && svg.body.contains("é 😀") && !svg.body.contains("<b>"), "{}", svg.body);
    // a browser is given the drawing
    let transformed = format!("/live/file/{}", made[0]["transformed_file"]);
    let browser = call(&address, "GET", &transformed, &[(PRINCIPAL, "joe"), ("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")], "").await;
    assert_eq!((browser.status, browser.header("Content-Type")), (200, Some("image/svg+xml")));
    // a control character: Graphviz refuses it, and the other formats do not
    let refused = get(&address, &path(secret, ".svg"), "joe").await;
    assert!(refused.status == 500 && refused.body.contains("Graphviz refused") && !refused.body.contains("secret"), "{}", refused.body);
    for extension in [".provn", ".jsonld"] {
        assert_eq!(get(&address, &path(secret, extension), "joe").await.status, 200);
    }
    let logs = support::logs();
    let ours: Vec<&String> = logs.iter().filter(|l| l.split(' ').nth(1).is_some_and(|target| target.starts_with("prov"))).collect();
    assert!(ours.iter().any(|l| l.starts_with("WARN ") && l.contains("Graphviz refused")) && !ours.iter().any(|l| l.contains("kept secret")), "{ours:#?}");
    running.stop().await;

    // without the program: only the drawing is not there
    let mut without = support::start(config.clone(), &catalogue, Config { dot: Some(String::new()), ..settings() }).await;
    let answer = get(&without.address, &path(odd, ".svg"), "joe").await;
    assert!(answer.status == 501 && answer.body.contains("Graphviz"), "{}", answer.body);
    assert_eq!(get(&without.address, &path(odd, ".provn"), "joe").await.status, 200);
    without.stop().await;

    // many records in one document: the time is said, and what happens when it is out
    let started = std::time::Instant::now();
    let limited = Config { dot_timeout: std::env::var("DOT_TIMEOUT").map_or(20, |t| t.parse().unwrap()), max_body: 64 * 1024 * 1024, ..settings() };
    let mut running = support::start(config, &catalogue, limited).await;
    let mut keys = Vec::new();
    for _ in 0..10 {
        let made = submit(&running.address, "joe", None, &json!((0..500).map(|i| record(&format!("{i}.csv"))).collect::<Vec<_>>())).await.json();
        keys.extend(made.as_array().unwrap().iter().map(|made| json!({"isA": fqn, "ID": made["ID"]})));
    }
    eprintln!("[catalogue-tests] 5,000 records made in {:?}", started.elapsed());
    for count in [50, 500, 5000] {
        for extension in ["provn", "svg"] {
            let started = std::time::Instant::now();
            let answer = post(&running.address, &format!("/templates.{extension}"), "joe", &json!({"key": keys[..count]})).await;
            eprintln!("[catalogue-tests] {count} records as {extension}: {} in {:?}, {} bytes", answer.status, started.elapsed(), answer.body.len());
            assert!(answer.status == 200 || extension == "svg" && answer.status == 504, "{}", answer.body);
        }
    }
    assert_eq!(get(&running.address, "/health", "joe").await.status, 200);
    running.stop().await;
}
