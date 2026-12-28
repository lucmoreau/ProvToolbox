//! Reading records, with the principal. What the Java store answers to the same questions is compared in `conformance.rs`; here,
//! what the answers say.

mod common;

use provstore::{Error, Search, Store, Submission};
use serde_json::{json, Value as Json};

const PLEAD: &str = "org.openprovenance.prov.template.library.plead.";

fn transforming(n: i64) -> Json {
    json!({"isA": format!("{PLEAD}PleadTransforming"), "filename": format!("f{n}, v2.csv"), "file": 11, "method": 12, "engineer": 14,
           "n_rows": n, "path": "/data", "time": "2024-03-01T10:20:30.5+01:00"})
}

#[tokio::test(flavor = "multi_thread")]
async fn a_record_is_read_by_those_who_may() {
    let Some((config, catalogue)) = common::installed("reading", common::library("plead")) else { return };
    let store = Store::connect(config.readers(["rita"]), catalogue).await.unwrap();
    let client = common::client("reading").await;
    let t = format!("{PLEAD}PleadTransforming");
    let made = store.record_json(&transforming(3), &Submission::by("joe")).await.unwrap();

    let read = store.get(&t, made.id, "joe").await.unwrap().unwrap();
    assert_eq!((read.template.as_str(), read.id, read.records.len()), (t.as_str(), made.id, 1));
    let record = &read.records[0];
    // its values by variable: what was sent, what the store allocated, a time as an instant, nothing as null
    assert_eq!(record.values["filename"], "f3, v2.csv");
    assert_eq!(record.values["n_rows"], 3);
    assert_eq!(record.values["time"], "2024-03-01T09:20:30.500Z");
    assert_eq!(record.values["transformed_file"], made.outputs["transformed_file"]);
    assert_eq!(record.values["organization"], Json::Null);
    assert_eq!(record.values["n_cols"], Json::Null);
    assert_eq!(record.values.len(), 13);
    // its line is what its hash covers
    assert_eq!(record.line, format!("{t},{},\"f3, v2.csv\",11,12,,14,{},3,,/data,2024-03-01T09:20:30.500Z,,", made.outputs["transformed_file"], made.outputs["transforming"]));
    assert_eq!(read.csv(), format!("{}\n", record.line));
    let verification = store.verify(&t, made.id, "joe").await.unwrap().unwrap();
    assert!(verification.intact());
    assert_eq!((Some(&verification.computed), verification.csv), (made.hash.as_ref(), format!("{},{}", made.id, record.line)));
    assert_eq!(store.hash(&t, made.id, "joe").await.unwrap(), made.hash);

    // a stranger: as if there were no such record; and no such record: the same
    assert_eq!(store.get(&t, made.id, "zoe").await.unwrap(), None);
    assert_eq!(store.get(&t, 999, "joe").await.unwrap(), None);
    assert_eq!(store.verify(&t, made.id, "zoe").await.unwrap(), None);
    assert_eq!(store.hash(&t, made.id, "zoe").await.unwrap(), None);
    // the reader reads it, and verifies it against nothing: the hash kept is that of who made the record
    assert_eq!(store.get(&t, made.id, "rita").await.unwrap(), Some(read.clone()));
    let by_reader = store.verify(&t, made.id, "rita").await.unwrap().unwrap();
    assert_eq!((by_reader.kept, by_reader.computed), (None, verification.computed));
    // a grant
    client.execute("INSERT INTO access_control(record, authorized) SELECT id, 'bob' FROM record_index WHERE table_name = 'plead_transforming' AND key = $1", &[&made.id]).await.unwrap();
    assert_eq!(store.get(&t, made.id, "bob").await.unwrap(), Some(read));
    assert_eq!(store.get(&t, made.id, "zoe").await.unwrap(), None);

    // a composite: its elements in the order sent, for who made it
    let elements: Vec<Json> = (0..5).map(|k| { let mut e = transforming(100 + k); e["transformed_file"] = json!(-1 - (4 - k)); e["transforming"] = json!(-1); e }).collect();
    let c = format!("{PLEAD}PleadTransformingComposite");
    let composite = store.record_json(&json!({"isA": c, "__elements": elements}), &Submission::by("ann")).await.unwrap();
    let read = store.get(&c, composite.id, "ann").await.unwrap().unwrap();
    assert_eq!(read.records.iter().map(|r| r.values["n_rows"].as_i64().unwrap()).collect::<Vec<_>>(), [100, 101, 102, 103, 104]);
    assert!(read.records.iter().all(|r| r.template == t));
    assert_eq!(read.csv().lines().count(), 5);
    assert!(store.verify(&c, composite.id, "ann").await.unwrap().unwrap().intact());
    assert_eq!(store.get(&c, composite.id, "joe").await.unwrap(), None);
    // each element is a record too
    let element = composite.outputs["__elements"][2]["ID"].as_i64().unwrap() as i32;
    assert_eq!(store.get(&t, element, "ann").await.unwrap().unwrap().records[0].values["n_rows"], 102);
    assert!(store.verify(&t, element, "ann").await.unwrap().unwrap().intact());

    // what is not a question
    assert!(matches!(store.get("org.example.Nothing", 1, "joe").await, Err(Error::UnknownTemplate(_))));
    assert!(matches!(store.recent("plead_transforming; DROP TABLE record_index", 0, "joe").await, Err(Error::Invalid(_))));
    assert!(matches!(store.recent("record_index", 0, "joe").await, Err(Error::Invalid(_))));
    assert!(matches!(store.mentioning("record_index", 1, None, "joe").await, Err(Error::Invalid(_))));
    let nowhere = Search { base_relation: "pg_user".into(), ..Search::default() };
    assert!(matches!(store.search(&nowhere, "joe", false).await, Err(Error::Invalid(_))));
    let no_date = Search { base_relation: "file".into(), from_date: Some("yesterday's lunch".into()), ..Search::default() };
    assert!(matches!(store.search(&no_date, "joe", false).await, Err(Error::Invalid(_))));
}

