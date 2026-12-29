//! An extension for the tests: letters kept beside the records, and calls that go wrong.
#![allow(dead_code)]

use provstore_server::http::Response;
use provstore_server::{Answer, Answering, Call, Checking, Description, Extension, Limits};
use serde_json::{json, Map};
use std::time::Duration;

pub const MIB: usize = 1024 * 1024;
/// The largest letter.
pub const LARGEST: usize = 50 * MIB;
pub const SQL: &str = "CREATE SCHEMA letters; CREATE TABLE letters.letter(id bigint PRIMARY KEY, scan bytea NOT NULL, at timestamptz NOT NULL DEFAULT now())";

pub struct Letters {
    pub segment: &'static str,
    pub limits: Limits,
    pub marks: Vec<(String, String)>,
    pub paths: Vec<&'static str>,
    pub schemas: Vec<&'static str>,
}

impl Default for Letters {
    fn default() -> Letters {
        Letters { segment: "letters", limits: Limits { body: Some(LARGEST), time: Duration::from_secs(20), ..Limits::default() }, marks: vec![("Letters-Version".into(), "1".into())], paths: vec!["/letters/{id}"], schemas: vec!["Letter"] }
    }
}

async fn answered(call: &Call<'_>) -> Result<Answer, Box<dyn std::error::Error + Send + Sync>> {
    let ok = |body: &str| Response::text(200, body);
    if call.path.first() == Some(&"who") {
        let caller = call.caller;
        let said = json!({"principal": caller.principal, "reader": caller.reader, "open": caller.open, "path": call.path, "method": call.request.method, "target": call.request.target, "length": call.request.body.len()});
        return Ok(Answer::new(Response::json(200, &said), "/who"));
    }
    if !(call.caller.reader || call.caller.open) {
        return Ok(Answer::new(Response::text(403, "for the readers of this store"), ""));
    }
    let mut database = call.database.connection().await?;
    let (method, [what]) = (call.request.method.as_str(), call.path) else { return Ok(Answer::new(Response::text(404, "no such letter"), "")) };
    let response = match (method, *what) {
        ("GET", "slow") => {
            database.query("SELECT 'slow letter', pg_sleep(30)::text", &[]).await?;
            ok("at last")
        }
        ("GET", "waiting") => {
            tokio::time::sleep(Duration::from_secs(30)).await;
            ok("at last")
        }
        ("GET", "half-a-second") => {
            database.query("SELECT pg_sleep(0.5)::text", &[]).await?;
            ok("done")
        }
        ("GET", "panic") => panic!("a letter that was not foreseen"),
        // a transaction that is left open, then with a panic
        ("PUT", "left") => {
            database.begin().await?;
            database.execute("INSERT INTO letters.letter(id, scan) VALUES (777, '')", &[]).await?;
            ok("left")
        }
        ("PUT", "left-by-panic") => {
            database.begin().await?;
            database.execute("INSERT INTO letters.letter(id, scan) VALUES (778, '')", &[]).await?;
            panic!("in a transaction");
        }
        ("PUT", "two") => {
            database.begin().await?;
            for id in [101i64, 102] {
                database.execute("INSERT INTO letters.letter(id, scan) VALUES ($1, 'x')", &[&id]).await?;
            }
            database.commit().await?;
            ok("two")
        }
        ("GET", "changed") => {
            database.execute("SET search_path = letters", &[]).await?;
            ok("changed")
        }
        ("GET", "session") => {
            let rows = database.query("SELECT pg_backend_pid(), current_setting('search_path'), current_setting('statement_timeout')", &[]).await?;
            Response::json(200, &json!([rows[0].get::<_, i32>(0), rows[0].get::<_, String>(1), rows[0].get::<_, String>(2)]))
        }
        ("GET", "headers") => ok("<script>")
            .header("Content-Length", "3")
            .header("transfer-encoding", "chunked")
            .header("Connection", "upgrade")
            .header("X-Content-Type-Options", "sniff")
            .header("letters-version", "of the answer")
            .header("Cache-Control", "max-age=60")
            .header("Two\r\nLines", "x")
            .header("Said", "one\r\nInjected: two"),
        ("GET", "nothing") => Response { status: 204, headers: Vec::new(), body: b"not sent".to_vec() },
        ("GET", "status") => Response { status: 101, headers: Vec::new(), body: Vec::new() },
        (_, id) => {
            let Ok(id) = id.parse::<i64>() else { return Ok(Answer::new(Response::text(400, "a letter has a number"), "/{id}")) };
            match method {
                "GET" | "HEAD" => match database.query("SELECT scan, at FROM letters.letter WHERE id = $1", &[&id]).await?.first() {
                    Some(row) => {
                        row.get::<_, std::time::SystemTime>(1).elapsed()?;
                        Response::new(200, "image/png", row.get(0))
                    }
                    None => Response::text(404, "no such letter"),
                },
                "PUT" => match database.execute("INSERT INTO letters.letter(id, scan) VALUES ($1, $2)", &[&id, &call.request.body]).await {
                    Ok(_) => ok("kept"),
                    Err(e) if e.as_db_error().is_some_and(|e| e.constraint() == Some("letter_pkey")) => Response::text(409, "there is one"),
                    Err(e) => return Err(e.into()),
                },
                _ => Response::text(405, "GET or PUT"),
            }
        }
    };
    Ok(Answer::new(response, "/{id}\r\nINFO forged"))
}

impl Extension for Letters {
    fn segment(&self) -> &str {
        self.segment
    }
    fn answer<'a>(&'a self, call: Call<'a>) -> Answering<'a> {
        Box::pin(async move { answered(&call).await.unwrap_or_else(|e| Answer::new(Response::text(503, &e.to_string()), "/{id}")) })
    }
    fn limits(&self) -> Limits {
        self.limits
    }
    fn marks(&self) -> Vec<(String, String)> {
        self.marks.clone()
    }
    fn description(&self) -> Description {
        let paths: Map<_, _> = self.paths.iter().map(|path| (path.to_string(), json!({"get": {"responses": {"200": {"description": "a letter"}}}}))).collect();
        Description { paths, schemas: self.schemas.iter().map(|name| (name.to_string(), json!({"type": "string"}))).collect() }
    }
    fn check<'a>(&'a self, database: &'a provstore::Database) -> Checking<'a> {
        Box::pin(async move {
            let mut connection = database.connection().await.map_err(|e| e.to_string())?;
            connection.query("SELECT 1 FROM letters.letter LIMIT 1", &[]).await.map(|_| ()).map_err(|_| "there is no table letters.letter: install it first".to_string())
        })
    }
}
