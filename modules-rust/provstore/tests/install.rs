//! Installing a catalogue, the check made on opening, the rows of relations, and unique variables.

mod common;

use provstore::descriptor::Catalogue;
use provstore::{Error, Store, StoreConfig, Submission};
use serde_json::{json, Value as Json};

const PLEAD: &str = "org.openprovenance.prov.template.library.plead.";

fn transforming(n: i64) -> Json {
    json!({"isA": format!("{PLEAD}PleadTransforming"), "filename": format!("f{n}.csv"), "file": 11, "method": 12, "organization": 13, "engineer": 14,
           "n_rows": n, "n_cols": 7, "path": "/data", "time": "2024-03-01T10:20:30Z"})
}

/// The definitions of a database, and the number of rows of each of its tables.
async fn state(client: &tokio_postgres::Client) -> (Vec<String>, Vec<(String, i64)>) {
    let definitions = client
        .query(
            "SELECT 'function ' || p.proname || '(' || pg_get_function_arguments(p.oid) || ') ' || md5(p.prosrc) FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace WHERE n.nspname = 'public' \
             UNION ALL SELECT 'column ' || table_name || '.' || column_name || ' ' || data_type FROM information_schema.columns WHERE table_schema = 'public' \
             UNION ALL SELECT 'index ' || indexdef FROM pg_indexes WHERE schemaname = 'public' \
             UNION ALL SELECT 'constraint ' || conrelid::regclass || ' ' || conname || ' ' || pg_get_constraintdef(oid) FROM pg_constraint WHERE connamespace = 'public'::regnamespace \
             ORDER BY 1",
            &[],
        )
        .await
        .unwrap()
        .iter()
        .map(|r| r.get(0))
        .collect();
    let mut counts = Vec::new();
    for row in client.query("SELECT tablename::text FROM pg_tables WHERE schemaname = 'public' ORDER BY 1", &[]).await.unwrap() {
        let table: String = row.get(0);
        counts.push((table.clone(), common::count(client, &format!("\"{table}\"")).await));
    }
    (definitions, counts)
}

#[tokio::test(flavor = "multi_thread")]
async fn installing_twice_changes_nothing() {
    for name in ["plead", "ptm", "pg", "datatypes"] {
        let database = format!("twice_{name}");
        let Some((config, catalogue)) = common::installed(&database, common::library(name)) else { return };
        let sql = std::fs::read_to_string(common::library(name).unwrap().sql).unwrap();
        let client = common::client(&database).await;
        let store = Store::connect(config.clone(), catalogue.clone()).await.unwrap();
        if name == "plead" {
            for n in 0..3 {
                store.record_json(&transforming(n), &Submission::by("joe").key(format!("k{n}"))).await.unwrap();
            }
        }
        let before = state(&client).await;
        assert!(before.0.len() > 20 && before.1.iter().any(|(t, _)| t == "record_index"));
        Store::install(&config, &catalogue, &sql).await.unwrap();
        Store::install(&config, &catalogue, &sql).await.unwrap();
        assert_eq!(before, state(&client).await, "{name}");
        // what the Java service installs with psql-like scripts is what the store installs
        let cluster = common::cluster().unwrap();
        let by_hand = format!("by_hand_{name}");
        cluster.create(&by_hand);
        cluster.script(&by_hand, &common::utils_sql());
        cluster.script(&by_hand, &common::library(name).unwrap().sql);
        // (and beyond the scripts, the store installs what the Java service installs when it starts, for traversals: that is
        // compared with the Java service's own installation in conformance.rs)
        let for_traversals = |definition: &&String| ["travers", "backward_dispatch", "predecessor_table"].iter().any(|word| definition.contains(word));
        let without: Vec<&String> = before.0.iter().filter(|d| !for_traversals(d)).collect();
        assert_eq!(without, state(&common::client(&by_hand).await).await.0.iter().collect::<Vec<_>>(), "{name}");
        assert!(before.0.iter().filter(for_traversals).count() > 20, "{name}");
        if name == "plead" {
            // a store that was open during an installation goes on, and so does a key
            let again = store.record_json(&transforming(0), &Submission::by("joe").key("k0")).await.unwrap();
            assert!(again.replayed);
            store.record_json(&transforming(4), &Submission::by("joe")).await.unwrap();
            let composite = json!({"isA": format!("{PLEAD}PleadTransformingComposite"), "__elements": [{"isA": format!("{PLEAD}PleadTransforming"), "filename": "e", "file": 1, "transformed_file": -1, "transforming": -1}]});
            store.record_json(&composite, &Submission::by("joe")).await.unwrap();
            assert_eq!(common::count(&client, "plead_transforming").await, 5);
        }
    }
}

