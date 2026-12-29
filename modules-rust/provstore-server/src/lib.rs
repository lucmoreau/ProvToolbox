//! The provenance store over HTTP.
//!
//! The endpoints that the Java service has for recording and reading records, with its paths, media types, statuses and bodies;
//! and, under paths of its own, the questions that the Java service answers only as a PROV document or a drawing: a record as
//! JSON, the records that mention a node, and the traversals. The explanation of a record is asked of a program that the
//! configuration names ([`explain`]).
//!
//! Who asks is known in one of four ways, that the configuration names ([`Access`]): people sign in with a browser and programs send a
//! bearer token, which is the default ([`signin`]); a bearer token only ([`auth`]); a header that a proxy sets; or nobody is asked, and every request
//! is by the principal `nil`, as in the Java service without authentication.

//!
//! A program built for a catalogue, with the crate that the template compiler generates for it, also answers a record as a PROV
//! document ([`documents`]). [`run`] is the whole of such a program, and of the generic one; [`run_with`] is the same with calls of an
//! application's own ([`extension`]).

pub mod auth;
pub mod documents;
pub mod drawing;
pub mod explain;
pub mod extension;
pub mod http;
pub mod issuer;
mod openapi;
pub mod pages;
mod program;
pub mod session;
pub mod signin;

pub use extension::{Answer, Answering, Call, Caller, Checking, Description, Extension, Limits};
pub use program::{run, run_with, Linked};

use http::{Request, Response};
use provstore::{Bounds, Error, Node, Search, Store, StoreConfig, Submission};
use provstore_api::descriptor::Catalogue;
use serde::Deserialize;
use serde_json::{json, Map, Value as Json};
use std::sync::Arc;
use std::time::Instant;

/// The media type of a submission and of its answer.
pub const TEMPLATE_JSON: &str = "application/vnd.kcl.prov-template+json";
/// The principal of a request that names none: the Java service's.
pub const UNKNOWN_PRINCIPAL: &str = "nil";
/// Beyond this size in all, the receipts of a submission are not sent as headers, and their number is said instead.
const MAX_RECEIPT_HEADERS: usize = 6 * 1024;

fn default_listen() -> String {
    "127.0.0.1:7071".into()
}
fn default_connections() -> usize {
    8
}
fn default_max_body() -> usize {
    16 * 1024 * 1024
}
fn default_roles_claim() -> String {
    "realm_access.roles".into()
}
fn default_principal_claim() -> String {
    "preferred_username".into()
}
fn default_leeway() -> u64 {
    30
}
fn default_keys_refresh() -> u64 {
    3600
}
fn default_keys_max_age() -> u64 {
    24 * 3600
}
fn default_scopes() -> String {
    "openid profile".into()
}
fn default_idle() -> u64 {
    3600
}
fn default_session() -> u64 {
    36000
}
fn default_sessions() -> usize {
    1000
}
fn default_explainer_timeout() -> u64 {
    10
}
fn default_explainer_calls() -> usize {
    8
}
fn default_dot_timeout() -> u64 {
    30
}
fn default_prov_api() -> String {
    "http://localhost:8080/ems/provapi".into()
}
fn default_explainer_max_answer() -> usize {
    16 * 1024 * 1024
}

/// How the server knows who asks.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Access {
    /// People sign in with a browser, through the issuer; programs send a bearer token.
    #[default]
    SignIn,
    /// A bearer token, and nothing else.
    Token,
    /// The header of a proxy that authenticates.
    Proxy,
    /// Nobody is asked: every request is by `nil`.
    Open,
}

/// A text that is not printed with the configuration.
#[derive(Clone, PartialEq)]
pub struct Secret(pub String);

impl std::fmt::Debug for Secret {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("(hidden)")
    }
}

/// The configuration: a JSON file, of which each value can be replaced by a variable of the environment, `PROVSTORE_` and the
/// name in capitals (a list as its items separated by `:`).
#[derive(Debug, Clone, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Config {
    /// The connection to PostgreSQL: `host=… port=… user=… dbname=…`, or a `postgresql://` URL.
    pub database: String,
    /// The file of the catalogue's descriptor, written by the template compiler beside the catalogue's SQL. A program built for a
    /// catalogue has it already: it needs none, and refuses to start if one is named that differs from its own.
    pub descriptor: String,
    /// The descriptor that the program has, if it was built for a catalogue.
    #[serde(skip)]
    pub linked_descriptor: Option<&'static str>,
    /// How the server knows who asks: by a sign-in, unless it says otherwise. What this needs, and what it excludes, is checked by
    /// [`Config::check_access`], before anything is served.
    #[serde(default)]
    pub access: Access,
    /// The address to listen on. The loopback address by default.
    #[serde(default = "default_listen")]
    pub listen: String,
    #[serde(default = "default_connections")]
    pub connections: usize,
    /// The directories of the named queries; none, and there are none.
    #[serde(default)]
    pub queries: Option<Vec<String>>,
    /// The principals that may read every record.
    #[serde(default)]
    pub readers: Vec<String>,
    /// The header in which a proxy that authenticates gives the principal. Without it, no header is read.
    #[serde(default)]
    pub principal_header: Option<String>,
    /// The largest body of a request, in bytes.
    #[serde(default = "default_max_body")]
    pub max_body: usize,
    /// What the address of a record starts with, in the `Location` of an answer.
    #[serde(default)]
    pub public_url: String,
    /// The records of one request in one transaction: all recorded, or none. By default each is its own, as in the Java service.
    #[serde(default)]
    pub all_or_nothing: bool,
    /// What every path of the server starts with (`/x/provapi`): the paths are then served under it, and nowhere else, but
    /// `/health`, which is answered at the root too; the `Location` of an answer has it after `public_url`. Empty: the paths
    /// are at the root.
    #[serde(default)]
    pub path_prefix: String,
    /// The issuer of the bearer tokens: the `iss` that a token must have. Named without `bearer_keys`, the keys are those the
    /// issuer publishes (`<issuer>/.well-known/openid-configuration`, its `jwks_uri`). With it or with `bearer_keys`, every
    /// request but `/health` carries a token, and the principal is taken from it.
    #[serde(default)]
    pub bearer_issuer: Option<String>,
    /// The keys that sign the tokens: a file (a JWKS, or one JWK), or the `http(s)://` address of a JWKS, fetched and fetched
    /// again.
    #[serde(default)]
    pub bearer_keys: Option<String>,
    /// Certificate authorities, a file in PEM, that are trusted beside the public ones when keys are fetched from an `https://`
    /// address: for an issuer whose certificate is of a private authority.
    #[serde(default)]
    pub bearer_ca: Option<String>,
    /// The audiences, one of which a token must have in `aud`; none, and `aud` is not looked at.
    #[serde(default)]
    pub bearer_audience: Vec<String>,
    /// The clients to which a token may have been issued (`azp`, or `client_id`); none, and any.
    #[serde(default)]
    pub bearer_clients: Vec<String>,
    /// The role that a token must have; none, and no role is asked.
    #[serde(default)]
    pub bearer_role: Option<String>,
    /// The claim where the roles of a token are: a name, or a path of names.
    #[serde(default = "default_roles_claim")]
    pub bearer_roles_claim: String,
    /// The claim that gives the principal: the Java service's by default.
    #[serde(default = "default_principal_claim")]
    pub bearer_principal_claim: String,
    /// The seconds by which the clocks of the issuer and of this server may differ.
    #[serde(default = "default_leeway")]
    pub bearer_leeway: u64,
    /// The seconds after which keys that were fetched are fetched again.
    #[serde(default = "default_keys_refresh")]
    pub bearer_keys_refresh: u64,
    /// The seconds for which keys that were fetched are kept when they cannot be fetched again; after that, no token is
    /// checked until the issuer answers.
    #[serde(default = "default_keys_max_age")]
    pub bearer_keys_max_age: u64,
    /// Where this server reaches the issuer, if not at the address that browsers use and that tokens name (`bearer_issuer`).
    #[serde(default)]
    pub issuer_address: Option<String>,
    /// The identifier of the client that the issuer has for this server, by which people sign in.
    #[serde(default)]
    pub signin_client: Option<String>,
    /// The file of the secret of that client; none, nor `signin_secret`, and it is a public client.
    #[serde(default)]
    pub signin_secret_file: Option<String>,
    /// The secret itself: from `PROVSTORE_SIGNIN_SECRET`, never from the file of the configuration.
    #[serde(skip)]
    pub signin_secret: Option<Secret>,
    /// What is asked of the issuer.
    #[serde(default = "default_scopes")]
    pub signin_scopes: String,
    /// The seconds without a request after which a session ends.
    #[serde(default = "default_idle")]
    pub signin_idle: u64,
    /// The seconds after which a session ends whatever happens.
    #[serde(default = "default_session")]
    pub signin_max: u64,
    /// The sessions that may be open at once.
    #[serde(default = "default_sessions")]
    pub signin_sessions: usize,
    /// The path under which are the pages and the addresses of the sign-in; `path_prefix` is equal to it or under it. Not said:
    /// `path_prefix`.
    #[serde(default)]
    pub context: Option<String>,
    /// A folder of files that the server delivers under `context`.
    #[serde(default)]
    pub pages: Option<String>,
    /// The names that were given, in the file or the environment.
    #[serde(skip)]
    #[doc(hidden)]
    pub named: Vec<String>,
    /// The address of the program that explains a record (`http://127.0.0.1:7072`): it is sent the record, and its answer is
    /// passed on. None, and no record is explained.
    #[serde(default)]
    pub explainer: Option<String>,
    /// The seconds that the explainer is given to answer.
    #[serde(default = "default_explainer_timeout")]
    pub explainer_timeout: u64,
    /// The calls of the explainer that may be under way at once; one more is refused.
    #[serde(default = "default_explainer_calls")]
    pub explainer_calls: usize,
    /// The largest answer of the explainer, in bytes.
    #[serde(default = "default_explainer_max_answer")]
    pub explainer_max_answer: usize,
    /// What `${PROV_API}` stands for in the prefixes of the templates: the address that the names in a document start with. The Java
    /// service's by default; a server that takes its place needs the same value, or the names change.
    #[serde(default = "default_prov_api")]
    pub prov_api: String,
    /// The program `dot` of Graphviz, which draws documents: its path, or its name if it is in `PATH`. Not said: `dot`, if it is there.
    /// An empty text: no document is drawn.
    #[serde(default)]
    pub dot: Option<String>,
    /// The seconds that `dot` is given for a drawing; then it is stopped.
    #[serde(default = "default_dot_timeout")]
    pub dot_timeout: u64,
    /// The drawings that may be made at once; more wait. Not said: as many as there are processors.
    #[serde(default)]
    pub dot_at_once: Option<usize>,
}

