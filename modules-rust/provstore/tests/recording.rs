//! Recording, on a PostgreSQL cluster of the tests' own.

mod common;

use provstore::descriptor::{Catalogue, Simple, Template, Variable};
use provstore::line;
use provstore::{Error, Recorded, Store, StoreConfig, Submission};
use serde_json::{json, Map, Value as Json};

const PLEAD: &str = "org.openprovenance.prov.template.library.plead.";

/// A value for a variable of a bean; `n` makes it differ from one record to the next.
fn sample(v: &Variable, n: i64) -> Json {
    match (v.java_type.as_str(), v.conversion.as_deref()) {
        ("Integer", _) | ("Long", _) => json!(1000 + n),
        ("Double", _) | ("Float", _) => json!(n as f64 + 0.25),
        ("Boolean", _) => json!(n % 2 == 0),
        (_, Some("timestamptz")) => json!(format!("2024-03-01T10:{:02}:30.{:03}+01:00", n % 60, n % 1000)),
        _ => json!(format!("{} {n}", v.name)),
    }
}

/// A bean of a simple template with every input given.
fn bean(template: &str, simple: &Simple, n: i64) -> Json {
    let mut bean = Map::new();
    bean.insert("isA".into(), json!(template));
    for v in simple.variables.iter().filter(|v| v.input) {
        bean.insert(v.name.clone(), sample(v, n));
    }
    // an end of a relation is an identifier: where the catalogue has it as a text, a text of digits
    for positions in simple.relations.values().flat_map(|labels| labels.values()) {
        for &p in positions.iter().filter(|&&p| p > 0) {
            let v = &simple.variables[p as usize - 1];
            if v.input && v.java_type == "String" {
                bean.insert(v.name.clone(), json!((2000 + n).to_string()));
            }
        }
    }
    Json::Object(bean)
}

async fn open(database: &str, catalogue: &str) -> Option<(Store, Catalogue)> {
    let (config, catalogue) = common::installed(database, common::library(catalogue))?;
    Some((Store::connect(config, catalogue.clone()).await.expect("opening the store"), catalogue))
}

/// The row of `record_index` of a record: its principal, its key and its hash.
async fn indexed(client: &tokio_postgres::Client, table: &str, id: i32) -> (String, Option<String>, Option<String>) {
    let row = client
        .query_one("SELECT principal, submission_key, hash ->> 'SHA3-512' FROM record_index WHERE key = $1 AND table_name = $2", &[&id, &table])
        .await
        .unwrap_or_else(|e| panic!("one row of record_index for {table} {id}: {e}"));
    (row.get(0), row.get(1), row.get(2))
}

