# Calls of an application's own in the Rust server: design

Status: **ruled and built 2026-12-29.** Ticket T93. X1–X7 (§8) are as recommended, with a largest body of 50 MB instead of 32 for the calls that
asked for this. §10 says what was made otherwise than written here, and what was tested.

Read with [RUST-PROVENANCE-STORE-DESIGN.md](RUST-PROVENANCE-STORE-DESIGN.md), §8 (the server), and
[RUST-SIGNIN-DESIGN.md](RUST-SIGNIN-DESIGN.md) (who asks). Grounded in `fb5f5f571`, by reading the code; §9 says what was tried.

## 1. The need

An application runs the server for its catalogue, and keeps data of its own in the same database, in a schema of its own. It wants a
few HTTP calls for that data at the same address, with the same sign-in. With the Java service it adds a servlet filter after those of
the sign-in. The Rust server has no such place: its routing is private, and a program gives it a descriptor, an SQL script and builders
of documents, no more.

**In scope**: calls written in Rust, compiled into the application's own program; the sign-in, the database, the limits, the description
and the log for them.

**Out of scope**: code loaded at run time; a program in front of the server; streamed bodies; WebSockets; hooks in the recording of
records; the installation of the application's tables; the Java service.

## 2. The design in one page

1. An application writes a type that implements the trait `Extension`, and hands it over in its `main`: `run_with(linked, extensions)`.
   `run(linked)` stays, and is `run_with` with none.
2. An extension has one first segment under `path_prefix`, `/letters` for example. All that is under it, for every method, is its own.
3. The server knows who asks before it calls the extension, as for its own addresses, and says who it is.
4. The extension has a pool of connections of its own to the same database, with a bound and a time limit.
5. It answers any status, headers and bytes. The server adds the headers that protect the reader, and those that the extension wants on
   every answer, the server's own refusals at its address included.
6. A server without an extension behaves as today.

## 3. What an extension implements

```rust
pub type Answering<'a> = Pin<Box<dyn Future<Output = Answer> + Send + 'a>>;
pub type Checking<'a> = Pin<Box<dyn Future<Output = Result<(), String>> + Send + 'a>>;

pub trait Extension: Send + Sync {
    /// The first segment of its addresses, under `path_prefix`: small letters, digits and `-`.
    fn segment(&self) -> &str;
    /// Answers a request at one of its addresses, whatever the method.
    fn answer<'a>(&'a self, call: Call<'a>) -> Answering<'a>;

    /// The largest body, the connections, the time.
    fn limits(&self) -> Limits { Limits::default() }
    /// Headers on every answer at its addresses, those that the server refuses included.
    fn marks(&self) -> Vec<(String, String)> { Vec::new() }
    /// Its paths and schemas in `/openapi.json`.
    fn description(&self) -> Description { Description::default() }
    /// Looked at once, before anything is served: an error refuses the start (its tables are not there, for example).
    fn check<'a>(&'a self, _database: &'a Database) -> Checking<'a> { Box::pin(async { Ok(()) }) }
}

pub struct Call<'a> {
    /// The method, the headers, the query, and the body as the bytes that were sent.
    pub request: &'a Request,
    /// What follows the segment, decoded: `["17", "scan"]` for `/letters/17/scan`.
    pub path: &'a [&'a str],
    pub caller: Caller<'a>,
    pub database: &'a Database,
}

pub struct Caller<'a> {
    /// `nil` if nobody is asked, or if the proxy named nobody.
    pub principal: &'a str,
    /// Whether the principal is among `readers`.
    pub reader: bool,
    /// Whether nobody is asked at all: `access` is `open`.
    pub open: bool,
}

pub struct Limits {
    /// Bytes; None: `max_body`.
    pub body: Option<usize>,
    /// Connections to the database, at once. 2 by default.
    pub connections: usize,
    /// For the whole call, and for each statement. 60 seconds by default.
    pub time: Duration,
}

pub struct Answer {
    pub response: Response,
    /// What the log shows after the segment: `/{id}/scan`, for example. Empty by default.
    pub said: String,
}

#[derive(Default)]
pub struct Description {
    /// Paths of OpenAPI 3.0, each under `/segment`.
    pub paths: serde_json::Map<String, Json>,
    pub schemas: serde_json::Map<String, Json>,
}
```

`Request` and `Response` are the server's (`provstore_server::http`). The boxed future is what a trait object needs in Rust 1.75, which
the workspace supports; the body of `answer` is `Box::pin(async move { … })`.

### 3.1 The database

`Database` is a new public type of the crate `provstore`, over the pool that the store uses:

```rust
impl Database {
    pub async fn connection(&self) -> Result<Connection, provstore::Error>;
}
impl Connection {
    pub async fn query(&mut self, sql: &str, parameters: &[&(dyn ToSql + Sync)]) -> Result<Vec<Row>, postgres::Error>;
    pub async fn execute(&mut self, sql: &str, parameters: &[&(dyn ToSql + Sync)]) -> Result<u64, postgres::Error>;
    pub async fn begin(&mut self) -> Result<(), postgres::Error>;    // and commit, rollback
}
```

`provstore::postgres` is `tokio-postgres`, exported again so that the application uses the same version. Its types already cover the need:
`&str`/`String` for `text`, `&[u8]`/`Vec<u8>` for `bytea`, `i64` for `bigint`, `std::time::SystemTime` for `timestamptz`. The error is
PostgreSQL's, with its SQLSTATE and constraint, so that a repeated key can be told from another failure.

### 3.2 An example

Letters scanned beside the records of `plead`; those who read every record may read them, or anyone when nobody is asked.

```rust
struct Letters;

impl Extension for Letters {
    fn segment(&self) -> &str { "letters" }
    fn limits(&self) -> Limits { Limits { body: Some(50 * 1024 * 1024), ..Limits::default() } }
    fn marks(&self) -> Vec<(String, String)> { vec![("Letters-Version".into(), "1".into())] }

    fn answer<'a>(&'a self, call: Call<'a>) -> Answering<'a> {
        Box::pin(async move {
            if !(call.caller.reader || call.caller.open) {
                return Answer::new(Response::text(403, "for the readers of this store"), "");
            }
            let (method, [id]) = (call.request.method.as_str(), call.path) else {
                return Answer::new(Response::text(404, "not found"), "");
            };
            let Ok(id) = id.parse::<i64>() else { return Answer::new(Response::text(400, "a letter has a number"), "") };
            let done = async {
                let mut database = call.database.connection().await.map_err(|e| e.to_string())?;
                match method {
                    "GET" => {
                        let rows = database.query("SELECT scan FROM letters.letter WHERE id = $1", &[&id]).await.map_err(|e| e.to_string())?;
                        Ok(rows.first().map_or(Response::text(404, "no such letter"), |row| Response::new(200, "image/png", row.get(0))))
                    }
                    "PUT" => {
                        database.execute("INSERT INTO letters.letter(id, scan) VALUES ($1, $2) ON CONFLICT DO NOTHING", &[&id, &call.request.body]).await.map_err(|e| e.to_string())?;
                        Ok(Response::text(200, "kept"))
                    }
                    _ => Ok(Response::text(405, "GET or PUT")),
                }
            };
            let response = done.await.unwrap_or_else(|e: String| { log::warn!("letters: {e}"); Response::text(503, "the letters cannot be reached") });
            Answer::new(response, "/{id}")
        })
    }
}

fn main() -> std::process::ExitCode {
    let linked = Linked { descriptor: catalogue::DESCRIPTOR, sql: catalogue::SQL, documents: Arc::new(CatalogueDocuments) };
    provstore_server::run_with(Some(linked), vec![Arc::new(Letters)])
}
```

This `main` is in a crate of the application, which depends on `provstore-server` and on the generated crate of its catalogue. The
generated crate and its own program do not change. `install` and `renew-hashes` work as in any program of a catalogue; neither looks at
the extensions. What an extension needs to be told, its own program reads and puts in the value that it hands over: the server's
configuration refuses names that it does not know, and still does.

## 4. The seven points

**1. The address.** One first segment, `/letters` under `path_prefix`, with all that follows it, for every method: the extension answers
its own 400, 404 and 405. The start is refused, with the reason, if the segment is not of small letters, digits and `-`; if it is an
address of the server (`health`, `openapi.json`, `statements`, `template`, `templates`, `live`, `hash`, `rehash`, `query`, `record`,
`explanation`, `mentioning`, `traversal`) or of its sign-in (`signin`, `callback`, `signout`, `session`), whatever `context` is; or if two
extensions have it. Empty segments do not count, as at the server's own addresses: `/letters/17/` and `/letters//17` both give the `path`
`["17"]`; `request.target` has the address as sent. An extension comes before the folder of pages: a page of that name is not delivered. *A later version of the server may
have a new address, which would refuse the start of an extension that has the same: the notes of a release will say each new address.*

**2. The sign-in.** The server's own check, before the call, for each `access`:

| `access` | Without a valid sign-in | `principal` | `open` |
|---|---|---|---|
| `signin` | 401; a browser that opens the address as a page is sent to sign in (302) | of the session or the token | false |
| `token` | 401; 403 if the token's client or role is not let in; 503 if the keys cannot be had | of the token | false |
| `proxy` | never refused | of the header, or `nil` if there is none | false |
| `open` | never refused | `nil` | true |

`reader` says whether that principal is among `readers`. With `proxy`, a request without the header comes as `nil` with `open` false: a
call that needs a person refuses `nil`. A request by the cookie of a session, other than `GET` and `HEAD`, that does not come from a page of
the server is refused with 403 before the call, as today.

