//! The check of a bearer token, by the server itself: nothing stands in front of it.
//!
//! A request carries `Authorization: Bearer <token>`, the token a signed JWT. The server checks its signature with a key of the
//! issuer, taken from a file or fetched from the issuer and fetched again as the keys change; then its expiry, its issuer, its
//! audience, the client it was issued to and a role, as far as the configuration asks; and takes the principal from a claim.
//! Only signatures by a public key are accepted (RSA, ECDSA, Ed25519): never a shared secret, never an unsigned token.

use crate::Config;
use ring::signature;
use rustls::pki_types::{pem::PemObject, CertificateDer};
use serde_json::{Map, Value as Json};
use std::io::Read;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

/// The algorithms of signature that are accepted.
const ALGORITHMS: [&str; 9] = ["RS256", "RS384", "RS512", "PS256", "PS384", "PS512", "ES256", "ES384", "EdDSA"];
/// How long the issuer is given to answer.
pub(crate) const FETCH_TIMEOUT: Duration = Duration::from_secs(5);
/// The largest answer read from the issuer.
pub(crate) const MAX_FETCHED: u64 = 1024 * 1024;

pub(crate) type Key = Map<String, Json>;

/// Why a request is not answered.
#[derive(Debug, Clone, PartialEq)]
pub enum Refusal {
    /// No token, or one that is not valid: 401. `given` says that a token was sent.
    Unauthorized { message: String, given: bool },
    /// A valid token that this server does not let in: 403.
    Forbidden(String),
    /// The keys to check a token with could not be had: 503.
    Unavailable(String),
}

#[derive(Debug, Clone)]
enum Source {
    /// The keys were read from a file, once.
    File,
    /// The address of the keys (a JWKS).
    Url(String),
    /// The issuer, which says where its keys are (`/.well-known/openid-configuration`): its name, and where this server reaches it.
    Issuer(String, String),
}

#[derive(Default)]
struct Keys {
    set: Vec<Key>,
    /// When the keys were last fetched; never, and there are none.
    fetched: Option<Instant>,
    /// When a fetch was last tried.
    tried: Option<Instant>,
}

/// What a token is checked against.
pub struct Bearer {
    issuer: Option<String>,
    audience: Vec<String>,
    clients: Vec<String>,
    role: Option<String>,
    roles_claim: String,
    principal_claim: String,
    leeway: u64,
    refresh: Duration,
    /// How long keys are kept when they cannot be fetched again.
    pub max_age: Duration,
    /// The least time between two fetches of the keys, so that tokens of an unknown key cannot make the server ask the issuer
    /// at each request.
    pub retry: Duration,
    source: Source,
    /// What asks the issuer.
    agent: ureq::Agent,
    keys: Mutex<Keys>,
    fetching: tokio::sync::Mutex<()>,
}

/// Bytes in base 64 for URLs, without padding.
pub(crate) fn to_base64url(bytes: &[u8]) -> String {
    crate::base64(bytes).trim_end_matches('=').replace('+', "-").replace('/', "_")
}

/// The bytes of a text in base 64 for URLs, without padding (padding is tolerated).
pub(crate) fn base64url(text: &str) -> Option<Vec<u8>> {
    let text = text.trim_end_matches('=');
    let mut out = Vec::with_capacity(text.len() * 3 / 4);
    let (mut bits, mut count) = (0u32, 0u32);
    for c in text.bytes() {
        let value = match c {
            b'A'..=b'Z' => c - b'A',
            b'a'..=b'z' => c - b'a' + 26,
            b'0'..=b'9' => c - b'0' + 52,
            b'-' => 62,
            b'_' => 63,
            _ => return None,
        };
        bits = (bits << 6) | u32::from(value);
        count += 6;
        if count >= 8 {
            count -= 8;
            out.push((bits >> count) as u8);
            bits &= (1 << count) - 1;
        }
    }
    (count < 6 && bits == 0).then_some(out)
}

pub(crate) fn object(part: &str) -> Option<Key> {
    match serde_json::from_slice(&base64url(part)?) {
        Ok(Json::Object(object)) => Some(object),
        _ => None,
    }
}

