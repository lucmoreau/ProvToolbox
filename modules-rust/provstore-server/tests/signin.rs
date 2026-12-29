//! People who sign in with a browser: the whole way, each way in which it is refused, and the session that follows.
//!
//! The issuer is a listener of the test, which signs with a key of its own. The browser is a jar of cookies ([`Browser`]).
//! The tests need PostgreSQL, and without it they say so and pass.

#[path = "../../provstore/tests/common/mod.rs"]
mod common;
#[path = "support/letters.rs"]
mod letters;
#[path = "support/signer.rs"]
mod signer;
mod support;

use common::driver::bean;
use provstore::descriptor::{Catalogue, Template};
use provstore_server::Config;
use ring::digest::{digest, SHA256};
use serde_json::{json, Map, Value as Json};
use signer::{base64url, Signer};
use std::collections::BTreeMap;
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use support::{call, Answer, Running, TEMPLATE_JSON};
use tokio::io::{AsyncReadExt, AsyncWriteExt};

const PUBLIC: &str = "https://store.example";
const PAGE: &str = "text/html,application/xhtml+xml,*/*;q=0.8";
const SECRET: &str = "the secret/of the client";

fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs()
}

fn decoded(text: &str) -> String {
    provstore_server::http::percent_decoded(text)
}

fn form(text: &str) -> BTreeMap<String, String> {
    text.split('&').filter_map(|pair| pair.split_once('=')).map(|(n, v)| (decoded(n), decoded(&v.replace('+', " ")))).collect()
}

/// What the issuer does next: changed by a test.
#[derive(Clone)]
struct Mood {
    /// The seconds that an access token is good for.
    life: i64,
    subject: String,
    principal: String,
    /// What replaces claims of the ID token, and of the access token; a null takes one away.
    id: Json,
    access: Json,
    /// Signs with a key that it does not publish.
    forged: bool,
    /// Refuses to renew; answers 500; gives no token that renews.
    refuses: bool,
    down: bool,
    unrenewable: bool,
}

impl Default for Mood {
    fn default() -> Mood {
        Mood { life: 300, subject: "u-joe".into(), principal: "joe".into(), id: json!({}), access: json!({}), forged: false, refuses: false, down: false, unrenewable: false }
    }
}

#[derive(Clone)]
struct Issuer {
    address: String,
    mood: Arc<Mutex<Mood>>,
    /// The codes given: what the browser was sent with.
    codes: Arc<Mutex<BTreeMap<String, BTreeMap<String, String>>>>,
    /// The forms that were posted for tokens.
    posted: Arc<Mutex<Vec<BTreeMap<String, String>>>>,
    /// Everything that is not to be seen in a log.
    given: Arc<Mutex<Vec<String>>>,
    signer: Arc<Signer>,
    other: Arc<Signer>,
}

impl Issuer {
    async fn start() -> Issuer {
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let issuer = Issuer { address: format!("http://{}", listener.local_addr().unwrap()), mood: Arc::default(), codes: Arc::default(), posted: Arc::default(), given: Arc::default(), signer: Arc::new(Signer::ed25519()), other: Arc::new(Signer::ed25519()) };
        let serving = issuer.clone();
        tokio::spawn(async move {
            while let Ok((mut stream, _)) = listener.accept().await {
                let serving = serving.clone();
                tokio::spawn(async move {
                    let mut read = Vec::new();
                    let (head, body) = loop {
                        if let Some(at) = read.windows(4).position(|w| w == b"\r\n\r\n") {
                            let head = String::from_utf8_lossy(&read[..at]).into_owned();
                            let length: usize = head.lines().filter_map(|l| l.split_once(": ")).find(|(n, _)| n.eq_ignore_ascii_case("content-length")).map_or(0, |(_, v)| v.parse().unwrap());
                            if read.len() >= at + 4 + length {
                                break (head, String::from_utf8_lossy(&read[at + 4..]).into_owned());
                            }
                        }
                        let mut chunk = [0u8; 8192];
                        match stream.read(&mut chunk).await {
                            Ok(n) if n > 0 => read.extend_from_slice(&chunk[..n]),
                            _ => return,
                        }
                    };
                    let (status, body) = serving.answer(&head, &body);
                    let body = body.to_string();
                    let _ = stream.write_all(format!("HTTP/1.1 {status} X\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}", body.len()).as_bytes()).await;
                    let _ = stream.shutdown().await;
                });
            }
        });
        issuer
    }

    fn mood(&self, change: impl FnOnce(&mut Mood)) {
        change(&mut self.mood.lock().unwrap());
    }