#[tokio::test(flavor = "multi_thread")]
async fn every_template_of_the_library_is_recorded() {
    for name in ["plead", "ptm", "pg", "datatypes"] {
        let Some((store, catalogue)) = open(&format!("every_{name}"), name).await else { return };
        let client = common::client(&format!("every_{name}")).await;
        let by = Submission::by("joe");
        let mut n = 0;
        for (fqn, template) in &catalogue.templates {
            n += 1;
            match template {
                Template::Simple(simple) => {
                    let sent = bean(fqn, simple, n);
                    let Recorded { outputs, id, hash, replayed, .. } = store.record_json(&sent, &by).await.unwrap_or_else(|e| panic!("{fqn}: {e}"));
                    assert!(!replayed);
                    assert_eq!(outputs["isA"], json!(fqn));
                    assert_eq!(outputs["ID"], json!(id));
                    // every output has an identifier, and the answer has nothing else
                    let expected: Vec<&str> = ["isA", "ID"].into_iter().chain(simple.variables.iter().filter(|v| v.output).map(|v| v.name.as_str())).collect();
                    let mut answered: Vec<&str> = outputs.as_object().unwrap().keys().map(String::as_str).collect();
                    answered.sort();
                    let mut sorted = expected.clone();
                    sorted.sort();
                    assert_eq!(answered, sorted, "{fqn}");
                    assert!(simple.variables.iter().filter(|v| v.output).all(|v| outputs[&v.name].as_i64().is_some_and(|i| i > 0) || outputs[&v.name].as_str().is_some_and(|t| !t.is_empty())), "{fqn}: {outputs} for {sent}");
                    // the row holds what was sent
                    let row = client.query_one(&format!("SELECT to_jsonb(t) FROM {} t WHERE id = $1", simple.name), &[&id]).await.unwrap();
                    let stored: Json = row.get(0);
                    for v in simple.variables.iter().filter(|v| v.input && v.conversion.as_deref() != Some("timestamptz")) {
                        assert_eq!(stored[v.sql.to_lowercase()], sent[&v.name], "{fqn}.{}", v.name);
                    }
                    // its row of record_index has the principal and the hash that was answered
                    let (principal, key, kept) = indexed(&client, &simple.name, id).await;
                    assert_eq!((principal.as_str(), key, &kept), ("joe", None, &hash));
                    assert_eq!(hash.unwrap().len(), 128);
                }
                Template::Composite(composite) => {
                    let element = catalogue.elements_of(composite);
                    let elements: Vec<Json> = (0..5)
                        .map(|k| {
                            let mut e = bean(&composite.consists_of, element, 10 * n + k);
                            for shared in &composite.sharing {
                                e[shared] = json!(-1 - (k % 2)); // two tokens: elements 0, 2, 4 share an identifier, and 1, 3 another
                            }
                            e
                        })
                        .collect();
                    let recorded = store.record_json(&json!({"isA": fqn, "__elements": elements}), &by).await.unwrap_or_else(|e| panic!("{fqn}: {e}"));
                    let answered = recorded.outputs["__elements"].as_array().unwrap();
                    assert_eq!(answered.len(), 5, "{fqn}");
                    assert_eq!(recorded.outputs["consistsOf"], json!(element.outputs_class));
                    for shared in &composite.sharing {
                        assert_eq!(answered[0][shared], answered[2][shared]);
                        assert_eq!(answered[1][shared], answered[3][shared]);
                        assert_ne!(answered[0][shared], answered[1][shared]);
                        assert!(answered[0][shared].as_i64().unwrap() > 0);
                    }
                    // one row of record_index for the composite, with its hash, and one for each element, with the element's own
                    let (principal, _, kept) = indexed(&client, &composite.name, recorded.id).await;
                    assert_eq!((principal.as_str(), &kept), ("joe", &recorded.hash));
                    for e in answered {
                        let (principal, _, kept) = indexed(&client, &element.name, e["ID"].as_i64().unwrap() as i32).await;
                        let audit = store.audit(&composite.consists_of, e["ID"].as_i64().unwrap() as i32).await.unwrap().unwrap();
                        assert!(audit.intact());
                        assert_eq!((principal.as_str(), kept), ("joe", audit.kept));
                    }
                    assert_eq!(common::count(&client, &composite.linker).await, 5);
                }
            }
        }
        assert_eq!(n as usize, catalogue.templates.len());
    }
}

fn transforming(n: i64) -> Json {
    json!({"isA": format!("{PLEAD}PleadTransforming"), "filename": format!("f{n}.csv"), "file": 1, "method": 2, "organization": 3, "engineer": 4,
           "n_rows": n, "n_cols": 7, "path": "/data", "time": "2024-03-01T10:20:30Z", "start": "2024-03-01T10:00:00Z", "end": "2024-03-01T10:20:30.5Z"})
}

/// An element of a composite: a bean with a token for each variable that elements share.
fn shared(mut element: Json, token: i64) -> Json {
    element["transformed_file"] = json!(token);
    element["transforming"] = json!(-1);
    element
}

fn composite(elements: Vec<Json>) -> Json {
    json!({"isA": format!("{PLEAD}PleadTransformingComposite"), "__elements": elements})
}

