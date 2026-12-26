//! The issuer, as the sign-in needs it: where it signs people in and out, and the exchange of a code, or of a token that renews, for
//! tokens.

use crate::auth::{self, moved, FETCH_TIMEOUT, MAX_FETCHED};
use crate::{base64, Config, Secret};
use serde_json::Value as Json;
use std::io::Read;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

/// Where the issuer does what.
#[derive(Debug, Clone, PartialEq)]
pub struct Endpoints {
    /// Where a browser is sent to sign in.
    pub authorize: String,
    /// Where this server asks for tokens.
    pub token: String,
    /// Where a browser is sent to sign out, if the issuer has such an address.
    pub end_session: Option<String>,
    /// Whether the secret of the client goes in the body, not in a header.
    in_body: bool,
}

/// What the issuer gives for a code.
#[derive(Clone)]
pub struct Tokens {
    pub access: String,
    pub refresh: Option<String>,
    pub id: Option<String>,
}

/// Why the issuer gave no token.
#[derive(Debug, Clone, PartialEq)]
pub enum Failure {
    /// It said no.
    Refused(String),
    /// It did not answer, or not as an issuer does.
    Unavailable(String),
}

#[derive(Default)]
struct Known {
    endpoints: Option<Arc<Endpoints>>,
    fetched: Option<Instant>,
    tried: Option<Instant>,
}

pub struct Issuer {
    /// Its name: the `iss` of its tokens.
    pub name: String,
    address: String,
    pub client: String,
    secret: Option<Secret>,
    agent: ureq::Agent,
    refresh: Duration,
    /// The least time between two attempts to learn its addresses.
    pub retry: Duration,
    known: Mutex<Known>,
    fetching: tokio::sync::Mutex<()>,
}

/// As in the query of an address, or in a form.
pub(crate) fn encoded(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for byte in text.bytes() {
        match byte {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'.' | b'_' | b'~' => out.push(byte as char),
            _ => out.push_str(&format!("%{byte:02X}")),
        }
    }
    out
}

/// A word of the issuer, as it may be logged: `invalid_grant`.
pub(crate) fn word(text: &str) -> String {
    text.chars().filter(|c| c.is_ascii_alphanumeric() || *c == '_').take(60).collect()
}

fn endpoints(said: &Json, issuer: &str, address: &str) -> Result<Endpoints, String> {
    let text = |name: &str| said.get(name).and_then(Json::as_str);
    let web = |name: &str| text(name).filter(|url| url.starts_with("http://") || url.starts_with("https://"));
    let needed = |name: &str| web(name).ok_or_else(|| format!("{issuer}: its configuration has no {name}"));
    let methods = auth::values(said.get("token_endpoint_auth_methods_supported"));
    Ok(Endpoints {
        authorize: moved(needed("authorization_endpoint")?, address, issuer),
        token: moved(needed("token_endpoint")?, issuer, address),
        end_session: web("end_session_endpoint").map(|url| moved(url, address, issuer)),
        // (not said: in a header)
        in_body: methods.contains(&"client_secret_post") && !methods.contains(&"client_secret_basic"),
    })
}

/// The answer of the issuer to a request for tokens.
fn tokens(answer: Result<ureq::Response, ureq::Error>) -> Result<Tokens, Failure> {
    let read = |response: ureq::Response| {
        let mut text = String::new();
        response.into_reader().take(MAX_FETCHED).read_to_string(&mut text).ok()?;
        serde_json::from_str::<Json>(&text).ok()
    };
    match answer {
        Ok(response) if response.status() == 200 => {
            let said = read(response).ok_or_else(|| Failure::Unavailable("its tokens are not JSON".into()))?;
            let text = |name: &str| said.get(name).and_then(Json::as_str).map(str::to_string);
            Ok(Tokens { access: text("access_token").ok_or_else(|| Failure::Unavailable("it gave no access token".into()))?, refresh: text("refresh_token"), id: text("id_token") })
        }
        Ok(response) => Err(Failure::Unavailable(format!("status {}", response.status()))),
        Err(ureq::Error::Status(status @ (400 | 401 | 403), response)) => {
            let error = read(response).and_then(|said| said.get("error").and_then(Json::as_str).map(word)).unwrap_or_default();
            Err(Failure::Refused(format!("status {status} {error}").trim_end().to_string()))
        }
        Err(ureq::Error::Status(status, _)) => Err(Failure::Unavailable(format!("status {status}"))),
        // (the kind only: what an error says in full may hold an address with its query)
        Err(ureq::Error::Transport(e)) => Err(Failure::Unavailable(e.kind().to_string())),
    }
}