    fn answer(&self, head: &str, body: &str) -> (u16, Json) {
        let address = &self.address;
        let mood = self.mood.lock().unwrap().clone();
        if mood.down {
            return (500, json!({}));
        }
        match head.split(' ').nth(1).unwrap_or("") {
            "/.well-known/openid-configuration" => (200, json!({"issuer": address, "jwks_uri": format!("{address}/keys"), "authorization_endpoint": format!("{address}/auth"), "token_endpoint": format!("{address}/token"), "end_session_endpoint": format!("{address}/logout")})),
            "/keys" => (200, json!({"keys": [self.signer.jwk("k")]})),
            "/token" => {
                let form = form(body);
                self.posted.lock().unwrap().push(form.clone());
                // the client says who it is, as its secret allows
                let expected = {
                    const ALPHABET: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
                    let text = "store:the%20secret%2Fof%20the%20client".as_bytes();
                    let mut out = String::new();
                    for chunk in text.chunks(3) {
                        let n = chunk.iter().fold(0u32, |n, b| (n << 8) | u32::from(*b)) << (8 * (3 - chunk.len()));
                        (0..4).for_each(|k| out.push(if k <= chunk.len() { ALPHABET[((n >> (18 - 6 * k)) & 63) as usize] as char } else { '=' }));
                    }
                    out
                };
                if !head.contains(&format!("Basic {expected}")) {
                    return (401, json!({"error": "invalid_client"}));
                }
                let refused = (400, json!({"error": "invalid_grant"}));
                let nonce = match form.get("grant_type").map(String::as_str) {
                    Some("authorization_code") => {
                        // (a code is good once)
                        let Some(sent) = form.get("code").and_then(|code| self.codes.lock().unwrap().remove(code)) else { return refused };
                        let proof = base64url(digest(&SHA256, form["code_verifier"].as_bytes()).as_ref());
                        if sent["code_challenge"] != proof || sent["redirect_uri"] != form["redirect_uri"] {
                            return refused;
                        }
                        sent["nonce"].clone()
                    }
                    Some("refresh_token") if !mood.refuses && form.get("refresh_token").is_some_and(|t| t.starts_with("renew-")) => String::new(),
                    _ => return refused,
                };
                let made = |claims: Json, change: &Json| {
                    let mut claims: Map<String, Json> = claims.as_object().unwrap().clone();
                    claims.extend(change.as_object().unwrap().clone());
                    claims.retain(|_, v| !v.is_null());
                    if mood.forged { &self.other } else { &self.signer }.token("k", &Json::Object(claims))
                };
                let expiry = now() as i64 + mood.life;
                let access = made(json!({"iss": address, "exp": expiry, "sub": mood.subject, "azp": "store", "aud": ["store-api"], "realm_access": {"roles": ["recorder"]}, "preferred_username": mood.principal, "jti": now()}), &mood.access);
                let id = made(json!({"iss": address, "exp": now() + 300, "sub": mood.subject, "aud": "store", "azp": "store", "nonce": nonce, "preferred_username": mood.principal}), &mood.id);
                let refresh = format!("renew-{}", self.posted.lock().unwrap().len());
                self.given.lock().unwrap().extend([access.clone(), id.clone(), refresh.clone()]);
                (200, json!({"access_token": access, "id_token": id, "refresh_token": if mood.unrenewable { Json::Null } else { json!(refresh) }, "token_type": "Bearer"}))
            }
            _ => (404, json!({})),
        }
    }

    /// The person signs in at the address to which the browser was sent: the address of the return.
    fn person_signs_in(&self, location: &str) -> String {
        let (address, query) = location.split_once('?').unwrap();
        assert_eq!(address, format!("{}/auth", self.address));
        let sent = form(query);
        let code = format!("code-{}", base64url(digest(&SHA256, sent["state"].as_bytes()).as_ref()));
        let back = format!("{}?code={code}&state={}&iss={}", sent["redirect_uri"], sent["state"], self.address.replace(':', "%3A").replace('/', "%2F"));
        self.given.lock().unwrap().extend([code.clone(), sent["state"].clone(), sent["nonce"].clone()]);
        self.codes.lock().unwrap().insert(code, sent);
        back.strip_prefix(PUBLIC).unwrap().to_string()
    }

    fn renewals(&self) -> usize {
        self.posted.lock().unwrap().iter().filter(|f| f["grant_type"] == "refresh_token").count()
    }
}

/// A browser: it keeps the cookies that it is given, and sends each where its path says.
#[derive(Clone, Default)]
struct Browser {
    address: String,
    jar: BTreeMap<String, (String, String)>,
}