impl Config {
    /// From the text of a file, and the environment.
    pub fn read(text: &str, environment: &dyn Fn(&str) -> Option<String>) -> Result<Config, String> {
        Self::read_for(None, text, environment)
    }

    /// As [`Config::read`], for a program that has the descriptor of its catalogue: the configuration need not name one.
    pub fn read_linked(descriptor: &'static str, text: &str, environment: &dyn Fn(&str) -> Option<String>) -> Result<Config, String> {
        Self::read_for(Some(descriptor), text, environment)
    }

    fn read_for(linked: Option<&'static str>, text: &str, environment: &dyn Fn(&str) -> Option<String>) -> Result<Config, String> {
        let mut json: Map<String, Json> = if text.trim().is_empty() { Map::new() } else { serde_json::from_str(text).map_err(|e| format!("the configuration is not a JSON object: {e}"))? };
        for (name, kind) in [
            ("database", 's'), ("descriptor", 's'), ("listen", 's'), ("connections", 'n'), ("queries", 'l'), ("readers", 'l'), ("principal_header", 's'), ("max_body", 'n'), ("public_url", 's'), ("all_or_nothing", 'b'), ("path_prefix", 's'),
            ("bearer_issuer", 's'), ("bearer_keys", 's'), ("bearer_ca", 's'), ("bearer_audience", 'c'), ("bearer_clients", 'c'), ("bearer_role", 's'), ("bearer_roles_claim", 's'), ("bearer_principal_claim", 's'), ("bearer_leeway", 'n'), ("bearer_keys_refresh", 'n'), ("bearer_keys_max_age", 'n'),
            ("access", 's'), ("issuer_address", 's'), ("signin_client", 's'), ("signin_secret_file", 's'), ("signin_scopes", 's'), ("signin_idle", 'n'), ("signin_max", 'n'), ("signin_sessions", 'n'), ("context", 's'), ("pages", 's'),
            ("explainer", 's'), ("explainer_timeout", 'n'), ("explainer_calls", 'n'), ("explainer_max_answer", 'n'), ("prov_api", 's'), ("dot", 's'), ("dot_timeout", 'n'), ("dot_at_once", 'n'),
        ] {
            if let Some(value) = environment(&format!("PROVSTORE_{}", name.to_uppercase())) {
                let value = match kind {
                    'n' => json!(value.parse::<u64>().map_err(|_| format!("PROVSTORE_{} is not a number", name.to_uppercase()))?),
                    'l' => json!(value.split(':').filter(|v| !v.is_empty()).collect::<Vec<_>>()),
                    // (an audience is often an address, which has a colon)
                    'c' => json!(value.split(',').map(str::trim).filter(|v| !v.is_empty()).collect::<Vec<_>>()),
                    'b' => json!(value == "true" || value == "1"),
                    _ => json!(value),
                };
                json.insert(name.to_string(), value);
            }
        }
        if linked.is_some() {
            json.entry("descriptor").or_insert_with(|| json!(""));
        }
        let named = json.keys().cloned().collect();
        let mut config: Config = serde_json::from_value(Json::Object(json)).map_err(|e| format!("the configuration: {e}"))?;
        config.named = named;
        config.linked_descriptor = linked;
        config.signin_secret = environment("PROVSTORE_SIGNIN_SECRET").filter(|secret| !secret.is_empty()).map(Secret);
        let path = |name: &str, path: &str| {
            let path = path.trim().trim_end_matches('/');
            if path.is_empty() || path.starts_with('/') { Ok(path.to_string()) } else { Err(format!("the configuration: {name} starts with /, as in /x/provapi: {path}")) }
        };
        config.path_prefix = path("path_prefix", &config.path_prefix)?;
        if let Some(context) = &config.context {
            let context = path("context", context)?;
            if !config.path_prefix.strip_prefix(context.as_str()).is_some_and(|rest| rest.is_empty() || rest.starts_with('/')) {
                return Err(format!("the configuration: path_prefix is equal to context, or under it: {:?} is not under {context:?}", config.path_prefix));
            }
            config.context = Some(context);
        }
        let checked = config.bearer_issuer.is_some() || config.bearer_keys.is_some();
        if checked && config.principal_header.is_some() {
            return Err("the configuration: the principal is taken from a bearer token (bearer_issuer, bearer_keys) or from a header (principal_header), not both".into());
        }
        if !checked && (!config.bearer_audience.is_empty() || !config.bearer_clients.is_empty() || config.bearer_role.is_some()) {
            return Err("the configuration: bearer_audience, bearer_clients and bearer_role say what a token must have, but no token is checked: name bearer_issuer or bearer_keys".into());
        }
        let fetched = config.bearer_keys.as_ref().map_or(checked, |keys| keys.starts_with("http://") || keys.starts_with("https://"));
        if config.bearer_ca.is_some() && !fetched {
            return Err("the configuration: bearer_ca says whom to trust when keys are fetched, but none are: name bearer_issuer, or an address in bearer_keys".into());
        }
        if let Some(explainer) = &mut config.explainer {
            *explainer = explainer.trim().trim_end_matches('/').to_string();
            if !explainer.starts_with("http://") && !explainer.starts_with("https://") {
                return Err(format!("the configuration: explainer is an address, http://… or https://…: {explainer}"));
            }
        }
        if config.explainer_timeout == 0 || !(1..=256).contains(&config.explainer_calls) || config.explainer_max_answer == 0 {
            return Err("the configuration: explainer_timeout and explainer_max_answer are more than 0, and explainer_calls is from 1 to 256".into());
        }
        if config.dot_timeout == 0 || config.dot_at_once.is_some_and(|n| !(1..=256).contains(&n)) {
            return Err("the configuration: dot_timeout is more than 0, and dot_at_once is from 1 to 256".into());
        }
        Ok(config)
    }

