//! The explanation of a record, asked of a program of the deployment: the explainer.
//!
//! The server writes no sentence. It reads the record under the rights of the caller, hands it to the explainer that the
//! configuration names (`POST <explainer>/explain`), and passes the answer on. The explainer needs no access to the store, and
//! is told neither who asks nor their token. Whatever it does, or does not do, recording and reading go on: a call takes no
//! connection to the database, is given a limited time, and only so many are under way at once.

use crate::Config;
use serde_json::{json, Value as Json};
use std::io::Read;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::sync::{OwnedSemaphorePermit, Semaphore};

/// The header by which a caller of the Java service says which explanation it wants: handed on as it is.
pub const EXPLANATION_HEADER: &str = "Accept-PROV-explanation";
/// How long the explainer is given to say that it is there.
const HEALTH_TIMEOUT: Duration = Duration::from_secs(2);
/// What the explainer said of its health is asked again after this time...
const HEALTH_FRESH: Duration = Duration::from_secs(10);
/// ... and is not repeated after this one.
const HEALTH_KEPT: Duration = Duration::from_secs(300);

/// What the explainer last said of its health, and when.
#[derive(Default)]
struct Health {
    said: Mutex<Option<(Instant, bool)>>,
    asking: AtomicBool,
}

/// An explanation, as the explainer wrote it.
#[derive(Debug, Clone, PartialEq)]
pub struct Explanation {
    pub content_type: String,
    pub body: Vec<u8>,
}

/// Why there is no explanation.
#[derive(Debug, Clone, PartialEq)]
pub enum Failure {
    /// The explainer does not write what the caller accepts: 406.
    NotAcceptable,
    /// The explainer cannot explain this record (422), or failed on it (500), for the log: 500, as asking again would not help.
    NotExplained(String),
    /// Everything else, for the log: it says nothing of what the records hold. 503.
    Unavailable(String),
}

impl From<String> for Failure {
    fn from(reason: String) -> Failure {
        Failure::Unavailable(reason)
    }
}

/// The program that explains records.
pub struct Explainer {
    base: String,
    timeout: Duration,
    max_answer: u64,
    /// The digest of the descriptor's file: an explainer that was built from another refuses to explain.
    descriptor: String,
    agent: ureq::Agent,
    calls: Arc<Semaphore>,
    health: Arc<Health>,
}

/// `sha256:` and the digest of these bytes, in hexadecimal.
fn digest(bytes: &[u8]) -> String {
    let digest = ring::digest::digest(&ring::digest::SHA256, bytes);
    format!("sha256:{}", digest.as_ref().iter().map(|b| format!("{b:02x}")).collect::<String>())
}

impl Explainer {
    /// The explainer that the configuration names, if it names one; an error if the descriptor cannot be read.
    pub fn new(config: &Config) -> Result<Option<Explainer>, String> {
        let Some(base) = &config.explainer else { return Ok(None) };
        let descriptor = config.descriptor_text()?;
        let timeout = Duration::from_secs(config.explainer_timeout);
        // (no redirection is followed: a record goes where the configuration says, and nowhere else. And no connection is kept:
        // one that the explainer has closed meanwhile would fail a call that is not tried again)
        let agent = ureq::AgentBuilder::new().timeout(timeout).redirects(0).max_idle_connections(0).build();
        Ok(Some(Explainer { base: base.clone(), timeout, max_answer: config.explainer_max_answer as u64, descriptor: digest(descriptor.as_bytes()), agent, calls: Arc::new(Semaphore::new(config.explainer_calls)), health: Arc::default() }))
    }

    /// The leave to make a call; none if as many as may be are under way.
    pub fn leave(&self) -> Option<OwnedSemaphorePermit> {
        self.calls.clone().try_acquire_owned().ok()
    }

    /// Asks, once, for the explanation of a record: `asked` says which it is and what it holds.
    pub async fn explain(&self, leave: OwnedSemaphorePermit, mut asked: Json, accept: Option<&str>, explanation: Option<&str>) -> Result<Explanation, Failure> {
        asked["descriptor"] = json!(self.descriptor);
        let body = asked.to_string();
        let mut request = self.agent.post(&format!("{}/explain", self.base)).set("Content-Type", "application/json");
        if let Some(accept) = accept {
            request = request.set("Accept", accept);
        }
        if let Some(explanation) = explanation {
            request = request.set(EXPLANATION_HEADER, explanation);
        }
        let max_answer = self.max_answer;
        let call = tokio::task::spawn_blocking(move || {
            // (the leave ends with the call itself, not with the wait for it)
            let _leave = leave;
            let response = match request.send_string(&body) {
                Ok(response) => response,
                Err(ureq::Error::Status(409, _)) => return Err("the explainer has another descriptor than this server (409)".to_string().into()),
                Err(ureq::Error::Status(406, _)) => return Err(Failure::NotAcceptable),
                Err(ureq::Error::Status(status @ (422 | 500), _)) => return Err(Failure::NotExplained(format!("the explainer answered {status}"))),
                Err(ureq::Error::Status(status, _)) => return Err(format!("the explainer answered {status}").into()),
                Err(ureq::Error::Transport(e)) => return Err(format!("the explainer did not answer: {}", e.kind()).into()),
            };
            if response.status() != 200 {
                return Err(format!("the explainer answered {}", response.status()).into());
            }
            let content_type = response.header("content-type").unwrap_or("application/octet-stream").to_string();
            let mut body = Vec::new();
            response.into_reader().take(max_answer + 1).read_to_end(&mut body).map_err(|e| format!("the explainer's answer was cut: {}", e.kind()))?;
            if body.len() as u64 > max_answer {
                return Err(format!("the explainer's answer is of more than {max_answer} bytes").into());
            }
            Ok(Explanation { content_type, body })
        });
        // (the agent's own limit of time does not cover the look-up of the explainer's name)
        match tokio::time::timeout(self.timeout, call).await {
            Ok(Ok(answer)) => answer,
            Ok(Err(e)) => Err(format!("the call of the explainer failed: {e}").into()),
            Err(_) => Err("the explainer did not answer in time".to_string().into()),
        }
    }

    /// Whether the explainer answers `GET <explainer>/health` by 200, as last known: `ok`, `unavailable`, or `unknown` when it has
    /// not been asked lately. Does not wait: it is asked meanwhile, for the next time.
    pub fn health(&self) -> &'static str {
        let said = *self.health.said.lock().unwrap_or_else(|e| e.into_inner());
        if !said.is_some_and(|(when, _)| when.elapsed() < HEALTH_FRESH) && !self.health.asking.swap(true, Ordering::SeqCst) {
            let (health, request) = (self.health.clone(), self.agent.get(&format!("{}/health", self.base)).timeout(HEALTH_TIMEOUT));
            tokio::task::spawn_blocking(move || {
                let well = request.call().is_ok_and(|response| response.status() == 200);
                *health.said.lock().unwrap_or_else(|e| e.into_inner()) = Some((Instant::now(), well));
                health.asking.store(false, Ordering::SeqCst);
            });
        }
        match said {
            Some((when, well)) if when.elapsed() < HEALTH_KEPT => if well { "ok" } else { "unavailable" },
            _ => "unknown",
        }
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn a_digest_is_that_of_the_bytes() {
        assert_eq!(super::digest(b"abc"), "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
}