impl Browser {
    fn new(address: &str) -> Browser {
        Browser { address: address.into(), jar: BTreeMap::new() }
    }

    async fn ask(&mut self, method: &str, target: &str, headers: &[(&str, &str)], body: &str) -> Answer {
        let path = target.split('?').next().unwrap();
        let cookies: Vec<String> = self.jar.iter().filter(|(_, (_, at))| at == "/" || path == at || path.starts_with(&format!("{at}/"))).map(|(name, (value, _))| format!("{name}={value}")).collect();
        let cookies = cookies.join("; ");
        let mut headers = headers.to_vec();
        if !cookies.is_empty() {
            headers.push(("Cookie", &cookies));
        }
        let answer = call(&self.address, method, target, &headers, body).await;
        for cookie in answer.headers("Set-Cookie") {
            let mut parts = cookie.split("; ");
            let (name, value) = parts.next().unwrap().split_once('=').unwrap();
            let attributes: Vec<&str> = parts.collect();
            assert!(["HttpOnly", "SameSite=Lax", "Secure"].iter().all(|a| attributes.contains(a)) && name.starts_with("__Secure-"), "{cookie}");
            if attributes.contains(&"Max-Age=0") {
                self.jar.remove(name);
            } else {
                let at = attributes.iter().find_map(|a| a.strip_prefix("Path=")).unwrap();
                self.jar.insert(name.into(), (value.into(), at.into()));
            }
        }
        answer
    }

    /// Opens a page, as when its address is typed.
    async fn open(&mut self, target: &str) -> Answer {
        self.ask("GET", target, &[("Accept", PAGE)], "").await
    }

    /// Signs in, by opening this page: the answer at the return.
    async fn sign_in(&mut self, issuer: &Issuer, target: &str) -> Answer {
        let sent = self.open(target).await;
        assert_eq!(sent.status, 302, "{}", sent.body);
        let back = issuer.person_signs_in(sent.header("Location").unwrap());
        self.open(&back).await
    }

    /// A question of the page's script.
    async fn script(&mut self, target: &str) -> Answer {
        self.ask("GET", target, &[("Accept", "*/*"), ("Sec-Fetch-Mode", "cors"), ("Sec-Fetch-Site", "same-origin")], "").await
    }

    async fn record(&mut self, origin: Option<&str>, body: &Json) -> Answer {
        let mut headers = vec![("Content-Type", TEMPLATE_JSON), ("Accept", TEMPLATE_JSON)];
        headers.extend(origin.map(|origin| ("Origin", origin)));
        self.ask("POST", "/x/provapi/statements", &headers, &body.to_string()).await
    }
}

fn settings(issuer: &Issuer, more: Json) -> Config {
    let mut all = json!({"database": "", "descriptor": "", "listen": "127.0.0.1:0", "bearer_issuer": issuer.address, "bearer_role": "recorder", "bearer_audience": ["store-api"], "signin_client": "store", "public_url": PUBLIC, "path_prefix": "/x/provapi", "context": "/x"});
    all.as_object_mut().unwrap().extend(more.as_object().unwrap().clone());
    Config::read(&all.to_string(), &|name| (name == "PROVSTORE_SIGNIN_SECRET").then(|| SECRET.to_string())).unwrap()
}

fn simple(catalogue: &Catalogue) -> (String, &provstore::descriptor::Simple) {
    catalogue.templates.iter().find_map(|(fqn, t)| if let Template::Simple(s) = t { Some((fqn.clone(), s)) } else { None }).unwrap()
}

async fn stop(mut running: Running) {
    running.stop().await;
}

#[test]
fn a_person_signs_in_records_and_signs_out() {
    support::run(a_person_signs_in_records_and_signs_out_);
}

