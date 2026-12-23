//! The Rust store against the store of the Java service: the same submissions to both, each on its own empty database, and then
//! equal answers and equal tables; and the two on one database, each reading what the other wrote.
//!
//! The Java store is run by `StoreConformanceDriver`, a test class of `modules-services2/service-templates-core`: the parts of the
//! service's store, assembled as the service assembles them, without the web service. These tests need that module built by Maven
//! (its test classes, and the file of their classpath), a `java`, and PostgreSQL; without one of them they say so and pass.

mod common;

use provstore::descriptor::{Catalogue, Simple, Template, Variable};
use provstore::{Error, Store, Submission};
use serde_json::{json, Map, Value as Json};
use std::path::PathBuf;
use std::process::Command;

const LIBRARY: &str = "org.openprovenance.prov.template.library.";

/// Runs a script of steps through the Java store, on a database of the cluster. None if Java or the driver's classes are missing.
fn java(database: &str, catalogue: &str, steps: &Json) -> Option<Vec<Json>> {
    let module = common::repository().join("modules-services2/service-templates-core/target");
    let (classpath, classes, test_classes) = (module.join("test.classpath"), module.join("classes"), module.join("test-classes"));
    let driver = test_classes.join("org/openprovenance/prov/service/core/StoreConformanceDriver.class");
    let Ok(dependencies) = std::fs::read_to_string(&classpath) else {
        eprintln!("[provstore tests] no {}: build modules-services2/service-templates-core with Maven first (mvn test-compile); the Java store is not compared", classpath.display());
        return None;
    };
    if !driver.is_file() {
        eprintln!("[provstore tests] no {}: build the tests of modules-services2/service-templates-core first; the Java store is not compared", driver.display());
        return None;
    }
    let java = std::env::var_os("JAVA_HOME").map(|home| PathBuf::from(home).join("bin/java")).filter(|j| j.is_file()).unwrap_or_else(|| "java".into());
    if !Command::new(&java).arg("-version").output().map(|o| o.status.success()).unwrap_or(false) {
        eprintln!("[provstore tests] no java (JAVA_HOME, PATH): the Java store is not compared");
        return None;
    }
    let cluster = common::cluster()?;
    let directory = PathBuf::from(env!("CARGO_TARGET_TMPDIR"));
    let (script, answers) = (directory.join(format!("{database}.steps.json")), directory.join(format!("{database}.answers.json")));
    std::fs::write(&script, steps.to_string()).unwrap();
    let _ = std::fs::remove_file(&answers);
    let output = Command::new(&java)
        .arg("-cp")
        .arg(format!("{}:{}:{}", test_classes.display(), classes.display(), dependencies.trim()))
        .arg("org.openprovenance.prov.service.core.StoreConformanceDriver")
        .arg(format!("jdbc:postgresql://127.0.0.1:{}/{database}?sslmode=disable", cluster.port))
        .arg(common::USER)
        .arg(format!("{LIBRARY}{catalogue}"))
        .arg(&script)
        .arg(&answers)
        .output()
        .expect("java runs");
    let read = std::fs::read_to_string(&answers).unwrap_or_else(|_| {
        let (out, err) = (String::from_utf8_lossy(&output.stdout), String::from_utf8_lossy(&output.stderr));
        panic!("the Java store gave no answers ({}):\n{}\n{}", output.status, &out[out.len().saturating_sub(3000)..], &err[err.len().saturating_sub(6000)..])
    });
    Some(serde_json::from_str(&read).unwrap())
}

/// Runs the same script through the Rust store, and answers in the same form.
async fn rust(store: &Store, steps: &Json) -> Vec<Json> {
    let mut answers = Vec::new();
    for step in steps.as_array().unwrap() {
        let principal = step["principal"].as_str().unwrap();
        let answer = match step["op"].as_str().unwrap() {
            "submit" => {
                let mut submission = Submission::by(principal);
                if let Some(key) = step["key"].as_str() {
                    submission = submission.key(key);
                }
                // a request is refused whole when one of its records names no template; otherwise each record is a transaction
                let (mut ok, mut hashes, mut error) = (Vec::new(), Vec::new(), None);
                for bean in step["body"].as_array().unwrap() {
                    match store.record_json(bean, &submission).await {
                        Ok(recorded) => {
                            hashes.push(json!({"SHA3-512": recorded.hash}));
                            ok.push(recorded.outputs);
                        }
                        Err(e) => {
                            error = Some(e);
                            break;
                        }
                    }
                }
                match error {
                    None => json!({"ok": ok, "hashes": hashes}),
                    Some(Error::Invalid(message)) => json!({"error": "IllegalArgumentException", "message": message}),
                    Some(e) => json!({"error": match e { Error::UnknownTemplate(_) => "UnknownTemplateException", Error::ReshapedResend(_) => "ReshapedResendException", _ => "other" }, "message": e.to_string(), "status": e.http_status()}),
                }
            }
            "hash" => match store.audit(step["template"].as_str().unwrap(), step["id"].as_i64().unwrap() as i32).await.unwrap() {
                Some(audit) => json!({"hash": audit.computed, "kept": audit.kept}),
                None => json!({"hash": null}),
            },
            other => panic!("{other}"),
        };
        answers.push(answer);
    }
    answers
}

/// A value for a variable of a bean; `n` makes it differ from one record to the next.
fn sample(v: &Variable, n: i64) -> Json {
    const TEXTS: [&str; 6] = ["plain", "with, a comma", "with \"quotes\" and 'apostrophes'", "caf\u{e9} \u{65e5}\u{672c}", "two\nlines", "back\\slash; DROP TABLE x; --"];
    const DOUBLES: [f64; 6] = [0.1, 1.0e-7, 123456789.125, -2.5, 1.0e21, 0.30000000000000004];
    const TIMES: [&str; 5] = ["2024-03-01T10:20:30Z", "2024-03-01T10:20:30.5+01:00", "1999-12-31T23:59:59.999999Z", "2024-02-29T00:00:00-08:00", "2031-07-04T12:00:00.120Z"];
    match (v.java_type.as_str(), v.conversion.as_deref()) {
        ("Integer", _) | ("Long", _) => json!(100 + n),
        ("Double", _) | ("Float", _) => json!(DOUBLES[n as usize % DOUBLES.len()]),
        ("Boolean", _) => json!(n % 2 == 0),
        (_, Some("timestamptz")) => json!(TIMES[n as usize % TIMES.len()]),
        _ => json!(format!("{} {n} {}", v.name, TEXTS[n as usize % TEXTS.len()])),
    }
}

