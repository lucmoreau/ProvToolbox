//! The sessions of the people who signed in, in memory only: a browser has a name for its session, and nothing else of it.

use crate::auth::{self, Bearer, Refusal};
use crate::issuer::{Failure, Issuer, Tokens};
use ring::digest::{digest, SHA256};
use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

/// The sessions that one person may have at once: more, and the oldest ends.
const OF_ONE_PERSON: usize = 20;
/// The seconds before its end at which a token is renewed.
const EARLY: u64 = 30;
/// After the issuer did not answer, the time in which it is not asked again for the same session.
const PAUSE: Duration = Duration::from_secs(2);

type Id = [u8; 32];

fn id(name: &str) -> Id {
    digest(&SHA256, name.as_bytes()).as_ref().try_into().expect("a digest of 32 bytes")
}

/// The tokens of a session, and when the access token is to be renewed.
struct Held {
    tokens: Tokens,
    renew_at: u64,
    failed: Option<Instant>,
}

fn held(tokens: Tokens) -> Held {
    // (what the token says of its end; the check decides whether it is good)
    let expiry = tokens.access.split('.').nth(1).and_then(auth::object).and_then(|claims| claims.get("exp").and_then(|e| e.as_f64())).map_or(0, |e| e as u64);
    let left = expiry.saturating_sub(auth::now());
    Held { tokens, renew_at: expiry.saturating_sub(EARLY.min(left / 2)), failed: None }
}

pub struct Session {
    pub principal: String,
    /// The person, for the issuer.
    subject: String,
    made: Instant,
    used: Mutex<Instant>,
    held: tokio::sync::Mutex<Held>,
}

pub struct Sessions {
    idle: Duration,
    max: Duration,
    limit: usize,
    open: Mutex<HashMap<Id, Arc<Session>>>,
}

impl Sessions {
    pub fn new(idle: u64, max: u64, limit: usize) -> Sessions {
        Sessions { idle: Duration::from_secs(idle), max: Duration::from_secs(max), limit, open: Mutex::default() }
    }

    fn ended(&self, session: &Session) -> bool {
        session.made.elapsed() >= self.max || session.used.lock().unwrap().elapsed() >= self.idle
    }

    /// The seconds after which a session ends if nothing is asked by it.
    pub fn left(&self, session: &Session) -> u64 {
        self.idle.saturating_sub(session.used.lock().unwrap().elapsed()).min(self.max.saturating_sub(session.made.elapsed())).as_secs()
    }

    /// Opens a session under this name; `false` if there are too many.
    pub fn open(&self, name: &str, principal: String, subject: String, tokens: Tokens) -> bool {
        let mut open = self.open.lock().unwrap();
        open.retain(|_, session| !self.ended(session));
        let mut theirs: Vec<(Instant, Id)> = open.iter().filter(|(_, s)| s.subject == subject).map(|(id, s)| (s.made, *id)).collect();
        theirs.sort();
        if theirs.len() >= OF_ONE_PERSON {
            open.remove(&theirs[0].1);
        }
        if open.len() >= self.limit {
            log::warn!("a sign-in refused: {} sessions are open, as many as signin_sessions allows", open.len());
            return false;
        }
        let now = Instant::now();
        open.insert(id(name), Arc::new(Session { principal, subject, made: now, used: Mutex::new(now), held: tokio::sync::Mutex::new(held(tokens)) }));
        log::info!("a session opened; {} open", open.len());
        true
    }

    /// The session of this name, if there is one that has not ended.
    pub fn find(&self, name: &str) -> Option<Arc<Session>> {
        let id = id(name);
        let session = self.open.lock().unwrap().get(&id).cloned()?;
        if self.ended(&session) {
            self.end(name, "it is over");
            return None;
        }
        Some(session)
    }

    /// Ends the session of this name; its ID token, if it had one, by which the issuer knows what to end.
    pub async fn close(&self, name: &str) -> Option<String> {
        let session = self.end(name, "signed out")?;
        let held = session.held.lock().await;
        held.tokens.id.clone()
    }

    fn end(&self, name: &str, why: &str) -> Option<Arc<Session>> {
        let mut open = self.open.lock().unwrap();
        let session = open.remove(&id(name))?;
        log::info!("a session ended: {why}; {} open", open.len());
        Some(session)
    }