    /// The path under which are the pages and the addresses of the sign-in.
    pub fn context(&self) -> &str {
        self.context.as_deref().unwrap_or(&self.path_prefix)
    }

    /// Whether the way in which this server knows who asks has all it needs, and nothing that belongs to another: a server is never open,
    /// or without its sign-in, because something was left out. Not looked at for an installation, which answers nobody.
    pub fn check_access(&self) -> Result<(), String> {
        let named = |name: &str| self.named.iter().any(|n| n == name);
        let given: Vec<(&str, bool)> = vec![
            ("bearer_issuer", self.bearer_issuer.is_some()), ("bearer_keys", self.bearer_keys.is_some()), ("principal_header", self.principal_header.is_some()), ("issuer_address", self.issuer_address.is_some()),
            ("signin_client", self.signin_client.is_some()), ("signin_secret_file", self.signin_secret_file.is_some()), ("PROVSTORE_SIGNIN_SECRET", self.signin_secret.is_some()),
            ("signin_scopes", named("signin_scopes")), ("signin_idle", named("signin_idle")), ("signin_max", named("signin_max")), ("signin_sessions", named("signin_sessions")), ("pages", self.pages.is_some()),
        ];
        let (name, excluded): (&str, &[&str]) = match self.access {
            Access::SignIn => {
                let public = !self.public_url.trim().is_empty();
                let missing: Vec<&str> = [("bearer_issuer", self.bearer_issuer.is_some()), ("signin_client", self.signin_client.is_some()), ("public_url", public)].iter().filter(|(_, there)| !there).map(|(name, _)| *name).collect();
                if !missing.is_empty() {
                    return Err(format!("the configuration: people sign in to this server unless \"access\" says otherwise, and this needs {}. Instead, \"access\" can be \"token\" (programs with a bearer token only), \"proxy\" (a proxy says who asks) or \"open\" (nobody is asked)", missing.join(", ")));
                }
                ("signin", &["principal_header"])
            }
            Access::Token => {
                if self.bearer_issuer.is_none() && self.bearer_keys.is_none() {
                    return Err("the configuration: \"access\" is \"token\", which needs bearer_issuer or bearer_keys".into());
                }
                // (a browser cannot open a page with a token)
                ("token", &["principal_header", "signin_client", "signin_secret_file", "PROVSTORE_SIGNIN_SECRET", "signin_scopes", "signin_idle", "signin_max", "signin_sessions", "pages"])
            }
            Access::Proxy => {
                if self.principal_header.is_none() {
                    return Err("the configuration: \"access\" is \"proxy\", which needs principal_header".into());
                }
                ("proxy", &["bearer_issuer", "bearer_keys", "issuer_address", "signin_client", "signin_secret_file", "PROVSTORE_SIGNIN_SECRET", "signin_scopes", "signin_idle", "signin_max", "signin_sessions"])
            }
            Access::Open => ("open", &["bearer_issuer", "bearer_keys", "principal_header", "issuer_address", "signin_client", "signin_secret_file", "PROVSTORE_SIGNIN_SECRET", "signin_scopes", "signin_idle", "signin_max", "signin_sessions"]),
        };
        let wrong: Vec<&str> = given.iter().filter(|(name, there)| *there && excluded.contains(name)).map(|(name, _)| *name).collect();
        if !wrong.is_empty() {
            return Err(format!("the configuration: \"access\" is \"{name}\", with which {} would have no effect: leave it out, or change \"access\"", wrong.join(", ")));
        }
        Ok(())
    }

    /// The text of the descriptor: that of the program, or else of the file that the configuration names. If there are both, they
    /// are the same.
    fn descriptor_text(&self) -> Result<String, String> {
        if let (Some(linked), "") = (self.linked_descriptor, self.descriptor.as_str()) {
            return Ok(linked.to_string());
        }
        let text = std::fs::read_to_string(&self.descriptor).map_err(|e| format!("the descriptor {}: {e}", self.descriptor))?;
        match self.linked_descriptor {
            Some(linked) if linked != text => Err(format!("the descriptor {} is not that of the catalogue for which this program was built: leave the setting out, or build the program again", self.descriptor)),
            _ => Ok(text),
        }
    }

    fn parts(&self) -> Result<(StoreConfig, Catalogue), String> {
        let catalogue = Catalogue::from_json(&self.descriptor_text()?).map_err(|e| format!("the descriptor {}: {e}", self.descriptor))?;
        let mut config = StoreConfig::new(&self.database).map_err(|e| e.to_string())?.connections(self.connections).readers(self.readers.clone());
        if let Some(queries) = &self.queries {
            config = config.queries(queries.clone());
        }
        Ok((config, catalogue))
    }

    /// Opens the store that this configuration describes.
    pub async fn open(&self) -> Result<Store, String> {
        let (config, catalogue) = self.parts()?;
        Store::connect(config, catalogue).await.map_err(|e| e.to_string())
    }

    /// Installs the catalogue in the database, from the SQL script that the template compiler wrote beside the descriptor: all
    /// of it or nothing, and again without harm. For the keeper of the database, once, before the server is started.
    pub async fn install(&self, catalogue_sql: &str) -> Result<(), String> {
        let (config, catalogue) = self.parts()?;
        Store::install(&config, &catalogue, catalogue_sql).await.map_err(|e| e.to_string())
    }
}

/// The server: a store, and how requests are read.
pub struct Server {
    pub store: Store,
    pub config: Config,
    /// The check of the bearer token of a request, if the configuration asks for one.
    pub bearer: Option<auth::Bearer>,
    /// The sign-in of people, and their sessions, if the configuration asks for it.
    pub signin: Option<signin::SignIn>,
    /// The files that are delivered, if the configuration names a folder.
    pub pages: Option<pages::Pages>,
    /// The program that explains records, if the configuration names one.
    pub explainer: Option<explain::Explainer>,
    /// What makes the documents of records, in a program built for a catalogue.
    pub documents: Option<documents::Maker>,
    /// What draws them, if there is a program for it.
    pub dot: Option<Arc<drawing::Dot>>,
    /// The calls of an application's own.
    pub(crate) extensions: Vec<extension::Mounted>,
}

fn failure(e: &Error) -> Response {
    Response::json(e.http_status(), &json!({"error": kind(e), "message": e.to_string()}))
}

