//! Where the server answers, and whom: the prefix of its paths, and the bearer token that it checks itself.
//!
//! The tokens are signed here, with keys made for the test (the RSA key of `support/test-signing-key.pk8` signs nothing else; nor is `support/test-issuer-key.pem` used elsewhere),
//! and the issuer's keys are served by a listener of the test. The tests of the check itself need nothing else; those over HTTP
//! need PostgreSQL, and without it they say so and pass.

#[path = "../../provstore/tests/common/mod.rs"]
mod common;
mod support;

use common::driver::bean;
use provstore::descriptor::Template;
use provstore_server::auth::{Bearer, Refusal};
use provstore_server::Config;
use ring::rand::SystemRandom;
use ring::signature::{self, KeyPair};
use serde_json::{json, Value as Json};
use std::collections::BTreeMap;
use std::future::Future;
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use support::{call, TEMPLATE_JSON};
use tokio::io::{AsyncReadExt, AsyncWriteExt};

fn base64url(bytes: &[u8]) -> String {
    const ALPHABET: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    let mut out = String::new();
    for chunk in bytes.chunks(3) {
        let n = (u32::from(chunk[0]) << 16) | (u32::from(*chunk.get(1).unwrap_or(&0)) << 8) | u32::from(*chunk.get(2).unwrap_or(&0));
        for k in 0..=chunk.len() {
            out.push(ALPHABET[((n >> (18 - 6 * k)) & 63) as usize] as char);
        }
    }
    out
}

/// A key that signs tokens, and its public half as the issuer publishes it.
enum Signer {
    Rsa(signature::RsaKeyPair),
    P256(signature::EcdsaKeyPair),
    Ed25519(signature::Ed25519KeyPair),
}

impl Signer {
    fn rsa() -> Signer {
        Signer::Rsa(signature::RsaKeyPair::from_pkcs8(include_bytes!("support/test-signing-key.pk8")).unwrap())
    }
    fn p256() -> Signer {
        let random = SystemRandom::new();
        let made = signature::EcdsaKeyPair::generate_pkcs8(&signature::ECDSA_P256_SHA256_FIXED_SIGNING, &random).unwrap();
        Signer::P256(signature::EcdsaKeyPair::from_pkcs8(&signature::ECDSA_P256_SHA256_FIXED_SIGNING, made.as_ref(), &random).unwrap())
    }
    fn ed25519() -> Signer {
        Signer::Ed25519(signature::Ed25519KeyPair::from_pkcs8(signature::Ed25519KeyPair::generate_pkcs8(&SystemRandom::new()).unwrap().as_ref()).unwrap())
    }

    fn algorithm(&self) -> &'static str {
        match self {
            Signer::Rsa(_) => "RS256",
            Signer::P256(_) => "ES256",
            Signer::Ed25519(_) => "EdDSA",
        }
    }

    fn jwk(&self, kid: &str) -> Json {
        match self {
            Signer::Rsa(pair) => {
                let public = ring::rsa::PublicKeyComponents::<Vec<u8>>::from(pair.public());
                json!({"kty": "RSA", "use": "sig", "alg": "RS256", "kid": kid, "n": base64url(&public.n), "e": base64url(&public.e)})
            }
            Signer::P256(pair) => {
                let point = pair.public_key().as_ref();
                json!({"kty": "EC", "crv": "P-256", "kid": kid, "x": base64url(&point[1..33]), "y": base64url(&point[33..65])})
            }
            Signer::Ed25519(pair) => json!({"kty": "OKP", "crv": "Ed25519", "kid": kid, "x": base64url(pair.public_key().as_ref())}),
        }
    }

    fn sign(&self, message: &[u8]) -> Vec<u8> {
        let random = SystemRandom::new();
        match self {
            Signer::Rsa(pair) => {
                let mut signed = vec![0; pair.public().modulus_len()];
                pair.sign(&signature::RSA_PKCS1_SHA256, &random, message, &mut signed).unwrap();
                signed
            }
            Signer::P256(pair) => pair.sign(&random, message).unwrap().as_ref().to_vec(),
            Signer::Ed25519(pair) => pair.sign(message).as_ref().to_vec(),
        }
    }

    /// A token with this header and these claims, signed.
    fn signed(&self, header: &Json, claims: &Json) -> String {
        let message = format!("{}.{}", base64url(header.to_string().as_bytes()), base64url(claims.to_string().as_bytes()));
        format!("{message}.{}", base64url(&self.sign(message.as_bytes())))
    }

    fn token(&self, kid: &str, claims: &Json) -> String {
        self.signed(&json!({"alg": self.algorithm(), "typ": "JWT", "kid": kid}), claims)
    }
}

fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs()
}

/// The claims of a token for this principal, good for five minutes, with what `more` adds or replaces.
fn claims(principal: &str, more: Json) -> Json {
    let mut claims = json!({"exp": now() + 300, "iat": now(), "iss": "https://issuer.example/realm", "aud": ["account", "store"], "azp": "app", "realm_access": {"roles": ["recorder"]}, "preferred_username": principal});
    claims.as_object_mut().unwrap().extend(more.as_object().unwrap().clone());
    claims
}

fn configuration(settings: Json) -> Config {
    let checked = settings.get("bearer_keys").is_some() || settings.get("bearer_issuer").is_some();
    let mut all = json!({"database": "", "descriptor": "", "listen": "127.0.0.1:0", "access": if checked { "token" } else { "open" }});
    all.as_object_mut().unwrap().extend(settings.as_object().unwrap().clone());
    Config::read(&all.to_string(), &|_| None).unwrap()
}

fn keys_file(name: &str, keys: &Json) -> String {
    let file = std::path::PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join(name);
    std::fs::write(&file, keys.to_string()).unwrap();
    file.to_str().unwrap().to_string()
}

/// What an issuer serves: a body for each path, or nothing (a 500) for a path it does not have; and the paths that were asked.
#[derive(Clone, Default)]
struct Issuer {
    pages: Arc<Mutex<BTreeMap<String, String>>>,
    asked: Arc<Mutex<Vec<String>>>,
}

impl Issuer {
    async fn start() -> (Issuer, String) {
        let issuer = Issuer::default();
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let address = format!("http://{}", listener.local_addr().unwrap());
        let serving = issuer.clone();
        tokio::spawn(async move {
            loop {
                let Ok((mut stream, _)) = listener.accept().await else { break };
                let serving = serving.clone();
                tokio::spawn(async move {
                    let mut head = Vec::new();
                    while !head.windows(4).any(|w| w == b"\r\n\r\n") {
                        let mut chunk = [0u8; 4096];
                        match stream.read(&mut chunk).await {
                            Ok(n) if n > 0 => head.extend_from_slice(&chunk[..n]),
                            _ => return,
                        }
                    }
                    let path = String::from_utf8_lossy(&head).split(' ').nth(1).unwrap_or("").to_string();
                    serving.asked.lock().unwrap().push(path.clone());
                    let page = serving.pages.lock().unwrap().get(&path).cloned();
                    let answer = match page {
                        Some(body) => format!("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}", body.len()),
                        None => "HTTP/1.1 500 Internal Server Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".to_string(),
                    };
                    let _ = stream.write_all(answer.as_bytes()).await;
                    let _ = stream.shutdown().await;
                });
            }
        });
        (issuer, address)
    }

    fn serve(&self, path: &str, body: Option<Json>) {
        let mut pages = self.pages.lock().unwrap();
        match body {
            Some(body) => pages.insert(path.to_string(), body.to_string()),
            None => pages.remove(path),
        };
    }

    fn asked(&self, path: &str) -> usize {
        self.asked.lock().unwrap().iter().filter(|p| *p == path).count()
    }
}

fn status(result: &Result<String, Refusal>) -> u16 {
    match result {
        Ok(_) => 200,
        Err(Refusal::Unauthorized { .. }) => 401,
        Err(Refusal::Forbidden(_)) => 403,
        Err(Refusal::Unavailable(_)) => 503,
    }
}

async fn checked(bearer: &Bearer, token: &str) -> Result<String, Refusal> {
    bearer.check(Some(&format!("Bearer {token}"))).await
}