    /// Who asks, by the session of this name: its access token is renewed if it is about to end, and passes the check of any bearer
    /// token. Nothing if there is no such session, or if it ends here.
    pub async fn check(&self, name: &str, bearer: &Bearer, issuer: &Issuer) -> Result<Option<String>, Refusal> {
        let Some(session) = self.find(name) else { return Ok(None) };
        let (token, unanswered) = {
            // one renewal at a time; a request that waited for another's finds the token renewed
            let mut held = session.held.lock().await;
            let mut unanswered = held.failed.is_some_and(|at| at.elapsed() < PAUSE);
            if auth::now() >= held.renew_at && !unanswered {
                // (the session may have ended while this request waited)
                if self.find(name).is_none() {
                    return Ok(None);
                }
                match self.renewed(&session, &held.tokens, bearer, issuer).await {
                    Ok(renewed) => *held = renewed,
                    Err(Failure::Refused(why)) => {
                        self.end(name, &why);
                        return Ok(None);
                    }
                    Err(Failure::Unavailable(why)) => {
                        log::warn!("a session was not renewed, the issuer not answering: {why}");
                        held.failed = Some(Instant::now());
                        unanswered = true;
                    }
                }
            }
            (held.tokens.access.clone(), unanswered)
        };
        match bearer.check_token(&token).await {
            Ok(principal) => {
                *session.used.lock().unwrap() = Instant::now();
                Ok(Some(principal))
            }
            // the token is over: for want of an answer the session waits, else it ends
            Err(Refusal::Unauthorized { .. }) if unanswered => Err(Refusal::Unavailable("the issuer does not answer, and the session could not be renewed".into())),
            Err(Refusal::Unauthorized { message, .. }) => {
                self.end(name, &message);
                Ok(None)
            }
            Err(refused) => Err(refused),
        }
    }

    async fn renewed(&self, session: &Session, tokens: &Tokens, bearer: &Bearer, issuer: &Issuer) -> Result<Held, Failure> {
        let Some(refresh) = &tokens.refresh else { return Err(Failure::Refused("its token is over, and there is none to renew it".into())) };
        let mut new = issuer.tokens(vec![("grant_type", "refresh_token".into()), ("refresh_token", refresh.clone())]).await?;
        // of the same person, still: what is refused of the token otherwise is said by its check, at each request
        let claims = bearer.signed_claims(&new.access).await.map_err(|refused| match refused {
            Refusal::Unavailable(message) => Failure::Unavailable(message),
            Refusal::Unauthorized { message, .. } | Refusal::Forbidden(message) => Failure::Refused(message),
        })?;
        let same_principal = !matches!(bearer.claims(&claims, auth::now()), Ok(principal) if principal != session.principal);
        if claims.get("sub").and_then(|s| s.as_str()) != Some(session.subject.as_str()) || !same_principal {
            return Err(Failure::Refused("the renewed token is of somebody else".into()));
        }
        // (what the issuer does not give again stays)
        new.refresh = new.refresh.or_else(|| tokens.refresh.clone());
        new.id = new.id.or_else(|| tokens.id.clone());
        Ok(held(new))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tokens() -> Tokens {
        Tokens { access: "a".into(), refresh: None, id: Some("i".into()) }
    }

    #[tokio::test]
    async fn sessions_end_and_are_limited() {
        let sessions = Sessions::new(3600, 3600, 2);
        assert!(sessions.open("a", "joe".into(), "1".into(), tokens()) && sessions.open("b", "ann".into(), "2".into(), tokens()));
        assert!(!sessions.open("c", "zoe".into(), "3".into(), tokens()), "one too many");
        assert_eq!(sessions.find("a").unwrap().principal, "joe");
        assert_eq!(sessions.close("a").await.as_deref(), Some("i"));
        assert!(sessions.find("a").is_none() && sessions.close("a").await.is_none());
        assert!(sessions.open("c", "zoe".into(), "3".into(), tokens()), "there is room again");

        // of one person, the oldest gives way
        let sessions = Sessions::new(3600, 3600, 1000);
        for n in 0..=OF_ONE_PERSON {
            assert!(sessions.open(&n.to_string(), "joe".into(), "1".into(), tokens()));
        }
        assert!(sessions.find("0").is_none() && sessions.find("1").is_some() && sessions.find(&OF_ONE_PERSON.to_string()).is_some());

        // idle, or too old: gone, and room is made
        for (idle, max) in [(0, 3600), (3600, 0)] {
            let sessions = Sessions::new(idle, max, 1);
            assert!(sessions.open("a", "joe".into(), "1".into(), tokens()) && sessions.find("a").is_none());
            assert!(sessions.open("a", "joe".into(), "1".into(), tokens()) && sessions.open("b", "ann".into(), "2".into(), tokens()));
        }
    }
}
