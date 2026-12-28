//! The server against the store of the Java service: the same submissions and the same questions, over HTTP to the one, through
//! `StoreConformanceDriver` to the other; and what the server does with a request that is not as it should be.
//!
//! The Java service's own web layer is not run: what its endpoints write is taken from their code, the driver making the same
//! calls. These tests need PostgreSQL, and for the comparisons the Maven build of `modules-services2/service-templates-core`;
//! without them they say so and pass.

#[path = "../../provstore/tests/common/mod.rs"]
mod common;
mod support;

use common::driver::{bean, chains, comparable, java, questions, records, script, table_names, tables};
use provstore::descriptor::Template;
use provstore::{Bounds, Node};
use serde_json::{json, Value as Json};
use support::{call, get, post, submit, Answer, PRINCIPAL, TEMPLATE_JSON};
use tokio::io::AsyncWriteExt;

/// The answer to a submission, in the form of the driver's.
fn submitted(answer: &Answer) -> Json {
    if answer.status == 200 {
        assert_eq!(answer.header("Content-Type"), Some(TEMPLATE_JSON));
        let hashes: Vec<Json> = answer.headers("PROV-Hash").iter().map(|h| serde_json::from_str(&support::base64_decoded(h)).unwrap()).collect();
        return json!({"ok": answer.json(), "hashes": hashes});
    }
    let body = answer.json();
    match (answer.status, body["error"].as_str().unwrap()) {
        (400, "unknown template") => json!({"error": "UnknownTemplateException", "message": body["message"]}),
        (409, "key of another submission") => json!({"error": "ReshapedResendException", "message": body["message"]}),
        (400, "invalid") => json!({"error": "IllegalArgumentException", "message": body["message"]}),
        other => panic!("{other:?}: {}", answer.body),
    }
}

#[test]
fn the_same_submissions_over_http_make_equal_answers_and_equal_tables() {
    support::run(the_same_submissions_over_http_make_equal_answers_and_equal_tables_);
}

async fn the_same_submissions_over_http_make_equal_answers_and_equal_tables_() {
    for name in ["plead", "ptm", "datatypes"] {
        let (http_db, java_db) = (format!("http_{name}"), format!("javah_{name}"));
        let Some((config, catalogue)) = common::installed(&http_db, common::library(name)) else { return };
        let Some((_, _)) = common::installed(&java_db, common::library(name)) else { return };
        let own = table_names(&http_db).await;
        let steps = script(&catalogue, "k");
        let Some(by_java) = java(&java_db, name, &steps) else { return };
        let mut running = support::start(config, &catalogue, Config { access: provstore_server::Access::Proxy, principal_header: Some(PRINCIPAL.into()), ..support::config() }).await;

        let (mut recorded, mut refused, mut located) = (0, 0, 0);
        for (k, (step, j)) in steps.as_array().unwrap().iter().zip(&by_java).enumerate() {
            let principal = step["principal"].as_str().unwrap();
            let by_http = match step["op"].as_str().unwrap() {
                "submit" => {
                    let answer = submit(&running.address, principal, step["key"].as_str(), &step["body"]).await;
                    if let (200, Some(last)) = (answer.status, step["body"].as_array().unwrap().last()) {
                        // where the last record is: the address of the Java service's answer, after what the configuration says
                        let id = answer.json().as_array().unwrap().last().unwrap()["ID"].clone();
                        assert_eq!(answer.header("Location"), Some(format!("/template/{}/{id}", last["isA"].as_str().unwrap()).as_str()));
                        located += 1;
                    }
                    submitted(&answer)
                }
                "hash" => match running.server.store.audit(step["template"].as_str().unwrap(), step["id"].as_i64().unwrap() as i32).await.unwrap() {
                    Some(audit) => json!({"hash": audit.computed, "kept": audit.kept}),
                    None => json!({"hash": null}),
                },
                other => panic!("{other}"),
            };
            assert_eq!(comparable(j.clone()), comparable(by_http.clone()), "{name}, step {k}: {step}\n the Java store: {j}\n over HTTP: {by_http}");
            recorded += j.get("ok").map_or(0, |ok| ok.as_array().unwrap().len());
            refused += usize::from(j.get("error").is_some());
        }
        assert!(recorded >= 5 * catalogue.templates.len() && located > 0, "{name}: {recorded} records");
        let (java_tables, http_tables) = (tables(&java_db, &own).await, tables(&http_db, &own).await);
        for ((table, j), (_, r)) in java_tables.iter().zip(&http_tables) {
            assert_eq!(j, r, "{name}: the table {table}");
        }
        eprintln!("[provstore-server tests] {name}: {} steps over HTTP, {recorded} records, {refused} refused: answers, hashes and {} tables equal to the Java store's", by_java.len(), own.len());
        running.stop().await;
    }
}