#[tokio::test(flavor = "multi_thread")]
async fn an_installation_that_fails_leaves_nothing() {
    let (Some(generated), Some(cluster)) = (common::library("plead"), common::cluster()) else { return };
    cluster.create("half");
    let config = StoreConfig::new(&cluster.connection("half")).unwrap();
    let catalogue = Catalogue::from_json(&generated.descriptor).unwrap();
    let sql = format!("{}\nCREATE TABLE half_way (x INT);\nSELECT this_function_does_not_exist();\n", std::fs::read_to_string(&generated.sql).unwrap());
    assert!(matches!(Store::install(&config, &catalogue, &sql).await, Err(Error::Database { sqlstate: Some(_), .. })));
    let client = common::client("half").await;
    let tables: i64 = client.query_one("SELECT count(*) FROM pg_tables WHERE schemaname = 'public'", &[]).await.unwrap().get(0);
    assert_eq!(tables, 0);
    // and an empty database is not a store
    match Store::connect(config, catalogue).await {
        Err(Error::Catalogue(m)) => assert!(m.contains("is not installed") && m.contains("the table record_index") && m.contains("the function insert_plead_transforming"), "{m}"),
        other => panic!("{:?}", other.err()),
    }
}

#[tokio::test(flavor = "multi_thread")]
async fn opening_an_incomplete_database_names_all_that_is_missing() {
    let Some((config, catalogue)) = common::installed("incomplete", common::library("plead")) else { return };
    let cluster = common::cluster().unwrap();
    cluster.sql("incomplete", "DROP TABLE __prov_usage; ALTER TABLE plead_training DROP COLUMN path; DROP FUNCTION insert_plead_validating; ALTER TABLE record_index DROP COLUMN submission_key; DROP TABLE plead_transforming_composite_linker CASCADE");
    match Store::connect(config, catalogue).await {
        Err(Error::Catalogue(m)) => {
            for what in ["the table __prov_usage", "the column path of the table plead_training", "the function insert_plead_validating", "the column submission_key of the table record_index", "the index record_index_submission_key", "the table plead_transforming_composite_linker"] {
                assert!(m.contains(what), "{what} is not in: {m}");
            }
            assert!(!m.contains("__prov_association") && !m.contains("insert_plead_transforming,"), "{m}");
        }
        other => panic!("{:?}", other.err()),
    }
}

/// A template that gained a parameter: `CREATE OR REPLACE FUNCTION` left its former insert function beside the new one.
#[tokio::test(flavor = "multi_thread")]
async fn older_versions_of_an_insert_function_do_not_matter_if_one_is_the_descriptors() {
    let Some((config, catalogue)) = common::installed("versions", common::library("plead")) else { return };
    let cluster = common::cluster().unwrap();
    // two former versions: one with a single parameter, one with a parameter of another type. Each answers what no record has,
    // and would be seen if it were called
    let versions = |script: &str| cluster.sql("versions", script);
    versions("DO $$ DECLARE current text := pg_get_functiondef('insert_plead_transforming'::regproc); BEGIN \
              EXECUTE 'CREATE FUNCTION insert_plead_transforming(input_filename text) RETURNS TABLE(id integer) LANGUAGE sql AS $f$SELECT -7$f$'; \
              EXECUTE 'CREATE FUNCTION insert_plead_transforming(input_filename text, input_file text) RETURNS integer LANGUAGE sql AS $f$SELECT -8$f$'; END $$");
    let store = Store::connect(config.clone(), catalogue.clone()).await.expect("one of the versions is the descriptor's");
    let made = store.record_json(&transforming(1), &Submission::by("joe")).await.unwrap();
    assert_eq!(made.id, 1);
    // installed again over them, all is as before
    Store::install(&config, &catalogue, &std::fs::read_to_string(common::library("plead").unwrap().sql).unwrap()).await.unwrap();
    let store = Store::connect(config.clone(), catalogue.clone()).await.unwrap();
    assert_eq!(store.record_json(&transforming(2), &Submission::by("joe")).await.unwrap().id, 2);
    let composite = json!({"isA": format!("{PLEAD}PleadTransformingComposite"), "__elements": [{"isA": format!("{PLEAD}PleadTransforming"), "filename": "e", "file": 1, "transformed_file": -1, "transforming": -1}]});
    store.record_json(&composite, &Submission::by("joe")).await.unwrap();

    // without the descriptor's, the former versions are not enough, and the message is short
    versions("DO $$ DECLARE f oid; BEGIN SELECT oid INTO f FROM pg_proc WHERE proname = 'insert_plead_transforming' ORDER BY pronargs DESC LIMIT 1; EXECUTE 'DROP FUNCTION ' || f::regprocedure || ' CASCADE'; END $$");
    match Store::connect(config, catalogue).await {
        Err(Error::Catalogue(m)) => {
            assert!(m.contains("insert_plead_transforming is not the one of the descriptor") && m.contains("none of its 2 versions is"), "{m}");
            assert!(m.contains("the parameter input_file text where the descriptor says the parameter input_file integer"), "{m}");
            assert!(m.len() < 600, "{} characters: {m}", m.len());
        }
        other => panic!("{:?}", other.err()),
    }
}