#[tokio::test(flavor = "multi_thread")]
async fn a_text_is_data_whatever_it_says() {
    let Some((store, catalogue)) = open("texts", "plead").await else { return };
    let client = common::client("texts").await;
    let simple = catalogue.simple(&format!("{PLEAD}PleadTransforming")).unwrap();
    let texts = [
        "'); DROP TABLE record_index; --",
        "it's",
        "a \"quoted\" one, with a comma",
        "$1 and $$ and ${x}",
        "back\\slash and \\' and E'\\x00'",
        "line\nbreak\r\nand tab\t",
        "caf\u{e9} \u{65e5}\u{672c}\u{8a9e} \u{1f600}",
        "'; SELECT pg_sleep(10); --",
        "{\"json\": [1, 2]}",
        "",
    ];
    for (n, text) in texts.iter().enumerate() {
        let mut sent = transforming(n as i64);
        sent["filename"] = json!(text);
        sent["path"] = json!(text);
        let recorded = store.record_json(&sent, &Submission::by(*text).key(format!("key {text}"))).await.unwrap_or_else(|e| panic!("{text:?}: {e}"));
        let row = client.query_one("SELECT filename, path FROM plead_transforming WHERE id = $1", &[&recorded.id]).await.unwrap();
        assert_eq!((row.get::<_, String>(0).as_str(), row.get::<_, String>(1).as_str()), (*text, *text));
        let (principal, key, _) = indexed(&client, "plead_transforming", recorded.id).await;
        assert_eq!((principal.as_str(), key.unwrap()), (*text, format!("key {text}")));
        // the hash is that of the line of the record as the database holds it
        let line_start = format!("{PLEAD}PleadTransforming,{},{},1,2,3,4,", recorded.outputs["transformed_file"], line::escape(text));
        let expected_line = format!("{line_start}{},{n},7,{},2024-03-01T10:20:30Z,2024-03-01T10:00:00Z,2024-03-01T10:20:30.500Z", recorded.outputs["transforming"], line::escape(text));
        assert_eq!(recorded.hash.unwrap(), line::hash_simple(recorded.id, &expected_line).hash, "{text:?}");
        assert_eq!(simple.variables.len(), 13);
    }
    // an element of a composite, and a second submission under a key that is itself an attack
    let mut element = transforming(100);
    element["filename"] = json!(texts[0]);
    store.record_json(&composite(vec![shared(element.clone(), -1), shared(element, -2)]), &Submission::by("joe").key(texts[0])).await.unwrap();
    assert!(store.record_json(&transforming(0), &Submission::by("joe").key(format!("key {}", texts[0]))).await.unwrap().replayed);
    assert_eq!(common::count(&client, "plead_transforming").await, texts.len() as i64 + 2);
    assert_eq!(common::count(&client, "record_index").await, texts.len() as i64 + 3);
}

