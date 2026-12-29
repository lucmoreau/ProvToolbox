//! Calls of an application's own, at an address of the server: with its sign-in, and connections to its database.
//!
//! An application implements [`Extension`], and its program hands it over: [`run_with`](crate::run_with). See
//! `docs/design/RUST-SERVER-EXTENSIONS-DESIGN.md`, and the guide of `modules-rust`.

use crate::http::{percent_decoded, Request, Response};
use crate::{openapi, Access, Server};
use provstore::Database;
use serde_json::{json, Map, Value as Json};
use std::future::Future;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::pin::Pin;
use std::sync::Arc;
use std::task::Poll;
use std::time::Duration;

pub type Answering<'a> = Pin<Box<dyn Future<Output = Answer> + Send + 'a>>;
pub type Checking<'a> = Pin<Box<dyn Future<Output = Result<(), String>> + Send + 'a>>;

/// The first segments of the server's own addresses, and of its sign-in's.
const TAKEN: [&str; 17] = [
    "health", "openapi.json", "statements", "template", "templates", "live", "hash", "rehash", "query", "record", "explanation", "mentioning", "traversal", "signin", "callback", "signout", "session",
];
/// What the server says of an answer, and an extension does not.
const OWN: [&str; 4] = ["content-length", "connection", "transfer-encoding", "x-content-type-options"];

/// Calls of an application's own. All but [`answer`](Extension::answer) is asked once, at the start.
pub trait Extension: Send + Sync {
    /// The first segment of its addresses, under `path_prefix`: small letters, digits and `-`.
    fn segment(&self) -> &str;

    /// Answers a request at one of its addresses, whatever the method: who asks is known, and the body is read.
    fn answer<'a>(&'a self, call: Call<'a>) -> Answering<'a>;

    /// The largest body, the connections, the time.
    fn limits(&self) -> Limits {
        Limits::default()
    }

    /// Headers on every answer at its addresses, those that the server refuses included.
    fn marks(&self) -> Vec<(String, String)> {
        Vec::new()
    }

    /// Its paths and schemas in `/openapi.json`.
    fn description(&self) -> Description {
        Description::default()
    }

    /// Looked at once, before anything is served: an error refuses the start (its tables are not there, for example).
    fn check<'a>(&'a self, _database: &'a Database) -> Checking<'a> {
        Box::pin(async { Ok(()) })
    }
}

/// A request at an address of an extension.
pub struct Call<'a> {
    /// The method, the headers, the query, and the body as the bytes that were sent.
    pub request: &'a Request,
    /// What follows the segment, decoded: `["17", "scan"]` for `/letters/17/scan`.
    pub path: &'a [&'a str],
    pub caller: Caller<'a>,
    /// The extension's own connections, to the database of the store.
    pub database: &'a Database,
}

/// Who asks.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Caller<'a> {
    /// `nil` if nobody is asked, or if the proxy named nobody.
    pub principal: &'a str,
    /// Whether the principal is among `readers`.
    pub reader: bool,
    /// Whether nobody is asked at all: `access` is `open`.
    pub open: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Limits {
    /// The largest body, in bytes. None, as by default: `max_body` of the configuration.
    pub body: Option<usize>,
    /// Connections to the database, at once. 2 by default.
    pub connections: usize,
    /// For the whole call, and for each statement. 60 seconds by default.
    pub time: Duration,
}

impl Default for Limits {
    fn default() -> Limits {
        Limits { body: None, connections: 2, time: Duration::from_secs(60) }
    }
}

/// What an extension answers.
pub struct Answer {
    pub response: Response,
    /// What the log shows after the segment: `/{id}/scan`, for example. Never what a person sent.
    pub said: String,
}

impl Answer {
    pub fn new(response: Response, said: impl Into<String>) -> Answer {
        Answer { response, said: said.into() }
    }
}

#[derive(Debug, Clone, Default)]
pub struct Description {
    /// Paths of OpenAPI 3.0, each under `/segment`.
    pub paths: Map<String, Json>,
    pub schemas: Map<String, Json>,
}

/// An extension in its place, with what it said at the start.
pub(crate) struct Mounted {
    extension: Arc<dyn Extension>,
    segment: String,
    limits: Limits,
    marks: Vec<(String, String)>,
    pub(crate) description: Description,
    database: Database,
}