use provstore_server::Config;

#[test]
fn the_same_questions_over_http_have_equal_answers_for_each_principal() {
    support::run(the_same_questions_over_http_have_equal_answers_for_each_principal_);
}

async fn the_same_questions_over_http_have_equal_answers_for_each_principal_() {
    for name in ["plead", "datatypes"] {
        let database = format!("httpq_{name}");
        let Some((config, catalogue)) = common::installed(&database, common::library(name)) else { return };
        let steps = script(&catalogue, "java");
        let Some(first) = java(&database, name, &steps) else { return };
        let made = records(&steps, &first);
        let queries = std::path::PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join(format!("queries-{name}"));
        std::fs::create_dir_all(&queries).unwrap();
        std::fs::write(queries.join("writing.sql"), "CREATE TEMP TABLE made ON COMMIT DROP AS SELECT 1 AS i").unwrap();
        std::fs::write(queries.join("indexed.sql"), "SELECT table_name, count(*) AS records FROM record_index WHERE key >= :from GROUP BY table_name ORDER BY table_name").unwrap();
        let settings = Config { access: provstore_server::Access::Proxy, principal_header: Some(PRINCIPAL.into()), readers: vec!["rita".into()], ..support::config() };
        let mut running = support::start(config.clone().queries([queries.clone()]), &catalogue, settings).await;
        let (address, store) = (running.address.clone(), &running.server.store);

        // a grant to bob, of a record of joe
        let client = common::client(&database).await;
        let (fqn, id, _) = made.iter().find(|(fqn, _, p)| p == "joe" && matches!(catalogue.templates[fqn], Template::Simple(_))).unwrap();
        client.execute("INSERT INTO access_control(record, authorized) SELECT id, 'bob' FROM record_index WHERE table_name = $1 AND key = $2", &[&catalogue.templates[fqn].name(), &(*id as i32)]).await.unwrap();

        let mut asked = vec![json!({"op": "readers", "readers": ["rita"], "principal": "rita"})];
        for principal in ["joe", "ann", "bob", "rita", "zoe"] {
            for question in questions(&catalogue, &made, principal) {
                // the endpoint of a search answers with the composites, as CSV
                match (question["op"].as_str().unwrap(), question["composite"].as_bool()) {
                    ("search", Some(false)) => {}
                    ("search", _) => {
                        let mut csv = question.clone();
                        csv["op"] = json!("search_csv");
                        asked.push(csv);
                    }
                    _ => asked.push(question),
                }
            }
        }
        let by_java = java(&database, name, &json!(asked)).unwrap();
        let mut answered: std::collections::BTreeMap<String, (usize, usize)> = Default::default();
        for (step, j) in asked.iter().zip(&by_java).skip(1) {
            let principal = step["principal"].as_str().unwrap();
            let text = |field: &str| step[field].as_str().unwrap();
            let op = text("op");
            let said = match op {
                "csv" => {
                    let answer = get(&address, &format!("/template/{}/{}.csv", text("template"), step["id"]), principal).await;
                    assert_eq!((answer.status, answer.header("Content-Type")), (200, Some("text/csv")));
                    let lines: String = j["lines"].as_array().unwrap().iter().map(|l| format!("{}\n", l.as_str().unwrap())).collect();
                    assert_eq!(answer.body, lines, "{name}: {step}");
                    // the same record as JSON, at the server's own address: the store's answer
                    let record = get(&address, &format!("/record/{}/{}", text("template"), step["id"]), principal).await;
                    match store.get(text("template"), step["id"].as_i64().unwrap() as i32, principal).await.unwrap() {
                        Some(read) => {
                            assert_eq!(record.status, 200);
                            let lines: Vec<Json> = read.records.iter().map(|r| json!(r.line)).collect();
                            assert_eq!(record.json()["records"].as_array().unwrap().iter().map(|r| r["line"].clone()).collect::<Vec<_>>(), lines);
                            assert_eq!(record.json()["records"][0]["values"], json!(read.records[0].values));
                        }
                        None => assert_eq!(record.status, 404, "{name}: {step}"),
                    }
                    !answer.body.is_empty()
                }
                "stored_hash" => {
                    let answer = get(&address, &format!("/hash/template/{}/{}", text("template"), step["id"]), principal).await;
                    assert_eq!((answer.status, answer.json()), (200, j["hash"].clone()), "{name}: {step}");
                    answer.body != "{}"
                }
                "rehash" => {
                    let answer = get(&address, &format!("/rehash/template/{}/{}", text("template"), step["id"]), principal).await;
                    match j.get("rehash") {
                        Some(rehash) => assert_eq!((answer.status, answer.json()), (200, rehash.clone()), "{name}: {step}"),
                        None => assert_eq!(answer.status, 400, "{name}: {step}: {}", answer.body),
                    }
                    answer.status == 200
                }
                "last" | "records" => {
                    let answer = get(&address, &format!("/template/{}/{op}/{}.json", text("relation"), step["count"]), principal).await;
                    assert_eq!((answer.status, answer.json()), (200, j[if op == "last" { "ids" } else { "rows" }].clone()), "{name}: {step}");
                    answer.body != "[]"
                }
                "search_csv" => {
                    let search = json!({"base_relation": step["base_relation"], "from_date": step["from_date"], "to_date": step["to_date"], "limit": step["limit"]});
                    let answer = post(&address, "/templates/records", principal, &search).await;
                    assert_eq!((answer.status, answer.header("Content-Type")), (200, Some("text/csv")), "{name}: {step}: {}", answer.body);
                    assert_eq!(answer.body, j["body"].as_str().unwrap(), "{name}: {step}");
                    answer.body.lines().count() > 2
                }
                "live" => {
                    let answer = get(&address, &format!("/mentioning/{}/{}?limit={}", text("relation"), step["id"], step["limit"]), principal).await;
                    let sorted = |entries: &Json| {
                        let mut entries = entries.as_array().unwrap().clone();
                        entries.sort_by_key(|e| e.to_string());
                        entries
                    };
                    assert_eq!((answer.status, sorted(&answer.json())), (200, sorted(&j["entries"])), "{name}: {step}");
                    answer.body != "[]"
                }
                other => panic!("{other}"),
            };
            let count = answered.entry(principal.to_string()).or_default();
            count.0 += 1;
            count.1 += usize::from(said);
        }
        assert_eq!(answered["zoe"].1, 0, "{name}");
        assert!(answered["joe"].1 > 0 && answered["ann"].1 > 0 && answered["bob"].1 > 0 && answered["rita"].1 > answered["bob"].1, "{name}: {answered:?}");

        // named queries, and traversals: the store's answers, which are compared with the Java service's in the store's own tests
        assert_eq!(get(&address, "/query/list-of-queries", "joe").await.body, "[\"indexed\",\"writing\"]");
        // a query that writes, a temporary table too, is refused as what this server does not do: not as an outage (T74)
        let refused = post(&address, "/query/writing/post", "joe", &json!({})).await;
        assert_eq!((refused.status, &refused.json()["error"]), (501, &json!("unsupported")), "{}", refused.body);
        assert!(refused.json()["message"].as_str().unwrap().starts_with("the query writing tried to write ("), "{}", refused.body);
        let table = post(&address, "/query/indexed/post", "joe", &json!({"from": 1})).await;
        assert_eq!((table.status, table.body.as_str()), (200, store.query("indexed", json!({"from": 1}).as_object().unwrap()).await.unwrap().body().as_str()));
        assert!(table.json().as_array().is_some_and(|rows| !rows.is_empty()));
        let missing = post(&address, "/query/nothing/post", "joe", &json!({})).await;
        assert_eq!((missing.status, missing.body.as_str()), (404, "Query not found: nothing.sql"));
        assert_eq!(post(&address, "/query/..%2Fsecret/post", "joe", &json!({})).await.status, 404);
        let mut traversals = (0, 0);
        let chained = chains(store, &catalogue, &database).await;
        for (fqn, id, _) in chained.iter().rev().take(30) {
            let Template::Simple(simple) = &catalogue.templates[fqn] else { continue };
            for variable in simple.variables.iter().filter(|v| v.table.is_some()) {
                let node = Node { template: fqn.clone(), id: *id, property: variable.name.clone() };
                for principal in ["rita", "joe", "zoe"] {
                    for direction in ["backward", "forward"] {
                        let answer = post(&address, &format!("/traversal/{direction}"), principal, &json!({"from": node, "max_depth": 6, "relations": null})).await;
                        let bounds = Bounds { relations: None, max_depth: Some(6), ..Bounds::default() };
                        let expected = if direction == "backward" { store.backward(&node, &bounds, principal).await } else { store.forward(&node, &bounds, principal).await };
                        match expected {
                            Ok(expected) => {
                                assert_eq!((answer.status, answer.json()), (200, json!(expected)), "{name}: {node:?}");
                                traversals.0 += 1;
                                traversals.1 += expected.edges.len();
                            }
                            Err(e) => assert_eq!(answer.status, e.http_status(), "{name}: {node:?}: {}", answer.body),
                        }
                    }
                }
            }
        }
        assert!(traversals.1 > 20, "{name}: {traversals:?}");
        let bad = post(&address, "/traversal/backward", "joe", &json!({"from": {"template": "x", "id": 1, "property": "y"}, "relations": ["wasMadeUpBy"]})).await;
        assert_eq!(bad.status, 400, "{}", bad.body);
        eprintln!("[provstore-server tests] {name}: {} questions over HTTP about {} records, equal to the Java store's answers, by principal (asked, answered with something): {answered:?}; {} traversals with {} connections equal to the store's", asked.len() - 1, made.len(), traversals.0, traversals.1);
        running.stop().await;

        // without a path of queries, the Java service's answers
        let mut running = support::start(config, &catalogue, support::config()).await;
        assert_eq!(get(&running.address, "/query/list-of-queries", "joe").await.body, "[]");
        let disabled = post(&running.address, "/query/indexed/post", "joe", &json!({})).await;
        assert_eq!((disabled.status, disabled.body.as_str()), (404, "Query service is disabled"));
        running.stop().await;
    }
}

