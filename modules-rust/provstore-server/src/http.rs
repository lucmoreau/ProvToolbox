//! HTTP/1.1, as much of it as the server needs: a request with a body of a stated length, an answer of a stated length, and
//! connections kept open.

use crate::Server;
use serde_json::Value as Json;
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpStream;

const MAX_HEAD: usize = 64 * 1024;
const IDLE: Duration = Duration::from_secs(60);
/// How long, and how much, of a refused body is read and thrown away.
const REST: Duration = Duration::from_secs(30);
const REST_BYTES: usize = 256 * 1024 * 1024;

#[derive(Debug, Clone)]
pub struct Request {
    pub method: String,
    /// The path and the query, as sent.
    pub target: String,
    /// The headers, their names in lower case.
    pub headers: Vec<(String, String)>,
    pub body: Vec<u8>,
}

impl Request {
    /// A header, by its name in any case.
    pub fn header(&self, name: &str) -> Option<&str> {
        let name = name.to_lowercase();
        self.headers.iter().find(|(n, _)| *n == name).map(|(_, v)| v.as_str())
    }

    /// A parameter of the query.
    pub fn query(&self, name: &str) -> Option<String> {
        let (_, query) = self.target.split_once('?')?;
        query.split('&').filter_map(|pair| pair.split_once('=')).find(|(n, _)| *n == name).map(|(_, v)| percent_decoded(v))
    }

    /// The body as JSON; an error that says where it is not.
    pub fn json(&self) -> Result<Json, String> {
        serde_json::from_slice(&self.body).map_err(|e| format!("the body is not JSON: {e}"))
    }

    /// The body as JSON, or this value if there is no body.
    pub fn json_or(&self, default: Json) -> Result<Json, String> {
        if self.body.iter().all(u8::is_ascii_whitespace) {
            Ok(default)
        } else {
            self.json()
        }
    }
}

#[derive(Debug, Clone)]
pub struct Response {
    pub status: u16,
    pub headers: Vec<(String, String)>,
    pub body: Vec<u8>,
}

impl Response {
    pub fn new(status: u16, content_type: &str, body: Vec<u8>) -> Response {
        Response { status, headers: vec![("Content-Type".into(), content_type.into())], body }
    }

    pub fn json(status: u16, body: &Json) -> Response {
        Response::new(status, "application/json", body.to_string().into_bytes())
    }

    pub fn text(status: u16, body: &str) -> Response {
        Response::new(status, "text/plain", body.as_bytes().to_vec())
    }

    /// With one more header; a value is kept to one line.
    pub fn header(mut self, name: &str, value: &str) -> Response {
        self.headers.push((name.to_string(), value.replace(['\r', '\n'], " ")));
        self
    }

    fn reason(&self) -> &'static str {
        match self.status {
            200 => "OK",
            201 => "Created",
            202 => "Accepted",
            204 => "No Content",
            302 => "Found",
            303 => "See Other",
            304 => "Not Modified",
            400 => "Bad Request",
            401 => "Unauthorized",
            403 => "Forbidden",
            404 => "Not Found",
            405 => "Method Not Allowed",
            406 => "Not Acceptable",
            408 => "Request Timeout",
            409 => "Conflict",
            411 => "Length Required",
            413 => "Content Too Large",
            412 => "Precondition Failed",
            415 => "Unsupported Media Type",
            422 => "Unprocessable Content",
            429 => "Too Many Requests",
            431 => "Request Header Fields Too Large",
            500 => "Internal Server Error",
            501 => "Not Implemented",
            503 => "Service Unavailable",
            504 => "Gateway Timeout",
            _ => "",
        }
    }

    /// The answer as it is sent; to `HEAD`, without its body.
    fn bytes(&self, close: bool, head: bool) -> Vec<u8> {
        let mut out = format!("HTTP/1.1 {} {}\r\n", self.status, self.reason());
        for (name, value) in &self.headers {
            out.push_str(&format!("{name}: {value}\r\n"));
        }
        // (an answer 204 has neither a body nor its length)
        if self.status != 204 {
            out.push_str(&format!("Content-Length: {}\r\n", self.body.len()));
        }
        out.push_str(if close { "Connection: close\r\n\r\n" } else { "\r\n" });
        let mut bytes = out.into_bytes();
        if !head && self.status != 204 {
            bytes.extend_from_slice(&self.body);
        }
        bytes
    }
}

/// `%41` is `A`; what is not such a code is left as it is.
pub fn percent_decoded(text: &str) -> String {
    let bytes = text.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        let code = (bytes[i] == b'%').then(|| bytes.get(i + 1..i + 3)).flatten().and_then(|hex| u8::from_str_radix(std::str::from_utf8(hex).ok()?, 16).ok());
        match code {
            Some(byte) => {
                out.push(byte);
                i += 3;
            }
            None => {
                out.push(bytes[i]);
                i += 1;
            }
        }
    }
    String::from_utf8_lossy(&out).into_owned()
}