#[tokio::test(flavor = "multi_thread")]
async fn a_token_is_checked_with_the_keys_of_a_file() {
    let (rsa, ec, ed, stranger) = (Signer::rsa(), Signer::p256(), Signer::ed25519(), Signer::ed25519());
    let file = keys_file("keys-of-a-file.json", &json!({"keys": [rsa.jwk("r"), ec.jwk("c"), ed.jwk("d")]}));
    let bearer = Bearer::new(&configuration(json!({"bearer_keys": file, "bearer_issuer": "https://issuer.example/realm", "bearer_audience": ["store"], "bearer_clients": ["app"], "bearer_role": "recorder"}))).unwrap().unwrap();

    // signed by each kind of key
    assert_eq!(checked(&bearer, &rsa.token("r", &claims("joe", json!({})))).await.unwrap(), "joe");
    assert_eq!(checked(&bearer, &ec.token("c", &claims("ann", json!({})))).await.unwrap(), "ann");
    assert_eq!(checked(&bearer, &ed.token("d", &claims("bob", json!({})))).await.unwrap(), "bob");
    // without the identifier of a key: the one that signed is found
    assert_eq!(checked(&bearer, &ed.signed(&json!({"alg": "EdDSA"}), &claims("bob", json!({})))).await.unwrap(), "bob");
    assert_eq!(bearer.check(Some(&format!("bearer   {} ", rsa.token("r", &claims("joe", json!({})))))).await.unwrap(), "joe");

    // no token, or what is not one
    for header in [None, Some(""), Some("Bearer"), Some("Bearer "), Some("Basic am9lOnNlY3JldA=="), Some("joe")] {
        assert_eq!(bearer.check(header).await, Err(Refusal::Unauthorized { message: "a request carries a bearer token: Authorization: Bearer <token>".into(), given: false }), "{header:?}");
    }
    for token in ["joe", "a.b.c", "e30.e30", "e30.e30.AA.AA", "e30.WzFd.AA"] {
        assert_eq!(checked(&bearer, token).await, Err(Refusal::Unauthorized { message: "the token is not a signed JWT".into(), given: true }), "{token}");
    }

    // a signature that is not of the claims, or not by a key of the file, or by another key than the one named
    let good = rsa.token("r", &claims("joe", json!({})));
    let parts: Vec<&str> = good.split('.').collect();
    let forged = format!("{}.{}.{}", parts[0], base64url(claims("rita", json!({})).to_string().as_bytes()), parts[2]);
    let unsigned = "the token is not signed by a key of the issuer";
    for (token, why) in [(forged, "other claims"), (stranger.token("d", &claims("joe", json!({}))), "a stranger's key"), (ed.token("r", &claims("joe", json!({}))), "the identifier of another key"), (ed.token("x", &claims("joe", json!({}))), "an identifier that no key has")] {
        assert_eq!(checked(&bearer, &token).await, Err(Refusal::Unauthorized { message: unsigned.into(), given: true }), "{why}");
    }
    // an algorithm that is not that of the key; none; a shared secret
    assert_eq!(status(&checked(&bearer, &rsa.signed(&json!({"alg": "PS256", "kid": "r"}), &claims("joe", json!({})))).await), 401);
    for algorithm in ["none", "HS256", "", "rs256"] {
        let token = rsa.signed(&json!({"alg": algorithm, "kid": "r"}), &claims("joe", json!({})));
        assert_eq!(checked(&bearer, &token).await, Err(Refusal::Unauthorized { message: "the token is signed with an algorithm that this server does not accept".into(), given: true }), "{algorithm}");
    }
    let bare = format!("{}.{}.", base64url(json!({"alg": "none"}).to_string().as_bytes()), base64url(claims("joe", json!({})).to_string().as_bytes()));
    assert_eq!(status(&checked(&bearer, &bare).await), 401);

    // signed, but not for here, or not now
    let refused = [
        (json!({"exp": now() - 60}), 401, "the token has expired"),
        (json!({"nbf": now() + 600}), 401, "the token is not valid yet"),
        (json!({"iss": "https://issuer.example/other"}), 401, "the token is of another issuer"),
        (json!({"aud": "account"}), 401, "the token is for another audience"),
        (json!({"azp": "another"}), 403, "the token was issued to a client that this server does not let in"),
        (json!({"realm_access": {"roles": ["reader"]}}), 403, "the token does not have the role recorder"),
        (json!({"preferred_username": ""}), 401, "the token names no principal: it has no claim preferred_username"),
    ];
    for (change, expected, message) in refused {
        let result = checked(&bearer, &rsa.token("r", &claims("joe", change.clone()))).await;
        assert_eq!(status(&result), expected, "{change}");
        assert!(matches!(&result, Err(Refusal::Unauthorized { message: m, given: true }) | Err(Refusal::Forbidden(m)) if m == message), "{change}: {result:?}");
    }

    // a file of keys that is not there, or is not one: the server does not start
    assert!(Bearer::new(&configuration(json!({"bearer_keys": "/nowhere/keys.json"}))).err().unwrap().contains("/nowhere/keys.json"));
    assert!(Bearer::new(&configuration(json!({"bearer_keys": keys_file("no-keys.json", &json!({"keys": []}))}))).err().unwrap().contains("no key"));
    // no check asked
    assert!(Bearer::new(&configuration(json!({}))).unwrap().is_none());
}