#[test]
fn a_request_that_is_not_as_it_should_be_is_refused_and_nothing_is_recorded() {
    support::run(a_request_that_is_not_as_it_should_be_is_refused_and_nothing_is_recorded_);
}

async fn a_request_that_is_not_as_it_should_be_is_refused_and_nothing_is_recorded_() {
    let Some((config, catalogue)) = common::installed("refusals", common::library("plead")) else { return };
    let (fqn, simple) = catalogue.templates.iter().find_map(|(fqn, t)| if let Template::Simple(s) = t { Some((fqn.clone(), s)) } else { None }).unwrap();
    let good = bean(&fqn, simple, 1, false);
    let mut running = support::start(config, &catalogue, Config { max_body: 4000, dot: Some(String::new()), ..support::config() }).await;
    let address = running.address.clone();
    let client = common::client("refusals").await;
    let statements = |headers: Vec<(&'static str, &'static str)>, body: String| {
        let address = address.clone();
        async move { call(&address, "POST", "/statements", &headers, &body).await }
    };
    let usual = || vec![("Content-Type", TEMPLATE_JSON), ("Accept", TEMPLATE_JSON)];

    // not JSON; JSON that is not a record; no template; a template that is not of the catalogue, after a record that is
    let answer = statements(usual(), "[{\"isA\": ".into()).await;
    assert_eq!(answer.status, 400, "{}", answer.body);
    assert!(answer.json()["message"].as_str().unwrap().contains("not JSON"));
    assert_eq!(statements(usual(), "42".into()).await.status, 400);
    assert_eq!(statements(usual(), "[{\"x\": 1}]".into()).await.status, 400);
    let mixed = statements(usual(), json!([good, {"isA": "no.such.Template"}]).to_string()).await;
    assert_eq!((mixed.status, mixed.json()["error"].as_str()), (400, Some("unknown template")));
    // a type that is not a submission's; CSV, which this server does not record; an answer asked in another type
    assert_eq!(statements(vec![("Content-Type", "application/json"), ("Accept", TEMPLATE_JSON)], json!([good]).to_string()).await.status, 415);
    assert_eq!(statements(vec![("Content-Type", "text/csv"), ("Accept", TEMPLATE_JSON)], "a,b".into()).await.status, 415);
    let accept = statements(vec![("Content-Type", TEMPLATE_JSON), ("Accept", "text/html")], json!([good]).to_string()).await;
    assert_eq!((accept.status, accept.json()["message"].as_str()), (400, Some("unknown accept header text/html")));
    // a key for two records
    let two = statements(vec![("Content-Type", TEMPLATE_JSON), ("Accept", TEMPLATE_JSON), ("Idempotency-Key", "k1")], json!([good, good]).to_string()).await;
    assert_eq!((two.status, two.json()["message"].as_str()), (400, Some("Idempotency-Key names one submission but the request carries 2 entries")));
    // a body beyond the limit: refused from its stated length, before it is read
    let large = statements(usual(), json!([good, {"padding": "x".repeat(5000)}]).to_string()).await;
    assert_eq!(large.status, 413, "{}", large.body);
    // a body whose length is not stated; what is not HTTP; a head without end
    let chunked = call(&address, "GET", "/health", &[("Transfer-Encoding", "chunked")], "").await;
    assert_eq!(chunked.status, 411);
    for (garbage, status) in [(b"\x16\x03\x01\x02\x00\x01\x00\x01\xfc\x03\x03 not http\r\n\r\n".to_vec(), 400), (format!("GET /health HTTP/1.1\r\nX: {}", "y".repeat(70_000)).into_bytes(), 431)] {
        let mut stream = tokio::net::TcpStream::connect(&address).await.unwrap();
        stream.write_all(&garbage).await.unwrap();
        assert_eq!(support::read_answer(&mut stream).await.map(|a| a.status), Some(status));
    }
    // an address that is not the server's; a method that is not the address's; an identifier that is not a number
    assert_eq!(call(&address, "GET", "/nowhere", &[], "").await.status, 404);
    assert_eq!(call(&address, "GET", "/statements", &[], "").await.status, 405);
    assert_eq!(call(&address, "DELETE", &format!("/template/{fqn}/1.csv"), &[], "").await.status, 405);
    assert_eq!(call(&address, "GET", &format!("/hash/template/{fqn}/one"), &[], "").await.status, 404);
    assert_eq!(call(&address, "GET", &format!("/template/{fqn}/1.svg"), &[], "").await.status, 501);
    assert_eq!(call(&address, "GET", "/template/no.such.Template/1.csv", &[], "").await.status, 400);
    assert_eq!(call(&address, "GET", "/template/drop%20table/last/3.json", &[], "").await.status, 400);
    let search = call(&address, "POST", "/templates/records", &[], "{\"base_relation\": \"x; drop table y\"}").await;
    assert_eq!((search.status, search.header("Content-Type")), (400, Some("text/plain")), "{}", search.body);

    // the limit of a search as a number, or as the text of a page's field
    for limit in [json!(10), json!("10"), json!(" 10 "), json!(""), json!(null)] {
        let found = call(&address, "POST", "/templates/records", &[], &json!({"base_relation": "file", "limit": limit}).to_string()).await;
        assert_eq!(found.status, 200, "{limit}: {}", found.body);
    }
    for limit in [json!("ten"), json!("10; drop"), json!(1.5), json!([1])] {
        let refused = call(&address, "POST", "/templates/records", &[], &json!({"base_relation": "file", "limit": limit}).to_string()).await;
        assert_eq!((refused.status, refused.json()["message"].as_str()), (400, Some("limit is a whole number")), "{limit}");
    }

    assert_eq!(common::count(&client, "record_index").await, 0, "nothing was recorded by a request that was refused");

    // and the server still answers: two requests on one connection, the second recorded
    let mut stream = tokio::net::TcpStream::connect(&address).await.unwrap();
    stream.write_all(&support::request("GET", "/health", &[], "")).await.unwrap();
    let health = support::read_answer(&mut stream).await.unwrap();
    assert_eq!((health.status, health.json()["status"].as_str()), (200, Some("ok")));
    stream.write_all(&support::request("POST", "/statements", &usual(), &good.to_string())).await.unwrap();
    let recorded = support::read_answer(&mut stream).await.unwrap();
    assert_eq!(recorded.status, 200, "{}", recorded.body);
    assert_eq!(recorded.header("Access-Control-Allow-Origin"), Some("*"));
    assert!(recorded.headers("PROV-Hash").is_empty(), "a hash is sent only when asked");
    assert!(common::count(&client, "record_index").await >= 1);

    // stopped: the requests under way end, and no connection is taken
    running.stop().await;
    assert!(tokio::net::TcpStream::connect(&address).await.is_err());
}