async fn a_person_signs_in_records_and_signs_out_() {
    let Some((config, catalogue)) = common::installed("signing", common::library("plead")) else { return };
    support::keep_logs();
    let folder = std::path::PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("signin-pages");
    std::fs::create_dir_all(&folder).unwrap();
    std::fs::write(folder.join("form.html"), "<p>the form</p>").unwrap();
    let issuer = Issuer::start().await;
    let running = support::start(config, &catalogue, settings(&issuer, json!({"pages": folder}))).await;
    let (fqn, template) = simple(&catalogue);
    let mut joe = Browser::new(&running.address);

    // a page asked for: to the issuer, with all that the flow needs
    let sent = joe.open("/x/form.html?a=b%20c&d=e").await;
    assert_eq!((sent.status, sent.header("Cache-Control")), (302, Some("no-store")));
    let query = form(sent.header("Location").unwrap().split_once('?').unwrap().1);
    assert_eq!((query["response_type"].as_str(), query["client_id"].as_str(), query["scope"].as_str(), query["code_challenge_method"].as_str()), ("code", "store", "openid profile", "S256"));
    assert_eq!(query["redirect_uri"], "https://store.example/x/callback");
    assert!(query["state"].len() == 43 && query["nonce"].len() == 43 && query["state"] != query["nonce"]);
    // and back, to the page asked for, with its query
    let back = joe.open(&issuer.person_signs_in(sent.header("Location").unwrap())).await;
    assert_eq!((back.status, back.header("Location")), (302, Some("/x/form.html?a=b%20c&d=e")), "{}", back.body);
    assert_eq!(joe.jar.len(), 1, "the attempt's cookie is gone, the session's is there");
    assert_eq!(joe.jar.values().next().unwrap().1, "/x");
    let page = joe.open("/x/form.html?a=b%20c&d=e").await;
    assert_eq!((page.status, page.body.as_str(), page.header("Content-Type")), (200, "<p>the form</p>", Some("text/html; charset=utf-8")));
    assert_eq!((page.header("Access-Control-Allow-Origin"), page.header("Cache-Control"), page.header("X-Frame-Options")), (None, Some("private, no-cache"), Some("SAMEORIGIN")));
    assert_eq!(joe.open("/x/nothing.html").await.status, 404);

    // records, and reads, as the person; as does a program with the same person's token, and not another person
    let made = joe.record(Some(PUBLIC), &bean(&fqn, template, 1, false)).await;
    assert_eq!(made.status, 200, "{}", made.body);
    let id = made.json()[0]["ID"].as_i64().unwrap();
    let owner: String = common::client("signing").await.query_one("SELECT principal FROM record_index WHERE table_name = $1 AND key = $2", &[&template.name, &(id as i32)]).await.unwrap().get(0);
    assert_eq!(owner, "joe");
    let record = format!("/x/provapi/template/{fqn}/{id}.csv");
    let read = joe.open(&record).await;
    assert!(read.status == 200 && !read.body.is_empty());
    assert_eq!(read.header("Content-Security-Policy"), Some("script-src 'none'; object-src 'none'; base-uri 'none'"));
    let token = |principal: &str, role: &str| format!("Bearer {}", issuer.signer.token("k", &json!({"iss": issuer.address, "exp": now() + 60, "aud": "store-api", "realm_access": {"roles": [role]}, "preferred_username": principal})));
    let program = call(&running.address, "GET", &record, &[("Authorization", &token("joe", "recorder"))], "").await;
    assert_eq!((program.body.as_str(), program.header("Access-Control-Allow-Origin")), (read.body.as_str(), Some("*")));
    issuer.mood(|m| (m.subject, m.principal) = ("u-ann".into(), "ann".into()));
    let mut ann = Browser::new(&running.address);
    assert_eq!(ann.sign_in(&issuer, &record).await.header("Location"), Some(record.as_str()));
    assert_eq!(ann.open(&record).await.body, "");

    // a token and a session: the token's principal; and a token that is refused is refused, session or not
    let both = |token: String| { let (mut ann, record) = (ann.clone(), record.clone()); async move { ann.ask("GET", &record, &[("Authorization", &token), ("Accept", PAGE)], "").await } };
    assert_eq!(both(token("joe", "recorder")).await.body, read.body);
    assert_eq!(both(token("joe", "reader")).await.status, 403);
    let refused = both("Bearer nothing".into()).await;
    assert_eq!((refused.status, refused.header("Location")), (401, None));

    // who is signed in, for a page to say
    let who = joe.script("/x/session").await;
    assert_eq!((who.status, who.json()["principal"].as_str()), (200, Some("joe")));
    assert!((3500..=3600).contains(&who.json()["ends_in"].as_u64().unwrap()));
    // the server's description says how one enters
    let described = joe.script("/x/provapi/openapi.json").await.json();
    assert_eq!(described["components"]["securitySchemes"]["session"]["name"].as_str(), joe.jar.keys().next().map(String::as_str));

    // without a session, a program and a script are told so, and not sent to a page to sign in on; the health is said to all
    let mut nobody = Browser::new(&running.address);
    for (path, headers) in [(record.as_str(), vec![("Accept", "*/*")]), (record.as_str(), vec![("Accept", PAGE), ("Sec-Fetch-Mode", "cors")]), ("/x/form.html", vec![]), ("/x/session", vec![("Accept", PAGE)])] {
        let refused = nobody.ask("GET", path, &headers, "").await;
        assert_eq!((refused.status, refused.header("Location"), refused.json()["signin"].as_str()), (401, None, Some("/x/signin")), "{path} {headers:?}");
    }
    assert_eq!(nobody.record(None, &bean(&fqn, template, 2, false)).await.status, 401);
    for path in ["/health", "/x/provapi/health"] {
        assert_eq!(nobody.open(path).await.status, 200, "{path}");
    }
    assert_eq!(nobody.open("/y/").await.status, 404);

    // signed out: here, then at the issuer; the cookie, kept by somebody, is worth nothing
    let kept = joe.clone();
    let left = joe.ask("POST", "/x/signout", &[("Origin", PUBLIC)], "").await;
    let (end, query) = left.header("Location").unwrap().split_once('?').unwrap();
    assert_eq!((left.status, end), (303, format!("{}/logout", issuer.address).as_str()));
    let query = form(query);
    assert_eq!((query["client_id"].as_str(), query["post_logout_redirect_uri"].as_str()), ("store", "https://store.example/x/signout"));
    assert!(issuer.given.lock().unwrap().contains(&query["id_token_hint"]));
    assert!(joe.jar.is_empty());
    assert_eq!((kept.clone().script(&record).await.status, kept.clone().open(&record).await.status), (401, 302));
    assert!(joe.open("/x/signout").await.body.contains("You are signed out"));
    assert_eq!(ann.script(&record).await.status, 200, "another's session is still open");

    // nothing of all this in the log
    let logs: Vec<String> = support::logs().into_iter().filter(|l| l.split(' ').nth(1).is_some_and(|target| target.starts_with("prov"))).collect();
    assert!(logs.iter().any(|l| l.contains("a session opened; 1 open")) && logs.iter().any(|l| l.contains("signed out")));
    let mut hidden = issuer.given.lock().unwrap().clone();
    hidden.extend([SECRET.to_string(), "u-joe".into(), kept.jar.values().next().unwrap().0.clone()]);
    for word in hidden.iter().filter(|w| !w.starts_with("renew-")).chain(&["renew-".to_string()]) {
        assert!(!logs.iter().any(|line| line.contains(word.as_str())), "{word} is in the log");
    }
    stop(running).await;
}