/// The variables of a template that are texts and ends of relations: identifiers, whose values must read as integers.
fn text_ends(simple: &Simple) -> Vec<&str> {
    let mut ends = Vec::new();
    for labels in simple.relations.values() {
        for positions in labels.values() {
            for &p in positions.iter().filter(|&&p| p > 0) {
                let v = &simple.variables[p as usize - 1];
                if v.java_type == "String" {
                    ends.push(v.name.as_str());
                }
            }
        }
    }
    ends
}

/// A bean of a simple template. With `sparse`, every third input is left out, where it may be.
fn bean(template: &str, simple: &Simple, n: i64, sparse: bool) -> Json {
    let text_ends = text_ends(simple);
    let mut bean = Map::new();
    bean.insert("isA".into(), json!(template));
    for (k, v) in simple.variables.iter().filter(|v| v.input).enumerate() {
        if text_ends.contains(&v.name.as_str()) {
            bean.insert(v.name.clone(), json!((200 + n + k as i64).to_string()));
            continue;
        }
        if sparse && k % 3 == 1 && !v.compulsory && v.conversion.as_deref() != Some("nonNullableTEXT") {
            continue;
        }
        bean.insert(v.name.clone(), sample(v, n + k as i64));
    }
    Json::Object(bean)
}

/// The script of a catalogue: every template, full and sparse, with and without a key; the keys again; composites, their keys again,
/// with the same number of elements and with another; a request of several records; a template that the catalogue does not have.
fn script(catalogue: &Catalogue, prefix: &str) -> Json {
    let mut steps = Vec::new();
    let mut n = 0;
    let mut submit = |principal: &str, key: Option<String>, body: Vec<Json>| steps.push(json!({"op": "submit", "principal": principal, "key": key, "body": body}));
    for (fqn, template) in &catalogue.templates {
        match template {
            Template::Simple(simple) => {
                n += 10;
                submit("joe", None, vec![bean(fqn, simple, n, false)]);
                submit("ann", None, vec![bean(fqn, simple, n + 1, true)]);
                submit("joe", Some(format!("{prefix}-{fqn}")), vec![bean(fqn, simple, n + 2, false)]);
                // the key again, with the same values and with others: the first answer
                submit("joe", Some(format!("{prefix}-{fqn}")), vec![bean(fqn, simple, n + 2, false)]);
                submit("joe", Some(format!("{prefix}-{fqn}")), vec![bean(fqn, simple, n + 3, true)]);
                // several records in a request
                submit("ann", None, vec![bean(fqn, simple, n + 4, false), bean(fqn, simple, n + 5, true)]);
                // a record without a value that it must have
                if let Some(v) = simple.variables.iter().find(|v| v.compulsory && v.input) {
                    let mut without = bean(fqn, simple, n + 6, false);
                    without.as_object_mut().unwrap().remove(&v.name);
                    submit("joe", None, vec![without]);
                }
                // an identifier that is a text and does not read as an integer, where a relation needs one; and one that is not given
                if let Some(end) = text_ends(simple).first() {
                    let mut wrong = bean(fqn, simple, n + 7, false);
                    wrong[*end] = json!("not a number");
                    submit("joe", None, vec![wrong.clone()]);
                    wrong.as_object_mut().unwrap().remove(*end);
                    if !simple.variables.iter().any(|v| v.name == *end && v.compulsory) {
                        submit("joe", None, vec![wrong]);
                    }
                }
            }
            Template::Composite(composite) => {
                let element = catalogue.elements_of(composite);
                let elements = |n: i64, count: i64| -> Json {
                    let elements: Vec<Json> = (0..count)
                        .map(|k| {
                            let mut e = bean(&composite.consists_of, element, n + k, k % 2 == 1);
                            for shared in &composite.sharing {
                                e[shared] = json!(-1 - (k % 2));
                            }
                            e
                        })
                        .collect();
                    json!({"isA": fqn, "__elements": elements})
                };
                n += 10;
                submit("joe", None, vec![elements(n, 4)]);
                submit("ann", None, vec![elements(n, 1)]);
                submit("joe", Some(format!("{prefix}-{fqn}")), vec![elements(n + 4, 3)]);
                submit("joe", Some(format!("{prefix}-{fqn}")), vec![elements(n + 4, 3)]);
                submit("joe", Some(format!("{prefix}-{fqn}")), vec![elements(n + 4, 2)]);
                // an element without a token for a variable that the elements share
                if let Some(shared) = composite.sharing.first() {
                    let mut without = elements(n + 8, 2);
                    without["__elements"][1].as_object_mut().unwrap().remove(shared);
                    submit("joe", None, vec![without]);
                }
            }
        }
    }
    submit("joe", None, vec![json!({"isA": "org.example.Nothing", "x": 1})]);
    json!(steps)
}

/// The rows of every table that a store's own installation makes, as JSON: without the time at which a row was made, and, for the
/// tables of relations, without the row's own identifier and in an order that does not depend on it (the Java store writes the
/// relations of a record in the order of a hash table).
async fn tables(database: &str, of: &[String]) -> Vec<(String, Vec<String>)> {
    let client = common::client(database).await;
    let mut all = Vec::new();
    for table in of {
        // (the two tables of traversal have no identifier either: ordered by their rows)
        let relation = table.starts_with("__prov_") || table == "backward_dispatch" || table == "predecessor_table";
        let sql = format!(
            "SELECT (to_jsonb(t) - 'created_at' - 'signature'{})::text FROM \"{table}\" t ORDER BY {}",
            if relation { " - 'id'" } else { "" },
            if relation { "1" } else { "t.id" }
        );
        all.push((table.clone(), client.query(&sql, &[]).await.unwrap_or_else(|e| panic!("{table}: {e}")).iter().map(|r| r.get(0)).collect()));
    }
    all
}

async fn table_names(database: &str) -> Vec<String> {
    common::client(database).await.query("SELECT tablename::text FROM pg_tables WHERE schemaname = 'public' ORDER BY 1", &[]).await.unwrap().iter().map(|r| r.get(0)).collect()
}

