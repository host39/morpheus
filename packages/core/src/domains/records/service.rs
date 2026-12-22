use std::sync::Arc;

use morpheus_records::{Change, Kind, Record, SETTINGS_ID, VersionedRecording};
use uuid::Uuid;

use crate::domains::records::entities::{Cursor, SyncResult};
use crate::domains::records::repository::RecordRepository;
use crate::shared::errors::{DomainError, DomainResult};

pub const MAX_CHANGES: usize = 500;
/// A recording takes about 100 kB, so a full answer stays at a few megabytes.
pub const MAX_PULL: usize = 100;

pub struct RecordService {
    repository: Arc<dyn RecordRepository>,
}

impl RecordService {
    pub fn new(repository: Arc<dyn RecordRepository>) -> Self {
        Self { repository }
    }

    /// Takes the changes of a device and answers with those of the others.
    pub async fn sync(
        &self,
        user_id: Uuid,
        cursor: Option<Cursor>,
        changes: &[Change],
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
            .sync(user_id, cursor, changes, MAX_PULL)
            .await
    }

    /// The readings of a night, for a phone that lacks them.
    pub async fn find_recording(
        &self,
        user_id: Uuid,
        night_id: Uuid,
    ) -> DomainResult<VersionedRecording> {
        self.repository
            .list_recordings(user_id, &[night_id])
            .await?
            .pop()
            .map(|(_, recording)| recording)
            .ok_or_else(|| DomainError::not_found("Recording", night_id.to_string()))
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