#[tokio::test(flavor = "multi_thread")]
async fn the_keys_of_the_issuer_are_fetched_and_fetched_again() {
    let (first, second) = (Signer::ed25519(), Signer::rsa());
    let (issuer, address) = Issuer::start().await;
    let mut bearer = Bearer::new(&configuration(json!({"bearer_keys": format!("{address}/keys")}))).unwrap().unwrap();
    bearer.retry = Duration::from_millis(300);
    let (by_first, by_second) = (first.token("a", &claims("joe", json!({}))), second.token("b", &claims("ann", json!({}))));

    // the issuer does not answer: no token can be checked, which is not the fault of who asks; asked once, not at each request
    for _ in 0..5 {
        assert_eq!(checked(&bearer, &by_first).await, Err(Refusal::Unavailable("the keys to check a token with could not be fetched from the issuer".into())));
    }
    assert_eq!(issuer.asked("/keys"), 1);
    // a request without a token is refused as such, and the issuer is not asked for it
    assert_eq!(status(&bearer.check(None).await), 401);
    assert_eq!(issuer.asked("/keys"), 1);

    // the issuer answers: asked again after a while, and the token is checked
    issuer.serve("/keys", Some(json!({"keys": [first.jwk("a")]})));
    tokio::time::sleep(Duration::from_millis(350)).await;
    assert_eq!(checked(&bearer, &by_first).await.unwrap(), "joe");
    assert_eq!(checked(&bearer, &by_first).await.unwrap(), "joe");
    assert_eq!(issuer.asked("/keys"), 2);

    // the issuer changes its key: a token of the new one makes the server fetch the keys again, though not at each request
    issuer.serve("/keys", Some(json!({"keys": [second.jwk("b")]})));
    assert_eq!(status(&checked(&bearer, &by_second).await), 401);
    assert_eq!(status(&checked(&bearer, &by_second).await), 401);
    assert_eq!(issuer.asked("/keys"), 2);
    tokio::time::sleep(Duration::from_millis(350)).await;
    let together = futures(&bearer, &by_second, 8).await;
    assert!(together.iter().all(|r| r.as_deref() == Ok("ann")), "{together:?}");
    assert_eq!(issuer.asked("/keys"), 3, "one fetch for the requests that came together");
    // the key that the issuer no longer has signs nothing any more
    assert_eq!(status(&checked(&bearer, &by_first).await), 401);

    // the issuer goes away: the keys fetched before are kept
    issuer.serve("/keys", None);
    tokio::time::sleep(Duration::from_millis(350)).await;
    assert_eq!(status(&checked(&bearer, &by_first).await), 401);
    assert_eq!(issuer.asked("/keys"), 4);
    assert_eq!(checked(&bearer, &by_second).await.unwrap(), "ann");

    // keys that could not be fetched again are kept for a time, and no longer
    let mut ageing = Bearer::new(&configuration(json!({"bearer_keys": format!("{address}/ageing"), "bearer_keys_refresh": 0}))).unwrap().unwrap();
    (ageing.retry, ageing.max_age) = (Duration::from_millis(0), Duration::from_millis(400));
    issuer.serve("/ageing", Some(json!({"keys": [first.jwk("a")]})));
    assert_eq!(checked(&ageing, &by_first).await.unwrap(), "joe");
    issuer.serve("/ageing", None);
    assert_eq!(checked(&ageing, &by_first).await.unwrap(), "joe");
    tokio::time::sleep(Duration::from_millis(450)).await;
    assert_eq!(checked(&ageing, &by_first).await, Err(Refusal::Unavailable("the keys to check a token with are too old, and could not be fetched again from the issuer".into())));
    issuer.serve("/ageing", Some(json!({"keys": [first.jwk("a")]})));
    assert_eq!(checked(&ageing, &by_first).await.unwrap(), "joe");

    // keys that are old are fetched again, whatever the token
    let mut renewing = Bearer::new(&configuration(json!({"bearer_keys": format!("{address}/renewed"), "bearer_keys_refresh": 0}))).unwrap().unwrap();
    renewing.retry = Duration::from_millis(0);
    issuer.serve("/renewed", Some(json!({"keys": [first.jwk("a")]})));
    for _ in 0..3 {
        assert_eq!(checked(&renewing, &by_first).await.unwrap(), "joe");
    }
    assert_eq!(issuer.asked("/renewed"), 3);
}

