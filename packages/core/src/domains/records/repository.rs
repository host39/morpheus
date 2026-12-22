use async_trait::async_trait;
use jiff::civil::Date;
use morpheus_records::{Change, Kind, Record};
use uuid::Uuid;

use crate::domains::records::entities::{Cursor, NightEntry, SyncResult};
use crate::shared::errors::DomainResult;

/// Storage of records. Every call sees the records of one account only.
#[async_trait]
pub trait RecordRepository: Send + Sync {
    /// Applies `changes` by `morpheus_records::decide`, then reads at most `limit` changes of other
    /// devices after `cursor`. All of it happens or none, and one call per account at a time.
    ///
    /// Deleting a night also deletes its recording.
    async fn sync(
        &self,
        user_id: Uuid,
        cursor: Option<Cursor>,
        changes: &[Change],
        limit: usize,
    ) -> DomainResult<SyncResult>;

    /// Nights and naps of these days, both included, the oldest first.
    async fn list_nights(
        &self,
        user_id: Uuid,
        from: Date,
        to: Date,
    ) -> DomainResult<Vec<NightEntry>>;

    /// `None` for a record that was deleted or never existed.
    async fn find(&self, user_id: Uuid, kind: Kind, id: Uuid) -> DomainResult<Option<Record>>;

    /// Records after a revision without the deleted ones, the oldest first.
    async fn list_after(
        &self,
        user_id: Uuid,
        revision: i64,
        limit: usize,
    ) -> DomainResult<Vec<Record>>;

    /// Removes every record without a trace and starts another history. Returns how many went.
    async fn clear(&self, user_id: Uuid) -> DomainResult<u64>;
}