#[test]
fn the_principal_is_read_from_a_header_only_when_the_configuration_names_it() {
    support::run(the_principal_is_read_from_a_header_only_when_the_configuration_names_it_);
}

async fn the_principal_is_read_from_a_header_only_when_the_configuration_names_it_() {
    let Some((config, catalogue)) = common::installed("principals", common::library("plead")) else { return };
    let (fqn, simple) = catalogue.templates.iter().find_map(|(fqn, t)| if let Template::Simple(s) = t { Some((fqn.clone(), s)) } else { None }).unwrap();
    let owner = |id: i64| {
        let table = simple.name.clone();
        async move { common::client("principals").await.query_one("SELECT principal FROM record_index WHERE table_name = $1 AND key = $2", &[&table, &(id as i32)]).await.unwrap().get::<_, String>(0) }
    };

    // no header named: whatever a request says, it is by nil
    let mut running = support::start(config.clone(), &catalogue, support::config()).await;
    let answer = call(&running.address, "POST", "/statements", &[("Content-Type", TEMPLATE_JSON), ("Accept", TEMPLATE_JSON), (PRINCIPAL, "joe"), ("X-Forwarded-User", "joe"), ("Authorization", "Bearer joe")], &bean(&fqn, simple, 1, false).to_string()).await;
    assert_eq!(answer.status, 200, "{}", answer.body);
    let first = answer.json()[0]["ID"].as_i64().unwrap();
    assert_eq!(owner(first).await, "nil");
    assert!(!get(&running.address, &format!("/template/{fqn}/{first}.csv"), "joe").await.body.is_empty(), "read by nil, whatever the header says");
    running.stop().await;

    // the header named: the principal is what it says; without it, nil
    let mut running = support::start(config, &catalogue, Config { access: provstore_server::Access::Proxy, principal_header: Some(PRINCIPAL.into()), ..support::config() }).await;
    let answer = submit(&running.address, "joe", None, &bean(&fqn, simple, 2, false)).await;
    let second = answer.json()[0]["ID"].as_i64().unwrap();
    assert_eq!(owner(second).await, "joe");
    assert!(!get(&running.address, &format!("/template/{fqn}/{second}.csv"), "joe").await.body.is_empty());
    assert!(get(&running.address, &format!("/template/{fqn}/{second}.csv"), "ann").await.body.is_empty());
    assert!(call(&running.address, "GET", &format!("/template/{fqn}/{second}.csv"), &[], "").await.body.is_empty(), "without the header, nil");
    assert!(call(&running.address, "GET", &format!("/template/{fqn}/{second}.csv"), &[("x-principal", " joe ")], "").await.body.len() > 1, "the name of a header in any case");
    running.stop().await;
}