async fn futures(bearer: &Bearer, token: &str, count: usize) -> Vec<Result<String, Refusal>> {
    let mut all = Vec::new();
    let pending: Vec<_> = (0..count).map(|_| checked(bearer, token)).collect();
    // (polled in turn: the first fetches, the others wait for it)
    let mut pending: Vec<_> = pending.into_iter().map(Box::pin).collect();
    std::future::poll_fn(|context| {
        pending.retain_mut(|future| match future.as_mut().poll(context) {
            std::task::Poll::Ready(result) => {
                all.push(result);
                false
            }
            std::task::Poll::Pending => true,
        });
        if pending.is_empty() {
            std::task::Poll::Ready(())
        } else {
            std::task::Poll::Pending
        }
    })
    .await;
    all
}

#[tokio::test(flavor = "multi_thread")]
async fn the_issuer_says_where_its_keys_are() {
    let signer = Signer::p256();
    let (issuer, address) = Issuer::start().await;
    issuer.serve("/realm/.well-known/openid-configuration", Some(json!({"issuer": format!("{address}/realm"), "jwks_uri": format!("{address}/realm/certs")})));
    issuer.serve("/realm/certs", Some(json!({"keys": [signer.jwk("k")]})));
    let bearer = Bearer::new(&configuration(json!({"bearer_issuer": format!("{address}/realm")}))).unwrap().unwrap();
    assert_eq!(checked(&bearer, &signer.token("k", &claims("joe", json!({"iss": format!("{address}/realm")})))).await.unwrap(), "joe");
    assert_eq!((issuer.asked("/realm/.well-known/openid-configuration"), issuer.asked("/realm/certs")), (1, 1));
    // a token of another issuer, though signed by the key
    assert_eq!(status(&checked(&bearer, &signer.token("k", &claims("joe", json!({})))).await), 401);

    // what answers at the issuer's address says that it is another issuer: its keys are not taken
    issuer.serve("/other/.well-known/openid-configuration", Some(json!({"issuer": format!("{address}/realm"), "jwks_uri": format!("{address}/realm/certs")})));
    let other = Bearer::new(&configuration(json!({"bearer_issuer": format!("{address}/other")}))).unwrap().unwrap();
    assert_eq!(status(&checked(&other, &signer.token("k", &claims("joe", json!({"iss": format!("{address}/other")})))).await), 503);
    assert_eq!(issuer.asked("/realm/certs"), 1);
}