fn kind(e: &Error) -> &'static str {
    match e {
        Error::UnknownTemplate(_) => "unknown template",
        Error::Invalid(_) => "invalid",
        Error::ReshapedResend(_) => "key of another submission",
        Error::NotFound => "not found",
        Error::NoSuchQuery(_) => "no such query",
        Error::Unsupported(_) => "unsupported",
        Error::Catalogue(_) => "catalogue",
        Error::Database { sqlstate: Some(_), .. } => "database",
        Error::Database { sqlstate: None, .. } => "database unreachable",
    }
}

fn bad(message: impl Into<String>) -> Response {
    Response::json(400, &json!({"error": "invalid", "message": message.into()}))
}

fn base64(bytes: &[u8]) -> String {
    const ALPHABET: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::new();
    for chunk in bytes.chunks(3) {
        let n = (u32::from(chunk[0]) << 16) | (u32::from(*chunk.get(1).unwrap_or(&0)) << 8) | u32::from(*chunk.get(2).unwrap_or(&0));
        for k in 0..4 {
            out.push(if k <= chunk.len() { ALPHABET[((n >> (18 - 6 * k)) & 63) as usize] as char } else { '=' });
        }
    }
    out
}

/// A field of a line of CSV as Apache Commons CSV writes it by default: quoted if it has a comma, a quote or a line break, or
/// starts or ends with a blank; a quote doubled.
fn csv_field(value: &str) -> String {
    let quote = value.contains([',', '"', '\n', '\r']) || value.chars().next().is_some_and(|c| c <= '#') || value.chars().last().is_some_and(|c| c <= ' ');
    if quote {
        format!("\"{}\"", value.replace('"', "\"\""))
    } else {
        value.to_string()
    }
}

fn refusal(refused: auth::Refusal) -> Response {
    match refused {
        auth::Refusal::Unauthorized { message, given } => {
            Response::json(401, &json!({"error": "unauthorized", "message": message})).header("WWW-Authenticate", if given { "Bearer error=\"invalid_token\"" } else { "Bearer" })
        }
        auth::Refusal::Forbidden(message) => Response::json(403, &json!({"error": "forbidden", "message": message})),
        auth::Refusal::Unavailable(message) => Response::json(503, &json!({"error": "keys unavailable", "message": message})),
    }
}

impl Server {
    /// A server of this store, as the configuration says; an error if the keys of the bearer tokens are a file that cannot be read, or if
    /// records are explained and the descriptor cannot be.
    pub fn new(store: Store, config: Config) -> Result<Server, String> {
        config.check_access()?;
        let bearer = auth::Bearer::new(&config)?;
        let signin = if config.access == Access::SignIn { Some(signin::SignIn::new(&config)?) } else { None };
        let pages = config.pages.as_deref().map(pages::Pages::new).transpose()?;
        let explainer = explain::Explainer::new(&config)?;
        Ok(Server { store, config, bearer, signin, pages, explainer, documents: None, dot: None, extensions: Vec::new() })
    }

    /// The server, with the builders of its catalogue: it then answers records as documents, and draws them if Graphviz is there. An
    /// error if the program that the configuration names for it is not.
    pub fn with_documents(mut self, builders: Arc<dyn prov_model::Documents>) -> Result<Server, String> {
        self.documents = Some(documents::Maker::new(builders, &self.config));
        self.dot = drawing::Dot::new(&self.config)?;
        Ok(self)
    }

    /// Who asks: by a bearer token or a session, by the proxy's header, or `nil`; and whether by a session. Else the answer.
    async fn principal(&self, request: &Request) -> Result<(String, bool), Response> {
        let Some(bearer) = &self.bearer else {
            return Ok((self.config.principal_header.as_deref().and_then(|header| request.header(header)).map(str::trim).filter(|p| !p.is_empty()).unwrap_or(UNKNOWN_PRINCIPAL).to_string(), false));
        };
        let refused = |refused: auth::Refusal| {
            if let auth::Refusal::Unauthorized { message, .. } | auth::Refusal::Forbidden(message) = &refused {
                log::info!("a request refused: {message}");
            }
            refusal(refused)
        };
        // (what a request says of itself comes before what the browser adds to it)
        match &self.signin {
            Some(signin) if request.header("authorization").is_none() => match signin.asked(request, bearer).await {
                signin::Asked::By(_) if request.method != "GET" && request.method != "HEAD" && !signin.is_own(request) => {
                    log::warn!("a request of a session refused: it does not come from a page of this server");
                    Err(signin::not_own())
                }
                signin::Asked::By(principal) => Ok((principal, true)),
                signin::Asked::Nobody => Err(signin.nobody(request).await),
                signin::Asked::Refused(why) => Err(refused(why)),
            },
            _ => bearer.check(request.header("authorization")).await.map(|principal| (principal, false)).map_err(refused),
        }
    }

    /// Answers a request; logs its outcome, and nothing of what a record holds.
    pub async fn answer(&self, request: &Request) -> Response {
        let started = Instant::now();
        let (response, what) = self.answered(request).await;
        log::info!("{} {} -> {} in {} ms", request.method, what, response.status, started.elapsed().as_millis());
        response
    }

    /// The response, and what the request was, as it may be logged.
    async fn answered(&self, request: &Request) -> (Response, String) {
        let (path, _) = request.target.split_once('?').unwrap_or((&request.target, ""));
        let segments: Vec<String> = path.split('/').filter(|s| !s.is_empty()).map(http::percent_decoded).collect();
        let segments: Vec<&str> = segments.iter().map(String::as_str).collect();
        if let Some((mounted, rest)) = self.extension_at(&segments) {
            return self.extended(request, mounted, rest).await;
        }
        let under = |path: &str| {
            let above = path.split('/').filter(|s| !s.is_empty()).count();
            (segments.len() >= above && path.split('/').filter(|s| !s.is_empty()).eq(segments[..above].iter().copied())).then(|| segments[above..].to_vec())
        };
        // a page of another site may read what is answered without a cookie
        let public = |response: Response| response.header("Access-Control-Allow-Origin", "*");
        // under the prefix, if there is one; the health of the server at the root too, for what watches it without knowing the prefix
        let (prefixed, paged) = (under(&self.config.path_prefix), under(self.config.context()));
        if prefixed.as_deref() == Some(&["health"]) || segments == ["health"] {
            let (response, what) = self.route(request, &["health"], "").await;
            return (public(response), what);
        }
        if let (Some(signin), Some(bearer), Some([name])) = (&self.signin, &self.bearer, paged.as_deref()) {
            if let Some(response) = signin.answer(request, name, bearer).await {
                return (response, format!("/{name}"));
            }
        }
        let pages = self.pages.as_ref().zip(paged);
        if prefixed.is_none() && pages.is_none() {
            return (public(Response::text(404, "not found")), "(outside the prefix)".into());
        }
        let (principal, session) = match self.principal(request).await {
            Ok(asked) => asked,
            Err(refused) if self.signin.is_some() && request.header("authorization").is_none() => return (refused.header("Cache-Control", "no-store"), "(refused)".into()),
            Err(refused) => return (public(refused), "(refused)".into()),
        };
        let unknown = "(unknown)";
        let (mut response, mut what) = match &prefixed {
            Some(segments) => self.route(request, segments, &principal).await,
            None => (Response::text(404, "not found"), unknown.into()),
        };
        match pages {
            // what is not an address of the server may be a file
            Some((pages, names)) if what == unknown => {
                response = pages.answer(request, self.config.context(), &names).await;
                what = "(a page)".into();
            }
            // an address of the server answers what records hold: no script in it runs, whatever a browser makes of it
            _ => response = response.header("Content-Security-Policy", "script-src 'none'; object-src 'none'; base-uri 'none'"),
        }
        response = response.header("X-Content-Type-Options", "nosniff");
        if session {
            (response.header("Cache-Control", "private, no-cache").header("X-Frame-Options", "SAMEORIGIN"), what)
        } else {
            (public(response), what)
        }
    }

