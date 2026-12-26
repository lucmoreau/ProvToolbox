//! The sign-in of a person with a browser, by the issuer (OpenID Connect: the flow by authorization code, with PKCE, `state` and
//! `nonce`), and the session that follows (docs/design/RUST-SIGNIN-DESIGN.md).
//!
//! The tokens stay here. The browser has a cookie that names its session; and, between its departure for the issuer and its return,
//! one that holds what this server must remember of the attempt, encrypted, so that whoever starts a sign-in takes no memory.

use crate::auth::{self, base64url, to_base64url, Bearer, Refusal};
use crate::http::{Request, Response};
use crate::issuer::{encoded, word, Failure, Issuer};
use crate::session::Sessions;
use crate::Config;
use ring::aead::{Aad, LessSafeKey, Nonce, UnboundKey, AES_256_GCM, NONCE_LEN};
use ring::digest::{digest, SHA256};
use ring::rand::{SecureRandom, SystemRandom};
use serde_json::{json, Value as Json};

/// The seconds that a person has to sign in.
const ATTEMPT: u64 = 600;
/// The longest address to which the browser is sent back after the sign-in: beyond, it goes to the first page.
const MAX_BACK: usize = 2000;

pub struct SignIn {
    pub issuer: Issuer,
    pub sessions: Sessions,
    scopes: String,
    /// The scheme and host by which browsers reach this server, without a slash at the end.
    public: String,
    /// The same, as a browser writes it in `Origin`.
    origin: String,
    context: String,
    /// The name of the cookie of a session.
    cookie: String,
    secure: bool,
    /// What encrypts the cookies of the attempts: drawn at the start, and lost at the end.
    key: LessSafeKey,
    random: SystemRandom,
}

/// Who asks, by a session or not.
pub enum Asked {
    By(String),
    /// Nobody: there is no session, or it ended.
    Nobody,
    Refused(Refusal),
}

/// The scheme, host and port of an address, as in `Origin`; nothing if it has more, or is not of the web.
fn origin(address: &str) -> Option<String> {
    let address = address.trim().trim_end_matches('/').to_ascii_lowercase();
    let (scheme, host) = address.split_once("://")?;
    let default = match scheme {
        "https" => ":443",
        "http" => ":80",
        _ => return None,
    };
    if host.is_empty() || !host.bytes().all(|b| b.is_ascii_alphanumeric() || b".-:[]_".contains(&b)) {
        return None;
    }
    Some(format!("{scheme}://{}", host.strip_suffix(default).unwrap_or(host)))
}

fn escaped(text: &str) -> String {
    text.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;").replace('"', "&quot;").replace('\'', "&#39;")
}

/// A page of a few words, with links (where, words).
pub(crate) fn page(status: u16, title: &str, words: &str, links: &[(&str, &str)]) -> Response {
    let links: String = links.iter().map(|(to, words)| format!("<p><a href=\"{}\">{}</a></p>", escaped(to), escaped(words))).collect();
    let html = format!(
        "<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\"><title>{title}</title><style>body{{font-family:sans-serif;max-width:36em;margin:4em auto;padding:0 1em;line-height:1.5}}</style></head><body><h1>{title}</h1><p>{}</p>{links}</body></html>\n",
        escaped(words),
        title = escaped(title)
    );
    Response::new(status, "text/html; charset=utf-8", html.into_bytes()).header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'")
}

fn redirection(status: u16, to: &str) -> Response {
    Response::text(status, "").header("Location", to)
}

/// Whether a request is a browser that opens a page, and not a program, nor the script of a page.
pub(crate) fn is_navigation(request: &Request) -> bool {
    if request.method != "GET" {
        return false;
    }
    match request.header("sec-fetch-mode") {
        Some(mode) => mode == "navigate" && request.header("sec-fetch-dest").map_or(true, |dest| dest == "document"),
        // (a browser says it over HTTPS and to its own machine only)
        None => request.header("accept").is_some_and(|accept| accept.to_ascii_lowercase().contains("text/html")) && request.header("x-requested-with").is_none(),
    }
}

