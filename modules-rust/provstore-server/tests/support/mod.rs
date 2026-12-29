//! A server of the test's own, a client that speaks to it, and the lines that it logs.
#![allow(dead_code)]

use provstore::descriptor::Catalogue;
use provstore::{Store, StoreConfig};
use provstore_server::{serve, Config, Server};
use std::sync::{Arc, Mutex};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpStream;

#[cfg(feature = "linked")]
#[path = "../../../catalogue-tests/tests/linked/mod.rs"]
pub mod linked;

/// The program that is tested: the generic one, or in catalogue-tests the one built for the catalogue plead.
#[cfg(not(feature = "linked"))]
#[macro_export]
macro_rules! program {
    () => {
        env!("CARGO_BIN_EXE_provstore-server").to_string()
    };
}
#[cfg(feature = "linked")]
#[macro_export]
macro_rules! program {
    () => {
        $crate::support::linked::program()
    };
}

pub const TEMPLATE_JSON: &str = "application/vnd.kcl.prov-template+json";
pub const PRINCIPAL: &str = "X-Principal";

static LINES: Mutex<Vec<String>> = Mutex::new(Vec::new());

struct Kept;

impl log::Log for Kept {
    fn enabled(&self, _: &log::Metadata) -> bool {
        true
    }
    fn log(&self, record: &log::Record) {
        LINES.lock().unwrap().push(format!("{} {} {}", record.level(), record.target(), record.args()));
    }
    fn flush(&self) {}
}

/// Keeps what is logged from now on, at every level, by the store, the server and the libraries they use: the level, who logged, what.
pub fn keep_logs() {
    let _ = log::set_logger(&Kept).map(|()| log::set_max_level(log::LevelFilter::Trace));
}

pub fn logs() -> Vec<String> {
    LINES.lock().unwrap().clone()
}

pub struct Running {
    pub address: String,
    pub server: Arc<Server>,
    stop: Option<tokio::sync::oneshot::Sender<()>>,
    task: Option<tokio::task::JoinHandle<()>>,
}

impl Running {
    /// Asks the server to stop, and waits until it has.
    pub async fn stop(&mut self) {
        if let Some(stop) = self.stop.take() {
            let _ = stop.send(());
        }
        if let Some(task) = self.task.take() {
            task.await.unwrap();
        }
    }
}