/// What the two stores are known to answer differently, removed before the comparison; each is in the design (§10.1).
fn comparable(mut answer: Json) -> Json {
    if let Some(o) = answer.as_object_mut() {
        // An identifier that is a text, and not of digits, at an end of a relation: the Java store writes it as it is into its
        // statement, which PostgreSQL refuses; the Rust store refuses the record in words. Refused by both.
        let java = o.get("cause").and_then(Json::as_str).is_some_and(|c| c.starts_with("PSQLException: ERROR:")) && o["message"].as_str().is_some_and(|m| m.contains("INSERT INTO\n  __PROV_"));
        let rust = o.get("message").and_then(Json::as_str).is_some_and(|m| m.contains("is an end of a relation"));
        if java || rust {
            return json!({"error": "an end of a relation that is not an integer"});
        }
        if o.contains_key("error") {
            // the same refusal; a record without a value that it must have is refused in the same words, the others in each store's own
            let kind = o["error"].clone();
            return if kind == "IllegalArgumentException" { json!({"error": kind, "message": o["message"]}) } else { json!({"error": kind}) };
        }
    }
    answer
}

#[tokio::test(flavor = "multi_thread")]
async fn the_same_submissions_make_equal_answers_and_equal_tables() {
    for name in ["plead", "ptm", "datatypes"] {
        let (rust_db, java_db) = (format!("rust_{name}"), format!("java_{name}"));
        let Some((config, catalogue)) = common::installed(&rust_db, common::library(name)) else { return };
        let Some((_, _)) = common::installed(&java_db, common::library(name)) else { return };
        let own = table_names(&rust_db).await;
        let steps = script(&catalogue, "k");
        let Some(by_java) = java(&java_db, name, &steps) else { return };
        let store = Store::connect(config, catalogue.clone()).await.unwrap();
        let by_rust = rust(&store, &steps).await;

        assert_eq!(by_java.len(), by_rust.len());
        let mut recorded = 0;
        for (k, (j, r)) in by_java.iter().zip(&by_rust).enumerate() {
            assert_eq!(comparable(j.clone()), comparable(r.clone()), "{name}, step {k}: {}\n the Java store: {j}\n the Rust store: {r}", steps[k]);
            recorded += j.get("ok").map_or(0, |ok| ok.as_array().unwrap().len());
        }
        assert!(recorded >= 5 * catalogue.templates.len(), "{name}: {recorded} records");
        let (java_tables, rust_tables) = (tables(&java_db, &own).await, tables(&rust_db, &own).await);
        for ((table, j), (_, r)) in java_tables.iter().zip(&rust_tables) {
            let only = |a: &[String], b: &[String]| a.iter().filter(|x| !b.contains(x)).take(4).cloned().collect::<Vec<_>>();
            assert_eq!(j.len(), r.len(), "{name}: the table {table}; only in the Java store: {:#?}; only in the Rust store: {:#?}", only(j, r), only(r, j));
            for (a, b) in j.iter().zip(r) {
                assert_eq!(a, b, "{name}: a row of {table}");
            }
        }
        let rows: usize = rust_tables.iter().map(|(_, rows)| rows.len()).sum();
        eprintln!("[provstore tests] {name}: {} steps, {recorded} records, {rows} rows in {} tables: equal in the two stores", by_java.len(), own.len());
    }
}

/// The records that a run made: the template, the identifier and the principal of each, the elements of a composite included.
fn records(steps: &Json, answers: &[Json]) -> Vec<(String, i64, String)> {
    let mut all = Vec::new();
    for (step, answer) in steps.as_array().unwrap().iter().zip(answers) {
        let principal = step["principal"].as_str().unwrap();
        for made in answer.get("ok").and_then(Json::as_array).into_iter().flatten() {
            all.push((made["isA"].as_str().unwrap().to_string(), made["ID"].as_i64().unwrap(), principal.to_string()));
            for element in made.get("__elements").and_then(Json::as_array).into_iter().flatten() {
                all.push((element["isA"].as_str().unwrap().to_string(), element["ID"].as_i64().unwrap(), principal.to_string()));
            }
        }
    }
    all.sort();
    all.dedup();
    all
}

/// The first submission of each key of a script: what a client that had no answer sends again.
fn resends(steps: &Json) -> Json {
    let mut seen = std::collections::HashSet::new();
    json!(steps.as_array().unwrap().iter().filter(|s| s["key"].as_str().is_some_and(|k| seen.insert(k.to_string()))).cloned().collect::<Vec<_>>())
}

async fn rows(database: &str) -> i64 {
    let client = common::client(database).await;
    let mut total = 0;
    for table in table_names(database).await {
        total += common::count(&client, &format!("\"{table}\"")).await;
    }
    total
}