#[tokio::test(flavor = "multi_thread")]
async fn each_error() {
    let Some((store, _)) = open("errors", "plead").await else { return };
    let client = common::client("errors").await;
    let by = Submission::by("joe");
    let invalid = |bean: Json| {
        let store = store.clone();
        let by = by.clone();
        async move {
            match store.record_json(&bean, &by).await {
                Err(Error::Invalid(m)) => m,
                other => panic!("{bean} must be invalid, and is {other:?}"),
            }
        }
    };

    // a template the catalogue does not have, at the top and in a composite
    assert!(matches!(store.record_json(&json!({"isA": "org.example.Nothing"}), &by).await, Err(Error::UnknownTemplate(_))));
    assert!(matches!(store.record_json(&json!({"filename": "x"}), &by).await, Err(Error::UnknownTemplate(_))));
    assert!(matches!(store.record_json(&composite(vec![json!({"isA": "org.example.Nothing"})]), &by).await, Err(Error::UnknownTemplate(_))));
    assert_eq!(Error::UnknownTemplate(String::new()).http_status(), 400);

    // a value of the wrong type
    let mut wrong = transforming(1);
    wrong["n_rows"] = json!("twelve");
    assert!(invalid(wrong).await.contains("n_rows"));
    let mut wrong = transforming(1);
    wrong["n_rows"] = json!(1.5);
    assert!(invalid(wrong).await.contains("n_rows"));
    let mut wrong = transforming(1);
    wrong["n_rows"] = json!(3_000_000_000_i64);
    assert!(invalid(wrong).await.contains("32 bits"));
    let mut wrong = transforming(1);
    wrong["path"] = json!(12);
    assert!(invalid(wrong).await.contains("path"));
    // a text that must be there
    let mut wrong = transforming(1);
    wrong.as_object_mut().unwrap().remove("filename");
    assert_eq!(invalid(wrong).await, "The variable filename has no value, in a record of template plead_transforming");
    // a field the template does not have
    let mut wrong = transforming(1);
    wrong["colour"] = json!("red");
    assert!(invalid(wrong).await.contains("no variable colour"));
    // a date that is not one: PostgreSQL says so
    let mut wrong = transforming(1);
    wrong["time"] = json!("the day after tomorrow");
    assert!(invalid(wrong).await.contains("the day after tomorrow"));
    // a composite: not a list, empty, an element of another template, an element with a wrong value
    assert!(invalid(json!({"isA": format!("{PLEAD}PleadTransformingComposite")})).await.contains("__elements"));
    assert!(invalid(composite(vec![])).await.contains("without elements"));
    assert!(invalid(composite(vec![json!({"isA": format!("{PLEAD}PleadTraining")})])).await.contains("must be a"));
    let mut wrong = transforming(1);
    wrong["file"] = json!(true);
    assert!(invalid(composite(vec![shared(transforming(0), -1), shared(wrong, -2)])).await.contains("file"));
    // an element without a token for a variable that elements share: the SQL would leave it out, without a word
    assert_eq!(invalid(composite(vec![shared(transforming(0), -1), transforming(1)])).await, "The variable transformed_file has no value, in a record of template plead_transforming");
    assert_eq!(Error::Invalid(String::new()).http_status(), 400);

    // nothing of all that was recorded
    assert_eq!(common::count(&client, "plead_transforming").await, 0);
    assert_eq!(common::count(&client, "plead_transforming_composite").await, 0);
    assert_eq!(common::count(&client, "record_index").await, 0);

    // what is missing and may be: a missing text is an empty one, a missing number or date is null
    let recorded = store.record_json(&json!({"isA": format!("{PLEAD}PleadTransforming"), "filename": "only", "file": 1}), &by).await.unwrap();
    let row = client.query_one("SELECT path, n_rows, time FROM plead_transforming WHERE id = $1", &[&recorded.id]).await.unwrap();
    assert_eq!(row.get::<_, Option<String>>(0).as_deref(), Some(""));
    assert_eq!(row.get::<_, Option<i32>>(1), None);
    assert!(row.try_get::<_, Option<std::time::SystemTime>>(2).unwrap().is_none());

    // a database that cannot be reached
    let nowhere = StoreConfig::new("host=127.0.0.1 port=1 user=nobody dbname=nothing connect_timeout=2").unwrap();
    match Store::connect(nowhere, store.catalogue().clone()).await {
        Err(e @ Error::Database { sqlstate: None, .. }) => assert_eq!(e.http_status(), 503),
        other => panic!("{:?}", other.err()),
    }
    assert!(matches!(StoreConfig::new("port=notanumber"), Err(Error::Invalid(_))));
}

#[tokio::test(flavor = "multi_thread")]
async fn a_database_of_another_catalogue_is_refused() {
    let Some((config, _)) = common::installed("other_catalogue", common::library("ptm")) else { return };
    let plead = Catalogue::from_json(&common::library("plead").unwrap().descriptor).unwrap();
    match Store::connect(config.clone(), plead.clone()).await {
        Err(Error::Catalogue(m)) => assert!(m.contains("is not installed"), "{m}"),
        other => panic!("{:?}", other.err()),
    }
    // the right functions, but not as the descriptor says: a parameter of another type
    let cluster = common::cluster().unwrap();
    cluster.create("changed_catalogue");
    // installed by hand, as an administrator does with psql
    cluster.script("changed_catalogue", &common::utils_sql());
    cluster.script("changed_catalogue", &common::library("plead").unwrap().sql);
    // and the rest, which no script has: what the Java service installs when it starts
    common::install(&StoreConfig::new(&cluster.connection("changed_catalogue")).unwrap(), &plead, "");
    let mut changed = plead;
    let Some(Template::Simple(training)) = changed.templates.get_mut(&format!("{PLEAD}PleadTraining")) else { panic!() };
    training.variables.iter_mut().find(|v| v.name == "path").unwrap().sql_type = "INT".into();
    match Store::connect(StoreConfig::new(&cluster.connection("changed_catalogue")).unwrap(), changed).await {
        Err(Error::Catalogue(m)) => assert!(m.contains("insert_plead_training") && m.contains("is not the one of the descriptor") && !m.contains("not installed"), "{m}"),
        other => panic!("{:?}", other.err()),
    }
}

