//! A PostgreSQL cluster of the tests' own, thrown away with them: no test touches a database that it did not make.
//!
//! The cluster is made with `initdb` in cargo's directory for tests' files, listens on a free port of the loopback interface only,
//! and is stopped when the test binary ends. The binaries of PostgreSQL are looked for in `PROVSTORE_PG_BIN`, then on the `PATH`,
//! then in a few usual places; without them, and without the catalogues that the Maven build of `prov-template-library` writes,
//! a test says so and passes.
#![allow(dead_code)]

pub mod driver;

use provstore::descriptor::Catalogue;
use provstore::StoreConfig;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::OnceLock;

pub struct Cluster {
    bin: PathBuf,
    directory: PathBuf,
    pub port: u16,
}

pub const USER: &str = "provstore";

static CLUSTER: OnceLock<Option<Cluster>> = OnceLock::new();

fn binaries() -> Option<PathBuf> {
    let has = |dir: &Path| dir.join("initdb").is_file() && dir.join("pg_ctl").is_file() && dir.join("psql").is_file();
    let mut places: Vec<PathBuf> = Vec::new();
    if let Some(dir) = std::env::var_os("PROVSTORE_PG_BIN") {
        places.push(dir.into());
    }
    if let Some(path) = std::env::var_os("PATH") {
        places.extend(std::env::split_paths(&path));
    }
    places.push("/Applications/Postgres.app/Contents/Versions/latest/bin".into());
    places.push("/opt/homebrew/opt/postgresql/bin".into());
    places.push("/usr/local/pgsql/bin".into());
    for version in (12..=18).rev() {
        places.push(format!("/usr/lib/postgresql/{version}/bin").into());
    }
    places.into_iter().find(|dir| has(dir))
}

fn run(command: &mut Command) -> bool {
    match command.output() {
        Ok(output) if output.status.success() => true,
        Ok(output) => {
            eprintln!("[provstore tests] {command:?} failed: {}{}", String::from_utf8_lossy(&output.stdout), String::from_utf8_lossy(&output.stderr));
            false
        }
        Err(e) => {
            eprintln!("[provstore tests] {command:?} cannot run: {e}");
            false
        }
    }
}

extern "C" fn stop_at_exit() {
    if let Some(Some(cluster)) = CLUSTER.get() {
        let _ = Command::new(cluster.bin.join("pg_ctl")).arg("-D").arg(&cluster.directory).args(["-m", "immediate", "-w", "stop"]).output();
        let _ = std::fs::remove_dir_all(&cluster.directory);
    }
}

/// The cluster of this test binary, started at its first use; none if PostgreSQL is not installed.
pub fn cluster() -> Option<&'static Cluster> {
    CLUSTER
        .get_or_init(|| {
            let Some(bin) = binaries() else {
                eprintln!("[provstore tests] no initdb, pg_ctl and psql found (PROVSTORE_PG_BIN, PATH): the tests that need a database are not run");
                return None;
            };
            let binary = std::env::current_exe().ok().and_then(|p| p.file_stem().map(|s| s.to_string_lossy().into_owned())).unwrap_or_else(|| "tests".into());
            let directory = PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join(format!("pg-{binary}"));
            if directory.exists() {
                // left by a run that was killed
                let _ = Command::new(bin.join("pg_ctl")).arg("-D").arg(&directory).args(["-m", "immediate", "-w", "stop"]).output();
                std::fs::remove_dir_all(&directory).expect("removing the cluster of an earlier run");
            }
            if !run(Command::new(bin.join("initdb")).arg("-D").arg(&directory).args(["-U", USER, "-A", "trust", "-E", "UTF8", "--no-sync", "--locale=C"])) {
                panic!("initdb failed");
            }
            let port = std::net::TcpListener::bind("127.0.0.1:0").expect("a free port").local_addr().expect("its address").port();
            let options = format!("-p {port} -c listen_addresses=127.0.0.1 -c unix_socket_directories='' -c fsync=off -c max_connections=120");
            let started = run(Command::new(bin.join("pg_ctl")).arg("-D").arg(&directory).arg("-l").arg(directory.join("server.log")).args(["-o", &options, "-w", "start"]));
            assert!(started, "the cluster did not start; see {}", directory.join("server.log").display());
            unsafe {
                libc::atexit(stop_at_exit);
            }
            Some(Cluster { bin, directory, port })
        })
        .as_ref()
}

impl Cluster {
    /// Stops the cluster, as a database that fails does: at once, its connections cut.
    pub fn stop(&self) {
        assert!(run(Command::new(self.bin.join("pg_ctl")).arg("-D").arg(&self.directory).args(["-m", "immediate", "-w", "stop"])), "stopping the cluster");
    }

    /// Starts it again, on the same port.
    pub fn start(&self) {
        let options = format!("-p {} -c listen_addresses=127.0.0.1 -c unix_socket_directories='' -c fsync=off -c max_connections=120", self.port);
        assert!(run(Command::new(self.bin.join("pg_ctl")).arg("-D").arg(&self.directory).arg("-l").arg(self.directory.join("server.log")).args(["-o", &options, "-w", "start"])), "starting the cluster");
    }