#[tokio::test(flavor = "multi_thread")]
async fn on_one_database_each_store_reads_what_the_other_wrote() {
    for name in ["plead", "ptm", "datatypes"] {
        let database = format!("shared_{name}");
        let Some((config, catalogue)) = common::installed(&database, common::library(name)) else { return };
        // the Java store first: it installs what the service installs when it starts, over what the Rust store installed
        let java_steps = script(&catalogue, "java");
        let Some(java_first) = java(&database, name, &java_steps) else { return };
        // the Rust store opens the database after that, and records its own
        let store = Store::connect(config, catalogue.clone()).await.unwrap();
        let rust_steps = script(&catalogue, "rust");
        let rust_first = rust(&store, &rust_steps).await;
        let (java_records, rust_records) = (records(&java_steps, &java_first), records(&rust_steps, &rust_first));
        assert!(java_records.len() >= 5 * catalogue.templates.len() && rust_records.len() == java_records.len(), "{name}: {} and {}", java_records.len(), rust_records.len());
        assert!(java_records.iter().all(|r| !rust_records.contains(r)), "the two stores made records of their own");

        // Each store is sent the other's keyed submissions again, and its own: nothing is recorded, and the two answer the same.
        let before = rows(&database).await;
        let mut again = resends(&java_steps).as_array().unwrap().clone();
        again.extend(resends(&rust_steps).as_array().unwrap().iter().cloned());
        let mut script_for_java = again.clone();
        // and the Java store computes the hash of each record that the Rust store made, from the tables
        for (template, id, principal) in &rust_records {
            script_for_java.push(json!({"op": "hash", "template": template, "id": id, "principal": principal}));
        }
        let by_java = java(&database, name, &json!(script_for_java)).unwrap();
        let by_rust = rust(&store, &json!(again)).await;
        assert_eq!(before, rows(&database).await, "{name}: a key used again records nothing, whichever store had it first");
        for (k, step) in again.iter().enumerate() {
            assert!(by_java[k].get("ok").is_some(), "{name}: the Java store on {step}: {}", by_java[k]);
            assert_eq!(comparable(by_java[k].clone()), comparable(by_rust[k].clone()), "{name}: the key {} sent again", step["key"]);
            // and that answer is the one the key had the first time: its identifiers
            let first = if k < again.len() / 2 { &java_first } else { &rust_first };
            let steps = if k < again.len() / 2 { &java_steps } else { &rust_steps };
            let at = steps.as_array().unwrap().iter().position(|s| s["key"] == step["key"]).unwrap();
            assert_eq!(first[at]["ok"][0]["ID"], by_rust[k]["ok"][0]["ID"], "{name}: {}", step["key"]);
            assert_eq!(first[at]["hashes"], by_rust[k]["hashes"], "{name}: {}", step["key"]);
        }

        // The hashes: the Rust store finds every record of the Java store intact, and the Java store computes, for every record of
        // the Rust store, the hash that the Rust store kept.
        for (template, id, _) in &java_records {
            let audit = store.audit(template, *id as i32).await.unwrap().unwrap_or_else(|| panic!("{name}: {template} {id} is not read"));
            assert!(audit.intact(), "{name}: {template} {id}, made by the Java store: {audit:?}");
        }
        for (k, (template, id, _)) in rust_records.iter().enumerate() {
            let audit = store.audit(template, *id as i32).await.unwrap().unwrap();
            assert!(audit.intact());
            assert_eq!(by_java[again.len() + k]["hash"], json!(audit.kept), "{name}: {template} {id}, made by the Rust store: {}", by_java[again.len() + k]);
        }
        eprintln!("[provstore tests] {name}, one database: {} records by the Java store and {} by the Rust store, {} keys sent again to each; every hash verified by the other store", java_records.len(), rust_records.len(), again.len());
    }
}

/// The questions of the reading endpoints, about some records, for a principal.
fn questions(catalogue: &Catalogue, about: &[(String, i64, String)], principal: &str) -> Vec<Json> {
    let mut steps = Vec::new();
    for (template, id, _) in about {
        steps.push(json!({"op": "csv", "template": template, "id": id, "principal": principal}));
        steps.push(json!({"op": "stored_hash", "template": template, "id": id, "principal": principal}));
        steps.push(json!({"op": "rehash", "template": template, "id": id, "principal": principal}));
    }
    for template in catalogue.templates.values() {
        if let Template::Simple(simple) = template {
            for count in [0, 3] {
                steps.push(json!({"op": "last", "relation": simple.name, "count": count, "principal": principal}));
                steps.push(json!({"op": "records", "relation": simple.name, "count": count, "principal": principal}));
            }
        }
    }
    for relation in &catalogue.search {
        for composite in [false, true] {
            steps.push(json!({"op": "search", "base_relation": relation, "from_date": null, "to_date": null, "limit": 1000, "composite": composite, "principal": principal}));
        }
        steps.push(json!({"op": "search", "base_relation": relation, "from_date": "2000-01-01T00:00:00Z", "to_date": "2100-01-01T00:00:00+01:00", "limit": 5, "composite": true, "principal": principal}));
        steps.push(json!({"op": "search", "base_relation": relation, "from_date": "2100-01-01T00:00:00Z", "to_date": null, "limit": 5, "composite": false, "principal": principal}));
        for id in [1, 2, 7, 40, 100_000] {
            steps.push(json!({"op": "live", "relation": relation, "id": id, "limit": 30, "principal": principal}));
        }
    }
    steps
}

/// The same questions to the Rust store, answered in the form of the Java driver's answers.
async fn ask(store: &Store, steps: &[Json]) -> Vec<Json> {
    let mut answers = Vec::new();
    for step in steps {
        let principal = step["principal"].as_str().unwrap();
        let text = |field: &str| step[field].as_str().unwrap();
        let number = |field: &str| step[field].as_i64().unwrap();
        answers.push(match text("op") {
            "csv" => json!({"lines": store.get(text("template"), number("id") as i32, principal).await.unwrap().map_or(Vec::new(), |r| r.records.into_iter().map(|r| r.line).collect())}),
            "stored_hash" => match store.hash(text("template"), number("id") as i32, principal).await.unwrap() {
                Some(hash) => json!({"hash": {"SHA3-512": hash}}),
                None => json!({"hash": {}}),
            },
            // the Java service rehashes a record that it reads as one line: a simple record, or a composite of one element
            "rehash" => match store.get(text("template"), number("id") as i32, principal).await.unwrap() {
                Some(read) if read.records.len() == 1 => {
                    let verification = store.verify(text("template"), number("id") as i32, principal).await.unwrap().unwrap();
                    let mut rehash = json!({"SHA3-512": verification.computed, "csv": verification.csv});
                    if verification.kept.is_some() {
                        rehash["SHA3-512.check"] = json!(verification.intact().to_string());
                    }
                    json!({"rehash": rehash})
                }
                other => json!({"not_found": other.map_or(0, |r| r.records.len())}),
            },
            "last" => json!({"ids": store.recent(text("relation"), number("count"), principal).await.unwrap()}),
            "records" => json!({"rows": store.recent_records(text("relation"), number("count"), principal).await.unwrap().iter().map(|r| r.row()).collect::<Vec<_>>()}),
            "search" => {
                let search = provstore::Search {
                    base_relation: text("base_relation").into(),
                    from_date: step["from_date"].as_str().map(String::from),
                    to_date: step["to_date"].as_str().map(String::from),
                    limit: step["limit"].as_i64(),
                };
                json!({"entries": store.search(&search, principal, step["composite"].as_bool().unwrap()).await.unwrap()})
            }
            "live" => json!({"entries": store.mentioning(text("relation"), number("id") as i32, step["limit"].as_i64(), principal).await.unwrap()}),
            "readers" => json!({"readers": step["readers"]}),
            other => panic!("{other}"),
        });
    }
    answers
}