#[test]
fn a_sign_in_that_is_not_as_it_should_be_is_refused() {
    support::run(a_sign_in_that_is_not_as_it_should_be_is_refused_);
}

async fn a_sign_in_that_is_not_as_it_should_be_is_refused_() {
    let Some((config, catalogue)) = common::installed("unsigned", common::library("plead")) else { return };
    let issuer = Issuer::start().await;
    issuer.mood(|m| m.down = true);
    let running = support::start(config.clone(), &catalogue, settings(&issuer, json!({}))).await;
    let page = "/x/provapi/query/list-of-queries";
    let refused = |answer: &Answer, browser: &Browser, status: u16| {
        assert_eq!((answer.status, answer.header("Location")), (status, None), "{}", answer.body);
        assert!(answer.header("Content-Type") == Some("text/html; charset=utf-8") && answer.body.contains("<h1>"), "{}", answer.body);
        assert!(!browser.jar.values().any(|(_, path)| path == "/x"), "no session");
    };

    // the issuer does not answer: said, on a page; and it does, without a new start of this server
    let mut joe = Browser::new(&running.address);
    let answer = joe.open(page).await;
    refused(&answer, &joe, 503);
    assert!(answer.body.contains("/x/signin?to=%2Fx%2Fprovapi%2Fquery%2Flist-of-queries"));
    issuer.mood(|m| m.down = false);
    tokio::time::sleep(Duration::from_millis(5100)).await;
    let location = joe.open(page).await.header("Location").unwrap().to_string();
    let back = issuer.person_signs_in(&location);

    // the return in another browser, with another state, without state, with the cookie altered: refused; and in the right one, good once
    let mut other = Browser::new(&running.address);
    refused(&other.open(&back).await, &other, 400);
    let state = form(back.split_once('?').unwrap().1)["state"].clone();
    for wrong in [back.replace(&state, &format!("{}x", &state[..state.len() - 1])), back.replace("state=", "s="), "/x/callback".to_string()] {
        let mut copy = joe.clone();
        refused(&copy.open(&wrong).await, &copy, 400);
    }
    let mut altered = joe.clone();
    altered.jar.values_mut().for_each(|(value, _)| value.replace_range(30..31, if &value[30..31] == "A" { "B" } else { "A" }));
    refused(&altered.open(&back).await, &altered, 400);
    let mut same = joe.clone();
    assert_eq!(joe.open(&back).await.header("Location"), Some(page));
    refused(&same.open(&back).await, &same, 400);

    // what the issuer says on the return: an error, another issuer, no code
    for change in ["error=access_denied&", "iss=https%3A%2F%2Fevil.example&", "nocode"] {
        let mut browser = Browser::new(&running.address);
        let back = issuer.person_signs_in(browser.open(page).await.header("Location").unwrap());
        let back = if change == "nocode" { back.replace("code=code-", "c=") } else { back.replacen('?', &format!("?{change}"), 1) };
        refused(&browser.open(&back).await, &browser, 400);
        assert!(browser.jar.is_empty(), "the attempt is over");
    }

    // two attempts at once in one browser, each to its page
    let mut twice = Browser::new(&running.address);
    let one = issuer.person_signs_in(twice.open("/x/provapi/query/list-of-queries?n=1").await.header("Location").unwrap());
    let two = issuer.person_signs_in(twice.open("/x/provapi/query/list-of-queries?n=2").await.header("Location").unwrap());
    assert_eq!(twice.open(&two).await.header("Location"), Some("/x/provapi/query/list-of-queries?n=2"));
    assert_eq!(twice.open(&one).await.header("Location"), Some("/x/provapi/query/list-of-queries?n=1"));

    // tokens that are not as they should be
    let moods: Vec<(&str, u16, Box<dyn Fn(&mut Mood)>)> = vec![
        ("not signed by the issuer", 400, Box::new(|m| m.forged = true)),
        ("ID token of another issuer", 400, Box::new(|m| m.id = json!({"iss": "https://evil.example"}))),
        ("ID token for another client", 400, Box::new(|m| m.id = json!({"aud": "other"}))),
        ("ID token over", 400, Box::new(|m| m.id = json!({"exp": now() - 100}))),
        ("ID token of another attempt", 400, Box::new(|m| m.id = json!({"nonce": "another"}))),
        ("ID token without nonce", 400, Box::new(|m| m.id = json!({"nonce": null}))),
        ("access token of somebody else", 400, Box::new(|m| m.access = json!({"sub": "u-ann"}))),
        ("without the role", 403, Box::new(|m| m.access = json!({"realm_access": {"roles": []}}))),
        ("without the audience", 403, Box::new(|m| m.access = json!({"aud": "account"}))),
        ("without a principal", 403, Box::new(|m| m.access = json!({"preferred_username": null}))),
    ];
    for (what, status, change) in moods {
        issuer.mood(|m| { *m = Mood::default(); change(m) });
        let mut browser = Browser::new(&running.address);
        let answer = browser.sign_in(&issuer, page).await;
        assert_eq!(answer.status, status, "{what}: {}", answer.body);
        refused(&answer, &browser, status);
        if status == 403 {
            // who they are, and the way to come back as another
            assert!(answer.body.contains("as joe") && answer.body.contains(&format!("{}/logout?client_id=store", issuer.address)), "{}", answer.body);
        }
        assert_eq!(browser.script(page).await.status, 401, "{what}");
    }
    issuer.mood(|m| *m = Mood::default());

    // no address of another site is gone to
    for to in ["https%3A%2F%2Fevil.example%2F", "%2F%2Fevil.example%2Fx%2F", "%2F%5Cevil.example", "%2Fx%2F%0D%0ALocation%3A%20https%3A%2F%2Fevil.example"] {
        let mut browser = Browser::new(&running.address);
        assert_eq!(browser.sign_in(&issuer, &format!("/x/signin?to={to}")).await.header("Location"), Some("/x/"), "{to}");
    }
    stop(running).await;

    // a server that was started again does not know the attempts, nor the sessions, of before
    let running = support::start(config, &catalogue, settings(&issuer, json!({}))).await;
    joe.address = running.address.clone();
    assert_eq!(joe.script(page).await.status, 401);
    let sent = joe.open(page).await;
    assert_eq!(sent.status, 302);
    stop(running).await;
}