    /// The response, and what the request was, as it may be logged: its endpoint, with the template and identifier it names.
    async fn route(&self, request: &Request, segments: &[&str], principal: &str) -> (Response, String) {
        let get = request.method == "GET";
        let post = request.method == "POST";
        let number = |text: &str| text.parse::<i32>().ok();
        let done = |r: provstore::Result<Response>| r.unwrap_or_else(|e| failure(&e));
        match segments {
            ["health"] if get => (
                match self.store.ping().await {
                    // (the server is well whatever the explainer does)
                    Ok(()) => {
                        let mut said = json!({"status": "ok", "catalogue": self.store.catalogue().name});
                        if let Some(explainer) = &self.explainer {
                            said["explainer"] = json!(explainer.health());
                        }
                        Response::json(200, &said)
                    }
                    Err(e) => Response::json(503, &json!({"status": "the database cannot be reached", "message": e.to_string()})),
                },
                "/health".into(),
            ),
            ["openapi.json"] if get => (Response::json(200, &openapi::description(self)), "/openapi.json".into()),
            ["statements"] if post => (self.statements(request, principal).await, "/statements".into()),
            ["template", relation, "last", count] | ["template", relation, "records", count] if get => {
                let what = format!("/template/{relation}/{}/{count}", segments[2]);
                let Some(count) = count.strip_suffix(".json").and_then(|c| c.parse::<i64>().ok()) else { return (Response::text(404, "not found"), what) };
                let answer = if segments[2] == "last" {
                    self.store.recent(relation, count, principal).await.map(|ids| Response::json(200, &json!(ids)))
                } else {
                    self.store.recent_records(relation, count, principal).await.map(|rows| Response::json(200, &Json::Array(rows.iter().map(|r| r.row()).collect())))
                };
                (done(answer), what)
            }
            ["template", template, file] if get => {
                let what = format!("/template/{template}/{file}");
                let Some((id, extension)) = file.split_once('.').and_then(|(id, extension)| Some((number(id)?, extension))) else { return (Response::text(404, "not found"), what) };
                if extension != "csv" {
                    return (done(self.document(template, id, extension, principal).await), what);
                }
                let answer = self.store.get(template, id, principal).await.map(|found| Response::new(200, "text/csv", found.map(|r| r.csv()).unwrap_or_default().into_bytes()));
                (done(answer), what)
            }
            ["template", template, id, variable] if get => {
                let what = format!("/template/{template}/{id}/{variable}");
                let Some(id) = number(id) else { return (Response::text(404, "not found"), what) };
                (done(self.node_of_variable(request, template, id, variable, principal).await), what)
            }
            ["live", relation, id] if get => (done(self.live(request, relation, id, principal).await), format!("/live/{relation}/{id}")),
            [file] if post && file.starts_with("templates.") => (done(self.documents_of(request, &file["templates.".len()..], principal).await), format!("/{file}")),
            ["hash", "template", template, id] if get => {
                let what = format!("/hash/template/{template}/{id}");
                let Some(id) = number(id) else { return (Response::text(404, "not found"), what) };
                let answer = self.store.hash(template, id, principal).await.map(|hash| Response::json(200, &hash.map_or(json!({}), |h| json!({"SHA3-512": h}))));
                (done(answer), what)
            }
            ["rehash", "template", template, id] if get => {
                let what = format!("/rehash/template/{template}/{id}");
                let Some(id) = number(id) else { return (Response::text(404, "not found"), what) };
                (done(self.rehash(template, id, principal).await), what)
            }
            ["templates", "records"] if post => (done(self.search(request, principal).await), "/templates/records".into()),
            ["query", "list-of-queries"] if get => (Response::json(200, &json!(self.store.queries())), "/query/list-of-queries".into()),
            ["query", name, "post"] if post => {
                let what = format!("/query/{name}/post");
                let parameters = match request.json_or(json!({})) {
                    Ok(Json::Object(parameters)) => parameters,
                    Ok(Json::Null) => Map::new(),
                    _ => return (bad("the parameters of a query are a JSON object"), what),
                };
                let answer = match self.store.query(name, &parameters).await {
                    Ok(table) => Response::new(200, "application/json", table.body().into_bytes()),
                    Err(Error::NoSuchQuery(message)) => Response::text(404, &message),
                    Err(e) => failure(&e),
                };
                (answer, what)
            }
            ["record", template, id] if get => {
                let what = format!("/record/{template}/{id}");
                let Some(id) = number(id) else { return (Response::text(404, "not found"), what) };
                let answer = self.store.get(template, id, principal).await.map(|found| match found {
                    Some(read) => Response::json(
                        200,
                        &json!({"template": read.template, "id": read.id,
                            "records": read.records.iter().map(|r| json!({"template": r.template, "id": r.id, "values": r.values, "line": r.line})).collect::<Vec<_>>()}),
                    ),
                    None => failure(&Error::NotFound),
                });
                (done(answer), what)
            }
            ["explanation", "template", template, id] if get => {
                let what = format!("/explanation/template/{template}/{id}");
                let Some(id) = number(id) else { return (Response::text(404, "not found"), what) };
                (done(self.explanation(request, template, id, principal).await), what)
            }
            ["mentioning", relation, id] if get => {
                let what = format!("/mentioning/{relation}/{id}");
                let Some(id) = number(id) else { return (Response::text(404, "not found"), what) };
                let limit = request.query("limit").and_then(|l| l.parse::<i64>().ok());
                (done(self.store.mentioning(relation, id, limit, principal).await.map(|entries| Response::json(200, &json!(entries)))), what)
            }
            ["traversal", direction @ ("backward" | "forward" | "slice")] if post => (done(self.traversal(request, direction, principal).await), format!("/traversal/{direction}")),
            ["health"] | ["openapi.json"] | ["statements"] | ["templates", "records"] | ["query", ..] | ["template", ..] | ["live", ..] | ["hash", ..] | ["rehash", ..] | ["record", ..] | ["explanation", "template", _, _] | ["mentioning", ..] | ["traversal", ..] => {
                (Response::text(405, "this method is not one of this address"), "(another method)".into())
            }
            [file] if file.starts_with("templates.") => (Response::text(405, "this method is not one of this address"), "(another method)".into()),
            _ => (Response::text(404, "not found"), "(unknown)".into()),
        }
    }