#[test]
fn the_records_of_a_request_are_each_a_transaction_or_all_one() {
    support::run(the_records_of_a_request_are_each_a_transaction_or_all_one_);
}

async fn the_records_of_a_request_are_each_a_transaction_or_all_one_() {
    let Some((config, catalogue)) = common::installed("transactions", common::library("plead")) else { return };
    let (fqn, simple) = catalogue.templates.iter().find_map(|(fqn, t)| if let Template::Simple(s) = t { Some((fqn.clone(), s)) } else { None }).unwrap();
    let number = simple.variables.iter().find(|v| v.input && v.java_type == "Integer").unwrap();
    let mut wrong = bean(&fqn, simple, 3, false);
    wrong[&number.name] = json!("not a number");
    let request = json!([bean(&fqn, simple, 1, false), bean(&fqn, simple, 2, false), wrong]);
    let client = common::client("transactions").await;

    // as the Java service: the records before the one that is refused are recorded
    let mut running = support::start(config.clone(), &catalogue, support::config()).await;
    assert_eq!(submit(&running.address, "nil", None, &request).await.status, 400);
    assert_eq!(common::count(&client, &simple.name).await, 2);
    running.stop().await;

    // all or nothing: none is
    let mut running = support::start(config, &catalogue, Config { all_or_nothing: true, ..support::config() }).await;
    assert_eq!(submit(&running.address, "nil", None, &request).await.status, 400);
    assert_eq!(common::count(&client, &simple.name).await, 2);
    let whole = submit(&running.address, "nil", None, &json!([bean(&fqn, simple, 4, false), bean(&fqn, simple, 5, false)])).await;
    assert_eq!((whole.status, whole.json().as_array().map(Vec::len)), (200, Some(2)));
    assert_eq!(common::count(&client, &simple.name).await, 4);
    running.stop().await;
}