/// A row of a table of relations, without its own identifier: its columns in the order given.
async fn relation(client: &tokio_postgres::Client, table: &str, columns: &str) -> Vec<String> {
    client.query(&format!("SELECT ROW({columns}, template, template_id, rel)::text FROM {table} ORDER BY id"), &[]).await.unwrap().iter().map(|r| r.get(0)).collect()
}

#[tokio::test(flavor = "multi_thread")]
async fn the_relations_of_a_record_are_written_with_it() {
    let Some((config, catalogue)) = common::installed("relations", common::library("plead")) else { return };
    let store = Store::connect(config, catalogue).await.unwrap();
    let client = common::client("relations").await;
    let made = store.record_json(&transforming(1), &Submission::by("joe")).await.unwrap();
    let (id, file, activity) = (made.id, made.outputs["transformed_file"].as_i64().unwrap(), made.outputs["transforming"].as_i64().unwrap());
    let t = format!("{PLEAD}PleadTransforming");
    // the template says: transforming used file; transformed_file was generated by transforming, and derived from file;
    // transforming was associated with engineer, with the method as plan; engineer acted on behalf of organization
    assert_eq!(relation(&client, "__prov_usage", "activity, activity_rel, entity, entity_rel").await, [format!("({activity},activity,11,file,{t},{id},--0--)")]);
    assert_eq!(relation(&client, "__prov_generation", "entity, entity_rel, activity, activity_rel").await, [format!("({file},file,{activity},activity,{t},{id},--0--)")]);
    assert_eq!(relation(&client, "__prov_derivation", "generatedentity, generatedentity_rel, usedentity, usedentity_rel, activity, activity_rel").await, [format!("({file},file,11,file,{activity},activity,{t},{id},--n0--)")]);
    assert_eq!(relation(&client, "__prov_association", "activity, activity_rel, agent, agent_rel, plan, plan_rel").await, [format!("({activity},activity,14,agent,12,method,{t},{id},--0--)")]);
    assert_eq!(relation(&client, "__prov_delegation", "delegate, delegate_rel, responsible, responsible_rel, activity, activity_rel").await, [format!("(14,agent,13,agent,{activity},activity,{t},{id},--0--)")]);

    // without an organization nobody is acted for: no row of delegation; the plan that is not given is null in its row
    let mut alone = transforming(2);
    alone.as_object_mut().unwrap().remove("organization");
    alone.as_object_mut().unwrap().remove("method");
    let second = store.record_json(&alone, &Submission::by("joe")).await.unwrap();
    assert_eq!(common::count(&client, "__prov_delegation").await, 1);
    assert_eq!(relation(&client, "__prov_association", "activity, activity_rel, agent, agent_rel, plan, plan_rel").await[1], format!("({},activity,14,agent,,method,{t},{},--0--)", second.outputs["transforming"], second.id));

    // a record that fails after its relations are written leaves none
    let mut far = transforming(3);
    far["time"] = json!("12000-01-01T00:00:00Z");
    assert!(store.record_json(&far, &Submission::by("joe")).await.is_err());
    assert_eq!(common::count(&client, "__prov_usage").await, 2);
    // a key that is used again writes nothing more
    store.record_json(&transforming(5), &Submission::by("joe").key("k")).await.unwrap();
    store.record_json(&transforming(5), &Submission::by("joe").key("k")).await.unwrap();
    assert_eq!(common::count(&client, "__prov_usage").await, 3);
    // each element of a composite has its relations, under its own template and identifier
    let composite = json!({"isA": format!("{PLEAD}PleadTransformingComposite"), "__elements": [
        {"isA": t, "filename": "e", "file": 21, "transformed_file": -1, "transforming": -1},
        {"isA": t, "filename": "f", "file": 22, "transformed_file": -2, "transforming": -1}]});
    let made = store.record_json(&composite, &Submission::by("joe")).await.unwrap();
    let usage = relation(&client, "__prov_usage", "activity, activity_rel, entity, entity_rel").await;
    let elements = made.outputs["__elements"].as_array().unwrap();
    assert_eq!(usage[3..], [format!("({},activity,21,file,{t},{},--0--)", elements[0]["transforming"], elements[0]["ID"]), format!("({},activity,22,file,{t},{},--0--)", elements[1]["transforming"], elements[1]["ID"])]);
}