    /// `POST /statements`: the records of a request, each answered with its identifiers.
    async fn statements(&self, request: &Request, principal: &str) -> Response {
        let content_type = request.header("content-type").unwrap_or("").split(';').next().unwrap_or("").trim().to_lowercase();
        if content_type == "text/csv" {
            return Response::json(415, &json!({"error": "unsupported", "message": "this server records JSON submissions, not CSV"}));
        }
        if content_type != TEMPLATE_JSON {
            return Response::json(415, &json!({"error": "unsupported", "message": format!("a submission is of type {TEMPLATE_JSON}")}));
        }
        let accept = request.header("accept").unwrap_or("").to_lowercase();
        if accept != TEMPLATE_JSON {
            return bad(format!("unknown accept header {accept}"));
        }
        let beans = match request.json() {
            Ok(Json::Array(beans)) => beans,
            Ok(bean @ Json::Object(_)) => vec![bean],
            Ok(_) => return bad("a submission is a record, or an array of records"),
            Err(message) => return bad(message),
        };
        let key = request.header("idempotency-key").map(str::trim).filter(|k| !k.is_empty());
        if key.is_some() && beans.len() != 1 {
            return bad(format!("Idempotency-Key names one submission but the request carries {} entries", beans.len()));
        }
        // a request that names a template that is not of the catalogue is refused whole, as by the Java service
        for bean in &beans {
            match bean.get("isA").and_then(Json::as_str) {
                Some(template) if self.store.catalogue().templates.contains_key(template) => {}
                other => return failure(&Error::UnknownTemplate(format!("no template {} in this catalogue", other.unwrap_or("(isA is missing)")))),
            }
        }
        let mut submission = Submission::by(principal);
        if let Some(key) = key {
            submission = submission.key(key);
        }
        let mut recorded = Vec::new();
        if self.config.all_or_nothing && beans.len() > 1 {
            let mut transaction = match self.store.begin().await {
                Ok(transaction) => transaction,
                Err(e) => return failure(&e),
            };
            for bean in &beans {
                match transaction.record_json(bean, &submission).await {
                    Ok(answer) => recorded.push(answer),
                    Err(e) => {
                        let _ = transaction.rollback().await;
                        return failure(&e);
                    }
                }
            }
            if let Err(e) = transaction.commit().await {
                return failure(&e);
            }
        } else {
            for bean in &beans {
                match self.store.record_json(bean, &submission).await {
                    Ok(answer) => recorded.push(answer),
                    // the records before this one are recorded, as in the Java service
                    Err(e) => return failure(&e),
                }
            }
        }
        let body = Json::Array(recorded.iter().map(|r| r.outputs.clone()).collect());
        let mut response = Response::new(200, TEMPLATE_JSON, body.to_string().into_bytes());
        // the receipts: where the last record is, and, if asked, the hash of each
        if let (Some(last), Some(template)) = (recorded.last(), beans.last().and_then(|b| b.get("isA")).and_then(Json::as_str)) {
            response = response.header("Location", &format!("{}{}/template/{template}/{}", self.config.public_url, self.config.path_prefix, last.id));
        }
        if request.header("accept-prov-hash").is_some() {
            let hashes: Vec<String> = recorded.iter().filter_map(|r| r.hash.as_ref()).map(|h| base64(json!({"SHA3-512": h}).to_string().as_bytes())).collect();
            if hashes.iter().map(|h| h.len() + "PROV-Hash".len() + 4).sum::<usize>() > MAX_RECEIPT_HEADERS {
                response = response.header("PROV-Receipts-Omitted", &recorded.len().to_string());
            } else {
                for hash in &hashes {
                    response = response.header("PROV-Hash", hash);
                }
            }
        }
        response
    }

    /// `GET /rehash/template/{template}/{id}`: the hash of the record as it is now, beside the check of the hash kept.
    async fn rehash(&self, template: &str, id: i32, principal: &str) -> provstore::Result<Response> {
        let one = self.store.get(template, id, principal).await?.is_some_and(|read| read.records.len() == 1);
        let Some(verification) = self.store.verify(template, id, principal).await?.filter(|_| one) else {
            return Ok(bad("record not found"));
        };
        // (in the Java service's order: the hash, what is hashed, the check)
        let mut body = format!("{{\"SHA3-512\":{},\"csv\":{}", json!(verification.computed), json!(verification.csv));
        if verification.kept.is_some() {
            body.push_str(&format!(",\"SHA3-512.check\":\"{}\"", verification.intact()));
        }
        body.push('}');
        Ok(Response::new(200, "application/json", body.into_bytes()))
    }

    /// `GET /explanation/template/{template}/{id}`: what the explainer says of the record. A record that is not there, or that the
    /// principal may not see, is explained as no record at all, as in the Java service, which does not tell the two apart.
    async fn explanation(&self, request: &Request, template: &str, id: i32, principal: &str) -> provstore::Result<Response> {
        let Some(explainer) = &self.explainer else {
            return Ok(Response::json(501, &json!({"error": "unsupported", "message": "this server explains no record: its configuration names no explainer"})));
        };
        if !self.store.catalogue().templates.contains_key(template) {
            return Ok(Response::json(404, &json!({"error": "unknown template", "message": format!("no template {template} in this catalogue")})));
        }
        let unavailable = |reason: &str| {
            log::warn!("{template}/{id} is not explained: {reason}");
            Response::json(503, &json!({"error": "explanations unavailable"}))
        };
        let Some(leave) = explainer.leave() else { return Ok(unavailable("as many calls of the explainer as may be are under way")) };
        // (the connection to the database is given back here, before the explainer is called)
        let read = self.store.get(template, id, principal).await?;
        let records: Vec<Json> = read.iter().flat_map(|read| &read.records).map(|r| json!({"template": r.template, "id": r.id, "values": r.values})).collect();
        let mut asked = json!({"template": template, "id": id, "records": records});
        if read.is_some_and(|read| read.partial) {
            asked["partial"] = json!(true);
        }
        Ok(match explainer.explain(leave, asked, request.header("accept"), request.header(explain::EXPLANATION_HEADER)).await {
            Ok(explained) => Response::new(200, &explained.content_type, explained.body),
            Err(explain::Failure::NotAcceptable) => Response::json(406, &json!({"error": "not acceptable", "message": "the explainer writes nothing of a type that the request accepts"})),
            Err(explain::Failure::NotExplained(reason)) => {
                log::warn!("{template}/{id} is not explained: {reason}");
                Response::json(500, &json!({"error": "explanation failed"}))
            }
            Err(explain::Failure::Unavailable(reason)) => unavailable(&reason),
        })
    }

    /// `POST /templates/records`: a search, answered as CSV, the composites of the records among them.
    async fn search(&self, request: &Request, principal: &str) -> provstore::Result<Response> {
        let search: Search = match request.json().and_then(|json| serde_json::from_value(json).map_err(|e| e.to_string())) {
            Ok(search) => search,
            Err(message) => return Ok(bad(message)),
        };
        let entries = match self.store.search(&search, principal, true).await {
            Ok(entries) => entries,
            Err(Error::Invalid(message)) if message.starts_with("not the name of a relation") => return Ok(Response::text(400, &message)),
            Err(e) => return Err(e),
        };
        // (the Java service's printer begins with the line of a header that has no column)
        let mut csv = String::from("\r\nid,created_at,base_relation,table_name,key,principal,authorized,hash\r\n");
        for entry in &entries {
            let fields = [
                entry.id.to_string(),
                entry.created_at.clone(),
                entry.base_relation.clone(),
                entry.table_name.clone(),
                entry.key.to_string(),
                entry.principal.clone().unwrap_or_default(),
                entry.authorized.as_ref().map(|a| format!("[{}]", a.join(", "))).unwrap_or_default(),
                entry.hash.as_ref().map_or("null".to_string(), Json::to_string),
            ];
            csv.push_str(&fields.iter().map(|f| csv_field(f)).collect::<Vec<_>>().join(","));
            csv.push_str("\r\n");
        }
        Ok(Response::new(200, "text/csv", csv.into_bytes()))
    }