/// What is wrong with a request, as the answer to it.
enum Refusal {
    /// The connection ended, or said nothing for too long: no answer.
    Gone,
    Answer(Response),
}

async fn read_request(stream: &mut TcpStream, buffer: &mut Vec<u8>, server: &Server) -> Result<Request, Refusal> {
    // the head: up to the empty line
    let (head_length, method, target, headers) = loop {
        let mut parsed = [httparse::EMPTY_HEADER; 64];
        let mut request = httparse::Request::new(&mut parsed);
        match request.parse(buffer) {
            Ok(httparse::Status::Complete(length)) => {
                let headers = request.headers.iter().map(|h| (h.name.to_lowercase(), String::from_utf8_lossy(h.value).trim().to_string())).collect::<Vec<_>>();
                break (length, request.method.unwrap_or("").to_string(), request.path.unwrap_or("").to_string(), headers);
            }
            Ok(httparse::Status::Partial) if buffer.len() > MAX_HEAD => return Err(Refusal::Answer(Response::text(431, "the head of the request is too large"))),
            Ok(httparse::Status::Partial) => {}
            Err(e) => return Err(Refusal::Answer(Response::text(400, &format!("not a request of HTTP/1.1: {e}")))),
        }
        let mut chunk = [0u8; 8192];
        match tokio::time::timeout(IDLE, stream.read(&mut chunk)).await {
            Ok(Ok(n)) if n > 0 => buffer.extend_from_slice(&chunk[..n]),
            _ => return Err(Refusal::Gone),
        }
    };
    buffer.drain(..head_length);
    let mut request = Request { method, target, headers, body: Vec::new() };
    let refused = |response: Response| Err(Refusal::Answer(server.unread(&request, response)));
    if request.header("transfer-encoding").is_some() {
        return refused(Response::text(411, "a request states the length of its body: Content-Length"));
    }
    let length = match request.header("content-length").map(str::parse::<usize>) {
        None => 0,
        Some(Ok(length)) => length,
        Some(Err(_)) => return refused(Response::text(400, "Content-Length is not a number")),
    };
    if let Err(response) = server.admits(&request, length).await {
        return refused(response);
    }
    if request.header("expect").is_some_and(|e| e.eq_ignore_ascii_case("100-continue")) && stream.write_all(b"HTTP/1.1 100 Continue\r\n\r\n").await.is_err() {
        return Err(Refusal::Gone);
    }
    while buffer.len() < length {
        let mut chunk = [0u8; 65536];
        match tokio::time::timeout(IDLE, stream.read(&mut chunk)).await {
            Ok(Ok(n)) if n > 0 => buffer.extend_from_slice(&chunk[..n]),
            _ => return Err(Refusal::Gone),
        }
    }
    // (a large body is not copied)
    request.body = if buffer.len() == length { std::mem::take(buffer) } else { buffer.drain(..length).collect() };
    Ok(request)
}

async fn thrown_away(stream: &mut TcpStream) {
    let mut chunk = vec![0u8; 65536];
    let mut left = REST_BYTES;
    let _ = tokio::time::timeout(REST, async {
        while left > 0 {
            match stream.read(&mut chunk).await {
                Ok(n) if n > 0 => left = left.saturating_sub(n),
                _ => break,
            }
        }
    })
    .await;
}

/// Serves the requests of a connection, one after the other, until it closes.
pub(crate) async fn connection(mut stream: TcpStream, server: &Server) {
    let _ = stream.set_nodelay(true);
    let mut buffer = Vec::new();
    loop {
        match read_request(&mut stream, &mut buffer, server).await {
            Ok(request) => {
                let close = request.header("connection").is_some_and(|c| c.eq_ignore_ascii_case("close"));
                let head = request.method == "HEAD";
                let response = server.answer(&request).await;
                if stream.write_all(&response.bytes(close, head)).await.is_err() || close {
                    break;
                }
            }
            Err(Refusal::Answer(response)) => {
                // what follows on the connection cannot be told from the request that was refused: answered, and closed. But a client
                // that is still sending would lose the answer if the connection broke: what it sends is thrown away until it ends
                if stream.write_all(&response.bytes(true, false)).await.is_ok() && stream.shutdown().await.is_ok() {
                    thrown_away(&mut stream).await;
                }
                return;
            }
            Err(Refusal::Gone) => break,
        }
    }
    let _ = stream.shutdown().await;
}
