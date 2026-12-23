//! `provstore-server [configuration.json]`: the provenance store over HTTP. See the crate's documentation.

use provstore_server::{serve, Config, Server};
use std::sync::Arc;

/// Lines on the standard error: what the server did, never what a record holds.
struct Lines;

impl log::Log for Lines {
    fn enabled(&self, metadata: &log::Metadata) -> bool {
        metadata.level() <= log::Level::Info
    }
    fn log(&self, record: &log::Record) {
        if self.enabled(record.metadata()) {
            eprintln!("{} {}", record.level(), record.args());
        }
    }
    fn flush(&self) {}
}

#[tokio::main]
async fn main() -> std::process::ExitCode {
    let _ = log::set_logger(&Lines).map(|()| log::set_max_level(log::LevelFilter::Info));
    let text = match std::env::args().nth(1) {
        Some(file) => match std::fs::read_to_string(&file) {
            Ok(text) => text,
            Err(e) => {
                eprintln!("the configuration {file}: {e}");
                return std::process::ExitCode::from(2);
            }
        },
        None => String::new(),
    };
    let started = async {
        let config = Config::read(&text, &|name| std::env::var(name).ok())?;
        let store = config.open().await?;
        let listener = tokio::net::TcpListener::bind(&config.listen).await.map_err(|e| format!("listening on {}: {e}", config.listen))?;
        Ok::<_, String>((Arc::new(Server { store, config }), listener))
    };
    let (server, listener) = match started.await {
        Ok(started) => started,
        Err(message) => {
            eprintln!("{message}");
            return std::process::ExitCode::from(2);
        }
    };
    log::info!("the catalogue {} on {}; the principal of a request: {}", server.store.catalogue().name.as_deref().unwrap_or("(unnamed)"), server.config.listen, server.config.principal_header.as_deref().map_or("nil, always".to_string(), |h| format!("the header {h}")));
    let stop = async {
        let mut terminate = tokio::signal::unix::signal(tokio::signal::unix::SignalKind::terminate()).expect("a handler of the signal to end");
        tokio::select! {
            _ = tokio::signal::ctrl_c() => {}
            _ = terminate.recv() => {}
        }
    };
    serve(server, listener, stop).await;
    log::info!("stopped");
    std::process::ExitCode::SUCCESS
}