    /// `POST /traversal/{backward|forward|slice}`: the connections, and whether the walk was cut.
    async fn traversal(&self, request: &Request, direction: &str, principal: &str) -> provstore::Result<Response> {
        let body = match request.json() {
            Ok(Json::Object(body)) => body,
            _ => return Ok(bad("a traversal is asked by a JSON object")),
        };
        let node = |value: Option<&Json>, name: &str| -> Result<Node, Response> {
            value.cloned().and_then(|v| serde_json::from_value::<Node>(v).ok()).ok_or_else(|| bad(format!("{name} is a node: template, id, property")))
        };
        // a bound that is not said is the default; said as null, there is none
        let defaults = Bounds::default();
        let bound = |name: &str, default: Option<i32>| -> Result<Option<i32>, Response> {
            match body.get(name) {
                None => Ok(default),
                Some(Json::Null) => Ok(None),
                Some(value) => value.as_i64().and_then(|n| i32::try_from(n).ok()).map(Some).ok_or_else(|| bad(format!("{name} is a positive integer, or null"))),
            }
        };
        let relations = match body.get("relations") {
            None => defaults.relations.clone(),
            Some(Json::Null) => None,
            Some(value) => match serde_json::from_value::<Vec<String>>(value.clone()) {
                Ok(names) => {
                    let mut kinds = Vec::new();
                    for name in names {
                        match provstore::traversal::KINDS.iter().position(|k| *k == name) {
                            Some(kind) => kinds.push(kind as i32),
                            None => return Ok(bad(format!("{name} is not a kind of relation"))),
                        }
                    }
                    Some(kinds)
                }
                Err(_) => return Ok(bad("relations is an array of kinds of relation, by name, or null for all")),
            },
        };
        let bounds = match (bound("max_depth", defaults.max_depth), bound("max_nodes", defaults.max_nodes)) {
            (Ok(max_depth), Ok(max_nodes)) => Bounds { relations, max_depth, max_nodes },
            (Err(response), _) | (_, Err(response)) => return Ok(response),
        };
        let answer = if direction == "slice" {
            match (node(body.get("from"), "from"), node(body.get("to"), "to")) {
                (Ok(from), Ok(to)) => self.store.slice(&from, &to, &bounds, principal).await?,
                (Err(response), _) | (_, Err(response)) => return Ok(response),
            }
        } else {
            let from = match node(Some(&Json::Object(body.clone())).map(|b| b.get("from").unwrap_or(b)), "from") {
                Ok(from) => from,
                Err(response) => return Ok(response),
            };
            if direction == "forward" {
                self.store.forward(&from, &bounds, principal).await?
            } else {
                self.store.backward(&from, &bounds, principal).await?
            }
        };
        Ok(Response::json(200, &json!(answer)))
    }
}