/// A claim: by its name, or, if there is none of that name, by the path that its name is (`realm_access.roles`).
fn claim<'a>(claims: &'a Key, name: &str) -> Option<&'a Json> {
    claims.get(name).or_else(|| {
        let mut names = name.split('.');
        let mut value = claims.get(names.next()?)?;
        for name in names {
            value = value.as_object()?.get(name)?;
        }
        Some(value)
    })
}

/// The values of a claim that is a text, a text of several words, or an array of texts.
pub(crate) fn values(value: Option<&Json>) -> Vec<&str> {
    match value {
        Some(Json::String(text)) => text.split_whitespace().collect(),
        Some(Json::Array(items)) => items.iter().filter_map(Json::as_str).collect(),
        _ => Vec::new(),
    }
}

/// The keys of a JWKS (`{"keys": […]}`), or the one key that the document is.
fn parse_keys(json: &Json) -> Result<Vec<Key>, String> {
    let keys: Vec<Key> = match json {
        Json::Object(object) if object.contains_key("kty") => vec![object.clone()],
        Json::Object(object) => object.get("keys").and_then(Json::as_array).map(|keys| keys.iter().filter_map(Json::as_object).cloned().collect()).unwrap_or_default(),
        _ => Vec::new(),
    };
    if keys.is_empty() {
        return Err("no key: a JWKS is expected, {\"keys\": […]}, or one key".into());
    }
    Ok(keys)
}

/// The public certificate authorities, and those of this file.
fn authorities(file: &str) -> Result<rustls::RootCertStore, String> {
    let mut roots = rustls::RootCertStore { roots: webpki_roots::TLS_SERVER_ROOTS.to_vec() };
    let public = roots.len();
    for certificate in CertificateDer::pem_file_iter(file).map_err(|e| format!("the certificate authorities {file}: {e}"))? {
        certificate.map_err(|e| e.to_string()).and_then(|c| roots.add(c).map_err(|e| e.to_string())).map_err(|e| format!("the certificate authorities {file}: {e}"))?;
    }
    if roots.len() == public {
        return Err(format!("the certificate authorities {file}: no certificate in PEM (-----BEGIN CERTIFICATE-----)"));
    }
    Ok(roots)
}

/// What asks the issuer: trusting the public certificate authorities, and those of this file if there is one.
pub(crate) fn agent(file: Option<&str>) -> Result<ureq::Agent, String> {
    // (a redirection is not followed: the keys are where the configuration, or the issuer, says)
    // (nor is a connection kept: one that the issuer had closed would fail a request for tokens, which is not made again)
    let builder = ureq::AgentBuilder::new().timeout(FETCH_TIMEOUT).redirects(0).max_idle_connections(0);
    let Some(file) = file else { return Ok(builder.build()) };
    let roots = authorities(file)?;
    // (ring's algorithms, those that ureq uses without this file: deprecated for having no post-quantum key exchange)
    #[allow(deprecated)]
    let provider = rustls::crypto::ring::default_provider();
    let tls = rustls::ClientConfig::builder_with_provider(provider.into()).with_safe_default_protocol_versions().map_err(|e| e.to_string())?.with_root_certificates(roots).with_no_client_auth();
    Ok(builder.tls_config(Arc::new(tls)).build())
}

fn fetch(agent: &ureq::Agent, url: &str) -> Result<Json, String> {
    let response = agent.get(url).call().map_err(|e| format!("{url}: {e}"))?;
    if response.status() != 200 {
        return Err(format!("{url}: status {}", response.status()));
    }
    let mut text = String::new();
    response.into_reader().take(MAX_FETCHED).read_to_string(&mut text).map_err(|e| format!("{url}: {e}"))?;
    serde_json::from_str(&text).map_err(|e| format!("{url}: not JSON: {e}"))
}

