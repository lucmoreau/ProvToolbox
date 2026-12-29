//! The program: its arguments, its configuration, its log and its end.

use crate::{serve, Access, Config, Extension, Server};
use prov_model::Documents;
use std::process::ExitCode;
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

/// What a program built for a catalogue has of it, from the crate that the template compiler generates.
#[derive(Clone)]
pub struct Linked {
    pub descriptor: &'static str,
    pub sql: &'static str,
    pub documents: Arc<dyn Documents>,
}

/// The program: `[configuration.json]` serves; `install [configuration.json]` installs the catalogue in the database, and ends. The
/// `renew-hashes [--write] [--drop-signatures] [configuration.json]` computes again the hashes that a version before 2.6.1 kept, and ends. The
/// generic program (`None`) is told of its catalogue: by `descriptor` in the configuration, and `install catalogue.sql [configuration.json]`.
pub fn run(linked: Option<Linked>) -> ExitCode {
    run_with(linked, Vec::new())
}

/// The same program, whose server also answers calls of an application's own. The installation, and `renew-hashes`, do not look at them.
pub fn run_with(linked: Option<Linked>, extensions: Vec<Arc<dyn Extension>>) -> ExitCode {
    match tokio::runtime::Builder::new_multi_thread().enable_all().build() {
        Ok(runtime) => runtime.block_on(program(linked, extensions)),
        Err(e) => {
            eprintln!("{e}");
            ExitCode::from(2)
        }
    }
}

fn configured(linked: &Option<Linked>, text: &str) -> Result<Config, String> {
    let environment = |name: &str| std::env::var(name).ok();
    match linked {
        Some(linked) => Config::read_linked(linked.descriptor, text, &environment),
        None => Config::read(text, &environment),
    }
}

/// What `renew-hashes` found: the hashes that are left on the standard output, one to a line; the numbers on the standard error.
fn told(renewed: &provstore::Renewed, renewal: provstore::Renewal) {
    use provstore::Left;
    let why = |left: Left| match left {
        Left::NotOfTheRecord => "not the hash of the record",
        Left::NoRecord => "no such record",
        Left::Signed => "of the former line, and signed",
    };
    for left in &renewed.left {
        println!("{}\t{}\t{}\t{}", left.index, left.template, left.id, why(left.why));
    }
    let of = |left: Left| renewed.left.iter().filter(|l| l.why == left).count();
    eprintln!("{} hashes are those of their records", renewed.current);
    eprintln!("{} hashes of the former line: {}", renewed.former, if renewal.write { "replaced" } else { "to be replaced, with --write" });
    eprintln!("{} are left, of the former line and signed: replaced with --drop-signatures", of(Left::Signed));
    eprintln!("{} are left, not those of their records, which were changed, or never had their own hash", of(Left::NotOfTheRecord));
    eprintln!("{} are left, of records that are not in the store", of(Left::NoRecord));
    eprintln!("{} rows of record_index have no hash, and {} are of no template of this catalogue", renewed.without, renewed.elsewhere);
}