/// Every text of a bean that is long enough not to be found by chance.
fn texts(value: &Json, into: &mut Vec<String>) {
    match value {
        Json::String(s) if s.len() >= 6 => into.push(s.clone()),
        Json::Array(a) => a.iter().for_each(|v| texts(v, into)),
        Json::Object(o) => o.iter().filter(|(k, _)| *k != "isA").for_each(|(_, v)| texts(v, into)),
        _ => {}
    }
}

#[test]
fn the_log_says_what_was_asked_and_nothing_of_what_a_record_holds() {
    support::run(the_log_says_what_was_asked_and_nothing_of_what_a_record_holds_);
}

async fn the_log_says_what_was_asked_and_nothing_of_what_a_record_holds_() {
    support::keep_logs();
    let Some((config, catalogue)) = common::installed("logged", common::library("plead")) else { return };
    let mut running = support::start(config, &catalogue, Config { access: provstore_server::Access::Proxy, principal_header: Some(PRINCIPAL.into()), ..support::config() }).await;
    let mut values = Vec::new();
    let mut n = 0;
    for (fqn, template) in &catalogue.templates {
        let Template::Simple(simple) = template else { continue };
        n += 1;
        let mut record = bean(fqn, simple, n, false);
        let secret = format!("s3cr3t-{n}-of-the-record");
        if let Some(text) = simple.variables.iter().find(|v| v.input && v.stored && v.java_type == "String" && v.table.is_none()) {
            record[&text.name] = json!(secret);
            values.push(secret);
        }
        texts(&record, &mut values);
        // recorded; sent again under its key; sent under the key with other values; and refused, for a value that is not of its type
        let key = format!("log-{n}");
        assert_eq!(submit(&running.address, "joe", Some(&key), &record).await.status, 200);
        assert_eq!(submit(&running.address, "joe", Some(&key), &record).await.status, 200);
        let mut other = record.clone();
        if let Some(text) = simple.variables.iter().find(|v| v.input && v.stored && v.java_type == "String" && v.table.is_none()) {
            other[&text.name] = json!(format!("an0ther-{n}-value-of-the-record"));
            values.push(format!("an0ther-{n}-value-of-the-record"));
            let _ = submit(&running.address, "joe", Some(&key), &other).await;
        }
        if let Some(number) = simple.variables.iter().find(|v| v.input && v.java_type == "Integer") {
            let mut wrong = record.clone();
            wrong[&number.name] = json!(format!("n0t-a-number-{n}-in-the-record"));
            values.push(format!("n0t-a-number-{n}-in-the-record"));
            assert_eq!(submit(&running.address, "joe", None, &wrong).await.status, 400);
        }
        let id = 1;
        let _ = get(&running.address, &format!("/template/{fqn}/{id}.csv"), "joe").await;
        let _ = get(&running.address, &format!("/rehash/template/{fqn}/{id}"), "joe").await;
    }
    running.stop().await;
    let logs = support::logs();
    let of_requests: Vec<&String> = logs.iter().filter(|l| l.contains(" -> ")).collect();
    assert!(of_requests.iter().any(|l| l.contains("POST /statements -> 200 in ")) && of_requests.iter().any(|l| l.contains("POST /statements -> 400 in ")), "{of_requests:#?}");
    assert!(of_requests.iter().any(|l| l.contains("GET /template/") && l.contains(".csv -> 200")), "the template and the identifier of what was read are logged");
    assert!(values.len() > 3 * n as usize);
    // The store and the server say nothing of a record at any level. The library that speaks to PostgreSQL writes the parameters
    // of a statement at the level of debugging: the program logs from the level of information, where no one writes a value.
    let ours = |line: &str| line.split(' ').nth(1).is_some_and(|target| target.starts_with("provstore"));
    let kept: Vec<&String> = logs.iter().filter(|l| ours(l) || !(l.starts_with("DEBUG ") || l.starts_with("TRACE "))).collect();
    assert!(logs.iter().any(|l| ours(l) && l.starts_with("WARN ")), "the store warns of a key used again with other values");
    for value in &values {
        if let Some(line) = kept.iter().find(|l| l.contains(value.as_str())) {
            panic!("a value of a record is in the log: {value}\n{line}");
        }
    }
    eprintln!("[provstore-server tests] {} lines logged for {} requests; none of {} values of the records in them", logs.len(), of_requests.len(), values.len());
}