/// An issuer over HTTPS, on `localhost`, whose certificate is signed by `support/test-authority.pem`: its address, and how many
/// requests it answered (a connection that the client gave up is not one).
fn secure_issuer(keys: Json) -> (String, Arc<Mutex<usize>>) {
    use rustls::pki_types::{pem::PemObject, CertificateDer, PrivateKeyDer};
    use std::io::{Read, Write};
    let certificate = CertificateDer::from_pem_slice(include_bytes!("support/test-issuer.pem")).unwrap();
    let key = PrivateKeyDer::from_pem_slice(include_bytes!("support/test-issuer-key.pem")).unwrap();
    #[allow(deprecated)]
    let provider = rustls::crypto::ring::default_provider();
    let tls = Arc::new(rustls::ServerConfig::builder_with_provider(provider.into()).with_safe_default_protocol_versions().unwrap().with_no_client_auth().with_single_cert(vec![certificate], key).unwrap());
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let address = format!("https://localhost:{}", listener.local_addr().unwrap().port());
    let (issuer, answered) = (address.clone(), Arc::new(Mutex::new(0)));
    let counted = answered.clone();
    std::thread::spawn(move || {
        for stream in listener.incoming().flatten() {
            let mut stream = rustls::StreamOwned::new(rustls::ServerConnection::new(tls.clone()).unwrap(), stream);
            let mut head = Vec::new();
            while !head.windows(4).any(|w| w == b"\r\n\r\n") {
                let mut chunk = [0u8; 4096];
                match stream.read(&mut chunk) {
                    Ok(n) if n > 0 => head.extend_from_slice(&chunk[..n]),
                    _ => break,
                }
            }
            if head.is_empty() {
                continue;
            }
            *counted.lock().unwrap() += 1;
            let body = if head.starts_with(b"GET /keys ") { keys.to_string() } else { json!({"issuer": issuer, "jwks_uri": format!("{issuer}/keys")}).to_string() };
            let _ = write!(stream, "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}", body.len());
            stream.conn.send_close_notify();
            let _ = stream.flush();
        }
    });
    (address, answered)
}

#[tokio::test(flavor = "multi_thread")]
async fn an_issuer_whose_certificate_is_of_a_private_authority_is_trusted_when_the_configuration_names_it() {
    let support = |name: &str| format!("{}/tests/support/{name}", env!("CARGO_MANIFEST_DIR"));
    let signer = Signer::ed25519();
    let (address, answered) = secure_issuer(json!({"keys": [signer.jwk("k")]}));
    let token = signer.token("k", &claims("joe", json!({"iss": address})));

    // the authority not named, or another named: the issuer is not believed, and is asked nothing
    for settings in [json!({"bearer_issuer": address}), json!({"bearer_issuer": address, "bearer_ca": support("test-other-authority.pem")})] {
        let bearer = Bearer::new(&configuration(settings.clone())).unwrap().unwrap();
        assert_eq!(status(&checked(&bearer, &token).await), 503, "{settings}");
    }
    assert_eq!(*answered.lock().unwrap(), 0);

    // the authority named, alone or among others: both the issuer's configuration and its keys are fetched
    let several = std::path::PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join("authorities.pem");
    std::fs::write(&several, format!("{}\n{}", include_str!("support/test-other-authority.pem"), include_str!("support/test-authority.pem"))).unwrap();
    for file in [support("test-authority.pem"), several.to_str().unwrap().to_string()] {
        let bearer = Bearer::new(&configuration(json!({"bearer_issuer": address, "bearer_ca": file}))).unwrap().unwrap();
        assert_eq!(checked(&bearer, &token).await.unwrap(), "joe", "{file}");
    }
    assert_eq!(*answered.lock().unwrap(), 4);
    let bearer = Bearer::new(&configuration(json!({"bearer_keys": format!("{address}/keys"), "bearer_ca": support("test-authority.pem")}))).unwrap().unwrap();
    assert_eq!(checked(&bearer, &token).await.unwrap(), "joe");
    // the certificate is of localhost: the same server by another name is not believed
    let bearer = Bearer::new(&configuration(json!({"bearer_keys": format!("{}/keys", address.replace("localhost", "127.0.0.1")), "bearer_ca": support("test-authority.pem")}))).unwrap().unwrap();
    assert_eq!(status(&checked(&bearer, &token).await), 503);

    // a file that is not there, or has no certificate: the server does not start
    for (file, said) in [("/nowhere/ca.pem".to_string(), "/nowhere/ca.pem"), (support("test-issuer-key.pem"), "no certificate in PEM")] {
        let refused = Bearer::new(&configuration(json!({"bearer_issuer": address, "bearer_ca": file}))).err().unwrap();
        assert!(refused.contains(said), "{refused}");
    }
}