#[test]
fn a_session_records_from_the_pages_of_the_server_only() {
    support::run(a_session_records_from_the_pages_of_the_server_only_);
}

async fn a_session_records_from_the_pages_of_the_server_only_() {
    let Some((config, catalogue)) = common::installed("origins", common::library("plead")) else { return };
    let issuer = Issuer::start().await;
    let running = support::start(config, &catalogue, settings(&issuer, json!({}))).await;
    let (fqn, template) = simple(&catalogue);
    let mut joe = Browser::new(&running.address);
    joe.sign_in(&issuer, "/x/provapi/health2").await;
    for origin in [None, Some("null"), Some("https://evil.example"), Some("https://store.example:8443"), Some("http://store.example"), Some("https://other.store.example")] {
        let refused = joe.record(origin, &bean(&fqn, template, 1, false)).await;
        assert_eq!((refused.status, refused.json()["error"].as_str()), (403, Some("forbidden")), "{origin:?}");
        let mut headers = vec![];
        headers.extend(origin.map(|origin| ("Origin", origin)));
        assert_eq!(joe.ask("POST", "/x/signout", &headers, "").await.status, 403, "{origin:?}");
    }
    assert_eq!(common::count(&common::client("origins").await, &template.name).await, 0, "nothing was recorded");
    assert_eq!(joe.record(Some(PUBLIC), &bean(&fqn, template, 1, false)).await.status, 200, "and the session is still open");
    // a program has no cookie that another's page could use: it says no origin
    let token = format!("Bearer {}", issuer.signer.token("k", &json!({"iss": issuer.address, "exp": now() + 60, "aud": "store-api", "realm_access": {"roles": ["recorder"]}, "preferred_username": "joe"})));
    let program = call(&running.address, "POST", "/x/provapi/statements", &[("Content-Type", TEMPLATE_JSON), ("Accept", TEMPLATE_JSON), ("Authorization", &token)], &bean(&fqn, template, 2, false).to_string()).await;
    assert_eq!(program.status, 200, "{}", program.body);
    stop(running).await;
}