#[tokio::test(flavor = "multi_thread")]
async fn a_failure_after_the_insert_leaves_nothing() {
    let Some((store, _)) = open("nothing_left", "plead").await else { return };
    let client = common::client("nothing_left").await;
    let by = Submission::by("joe");
    store.record_json(&transforming(1), &by).await.unwrap();
    let before = (common::count(&client, "plead_transforming").await, common::count(&client, "record_index").await, common::count(&client, "file").await);

    // PostgreSQL stores this time, and the store refuses to hash it: the insert has happened, and is undone
    let mut far = transforming(2);
    far["time"] = json!("12000-01-01T00:00:00Z");
    assert!(matches!(store.record_json(&far, &by.clone().key("far")).await, Err(Error::Unsupported(_))));
    assert!(matches!(store.record_json(&composite(vec![shared(transforming(3), -1), shared(far.clone(), -2)]), &by).await, Err(Error::Unsupported(_))));
    assert_eq!(Error::Unsupported(String::new()).http_status(), 501);
    let after = (common::count(&client, "plead_transforming").await, common::count(&client, "record_index").await, common::count(&client, "file").await);
    assert_eq!(before, after);
    assert_eq!(common::count(&client, "plead_transforming_composite").await, 0);
    assert_eq!(common::count(&client, "plead_transforming_composite_linker").await, 0);
    // the key of the submission that failed is free
    assert!(!store.record_json(&transforming(4), &by.clone().key("far")).await.unwrap().replayed);

    // a transaction: all or nothing
    let mut transaction = store.begin().await.unwrap();
    let first = transaction.record_json(&transforming(5), &by).await.unwrap();
    assert!(matches!(transaction.record_json(&far, &by).await, Err(Error::Unsupported(_))));
    let third = transaction.record_json(&transforming(6), &by).await.unwrap(); // it goes on after a record that failed
    assert_eq!(common::count(&client, "plead_transforming").await, after.0 + 1, "nothing is seen before the commit");
    transaction.commit().await.unwrap();
    assert_eq!(common::count(&client, "plead_transforming").await, after.0 + 3);
    assert!(third.id > first.id);

    let mut transaction = store.begin().await.unwrap();
    transaction.record_json(&transforming(7), &by).await.unwrap();
    drop(transaction);
    let mut transaction = store.begin().await.unwrap();
    transaction.record_json(&transforming(8), &by).await.unwrap();
    transaction.rollback().await.unwrap();
    store.record_json(&transforming(9), &by).await.unwrap();
    assert_eq!(common::count(&client, "plead_transforming").await, after.0 + 4);
}

#[tokio::test(flavor = "multi_thread")]
async fn the_same_key_from_twenty_connections_makes_one_record() {
    let Some((config, catalogue)) = common::installed("twenty", common::library("plead")) else { return };
    let store = Store::connect(config.connections(20), catalogue).await.unwrap();
    let client = common::client("twenty").await;
    for round in 0..5 {
        let key = format!("order-{round}");
        let tasks: Vec<_> = (0..20)
            .map(|_| {
                let (store, key) = (store.clone(), key.clone());
                tokio::spawn(async move { store.record_json(&transforming(round), &Submission::by("joe").key(key)).await })
            })
            .collect();
        let mut answers = Vec::new();
        for task in tasks {
            answers.push(task.await.unwrap().unwrap_or_else(|e| panic!("{e}")));
        }
        assert_eq!(answers.iter().filter(|a| !a.replayed).count(), 1, "one submission records");
        let first = answers.iter().find(|a| !a.replayed).unwrap();
        for a in &answers {
            assert_eq!((&a.outputs, a.id, &a.hash), (&first.outputs, first.id, &first.hash));
        }
        assert_eq!(common::count(&client, "plead_transforming").await, round + 1);
        assert_eq!(common::count(&client, "record_index").await, round + 1);
    }
}