/// The compiler's test catalogue with a unique variable (T31, case U1): an order is registered once.
#[tokio::test(flavor = "multi_thread")]
async fn a_unique_value_is_registered_once() {
    let (Some(generated), Some(cluster)) = (common::privacy_case("U1"), common::cluster()) else { return };
    // As for the other cases of that catalogue, its SQL is not whole (it declares no table for its activity): it is run by hand, as
    // far as it goes, and the composite is left out. The store's installation then has the relations and the index to add.
    cluster.create("unique_order");
    cluster.sql("unique_order", "CREATE TABLE approving (ID SERIAL PRIMARY KEY)");
    cluster.script_as_far_as_it_goes("unique_order", &generated.sql);
    let mut catalogue = Catalogue::from_json(&generated.descriptor).unwrap();
    catalogue.templates.remove("t31.ApprovalComposite").expect("the composite of the test catalogue");
    let config = StoreConfig::new(&cluster.connection("unique_order")).unwrap();
    match Store::connect(config.clone(), catalogue.clone()).await {
        Err(Error::Catalogue(m)) => assert!(m.contains("the unique index of the table approval on _order"), "{m}"),
        other => panic!("{:?}", other.err()),
    }
    Store::install(&config, &catalogue, "").await.unwrap();
    let client = common::client("unique_order").await;
    let index: String = client.query_one("SELECT indexdef FROM pg_indexes WHERE tablename = 'approval' AND indexdef LIKE '%UNIQUE%'", &[]).await.unwrap().get(0);
    assert!(index.contains("approval__order_unique") && index.contains("(_order)") && index.contains("WHERE (_order IS NOT NULL)"), "{index}");
    Store::install(&config, &catalogue, "").await.unwrap();

    let store = Store::connect(config, catalogue).await.unwrap();
    // (the order and the approver are identifiers: texts of digits, in this catalogue)
    let approval = |order: &str, approver: &str| json!({"isA": "t31.Approval", "approver": approver, "approver_name": "Ada", "approver_ref": "hr:e/1", "order": order});
    let first = store.record_json(&approval("17", "1"), &Submission::by("joe")).await.unwrap();
    let again = store.record_json(&approval("17", "2"), &Submission::by("joe")).await.unwrap();
    let other = store.record_json(&approval("18", "1"), &Submission::by("joe")).await.unwrap();
    assert_eq!((again.id, &again.outputs), (first.id, &first.outputs), "the order is registered once");
    assert!(!again.replayed, "it is the catalogue that answers so, not a key");
    assert_ne!(other.id, first.id);
    assert_eq!(common::count(&client, "approval").await, 2);
    let approver: String = client.query_one("SELECT approver FROM approval WHERE id = $1", &[&first.id]).await.unwrap().get(0);
    assert_eq!(approver, "1", "the first registration stands");
    // from twenty connections at once: one record
    let tasks: Vec<_> = (0..20)
        .map(|n| {
            let (store, bean) = (store.clone(), approval("19", &n.to_string()));
            tokio::spawn(async move { store.record_json(&bean, &Submission::by("joe")).await.map(|r| r.id) })
        })
        .collect();
    let mut ids = std::collections::HashSet::new();
    for task in tasks {
        ids.insert(task.await.unwrap().unwrap());
    }
    assert_eq!(ids.len(), 1);
    assert_eq!(common::count(&client, "approval").await, 3);
    // registered by another principal: the same record, and that principal's own row of record_index, which lets them read it
    let by_amy = store.record_json(&approval("17", "3"), &Submission::by("amy")).await.unwrap();
    let amy_again = store.record_json(&approval("17", "3"), &Submission::by("amy").key("amy's")).await.unwrap();
    assert_eq!((by_amy.id, &by_amy.hash, amy_again.id), (first.id, &first.hash, first.id));
    // a record has one row of record_index for each principal who registered it, with the hash of the one record
    let rows = client.query("SELECT count(*), count(DISTINCT principal), count(DISTINCT hash ->> 'SHA3-512'), count(hash) FROM record_index WHERE table_name = 'approval' GROUP BY key ORDER BY key", &[]).await.unwrap();
    let counts: Vec<(i64, i64, i64, i64)> = rows.iter().map(|r| (r.get(0), r.get(1), r.get(2), r.get(3))).collect();
    assert_eq!(counts, [(2, 2, 1, 2), (1, 1, 1, 1), (1, 1, 1, 1)]);
    let kept: String = client.query_one("SELECT hash ->> 'SHA3-512' FROM record_index WHERE table_name = 'approval' AND key = $1 AND principal = 'joe'", &[&first.id]).await.unwrap().get(0);
    assert_eq!(Some(kept), first.hash);
    // the relations of a record are written once, however many times its value is registered: one row for each of the three records
    assert_eq!(common::count(&client, "__prov_usage").await, 3);
    let copies: i64 = client.query_one("SELECT count(*) FROM __prov_usage WHERE template_id = $1", &[&first.id]).await.unwrap().get(0);
    assert_eq!(copies, 1);

    // a key that another record has is that record's, and nothing is added for this one
    store.record_json(&approval("20", "1"), &Submission::by("joe").key("twenty")).await.unwrap();
    let before = common::count(&client, "record_index").await;
    let by_key = store.record_json(&approval("17", "1"), &Submission::by("joe").key("twenty")).await.unwrap();
    assert!(by_key.replayed && by_key.differs && by_key.id != first.id);
    assert_eq!(common::count(&client, "record_index").await, before);
}

