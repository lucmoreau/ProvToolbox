//! The Rust store against the store of the Java service: the same submissions to both, each on its own empty database, and then
//! equal answers and equal tables; and the two on one database, each reading what the other wrote.
//!
//! The Java store is run by `StoreConformanceDriver`, a test class of `modules-services2/service-templates-core`: the parts of the
//! service's store, assembled as the service assembles them, without the web service. These tests need that module built by Maven
//! (its test classes, and the file of their classpath), a `java`, and PostgreSQL; without one of them they say so and pass.

mod common;

use common::driver::{chains, comparable, java, questions, records, resends, script, table_names, tables};

use provstore::descriptor::Template;
use provstore::{Error, Store, Submission};
use serde_json::{json, Value as Json};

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

/// A value of a unique variable registered again (T73): by the principal who registered it, by another, with a key and without, and
/// in a request of several records. The two stores answer alike and hold the same rows: one record, its relations once, and one
/// row of record_index for each principal who registered it, with the hash of the one record.
#[tokio::test(flavor = "multi_thread")]
async fn a_unique_value_registered_again_makes_the_same_rows_in_both_stores() {
    const REGISTERING: &str = "org.openprovenance.prov.template.library.registry.RgRegistering";
    let Some((config, catalogue)) = common::installed("rust_registry", common::library("registry")) else { return };
    let Some((_, _)) = common::installed("java_registry", common::library("registry")) else { return };
    let own = table_names("rust_registry").await;
    let registering = |item: i64, registrar: i64, label: &str| json!({"isA": REGISTERING, "item": item, "registrar": registrar, "label": label});
    let submit = |principal: &str, key: Option<&str>, body: Vec<Json>| json!({"op": "submit", "principal": principal, "key": key, "body": body});
    let steps = json!([
        submit("joe", None, vec![registering(17, 1, "first")]),
        // again by the same principal, with other values: the first registration stands
        submit("joe", None, vec![registering(17, 2, "again")]),
        submit("joe", Some("joe's"), vec![registering(17, 3, "with a key")]),
        submit("joe", Some("joe's"), vec![registering(17, 3, "with a key")]),
        // by another principal: the same record, which they may now read
        submit("amy", None, vec![registering(17, 4, "by another")]),
        submit("amy", Some("amy's"), vec![registering(17, 4, "by another, with a key")]),
        submit("amy", None, vec![registering(17, 5, "by another, again")]),
        // another item, by each
        submit("joe", None, vec![registering(18, 1, "second")]),
        submit("amy", None, vec![registering(18, 1, "second, by another")]),
        // several records in a request: a new item twice, and the first item
        submit("joe", None, vec![registering(19, 1, "third"), registering(19, 2, "third, again"), registering(17, 6, "first, in a request")]),
    ]);
    let Some(by_java) = java("java_registry", "registry", &steps) else { return };
    let store = Store::connect(config, catalogue).await.unwrap();
    let by_rust = rust(&store, &steps).await;

    for (k, (j, r)) in by_java.iter().zip(&by_rust).enumerate() {
        assert_eq!(comparable(j.clone()), comparable(r.clone()), "step {k}: {}\n the Java store: {j}\n the Rust store: {r}", steps[k]);
    }
    // each registration of the item 17 is answered with the first record, and its hash
    for answers in [&by_java, &by_rust] {
        let (first, hash) = (&answers[0]["ok"][0], &answers[0]["hashes"][0]);
        for k in 1..7 {
            assert_eq!((&answers[k]["ok"][0], &answers[k]["hashes"][0]), (first, hash), "step {k}");
        }
        assert_eq!((&answers[9]["ok"][2], &answers[9]["hashes"][2]), (first, hash));
        assert_eq!(answers[9]["ok"][0], answers[9]["ok"][1]);
        assert_ne!(answers[7]["ok"][0]["ID"], first["ID"]);
        assert_eq!(answers[7]["ok"][0], answers[8]["ok"][0]);
    }
    for database in ["java_registry", "rust_registry"] {
        let client = common::client(database).await;
        assert_eq!(common::count(&client, "rg_registering").await, 3, "{database}: one record for each item");
        assert_eq!(common::count(&client, "__prov_usage").await, 3, "{database}: the relations of a record, once");
        assert_eq!(common::count(&client, "__prov_association").await, 3, "{database}");
        // for each record: its rows of record_index, their principals, their hashes
        let rows = client.query("SELECT count(*), string_agg(principal, ',' ORDER BY principal), count(DISTINCT hash ->> 'SHA3-512'), count(hash) FROM record_index WHERE table_name = 'rg_registering' GROUP BY key ORDER BY key", &[]).await.unwrap();
        let counts: Vec<(i64, String, i64, i64)> = rows.iter().map(|r| (r.get(0), r.get(1), r.get(2), r.get(3))).collect();
        assert_eq!(counts, [(2, "amy,joe".to_string(), 1, 2), (2, "amy,joe".to_string(), 1, 2), (1, "joe".to_string(), 1, 1)], "{database}");
    }
    // The record registered several times is read as one line by each principal who registered it, and its kept hash verifies;
    // a principal who did not register it does not read it.
    let first = by_rust[0]["ok"][0]["ID"].as_i64().unwrap();
    let mut questions = Vec::new();
    for principal in ["joe", "amy", "zoe"] {
        for op in ["csv", "stored_hash", "rehash"] {
            questions.push(json!({"op": op, "template": REGISTERING, "id": first, "principal": principal}));
        }
    }
    let Some(java_says) = java("java_registry", "registry", &json!(questions)) else { return };
    let rust_says = ask(&store, &questions).await;
    for (k, (j, r)) in java_says.iter().zip(&rust_says).enumerate() {
        assert_eq!(j, r, "{}", questions[k]);
    }
    for answers in [&java_says, &rust_says] {
        for of in [0, 3] {
            assert_eq!(answers[of]["lines"].as_array().unwrap().len(), 1, "one line");
            assert_eq!(answers[of + 1]["hash"], by_rust[0]["hashes"][0]);
            assert_eq!(answers[of + 2]["rehash"]["SHA3-512.check"], "true", "{}", answers[of + 2]);
        }
        assert_eq!(answers[6]["lines"].as_array().unwrap().len(), 0, "not read by a principal who did not register it");
    }
    // The Java store adds a row of record_index and removes it when it is one too many, which uses its number; the Rust store does not
    // add it (T77). So the rows are the same, in the same order, and their own numbers are not.
    let without_number = |rows: &[String]| -> Vec<Json> {
        rows.iter().map(|row| { let mut row: Json = serde_json::from_str(row).unwrap(); row.as_object_mut().unwrap().remove("id").unwrap(); row }).collect()
    };
    let (java_tables, rust_tables) = (tables("java_registry", &own).await, tables("rust_registry", &own).await);
    for ((table, j), (_, r)) in java_tables.iter().zip(&rust_tables) {
        if table == "record_index" {
            assert_eq!(without_number(j), without_number(r), "the table {table}");
            continue;
        }
        assert_eq!(j, r, "the table {table}");
    }
}