#[tokio::test(flavor = "multi_thread")]
async fn a_composite_of_ten_thousand_elements_is_answered_in_the_order_sent() {
    let Some((store, _)) = open("ten_thousand", "plead").await else { return };
    let client = common::client("ten_thousand").await;
    const N: i64 = 10_000;
    // tokens in an order that is not that of the elements, some repeated
    let elements: Vec<Json> = (0..N)
        .map(|k| {
            let mut e = transforming(k);
            e["transformed_file"] = json!(-1 - (k * 7919) % 5000);
            e["transforming"] = json!(-1 - (k * 104_729) % 300);
            e
        })
        .collect();
    let started = std::time::Instant::now();
    let recorded = store.record_json(&composite(elements.clone()), &Submission::by("joe").key("big")).await.unwrap();
    eprintln!("[provstore tests] a composite of {N} elements: {:?}", started.elapsed());
    let answered = recorded.outputs["__elements"].as_array().unwrap();
    assert_eq!(answered.len() as i64, N);
    // the k-th answer is for the k-th element: its row has the k-th element's n_rows
    let rows = client.query("SELECT id, n_rows, transformed_file, transforming FROM plead_transforming", &[]).await.unwrap();
    let by_id: std::collections::HashMap<i32, (i32, i32, i32)> = rows.iter().map(|r| (r.get(0), (r.get(1), r.get(2), r.get(3)))).collect();
    let mut files = std::collections::HashMap::new();
    for (k, a) in answered.iter().enumerate() {
        let (n_rows, file, activity) = by_id[&(a["ID"].as_i64().unwrap() as i32)];
        assert_eq!(n_rows as usize, k, "the answer {k} is for the element {n_rows}");
        assert_eq!((json!(file), json!(activity)), (a["transformed_file"].clone(), a["transforming"].clone()));
        // equal tokens, one identifier; other tokens, another
        let token = elements[k]["transformed_file"].as_i64().unwrap();
        assert_eq!(*files.entry(token).or_insert(file), file);
    }
    assert_eq!(files.len(), 5000);
    assert_eq!(files.values().collect::<std::collections::HashSet<_>>().len(), 5000);
    assert_eq!(common::count(&client, "record_index").await, N + 1);

    // sent again under its key: nothing more, and the same answer
    let again = store.record_json(&composite(elements.clone()), &Submission::by("joe").key("big")).await.unwrap();
    assert!(again.replayed && !again.differs);
    // (the answer to a key used again has the elements only, without their number, their template and their class: as in the Java store)
    assert_eq!(again.outputs, json!({"isA": recorded.outputs["isA"], "ID": recorded.id, "__elements": recorded.outputs["__elements"]}));
    assert_eq!((again.id, &again.hash), (recorded.id, &recorded.hash));
    // sent again with one value of one element changed: the first answer, and the store says so
    let mut changed = elements.clone();
    changed[7777]["path"] = json!("/elsewhere");
    let other = store.record_json(&composite(changed), &Submission::by("joe").key("big")).await.unwrap();
    assert!(other.replayed && other.differs);
    assert_eq!(other.outputs, again.outputs);
    assert_eq!(common::count(&client, "plead_transforming").await, N);
    // sent again with another number of elements: refused
    match store.record_json(&composite(elements[..N as usize - 1].to_vec()), &Submission::by("joe").key("big")).await {
        Err(e @ Error::ReshapedResend(_)) => {
            assert_eq!(e.http_status(), 409);
            assert!(e.to_string().contains("10000 element(s); this resend carries 9999"), "{e}");
        }
        other => panic!("{other:?}"),
    }
    // the key of a composite, on a simple record: refused too
    assert!(matches!(store.record_json(&transforming(1), &Submission::by("joe").key("big")).await, Err(Error::ReshapedResend(_))));
    assert_eq!(common::count(&client, "plead_transforming").await, N);
}