/// An address of the issuer, as it is reached by its other address: `from` replaced by `to` where the address starts with it.
pub(crate) fn moved(url: &str, from: &str, to: &str) -> String {
    let (from, to) = (from.trim_end_matches('/'), to.trim_end_matches('/'));
    match url.strip_prefix(from) {
        Some(rest) if rest.is_empty() || rest.starts_with(['/', '?']) => format!("{to}{rest}"),
        _ => url.to_string(),
    }
}

/// What the issuer of this name says of itself, asked at this address.
pub(crate) fn discover(agent: &ureq::Agent, issuer: &str, address: &str) -> Result<Json, String> {
    let said = fetch(agent, &format!("{}/.well-known/openid-configuration", address.trim_end_matches('/')))?;
    if said.get("issuer").and_then(Json::as_str) != Some(issuer) {
        return Err(format!("{address}: its configuration is of another issuer than {issuer}"));
    }
    Ok(said)
}

fn fetch_keys(agent: &ureq::Agent, source: &Source) -> Result<Vec<Key>, String> {
    let url = match source {
        Source::Url(url) => url.clone(),
        Source::Issuer(issuer, address) => {
            let said = discover(agent, issuer, address)?;
            moved(said.get("jwks_uri").and_then(Json::as_str).ok_or_else(|| format!("{issuer}: its configuration has no jwks_uri"))?, issuer, address)
        }
        Source::File => return Err("the keys are of a file".into()),
    };
    parse_keys(&fetch(agent, &url)?).map_err(|e| format!("{url}: {e}"))
}

/// Whether this key signed the message, with this algorithm.
fn signed(algorithm: &str, key: &Key, message: &[u8], signed: &[u8]) -> bool {
    let text = |name: &str| key.get(name).and_then(Json::as_str);
    let bytes = |name: &str| text(name).and_then(base64url);
    if text("use").is_some_and(|u| u != "sig") || text("alg").is_some_and(|a| a != algorithm) {
        return false;
    }
    let point = |algorithm: &'static dyn signature::VerificationAlgorithm, length: usize| match (bytes("x"), bytes("y")) {
        (Some(x), Some(y)) if x.len() == length && y.len() == length => signature::UnparsedPublicKey::new(algorithm, [&[4u8][..], &x, &y].concat()).verify(message, signed).is_ok(),
        _ => false,
    };
    match (algorithm, text("kty"), text("crv")) {
        ("RS256" | "RS384" | "RS512" | "PS256" | "PS384" | "PS512", Some("RSA"), _) => {
            let parameters: &signature::RsaParameters = match algorithm {
                "RS256" => &signature::RSA_PKCS1_2048_8192_SHA256,
                "RS384" => &signature::RSA_PKCS1_2048_8192_SHA384,
                "RS512" => &signature::RSA_PKCS1_2048_8192_SHA512,
                "PS256" => &signature::RSA_PSS_2048_8192_SHA256,
                "PS384" => &signature::RSA_PSS_2048_8192_SHA384,
                _ => &signature::RSA_PSS_2048_8192_SHA512,
            };
            let unpadded = |bytes: Vec<u8>| bytes.iter().position(|b| *b != 0).map(|at| bytes[at..].to_vec()).unwrap_or_default();
            match (bytes("n").map(unpadded), bytes("e").map(unpadded)) {
                (Some(n), Some(e)) => signature::RsaPublicKeyComponents { n, e }.verify(parameters, message, signed).is_ok(),
                _ => false,
            }
        }
        ("ES256", Some("EC"), Some("P-256")) => point(&signature::ECDSA_P256_SHA256_FIXED, 32),
        ("ES384", Some("EC"), Some("P-384")) => point(&signature::ECDSA_P384_SHA384_FIXED, 48),
        ("EdDSA", Some("OKP"), Some("Ed25519")) => bytes("x").is_some_and(|x| signature::UnparsedPublicKey::new(&signature::ED25519, x).verify(message, signed).is_ok()),
        _ => false,
    }
}

/// The seconds since 1970.
pub(crate) fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs())
}