/// The hash of a composite depends on the order of its elements: that in which they were sent, whatever the order in which PostgreSQL finds
/// their rows.
#[tokio::test(flavor = "multi_thread")]
async fn the_elements_of_a_composite_are_read_in_the_order_they_were_sent() {
    let Some((config, catalogue)) = common::installed("composite_order", common::library("plead")) else { return };
    let store = Store::connect(config, catalogue.clone()).await.unwrap();
    let (fqn, composite) = catalogue.templates.iter().find_map(|(fqn, t)| if let Template::Composite(c) = t { Some((fqn, c)) } else { None }).unwrap();
    let elements: Vec<Json> = (0..4)
        .map(|n| {
            let mut element = common::driver::bean(&composite.consists_of, catalogue.elements_of(composite), n, false);
            for shared in &composite.sharing {
                element[shared] = json!(-1);
            }
            element
        })
        .collect();
    let submission = json!([{"op": "submit", "principal": "joe", "key": null, "body": [{"isA": fqn, "__elements": elements}]}]);
    let Some(by_java) = java("composite_order", "plead", &submission) else { return };
    let (id, kept) = (by_java[0]["ok"][0]["ID"].as_i64().unwrap(), by_java[0]["hashes"][0]["SHA3-512"].clone());

    // rows that are written again are found after the others, though they keep their number: the first two elements are now read last
    let client = common::client("composite_order").await;
    let linker = &composite.linker;
    client.batch_execute(&format!("UPDATE {linker} SET simple = simple WHERE id IN (SELECT id FROM {linker} ORDER BY id LIMIT 2)")).await.unwrap();
    let found: Vec<i32> = client.query(&format!("SELECT id FROM {linker}"), &[]).await.unwrap().iter().map(|r| r.get(0)).collect();
    assert!(!found.windows(2).all(|w| w[0] < w[1]), "the rows are still found in order, so nothing is tested: {found:?}");

    let questions = json!([{"op": "hash", "template": fqn, "id": id, "principal": "joe"}, {"op": "csv", "template": fqn, "id": id, "principal": "joe"}]);
    let by_java = java("composite_order", "plead", &questions).unwrap();
    assert_eq!((&by_java[0]["records"], &by_java[0]["hash"]), (&json!(4), &kept), "the Java store");
    let verification = store.verify(fqn, id as i32, "joe").await.unwrap().unwrap();
    assert!(verification.intact() && json!(verification.computed) == kept, "the Rust store");
    assert_eq!(by_java[1], ask(&store, &questions.as_array().unwrap()[1..]).await[0]);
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

/// The connections of a traversal, as JSON, in order.
fn connections(edges: &[provstore::Edge]) -> Vec<Json> {
    let mut edges: Vec<Json> = edges.iter().map(|e| serde_json::to_value(e).unwrap()).collect();
    edges.sort_by_key(|e| e.to_string());
    edges
}

/// Traversals: the same connections from the two stores, for a reader, who sees all, and for each of the others, whose answers are the
/// reader's without the connections that have a record the principal may not see (T76, for the Java store).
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
        // the same questions, for each of the others
        let questions = steps.split_off(1);
        let others: Vec<&str> = sees.keys().copied().collect();
        for principal in std::iter::once("rita").chain(others.iter().copied()) {
            steps.extend(questions.iter().cloned().map(|mut q| {
                q["principal"] = json!(principal);
                q
            }));
        }
        // and the type of each record, which a drawing gives for the one that it starts from
        let before_types = steps.len();
        let kinds: Vec<(&String, i32)> = made.iter().filter(|(fqn, _, _)| matches!(catalogue.templates[fqn], Template::Simple(_))).map(|(fqn, id, _)| (fqn, *id)).collect();
        for principal in std::iter::once("rita").chain(others.iter().copied()) {
            steps.extend(kinds.iter().map(|(fqn, id)| json!({"op": "semantic_type", "column": "id::text", "full_name": fqn, "template": catalogue.templates[*fqn].name(), "id": id, "principal": principal})));
        }
        let Some(by_java) = java(&database, name, &json!(steps)) else { return };
        let types = |rank: usize| &by_java[before_types + rank * kinds.len()..before_types + (rank + 1) * kinds.len()];
        assert!(types(0).iter().all(|t| t["type"].is_string()), "{name}: a record without its type");
        for (rank, principal) in others.iter().enumerate() {
            for ((node, all), theirs) in kinds.iter().zip(types(0)).zip(types(rank + 1)) {
                let expected = if sees[principal].contains(&(node.0.clone(), node.1)) { all["type"].clone() } else { Json::Null };
                assert_eq!(theirs["type"], expected, "{name}: the type of {node:?} for {principal}");
            }
        }
        let of_java = |rank: usize, n: usize| -> Vec<Json> {
            let answer = &by_java[1 + rank * asked.len() + n];
            let mut edges: Vec<Json> = answer["connections"].as_array().unwrap_or_else(|| panic!("{:?}: {answer}", asked[n])).clone();
            edges.sort_by_key(|e| e.to_string());
            edges
        };
        let (mut edges, mut cut, mut slices, mut with_edges, mut hidden) = (0, 0, 0, 0, 0);
        for (n, (node, to, forward, bounds)) in asked.iter().enumerate() {
            let j = &by_java[1 + n];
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
            assert_eq!(of_java(0, n), connections(&reader.edges), "{name}: {node:?} to {to:?}, forward {forward}, {bounds:?}");
            assert_eq!(j["cut"], json!(reader.truncated), "{name}: {node:?} to {to:?}, forward {forward}, {bounds:?}");
            edges += reader.edges.len();
            cut += usize::from(reader.truncated);
            slices += usize::from(to.is_some());
            with_edges += usize::from(!reader.edges.is_empty());
            // the others: the reader's connections of which they may see both records; and the same cut
            for (rank, (principal, sees)) in sees.iter().enumerate() {
                let principal: &'static str = match *principal { "joe" => "joe", "ann" => "ann", "bob" => "bob", _ => "zoe" };
                let answer = ask(principal).await.unwrap();
                let expected: Vec<&provstore::Edge> =
                    reader.edges.iter().filter(|e| sees.contains(&(e.in_template.clone().unwrap(), e.in_id)) && sees.contains(&(e.out_template.clone().unwrap(), e.out_id))).collect();
                assert_eq!(answer.edges.iter().collect::<Vec<_>>(), expected, "{name}: {node:?} to {to:?}, forward {forward}, {bounds:?}, for {principal}");
                assert_eq!(answer.truncated, reader.truncated);
                assert_eq!(of_java(rank + 1, n), connections(&answer.edges), "{name}: {node:?} to {to:?}, forward {forward}, {bounds:?}, for {principal}");
                assert_eq!(by_java[1 + (rank + 1) * asked.len() + n]["cut"], json!(answer.truncated));
                hidden += reader.edges.len() - expected.len();
            }
        }
        assert!(edges > 0 && cut > 0 && slices > 0 && hidden > 0, "{name}: {edges} {cut} {slices} {hidden}");
        eprintln!(
            "[provstore tests] {name}: {} records in chains; {} traversals, {slices} of them slices, {with_edges} with connections ({edges} in all), {cut} cut: the same connections and the same cut from the two stores; for four other principals, {hidden} connections withheld, by both",
            made.len(),
            asked.len()
        );
    }
}