/// Why a call did not come to its end.
enum Cut {
    Time,
    Panic,
}

/// The outcome of a future, within this time, and whether it panics or not.
async fn within<T>(time: Duration, future: impl Future<Output = T>) -> Result<T, Cut> {
    let mut future = Box::pin(future);
    let caught = std::future::poll_fn(|context| match catch_unwind(AssertUnwindSafe(|| future.as_mut().poll(context))) {
        Ok(Poll::Pending) => Poll::Pending,
        Ok(Poll::Ready(outcome)) => Poll::Ready(Ok(outcome)),
        Err(_) => Poll::Ready(Err(Cut::Panic)),
    });
    tokio::time::timeout(time, caught).await.unwrap_or(Err(Cut::Time))
}

/// On one line.
fn line(text: &str) -> String {
    text.replace(|c: char| c.is_control(), " ")
}

fn is_header(name: &str) -> bool {
    !name.is_empty() && name.bytes().all(|b| b.is_ascii_alphanumeric() || b"!#$%&'*+-.^_`|~".contains(&b))
}

impl Mounted {
    pub(crate) fn address(&self) -> String {
        format!("/{}", self.segment)
    }

    fn body(&self, max_body: usize) -> usize {
        self.limits.body.unwrap_or(max_body)
    }

    pub(crate) fn bounds(&self, max_body: usize) -> String {
        format!("a body of {} bytes at most, {} connections to the database, {} ms for a call", self.body(max_body), self.limits.connections, self.limits.time.as_millis())
    }

    /// An answer at an address of the extension, with the headers that it has there.
    fn finished(&self, mut response: Response, session: bool) -> Response {
        let given = |response: &Response, name: &str| response.headers.iter().any(|(n, _)| n.eq_ignore_ascii_case(name));
        let ours = |name: &str| OWN.iter().copied().chain(self.marks.iter().map(|(mark, _)| mark.as_str())).any(|n| n.eq_ignore_ascii_case(name));
        response.headers.retain(|(name, _)| is_header(name) && !ours(name));
        response.headers.extend(self.marks.iter().cloned());
        for (_, value) in &mut response.headers {
            *value = line(value);
        }
        if session {
            for (name, value) in [("Cache-Control", "private, no-cache"), ("X-Frame-Options", "SAMEORIGIN")] {
                if !given(&response, name) {
                    response = response.header(name, value);
                }
            }
        }
        response.header("Content-Security-Policy", "script-src 'none'; object-src 'none'; base-uri 'none'").header("X-Content-Type-Options", "nosniff")
    }
}