#[tokio::test(flavor = "multi_thread")]
async fn a_key_answers_as_the_first_time_and_a_keyless_submission_records_again() {
    let Some((store, _)) = open("keys", "plead").await else { return };
    let client = common::client("keys").await;
    let first = store.record_json(&transforming(1), &Submission::by("joe").key("k")).await.unwrap();
    // the same key with other values: the first answer, as the Java store
    let second = store.record_json(&transforming(2), &Submission::by("joe").key("k")).await.unwrap();
    assert!(second.replayed && !first.replayed);
    assert!(second.differs, "the store says that the values are not those of the record");
    // the same key with the same values, the time written with another offset: nothing differs
    let mut same = transforming(1);
    same["time"] = json!("2024-03-01T11:20:30+01:00");
    let third = store.record_json(&same, &Submission::by("joe").key("k")).await.unwrap();
    assert!(third.replayed && !third.differs);
    assert_eq!((&second.outputs, &second.hash), (&first.outputs, &first.hash));
    assert_eq!(common::count(&client, "plead_transforming").await, 1);
    // without a key, each submission is a record
    let a = store.record_json(&transforming(1), &Submission::by("joe")).await.unwrap();
    let b = store.record_json(&transforming(1), &Submission::by("joe")).await.unwrap();
    assert_ne!(a.id, b.id);
    assert_ne!(a.hash, b.hash, "the identifier is hashed with the line");
    // in one transaction, the second use of a key answers as the first
    let mut transaction = store.begin().await.unwrap();
    let x = transaction.record_json(&transforming(3), &Submission::by("joe").key("in")).await.unwrap();
    let y = transaction.record_json(&transforming(3), &Submission::by("joe").key("in")).await.unwrap();
    transaction.commit().await.unwrap();
    assert!(y.replayed && x.id == y.id);
    assert_eq!(common::count(&client, "plead_transforming").await, 4);
}

/// The privacy test catalogue of the compiler (T31, case C1): a transient variable, which is neither stored nor in the line, and
/// pseudonyms, whose form the table checks. Its identifiers are texts.
#[tokio::test(flavor = "multi_thread")]
async fn a_transient_value_is_not_stored_and_a_pseudonym_is_checked() {
    // The test catalogue declares no table for its activity, so its SQL is not whole: the compiler's own test creates the table, and
    // uses the simple template only, whose SQL runs. Here too: the composite is left out of the catalogue.
    let (Some(generated), Some(cluster)) = (common::privacy_case("C1"), common::cluster()) else { return };
    cluster.create("privacy");
    cluster.sql("privacy", "CREATE TABLE approving (ID SERIAL PRIMARY KEY)");
    cluster.script("privacy", &common::utils_sql());
    cluster.script_as_far_as_it_goes("privacy", &generated.sql);
    let mut catalogue = Catalogue::from_json(&generated.descriptor).unwrap();
    catalogue.templates.remove("t31.ApprovalComposite").expect("the composite of the test catalogue");
    common::install(&StoreConfig::new(&cluster.connection("privacy")).unwrap(), &catalogue, "");
    let store = Store::connect(StoreConfig::new(&cluster.connection("privacy")).unwrap(), catalogue).await.unwrap();
    let client = common::client("privacy").await;
    let approval = json!({"isA": "t31.Approval", "approver": "7", "approver_name": "Ada Lovelace", "approver_ref": "hr:e/1234", "order": "17",
                          "order_note": "seen by \u{27e8}person hr:e/1234\u{27e9}, twice", "customer_hash": format!("crm:{}", "ab".repeat(32))});
    let recorded = store.record_json(&approval, &Submission::by("joe")).await.unwrap();
    let row = client.query_one("SELECT approver_name, approver_ref, _order, approving FROM approval WHERE id = $1", &[&recorded.id]).await.unwrap();
    assert_eq!(row.get::<_, Option<String>>(0), None, "the name is not stored");
    assert_eq!((row.get::<_, String>(1).as_str(), row.get::<_, String>(2).as_str()), ("hr:e/1234", "17"));
    let approving: String = row.get(3);
    assert_eq!(recorded.outputs, json!({"isA": "t31.Approval", "ID": recorded.id, "approving": approving}));
    // the line has an empty field where the name would be, and the note, which has a comma, in quotes
    let expected = format!("t31.Approval,{approving},7,,hr:e/1234,17,\"seen by \u{27e8}person hr:e/1234\u{27e9}, twice\",crm:{}", "ab".repeat(32));
    assert_eq!(recorded.hash.unwrap(), line::hash_simple(recorded.id, &expected).hash);
    assert!(!format!("{:?}", client.query("SELECT to_jsonb(t)::text, hash::text FROM approval t, record_index", &[]).await.unwrap().iter().map(|r| (r.get::<_, String>(0), r.get::<_, Option<String>>(1))).collect::<Vec<_>>()).contains("Lovelace"));

    // the approval used the order, and was associated with the approver: identifiers that this catalogue has as texts
    let usage: (i32, i32, String) = {
        let r = client.query_one("SELECT activity, entity, entity_rel FROM __prov_usage", &[]).await.unwrap();
        (r.get(0), r.get(1), r.get(2))
    };
    assert_eq!(usage, (approving.parse().unwrap(), 17, "order_record".to_string()));
    let mut named = approval.clone();
    named["approver"] = json!("agent-7");
    match store.record_json(&named, &Submission::by("joe")).await {
        Err(Error::Invalid(m)) => assert_eq!(m, "The variable approver is an end of a relation, in a record of template approval: its value must be an integer, and is \"agent-7\""),
        other => panic!("{other:?}"),
    }
    // a value in clear where a pseudonym must be: the table refuses, and the store says the bean is invalid
    let mut clear = approval.clone();
    clear["approver_ref"] = json!("Ada Lovelace");
    match store.record_json(&clear, &Submission::by("joe")).await {
        Err(Error::Invalid(m)) => assert!(m.contains("approver_ref"), "{m}"),
        other => panic!("{other:?}"),
    }
    assert_eq!(common::count(&client, "approval").await, 1);
    let names: i64 = client.query_one("SELECT count(*) FROM approval WHERE approver_name IS NOT NULL", &[]).await.unwrap().get(0);
    assert_eq!(names, 0);
}

