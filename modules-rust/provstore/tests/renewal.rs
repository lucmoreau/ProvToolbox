//! The hashes that a version before 2.6.1 kept, computed again (T85): on a store whose hashes are put back to what that version wrote.

mod common;

use common::driver::bean;
use provstore::descriptor::Template;
use provstore::{Left, Renewal, Renewed, Store, Submission};
use serde_json::json;

/// The fields of a line, a text without its quotes.
fn fields(line: &str) -> Vec<String> {
    let (mut fields, mut field, mut quoted, mut characters) = (Vec::new(), String::new(), false, line.chars().peekable());
    while let Some(c) = characters.next() {
        match c {
            '"' if quoted && characters.peek() == Some(&'"') => field.push(characters.next().unwrap()),
            '"' => quoted = !quoted,
            ',' if !quoted => fields.push(std::mem::take(&mut field)),
            c => field.push(c),
        }
    }
    fields.push(field);
    fields
}

const ALL: Renewal = Renewal { write: true, drop_signatures: false };

#[tokio::test(flavor = "multi_thread")]
async fn hashes_of_the_former_line_are_replaced_and_no_other() {
    let Some((config, catalogue)) = common::installed("renewal", common::library("plead")) else { return };
    let store = Store::connect(config.readers(["rita"]), catalogue.clone()).await.unwrap();
    let client = common::client("renewal").await;
    client.batch_execute("ALTER TABLE record_index ADD COLUMN IF NOT EXISTS signature TEXT").await.unwrap();

    // records whose texts have commas, quotes and line breaks, and others; one more with a text of its own
    let mut simples = Vec::new();
    for (fqn, template) in &catalogue.templates {
        if let Template::Simple(simple) = template {
            for n in 0..6 {
                simples.push((fqn.clone(), store.record_json(&bean(fqn, simple, n, false), &Submission::by("joe")).await.unwrap().id));
            }
        }
    }
    let (composite, element) = catalogue.templates.iter().find_map(|(fqn, t)| if let Template::Composite(c) = t { Some((fqn.clone(), c)) } else { None }).unwrap();
    let elements: Vec<_> = (0..3)
        .map(|n| {
            let mut e = bean(&element.consists_of, catalogue.elements_of(element), n, false);
            for shared in &element.sharing {
                e[shared] = json!(-1);
            }
            e
        })
        .collect();
    let composite_id = store.record_json(&json!({"isA": composite, "__elements": elements}), &Submission::by("joe")).await.unwrap().id;
    let hashes = || async {
        let rows = client.query("SELECT id, hash ->> 'SHA3-512' FROM record_index ORDER BY id", &[]).await.unwrap();
        rows.iter().map(|r| (r.get::<_, i32>(0), r.get::<_, Option<String>>(1))).collect::<Vec<_>>()
    };
    let today = hashes().await;
    let total = today.len() as u64;
    assert_eq!(store.renew_hashes(ALL).await.unwrap(), Renewed { current: total, ..Renewed::default() });

    // back to the former hashes, computed here apart from the store
    let keep = |table: String, id: i32, line: String| {
        let hash = provstore::sha3::sha3_512_hex(line.as_bytes());
        let client = &client;
        async move { client.execute("UPDATE record_index SET hash = jsonb_build_object('SHA3-512', $1::text) WHERE table_name = $2 AND key = $3", &[&hash, &table, &id]).await.unwrap() }
    };
    let mut formers = 0;
    let rows = client.query("SELECT table_name, key FROM record_index", &[]).await.unwrap();
    for row in &rows {
        let (table, id): (String, i32) = (row.get(0), row.get(1));
        let fqn = catalogue.templates.iter().find(|(_, t)| t.name() == table).unwrap().0;
        let csv = store.verify(fqn, id, "rita").await.unwrap().unwrap().csv;
        let line = if *fqn == composite {
            // a header, and the line of each element: none of their line breaks is in quotes any more
            let read = store.get(fqn, id, "rita").await.unwrap().unwrap();
            let lines: Vec<String> = read.records.iter().map(|r| fields(&r.line).join(",")).collect();
            format!("{id},{fqn},{}\n{}", lines.len(), lines.join("\n"))
        } else {
            fields(&csv).join(",")
        };
        formers += u64::from(line != csv);
        keep(table, id, line).await;
    }
    assert!(formers > 5 && formers < total, "{formers} of {total}");

    // one with a variable marked @escape: two texts that need quotes, and one of them has them
    let (fqn, id) = simples.iter().find(|(fqn, _)| fqn.ends_with("PleadTransforming")).unwrap();
    client.execute("UPDATE plead_transforming SET filename = 'a, b' WHERE id = $1", &[id]).await.unwrap();
    let marked = store.verify(fqn, *id, "rita").await.unwrap().unwrap().csv;
    assert!(marked.contains("\"a, b\""));

    // three that are not to be touched: a record that was changed, one that is not there, one that is signed
    let candidates: Vec<(i32, String, i32)> = {
        let mut found = Vec::new();
        for row in client.query("SELECT id, table_name, key FROM record_index ORDER BY id", &[]).await.unwrap() {
            let (index, table, key): (i32, String, i32) = (row.get(0), row.get(1), row.get(2));
            let before = today.iter().find(|(i, _)| *i == index).unwrap().1.clone();
            let now: Option<String> = client.query_one("SELECT hash ->> 'SHA3-512' FROM record_index WHERE id = $1", &[&index]).await.unwrap().get(0);
            if now != before && table != "plead_transforming" && table != element.name {
                found.push((index, table, key));
            }
        }
        found
    };
    let [changed, absent, signed] = [&candidates[0], &candidates[1], &candidates[2]];
    let simple = catalogue.templates.values().find_map(|t| if let Template::Simple(s) = t { (s.name == changed.1).then_some(s) } else { None }).unwrap();
    let text = simple.variables.iter().find(|v| v.java_type == "String" && v.logged && v.conversion.as_deref() != Some("timestamptz")).unwrap();
    client.batch_execute(&format!("UPDATE {} SET {} = 'changed, by hand' WHERE id = {}", changed.1, text.sql, changed.2)).await.unwrap();
    client.execute("UPDATE record_index SET key = 999999 WHERE id = $1", &[&absent.0]).await.unwrap();
    client.execute("UPDATE record_index SET signature = 'a.b.c' WHERE id = $1", &[&signed.0]).await.unwrap();

    // read only: the numbers, and nothing is written
    let before = hashes().await;
    let found = store.renew_hashes(Renewal::default()).await.unwrap();
    assert_eq!(before, hashes().await);
    // (the record given another text above is one that was changed)
    let index_of_marked: i32 = client.query_one("SELECT id FROM record_index WHERE table_name = 'plead_transforming' AND key = $1", &[id]).await.unwrap().get(0);
    let mut left: Vec<(i32, Left)> = found.left.iter().map(|l| (l.index, l.why)).collect();
    left.sort_by_key(|l| l.0);
    let mut expected = vec![(changed.0, Left::NotOfTheRecord), (absent.0, Left::NoRecord), (signed.0, Left::Signed), (index_of_marked, Left::NotOfTheRecord)];
    expected.sort_by_key(|l| l.0);
    assert_eq!(left, expected);
    assert_eq!(found.current + found.former + 4, total);

    // written: every hash but those is that of its record, as it was when the record was made
    let written = store.renew_hashes(ALL).await.unwrap();
    assert_eq!(written, found);
    for ((index, hash), (_, kept)) in hashes().await.into_iter().zip(&today) {
        if !left.iter().any(|l| l.0 == index) {
            assert_eq!(&hash, kept, "{index}");
        } else {
            assert_eq!(&hash, &before.iter().find(|b| b.0 == index).unwrap().1);
        }
    }
    assert!(store.audit(&composite, composite_id).await.unwrap().unwrap().intact());

    // again: nothing more; and the signed one, when it is asked for, without its signature
    assert_eq!(store.renew_hashes(ALL).await.unwrap(), Renewed { current: found.current + found.former, former: 0, ..found.clone() });
    let dropped = store.renew_hashes(Renewal { write: true, drop_signatures: true }).await.unwrap();
    assert_eq!((dropped.former, dropped.left.len()), (1, 3));
    let row = client.query_one("SELECT signature, hash ->> 'SHA3-512' FROM record_index WHERE id = $1", &[&signed.0]).await.unwrap();
    assert_eq!((row.get::<_, Option<String>>(0), row.get::<_, Option<String>>(1)), (None, today.iter().find(|t| t.0 == signed.0).unwrap().1.clone()));

    // a line with some texts in quotes and others not, as when some variables were marked @escape
    let two = catalogue.templates.iter().find_map(|(fqn, t)| match t {
        Template::Simple(s) => {
            let texts: Vec<String> = s.variables.iter().filter(|v| v.java_type == "String" && v.logged && v.conversion.as_deref() != Some("timestamptz")).map(|v| v.sql.clone()).collect();
            (texts.len() >= 2).then(|| (fqn.clone(), s.name.clone(), texts))
        }
        _ => None,
    });
    let (fqn, table, texts) = two.expect("a template with two texts");
    let id = simples.iter().find(|s| s.0 == fqn).unwrap().1;
    client.batch_execute(&format!("UPDATE {table} SET {} = 'x, y', {} = 'say \"z\"' WHERE id = {id}", texts[0], texts[1])).await.unwrap();
    let csv = store.verify(&fqn, id, "rita").await.unwrap().unwrap().csv;
    assert!(csv.contains("\"x, y\"") && csv.contains("\"say \"\"z\"\"\""), "{csv}");
    keep(table, id, csv.replace("\"x, y\"", "x, y")).await;
    assert_eq!(store.renew_hashes(ALL).await.unwrap().former, 1);
    assert!(store.audit(&fqn, id).await.unwrap().unwrap().intact());
}