/// The entries of the records that mention a node come in no stated order: sorted, to be compared.
fn in_order(mut answer: Json, op: &str) -> Json {
    if op == "live" {
        if let Some(entries) = answer.get_mut("entries").and_then(Json::as_array_mut) {
            entries.sort_by_key(|e| e.to_string());
        }
    }
    answer
}

#[tokio::test(flavor = "multi_thread")]
async fn the_same_questions_have_equal_answers_for_each_principal() {
    for name in ["plead", "ptm", "datatypes"] {
        let database = format!("questions_{name}");
        let Some((config, catalogue)) = common::installed(&database, common::library(name)) else { return };
        // records of joe and of ann, made by the Java store and by the Rust store
        let (java_steps, rust_steps) = (script(&catalogue, "java"), script(&catalogue, "rust"));
        let Some(java_first) = java(&database, name, &java_steps) else { return };
        let store = Store::connect(config.readers(["rita"]), catalogue.clone()).await.unwrap();
        let rust_first = rust(&store, &rust_steps).await;
        let mut made = records(&java_steps, &java_first);
        made.extend(records(&rust_steps, &rust_first));

        // Grants to bob, of records of joe: a simple record; a composite, without its elements; a composite with its elements.
        let client = common::client(&database).await;
        let table_of = |fqn: &str| catalogue.templates[fqn].name().to_string();
        let grant = |fqn: String, id: i64| {
            let (client, table) = (&client, table_of(&fqn));
            async move {
                let granted = client.execute("INSERT INTO access_control(record, authorized) SELECT id, 'bob' FROM record_index WHERE table_name = $1 AND key = $2", &[&table, &(id as i32)]).await.unwrap();
                assert!(granted >= 1, "{fqn} {id}");
            }
        };
        let templates = &catalogue.templates;
        let of_joe = |composite: bool| -> Vec<(String, i64, String)> {
            made.iter().filter(|(fqn, _, p)| p == "joe" && matches!(templates[fqn], Template::Composite(_)) == composite).cloned().collect()
        };
        let simple = of_joe(false).remove(0);
        grant(simple.0.clone(), simple.1).await;
        let composites = of_joe(true);
        let mut granted = 1;
        if let Some((fqn, id, _)) = composites.first() {
            grant(fqn.clone(), *id).await;
            granted += 1;
        }
        if let Some((fqn, id, _)) = composites.get(1) {
            grant(fqn.clone(), *id).await;
            let Template::Composite(c) = &catalogue.templates[fqn] else { unreachable!() };
            let elements = client.query(&format!("SELECT simple FROM {} WHERE composite = $1", c.linker), &[&(*id as i32)]).await.unwrap();
            for element in &elements {
                grant(c.consists_of.clone(), element.get::<_, i32>(0) as i64).await;
            }
            granted += 1 + elements.len();
        }

        // The questions: for the two who made records, for the one with grants, for the reader, and for a stranger.
        let mut steps = vec![json!({"op": "readers", "readers": ["rita"], "principal": "rita"})];
        for principal in ["joe", "ann", "bob", "rita", "zoe"] {
            steps.extend(questions(&catalogue, &made, principal));
        }
        let by_java = java(&database, name, &json!(steps)).unwrap();
        let by_rust = ask(&store, &steps).await;
        let mut answered: std::collections::BTreeMap<&str, (usize, usize)> = Default::default();
        for ((step, j), r) in steps.iter().zip(&by_java).zip(&by_rust) {
            let op = step["op"].as_str().unwrap();
            assert_eq!(in_order(j.clone(), op), in_order(r.clone(), op), "{name}: {step}\n the Java store: {j}\n the Rust store: {r}");
            let count = answered.entry(step["principal"].as_str().unwrap()).or_default();
            count.0 += 1;
            // an answer with something in it: a line, an identifier, an entry, a hash
            count.1 += usize::from(j.to_string().len() > 30);
        }
        // each kind of principal was answered something, the stranger nothing, and the reader more than anyone
        assert_eq!(answered["zoe"].1, 0, "{name}");
        assert!(answered["joe"].1 > 0 && answered["ann"].1 > 0 && answered["bob"].1 >= granted.min(3) && answered["rita"].1 > answered["bob"].1, "{name}: {answered:?}");
        eprintln!("[provstore tests] {name}: {} questions about {} records, equal answers from the two stores; questions and those answered with something, by principal: {answered:?}", steps.len() - 1, made.len());

        // A record changed behind the stores: both say so.
        let Template::Simple(changed) = &catalogue.templates[&simple.0] else { unreachable!() };
        let column = changed.variables.iter().find(|v| v.input && v.stored && v.java_type == "Integer").map(|v| v.sql.to_lowercase()).unwrap();
        client.execute(&format!("UPDATE {} SET {column} = coalesce({column}, 0) + 1 WHERE id = $1", changed.name), &[&(simple.1 as i32)]).await.unwrap();
        let rehash = [json!({"op": "rehash", "template": simple.0, "id": simple.1, "principal": "joe"})];
        let (j, r) = (java(&database, name, &json!(rehash)).unwrap(), ask(&store, &rehash).await);
        assert_eq!(j, r);
        assert_eq!(r[0]["rehash"]["SHA3-512.check"], "false", "{name}: {}", r[0]);
        let verification = store.verify(&simple.0, simple.1 as i32, "joe").await.unwrap().unwrap();
        assert!(!verification.intact() && verification.kept.is_some());
        assert!(!store.audit(&simple.0, simple.1 as i32).await.unwrap().unwrap().intact());
    }
}