/// The values of a cookie of this name.
fn cookies<'a>(request: &'a Request, name: &'a str) -> impl Iterator<Item = &'a str> {
    request.headers.iter().filter(|(header, _)| header == "cookie").flat_map(|(_, value)| value.split(';')).filter_map(|pair| pair.trim().split_once('=')).filter(move |(n, _)| *n == name).map(|(_, value)| value)
}

impl SignIn {
    pub fn new(config: &Config) -> Result<SignIn, String> {
        let public = config.public_url.trim().trim_end_matches('/').to_string();
        let origin = origin(&public).ok_or_else(|| format!("the configuration: for people to sign in, public_url is the scheme and host by which browsers reach this server, as in https://store.example.org: {}", config.public_url))?;
        let client = config.signin_client.as_deref().unwrap_or("");
        if !config.bearer_clients.is_empty() && !config.bearer_clients.iter().any(|allowed| allowed == client) {
            return Err(format!("the configuration: bearer_clients does not have {client}, the client by which people sign in (signin_client): nobody who signs in would be let in"));
        }
        if !config.signin_scopes.split_whitespace().any(|scope| scope == "openid") {
            return Err("the configuration: signin_scopes has openid".into());
        }
        if config.signin_idle == 0 || config.signin_max == 0 || config.signin_sessions == 0 {
            return Err("the configuration: signin_idle, signin_max and signin_sessions are more than 0".into());
        }
        let context = config.context().to_string();
        // (it is written in the cookies)
        if !context.bytes().all(|b| b.is_ascii_alphanumeric() || b"/-._~%".contains(&b)) {
            return Err(format!("the configuration: for people to sign in, context is of letters, digits and -._~%: {context}"));
        }
        let secure = origin.starts_with("https://");
        let random = SystemRandom::new();
        let mut key = [0u8; 32];
        random.fill(&mut key).map_err(|_| "no randomness from the system")?;
        // (browsers do not tell apart the ports of a host: two stores of one machine have cookies of different names)
        let digest = digest(&SHA256, format!("{origin}{context}").as_bytes());
        let mark: String = digest.as_ref()[..4].iter().map(|b| format!("{b:02x}")).collect();
        Ok(SignIn {
            issuer: Issuer::new(config)?,
            sessions: Sessions::new(config.signin_idle, config.signin_max, config.signin_sessions),
            scopes: config.signin_scopes.split_whitespace().collect::<Vec<_>>().join(" "),
            public,
            origin,
            cookie: format!("{}provstore_{mark}", if secure { "__Secure-" } else { "" }),
            context,
            secure,
            key: LessSafeKey::new(UnboundKey::new(&AES_256_GCM, &key).map_err(|_| "no key for the cookies")?),
            random,
        })
    }

    /// Whether the cookies and tokens of this server may travel in clear beyond this machine.
    pub fn in_clear(&self) -> bool {
        let host = self.origin.split_once("://").map_or("", |(_, host)| host);
        !self.secure && !["localhost", "127.0.0.1", "[::1]"].iter().any(|own| host.strip_prefix(own).is_some_and(|rest| rest.is_empty() || rest.starts_with(':')))
    }

    pub fn cookie_name(&self) -> &str {
        &self.cookie
    }

    /// 32 bytes that nobody can guess, as text.
    fn drawn(&self) -> String {
        let mut bytes = [0u8; 32];
        self.random.fill(&mut bytes).expect("the system gives randomness");
        to_base64url(&bytes)
    }

    fn seal(&self, name: &str, value: &Json) -> String {
        let mut nonce = [0u8; NONCE_LEN];
        self.random.fill(&mut nonce).expect("the system gives randomness");
        let mut text = value.to_string().into_bytes();
        self.key.seal_in_place_append_tag(Nonce::assume_unique_for_key(nonce), Aad::from(name.as_bytes()), &mut text).expect("a short text is encrypted");
        to_base64url(&[&nonce[..], &text].concat())
    }

    fn unseal(&self, name: &str, sealed: &str) -> Option<Json> {
        let mut bytes = base64url(sealed)?;
        if bytes.len() < NONCE_LEN {
            return None;
        }
        let mut text = bytes.split_off(NONCE_LEN);
        let text = self.key.open_in_place(Nonce::try_assume_unique_for_key(&bytes).ok()?, Aad::from(name.as_bytes()), &mut text).ok()?;
        serde_json::from_slice(text).ok()
    }

