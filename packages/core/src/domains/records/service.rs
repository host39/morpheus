use std::sync::Arc;

use jiff::ToSpan;
use jiff::civil::Date;
use morpheus_domain::{NightSource, Recording, analyze_night, summarize_sounds};
use morpheus_records::{Body, Change, Kind, Record, SETTINGS_ID, VersionedRecording};
use uuid::Uuid;

use crate::domains::records::entities::{Cursor, NightDetail, NightEntry, SyncResult};
use crate::domains::records::repository::RecordRepository;
use crate::shared::errors::{DomainError, DomainResult};

pub const MAX_CHANGES: usize = 500;
/// A recording takes about 100 kB, so a full answer stays at a few megabytes.
pub const MAX_PULL: usize = 100;
pub const MAX_DAYS: i64 = 400;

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

    pub async fn list_nights(
        &self,
        user_id: Uuid,
        from: Date,
        to: Date,
    ) -> DomainResult<Vec<NightEntry>> {
        // PostgreSQL reads no date before the year 1 in this form.
        if from.year() < 1 || to < from || from.saturating_add(MAX_DAYS.days()) <= to {
            return Err(DomainError::validation(format!(
                "Ask for 1 to {MAX_DAYS} days, the earliest first."
            ))
            .with_field("to"));
        }
        self.repository.list_nights(user_id, from, to).await
    }

    pub async fn find_night(&self, user_id: Uuid, id: Uuid) -> DomainResult<NightDetail> {
        let night = self.repository.find(user_id, Kind::Night, id).await?;
        let Some(Record {
            revision,
            body: Some(Body::Night(night)),
            ..
        }) = night
        else {
            return Err(DomainError::not_found("Night", id.to_string()));
        };
        let recording = match self.repository.find(user_id, Kind::Recording, id).await? {
            Some(Record {
                body: Some(Body::Recording(recording)),
                ..
            }) => Some(recording),
            _ => None,
        };
        Ok(describe(
            NightEntry {
                id,
                revision,
                night,
            },
            recording,
        ))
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

fn describe(entry: NightEntry, recording: Option<VersionedRecording>) -> NightDetail {
    let correction = &entry.night.correction;
    let analysis = match (&recording, entry.night.source) {
        (Some(recording), _) => Some(analyze_night(&recording.readings, correction)),
        (None, NightSource::Recorded) => None,
        (None, source) => {
            let without_sensors = Recording {
                source,
                epochs: Vec::new(),
                events: Vec::new(),
                sounds: Vec::new(),
            };
            Some(analyze_night(&without_sensors, correction))
        }
    };
    NightDetail {
        analysis,
        sounds: recording
            .as_ref()
            .map(|recording| summarize_sounds(&recording.readings)),
        entry,
        recording,
    }
}