#[test]
fn a_session_is_renewed_and_ends() {
    support::run(a_session_is_renewed_and_ends_);
}

async fn a_session_is_renewed_and_ends_() {
    let Some((config, catalogue)) = common::installed("sessions", common::library("plead")) else { return };
    let issuer = Issuer::start().await;
    let page = "/x/provapi/query/list-of-queries";
    // (no leeway: a token is over when it says so)
    let running = support::start(config.clone(), &catalogue, settings(&issuer, json!({"bearer_leeway": 0}))).await;
    let short = |issuer: &Issuer| issuer.mood(|m| *m = Mood { life: 3, ..Mood::default() });

    // renewed before it is over, once for eight requests together, with the token given last
    short(&issuer);
    let mut joe = Browser::new(&running.address);
    joe.sign_in(&issuer, page).await;
    assert_eq!((joe.script(page).await.status, issuer.renewals()), (200, 0));
    issuer.mood(|m| m.life = 300);
    tokio::time::sleep(Duration::from_millis(3100)).await;
    let asked: Vec<_> = (0..8).map(|_| { let mut joe = joe.clone(); tokio::spawn(async move { joe.script(page).await.status }) }).collect();
    for one in asked {
        assert_eq!(one.await.unwrap(), 200);
    }
    assert_eq!(issuer.renewals(), 1);
    let first = issuer.posted.lock().unwrap().iter().find(|f| f["grant_type"] == "refresh_token").unwrap()["refresh_token"].clone();
    assert_eq!(first, "renew-1");

    // the issuer refuses, or gives the token of another person, or gave none that renews: the session is over
    let over: Vec<(&str, Box<dyn Fn(&mut Mood)>)> = vec![
        ("refused", Box::new(|m| m.refuses = true)), ("another person", Box::new(|m| m.subject = "u-ann".into())), ("another principal", Box::new(|m| m.principal = "ann".into())), ("forged", Box::new(|m| m.forged = true)),
    ];
    for (what, change) in over {
        short(&issuer);
        let mut joe = Browser::new(&running.address);
        joe.sign_in(&issuer, page).await;
        issuer.mood(|m| change(m));
        tokio::time::sleep(Duration::from_millis(3100)).await;
        assert_eq!((joe.script(page).await.status, joe.open(page).await.status), (401, 302), "{what}");
    }
    issuer.mood(|m| *m = Mood { life: 2, unrenewable: true, ..Mood::default() });
    let mut joe = Browser::new(&running.address);
    joe.sign_in(&issuer, page).await;
    tokio::time::sleep(Duration::from_millis(2100)).await;
    assert_eq!(joe.script(page).await.status, 401);

    // a role that was taken away counts from the renewal
    short(&issuer);
    let mut joe = Browser::new(&running.address);
    joe.sign_in(&issuer, page).await;
    issuer.mood(|m| m.access = json!({"realm_access": {"roles": []}}));
    tokio::time::sleep(Duration::from_millis(3100)).await;
    assert_eq!(joe.script(page).await.status, 403);

    // the issuer does not answer: the session waits for it
    short(&issuer);
    let mut joe = Browser::new(&running.address);
    joe.sign_in(&issuer, page).await;
    issuer.mood(|m| m.down = true);
    tokio::time::sleep(Duration::from_millis(3100)).await;
    assert_eq!(joe.script(page).await.status, 503);
    issuer.mood(|m| *m = Mood::default());
    tokio::time::sleep(Duration::from_millis(2100)).await;
    assert_eq!(joe.script(page).await.status, 200);
    stop(running).await;

    // idle; too old, though used; one session too many
    let running = support::start(config.clone(), &catalogue, settings(&issuer, json!({"signin_idle": 2}))).await;
    let mut joe = Browser::new(&running.address);
    joe.sign_in(&issuer, page).await;
    for _ in 0..3 {
        tokio::time::sleep(Duration::from_millis(1000)).await;
        assert_eq!(joe.script(page).await.status, 200, "each request keeps it open");
    }
    tokio::time::sleep(Duration::from_millis(2100)).await;
    assert_eq!(joe.script(page).await.status, 401);
    stop(running).await;
    let running = support::start(config, &catalogue, settings(&issuer, json!({"signin_max": 2, "signin_sessions": 1}))).await;
    let mut joe = Browser::new(&running.address);
    joe.sign_in(&issuer, page).await;
    let mut late = Browser::new(&running.address);
    assert_eq!(late.sign_in(&issuer, page).await.status, 503);
    tokio::time::sleep(Duration::from_millis(1200)).await;
    assert_eq!(joe.script(page).await.status, 200);
    tokio::time::sleep(Duration::from_millis(1000)).await;
    assert_eq!(joe.script(page).await.status, 401);
    assert_eq!(late.sign_in(&issuer, page).await.status, 302, "there is room again");
    stop(running).await;
}

