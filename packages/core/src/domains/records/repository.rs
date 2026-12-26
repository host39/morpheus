use async_trait::async_trait;
use jiff::civil::Date;
use morpheus_records::{Body, Change, Kind, Record, Ring, Tag, VersionedRecording};
use uuid::Uuid;

use crate::domains::records::entities::{Cursor, NightEntry, RecordPage, SyncResult};
use crate::shared::errors::DomainResult;

/// What reports are made of. Every call sees the records of one account only, and only those that
/// are available in the opened snapshot.
#[async_trait]
pub trait RecordReader: Send + Sync {
    /// Nights and naps of these days, both included, the oldest first.
    async fn list_nights(
        &self,
        user_id: Uuid,
        from: Date,
        to: Date,
    ) -> DomainResult<Vec<NightEntry>>;

    /// At most `limit` nights whose note contains `text` in any case and that have `tag`, the latest
    /// first. An empty `text` matches every night.
    async fn search_nights(
        &self,
        user_id: Uuid,
        text: &str,
        tag: Option<Tag>,
        limit: usize,
    ) -> DomainResult<Vec<NightEntry>>;

    /// The nights that started just before and just after this one.
    async fn find_neighbors(
        &self,
        user_id: Uuid,
        night: &NightEntry,
    ) -> DomainResult<(Option<Uuid>, Option<Uuid>)>;

    /// The recordings of these nights in any order, without those that are missing.
    async fn list_recordings(
        &self,
        user_id: Uuid,
        night_ids: &[Uuid],
    ) -> DomainResult<Vec<(Uuid, VersionedRecording)>>;

    /// Alarms that went off between two moments, both included, the oldest first.
    async fn list_rings(&self, user_id: Uuid, from_ms: i64, to_ms: i64) -> DomainResult<Vec<Ring>>;

    /// When a device of the account last synced, in UTC milliseconds.
    async fn find_last_sync(&self, user_id: Uuid) -> DomainResult<Option<i64>>;

    /// `None` for a record that was deleted or never existed.
    async fn find(&self, user_id: Uuid, kind: Kind, id: Uuid) -> DomainResult<Option<(i64, Body)>>;
}

/// Storage of records. Every call sees the records of one account only.
#[async_trait]
pub trait RecordRepository: Send + Sync {
    async fn find_last_sync(&self, user_id: Uuid) -> DomainResult<Option<i64>>;
    async fn find(&self, user_id: Uuid, kind: Kind, id: Uuid) -> DomainResult<Option<Record>>;

    /// Reads a bounded set of sealed recordings belonging to one account.
    async fn find_recordings(&self, user_id: Uuid, ids: &[Uuid]) -> DomainResult<Vec<Record>>;

    /// Applies `changes` by `morpheus_records::decide`, then reads at most `limit` changes of other
    /// devices after `cursor`. All of it happens or none, and one call per account at a time.
    ///
    /// Deleting a night also deletes its recording. `kid` names the current account key and
    /// allows the repository to detect a completed rotation before storing the batch.
    async fn sync(
        &self,
        user_id: Uuid,
        cursor: Option<Cursor>,
        changes: &[Change],
        kid: &str,
        limit: usize,
    ) -> DomainResult<SyncResult>;

    /// Changes after `cursor` without recordings. Does not count as a sync.
    async fn list_changes(
        &self,
        user_id: Uuid,
        cursor: Option<Cursor>,
        limit: usize,
    ) -> DomainResult<RecordPage>;

    /// Records after a revision that the current key `kid` did not encrypt, oldest first.
    async fn list_outdated(
        &self,
        user_id: Uuid,
        kid: &str,
        revision: i64,
        limit: usize,
    ) -> DomainResult<Vec<Record>>;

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