/// The time to record, in the two stores, on this machine: not a test of either, and not run unless asked
/// (`cargo test --release -p provstore --test conformance the_time -- --ignored --nocapture`). The Java store is timed by the
/// difference between a long script and a short one, which takes away the time the JVM takes to start.
#[tokio::test(flavor = "multi_thread")]
#[ignore]
async fn the_time_to_record_in_the_two_stores() {
    let Some((config, catalogue)) = common::installed("time_rust", common::library("plead")) else { return };
    let Some((_, _)) = common::installed("time_java", common::library("plead")) else { return };
    let (fqn, simple) = catalogue.templates.iter().find_map(|(fqn, t)| if let Template::Simple(s) = t { Some((fqn.clone(), s)) } else { None }).unwrap();
    let steps = |from: i64, count: i64| json!((from..from + count).map(|n| json!({"op": "submit", "principal": "joe", "key": null, "body": [common::driver::bean(&fqn, simple, n, false)]})).collect::<Vec<_>>());
    let (short, long) = (200, 2200);
    let started = std::time::Instant::now();
    let Some(_) = java("time_java", "plead", &steps(0, short)) else { return };
    let java_short = started.elapsed();
    let started = std::time::Instant::now();
    java("time_java", "plead", &steps(10_000, long)).unwrap();
    let java_long = started.elapsed();
    let java_each = (java_long.saturating_sub(java_short)).as_secs_f64() * 1000.0 / (long - short) as f64;

    let store = Store::connect(config, catalogue.clone()).await.unwrap();
    let submissions = steps(0, long - short);
    let started = std::time::Instant::now();
    for step in submissions.as_array().unwrap() {
        store.record_json(&step["body"][0], &Submission::by("joe")).await.unwrap();
    }
    let rust_each = started.elapsed().as_secs_f64() * 1000.0 / (long - short) as f64;
    eprintln!("[provstore tests] a record of {}, one after the other, on one connection: the Java store {java_each:.2} ms, the Rust store {rust_each:.2} ms ({} records each)", simple.name, long - short);
}
