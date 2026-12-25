//! `provstore-server [configuration.json]`: the provenance store over HTTP. See the crate's documentation.
//! `provstore-server install catalogue.sql [configuration.json]`: installs the catalogue in the database, and ends.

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
    let mut arguments: Vec<String> = std::env::args().skip(1).collect();
    let install = if arguments.first().is_some_and(|a| a == "install") {
        if arguments.len() < 2 {
            eprintln!("provstore-server install catalogue.sql [configuration.json]");
            return std::process::ExitCode::from(2);
        }
        arguments.remove(0);
        Some(arguments.remove(0))
    } else {
        None
    };
    let text = match arguments.first() {
        Some(file) => match std::fs::read_to_string(file) {
            Ok(text) => text,
            Err(e) => {
                eprintln!("the configuration {file}: {e}");
                return std::process::ExitCode::from(2);
            }
        },
        None => String::new(),
    };
    if let Some(script) = install {
        // (the notices of PostgreSQL about what a script finds or not are not said)
        log::set_max_level(log::LevelFilter::Warn);
        let installed = async {
            let sql = std::fs::read_to_string(&script).map_err(|e| format!("the script {script}: {e}"))?;
            Config::read(&text, &|name| std::env::var(name).ok())?.install(&sql).await
        };
        return match installed.await {
            Ok(()) => {
                eprintln!("installed");
                std::process::ExitCode::SUCCESS
            }
            Err(message) => {
                eprintln!("{message}");
                std::process::ExitCode::from(1)
            }
        };
    }
    let started = async {
        let config = Config::read(&text, &|name| std::env::var(name).ok())?;
        let store = config.open().await?;
        let listener = tokio::net::TcpListener::bind(&config.listen).await.map_err(|e| format!("listening on {}: {e}", config.listen))?;
        Ok::<_, String>((Arc::new(Server::new(store, config)?), listener))
    };
    let (server, listener) = match started.await {
        Ok(started) => started,
        Err(message) => {
            eprintln!("{message}");
            return std::process::ExitCode::from(2);
        }
    };
    log::info!("the catalogue {} on {}; the principal of a request: {}", server.store.catalogue().name.as_deref().unwrap_or("(unnamed)"), server.config.listen, match (&server.bearer, &server.config.principal_header) {
        (Some(bearer), _) => bearer.described(),
        (None, Some(header)) => format!("the header {header}"),
        (None, None) => "nil, always".to_string(),
    });
    if !server.config.path_prefix.is_empty() {
        log::info!("the paths are under {}", server.config.path_prefix);
    }
    if let Some(explainer) = &server.config.explainer {
        log::info!("records are explained by {explainer}");
    }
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