pub fn config() -> Config {
    Config::read(r#"{"database": "", "descriptor": "", "listen": "127.0.0.1:0", "access": "open"}"#, &|_| None).unwrap()
}

/// A server on a free port of the loopback interface.
pub async fn start(store: StoreConfig, catalogue: &Catalogue, config: Config) -> Running {
    start_with(store, catalogue, config, Vec::new()).await
}

/// The same, with calls of an application's own.
pub async fn start_with(store: StoreConfig, catalogue: &Catalogue, config: Config, extensions: Vec<Arc<dyn provstore_server::Extension>>) -> Running {
    let store = Store::connect(store.readers(config.readers.clone()), catalogue.clone()).await.unwrap();
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let address = listener.local_addr().unwrap().to_string();
    let mut server = Server::new(store, config).unwrap();
    // (the same tests run in catalogue-tests on a server that has the builders of the catalogue)
    #[cfg(feature = "linked")]
    if let Some(documents) = linked::builders_of(catalogue) {
        server = server.with_documents(documents).unwrap();
    }
    server = server.with_extensions(extensions).await.unwrap();
    if let Some(bearer) = &mut server.bearer {
        // (a test does not wait a minute for keys to be asked again)
        bearer.retry = std::time::Duration::from_millis(50);
    }
    let server = Arc::new(server);
    let (stop, stopped) = tokio::sync::oneshot::channel::<()>();
    let task = tokio::spawn(serve(server.clone(), listener, async move {
        let _ = stopped.await;
    }));
    Running { address, server, stop: Some(stop), task: Some(task) }
}

#[derive(Debug, Clone)]
pub struct Answer {
    pub status: u16,
    pub headers: Vec<(String, String)>,
    pub body: String,
}

impl Answer {
    pub fn header(&self, name: &str) -> Option<&str> {
        self.headers(name).into_iter().next()
    }

    pub fn headers(&self, name: &str) -> Vec<&str> {
        self.headers.iter().filter(|(n, _)| n.eq_ignore_ascii_case(name)).map(|(_, v)| v.as_str()).collect()
    }

    pub fn json(&self) -> serde_json::Value {
        serde_json::from_str(&self.body).unwrap_or_else(|e| panic!("{e}: {} {}", self.status, self.body))
    }
}

/// Reads one answer from a connection.
pub async fn read_answer(stream: &mut TcpStream) -> Option<Answer> {
    let mut buffer = Vec::new();
    let head = loop {
        if let Some(at) = buffer.windows(4).position(|w| w == b"\r\n\r\n") {
            break at;
        }
        let mut chunk = [0u8; 16384];
        match stream.read(&mut chunk).await {
            Ok(n) if n > 0 => buffer.extend_from_slice(&chunk[..n]),
            _ => return None,
        }
    };
    let text = String::from_utf8_lossy(&buffer[..head]).into_owned();
    let mut lines = text.split("\r\n");
    let status = lines.next()?.split(' ').nth(1)?.parse().ok()?;
    let headers: Vec<(String, String)> = lines.filter_map(|l| l.split_once(": ")).map(|(n, v)| (n.to_string(), v.to_string())).collect();
    let length: usize = headers.iter().find(|(n, _)| n.eq_ignore_ascii_case("content-length")).and_then(|(_, v)| v.parse().ok())?;
    let mut body = buffer[head + 4..].to_vec();
    while body.len() < length {
        let mut chunk = [0u8; 65536];
        match stream.read(&mut chunk).await {
            Ok(n) if n > 0 => body.extend_from_slice(&chunk[..n]),
            _ => return None,
        }
    }
    assert_eq!(body.len(), length, "the body is of the length stated");
    Some(Answer { status, headers, body: String::from_utf8(body).unwrap() })
}

pub fn request(method: &str, path: &str, headers: &[(&str, &str)], body: &str) -> Vec<u8> {
    let mut text = format!("{method} {path} HTTP/1.1\r\nHost: store\r\n");
    for (name, value) in headers {
        text.push_str(&format!("{name}: {value}\r\n"));
    }
    if !body.is_empty() || method == "POST" {
        text.push_str(&format!("Content-Length: {}\r\n", body.len()));
    }
    text.push_str("\r\n");
    text.push_str(body);
    text.into_bytes()
}

/// One request on a connection of its own.
pub async fn call(address: &str, method: &str, path: &str, headers: &[(&str, &str)], body: &str) -> Answer {
    let mut stream = TcpStream::connect(address).await.expect("the server takes a connection");
    stream.write_all(&request(method, path, headers, body)).await.unwrap();
    read_answer(&mut stream).await.unwrap_or_else(|| panic!("no answer to {method} {path}"))
}

/// A connection that is kept, for a test that asks thousands of questions: one for each would use the ports of the machine.
pub struct Conversation(TcpStream);

impl Conversation {
    pub async fn open(address: &str) -> Conversation {
        Conversation(TcpStream::connect(address).await.expect("the server takes a connection"))
    }

    pub async fn ask(&mut self, method: &str, path: &str, principal: &str, body: &str) -> Answer {
        self.0.write_all(&request(method, path, &[(PRINCIPAL, principal)], body)).await.unwrap();
        read_answer(&mut self.0).await.unwrap_or_else(|| panic!("no answer to {method} {path}"))
    }
}

pub async fn get(address: &str, path: &str, principal: &str) -> Answer {
    call(address, "GET", path, &[(PRINCIPAL, principal)], "").await
}

pub async fn post(address: &str, path: &str, principal: &str, body: &serde_json::Value) -> Answer {
    call(address, "POST", path, &[(PRINCIPAL, principal), ("Content-Type", "application/json")], &body.to_string()).await
}

/// A submission, as a client of the Java service sends it.
pub async fn submit(address: &str, principal: &str, key: Option<&str>, body: &serde_json::Value) -> Answer {
    let mut headers = vec![(PRINCIPAL, principal), ("Content-Type", TEMPLATE_JSON), ("Accept", TEMPLATE_JSON), ("Accept-PROV-hash", "SHA3-512")];
    if let Some(key) = key {
        headers.push(("Idempotency-Key", key));
    }
    call(address, "POST", "/statements", &headers, &body.to_string()).await
}

pub fn base64_decoded(text: &str) -> String {
    let value = |c: u8| b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".iter().position(|a| *a == c).map(|p| p as u32);
    let mut out = Vec::new();
    for chunk in text.as_bytes().chunks(4) {
        let digits: Vec<u32> = chunk.iter().filter_map(|c| value(*c)).collect();
        let n = digits.iter().fold(0u32, |n, d| (n << 6) | d) << (6 * (4 - digits.len()));
        out.extend_from_slice(&n.to_be_bytes()[1..digits.len()]);
    }
    String::from_utf8(out).unwrap()
}

/// Runs a test on a thread with a stack large enough for its future, which in an unoptimised build is large.
pub fn run<F: std::future::Future<Output = ()> + 'static>(test: fn() -> F) {
    std::thread::Builder::new()
        .stack_size(64 * 1024 * 1024)
        .spawn(move || tokio::runtime::Builder::new_multi_thread().enable_all().thread_stack_size(16 * 1024 * 1024).build().unwrap().block_on(test()))
        .unwrap()
        .join()
        .unwrap_or_else(|panic| std::panic::resume_unwind(panic));
}