/// The rights that the README says the server's role needs: it reads and adds, changes `record_index` only, and deletes nothing.
#[tokio::test(flavor = "multi_thread")]
async fn a_role_that_may_not_delete_records() {
    const RIGHTS: &str = "CREATE ROLE recorder LOGIN; GRANT SELECT, INSERT ON ALL TABLES IN SCHEMA public TO recorder; \
                          GRANT UPDATE ON record_index TO recorder; GRANT USAGE ON ALL SEQUENCES IN SCHEMA public TO recorder";
    let (Some(generated), Some(cluster)) = (common::privacy_case("U1"), common::cluster()) else { return };
    cluster.create("rights_unique");
    cluster.sql("rights_unique", "CREATE TABLE approving (ID SERIAL PRIMARY KEY)");
    cluster.script_as_far_as_it_goes("rights_unique", &generated.sql);
    let mut catalogue = Catalogue::from_json(&generated.descriptor).unwrap();
    catalogue.templates.remove("t31.ApprovalComposite").unwrap();
    Store::install(&StoreConfig::new(&cluster.connection("rights_unique")).unwrap(), &catalogue, "").await.unwrap();
    cluster.sql("rights_unique", RIGHTS);
    let as_recorder = |database: &str| StoreConfig::new(&cluster.connection(database).replace(&format!("user={}", common::USER), "user=recorder")).unwrap();
    let store = Store::connect(as_recorder("rights_unique"), catalogue).await.unwrap();
    let approval = json!({"isA": "t31.Approval", "approver": "1", "approver_name": "Ada", "approver_ref": "hr:e/1", "order": "17"});
    let first = store.record_json(&approval, &Submission::by("joe")).await.unwrap();
    for principal in ["joe", "amy", "amy"] {
        assert_eq!(store.record_json(&approval, &Submission::by(principal)).await.unwrap().id, first.id);
    }
    assert_eq!(common::count(&common::client("rights_unique").await, "record_index").await, 2);

    // a whole catalogue, composites included
    let Some((_, catalogue)) = common::installed("rights_plead", common::library("plead")) else { return };
    cluster.sql("rights_plead", &RIGHTS.replace("CREATE ROLE recorder LOGIN; ", ""));
    let store = Store::connect(as_recorder("rights_plead"), catalogue).await.unwrap();
    let t = format!("{PLEAD}PleadTransforming");
    let made = store.record_json(&json!({"isA": t, "filename": "a", "file": 1}), &Submission::by("joe").key("k")).await.unwrap();
    assert!(store.record_json(&json!({"isA": t, "filename": "a", "file": 1}), &Submission::by("joe").key("k")).await.unwrap().replayed);
    let composite = json!({"isA": format!("{PLEAD}PleadTransformingComposite"), "__elements": [{"isA": t, "filename": "e", "file": 21, "transformed_file": -1, "transforming": -1}]});
    store.record_json(&composite, &Submission::by("joe")).await.unwrap();
    assert!(store.get(&t, made.id, "joe").await.unwrap().is_some());
}
