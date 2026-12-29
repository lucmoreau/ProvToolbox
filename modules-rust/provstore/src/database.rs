//! Connections for an application's own SQL, to the database of the store.
//!
//! They are not the store's: a bound of their own on how many, and a limit of time for each statement ([`Store::database`]).

use crate::error::Result;
use crate::pool::{Pool, Pooled};
use crate::store::Store;
use std::sync::Arc;
use std::time::Duration;
use tokio_postgres::types::ToSql;
use tokio_postgres::{Error, Row};

/// The database of the store, for SQL of an application's own.
#[derive(Clone)]
pub struct Database {
    pool: Arc<Pool>,
}

/// A connection, given back when dropped; or closed, if it is in the middle of a statement or of a transaction.
///
/// A statement is prepared once for each connection, and kept: its text does not hold values, which are parameters.
pub struct Connection {
    pooled: Pooled,
    /// In a statement: it stays so if the caller goes away before the answer.
    busy: bool,
    /// In a transaction.
    begun: bool,
    /// Changed in a way that the next user must not inherit.
    altered: bool,
}

impl Store {
    /// Connections of their own to the store's database, for SQL that is not the store's: so many at once at most, and so long at most
    /// for each statement.
    pub fn database(&self, connections: usize, time: Duration) -> Database {
        Database { pool: self.inner.pool.apart(connections, format!("SET statement_timeout = {}", time.as_millis().clamp(1, i32::MAX as u128))) }
    }
}

impl Database {
    /// A connection; it is waited for, if as many as may be are in use.
    pub async fn connection(&self) -> Result<Connection> {
        Ok(Connection { pooled: self.pool.get().await?, busy: false, begun: false, altered: false })
    }
}

impl Connection {
    /// The rows that a statement answers. The error is PostgreSQL's, with its SQLSTATE and the constraint.
    pub async fn query(&mut self, sql: &str, parameters: &[&(dyn ToSql + Sync)]) -> std::result::Result<Vec<Row>, Error> {
        self.look(sql);
        self.busy = true;
        let answer = self.pooled.try_query(sql, parameters).await;
        self.busy = false;
        answer
    }

    /// The number of rows that a statement changed.
    pub async fn execute(&mut self, sql: &str, parameters: &[&(dyn ToSql + Sync)]) -> std::result::Result<u64, Error> {
        self.look(sql);
        self.busy = true;
        let answer = self.pooled.try_execute(sql, parameters).await;
        self.busy = false;
        answer
    }

    /// Begins a transaction. If the connection is dropped before [`commit`](Connection::commit), nothing of it is kept.
    pub async fn begin(&mut self) -> std::result::Result<(), Error> {
        self.begun = true;
        self.whole("BEGIN").await
    }

    /// Ends the transaction. After a statement of it that failed, PostgreSQL keeps nothing of it, and does not say so here: the error of the
    /// statement is what tells.
    pub async fn commit(&mut self) -> std::result::Result<(), Error> {
        self.whole("COMMIT").await?;
        self.begun = false;
        Ok(())
    }

    pub async fn rollback(&mut self) -> std::result::Result<(), Error> {
        self.whole("ROLLBACK").await?;
        self.begun = false;
        Ok(())
    }

    async fn whole(&mut self, sql: &str) -> std::result::Result<(), Error> {
        self.busy = true;
        let done = self.pooled.try_batch(sql).await;
        self.busy = false;
        done
    }

    /// A statement that is not of the usual ones (`SET`, a `BEGIN` written as SQL) may leave the connection changed: it is not used again.
    fn look(&mut self, sql: &str) {
        let first = sql.trim_start().split(|c: char| !c.is_ascii_alphabetic()).next().unwrap_or("");
        self.altered |= !["select", "insert", "update", "delete", "with", "values", "merge"].iter().any(|usual| first.eq_ignore_ascii_case(usual));
    }
}

impl Drop for Connection {
    fn drop(&mut self) {
        if self.busy {
            self.pooled.cancel();
        }
        self.pooled.discard |= self.busy || self.begun || self.altered;
    }
}