impl Issuer {
    pub fn new(config: &Config) -> Result<Issuer, String> {
        let name = config.bearer_issuer.clone().ok_or("the sign-in needs bearer_issuer")?;
        let secret = match (&config.signin_secret, &config.signin_secret_file) {
            (Some(_), Some(_)) => return Err("the configuration: the secret of the client is in PROVSTORE_SIGNIN_SECRET or in signin_secret_file, not both".into()),
            (Some(secret), None) => Some(secret.clone()),
            (None, Some(file)) => {
                let secret = std::fs::read_to_string(file).map_err(|e| format!("the secret of the client, {file}: {e}"))?.trim().to_string();
                if secret.is_empty() {
                    return Err(format!("the secret of the client, {file}: the file is empty"));
                }
                Some(Secret(secret))
            }
            (None, None) => None,
        };
        Ok(Issuer {
            address: config.issuer_address.clone().unwrap_or_else(|| name.clone()),
            name,
            client: config.signin_client.clone().ok_or("the sign-in needs signin_client")?,
            secret,
            agent: auth::agent(config.bearer_ca.as_deref())?,
            refresh: Duration::from_secs(config.bearer_keys_refresh),
            retry: Duration::from_secs(5),
            known: Mutex::default(),
            fetching: tokio::sync::Mutex::new(()),
        })
    }

    /// Where the issuer does what: asked at the first need, and again from time to time; what it said before is kept if it does not
    /// answer.
    pub async fn endpoints(&self) -> Result<Arc<Endpoints>, String> {
        let due = |known: &Known| known.fetched.map_or(true, |at| at.elapsed() >= self.refresh) && known.tried.map_or(true, |at| at.elapsed() >= self.retry);
        if due(&self.known.lock().unwrap()) {
            let _one = self.fetching.lock().await;
            if due(&self.known.lock().unwrap()) {
                let (agent, name, address) = (self.agent.clone(), self.name.clone(), self.address.clone());
                let found = tokio::task::spawn_blocking(move || auth::discover(&agent, &name, &address).and_then(|said| endpoints(&said, &name, &address))).await.unwrap_or_else(|e| Err(e.to_string()));
                let mut known = self.known.lock().unwrap();
                known.tried = Some(Instant::now());
                match found {
                    Ok(endpoints) => {
                        known.endpoints = Some(Arc::new(endpoints));
                        known.fetched = known.tried;
                    }
                    Err(message) => log::warn!("the issuer did not say where people sign in: {message}"),
                }
            }
        }
        self.known.lock().unwrap().endpoints.clone().ok_or_else(|| "the issuer does not answer".to_string())
    }

    /// The tokens that the issuer gives for this form: `grant_type` and what goes with it. The client is added.
    pub async fn tokens(&self, form: Vec<(&'static str, String)>) -> Result<Tokens, Failure> {
        let endpoints = self.endpoints().await.map_err(Failure::Unavailable)?;
        let (agent, client, secret) = (self.agent.clone(), self.client.clone(), self.secret.clone());
        let asked = move || {
            let mut form = form;
            let mut request = agent.post(&endpoints.token).set("Accept", "application/json");
            match secret {
                Some(Secret(secret)) if !endpoints.in_body => request = request.set("Authorization", &format!("Basic {}", base64(format!("{}:{}", encoded(&client), encoded(&secret)).as_bytes()))),
                Some(Secret(secret)) => form.extend([("client_id", client), ("client_secret", secret)]),
                None => form.push(("client_id", client)),
            }
            let form: Vec<(&str, &str)> = form.iter().map(|(name, value)| (*name, value.as_str())).collect();
            tokens(request.send_form(&form))
        };
        // (the agent's own limit of time does not cover the look-up of the issuer's name)
        match tokio::time::timeout(FETCH_TIMEOUT * 2, tokio::task::spawn_blocking(asked)).await {
            Ok(Ok(answered)) => answered,
            Ok(Err(e)) => Err(Failure::Unavailable(e.to_string())),
            Err(_) => Err(Failure::Unavailable("no answer in time".into())),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn the_addresses_that_an_issuer_says() {
        let said = |base: &str, methods: Json| json!({"authorization_endpoint": format!("{base}/auth"), "token_endpoint": format!("{base}/token"), "end_session_endpoint": format!("{base}/logout"), "token_endpoint_auth_methods_supported": methods});
        let (public, inner) = ("https://login.example/realms/main", "http://issuer:8080/realms/main");
        let expected = Endpoints { authorize: format!("{public}/auth"), token: format!("{inner}/token"), end_session: Some(format!("{public}/logout")), in_body: false };
        // whichever of its two addresses it writes: the browser is sent to one, and this server asks at the other
        for base in [public, inner] {
            assert_eq!(endpoints(&said(base, json!(["client_secret_post", "client_secret_basic"])), public, inner).unwrap(), expected);
        }
        assert!(endpoints(&said(public, json!(["client_secret_post"])), public, public).unwrap().in_body);
        assert!(!endpoints(&json!({"authorization_endpoint": "https://i/a", "token_endpoint": "https://i/t"}), public, public).unwrap().in_body);
        assert!(endpoints(&json!({"authorization_endpoint": "javascript:x", "token_endpoint": "https://i/t"}), public, public).unwrap_err().contains("authorization_endpoint"));
    }

    #[test]
    fn a_form_and_a_word() {
        assert_eq!(encoded("a b&c=é/~"), "a%20b%26c%3D%C3%A9%2F~");
        assert_eq!(word("invalid_grant\r\n<b>"), "invalid_grantb");
    }
}