impl Bearer {
    /// The check that the configuration asks for; none if it names neither an issuer nor keys.
    pub fn new(config: &Config) -> Result<Option<Bearer>, String> {
        let source = match (&config.bearer_keys, &config.bearer_issuer) {
            (Some(keys), _) if keys.starts_with("http://") || keys.starts_with("https://") => Source::Url(keys.clone()),
            (Some(_), _) => Source::File,
            (None, Some(issuer)) => Source::Issuer(issuer.clone(), config.issuer_address.clone().unwrap_or_else(|| issuer.clone())),
            (None, None) => return Ok(None),
        };
        let mut keys = Keys::default();
        if let (Source::File, Some(file)) = (&source, &config.bearer_keys) {
            let text = std::fs::read_to_string(file).map_err(|e| format!("the keys {file}: {e}"))?;
            keys.set = serde_json::from_str(&text).map_err(|e| e.to_string()).and_then(|json| parse_keys(&json)).map_err(|e| format!("the keys {file}: {e}"))?;
        }
        Ok(Some(Bearer {
            issuer: config.bearer_issuer.clone(),
            audience: config.bearer_audience.clone(),
            clients: config.bearer_clients.clone(),
            role: config.bearer_role.clone(),
            roles_claim: config.bearer_roles_claim.clone(),
            principal_claim: config.bearer_principal_claim.clone(),
            leeway: config.bearer_leeway,
            // (keys that are too old to be kept are old enough to be fetched again)
            refresh: Duration::from_secs(config.bearer_keys_refresh.min(config.bearer_keys_max_age)),
            max_age: Duration::from_secs(config.bearer_keys_max_age),
            retry: Duration::from_secs(60),
            source,
            agent: agent(config.bearer_ca.as_deref())?,
            keys: Mutex::new(keys),
            fetching: tokio::sync::Mutex::new(()),
        }))
    }

    /// What is checked, for the line that the server logs when it starts.
    pub fn described(&self) -> String {
        let keys = match &self.source {
            Source::File => "keys of a file".to_string(),
            Source::Url(url) => format!("the keys at {url}"),
            Source::Issuer(issuer, _) => format!("the keys that {issuer} publishes"),
        };
        format!("the claim {} of a bearer token checked with {keys}", self.principal_claim)
    }

    /// The keys to check a token with; fetched if there are none yet, if they are old, or if none has the token's identifier.
    /// Keys that could not be fetched again are kept until they are too old.
    async fn keys(&self, kid: Option<&str>) -> Result<Vec<Key>, Refusal> {
        if let Source::File = self.source {
            return Ok(self.keys.lock().unwrap().set.clone());
        }
        let due = |keys: &Keys| {
            let wanted = keys.fetched.map_or(true, |at| at.elapsed() >= self.refresh) || kid.is_some_and(|kid| !keys.set.iter().any(|key| key.get("kid").and_then(Json::as_str) == Some(kid)));
            wanted && keys.tried.map_or(true, |at| at.elapsed() >= self.retry)
        };
        if due(&self.keys.lock().unwrap()) {
            // one fetch at a time; a request that waited for another's fetch does not fetch again
            let _one = self.fetching.lock().await;
            if due(&self.keys.lock().unwrap()) {
                let (agent, source) = (self.agent.clone(), self.source.clone());
                let fetched = tokio::task::spawn_blocking(move || fetch_keys(&agent, &source)).await.unwrap_or_else(|e| Err(e.to_string()));
                let mut keys = self.keys.lock().unwrap();
                keys.tried = Some(Instant::now());
                match fetched {
                    Ok(set) => {
                        log::info!("{} keys of the issuer fetched", set.len());
                        keys.set = set;
                        keys.fetched = keys.tried;
                    }
                    // the keys fetched before, if any, are kept, for a time
                    Err(message) => log::warn!("the keys of the issuer could not be fetched: {message}"),
                }
            }
        }
        let keys = self.keys.lock().unwrap();
        match keys.fetched {
            None => return Err(Refusal::Unavailable("the keys to check a token with could not be fetched from the issuer".into())),
            // a key that the issuer withdrew is not trusted for as long as the issuer cannot be reached
            Some(at) if at.elapsed() > self.max_age => return Err(Refusal::Unavailable("the keys to check a token with are too old, and could not be fetched again from the issuer".into())),
            Some(_) => {}
        }
        Ok(keys.set.clone())
    }

