//! The Java store, run by `StoreConformanceDriver`, and the scripts of submissions and questions that are put to both stores.

use provstore::descriptor::{Catalogue, Simple, Template, Variable};
use serde_json::{json, Map, Value as Json};
use std::path::PathBuf;
use std::process::Command;

const LIBRARY: &str = "org.openprovenance.prov.template.library.";

/// Runs a script of steps through the Java store, on a database of the cluster. None if Java or the driver's classes are missing.
pub fn java(database: &str, catalogue: &str, steps: &Json) -> Option<Vec<Json>> {
    let module = super::repository().join("modules-services2/service-templates-core/target");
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
    let cluster = super::cluster()?;
    let directory = PathBuf::from(env!("CARGO_TARGET_TMPDIR"));
    let (script, answers) = (directory.join(format!("{database}.steps.json")), directory.join(format!("{database}.answers.json")));
    std::fs::write(&script, steps.to_string()).unwrap();
    let _ = std::fs::remove_file(&answers);
    let output = Command::new(&java)
        .arg("-cp")
        .arg(format!("{}:{}:{}", test_classes.display(), classes.display(), dependencies.trim()))
        .arg("org.openprovenance.prov.service.core.StoreConformanceDriver")
        .arg(format!("jdbc:postgresql://127.0.0.1:{}/{database}?sslmode=disable", cluster.port))
        .arg(super::USER)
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

/// A value for a variable of a bean; `n` makes it differ from one record to the next.
pub fn sample(v: &Variable, n: i64) -> Json {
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
pub fn text_ends(simple: &Simple) -> Vec<&str> {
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
pub fn bean(template: &str, simple: &Simple, n: i64, sparse: bool) -> Json {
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
pub fn script(catalogue: &Catalogue, prefix: &str) -> Json {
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
pub async fn tables(database: &str, of: &[String]) -> Vec<(String, Vec<String>)> {
    let client = super::client(database).await;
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

pub async fn table_names(database: &str) -> Vec<String> {
    super::client(database).await.query("SELECT tablename::text FROM pg_tables WHERE schemaname = 'public' ORDER BY 1", &[]).await.unwrap().iter().map(|r| r.get(0)).collect()
}

/// What the two stores are known to answer differently, removed before the comparison; each is in the design (§10.1).
pub fn comparable(mut answer: Json) -> Json {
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

/// The records that a run made: the template, the identifier and the principal of each, the elements of a composite included.
pub fn records(steps: &Json, answers: &[Json]) -> Vec<(String, i64, String)> {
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
pub fn resends(steps: &Json) -> Json {
    let mut seen = std::collections::HashSet::new();
    json!(steps.as_array().unwrap().iter().filter(|s| s["key"].as_str().is_some_and(|k| seen.insert(k.to_string()))).cloned().collect::<Vec<_>>())
}

/// The questions of the reading endpoints, about some records, for a principal.
pub fn questions(catalogue: &Catalogue, about: &[(String, i64, String)], principal: &str) -> Vec<Json> {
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

/// Records that use what other records made, three deep, by two principals: made by the Rust store, from the table of dispatch.
pub async fn chains(store: &provstore::Store, catalogue: &Catalogue, database: &str) -> Vec<(String, i32, String)> {
    let client = super::client(database).await;
    let rows = client.query("SELECT source_template, source_property, target_template, target_property FROM backward_dispatch ORDER BY 1, 2, 3, 4", &[]).await.unwrap();
    let by_table: std::collections::BTreeMap<String, (&String, &Simple)> =
        catalogue.templates.iter().filter_map(|(fqn, t)| if let Template::Simple(s) = t { Some((s.name.clone(), (fqn, s))) } else { None }).collect();
    let mut made: Vec<(String, i32, String)> = Vec::new();
    let mut latest: std::collections::BTreeMap<String, i32> = Default::default();
    let mut n = 1000;
    for (table, (fqn, simple)) in &by_table {
        for principal in ["joe", "ann"] {
            n += 10;
            let answer = store.record_json(&bean(fqn, simple, n, false), &provstore::Submission::by(principal)).await.unwrap();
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
            let answer = store.record_json(&record, &provstore::Submission::by(principal)).await.unwrap();
            latest.insert(source.clone(), answer.id);
            made.push(((*fqn).clone(), answer.id, principal.to_string()));
        }
    }
    made
}