/// Named queries: the body of the answer, character for character.
#[tokio::test(flavor = "multi_thread")]
async fn a_named_query_has_the_same_answer_character_for_character() {
    let database = "named_plead";
    let Some((config, catalogue)) = common::installed(database, common::library("plead")) else { return };
    let steps = script(&catalogue, "java");
    if java(database, "plead", &steps).is_none() {
        return;
    }
    let store = Store::connect(config, catalogue).await.unwrap();
    let files = common::repository().join("modules-tools/prov-template-archetype/src/main/resources/archetype-resources/__rootArtifactId__-docker/src/test/pages/queries");
    let file = |name: &str| std::fs::read_to_string(files.join(name)).unwrap();
    let queries: Vec<(String, Json)> = vec![
        // every type that the two stores answer
        ("select 1::int2 a, 2::int4 b, 3::int8 c, 1.5::float4 d, 2.5e10::float8 e, true f, 'x'::text g, 'y'::varchar h, 'z'::char(3) i, null j, 'n'::name k".into(), json!({})),
        ("select 12.50::numeric a, 0.00000001::numeric b, 123456789012345678901234567890.123::numeric c, 1000::numeric d, -0.5::numeric e, 'NaN'::numeric f, 0::numeric g, 0.000::numeric(10,3) h, 1e20::numeric i, 0.00000000::numeric j, -12345.678900::numeric k, 0.0001::numeric l, 10000.0001::numeric m, 0.000000123456789::numeric n".into(), json!({})),
        ("select timestamptz '2024-03-01 10:20:30.123456+00' a, timestamptz '1969-12-31 23:59:59.9995+00' b, timestamptz '2024-03-01 10:20:30+05' c".into(), json!({})),
        ("select time '10:20:30' a, time '23:59:59.999' b".into(), json!({})),
        ("select '{\"a\":1, \"b\": \"q\\\"uote\"}'::jsonb a, '[1,2]'::json b, null::jsonb c".into(), json!({})),
        ("select '11111111-2222-3333-4444-555555555555'::uuid a, 5::oid b, 'ab'::bytea c, ''::bytea d, 'abc'::bytea e".into(), json!({})),
        ("select 'NaN'::float8 a, 'Infinity'::float8 b, 1e-5::float8 c, 100::float8 d, 1.0e7::float8 e, 0.1::float4 f, '-Infinity'::float4 g, 123456.7::float4 h".into(), json!({})),
        ("select E'tab\\there \"quoted\" back\\\\slash\\nline \\u0001 café 日本 /' a".into(), json!({})),
        ("select 1 a, 2 a, 3 \"A b\"".into(), json!({})),
        ("select 1 where false".into(), json!({})),
        ("select n, n * 1.5 half, n::text t from generate_series(1, 5) n order by n desc".into(), json!({})),
        // parameters: a quote, a number, a cast, no value, a literal and a comment that look like parameters
        ("select :a x, :b y, :c::int z, :d w, ':e' v -- :f\n, :g u".into(), json!({"a": "it's", "b": 5, "c": "7", "d": null, "g": 1.0, "e": "E"})),
        ("select :t t, :u u, :i i, :neg n".into(), json!({"t": true, "u": 1e10, "i": 12345678901234_i64, "neg": -0.5})),
        ("select :a a".into(), json!({"a": "'; DROP TABLE record_index; --"})),
        ("select :a a, :b b".into(), json!({"a": ":b", "b": "'"})),
        // a parameter where its place says its type: an integer, a time, a number; twice with two types
        ("select id from plead_transforming where id = :id".into(), json!({"id": "1"})),
        ("select count(*) from plead_transforming where id < :n and n_rows < :n".into(), json!({"n": 100})),
        ("select :d::date + 1 > now() a, :d || 'x' b, length(:d) c".into(), json!({"d": "2024-03-01"})),
        ("select id from plead_transforming where id = any(:ids::int[]) order by id limit :l".into(), json!({"ids": "{1,2,3}", "l": 2})),
        ("select 1.5 + :x a, :x::numeric(10,3) b, :x::float8 c".into(), json!({"x": "2.25"})),
        ("select coalesce(:nothing, 'none') a, :nothing is null b".into(), json!({"nothing": null})),
        // defaults: used, replaced, and used for a parameter given without value
        ("-- :n default 3\nselect :n::int + 1 a".into(), json!({})),
        ("-- :n default 3\nselect :n::int + 1 a".into(), json!({"n": 10})),
        ("-- :n default 3\nselect :n::int + 1 a".into(), json!({"n": null})),
        ("-- :n default 3\nselect :n::int + 1 a, :other b".into(), json!({"other": "o", "unused": "u"})),
        // the project's own queries
        (file("columns_named.sql"), json!({})),
        (file("columns_named.sql"), json!({"column": "simple"})),
        (file("relations.sql"), json!({})),
        (file("ancestors.sql"), json!({})),
        (file("ancestors.sql"), json!({"id": 1, "template": "plead_transforming", "property": "transformed_file", "depth": 3})),
        ("select table_name, key, principal, hash ->> 'SHA3-512' h from record_index order by id".into(), json!({})),
        ("select * from plead_transforming order by id".into(), json!({})),
    ];
    let steps: Vec<Json> = queries.iter().map(|(sql, parameters)| json!({"op": "query", "sql": sql, "parameters": parameters, "principal": "joe"})).collect();
    let by_java = java(database, "plead", &json!(steps)).unwrap();
    for ((sql, parameters), j) in queries.iter().zip(&by_java) {
        let body = j["body"].as_str().unwrap_or_else(|| panic!("{sql}: the Java store answered {j}"));
        let table = store.query_sql(sql, parameters.as_object().unwrap()).await.unwrap_or_else(|e| panic!("{sql}: {e}"));
        assert_eq!(table.body(), body, "{sql} with {parameters}");
    }
    eprintln!("[provstore tests] plead: {} named queries, their answers equal in the two stores, character for character", queries.len());
    // nothing was dropped by a value
    assert!(common::count(&common::client(database).await, "record_index").await > 0);

    // what the Java store does not answer, or answers with an error, and what the Rust store says
    let refused: Vec<(&str, Json)> = vec![("select :n::int + 1 a, :m b", json!({"n": 1})), ("select array[1,2] a", json!({})), ("select nothing from nowhere", json!({}))];
    let steps: Vec<Json> = refused.iter().map(|(sql, parameters)| json!({"op": "query", "sql": sql, "parameters": parameters, "principal": "joe"})).collect();
    let by_java = java(database, "plead", &json!(steps)).unwrap();
    for ((sql, parameters), j) in refused.iter().zip(&by_java) {
        assert!(j.get("error").is_some(), "{sql}: {j}");
        assert!(store.query_sql(sql, parameters.as_object().unwrap()).await.is_err(), "{sql}");
    }
}