#[test]
fn the_paths_are_under_the_prefix_that_the_configuration_names() {
    support::run(the_paths_are_under_the_prefix_that_the_configuration_names_);
}

async fn the_paths_are_under_the_prefix_that_the_configuration_names_() {
    let Some((config, catalogue)) = common::installed("prefixed", common::library("plead")) else { return };
    let (fqn, simple) = catalogue.templates.iter().find_map(|(fqn, t)| if let Template::Simple(s) = t { Some((fqn.clone(), s)) } else { None }).unwrap();
    let headers = [("Content-Type", TEMPLATE_JSON), ("Accept", TEMPLATE_JSON)];
    // (written with a slash at its end, which is not part of it)
    let mut running = support::start(config.clone(), &catalogue, configuration(json!({"path_prefix": "/x/provapi/", "public_url": "https://store.example"}))).await;
    let address = running.address.clone();

    let answer = call(&address, "POST", "/x/provapi/statements", &headers, &bean(&fqn, simple, 1, false).to_string()).await;
    assert_eq!(answer.status, 200, "{}", answer.body);
    let id = answer.json()[0]["ID"].as_i64().unwrap();
    // the address of the record is where the record is read: what the configuration says it starts with, the prefix, the path
    assert_eq!(call(&address, "GET", &format!("/x/provapi/template/{fqn}/{id}.csv"), &[], "").await.status, 200);
    assert_eq!(answer.header("Location"), Some(format!("https://store.example/x/provapi/template/{fqn}/{id}").as_str()));
    for path in [format!("/template/{fqn}/{id}.csv"), format!("/hash/template/{fqn}/{id}"), format!("/rehash/template/{fqn}/{id}"), format!("/record/{fqn}/{id}"), "/query/list-of-queries".to_string(), format!("/mentioning/activity/{id}?limit=3")] {
        let under = call(&address, "GET", &format!("/x/provapi{path}"), &[], "").await;
        assert_eq!(under.status, 200, "{path}: {}", under.body);
        let outside = call(&address, "GET", &path, &[], "").await;
        assert_eq!((outside.status, outside.body.as_str()), (404, "not found"), "{path}");
    }
    assert_eq!(call(&address, "POST", "/statements", &headers, &bean(&fqn, simple, 2, false).to_string()).await.status, 404);
    // another method under the prefix is another method; another prefix, or part of this one, is nothing
    assert_eq!(call(&address, "GET", "/x/provapi/statements", &[], "").await.status, 405);
    for path in ["/x/provapi", "/x/provapi/", "/x", "/x/provapix/health", "/y/provapi/health", "/provapi/health", "/x/provapi/x/provapi/health", "/"] {
        assert_eq!(call(&address, "GET", path, &[], "").await.status, 404, "{path}");
    }
    // the health of the server: under the prefix, and at the root
    for path in ["/x/provapi/health", "/health", "/x//provapi/health"] {
        let health = call(&address, "GET", path, &[], "").await;
        assert_eq!((health.status, health.json()["status"].as_str()), (200, Some("ok")), "{path}");
    }
    running.stop().await;

    // no prefix: the paths at the root, as before
    let mut running = support::start(config, &catalogue, configuration(json!({}))).await;
    assert_eq!(call(&running.address, "GET", &format!("/template/{fqn}/{id}.csv"), &[], "").await.status, 200);
    assert_eq!(call(&running.address, "GET", &format!("/x/provapi/template/{fqn}/{id}.csv"), &[], "").await.status, 404);
    running.stop().await;
}

#[test]
fn a_request_is_by_the_principal_of_its_token_or_is_refused() {
    support::run(a_request_is_by_the_principal_of_its_token_or_is_refused_);
}

