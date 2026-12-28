//! `provstore-server [configuration.json]`: the provenance store over HTTP, for any catalogue, without documents. See the crate's documentation.
//! `provstore-server install catalogue.sql [configuration.json]`: installs the catalogue in the database, and ends.

fn main() -> std::process::ExitCode {
    provstore_server::run(None)
}