/// The program itself: its configuration from a file and the environment, its health, and its end at a signal.
#[test]
fn the_program_starts_from_its_configuration_and_stops_at_a_signal() {
    support::run(the_program_starts_from_its_configuration_and_stops_at_a_signal_);
}

async fn the_program_starts_from_its_configuration_and_stops_at_a_signal_() {
    let Some(generated) = common::library("plead") else { return };
    let descriptor = std::path::PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("plead.catalogue.json");
    std::fs::write(&descriptor, &generated.descriptor).unwrap();
    let Some((_, _)) = common::installed("program", Some(generated)) else { return };
    let cluster = common::cluster().unwrap();
    let port = std::net::TcpListener::bind("127.0.0.1:0").unwrap().local_addr().unwrap().port();
    let file = std::path::PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("server.json");
    std::fs::write(&file, json!({"database": "host=127.0.0.1 port=1 user=nobody dbname=nothing", "descriptor": descriptor, "listen": format!("127.0.0.1:{port}")}).to_string()).unwrap();
    let program = &program!();

    // nothing said of who asks: what is missing is said, before the database is looked for, and nothing is served
    let unsaid = std::process::Command::new(program).arg(&file).output().unwrap();
    let said = String::from_utf8_lossy(&unsaid.stderr).into_owned();
    assert!(unsaid.status.code() == Some(2) && said.contains("bearer_issuer, signin_client, public_url") && said.contains("\"open\""), "{said}");

    // a configuration that is wrong: said, and the program ends
    let wrong = std::process::Command::new(program).arg(&file).env("PROVSTORE_ACCESS", "open").env("PROVSTORE_DESCRIPTOR", "/nowhere/catalogue.json").output().unwrap();
    assert_eq!(wrong.status.code(), Some(2));
    assert!(String::from_utf8_lossy(&wrong.stderr).contains("/nowhere/catalogue.json"));

    // the database of the file replaced by the environment's
    let child = std::process::Command::new(program).arg(&file).env("PROVSTORE_ACCESS", "open").env("PROVSTORE_DATABASE", cluster.connection("program")).stderr(std::process::Stdio::piped()).spawn().unwrap();
    let address = format!("127.0.0.1:{port}");
    let mut health = None;
    for _ in 0..100 {
        if tokio::net::TcpStream::connect(&address).await.is_ok() {
            health = Some(call(&address, "GET", "/health", &[], "").await);
            break;
        }
        tokio::time::sleep(std::time::Duration::from_millis(100)).await;
    }
    let health = health.expect("the program listens");
    assert_eq!((health.status, health.json()["status"].as_str()), (200, Some("ok")));
    unsafe {
        libc::kill(child.id() as i32, libc::SIGTERM);
    }
    let status = tokio::task::spawn_blocking(move || child.wait_with_output()).await.unwrap().unwrap();
    assert!(status.status.success(), "{:?}", status.status);
    let said = String::from_utf8_lossy(&status.stderr).into_owned();
    assert!(said.contains("WARN nobody is asked who they are") && !said.contains("beyond the loopback") && said.contains("GET /health -> 200") && said.contains("stopped"), "{said}");
}