    fn set_cookie(&self, name: &str, value: &str, path: &str, age: Option<u64>) -> String {
        let age = age.map_or(String::new(), |age| format!("; Max-Age={age}"));
        format!("{name}={value}; Path={}{age}; HttpOnly; SameSite=Lax{}", if path.is_empty() { "/" } else { path }, if self.secure { "; Secure" } else { "" })
    }

    fn address(&self, name: &str) -> String {
        format!("{}/{name}", self.context)
    }

    /// Where to go after the sign-in: the address asked for, if it is one of this server's, else the first page.
    fn back(&self, to: &str) -> String {
        let path = to.split(['?', '#']).next().unwrap_or("");
        let own = to.len() <= MAX_BACK
            && to.starts_with('/')
            && !to.starts_with("//")
            && to.bytes().all(|b| (0x21..=0x7e).contains(&b) && b != b'\\')
            && path.strip_prefix(self.context.as_str()).is_some_and(|rest| rest.is_empty() || rest.starts_with('/'))
            // (nor to what would sign in again, for ever)
            && !["signin", "callback", "signout"].iter().any(|name| path.trim_end_matches('/') == self.address(name));
        if own { to.to_string() } else { format!("{}/", self.context) }
    }

    /// Sends the browser to the issuer, from where it comes back to `to`.
    pub async fn begin(&self, to: &str) -> Response {
        let back = self.back(to);
        let endpoints = match self.issuer.endpoints().await {
            Ok(endpoints) => endpoints,
            Err(_) => return self.unavailable(&back),
        };
        let (state, nonce, verifier) = (self.drawn(), self.drawn(), self.drawn());
        let name = self.attempt(&state);
        let sealed = self.seal(&name, &json!({"state": state, "nonce": nonce, "verifier": verifier, "back": back, "at": auth::now()}));
        let challenge = to_base64url(digest(&SHA256, verifier.as_bytes()).as_ref());
        let query: Vec<String> = [
            ("response_type", "code"), ("client_id", self.issuer.client.as_str()), ("redirect_uri", &format!("{}{}", self.public, self.address("callback"))), ("scope", &self.scopes),
            ("state", &state), ("nonce", &nonce), ("code_challenge", &challenge), ("code_challenge_method", "S256"),
        ].iter().map(|(name, value)| format!("{name}={}", encoded(value))).collect();
        redirection(302, &format!("{}{}{}", endpoints.authorize, if endpoints.authorize.contains('?') { '&' } else { '?' }, query.join("&"))).header("Set-Cookie", &self.set_cookie(&name, &sealed, &self.address("callback"), Some(ATTEMPT)))
    }