**3. The database.** A pool of its own to the database that the configuration names, with the server's role: slow calls of an extension
take none of the store's connections. PostgreSQL has to allow `connections` of the configuration and those of each extension together. The
time limit is set on each connection (`statement_timeout`), and the whole call has it too, the wait for a connection included: beyond
it, 504. A connection left in the middle of a statement or of a transaction is closed, not used again. If the client goes away, the call goes on
to its end or its limit, as the server's own do.
*The check of the store at the start* reads, by name, the tables and functions of the catalogue; tables of another schema do not trouble it,
provided that this schema is not in the `search_path` of the server's role, and has no index named `record_index_submission_key`. So the
SQL of an extension names its schema. Creating the schema, and the role's rights on it, stay the application's.

**4. The body.** The bytes as sent. The largest size is the extension's `body`, for its addresses only, above or below `max_body`. A body beyond
it is answered 413 with the extension's `marks`, and nothing of it is kept.
*A refusal sent before the body is read reaches a client that is still sending.* Today the server answers and closes at once: the system may then
break the connection, and the client loses the answer. A client that takes a broken connection for a server that is away would send the same body
again for ever. So after such an answer the server ends its own side of the connection, reads what still comes and throws it away, then closes: until
the client ends, for 30 seconds and 256 MiB at most. This holds for the 413, for the 411, and for the refusals of the sign-in that come before a large body
(X3). Whether it holds for the server's own addresses too is X7. A client that sends `Expect: 100-continue` is answered before it sends its body, as today.
A request states its `Content-Length`; a chunked one is answered 411, with the marks too. One that has neither `Content-Length` nor
`Transfer-Encoding` has no body, and is not refused.
*Who asks is checked before a body larger than `max_body` is read* (X3): without it, anyone who reaches the server could make it hold 50 MiB
for each connection, where it is 16 today. Smaller bodies are read first, as today.

**5. The answer.** Any status, content type, headers and bytes. What the server does with it:

| Header | At an extension's address |
|---|---|
| the extension's `marks` | on every answer there: its own, its 403 included, and the server's 401, 403, 411, 413, 500, 503 and 504, and the 302 to the sign-in |
| `X-Content-Type-Options: nosniff` | always |
| `Content-Security-Policy: script-src 'none'; object-src 'none'; base-uri 'none'` | always, so that nothing that was stored runs as a script |
| `Access-Control-Allow-Origin` | **not added** (X2); the extension may give it. At the server's own addresses, as today |
| `Cache-Control: private, no-cache`, `X-Frame-Options: SAMEORIGIN` | for a request of a session, unless the extension gives that header itself |
| `Content-Length`, `Connection`, `Transfer-Encoding` | the server's; those of the extension are dropped |

A value is kept to one line. The answer to `HEAD` is sent without its body. A call that panics is answered 500. Two refusals come before the
address is known, and have no marks: a request that is not HTTP (400), and a head that is too large (431).

**6. The description.** The paths and schemas of `description()` are added to `/openapi.json`, with the server's sign-in applying to them. The
start is refused if a path is not under the segment, or if a schema has a name of the server's or of another extension's.

**7. The log.** One line for each request, as for the server's own: `PUT /letters/{id} -> 200 in 12 ms`. After the segment comes what the
extension puts in `said`, on one line; nothing if it says nothing. The server never writes the query, the body, or the path as sent. What an
extension writes itself with `log` goes to the same place, and is its own affair.

## 5. What does not change

Without an extension, but for X7: the answers, their headers, the log, the checks at the start, `/openapi.json`, the pool, the configuration, for the
generic program and for the generated ones. `run`, `Linked`, `Server::new` and `serve` keep their signatures, and the template compiler
generates what it does today, for Rust and for the other languages. No new dependency.

## 6. What it changes in the code, and its cost

| Where | What | Lines, about |
|---|---|---|
| `provstore-server/src/extension.rs` (new) | the trait and its types, the checks at the start, the call with its time limit and its panic | 200 |
| `provstore-server/src/lib.rs` | the dispatch before the server's own addresses; the headers | 60 |
| `provstore-server/src/http.rs` | the limit of a body asked for once the head is read, instead of one number; the rest of a refused body thrown away | 70 |
| `provstore-server/src/program.rs`, `openapi.rs` | `run_with`; the paths and schemas | 40 |
| `provstore/src/database.rs` (new), `pool.rs` | `Database` and `Connection`; the time limit; a statement cut short | 100 |
| tests | §7 | 380 |
| guide of `modules-rust` | how to write one | 60 |

