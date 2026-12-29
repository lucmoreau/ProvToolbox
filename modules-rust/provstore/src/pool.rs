//! The store's connections to PostgreSQL: a few, kept open, each with its prepared statements.

use crate::error::{Error, Result};
use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use tokio::sync::{OwnedSemaphorePermit, Semaphore};
use tokio_postgres::types::ToSql;
use tokio_postgres::{Client, NoTls, Row, Statement};

pub(crate) struct Pool {
    config: tokio_postgres::Config,
    idle: Mutex<Vec<Connection>>,
    permits: Arc<Semaphore>,
    /// What a new connection is told first.
    first: Option<String>,
}

pub(crate) struct Connection {
    client: Client,
    statements: HashMap<String, Statement>,
}

/// A connection taken from the pool; it goes back when dropped, unless it is to be discarded.
pub(crate) struct Pooled {
    connection: Option<Connection>,
    pool: Arc<Pool>,
    permit: Option<OwnedSemaphorePermit>,
    /// True while the connection is in a state that the next user must not inherit (an open transaction).
    pub(crate) discard: bool,
}

impl Pool {
    pub(crate) fn new(config: tokio_postgres::Config, size: usize) -> Arc<Pool> {
        Arc::new(Pool { config, idle: Mutex::new(Vec::new()), permits: Arc::new(Semaphore::new(size.max(1))), first: None })
    }

    /// Another pool, to the same database, whose connections are told this first.
    pub(crate) fn apart(&self, size: usize, first: String) -> Arc<Pool> {
        Arc::new(Pool { config: self.config.clone(), idle: Mutex::new(Vec::new()), permits: Arc::new(Semaphore::new(size.max(1))), first: Some(first) })
    }

    pub(crate) async fn get(self: &Arc<Pool>) -> Result<Pooled> {
        let permit = self.permits.clone().acquire_owned().await.expect("the pool's semaphore is never closed");
        let idle = self.idle.lock().expect("the pool's lock").pop();
        let connection = match idle {
            Some(c) if !c.client.is_closed() => c,
            _ => {
                let (client, connection) = self.config.connect(NoTls).await?;
                tokio::spawn(async move {
                    if let Err(e) = connection.await {
                        log::warn!("a connection to the database ended: {e}");
                    }
                });
                if let Some(first) = &self.first {
                    client.batch_execute(first).await?;
                }
                Connection { client, statements: HashMap::new() }
            }
        };
        Ok(Pooled { connection: Some(connection), pool: self.clone(), permit: Some(permit), discard: false })
    }
}

impl Drop for Pooled {
    fn drop(&mut self) {
        if let Some(connection) = self.connection.take() {
            if !self.discard && !connection.client.is_closed() {
                self.pool.idle.lock().expect("the pool's lock").push(connection);
            }
        }
    }
}

impl Pooled {
    fn connection(&mut self) -> &mut Connection {
        self.connection.as_mut().expect("a connection, until dropped")
    }

    pub(crate) async fn statement(&mut self, sql: &str) -> std::result::Result<Statement, tokio_postgres::Error> {
        let connection = self.connection();
        if let Some(s) = connection.statements.get(sql) {
            return Ok(s.clone());
        }
        let s = connection.client.prepare(sql).await?;
        connection.statements.insert(sql.to_string(), s.clone());
        Ok(s)
    }

    /// A statement prepared to learn of it, and not kept.
    pub(crate) async fn prepare(&mut self, sql: &str) -> std::result::Result<Statement, tokio_postgres::Error> {
        self.connection().client.prepare(sql).await
    }

    /// A query, with the error PostgreSQL gave: for the caller that tells a violated constraint from another failure.
    pub(crate) async fn try_query(&mut self, sql: &str, params: &[&(dyn ToSql + Sync)]) -> std::result::Result<Vec<Row>, tokio_postgres::Error> {
        let statement = self.statement(sql).await?;
        self.connection().client.query(&statement, params).await
    }

    pub(crate) async fn query(&mut self, sql: &str, params: &[&(dyn ToSql + Sync)]) -> Result<Vec<Row>> {
        self.try_query(sql, params).await.map_err(Error::from)
    }

    pub(crate) async fn try_execute(&mut self, sql: &str, params: &[&(dyn ToSql + Sync)]) -> std::result::Result<u64, tokio_postgres::Error> {
        let statement = self.statement(sql).await?;
        self.connection().client.execute(&statement, params).await
    }

    pub(crate) async fn execute(&mut self, sql: &str, params: &[&(dyn ToSql + Sync)]) -> Result<u64> {
        self.try_execute(sql, params).await.map_err(Error::from)
    }

    /// Statements without parameters nor rows: the transaction's own, and a script.
    pub(crate) async fn batch(&mut self, sql: &str) -> Result<()> {
        self.try_batch(sql).await.map_err(Error::from)
    }

    pub(crate) async fn try_batch(&mut self, sql: &str) -> std::result::Result<(), tokio_postgres::Error> {
        self.connection().client.batch_execute(sql).await
    }

    /// Asks PostgreSQL to end the statement under way, whose answer nobody waits for; its place in the pool is free once this is asked.
    pub(crate) fn cancel(&mut self) {
        let Ok(runtime) = tokio::runtime::Handle::try_current() else { return };
        let (token, permit) = (self.connection().client.cancel_token(), self.permit.take());
        runtime.spawn(async move {
            let _ = tokio::time::timeout(std::time::Duration::from_secs(5), token.cancel_query(NoTls)).await;
            drop(permit);
        });
    }
}