#[test]
fn a_session_at_an_address_of_an_extension() {
    support::run(a_session_at_an_address_of_an_extension_);
}

async fn a_session_at_an_address_of_an_extension_() {
    let Some((config, catalogue)) = common::installed("signing_letters", common::library("plead")) else { return };
    common::cluster().unwrap().sql("signing_letters", letters::SQL);
    let folder = std::path::PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("signin-letters");
    std::fs::create_dir_all(folder.join("provapi")).unwrap();
    // (a page of the same name is not delivered)
    std::fs::write(folder.join("provapi/letters"), "a page").unwrap();
    let issuer = Issuer::start().await;
    let running = support::start_with(config, &catalogue, settings(&issuer, json!({"pages": folder, "readers": ["joe"], "max_body": 1000})), vec![Arc::new(letters::Letters::default())]).await;
    let mut joe = Browser::new(&running.address);
    const WHO: &str = "/x/provapi/letters/who?q=1";

    // without a session: a page is sent to sign in, a script is refused, and both answers have the headers of the extension
    let script = joe.script(WHO).await;
    assert_eq!((script.status, script.header("Letters-Version"), script.header("Cache-Control"), script.header("Access-Control-Allow-Origin")), (401, Some("1"), Some("no-store"), None));
    let large = "x".repeat(2000);
    assert_eq!(joe.ask("PUT", "/x/provapi/letters/1", &[], &large).await.status, 401);
    let sent = joe.open(WHO).await;
    assert_eq!((sent.status, sent.header("Letters-Version")), (302, Some("1")));
    let back = joe.open(&issuer.person_signs_in(sent.header("Location").unwrap())).await;
    assert_eq!((back.status, back.header("Location")), (302, Some(WHO)), "{}", back.body);

    let who = joe.open(WHO).await;
    assert_eq!((&who.json()["principal"], &who.json()["reader"], &who.json()["open"]), (&json!("joe"), &json!(true), &json!(false)));
    assert_eq!((who.header("Cache-Control"), who.header("X-Frame-Options"), who.header("Letters-Version"), who.header("Access-Control-Allow-Origin")), (Some("private, no-cache"), Some("SAMEORIGIN"), Some("1"), None));
    // what the extension says itself is not said twice
    assert_eq!(joe.open("/x/provapi/letters/headers").await.headers("Cache-Control"), ["max-age=60"]);
    assert_eq!(joe.open("/x/provapi/letters").await.status, 404);

    // a change: from a page of the server only, for a small body and for one that is refused before it is read
    for body in ["a scan", large.as_str()] {
        for origin in [None, Some("https://other.example")] {
            let headers: Vec<(&str, &str)> = origin.map(|origin| ("Origin", origin)).into_iter().collect();
            let refused = joe.ask("PUT", "/x/provapi/letters/1", &headers, body).await;
            assert_eq!((refused.status, refused.header("Letters-Version")), (403, Some("1")), "{origin:?}");
        }
    }
    assert_eq!(joe.ask("PUT", "/x/provapi/letters/1", &[("Origin", PUBLIC)], &large).await.status, 200);
    assert_eq!(joe.open("/x/provapi/letters/1").await.body, large);
    stop(running).await;
}
