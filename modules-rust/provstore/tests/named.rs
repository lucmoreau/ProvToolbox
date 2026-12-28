//! Named queries: the files of a path, their parameters, and what is refused. The answers themselves are compared with the Java
//! store's, character for character, in `conformance.rs`.

mod common;

use provstore::named::parameters;
use provstore::{Cell, Error, Store, Submission};
use serde_json::{json, Map};
use std::path::PathBuf;

fn directory(name: &str, files: &[(&str, &str)]) -> PathBuf {
    let directory = PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join(name);
    let _ = std::fs::remove_dir_all(&directory);
    std::fs::create_dir_all(&directory).unwrap();
    for (file, text) in files {
        std::fs::write(directory.join(file), text).unwrap();
    }
    directory
}

#[tokio::test(flavor = "multi_thread")]
async fn the_queries_of_a_path() {
    let Some((config, catalogue)) = common::installed("named", common::library("plead")) else { return };
    // without a path: no queries
    let without = Store::connect(config.clone(), catalogue.clone()).await.unwrap();
    assert_eq!(without.queries(), [] as [String; 0]);
    match without.query("rows", &Map::new()).await {
        Err(e @ Error::NoSuchQuery(_)) => assert_eq!((e.to_string().as_str(), e.http_status()), ("Query service is disabled", 404)),
        other => panic!("{other:?}"),
    }

    let first = directory(
        "queries_first",
        &[
            ("rows.sql", "-- :most default 2\n-- The rows of a table of records\nselect id, n_rows from plead_transforming where n_rows >= :least order by id limit :most"),
            ("who.sql", "select principal, count(*) n from record_index where principal = :who group by principal"),
            ("writes.sql", "insert into access_control(record, authorized) values (1, :who) returning id"),
            ("array.sql", "select array[1, 2] a"),
            ("temporary.sql", "-- Through a function that makes a temporary table\n-- @temporary-tables\nselect * from through_a_temporary_table(:n)"),
            ("undeclared.sql", "select * from through_a_temporary_table(:n)"),
            ("declared_writes.sql", "-- @temporary-tables\ninsert into access_control(record, authorized) values (1, :who) returning record"),
            ("times.sql", "select timestamp '2024-03-01 10:20:30.5' a, date '2024-03-01' b, date '1969-12-31' c"),
            ("notes.txt", "not a query"),
            (".hidden.sql", "select 1"),
        ],
    );
    let second = directory("queries_second", &[("rows.sql", "select 'the second' a"), ("only_second.sql", "select :x::int * 2 twice")]);
    std::fs::create_dir_all(first.join("directory.sql")).unwrap();
    let store = Store::connect(config.queries([first.clone(), PathBuf::from("/nowhere/at/all"), second]), catalogue).await.unwrap();
    assert_eq!(store.queries(), ["array", "declared_writes", "only_second", "rows", "temporary", "times", "undeclared", "who", "writes"]);
    for n in 0..5 {
        store.record_json(&json!({"isA": "org.openprovenance.prov.template.library.plead.PleadTransforming", "filename": "f.csv", "file": 11, "method": 12, "engineer": 14, "path": "/data", "n_rows": n * 10}), &Submission::by(if n == 0 { "ann" } else { "joe" })).await.unwrap();
    }

    // the first file of the name; its default, and a value in its place; a number where a number goes
    let rows = store.query("rows", &parameters([("least", json!(10))])).await.unwrap();
    assert_eq!(rows.columns, ["id", "n_rows"]);
    assert_eq!(rows.rows, [[Cell::Int(2), Cell::Int(10)], [Cell::Int(3), Cell::Int(20)]]);
    assert_eq!(rows.body(), "[[\"id\",\"n_rows\"],[2,10],[3,20]]");
    assert_eq!(rows.objects(), [json!({"id": 2, "n_rows": 10}), json!({"id": 3, "n_rows": 20})]);
    assert_eq!(store.query("rows", &parameters([("least", json!("10")), ("most", json!(10))])).await.unwrap().rows.len(), 4);
    assert_eq!(store.query("only_second", &parameters([("x", json!(21))])).await.unwrap().body(), "[[\"twice\"],[42]]");
    // again, from the text kept for it, and on other connections
    for _ in 0..20 {
        assert_eq!(store.query("rows", &parameters([("least", json!(30))])).await.unwrap().rows.len(), 2);
    }
    // a value is a value, whatever it holds
    for who in ["joe", "ann", "joe' OR '1'='1", "'; DELETE FROM record_index; --", ":who", "$1", "\\", ""] {
        let found = store.query("who", &parameters([("who", json!(who))])).await.unwrap();
        let expected = match who {
            "joe" => vec![vec![Cell::Text("joe".into()), Cell::Int(4)]],
            "ann" => vec![vec![Cell::Text("ann".into()), Cell::Int(1)]],
            _ => vec![],
        };
        assert_eq!(found.rows, expected, "{who}");
    }
    // a time without zone and a date are read as UTC
    assert_eq!(store.query("times", &Map::new()).await.unwrap().body(), "[[\"a\",\"b\",\"c\"],[1709288430500,1709251200000,-86400000]]");

    // what is refused, and how it is said
    for name in ["nothing", "../queries_second/only_second", "/etc/passwd", "", ".", "notes", "notes.txt", "directory"] {
        match store.query(name, &Map::new()).await {
            Err(e @ Error::NoSuchQuery(_)) => assert_eq!(e.to_string(), format!("Query not found: {name}.sql")),
            other => panic!("{name}: {other:?}"),
        }
    }
    // a parameter without value and without default: the text is not SQL, and the answer says which parameter
    match store.query("rows", &Map::new()).await {
        Err(Error::Invalid(m)) => assert!(m.ends_with("the query has :least, with no value given and no default declared"), "{m}"),
        other => panic!("{other:?}"),
    }
    // a value that is not of the type of its place
    match store.query("rows", &parameters([("least", json!("ten"))])).await {
        Err(Error::Invalid(m)) => assert!(m.contains("\"ten\""), "{m}"),
        other => panic!("{other:?}"),
    }
    assert!(matches!(store.query("rows", &parameters([("least", json!([1, 2]))])).await, Err(Error::Invalid(_))));
    // a query writes nothing
    let client = common::client("named").await;
    let before = common::count(&client, "access_control").await;
    match store.query("writes", &parameters([("who", json!("zoe"))])).await {
        Err(e @ Error::Unsupported(_)) => {
            let message = e.to_string();
            assert!(message.starts_with("the query writes tried to write (") && message.contains("read only") && message.contains("-- @temporary-tables"), "{message}");
            assert_eq!(e.http_status(), 501, "not an outage, which a client would meet again by sending again");
        }
        other => panic!("{other:?}"),
    }
    assert_eq!(common::count(&client, "access_control").await, before);
    // A query through a function that makes a temporary table (T74): PostgreSQL takes it for a write. Declared, the query is
    // answered; not declared, it is refused, and the refusal says how to declare it.
    client
        .batch_execute(
            "CREATE FUNCTION through_a_temporary_table(n int) RETURNS TABLE(i int) LANGUAGE plpgsql AS $$ BEGIN \
             CREATE TEMP TABLE made ON COMMIT DROP AS SELECT g AS i FROM generate_series(1, n) g; RETURN QUERY SELECT made.i FROM made ORDER BY 1; END $$",
        )
        .await
        .unwrap();
    for _ in 0..3 {
        // (again: the table of one asking is not in the way of the next, on the same connection or on another)
        assert_eq!(store.query("temporary", &parameters([("n", json!(2))])).await.unwrap().body(), "[[\"i\"],[1],[2]]");
    }
    match store.query("undeclared", &parameters([("n", json!(2))])).await {
        Err(e @ Error::Unsupported(_)) => assert!(e.to_string().starts_with("the query undeclared tried to write (") && e.to_string().contains("-- @temporary-tables"), "{e}"),
        other => panic!("{other:?}"),
    }
    // a query that declares temporary tables may write: what it wrote is answered, and does not stay
    let written = store.query("declared_writes", &parameters([("who", json!("zoe"))])).await.unwrap();
    assert_eq!(written.rows, [[Cell::Int(1)]]);
    assert_eq!(common::count(&client, "access_control").await, before);
    assert_eq!(store.query("rows", &parameters([("least", json!(10))])).await.unwrap().rows.len(), 2, "the connections are as they were");
    // a type that neither store answers
    match store.query("array", &Map::new()).await {
        Err(Error::Unsupported(m)) => assert_eq!(m, "the column a is of type _int4, which this store does not answer: convert it in the query, to text for instance"),
        other => panic!("{other:?}"),
    }
    // and the store is as well as before, on every connection
    for _ in 0..20 {
        assert_eq!(store.query("who", &parameters([("who", json!("joe"))])).await.unwrap().rows.len(), 1);
    }
    // a file changed is read again
    std::fs::write(first.join("rows.sql"), "select 'changed' a").unwrap();
    assert_eq!(store.query("rows", &Map::new()).await.unwrap().body(), "[[\"a\"],[\"changed\"]]");
}

#[test]
fn a_program_that_is_not_asynchronous_asks_a_named_query() {
    let Some((config, catalogue)) = common::installed("named_blocking", common::library("plead")) else { return };
    let queries = directory("queries_blocking", &[("one.sql", "select :x::int + 1 a")]);
    let store = provstore::blocking::Store::connect(config.queries([queries]), catalogue).unwrap();
    assert_eq!(store.queries(), ["one"]);
    assert_eq!(store.query("one", &parameters([("x", json!(1))])).unwrap().rows, [[Cell::Int(2)]]);
}