One stage, without a choice left open once X1–X7 are ruled. The riskiest part is the reading of a request (`http.rs`), as every request passes
through it. What it costs afterwards: the trait, `Request`, `Response` and `Database` become an interface that applications build on, so that a
change to them has to be announced; and an application built on them follows the version of `tokio-postgres` that ProvToolbox has.

## 7. How it is tested

An extension made for the tests, on a throwaway database: each `access`, with a reader, another principal and nobody; the marks on each kind of
answer; a body just under and just over 50 MiB, and one larger than `max_body` without a sign-in, which is not kept; the refusal of a large body, seen by a client that sends all of it
without `Expect`, several times and at several sizes, and by one that never ends its sending; a call that exceeds
its time, one that panics, one that leaves a transaction open, and the next call after each; the pool of the extension used up while
the store records; each refusal of the start; `/openapi.json`; the log, for what must not be in it. The present tests run unchanged, which
is what §5 rests on, with `/openapi.json` compared to that of the version before.

## 8. Questions

**Ruled 2026-12-29**: all as recommended, and "make the limit 50MB". The size is what an extension says (`limits`); the server's `max_body` stays at 16 MiB.

| | Question | Recommended | Otherwise |
|---|---|---|---|
| **X1** | What part of the addresses is an extension's? | **One first segment.** Clashes are seen at the start. | A prefix of several segments, or any path: clashes are harder to see. |
| **X2** | `Access-Control-Allow-Origin: *` at an extension's addresses? | **No**, unless the extension gives it. | As at the server's own addresses: pages of any site can read an answer that needs no sign-in. |
| **X3** | When is the sign-in checked for a large body? | **Before reading it, if it is larger than `max_body`.** | After, as today: simpler by some 20 lines, and anyone can make the server hold the larger size. |
| **X4** | The connections of an extension? | **A pool of its own**, 2 by default. | The store's pool: fewer connections, but slow calls delay recording. |
| **X5** | `tokio-postgres` in the interface? | **Yes**, exported again: typed parameters at no cost. | An interface of our own: more code, and each new type to be added. |
| **X6** | May an extension refuse the start? | **Yes** (`check`), as the store does when its tables are missing. | No: missing tables show at the first call. |
| **X7** | A refused body is read to its end, and thrown away (§4, 4): at which addresses? | **All.** It is the one thing that changes for a server without an extension: the 413 is the same, and now reaches the client. | Those of extensions only: the server's own 413 stays as easily lost as today. |

## 9. What was tried, and what was not

The trait, its types and the example of §3.2 were compiled against stand-ins for `Database`, `Request` and `Response`, outside the
repository. Nothing was run. That `tokio-postgres` maps `SystemTime` to `timestamptz` was read in its source. 
The loss of a 413 was *measured for another repository and not repeated here*, with the HTTP client of JDK 25, the loopback address and a stand-in
server, five requests for each of three sizes over 32 MiB: with a server that answers and closes, the client saw 2 to 4 of the 5; with one that then
reads the rest and throws it away, all 5 each time. This server closes in the first way (`http::connection`), by reading its code.

## 10. As built

The interface is that of §3. What §§3–7 did not say, or said otherwise:

- `limits`, `marks` and `description` are asked once, at the start. A mark that is not a header, or that is one of the server's own (`Content-Length`,
  `Connection`, `Transfer-Encoding`, `X-Content-Type-Options`), refuses the start; so do no connection, or no time.
- A mark replaces a header of the same name in an answer. A name that is not a header's is left out.
- An answer 204 is sent without a body and without `Content-Length`; a status under 200 or over 599 is answered 500.
- `check` has the time of `limits`; it may not end in time or panic: the start is refused.
- A connection is not used again after a statement other than `SELECT`, `INSERT`, `UPDATE`, `DELETE`, `WITH`, `VALUES` and `MERGE`, as it may have changed the session.
- When a call is cut in a statement, PostgreSQL is asked to cancel it. The statement's own limit is the same as the call's, and may come first: the extension
  then sees an error of PostgreSQL (57014) and answers what it wants.
- `COMMIT` after a statement that failed is a `ROLLBACK` for PostgreSQL, and is not told as an error: the statement's error is.
- A request whose body is not read is logged at an extension's address (`PUT /letters -> 413, its body not read`), and as before not at the server's.
- The rest of a refused request is thrown away after every refusal that comes before the body is read: 400 and 431 too.

The example of §3.2 is `modules-rust/provstore-server/examples/letters.rs`, compiled with the tests; it was run as a program on a throwaway database.
Tests: `provstore-server/tests/extension.rs`, and one in `signin.rs`, for what §7 lists. A client that sends all of a refused body without waiting had
its answer 15 times out of 15 (five times each at 50 MiB and one byte, 60 and 90 MiB); without the reading of the rest, the same test fails at the first.
`/openapi.json` is compared with that of a server without an extension, not with a build of the version before.