async fn a_request_is_by_the_principal_of_its_token_or_is_refused_() {
    let Some((config, catalogue)) = common::installed("bearers", common::library("plead")) else { return };
    let (fqn, simple) = catalogue.templates.iter().find_map(|(fqn, t)| if let Template::Simple(s) = t { Some((fqn.clone(), s)) } else { None }).unwrap();
    let signer = Signer::rsa();
    let file = keys_file("keys-over-http.json", &signer.jwk("r"));
    let settings = json!({"bearer_keys": file, "bearer_issuer": "https://issuer.example/realm", "bearer_role": "recorder", "path_prefix": "/x/provapi"});
    let mut running = support::start(config, &catalogue, configuration(settings)).await;
    let address = running.address.clone();
    let bearer = |principal: &str, more: Json| format!("Bearer {}", signer.token("r", &claims(principal, more)));
    let (joe, ann) = (bearer("joe", json!({})), bearer("ann", json!({})));
    let record = format!("/x/provapi{}", "/template/");

    // recorded by the principal of the token, whatever another header says
    let answer = call(&address, "POST", "/x/provapi/statements", &[("Content-Type", TEMPLATE_JSON), ("Accept", TEMPLATE_JSON), ("Authorization", &joe), ("X-Principal", "ann"), ("X-Forwarded-User", "ann")], &bean(&fqn, simple, 1, false).to_string()).await;
    assert_eq!(answer.status, 200, "{}", answer.body);
    let id = answer.json()[0]["ID"].as_i64().unwrap();
    let owner: String = common::client("bearers").await.query_one("SELECT principal FROM record_index WHERE table_name = $1 AND key = $2", &[&simple.name, &(id as i32)]).await.unwrap().get(0);
    assert_eq!(owner, "joe");
    // read by that principal, and not by another, who has a token as good
    assert!(!call(&address, "GET", &format!("{record}{fqn}/{id}.csv"), &[("authorization", &joe)], "").await.body.is_empty());
    let by_ann = call(&address, "GET", &format!("{record}{fqn}/{id}.csv"), &[("Authorization", &ann)], "").await;
    assert_eq!((by_ann.status, by_ann.body.as_str()), (200, ""));

    // no token: refused, and told what is asked
    for path in [format!("{record}{fqn}/{id}.csv"), "/x/provapi/query/list-of-queries".to_string(), "/x/provapi/nothing".to_string()] {
        let refused = call(&address, "GET", &path, &[("X-Principal", "joe")], "").await;
        assert_eq!((refused.status, refused.header("WWW-Authenticate"), refused.header("Content-Type")), (401, Some("Bearer"), Some("application/json")), "{path}");
        assert_eq!(refused.json(), json!({"error": "unauthorized", "message": "a request carries a bearer token: Authorization: Bearer <token>"}));
    }
    let unrecorded = call(&address, "POST", "/x/provapi/statements", &[("Content-Type", TEMPLATE_JSON), ("Accept", TEMPLATE_JSON)], &bean(&fqn, simple, 2, false).to_string()).await;
    assert_eq!(unrecorded.status, 401);
    // a token that is not valid, and one that is but has not the role
    let expired = call(&address, "GET", &format!("{record}{fqn}/{id}.csv"), &[("Authorization", &bearer("joe", json!({"exp": now() - 3600})))], "").await;
    assert_eq!((expired.status, expired.header("WWW-Authenticate")), (401, Some("Bearer error=\"invalid_token\"")));
    assert_eq!(expired.json(), json!({"error": "unauthorized", "message": "the token has expired"}));
    let reader = call(&address, "GET", &format!("{record}{fqn}/{id}.csv"), &[("Authorization", &bearer("joe", json!({"realm_access": {"roles": []}})))], "").await;
    assert_eq!((reader.status, reader.header("WWW-Authenticate")), (403, None));
    assert_eq!(reader.json(), json!({"error": "forbidden", "message": "the token does not have the role recorder"}));
    let count: i64 = common::client("bearers").await.query_one(&format!("SELECT count(*) FROM {}", simple.name), &[]).await.unwrap().get(0);
    assert_eq!(count, 1, "what was refused recorded nothing");

    // the health of the server is said without a token, under the prefix and at the root; outside the prefix nothing is, token or not
    for path in ["/x/provapi/health", "/health"] {
        assert_eq!(call(&address, "GET", path, &[], "").await.status, 200, "{path}");
    }
    assert_eq!(call(&address, "GET", &format!("/template/{fqn}/{id}.csv"), &[("Authorization", &joe)], "").await.status, 404);
    running.stop().await;
}
