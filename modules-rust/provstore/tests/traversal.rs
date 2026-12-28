//! Traversals: what the answers say, on a chain made here. The same traversals are compared with the Java store's in
//! `conformance.rs`.

mod common;

use provstore::{Bounds, Error, Node, Store, Submission};
use serde_json::{json, Value as Json};

const T: &str = "org.openprovenance.prov.template.library.plead.PleadTransforming";

/// A transformation of a file; the file it makes is the answer's `transformed_file`.
async fn transform(store: &Store, file: i64, principal: &str) -> (i32, i64) {
    let record = json!({"isA": T, "filename": "f.csv", "file": file, "method": 12, "engineer": 14, "path": "/data"});
    let answer = store.record_json(&record, &Submission::by(principal)).await.unwrap();
    (answer.id, answer.outputs["transformed_file"].as_i64().unwrap())
}

#[tokio::test(flavor = "multi_thread")]
async fn a_chain_backward_forward_and_between() {
    let Some((config, catalogue)) = common::installed("walks", common::library("plead")) else { return };
    let store = Store::connect(config.readers(["rita"]), catalogue).await.unwrap();
    // five transformations, each of the file that the one before made; the fourth is ann's
    let mut records = Vec::new();
    let mut file = 100_000;
    for k in 0..5 {
        let (id, made) = transform(&store, file, if k == 3 { "ann" } else { "joe" }).await;
        records.push(id);
        file = made;
    }
    let node = |k: usize, property: &str| Node::new(T, records[k], property);
    let pairs = |edges: &[provstore::Edge]| -> Vec<(i32, i32)> { edges.iter().map(|e| (e.in_id, e.out_id)).collect() };
    let derivations = Bounds::default();
    assert_eq!(derivations, Bounds { relations: Some(vec![9]), max_depth: Some(100), max_nodes: Some(2000) });

    // backward from the last file: each record used the file that the record before made
    let back = store.backward(&node(4, "transformed_file"), &derivations, "rita").await.unwrap();
    assert!(!back.truncated);
    assert_eq!(pairs(&back.edges), [(records[1], records[0]), (records[2], records[1]), (records[3], records[2]), (records[4], records[3])]);
    let edge = &back.edges[3];
    assert_eq!((edge.in_template.as_deref(), edge.in_property.as_deref(), edge.out_template.as_deref(), edge.out_property.as_deref()), (Some(T), Some("file"), Some(T), Some("transformed_file")));
    assert_eq!(edge.in_type.as_deref(), Some("None1"), "plead has no semantic types");
    assert_eq!(
        serde_json::to_value(edge).unwrap().as_object().unwrap().keys().collect::<Vec<_>>(),
        ["in_id", "in_property", "in_template", "in_type", "out_id", "out_property", "out_template", "out_type"]
    );
    // forward from the first file: the same connections, each still from the record that used to the record that made
    let ahead = store.forward(&node(0, "transformed_file"), &derivations, "rita").await.unwrap();
    assert_eq!(ahead.edges, back.edges);
    // between the second and the fourth
    let between = store.slice(&node(1, "transformed_file"), &node(3, "transformed_file"), &derivations, "rita").await.unwrap();
    assert_eq!(pairs(&between.edges), [(records[2], records[1]), (records[3], records[2])]);
    assert_eq!(store.slice(&node(3, "transformed_file"), &node(1, "transformed_file"), &derivations, "rita").await.unwrap().edges, []);

    // a bound cuts the walk, and the answer says so
    let two = Bounds { max_depth: Some(2), ..Bounds::default() };
    let cut = store.backward(&node(4, "transformed_file"), &two, "rita").await.unwrap();
    assert!(cut.truncated);
    assert_eq!(pairs(&cut.edges), [(records[3], records[2]), (records[4], records[3])]);
    let few = Bounds { max_nodes: Some(2), ..Bounds::default() };
    let cut = store.backward(&node(4, "transformed_file"), &few, "rita").await.unwrap();
    assert!(cut.truncated && cut.edges.len() < 4);
    let unbounded = Bounds { relations: None, max_depth: None, max_nodes: None };
    let everything = store.backward(&node(4, "transformed_file"), &unbounded, "rita").await.unwrap();
    assert!(!everything.truncated && everything.edges.len() >= 4);
    // by a relation that no record of the chain has, and by none: nothing
    for relations in [vec![17], vec![]] {
        let none = Bounds { relations: Some(relations), ..Bounds::default() };
        assert_eq!(store.backward(&node(4, "transformed_file"), &none, "rita").await.unwrap().edges, []);
    }

    // who made the records sees the connections between them: joe not those that touch the fourth record, ann none (she has one)
    let joe = store.backward(&node(4, "transformed_file"), &derivations, "joe").await.unwrap();
    assert_eq!(pairs(&joe.edges), [(records[1], records[0]), (records[2], records[1])]);
    assert_eq!(store.backward(&node(4, "transformed_file"), &derivations, "ann").await.unwrap().edges, []);
    assert_eq!(store.forward(&node(0, "transformed_file"), &derivations, "zoe").await.unwrap().edges, []);
    // and the cut is said to all
    assert!(store.backward(&node(4, "transformed_file"), &two, "zoe").await.unwrap().truncated);
    // a grant of the fourth record to joe
    let client = common::client("walks").await;
    client.execute("INSERT INTO access_control(record, authorized) SELECT id, 'joe' FROM record_index WHERE table_name = 'plead_transforming' AND key = $1", &[&records[3]]).await.unwrap();
    assert_eq!(store.backward(&node(4, "transformed_file"), &derivations, "joe").await.unwrap().edges.len(), 4);

    // what is not a traversal
    let refused = |r: provstore::Result<provstore::Traversal>| matches!(r, Err(Error::Invalid(_)));
    assert!(matches!(store.backward(&Node::new("org.example.Nothing", 1, "file"), &derivations, "joe").await, Err(Error::UnknownTemplate(_))));
    assert!(refused(store.backward(&node(4, "filename"), &derivations, "joe").await), "a variable that is not a node");
    assert!(refused(store.backward(&node(4, "file; DROP TABLE record_index"), &derivations, "joe").await));
    assert!(refused(store.backward(&Node::new("org.openprovenance.prov.template.library.plead.PleadTransformingComposite", 1, "file"), &derivations, "joe").await));
    assert!(refused(store.backward(&node(4, "file"), &Bounds { max_depth: Some(0), ..Bounds::default() }, "joe").await));
    assert!(refused(store.backward(&node(4, "file"), &Bounds { max_nodes: Some(-1), ..Bounds::default() }, "joe").await));
    assert!(refused(store.backward(&node(4, "file"), &Bounds { relations: Some(vec![22]), ..Bounds::default() }, "joe").await));
    // from a record that does not exist: nothing
    assert_eq!(store.backward(&Node::new(T, 999_999, "file"), &derivations, "rita").await.unwrap().edges, []);
    assert!(common::count(&client, "record_index").await >= 5);
}

#[test]
fn a_program_that_is_not_asynchronous_traverses() {
    let Some((config, catalogue)) = common::installed("walks_blocking", common::library("plead")) else { return };
    let store = provstore::blocking::Store::connect(config, catalogue).unwrap();
    let record = |file: i64| -> Json { json!({"isA": T, "filename": "f.csv", "file": file, "method": 12, "engineer": 14, "path": "/data"}) };
    let first = store.record_json(&record(100_000), &Submission::by("joe")).unwrap();
    let second = store.record_json(&record(first.outputs["transformed_file"].as_i64().unwrap()), &Submission::by("joe")).unwrap();
    let (up, down) = (Node::new(T, first.id, "transformed_file"), Node::new(T, second.id, "transformed_file"));
    assert_eq!(store.backward(&down, &Bounds::default(), "joe").unwrap().edges.len(), 1);
    assert_eq!(store.forward(&up, &Bounds::default(), "joe").unwrap().edges.len(), 1);
    assert_eq!(store.slice(&up, &down, &Bounds::default(), "joe").unwrap().edges.len(), 1);
}