    pub fn connection(&self, database: &str) -> String {
        format!("host=127.0.0.1 port={} user={USER} dbname={database}", self.port)
    }

    fn psql(&self, database: &str) -> Command {
        let mut command = Command::new(self.bin.join("psql"));
        command.args(["-h", "127.0.0.1", "-p", &self.port.to_string(), "-U", USER, "-d", database, "-q", "-X", "-v", "ON_ERROR_STOP=1"]);
        command.env("PGOPTIONS", "--client-min-messages=warning");
        command
    }

    /// A new, empty database.
    pub fn create(&self, database: &str) {
        assert!(run(self.psql("postgres").args(["-c", &format!("CREATE DATABASE {database}")])), "creating {database}");
    }

    /// Runs a script in a database, as an administrator installing a catalogue does.
    pub fn script(&self, database: &str, script: &Path) {
        assert!(run(self.psql(database).arg("-f").arg(script)), "running {} in {database}", script.display());
    }

    /// Runs a script and goes on after a statement that fails: for a test catalogue whose SQL is not whole.
    pub fn script_as_far_as_it_goes(&self, database: &str, script: &Path) {
        let mut command = self.psql(database);
        command.args(["-v", "ON_ERROR_STOP=0", "-f"]).arg(script);
        let output = command.output().expect("psql runs");
        assert!(output.status.success(), "running {} in {database}", script.display());
    }

    pub fn sql(&self, database: &str, sql: &str) {
        assert!(run(self.psql(database).args(["-c", sql])), "running {sql} in {database}");
    }
}

/// The directory of the repository.
pub fn repository() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../..")
}

/// A catalogue that the Maven build wrote: its SQL script and its descriptor.
pub struct Generated {
    pub sql: PathBuf,
    pub descriptor: String,
}

/// A catalogue of `prov-template-library`: plead, ptm, pg, datatypes, registry.
pub fn library(name: &str) -> Option<Generated> {
    generated(&repository().join("modules-template/prov-template-library/target/template_library/template_library_cli/src/main/resources"), &format!("prov-template-library-{name}"))
}

/// A case of the compiler's privacy tests (T31): C0, without annotation, and C1, with a transient variable and pseudonyms.
pub fn privacy_case(case: &str) -> Option<Generated> {
    generated(&repository().join(format!("modules-template/prov-template-compiler/target/t31/{case}/libs/t31/t31_cli/src/main/resources")), "template")
}

fn generated(directory: &Path, base: &str) -> Option<Generated> {
    let sql = directory.join(format!("{base}.sql"));
    match std::fs::read_to_string(directory.join(format!("{base}.catalogue.json"))) {
        Ok(descriptor) if sql.is_file() => Some(Generated { sql, descriptor }),
        _ => {
            eprintln!("[provstore tests] no {base}.sql and {base}.catalogue.json in {}: build the Maven module first; not tested", directory.display());
            None
        }
    }
}

/// The SQL that every store needs beside its catalogue's: the tables of PROV relations.
pub fn utils_sql() -> PathBuf {
    repository().join("modules-services2/service-templates-core/src/main/sql/utils.sql")
}

/// A new database with a catalogue installed in it, and what a store needs to open it. None when the test cannot run.
pub fn installed(database: &str, generated: Option<Generated>) -> Option<(StoreConfig, Catalogue)> {
    let generated = generated?;
    let cluster = cluster()?;
    cluster.create(database);
    let catalogue = Catalogue::from_json(&generated.descriptor).expect("a descriptor");
    let config = StoreConfig::new(&cluster.connection(database)).expect("a connection string");
    install(&config, &catalogue, &std::fs::read_to_string(&generated.sql).expect("the SQL of the catalogue"));
    Some((config, catalogue))
}

/// Installs a catalogue with the store's own `install`; from a test that is asynchronous or not.
pub fn install(config: &StoreConfig, catalogue: &Catalogue, sql: &str) {
    let (config, catalogue, sql) = (config.clone(), catalogue.clone(), sql.to_string());
    std::thread::spawn(move || {
        let runtime = tokio::runtime::Builder::new_current_thread().enable_all().build().expect("a runtime");
        runtime.block_on(provstore::Store::install(&config, &catalogue, &sql)).expect("installing the catalogue");
    })
    .join()
    .expect("the installation ends");
}

/// A connection of the test's own, to look at what the store wrote.
pub async fn client(database: &str) -> tokio_postgres::Client {
    let (client, connection) = tokio_postgres::connect(&cluster().expect("a cluster").connection(database), tokio_postgres::NoTls).await.expect("connecting");
    tokio::spawn(connection);
    client
}

pub async fn count(client: &tokio_postgres::Client, table: &str) -> i64 {
    client.query_one(&format!("SELECT count(*) FROM {table}"), &[]).await.expect("counting").get(0)
}