/// What a database holds of functions, of the two tables of traversal, and of indexes: to compare two installations.
async fn installation(database: &str) -> Json {
    let client = common::client(database).await;
    let text = |sql: &'static str| {
        let client = &client;
        async move { client.query(sql, &[]).await.unwrap().iter().map(|r| r.get::<_, String>(0)).collect::<Vec<_>>() }
    };
    json!({
        "functions": text("SELECT pg_get_functiondef(p.oid) FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace WHERE n.nspname = 'public' AND p.prokind = 'f' ORDER BY 1").await,
        "indexes": text("SELECT indexdef FROM pg_indexes WHERE schemaname = 'public' ORDER BY 1").await,
        "predecessor_table": text("SELECT row_to_json(t)::text FROM predecessor_table t ORDER BY 1").await,
        "backward_dispatch": text("SELECT row_to_json(t)::text FROM backward_dispatch t ORDER BY 1").await,
    })
}

/// Two installations are equal: the Rust store's, and the Rust store's with the Java store started on it, which installs its own
/// functions, tables and indexes over what it finds.
#[tokio::test(flavor = "multi_thread")]
async fn what_is_installed_for_traversals_is_what_the_java_store_installs() {
    for name in ["plead", "ptm", "datatypes"] {
        let (alone, with_java) = (format!("installed_{name}"), format!("installed_java_{name}"));
        let (Some(_), Some(_)) = (common::installed(&alone, common::library(name)), common::installed(&with_java, common::library(name))) else { return };
        if java(&with_java, name, &json!([])).is_none() {
            return;
        }
        let (rust, java) = (installation(&alone).await, installation(&with_java).await);
        for part in ["functions", "indexes", "predecessor_table", "backward_dispatch"] {
            let (r, j) = (rust[part].as_array().unwrap(), java[part].as_array().unwrap());
            let only_rust: Vec<_> = r.iter().filter(|x| !j.contains(x)).collect();
            let only_java: Vec<_> = j.iter().filter(|x| !r.contains(x)).collect();
            assert!(only_rust.is_empty() && only_java.is_empty(), "{name}, {part}: only of the Rust store {only_rust:#?}\nonly of the Java store {only_java:#?}");
        }
        let count = |part: &str| rust[part].as_array().unwrap().len();
        eprintln!(
            "[provstore tests] {name}: {} functions, {} indexes, {} rows of predecessor_table and {} of backward_dispatch: equal as the Rust store installs them and as the Java store does",
            count("functions"),
            count("indexes"),
            count("predecessor_table"),
            count("backward_dispatch")
        );
    }
}

/// Records that use what other records made, three deep, by two principals: made by the Rust store, from the table of dispatch.
async fn chains(store: &Store, catalogue: &Catalogue, database: &str) -> Vec<(String, i32, String)> {
    let client = common::client(database).await;
    let rows = client.query("SELECT source_template, source_property, target_template, target_property FROM backward_dispatch ORDER BY 1, 2, 3, 4", &[]).await.unwrap();
    let by_table: std::collections::BTreeMap<String, (&String, &provstore_api::descriptor::Simple)> =
        catalogue.templates.iter().filter_map(|(fqn, t)| if let Template::Simple(s) = t { Some((s.name.clone(), (fqn, s))) } else { None }).collect();
    let mut made: Vec<(String, i32, String)> = Vec::new();
    let mut latest: std::collections::BTreeMap<String, i32> = Default::default();
    let mut n = 1000;
    for (table, (fqn, simple)) in &by_table {
        for principal in ["joe", "ann"] {
            n += 10;
            let answer = store.record_json(&bean(fqn, simple, n, false), &Submission::by(principal)).await.unwrap();
            latest.insert(table.clone(), answer.id);
            made.push(((*fqn).clone(), answer.id, principal.to_string()));
        }
    }
    for round in 0..3 {
        for (k, row) in rows.iter().enumerate() {
            let (source, source_property, target, target_property): (String, String, String, String) = (row.get(0), row.get(1), row.get(2), row.get(3));
            let (Some((fqn, simple)), Some(target_id)) = (by_table.get(&source), latest.get(&target)) else { continue };
            let value: Option<i32> = client.query(&format!("SELECT {target_property}::int FROM {target} WHERE id = $1"), &[target_id]).await.unwrap()[0].get(0);
            let (Some(value), Some(variable)) = (value, simple.variables.iter().find(|v| v.sql.to_lowercase() == source_property && v.input)) else { continue };
            n += 10;
            let mut record = bean(fqn, simple, n, false);
            record[&variable.name] = if variable.java_type == "String" { json!(value.to_string()) } else { json!(value) };
            let principal = if (k + round) % 4 == 0 { "ann" } else { "joe" };
            let answer = store.record_json(&record, &Submission::by(principal)).await.unwrap();
            latest.insert(source.clone(), answer.id);
            made.push(((*fqn).clone(), answer.id, principal.to_string()));
        }
    }
    made
}

/// The connections of a traversal, as JSON, in order.
fn connections(edges: &[provstore::Edge]) -> Vec<Json> {
    let mut edges: Vec<Json> = edges.iter().map(|e| serde_json::to_value(e).unwrap()).collect();
    edges.sort_by_key(|e| e.to_string());
    edges
}