async fn program(linked: Option<Linked>, extensions: Vec<Arc<dyn Extension>>) -> ExitCode {
    let _ = log::set_logger(&Lines).map(|()| log::set_max_level(log::LevelFilter::Info));
    let mut arguments: Vec<String> = std::env::args().skip(1).collect();
    let install = arguments.first().is_some_and(|a| a == "install");
    let renew = arguments.first().is_some_and(|a| a == "renew-hashes");
    let mut renewal = provstore::Renewal::default();
    if renew {
        arguments.remove(0);
        while let Some(option) = arguments.first().filter(|a| a.starts_with("--")) {
            match option.as_str() {
                "--write" => renewal.write = true,
                "--drop-signatures" => renewal.drop_signatures = true,
                _ => {
                    eprintln!("renew-hashes [--write] [--drop-signatures] [configuration.json]: no option {option}");
                    return ExitCode::from(2);
                }
            }
            arguments.remove(0);
        }
    }
    let mut script = None;
    if install {
        arguments.remove(0);
        if linked.is_none() {
            if arguments.is_empty() {
                eprintln!("provstore-server install catalogue.sql [configuration.json]");
                return ExitCode::from(2);
            }
            script = Some(arguments.remove(0));
        }
    }
    let text = match arguments.first() {
        Some(file) => match std::fs::read_to_string(file) {
            Ok(text) => text,
            Err(e) => {
                eprintln!("the configuration {file}: {e}");
                return ExitCode::from(2);
            }
        },
        None => String::new(),
    };
    if install {
        // (the notices of PostgreSQL about what a script finds or not are not said)
        log::set_max_level(log::LevelFilter::Warn);
        let installed = async {
            let sql = match (&script, &linked) {
                (Some(script), _) => std::fs::read_to_string(script).map_err(|e| format!("the script {script}: {e}"))?,
                (None, linked) => linked.as_ref().map(|linked| linked.sql.to_string()).unwrap_or_default(),
            };
            configured(&linked, &text)?.install(&sql).await
        };
        return match installed.await {
            Ok(()) => {
                eprintln!("installed");
                ExitCode::SUCCESS
            }
            Err(message) => {
                eprintln!("{message}");
                ExitCode::from(1)
            }
        };
    }
    if renew {
        let renewed = async { configured(&linked, &text)?.open().await?.renew_hashes(renewal).await.map_err(|e| e.to_string()) };
        return match renewed.await {
            Ok(renewed) => {
                told(&renewed, renewal);
                ExitCode::SUCCESS
            }
            Err(message) => {
                eprintln!("{message}");
                ExitCode::from(1)
            }
        };
    }
    let started = async {
        let config = configured(&linked, &text)?;
        config.check_access()?;
        let store = config.open().await?;
        let listener = tokio::net::TcpListener::bind(&config.listen).await.map_err(|e| format!("listening on {}: {e}", config.listen))?;
        let mut server = Server::new(store, config)?;
        if let Some(linked) = &linked {
            server = server.with_documents(linked.documents.clone())?;
        }
        server = server.with_extensions(extensions).await?;
        Ok::<_, String>((Arc::new(server), listener))
    };
    let (server, listener) = match started.await {
        Ok(started) => started,
        Err(message) => {
            eprintln!("{message}");
            return ExitCode::from(2);
        }
    };
    if let Some(signin) = &server.signin {
        log::info!("people sign in with {}, as the client {}, and come back to {}{}/callback", signin.issuer.name, signin.issuer.client, server.config.public_url.trim_end_matches('/'), server.config.context());
        if signin.in_clear() {
            log::warn!("public_url is not https://: the cookies of sessions, and tokens, cross the network in clear");
        }
    }
    if server.pages.is_some() {
        log::info!("pages are delivered under {}/", server.config.context());
    }
    log::info!("the catalogue {} on {}; the principal of a request: {}", server.store.catalogue().name.as_deref().unwrap_or("(unnamed)"), server.config.listen, match (&server.bearer, &server.config.principal_header) {
        (Some(bearer), _) => bearer.described(),
        (None, Some(header)) => format!("the header {header}"),
        (None, None) => "nil, always".to_string(),
    });
    if server.config.access == Access::Open {
        log::warn!("nobody is asked who they are: \"access\" is \"open\"");
        if !listener.local_addr().is_ok_and(|address| address.ip().is_loopback()) {
            log::warn!("and the server listens beyond the loopback address: whoever reaches {} reads and records", server.config.listen);
        }
    }
    if !server.config.path_prefix.is_empty() {
        log::info!("the paths are under {}", server.config.path_prefix);
    }
    if let Some(explainer) = &server.config.explainer {
        log::info!("records are explained by {explainer}");
    }
    if server.documents.is_some() {
        log::info!("documents name their nodes under {}, and write times in the zone of the machine, now {}", server.config.prov_api, prov_model::time::zone());
        match &server.dot {
            Some(dot) => log::info!("documents are drawn by {}", dot.program.display()),
            None => log::info!("no document is drawn: {}", if server.config.dot.is_some() { "the configuration says so" } else { "the program dot of Graphviz is not in PATH, and the configuration does not name it" }),
        }
    }
    for mounted in &server.extensions {
        log::info!("{} is answered by an extension: {}", mounted.address(), mounted.bounds(server.config.max_body));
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
    ExitCode::SUCCESS
}
