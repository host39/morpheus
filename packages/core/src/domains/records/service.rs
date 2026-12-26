use std::sync::Arc;

use morpheus_records::{Change, Content, Kind, Record, SETTINGS_ID};
use uuid::Uuid;

use crate::domains::records::entities::{Cursor, RecordPage, SyncResult};
use crate::domains::records::repository::RecordRepository;
use crate::shared::errors::{DomainError, DomainResult};

pub const MAX_CHANGES: usize = 500;
/// A recording takes about 100 kB, so a full answer stays at a few megabytes.
pub const MAX_PULL: usize = 100;
/// Records without recordings take about 1 kB.
const MAX_LISTED: usize = 1000;
/// A device sends all of them back in one request.
const MAX_OUTDATED: usize = 50;

pub struct RecordService {
    repository: Arc<dyn RecordRepository>,
}

impl RecordService {
    pub fn new(repository: Arc<dyn RecordRepository>) -> Self {
        Self { repository }
    }

    /// Takes changes from a device and answers with changes from its peers.
    pub async fn sync(
        &self,
        user_id: Uuid,
        cursor: Option<Cursor>,
        changes: &[Change],
        kid: &str,
    ) -> DomainResult<SyncResult> {
        if changes.len() > MAX_CHANGES {
            return Err(DomainError::validation(format!(
                "Send at most {MAX_CHANGES} changes at once."
            ))
            .with_field("changes"));
        }
        if changes
            .iter()
            .any(|change| (change.kind == Kind::Settings) != (change.id == SETTINGS_ID))
        {
            return Err(DomainError::validation(
                "Settings have the id of all zeros, and nothing else has it.",
            )
            .with_field("changes"));
        }
        self.repository
            .sync(user_id, cursor, changes, kid, MAX_PULL)
            .await
    }

    /// Everything but the recordings, for a browser that opens the records itself.
    pub async fn list_changes(
        &self,
        user_id: Uuid,
        cursor: Option<Cursor>,
    ) -> DomainResult<(RecordPage, Option<i64>)> {
        self.list_changes_chunk(user_id, cursor, MAX_LISTED).await
    }

    /// The viewer's reader with a smaller bound on one job's buffered metadata.
    pub async fn list_changes_chunk(
        &self,
        user_id: Uuid,
        cursor: Option<Cursor>,
        limit: usize,
    ) -> DomainResult<(RecordPage, Option<i64>)> {
        let page = self
            .repository
            .list_changes(user_id, cursor, limit.clamp(1, MAX_LISTED))
            .await?;
        Ok((page, self.repository.find_last_sync(user_id).await?))
    }

    /// One page of what a device has to encrypt again with the key `kid`.
    pub async fn list_outdated(
        &self,
        user_id: Uuid,
        kid: &str,
        revision: i64,
    ) -> DomainResult<Vec<Record>> {
        self.repository
            .list_outdated(user_id, kid, revision, MAX_OUTDATED)
            .await
    }

    /// The readings of a night, for a device that lacks them.
    pub async fn find_recording(&self, user_id: Uuid, night_id: Uuid) -> DomainResult<Content> {
        self.repository
            .find(user_id, Kind::Recording, night_id)
            .await?
            .and_then(|record| record.body)
            .ok_or_else(|| DomainError::not_found("Recording", night_id.to_string()))
    }

    pub async fn find_recordings(&self, user_id: Uuid, ids: &[Uuid]) -> DomainResult<Vec<Record>> {
        self.repository.find_recordings(user_id, ids).await
    }

    /// One page of everything in the account, for an export.
    pub async fn list_after(&self, user_id: Uuid, revision: i64) -> DomainResult<Vec<Record>> {
        self.repository
            .list_after(user_id, revision, MAX_PULL)
            .await
    }

    pub async fn clear(&self, user_id: Uuid) -> DomainResult<u64> {
        self.repository.clear(user_id).await
    }
}