#[tokio::test(flavor = "multi_thread")]
async fn five_hundred_records() {
    let Some((store, _)) = open("five_hundred", "plead").await else { return };
    let started = std::time::Instant::now();
    for n in 0..500 {
        store.record_json(&transforming(n), &Submission::by("joe")).await.unwrap();
    }
    let one_by_one = started.elapsed();
    let started = std::time::Instant::now();
    let tasks: Vec<_> = (0..500)
        .map(|n| {
            let store = store.clone();
            tokio::spawn(async move { store.record_json(&transforming(n), &Submission::by("joe")).await.map(|r| r.id) })
        })
        .collect();
    let mut ids = std::collections::HashSet::new();
    for task in tasks {
        ids.insert(task.await.unwrap().unwrap());
    }
    assert_eq!(ids.len(), 500);
    eprintln!("[provstore tests] 500 records, each in its transaction: one after the other {one_by_one:?}, on 8 connections {:?}", started.elapsed());
}

#[test]
fn a_program_that_is_not_asynchronous_records() {
    let Some((config, catalogue)) = common::installed("blocking", common::library("plead")) else { return };
    let store = provstore::blocking::Store::connect(config, catalogue).unwrap();
    let recorded = store.record_json(&transforming(1), &Submission::by("joe")).unwrap();
    assert!(recorded.id > 0 && !recorded.replayed);
    // from several threads
    let threads: Vec<_> = (0..4).map(|n| { let store = store.clone(); std::thread::spawn(move || store.record_json(&transforming(n), &Submission::by("joe")).unwrap().id) }).collect();
    let ids: std::collections::HashSet<i32> = threads.into_iter().map(|t| t.join().unwrap()).collect();
    assert_eq!(ids.len(), 4);
    // several beans, all or none
    let mut wrong = transforming(3);
    wrong["n_rows"] = json!("many");
    assert!(store.record_all_json(&[transforming(2), wrong], &Submission::by("joe")).is_err());
    assert_eq!(store.record_all_json(&[transforming(2), transforming(3)], &Submission::by("joe")).unwrap().len(), 2);
    // as a Recorder, which a catalogue's StoreProcessor takes
    let mut recorder = store.recorder("ann");
    let outputs = provstore_api::Recorder::record_json(&mut recorder, transforming(4)).unwrap();
    assert!(outputs["ID"].as_i64().unwrap() > recorded.id as i64);
    assert!(provstore_api::Recorder::record_json(&mut recorder, json!({"isA": "nothing"})).unwrap_err().to_string().contains("no template nothing"));
}