#[tokio::test(flavor = "multi_thread")]
async fn the_latest_a_search_and_the_records_of_a_node() {
    let Some((config, catalogue)) = common::installed("finding", common::library("plead")) else { return };
    let store = Store::connect(config, catalogue).await.unwrap();
    let mut ids = Vec::new();
    for n in 0..6 {
        ids.push(store.record_json(&transforming(n), &Submission::by(if n == 4 { "ann" } else { "joe" })).await.unwrap());
    }
    let of_joe: Vec<i32> = ids.iter().enumerate().filter(|(n, _)| *n != 4).map(|(_, r)| r.id).rev().collect();
    assert_eq!(store.recent("plead_transforming", 0, "joe").await.unwrap(), of_joe);
    assert_eq!(store.recent("plead_transforming", 2, "joe").await.unwrap(), of_joe[..2]);
    assert_eq!(store.recent("plead_transforming", 0, "ann").await.unwrap(), [ids[4].id]);
    let rows = store.recent_records("plead_transforming", 2, "joe").await.unwrap();
    assert_eq!(rows.iter().map(|r| r.record.id).collect::<Vec<_>>(), of_joe[..2]);
    let row = rows[0].row();
    assert_eq!((&row["id"], &row["table_name"], &row["n_rows"], &row["time"], &row["_end"]), (&json!(of_joe[0]), &json!("plead_transforming"), &json!(5), &json!(1_709_284_830_500_i64), &Json::Null));

    // the records that have a file, the latest first: each record has the file it made, and the file 11 that it used
    let files = Search { base_relation: "file".into(), ..Search::default() };
    let found = store.search(&files, "joe", false).await.unwrap();
    assert_eq!(found.len(), 5, "one entry for each record of joe: the files it made; the file 11 is not a node of the store");
    assert!(found.windows(2).all(|w| w[0].created_at >= w[1].created_at));
    assert!(found.iter().all(|e| e.table_name == "plead_transforming" && e.principal.as_deref() == Some("joe") && e.hash.is_some() && e.authorized.as_deref() == Some(&[][..])));
    assert_eq!(store.search(&Search { limit: Some(2), ..files.clone() }, "joe", false).await.unwrap(), found[..2]);
    assert_eq!(store.search(&files, "zoe", false).await.unwrap(), []);
    // the records that mention a node: the file that the first record made
    let file = ids[0].outputs["transformed_file"].as_i64().unwrap() as i32;
    let mentions = store.mentioning("file", file, None, "joe").await.unwrap();
    assert_eq!(mentions.len(), 1);
    assert_eq!((mentions[0].key, mentions[0].table_name.as_str(), mentions[0].property.as_deref(), mentions[0].id), (ids[0].id, "plead_transforming", Some("transformed_file"), file));
    assert_eq!(store.mentioning("file", file, None, "ann").await.unwrap(), []);
    assert_eq!(serde_json::to_value(&mentions[0]).unwrap().as_object().unwrap().keys().collect::<Vec<_>>(), ["base_relation", "created_at", "id", "key", "property", "table_name"]);
}

#[test]
fn a_program_that_is_not_asynchronous_reads() {
    let Some((config, catalogue)) = common::installed("blocking_reads", common::library("plead")) else { return };
    let store = provstore::blocking::Store::connect(config, catalogue).unwrap();
    let made = store.record_json(&transforming(1), &Submission::by("joe")).unwrap();
    let t = format!("{PLEAD}PleadTransforming");
    assert_eq!(store.get(&t, made.id, "joe").unwrap().unwrap().records[0].values["n_rows"], 1);
    assert_eq!(store.recent("plead_transforming", 0, "joe").unwrap(), [made.id]);
    assert_eq!(store.recent_records("plead_transforming", 0, "joe").unwrap().len(), 1);
    assert!(store.verify(&t, made.id, "joe").unwrap().unwrap().intact());
    assert_eq!(store.hash(&t, made.id, "joe").unwrap(), made.hash);
    assert_eq!(store.search(&Search { base_relation: "activity".into(), ..Search::default() }, "joe", true).unwrap().len(), 1);
    assert_eq!(store.mentioning("activity", made.outputs["transforming"].as_i64().unwrap() as i32, Some(10), "joe").unwrap().len(), 1);
}
