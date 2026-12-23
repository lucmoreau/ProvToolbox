//! The store, for a program that is not asynchronous: each call waits for its answer.
//!
//! Not to be used from inside an asynchronous task: there, use [`crate::Store`].

use crate::descriptor::Catalogue;
use crate::error::{Error, Result};
use crate::store::{Recorded, StoreConfig, Submission};
use provstore_api::{BoxError, Recorder, TemplateInput};
use serde_json::Value as Json;
use std::sync::Arc;

/// A provenance store whose calls block. Cheap to clone; to be shared between threads.
#[derive(Clone)]
pub struct Store {
    runtime: Arc<tokio::runtime::Runtime>,
    store: crate::Store,
}

impl Store {
    /// Opens the store; see [`crate::Store::connect`].
    pub fn connect(config: StoreConfig, catalogue: Catalogue) -> Result<Store> {
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .thread_name("provstore")
            .build()
            .map_err(|e| Error::Database { sqlstate: None, message: format!("the store's threads cannot be started: {e}") })?;
        let store = runtime.block_on(crate::Store::connect(config, catalogue))?;
        Ok(Store { runtime: Arc::new(runtime), store })
    }

    pub fn catalogue(&self) -> &Catalogue {
        self.store.catalogue()
    }

    /// The asynchronous store behind this one.
    pub fn asynchronous(&self) -> &crate::Store {
        &self.store
    }

    pub fn record_json(&self, bean: &Json, submission: &Submission) -> Result<Recorded<Json>> {
        self.runtime.block_on(self.store.record_json(bean, submission))
    }

    pub fn record<I: TemplateInput>(&self, inputs: &I, submission: &Submission) -> Result<Recorded<I::Outputs>> {
        self.runtime.block_on(self.store.record(inputs, submission))
    }

    /// Several beans in one transaction: all are recorded, or none.
    pub fn record_all_json(&self, beans: &[Json], submission: &Submission) -> Result<Vec<Recorded<Json>>> {
        self.runtime.block_on(async {
            let mut transaction = self.store.begin().await?;
            let mut recorded = Vec::with_capacity(beans.len());
            for bean in beans {
                recorded.push(transaction.record_json(bean, submission).await?);
            }
            transaction.commit().await?;
            Ok(recorded)
        })
    }

    /// See [`crate::Store::backward`].
    pub fn backward(&self, from: &crate::Node, bounds: &crate::Bounds, principal: &str) -> Result<crate::Traversal> {
        self.runtime.block_on(self.store.backward(from, bounds, principal))
    }

    /// See [`crate::Store::forward`].
    pub fn forward(&self, from: &crate::Node, bounds: &crate::Bounds, principal: &str) -> Result<crate::Traversal> {
        self.runtime.block_on(self.store.forward(from, bounds, principal))
    }

    /// See [`crate::Store::slice`].
    pub fn slice(&self, upstream: &crate::Node, downstream: &crate::Node, bounds: &crate::Bounds, principal: &str) -> Result<crate::Traversal> {
        self.runtime.block_on(self.store.slice(upstream, downstream, bounds, principal))
    }

    /// See [`crate::Store::queries`].
    pub fn queries(&self) -> Vec<String> {
        self.store.queries()
    }

    /// See [`crate::Store::query`].
    pub fn query(&self, name: &str, parameters: &serde_json::Map<String, serde_json::Value>) -> Result<crate::Table> {
        self.runtime.block_on(self.store.query(name, parameters))
    }

    /// See [`crate::Store::get`].
    pub fn get(&self, template: &str, id: i32, principal: &str) -> Result<Option<crate::Retrieved>> {
        self.runtime.block_on(self.store.get(template, id, principal))
    }

    /// See [`crate::Store::recent`].
    pub fn recent(&self, table: &str, count: i64, principal: &str) -> Result<Vec<i32>> {
        self.runtime.block_on(self.store.recent(table, count, principal))
    }

    /// See [`crate::Store::recent_records`].
    pub fn recent_records(&self, table: &str, count: i64, principal: &str) -> Result<Vec<crate::Recent>> {
        self.runtime.block_on(self.store.recent_records(table, count, principal))
    }

    /// See [`crate::Store::search`].
    pub fn search(&self, search: &crate::Search, principal: &str, include_composite: bool) -> Result<Vec<crate::Entry>> {
        self.runtime.block_on(self.store.search(search, principal, include_composite))
    }

    /// See [`crate::Store::mentioning`].
    pub fn mentioning(&self, relation: &str, id: i32, limit: Option<i64>, principal: &str) -> Result<Vec<crate::Entry>> {
        self.runtime.block_on(self.store.mentioning(relation, id, limit, principal))
    }

    /// See [`crate::Store::hash`].
    pub fn hash(&self, template: &str, id: i32, principal: &str) -> Result<Option<String>> {
        self.runtime.block_on(self.store.hash(template, id, principal))
    }

    /// See [`crate::Store::verify`].
    pub fn verify(&self, template: &str, id: i32, principal: &str) -> Result<Option<crate::Verification>> {
        self.runtime.block_on(self.store.verify(template, id, principal))
    }

    /// This store for one principal, as a [`Recorder`]: what a catalogue's `StoreProcessor` takes, to be the catalogue's own
    /// `InputOutputProcessor`. Its submissions have no key: each bean processed is a record.
    pub fn recorder(&self, principal: impl Into<String>) -> StoreRecorder {
        StoreRecorder { store: self.clone(), submission: Submission::by(principal) }
    }
}

/// A blocking store, for one principal.
#[derive(Clone)]
pub struct StoreRecorder {
    store: Store,
    submission: Submission,
}

impl Recorder for StoreRecorder {
    fn record_json(&mut self, bean: Json) -> std::result::Result<Json, BoxError> {
        Ok(self.store.record_json(&bean, &self.submission)?.outputs)
    }
}