impl Server {
    /// The server, with calls of an application's own. An error if two are at one address, or one at an address of the server; if what one
    /// says of itself cannot be; or if one refuses the start.
    pub async fn with_extensions(mut self, extensions: Vec<Arc<dyn Extension>>) -> Result<Server, String> {
        for extension in extensions {
            let segment = extension.segment().to_string();
            let wrong = |why: String| Err(format!("the extension {segment:?}: {why}"));
            if TAKEN.contains(&segment.as_str()) {
                return wrong("this is an address of the server".into());
            }
            if segment.is_empty() || !segment.bytes().all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-') {
                return wrong("a segment is of small letters, digits and -".into());
            }
            if self.extensions.iter().any(|other| other.segment == segment) {
                return wrong("another extension has this address".into());
            }
            let (limits, marks, description) = (extension.limits(), extension.marks(), extension.description());
            if limits.connections == 0 || limits.time.is_zero() {
                return wrong("it has one connection at least, and some time".into());
            }
            if let Some((name, _)) = marks.iter().find(|(name, _)| !is_header(name) || OWN.iter().any(|own| own.eq_ignore_ascii_case(name))) {
                return wrong(format!("{name:?} is not a header that it can give"));
            }
            let address = format!("/{segment}");
            if let Some(path) = description.paths.keys().find(|path| !path.strip_prefix(address.as_str()).is_some_and(|rest| rest.is_empty() || rest.starts_with('/'))) {
                return wrong(format!("it describes {path}, which is not under {address}"));
            }
            // (with those of the extensions before it)
            let described = openapi::description(&self);
            if let Some(schema) = description.schemas.keys().find(|schema| described["components"]["schemas"].get(schema.as_str()).is_some()) {
                return wrong(format!("there is another schema {schema}"));
            }
            let database = self.store.database(limits.connections, limits.time);
            match within(limits.time, async { extension.check(&database).await }).await {
                Ok(Ok(())) => {}
                Ok(Err(why)) => return wrong(why),
                Err(Cut::Time) => return wrong("its check did not end in the time that it has".into()),
                Err(Cut::Panic) => return wrong("its check panicked".into()),
            }
            self.extensions.push(Mounted { extension, segment, limits, marks, description, database });
        }
        Ok(self)
    }

    /// The extension that has this address, and what follows its segment.
    pub(crate) fn extension_at<'m, 'a, 's>(&'m self, segments: &'a [&'s str]) -> Option<(&'m Mounted, &'a [&'s str])> {
        if self.extensions.is_empty() {
            return None;
        }
        let mut rest = segments;
        for above in self.config.path_prefix.split('/').filter(|s| !s.is_empty()) {
            rest = rest.split_first().filter(|(first, _)| **first == above)?.1;
        }
        let (first, rest) = rest.split_first()?;
        self.extensions.iter().find(|mounted| mounted.segment == *first).map(|mounted| (mounted, rest))
    }

    /// The same, for a request of which the head only is read.
    fn extension_of(&self, head: &Request) -> Option<&Mounted> {
        let segments: Vec<String> = head.target.split('?').next().unwrap_or("").split('/').filter(|s| !s.is_empty()).map(percent_decoded).collect();
        self.extension_at(&segments.iter().map(String::as_str).collect::<Vec<_>>()).map(|(mounted, _)| mounted)
    }

    /// Whether a body of this length is to be read, by the head of the request; else the answer. Who asks is known before a body larger
    /// than `max_body` is read.
    pub(crate) async fn admits(&self, head: &Request, length: usize) -> Result<(), Response> {
        let mounted = self.extension_of(head);
        let limit = mounted.map_or(self.config.max_body, |mounted| mounted.body(self.config.max_body));
        if length > limit {
            return Err(Response::text(413, &format!("the body of a request is of {limit} bytes at most")));
        }
        if length > self.config.max_body {
            self.principal(head).await.map_err(|refused| self.unknown_caller(head, refused))?;
        }
        Ok(())
    }

    /// The answer to a request whose body is not read. At an address of an extension it has the headers of the others there, and is logged.
    pub(crate) fn unread(&self, head: &Request, response: Response) -> Response {
        let Some(mounted) = self.extension_of(head) else { return response };
        log::info!("{} {} -> {}, its body not read", head.method, mounted.address(), response.status);
        mounted.finished(response, false)
    }

    /// A refusal of the sign-in, which nobody keeps.
    fn unknown_caller(&self, request: &Request, refused: Response) -> Response {
        if self.signin.is_some() && request.header("authorization").is_none() { refused.header("Cache-Control", "no-store") } else { refused }
    }

    /// The response of an extension, and what the request was, as it may be logged.
    pub(crate) async fn extended(&self, request: &Request, mounted: &Mounted, path: &[&str]) -> (Response, String) {
        let address = mounted.address();
        let (principal, session) = match self.principal(request).await {
            Ok(asked) => asked,
            Err(refused) => return (mounted.finished(self.unknown_caller(request, refused), false), address),
        };
        let caller = Caller { principal: &principal, reader: self.config.readers.contains(&principal), open: self.config.access == Access::Open };
        let call = Call { request, path, caller, database: &mounted.database };
        let failed = |status: u16, error: &str, message: &str| Answer::new(Response::json(status, &json!({"error": error, "message": message})), "");
        let answer = match within(mounted.limits.time, async { mounted.extension.answer(call).await }).await {
            // (an answer of HTTP that ends a request)
            Ok(answer) if (200..600).contains(&answer.response.status) => answer,
            Ok(answer) => {
                log::warn!("{address}: its answer has the status {}", answer.response.status);
                failed(500, "failed", "this call failed")
            }
            Err(Cut::Panic) => {
                log::warn!("{address}: a call panicked");
                failed(500, "failed", "this call failed")
            }
            Err(Cut::Time) => failed(504, "timeout", "this call did not end in the time that it has"),
        };
        (mounted.finished(answer.response, session), format!("{address}{}", line(&answer.said)))
    }
}
