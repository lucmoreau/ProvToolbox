//! A server with calls of an application's own: letters scanned beside the records, kept in a schema of the application.
//!
//! ```sql
//! CREATE SCHEMA letters;
//! CREATE TABLE letters.letter(id bigint PRIMARY KEY, scan bytea NOT NULL);
//! ```
//!
//! Those who read every record may read the letters and add to them, or anyone when nobody is asked: `PUT /letters/17`, `GET /letters/17`.
//! This is the generic program; that of a catalogue gives `run_with` what its generated crate has (`Some(Linked { … })`).

use provstore::{Database, Error};
use provstore_server::http::Response;
use provstore_server::{run_with, Answer, Answering, Call, Checking, Extension, Limits};
use std::sync::Arc;

struct Letters;

impl Letters {
    async fn letter(&self, call: &Call<'_>, id: i64) -> Result<Response, Error> {
        let mut database = call.database.connection().await?;
        Ok(match call.request.method.as_str() {
            "GET" => match database.query("SELECT scan FROM letters.letter WHERE id = $1", &[&id]).await?.first() {
                Some(row) => Response::new(200, "image/png", row.get(0)),
                None => Response::text(404, "no such letter"),
            },
            "PUT" => match database.execute("INSERT INTO letters.letter(id, scan) VALUES ($1, $2) ON CONFLICT DO NOTHING", &[&id, &call.request.body]).await? {
                1 => Response::text(201, "kept"),
                _ => Response::text(409, "there is a letter of this number"),
            },
            _ => Response::text(405, "GET or PUT"),
        })
    }
}

impl Extension for Letters {
    fn segment(&self) -> &str {
        "letters"
    }

    fn limits(&self) -> Limits {
        Limits { body: Some(50 * 1024 * 1024), ..Limits::default() }
    }

    fn marks(&self) -> Vec<(String, String)> {
        vec![("Letters-Version".into(), "1".into())]
    }

    fn check<'a>(&'a self, database: &'a Database) -> Checking<'a> {
        Box::pin(async move {
            let mut connection = database.connection().await.map_err(|e| e.to_string())?;
            connection.query("SELECT 1 FROM letters.letter LIMIT 1", &[]).await.map_err(Error::from).map_err(|e| e.to_string())?;
            Ok(())
        })
    }

    fn answer<'a>(&'a self, call: Call<'a>) -> Answering<'a> {
        Box::pin(async move {
            if !(call.caller.reader || call.caller.open) {
                return Answer::new(Response::text(403, "for the readers of this store"), "");
            }
            let [id] = call.path else { return Answer::new(Response::text(404, "not found"), "") };
            let Ok(id) = id.parse() else { return Answer::new(Response::text(400, "a letter has a number"), "/{id}") };
            let response = self.letter(&call, id).await.unwrap_or_else(|e| {
                log::warn!("letters: {e}");
                Response::text(503, "the letters cannot be reached")
            });
            Answer::new(response, "/{id}")
        })
    }
}

fn main() -> std::process::ExitCode {
    run_with(None, vec![Arc::new(Letters)])
}