    /// The principal of a request, from its `Authorization` header.
    pub async fn check(&self, authorization: Option<&str>) -> Result<String, Refusal> {
        let token = authorization.and_then(|value| value.trim().split_once(' ')).filter(|(scheme, _)| scheme.eq_ignore_ascii_case("bearer")).map(|(_, token)| token.trim());
        let Some(token) = token.filter(|token| !token.is_empty()) else {
            return Err(Refusal::Unauthorized { message: "a request carries a bearer token: Authorization: Bearer <token>".into(), given: false });
        };
        self.check_token(token).await
    }

    /// The principal that a token gives.
    pub async fn check_token(&self, token: &str) -> Result<String, Refusal> {
        let claims = self.signed_claims(token).await?;
        self.claims(&claims, now())
    }

    /// What a token claims, if a key of the issuer signed it; nothing else of it is checked.
    pub(crate) async fn signed_claims(&self, token: &str) -> Result<Key, Refusal> {
        let invalid = |message: &str| Refusal::Unauthorized { message: message.into(), given: true };
        let parts: Vec<&str> = token.split('.').collect();
        let (Some(header), Some(claims), Some(signature)) = (parts.first().and_then(|p| object(p)), parts.get(1).and_then(|p| object(p)), parts.get(2).and_then(|p| base64url(p))) else {
            return Err(invalid("the token is not a signed JWT"));
        };
        if parts.len() != 3 {
            return Err(invalid("the token is not a signed JWT"));
        }
        let algorithm = header.get("alg").and_then(Json::as_str).unwrap_or("");
        if !ALGORITHMS.contains(&algorithm) {
            return Err(invalid("the token is signed with an algorithm that this server does not accept"));
        }
        let kid = header.get("kid").and_then(Json::as_str);
        let message = &token.as_bytes()[..parts[0].len() + 1 + parts[1].len()];
        let keys = self.keys(kid).await?;
        let by_a_key = keys.iter().filter(|key| kid.map_or(true, |kid| key.get("kid").and_then(Json::as_str) == Some(kid))).any(|key| signed(algorithm, key, message, &signature));
        if !by_a_key {
            return Err(invalid("the token is not signed by a key of the issuer"));
        }
        Ok(claims)
    }