#[test]
fn every_address_described_is_answered() {
    support::run(every_address_described_is_answered_);
}

async fn every_address_described_is_answered_() {
    let Some((config, catalogue)) = common::installed("described", common::library("plead")) else { return };
    let queries = std::path::PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("queries-described");
    std::fs::create_dir_all(&queries).unwrap();
    std::fs::write(queries.join("counted.sql"), "SELECT count(*) AS n FROM record_index").unwrap();
    let mut running = support::start(config.queries([queries]), &catalogue, Config { path_prefix: "/x/provapi".into(), ..support::config() }).await;
    let address = running.address.clone();
    let said = call(&address, "GET", "/x/provapi/openapi.json", &[], "").await;
    assert_eq!((said.status, said.header("Content-Type")), (200, Some("application/json")));
    let description = said.json();
    assert_eq!((description["openapi"].as_str(), description["servers"][0]["url"].as_str()), (Some("3.0.3"), Some("/x/provapi")));
    assert!(description.get("security").is_none(), "no token is asked by this server");
    assert!(description["paths"].get("/explanation/template/{template}/{id}").is_none(), "nothing is explained by this server");
    assert_eq!(description["paths"].get("/template/{template}/{id}.provn").is_some(), cfg!(feature = "linked"));
    // what is referred to is there
    for reference in said.body.split("\"$ref\":\"#").skip(1).map(|rest| rest.split('"').next().unwrap()) {
        assert!(description.pointer(reference).is_some(), "{reference}");
    }
    let (template, simple) = catalogue.templates.iter().find_map(|(fqn, t)| if let Template::Simple(s) = t { Some((fqn.clone(), s)) } else { None }).unwrap();
    let node = json!({"template": template, "id": 1, "property": simple.variables[simple.nodes[0] - 1].name});
    let mut asked = 0;
    for (path, operations) in description["paths"].as_object().unwrap() {
        for (method, _) in operations.as_object().unwrap() {
            let relation = if path.starts_with("/template/") { &simple.name } else { &catalogue.search[0] };
            let target = path.replace("{template}", &template).replace("{relation}", relation).replace("{name}", "counted").replace("{variable}", node["property"].as_str().unwrap()).replace("{id}", "1").replace("{count}", "1");
            assert!(!target.contains('{'), "{target}");
            let body = match path.as_str() {
                "/statements" => bean(&template, simple, 1, false),
                "/templates/records" => json!({"base_relation": relation}),
                p if p.starts_with("/templates.") => json!({"key": [{"isA": template, "ID": 1}]}),
                "/traversal/slice" => json!({"from": node, "to": node}),
                p if p.starts_with("/traversal/") => json!({"from": node}),
                _ => json!({}),
            };
            let headers = if path == "/statements" { vec![("Content-Type", TEMPLATE_JSON), ("Accept", TEMPLATE_JSON)] } else { vec![] };
            let answer = call(&address, &method.to_uppercase(), &format!("/x/provapi{target}"), &headers, if method == "post" { body.to_string() } else { String::new() }.as_str()).await;
            // (a record that is not there yet is 404 at /record and 400 at /rehash, each with its reason)
            assert!(answer.status == 200 || (["/record/{template}/{id}", "/rehash/template/{template}/{id}"].contains(&path.as_str()) && answer.body.contains("not found") && answer.body.starts_with('{')), "{method} {target}: {} {}", answer.status, answer.body);
            asked += 1;
        }
    }
    assert!(asked >= 14, "{asked}");
    running.stop().await;
}