/// Serves until `stop` ends; then takes no new connection, and lets the requests under way end, for ten seconds at most.
pub async fn serve(server: Arc<Server>, listener: tokio::net::TcpListener, stop: impl std::future::Future<Output = ()>) {
    let under_way = Arc::new(tokio::sync::Semaphore::new(0));
    let mut connections = 0u32;
    tokio::pin!(stop);
    loop {
        tokio::select! {
            _ = &mut stop => break,
            accepted = listener.accept() => {
                let Ok((stream, _)) = accepted else { continue };
                let (server, under_way) = (server.clone(), under_way.clone());
                connections += 1;
                tokio::spawn(async move {
                    http::connection(stream, &server).await;
                    under_way.add_permits(1);
                });
            }
        }
    }
    drop(listener);
    let _ = tokio::time::timeout(std::time::Duration::from_secs(10), under_way.acquire_many(connections)).await;
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_configuration_is_a_file_and_the_environment() {
        let config = Config::read(r#"{"database": "host=localhost dbname=prov", "descriptor": "c.json", "readers": ["rita"]}"#, &|_| None).unwrap();
        assert_eq!((config.listen.as_str(), config.connections, config.max_body, config.principal_header, config.all_or_nothing), ("127.0.0.1:7071", 8, 16 * 1024 * 1024, None, false));
        let environment = |name: &str| match name {
            "PROVSTORE_DATABASE" => Some("host=db dbname=other".to_string()),
            "PROVSTORE_QUERIES" => Some("/a:/b".to_string()),
            "PROVSTORE_CONNECTIONS" => Some("3".to_string()),
            "PROVSTORE_ALL_OR_NOTHING" => Some("true".to_string()),
            _ => None,
        };
        let config = Config::read(r#"{"database": "x", "descriptor": "c.json"}"#, &environment).unwrap();
        assert_eq!((config.database.as_str(), config.queries, config.connections, config.all_or_nothing), ("host=db dbname=other", Some(vec!["/a".to_string(), "/b".to_string()]), 3, true));
        assert!(Config::read(r#"{"database": "x"}"#, &|_| None).unwrap_err().contains("descriptor"));
        assert!(Config::read(r#"{"database": "x", "descriptor": "c", "pasword": "p"}"#, &|_| None).unwrap_err().contains("pasword"));
        assert!(Config::read("", &|name| (name == "PROVSTORE_DATABASE" || name == "PROVSTORE_DESCRIPTOR").then(|| "v".to_string())).is_ok());
    }

    #[test]
    fn the_prefix_and_the_bearer_settings_of_a_configuration() {
        let read = |more: &str| Config::read(&format!(r#"{{"database": "x", "descriptor": "c"{more}}}"#), &|_| None);
        // nothing said: no prefix, no check, and the defaults of a check
        let plain = read("").unwrap();
        assert_eq!((plain.path_prefix.as_str(), &plain.bearer_issuer, &plain.bearer_keys), ("", &None, &None));
        assert_eq!((plain.bearer_roles_claim.as_str(), plain.bearer_principal_claim.as_str(), plain.bearer_leeway, plain.bearer_keys_refresh, plain.bearer_keys_max_age), ("realm_access.roles", "preferred_username", 30, 3600, 86400));
        for (written, kept) in [("/x/provapi", "/x/provapi"), ("/x/provapi/", "/x/provapi"), (" /x ", "/x"), ("/", ""), ("", "")] {
            assert_eq!(read(&format!(r#", "path_prefix": "{written}""#)).unwrap().path_prefix, kept, "{written}");
        }
        assert!(read(r#", "path_prefix": "x/provapi""#).unwrap_err().contains("path_prefix"));
        // one source of the principal; and what a token must have is said only when tokens are checked
        assert!(read(r#", "bearer_issuer": "https://i", "principal_header": "X-User""#).unwrap_err().contains("not both"));
        assert!(read(r#", "bearer_role": "recorder""#).unwrap_err().contains("bearer_issuer or bearer_keys"));
        // a certificate authority is for keys that are fetched
        assert!(read(r#", "bearer_ca": "/ca.pem", "bearer_issuer": "https://i""#).is_ok() && read(r#", "bearer_ca": "/ca.pem", "bearer_keys": "https://i/keys""#).is_ok());
        assert!(read(r#", "bearer_ca": "/ca.pem""#).unwrap_err().contains("bearer_ca") && read(r#", "bearer_ca": "/ca.pem", "bearer_keys": "/k.json", "bearer_issuer": "https://i""#).unwrap_err().contains("bearer_ca"));
        assert!(read(r#", "bearer_audience": ["store"]"#).is_err() && read(r#", "bearer_clients": ["app"]"#).is_err());
        assert!(read(r#", "bearer_keys": "/k.json", "bearer_role": "recorder", "bearer_audience": ["store"]"#).is_ok());
        let environment = |name: &str| match name {
            "PROVSTORE_PATH_PREFIX" => Some("/x/provapi".to_string()),
            "PROVSTORE_BEARER_ISSUER" => Some("https://i/realm".to_string()),
            "PROVSTORE_BEARER_AUDIENCE" => Some("https://store.example, store".to_string()),
            "PROVSTORE_BEARER_CLIENTS" => Some("app".to_string()),
            "PROVSTORE_BEARER_CA" => Some("/ca.pem".to_string()),
            "PROVSTORE_BEARER_LEEWAY" => Some("5".to_string()),
            _ => None,
        };
        let config = Config::read(r#"{"database": "x", "descriptor": "c"}"#, &environment).unwrap();
        assert_eq!((config.path_prefix.as_str(), config.bearer_issuer.as_deref(), config.bearer_leeway), ("/x/provapi", Some("https://i/realm"), 5));
        assert_eq!(config.bearer_ca.as_deref(), Some("/ca.pem"));
        assert_eq!((config.bearer_audience, config.bearer_clients), (vec!["https://store.example".to_string(), "store".to_string()], vec!["app".to_string()]));
    }

    #[test]
    fn a_server_says_how_it_knows_who_asks() {
        let read = |more: &str| Config::read(&format!(r#"{{"database": "x", "descriptor": "c"{more}}}"#), &|_| None).unwrap();
        let checked = |more: &str| read(more).check_access();
        // nothing said: a sign-in, and what it needs; a part of it said, the rest
        let refused = checked("").unwrap_err();
        assert!(["bearer_issuer, signin_client, public_url", "\"token\"", "\"proxy\"", "\"open\""].iter().all(|said| refused.contains(said)), "{refused}");
        let refused = checked(r#", "bearer_issuer": "https://i", "public_url": "https://s""#).unwrap_err();
        assert!(refused.contains("needs signin_client."), "{refused}");
        // (a server that checked tokens before this setting: it is told, and does not run without its sign-in in silence)
        assert!(checked(r#", "bearer_keys": "/k.json""#).is_err() && checked(r#", "principal_header": "X-User""#).is_err());
        const ALL: &str = r#", "bearer_issuer": "https://i", "public_url": "https://s", "signin_client": "store""#;
        assert_eq!(checked(ALL), Ok(()));
        // the other ways: each with what it needs, and nothing of another's
        for (access, more, said) in [
            ("token", r#", "bearer_issuer": "https://i""#, ""), ("token", r#", "bearer_keys": "/k.json""#, ""), ("token", "", "bearer_issuer or bearer_keys"), ("token", ALL, "signin_client"), ("token", r#", "bearer_issuer": "https://i", "pages": "/p""#, "pages"),
            ("proxy", r#", "principal_header": "X-User""#, ""), ("proxy", r#", "principal_header": "X-User", "pages": "/p""#, ""), ("proxy", "", "principal_header"), ("proxy", r#", "principal_header": "X-User", "signin_idle": 5"#, "signin_idle"),
            ("open", "", ""), ("open", r#", "pages": "/p""#, ""), ("open", r#", "bearer_issuer": "https://i""#, "bearer_issuer"), ("open", r#", "principal_header": "X-User""#, "principal_header"), ("open", r#", "signin_client": "store""#, "signin_client"),
            ("signin", ALL, ""),
        ] {
            match checked(&format!(r#", "access": "{access}"{more}"#)) {
                Ok(()) => assert_eq!(said, "", "{access} {more}"),
                Err(refused) => assert!(!said.is_empty() && refused.contains(said), "{access} {more}: {refused}"),
            }
        }
        assert!(Config::read(r#"{"database": "x", "descriptor": "c", "access": "none"}"#, &|_| None).unwrap_err().contains("`signin`, `token`, `proxy`, `open`"));
        // from the environment
        let environment = |name: &str| match name {
            "PROVSTORE_ACCESS" => Some("open".to_string()),
            "PROVSTORE_SIGNIN_SECRET" => Some("not to be seen".to_string()),
            _ => None,
        };
        let config = Config::read(r#"{"database": "x", "descriptor": "c"}"#, &environment).unwrap();
        assert!(config.access == Access::Open && config.check_access().unwrap_err().contains("PROVSTORE_SIGNIN_SECRET"));
        // the secret is not in the file, and is not printed
        assert!(!format!("{config:?}").contains("not to be seen"));
        assert!(Config::read(r#"{"database": "x", "descriptor": "c", "signin_secret": "s"}"#, &|_| None).unwrap_err().contains("signin_secret"));
    }

    #[test]
    fn the_context_holds_the_prefix() {
        let read = |more: &str| Config::read(&format!(r#"{{"database": "x", "descriptor": "c"{more}}}"#), &|_| None);
        assert_eq!(read(r#", "path_prefix": "/x/provapi""#).unwrap().context(), "/x/provapi");
        assert_eq!(read(r#", "path_prefix": "/x/provapi", "context": "/x/""#).unwrap().context(), "/x");
        assert_eq!(read(r#", "path_prefix": "/x/provapi", "context": "/""#).unwrap().context(), "");
        for wrong in [r#", "path_prefix": "/x/provapi", "context": "/y""#, r#", "path_prefix": "/x/provapi", "context": "/x/prov""#, r#", "context": "/x""#, r#", "path_prefix": "/x", "context": "x""#] {
            assert!(read(wrong).unwrap_err().contains("context"), "{wrong}");
        }
    }

    #[test]
    fn the_program_that_draws_in_a_configuration() {
        let read = |more: &str| Config::read(&format!(r#"{{"database": "x", "descriptor": "c"{more}}}"#), &|_| None);
        let plain = read("").unwrap();
        assert_eq!((plain.dot, plain.dot_timeout, plain.dot_at_once), (None, 30, None));
        assert!(read(r#", "dot_timeout": 0"#).is_err() && read(r#", "dot_at_once": 0"#).is_err());
        let dot = |more: &str| drawing::Dot::new(&read(more).unwrap()).map(|dot| dot.map(|dot| dot.program.clone()));
        assert_eq!(dot(r#", "dot": "/bin/sh""#), Ok(Some("/bin/sh".into())));
        assert_eq!(dot(r#", "dot": """#), Ok(None));
        assert!(dot(r#", "dot": "/nowhere/dot""#).unwrap_err().contains("/nowhere/dot"));
        let environment = |name: &str| match name {
            "PROVSTORE_DOT" => Some("/opt/dot".to_string()),
            "PROVSTORE_DOT_AT_ONCE" => Some("2".to_string()),
            _ => None,
        };
        let config = Config::read(r#"{"database": "x", "descriptor": "c"}"#, &environment).unwrap();
        assert_eq!((config.dot.as_deref(), config.dot_at_once), (Some("/opt/dot"), Some(2)));
    }

    #[test]
    fn the_explainer_of_a_configuration() {
        let read = |more: &str| Config::read(&format!(r#"{{"database": "x", "descriptor": "c"{more}}}"#), &|_| None);
        let plain = read("").unwrap();
        assert_eq!((plain.explainer, plain.explainer_timeout, plain.explainer_calls, plain.explainer_max_answer), (None, 10, 8, 16 * 1024 * 1024));
        assert_eq!(read(r#", "explainer": "http://127.0.0.1:7072/""#).unwrap().explainer.as_deref(), Some("http://127.0.0.1:7072"));
        for wrong in [r#", "explainer": "127.0.0.1:7072""#, r#", "explainer": """#, r#", "explainer_calls": 0"#, r#", "explainer_calls": 100000"#, r#", "explainer_timeout": 0"#] {
            assert!(read(wrong).unwrap_err().contains("explainer"), "{wrong}");
        }
        let config = Config::read(r#"{"database": "x", "descriptor": "c"}"#, &|name| match name {
            "PROVSTORE_EXPLAINER" => Some("https://explainer.example/x".to_string()),
            "PROVSTORE_EXPLAINER_TIMEOUT" => Some("3".to_string()),
            _ => None,
        });
        assert_eq!(config.map(|c| (c.explainer, c.explainer_timeout)), Ok((Some("https://explainer.example/x".to_string()), 3)));
    }

    #[test]
    fn a_field_of_csv_and_a_hash_in_base_64() {
        assert_eq!(csv_field("plain"), "plain");
        assert_eq!(csv_field("[a, b]"), "\"[a, b]\"");
        assert_eq!(csv_field("{\"SHA3-512\":\"ab\"}"), "\"{\"\"SHA3-512\"\":\"\"ab\"\"}\"");
        assert_eq!(csv_field(""), "");
        assert_eq!(base64(b"{\"a\":1}"), "eyJhIjoxfQ==");
    }
}