    /// The principal that the claims of a token give, its signature having been checked; `now` in seconds since 1970.
    pub fn claims(&self, claims: &Key, now: u64) -> Result<String, Refusal> {
        let invalid = |message: String| Refusal::Unauthorized { message, given: true };
        let time = |name: &str| claims.get(name).and_then(Json::as_f64);
        match time("exp") {
            Some(expiry) if (now as f64) < expiry + self.leeway as f64 => {}
            Some(_) => return Err(invalid("the token has expired".into())),
            None => return Err(invalid("the token has no expiry".into())),
        }
        if time("nbf").is_some_and(|from| ((now + self.leeway) as f64) < from) {
            return Err(invalid("the token is not valid yet".into()));
        }
        if let Some(issuer) = &self.issuer {
            if claims.get("iss").and_then(Json::as_str) != Some(issuer.as_str()) {
                return Err(invalid("the token is of another issuer".into()));
            }
        }
        if !self.audience.is_empty() && !values(claims.get("aud")).iter().any(|a| self.audience.iter().any(|expected| expected == a)) {
            return Err(invalid("the token is for another audience".into()));
        }
        if !self.clients.is_empty() {
            let client = claims.get("azp").or_else(|| claims.get("client_id")).and_then(Json::as_str);
            if !client.is_some_and(|client| self.clients.iter().any(|allowed| allowed == client)) {
                return Err(Refusal::Forbidden("the token was issued to a client that this server does not let in".into()));
            }
        }
        if let Some(role) = &self.role {
            if !values(claim(claims, &self.roles_claim)).contains(&role.as_str()) {
                return Err(Refusal::Forbidden(format!("the token does not have the role {role}")));
            }
        }
        match claim(claims, &self.principal_claim).and_then(Json::as_str).map(str::trim).filter(|p| !p.is_empty()) {
            Some(principal) => Ok(principal.to_string()),
            None => Err(invalid(format!("the token names no principal: it has no claim {}", self.principal_claim))),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn bearer(settings: Json) -> Bearer {
        let mut all = json!({"database": "x", "descriptor": "c", "bearer_keys": "https://issuer.example/keys"});
        all.as_object_mut().unwrap().extend(settings.as_object().unwrap().clone());
        Bearer::new(&Config::read(&all.to_string(), &|_| None).unwrap()).unwrap().unwrap()
    }

    fn of(claims: Json) -> Key {
        claims.as_object().unwrap().clone()
    }

    fn refused(result: Result<String, Refusal>) -> (u16, String) {
        match result.unwrap_err() {
            Refusal::Unauthorized { message, .. } => (401, message),
            Refusal::Forbidden(message) => (403, message),
            Refusal::Unavailable(message) => (503, message),
        }
    }

    #[test]
    fn base_64_for_urls() {
        assert_eq!(base64url("eyJhIjoxfQ").unwrap(), b"{\"a\":1}");
        assert_eq!(base64url("eyJhIjoxfQ==").unwrap(), b"{\"a\":1}");
        assert_eq!(base64url("-_8").unwrap(), [0xfb, 0xff]);
        assert_eq!(base64url("").unwrap(), b"");
        // not of the alphabet; a length that no bytes make; bits left over
        assert!(base64url("a+b").is_none() && base64url("a").is_none() && base64url("-_9").is_none());
    }

    #[test]
    fn an_issuer_with_two_addresses() {
        let to = |url: &str| moved(url, "https://login.example/realms/main/", "http://issuer:8080/realms/main");
        assert_eq!(to("https://login.example/realms/main/certs"), "http://issuer:8080/realms/main/certs");
        assert_eq!(to("https://login.example/realms/main?a=b"), "http://issuer:8080/realms/main?a=b");
        // another realm, another host: as they are
        assert_eq!(to("https://login.example/realms/mainly/certs"), "https://login.example/realms/mainly/certs");
        assert_eq!(to("https://keys.example/certs"), "https://keys.example/certs");
    }

    #[test]
    fn the_time_of_a_token() {
        let plain = bearer(json!({}));
        assert_eq!(plain.claims(&of(json!({"exp": 1000, "preferred_username": "joe"})), 999).unwrap(), "joe");
        // within the leeway, thirty seconds by default; and after
        assert_eq!(plain.claims(&of(json!({"exp": 1000, "preferred_username": "joe"})), 1029).unwrap(), "joe");
        assert_eq!(refused(plain.claims(&of(json!({"exp": 1000, "preferred_username": "joe"})), 1030)), (401, "the token has expired".into()));
        assert_eq!(refused(plain.claims(&of(json!({"preferred_username": "joe"})), 0)).1, "the token has no expiry");
        assert_eq!(refused(plain.claims(&of(json!({"exp": "tomorrow", "preferred_username": "joe"})), 0)).1, "the token has no expiry");
        assert_eq!(refused(plain.claims(&of(json!({"exp": 5000, "nbf": 2000, "preferred_username": "joe"})), 1000)).1, "the token is not valid yet");
        assert!(plain.claims(&of(json!({"exp": 5000, "nbf": 2000, "preferred_username": "joe"})), 1971).is_ok());
        let strict = bearer(json!({"bearer_leeway": 0}));
        assert_eq!(refused(strict.claims(&of(json!({"exp": 1000, "preferred_username": "joe"})), 1000)).0, 401);
        assert!(strict.claims(&of(json!({"exp": 1000.5, "preferred_username": "joe"})), 1000).is_ok());
    }

    #[test]
    fn the_issuer_the_audience_the_client_and_the_role_of_a_token() {
        let asked = bearer(json!({"bearer_issuer": "https://issuer.example/realm", "bearer_audience": ["store", "other"], "bearer_clients": ["app"], "bearer_role": "recorder"}));
        let token = |change: Json| {
            let mut claims = of(json!({"exp": 100, "iss": "https://issuer.example/realm", "aud": ["account", "store"], "azp": "app", "realm_access": {"roles": ["reader", "recorder"]}, "preferred_username": "joe"}));
            for (name, value) in change.as_object().unwrap() {
                if value.is_null() {
                    claims.remove(name);
                } else {
                    claims.insert(name.clone(), value.clone());
                }
            }
            asked.claims(&claims, 0)
        };
        assert_eq!(token(json!({})).unwrap(), "joe");
        assert_eq!(token(json!({"aud": "store"})).unwrap(), "joe");
        assert_eq!(refused(token(json!({"iss": "https://issuer.example/other"}))), (401, "the token is of another issuer".into()));
        assert_eq!(refused(token(json!({"iss": null}))).0, 401);
        assert_eq!(refused(token(json!({"aud": ["account"]}))), (401, "the token is for another audience".into()));
        assert_eq!(refused(token(json!({"aud": null}))).0, 401);
        assert_eq!(refused(token(json!({"azp": "another"}))), (403, "the token was issued to a client that this server does not let in".into()));
        assert_eq!(refused(token(json!({"azp": null}))).0, 403);
        assert_eq!(token(json!({"azp": null, "client_id": "app"})).unwrap(), "joe");
        assert_eq!(refused(token(json!({"realm_access": {"roles": ["reader"]}}))), (403, "the token does not have the role recorder".into()));
        assert_eq!(refused(token(json!({"realm_access": null}))).0, 403);
        assert_eq!(refused(token(json!({"preferred_username": null}))), (401, "the token names no principal: it has no claim preferred_username".into()));
        assert_eq!(refused(token(json!({"preferred_username": " "}))).0, 401);
        // nothing asked: only the time and the principal
        assert_eq!(bearer(json!({})).claims(&of(json!({"exp": 100, "preferred_username": "amy"})), 0).unwrap(), "amy");
    }

    #[test]
    fn the_claims_that_the_configuration_names() {
        let other = bearer(json!({"bearer_role": "recorder", "bearer_roles_claim": "resource_access.store.roles", "bearer_principal_claim": "sub"}));
        assert_eq!(other.claims(&of(json!({"exp": 100, "sub": "u-17", "resource_access": {"store": {"roles": ["recorder"]}}})), 0).unwrap(), "u-17");
        assert_eq!(refused(other.claims(&of(json!({"exp": 100, "sub": "u-17", "realm_access": {"roles": ["recorder"]}})), 0)).0, 403);
        // a claim whose name has a dot is read by its name; roles as one text of several words
        let named = bearer(json!({"bearer_role": "recorder", "bearer_roles_claim": "https://issuer.example/roles", "bearer_principal_claim": "email"}));
        assert_eq!(named.claims(&of(json!({"exp": 100, "email": "joe@example.org", "https://issuer.example/roles": "reader recorder"})), 0).unwrap(), "joe@example.org");
    }

    #[test]
    fn the_authorities_of_a_file_are_beside_the_public_ones() {
        let file = concat!(env!("CARGO_MANIFEST_DIR"), "/tests/support/test-authority.pem");
        let roots = authorities(file).unwrap().roots;
        assert_eq!(roots.len(), webpki_roots::TLS_SERVER_ROOTS.len() + 1);
        assert!(webpki_roots::TLS_SERVER_ROOTS.iter().all(|public| roots.contains(public)));
    }

    #[test]
    fn the_keys_of_a_document() {
        assert_eq!(parse_keys(&json!({"keys": [{"kty": "RSA", "kid": "a"}, {"kty": "EC", "kid": "b"}]})).unwrap().len(), 2);
        assert_eq!(parse_keys(&json!({"kty": "OKP", "crv": "Ed25519", "x": "AA"})).unwrap().len(), 1);
        assert!(parse_keys(&json!({"keys": []})).is_err() && parse_keys(&json!([])).is_err() && parse_keys(&json!({"error": "no"})).is_err());
    }
}