    /// The name of the cookie of an attempt: one for each, so that two can be under way in a browser.
    fn attempt(&self, state: &str) -> String {
        let mark: String = state.chars().filter(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_').take(12).collect();
        format!("{}_{mark}", self.cookie)
    }

    fn again(&self, back: &str) -> String {
        format!("{}?to={}", self.address("signin"), encoded(back))
    }

    fn unavailable(&self, back: &str) -> Response {
        page(503, "Sign-in is not possible now", "The service that signs people in does not answer. Nothing is lost here: try again in a moment.", &[(&self.again(back), "Try again")])
    }

    /// The return from the issuer.
    async fn callback(&self, request: &Request, bearer: &Bearer) -> Response {
        let state = request.query("state").unwrap_or_default();
        let name = self.attempt(&state);
        let attempt = cookies(request, &name).find_map(|sealed| self.unseal(&name, sealed)).filter(|attempt| attempt["state"].as_str() == Some(state.as_str()) && attempt["at"].as_u64().is_some_and(|at| auth::now() < at + ATTEMPT));
        let Some(attempt) = attempt else {
            log::info!("a sign-in refused: the return of an attempt that is not of this browser, or is too old");
            return page(400, "The sign-in was not completed", "It took too long, or the server was started again meanwhile, or this browser does not keep the cookies of this site, which the sign-in needs.", &[(&self.again(""), "Sign in")]);
        };
        let back = attempt["back"].as_str().unwrap_or("").to_string();
        let answer = match self.signed_in(request, bearer, &attempt).await {
            Ok(session) => redirection(302, &back).header("Set-Cookie", &self.set_cookie(&self.cookie, &session, &self.context, None)),
            Err(answer) => answer,
        };
        // (the attempt is over, whatever came of it)
        answer.header("Set-Cookie", &self.set_cookie(&name, "", &self.address("callback"), Some(0)))
    }

    /// The name of the session that the return of this attempt opens; or what is answered instead.
    async fn signed_in(&self, request: &Request, bearer: &Bearer, attempt: &Json) -> Result<String, Response> {
        let text = |name: &str| attempt[name].as_str().unwrap_or("").to_string();
        let back = text("back");
        let refused = |why: String| {
            log::warn!("a sign-in refused: {why}");
            page(400, "The sign-in was not completed", "The service that signs people in did not confirm who you are.", &[(&self.again(&back), "Try again")])
        };
        let failed = |failure: Failure| match failure {
            Failure::Refused(why) => refused(format!("the issuer gave no token: {why}")),
            Failure::Unavailable(why) => {
                log::warn!("a sign-in failed, the issuer not answering: {why}");
                self.unavailable(&back)
            }
        };
        if let Some(error) = request.query("error") {
            return Err(refused(format!("the issuer said {}", word(&error))));
        }
        if request.query("iss").is_some_and(|issuer| issuer != self.issuer.name) {
            return Err(refused("the return is of another issuer".into()));
        }
        let code = request.query("code").filter(|code| !code.is_empty()).ok_or_else(|| refused("the return has no code".into()))?;
        let tokens = self.issuer.tokens(vec![("grant_type", "authorization_code".into()), ("code", code), ("redirect_uri", format!("{}{}", self.public, self.address("callback"))), ("code_verifier", text("verifier"))]).await.map_err(failed)?;

        // who signed in, as the ID token says
        let said = |refusal: Refusal| match refusal {
            Refusal::Unavailable(why) => failed(Failure::Unavailable(why)),
            Refusal::Unauthorized { message, .. } | Refusal::Forbidden(message) => refused(format!("the ID token: {message}")),
        };
        let id = tokens.id.as_deref().ok_or_else(|| refused("the issuer gave no ID token".into()))?;
        let claims = bearer.signed_claims(id).await.map_err(said)?;
        let subject = self.identified(&claims, &text("nonce"), auth::now()).map_err(|why| refused(format!("the ID token {why}")))?;

        // and whether this server lets them in, as it does a program that sends their access token
        let entered = match bearer.signed_claims(&tokens.access).await {
            Ok(claims) if claims.get("sub").and_then(Json::as_str) != Some(subject.as_str()) => return Err(refused("the access token is of somebody else than the ID token".into())),
            Ok(claims) => bearer.claims(&claims, auth::now()),
            Err(refusal) => Err(refusal),
        };
        let principal = match entered {
            Ok(principal) => principal,
            Err(Refusal::Unavailable(why)) => return Err(failed(Failure::Unavailable(why))),
            Err(Refusal::Unauthorized { message, .. } | Refusal::Forbidden(message)) => {
                log::warn!("a person signed in and was not let in: {message}");
                let name = claims.get("preferred_username").or_else(|| claims.get("name")).and_then(Json::as_str).map_or(String::new(), |name| format!(" as {name}"));
                let leave = self.leaving(None).await;
                return Err(page(403, "This account may not enter", &format!("You signed in{name}, but this server does not let this account in: {message}."), &[(&leave, "Sign in with another account")]));
            }
        };
        let session = self.drawn();
        if !self.sessions.open(&session, principal, subject, tokens) {
            return Err(page(503, "Too many people are signed in", "This server has as many sessions open as it may. Try again later.", &[(&self.again(&back), "Try again")]));
        }
        Ok(session)
    }

    /// The person that an ID token names, its signature having been checked.
    fn identified(&self, claims: &auth::Key, nonce: &str, now: u64) -> Result<String, String> {
        let text = |name: &str| claims.get(name).and_then(Json::as_str);
        let audience = match claims.get("aud") {
            Some(Json::String(one)) => vec![one.as_str()],
            several => auth::values(several),
        };
        if text("iss") != Some(self.issuer.name.as_str()) {
            return Err("is of another issuer".into());
        }
        if !audience.contains(&self.issuer.client.as_str()) || (audience.len() > 1 && text("azp").is_none()) || text("azp").is_some_and(|client| client != self.issuer.client) {
            return Err("is for another client".into());
        }
        if !claims.get("exp").and_then(Json::as_f64).is_some_and(|expiry| (now as f64) < expiry + 30.0) {
            return Err("has expired".into());
        }
        if nonce.is_empty() || text("nonce") != Some(nonce) {
            return Err("is of another attempt".into());
        }
        text("sub").filter(|s| !s.is_empty()).map(str::to_string).ok_or_else(|| "names nobody".into())
    }

    /// Where a browser goes to end the session of the issuer, too; here, if the issuer has no such address.
    async fn leaving(&self, id: Option<&str>) -> String {
        let own = self.address("signout");
        let Some(end) = self.issuer.endpoints().await.ok().and_then(|endpoints| endpoints.end_session.clone()) else { return own };
        let hint = id.map_or(String::new(), |id| format!("&id_token_hint={}", encoded(id)));
        format!("{end}{}client_id={}&post_logout_redirect_uri={}{hint}", if end.contains('?') { '&' } else { '?' }, encoded(&self.issuer.client), encoded(&format!("{}{own}", self.public)))
    }

    /// Whether a request that changes something comes from a page of this server: a browser sends the cookie whoever wrote the page.
    pub fn is_own(&self, request: &Request) -> bool {
        match (request.header("origin"), request.header("sec-fetch-site")) {
            (Some(said), _) => origin(said).is_some_and(|said| said == self.origin),
            (None, site) => site == Some("same-origin"),
        }
    }

    /// Who asks, by the session that the browser names.
    pub async fn asked(&self, request: &Request, bearer: &Bearer) -> Asked {
        for name in cookies(request, &self.cookie) {
            match self.sessions.check(name, bearer, &self.issuer).await {
                Ok(Some(principal)) => return Asked::By(principal),
                Ok(None) => {}
                Err(refused) => return Asked::Refused(refused),
            }
        }
        Asked::Nobody
    }

    /// What is answered to a request without session or token.
    pub async fn nobody(&self, request: &Request) -> Response {
        if is_navigation(request) {
            return self.begin(&request.target).await;
        }
        Response::json(401, &json!({"error": "unauthorized", "message": "a request is of a session, which there is not or which ended, or carries a bearer token: Authorization: Bearer <token>", "signin": self.address("signin")})).header("WWW-Authenticate", "Bearer")
    }

    /// The answer at an address of the sign-in, `name` under the context; none if it is not one.
    pub async fn answer(&self, request: &Request, name: &str, bearer: &Bearer) -> Option<Response> {
        let answer = match (request.method.as_str(), name) {
            ("GET", "signin") => self.begin(&request.query("to").unwrap_or_default()).await,
            ("GET", "callback") => self.callback(request, bearer).await,
            ("GET", "signout") => page(200, "You are signed out", "Close this window, or sign in again.", &[(&self.again(""), "Sign in")]),
            ("POST", "signout") if !self.is_own(request) => not_own(),
            ("POST", "signout") => {
                let mut id = None;
                for name in cookies(request, &self.cookie) {
                    id = self.sessions.close(name).await.or(id);
                }
                redirection(303, &self.leaving(id.as_deref()).await).header("Set-Cookie", &self.set_cookie(&self.cookie, "", &self.context, Some(0)))
            }
            ("GET", "session") => {
                let mut said = None;
                match self.asked(request, bearer).await {
                    Asked::By(principal) => {
                        let left = cookies(request, &self.cookie).find_map(|name| self.sessions.find(name)).map(|session| self.sessions.left(&session));
                        said = Some(Response::json(200, &json!({"principal": principal, "ends_in": left})));
                    }
                    Asked::Refused(refused) => said = Some(crate::refusal(refused)),
                    Asked::Nobody => {}
                }
                match said {
                    Some(said) => said,
                    // (never a redirection: a page asks this to know)
                    None => Response::json(401, &json!({"error": "unauthorized", "message": "there is no session", "signin": self.address("signin")})),
                }
            }
            (_, "signin" | "callback" | "signout" | "session") => Response::text(405, "this method is not one of this address"),
            _ => return None,
        };
        Some(answer.header("Cache-Control", "no-store").header("Referrer-Policy", "same-origin").header("X-Content-Type-Options", "nosniff").header("X-Frame-Options", "DENY"))
    }
}

/// The answer to a request that another site's page made a browser send.
pub(crate) fn not_own() -> Response {
    Response::json(403, &json!({"error": "forbidden", "message": "this request does not come from a page of this server"}))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn signin(more: Json) -> Result<SignIn, String> {
        let mut all = json!({"database": "x", "descriptor": "c", "bearer_issuer": "https://i", "signin_client": "store", "public_url": "https://store.example", "path_prefix": "/x/provapi", "context": "/x"});
        all.as_object_mut().unwrap().extend(more.as_object().unwrap().clone());
        SignIn::new(&Config::read(&all.to_string(), &|_| None).unwrap())
    }

    fn request(method: &str, headers: &[(&str, &str)]) -> Request {
        Request { method: method.into(), target: "/x/form2.html".into(), headers: headers.iter().map(|(n, v)| (n.to_lowercase(), v.to_string())).collect(), body: Vec::new() }
    }

    #[test]
    fn the_configuration_of_a_sign_in() {
        assert!(signin(json!({})).unwrap().cookie_name().starts_with("__Secure-provstore_"));
        for (more, said) in [
            (json!({"public_url": "store.example"}), "public_url"), (json!({"public_url": "https://store.example/x"}), "public_url"), (json!({"bearer_clients": ["app"]}), "signin_client"), (json!({"signin_scopes": "profile"}), "openid"),
            (json!({"signin_idle": 0}), "signin_idle"), (json!({"context": "/a;b", "path_prefix": "/a;b"}), "context"), (json!({"signin_secret_file": "/nowhere/secret"}), "/nowhere/secret"),
        ] {
            assert!(signin(more.clone()).err().unwrap().contains(said), "{more}");
        }
        assert!(signin(json!({"bearer_clients": ["app", "store"]})).is_ok());
        // two stores on one machine
        let at = |url: &str| signin(json!({"public_url": url})).unwrap();
        assert_ne!(at("http://localhost:7071").cookie, at("http://localhost:7072").cookie);
        for (url, clear) in [("https://store.example", false), ("http://localhost:7071", false), ("http://127.0.0.1", false), ("http://[::1]:80", false), ("http://localhost.example", true), ("http://store.example", true)] {
            assert_eq!(at(url).in_clear(), clear, "{url}");
        }
    }

    #[test]
    fn a_browser_goes_back_to_this_server_only() {
        let signin = signin(json!({})).unwrap();
        for own in ["/x/form2.html", "/x/form2.html?a=b&c=%2F%2Fd", "/x", "/x/", "/x/provapi/template/a.B/1.svg"] {
            assert_eq!(signin.back(own), own);
        }
        for other in ["", "//evil.example", "//evil.example/x/", "/\\evil.example", "/x\\evil", "https://evil.example/x/", "evil.example", "/y/", "/xy", "/", "/x/\r\nSet-Cookie: a=b", "/x/\t", "/x/é", "javascript:alert(1)", "/x/signin?to=/x/", "/x/callback", "/x/signout/", " /x/"] {
            assert_eq!(signin.back(other), "/x/", "{other:?}");
        }
        assert_eq!(signin.back(&format!("/x/{}", "a".repeat(3000))), "/x/");
    }

    #[test]
    fn a_browser_that_opens_a_page() {
        let browser = ("Accept", "text/html,application/xhtml+xml,*/*;q=0.8");
        for (method, headers, expected) in [
            ("GET", vec![browser], true), ("GET", vec![browser, ("Sec-Fetch-Mode", "navigate"), ("Sec-Fetch-Dest", "document")], true),
            // a script, a frame, a form, a program
            ("GET", vec![browser, ("X-Requested-With", "XMLHttpRequest")], false), ("GET", vec![("Accept", "*/*")], false), ("GET", vec![], false), ("GET", vec![browser, ("Sec-Fetch-Mode", "cors"), ("Sec-Fetch-Dest", "empty")], false),
            ("GET", vec![browser, ("Sec-Fetch-Mode", "navigate"), ("Sec-Fetch-Dest", "iframe")], false), ("POST", vec![browser, ("Sec-Fetch-Mode", "navigate"), ("Sec-Fetch-Dest", "document")], false),
        ] {
            assert_eq!(is_navigation(&request(method, &headers)), expected, "{method} {headers:?}");
        }
    }

    #[test]
    fn a_request_of_a_page_of_this_server() {
        let https = signin(json!({})).unwrap();
        for (headers, expected) in [
            (vec![("Origin", "https://store.example")], true), (vec![("Origin", "https://Store.example:443")], true), (vec![("Sec-Fetch-Site", "same-origin")], true),
            (vec![("Origin", "https://store.example:8443")], false), (vec![("Origin", "http://store.example")], false), (vec![("Origin", "https://a.store.example")], false), (vec![("Origin", "https://store.example.evil.example")], false),
            (vec![("Origin", "null")], false), (vec![("Origin", "")], false), (vec![], false), (vec![("Sec-Fetch-Site", "same-site")], false), (vec![("Sec-Fetch-Site", "none")], false), (vec![("Origin", "https://evil.example"), ("Sec-Fetch-Site", "same-origin")], false),
        ] {
            assert_eq!(https.is_own(&request("POST", &headers)), expected, "{headers:?}");
        }
    }

    #[test]
    fn what_an_attempt_holds_is_read_by_this_server_only() {
        let (one, other) = (signin(json!({})).unwrap(), signin(json!({})).unwrap());
        let sealed = one.seal("a", &json!({"nonce": "n"}));
        assert_eq!(one.unseal("a", &sealed).unwrap()["nonce"], "n");
        assert!(!String::from_utf8_lossy(&base64url(&sealed).unwrap()).contains("nonce"));
        // under another name; by another server, or this one started again; altered; cut
        assert!(one.unseal("b", &sealed).is_none() && other.unseal("a", &sealed).is_none());
        let altered = format!("{}{}", if sealed.starts_with('A') { 'B' } else { 'A' }, &sealed[1..]);
        assert!(one.unseal("a", &altered).is_none() && one.unseal("a", &sealed[..12]).is_none() && one.unseal("a", "").is_none() && one.unseal("a", "é").is_none());
    }

    #[test]
    fn the_person_that_an_id_token_names() {
        let signin = signin(json!({})).unwrap();
        let of = |change: Json| {
            let mut claims = json!({"iss": "https://i", "aud": "store", "exp": 1000, "nonce": "n", "sub": "u1"}).as_object().unwrap().clone();
            claims.extend(change.as_object().unwrap().clone());
            claims.retain(|_, v| !v.is_null());
            signin.identified(&claims, "n", 900)
        };
        assert_eq!(of(json!({})).unwrap(), "u1");
        assert_eq!(of(json!({"aud": ["store", "other"], "azp": "store"})).unwrap(), "u1");
        for (change, said) in [
            (json!({"iss": "https://j"}), "issuer"), (json!({"aud": "other"}), "client"), (json!({"aud": null}), "client"), (json!({"aud": ["store", "other"]}), "client"), (json!({"azp": "other"}), "client"), (json!({"aud": "a store"}), "client"),
            (json!({"exp": 800}), "expired"), (json!({"exp": null}), "expired"), (json!({"nonce": "m"}), "attempt"), (json!({"nonce": null}), "attempt"), (json!({"sub": null}), "nobody"), (json!({"sub": ""}), "nobody"),
        ] {
            assert!(of(change.clone()).unwrap_err().contains(said), "{change}");
        }
    }

    #[test]
    fn a_page_has_no_text_of_others_as_html() {
        let html = String::from_utf8(page(403, "T", "as <script>x</script>", &[("/x?a=\"><b>", "again")]).body).unwrap();
        assert!(html.contains("as &lt;script&gt;x&lt;/script&gt;") && !html.contains("<b>") && !html.contains("<script"), "{html}");
    }
}