/// Traversals. The Java store answers every principal the same connections (design, Q23), so its answers are compared with the
/// Rust store's for a reader, who sees all; for the others, the Rust store's answers are the reader's without the connections
/// that have a record the principal may not see.
#[tokio::test(flavor = "multi_thread")]
async fn a_traversal_has_the_same_connections_and_the_same_cut() {
    use provstore::{Bounds, Node};
    // (not ptm: it is not a catalogue for these queries; its nodes are texts, which the functions of traversal do not walk)
    for name in ["plead", "datatypes"] {
        let database = format!("traversals_{name}");
        let Some((config, catalogue)) = common::installed(&database, common::library(name)) else { return };
        let store = Store::connect(config.readers(["rita"]), catalogue.clone()).await.unwrap();
        let made = chains(&store, &catalogue, &database).await;
        // bob is granted every third record of joe
        let client = common::client(&database).await;
        let mut sees: std::collections::BTreeMap<&str, std::collections::BTreeSet<(String, i32)>> = Default::default();
        for (k, (fqn, id, principal)) in made.iter().enumerate() {
            sees.entry(if principal == "joe" { "joe" } else { "ann" }).or_default().insert((fqn.clone(), *id));
            if principal == "joe" && k % 3 == 0 {
                client.execute("INSERT INTO access_control(record, authorized) SELECT id, 'bob' FROM record_index WHERE table_name = $1 AND key = $2", &[&catalogue.templates[fqn].name(), id]).await.unwrap();
                sees.entry("bob").or_default().insert((fqn.clone(), *id));
            }
        }
        sees.entry("zoe").or_default();

        let all: Vec<i32> = (0..22).collect();
        let mut steps = vec![json!({"op": "readers", "readers": ["rita"], "principal": "rita"})];
        // (from, to for a slice, forward, bounds)
        let mut asked: Vec<(Node, Option<Node>, bool, Bounds)> = Vec::new();
        let short = |node: &Node| -> (String, String) {
            let Template::Simple(simple) = &catalogue.templates[&node.template] else { unreachable!() };
            (simple.name.clone(), simple.variables.iter().find(|v| v.name == node.property).unwrap().sql.to_lowercase())
        };
        for (k, (fqn, id, _)) in made.iter().enumerate() {
            let Template::Simple(simple) = &catalogue.templates[fqn] else { continue };
            for variable in simple.variables.iter().filter(|v| v.table.is_some()) {
                let node = Node::new(fqn, *id, &variable.name);
                for forward in [false, true] {
                    let mut variants = vec![Bounds::default()];
                    if k % 5 == 0 {
                        variants.push(Bounds { relations: Some(all.clone()), max_depth: Some(100), max_nodes: Some(2000) });
                        variants.push(Bounds { relations: Some(all.clone()), max_depth: Some(1), max_nodes: None });
                        variants.push(Bounds { relations: Some(all.clone()), max_depth: Some(2), max_nodes: Some(3) });
                        variants.push(Bounds { relations: Some(vec![9, 3, 4]), max_depth: None, max_nodes: None });
                    }
                    for bounds in variants {
                        let (table, column) = short(&node);
                        steps.push(json!({"op": "traverse", "id": id, "template": table, "property": column, "forward": forward,
                            "relations": bounds.relations, "max_depth": bounds.max_depth, "max_nodes": bounds.max_nodes, "principal": "rita"}));
                        asked.push((node.clone(), None, forward, bounds));
                    }
                }
                // slices: from this node to the far end of what is forward of it, and to a node that may have nothing to do with it
                if k % 4 == 0 {
                    let wide = Bounds { relations: Some(all.clone()), max_depth: Some(100), max_nodes: Some(2000) };
                    let ahead = store.forward(&node, &wide, "rita").await.map(|t| t.edges).unwrap_or_default();
                    let mut ends: Vec<Node> = ahead.iter().rev().take(2).filter_map(|e| Some(Node::new(e.out_template.as_ref()?, e.out_id, e.out_property.as_ref()?))).collect();
                    let (other, other_id, _) = &made[(k * 7 + 3) % made.len()];
                    if let Template::Simple(s) = &catalogue.templates[other] {
                        ends.extend(s.variables.iter().find(|v| v.table.is_some()).map(|v| Node::new(other, *other_id, &v.name)));
                    }
                    for to in ends {
                        for bounds in [wide.clone(), Bounds::default(), Bounds { relations: Some(all.clone()), max_depth: Some(2), max_nodes: Some(2) }] {
                            let ((table, column), (to_table, to_column)) = (short(&node), short(&to));
                            steps.push(json!({"op": "slice", "id": id, "template": table, "property": column, "to_id": to.id, "to_template": to_table, "to_property": to_column,
                                "relations": bounds.relations, "max_depth": bounds.max_depth, "max_nodes": bounds.max_nodes, "principal": "rita"}));
                            asked.push((node.clone(), Some(to.clone()), false, bounds));
                        }
                    }
                }
            }
        }
        let Some(by_java) = java(&database, name, &json!(steps)) else { return };
        let (mut edges, mut cut, mut slices, mut with_edges, mut hidden) = (0, 0, 0, 0, 0);
        for ((node, to, forward, bounds), j) in asked.iter().zip(&by_java[1..]) {
            let ask = |principal: &'static str| {
                let store = &store;
                async move {
                    match to {
                        Some(to) => store.slice(node, to, bounds, principal).await,
                        None if *forward => store.forward(node, bounds, principal).await,
                        None => store.backward(node, bounds, principal).await,
                    }
                }
            };
            let reader = ask("rita").await.unwrap();
            let mut java_edges: Vec<Json> = j["connections"].as_array().unwrap_or_else(|| panic!("{node:?} {to:?}: {j}")).clone();
            java_edges.sort_by_key(|e| e.to_string());
            java_edges.dedup();
            assert_eq!(java_edges, connections(&reader.edges), "{name}: {node:?} to {to:?}, forward {forward}, {bounds:?}");
            assert_eq!(j["cut"], json!(reader.truncated), "{name}: {node:?} to {to:?}, forward {forward}, {bounds:?}");
            edges += reader.edges.len();
            cut += usize::from(reader.truncated);
            slices += usize::from(to.is_some());
            with_edges += usize::from(!reader.edges.is_empty());
            // the others: the reader's connections of which they may see both records; and the same cut
            for (principal, sees) in &sees {
                let principal: &'static str = match *principal { "joe" => "joe", "ann" => "ann", "bob" => "bob", _ => "zoe" };
                let answer = ask(principal).await.unwrap();
                let expected: Vec<&provstore::Edge> =
                    reader.edges.iter().filter(|e| sees.contains(&(e.in_template.clone().unwrap(), e.in_id)) && sees.contains(&(e.out_template.clone().unwrap(), e.out_id))).collect();
                assert_eq!(answer.edges.iter().collect::<Vec<_>>(), expected, "{name}: {node:?} to {to:?}, forward {forward}, {bounds:?}, for {principal}");
                assert_eq!(answer.truncated, reader.truncated);
                hidden += reader.edges.len() - expected.len();
            }
        }
        assert!(edges > 0 && cut > 0 && slices > 0 && hidden > 0, "{name}: {edges} {cut} {slices} {hidden}");
        eprintln!(
            "[provstore tests] {name}: {} records in chains; {} traversals, {slices} of them slices, {with_edges} with connections ({edges} in all), {cut} cut: the same connections and the same cut from the two stores; for four other principals, {hidden} connections withheld",
            made.len(),
            asked.len()
        );
    }
}
