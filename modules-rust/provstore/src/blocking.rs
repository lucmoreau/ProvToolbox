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
