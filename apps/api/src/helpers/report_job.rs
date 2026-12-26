//! An authorized report job keeps one account's key and records only for the life of the job.

use std::future::Future;
use std::sync::Arc;
use std::time::Duration;

use morpheus_core::{DomainError, RecordService, RecordSnapshot, ReportService};
use morpheus_records::{Body, Content};
use rsauth::vault::{Keys, keys_of};
use rsauth::{AuthError, VaultService};
use tokio::sync::Semaphore;
use uuid::Uuid;

const METADATA_PER_PAGE: usize = 64;
const MAX_METADATA: usize = 20_000;
const MAX_RECORDINGS: usize = 1024;
const MAX_ENVELOPE_BYTES: usize = 128 * 1024 * 1024;
const RECORDINGS_PER_BATCH: usize = 8;
const MAX_JOB_TIME: Duration = Duration::from_secs(27);

#[derive(Clone)]
pub(crate) struct ReportJobs {
    records: Arc<RecordService>,
    vaults: Arc<VaultService>,
    slots: Arc<Semaphore>,
}

impl ReportJobs {
    pub fn new(records: Arc<RecordService>, vaults: Arc<VaultService>) -> Self {
        Self {
            records,
            vaults,
            slots: Arc::new(Semaphore::new(1)),
        }
    }

    pub async fn run<T, F, Fut>(&self, user_id: Uuid, report: F) -> Result<T, DomainError>
    where
        F: Fn(Arc<ReportService>, Uuid) -> Fut + Send,
        Fut: Future<Output = Result<T, DomainError>> + Send,
    {
        let _slot = self.slots.try_acquire().map_err(|_| {
            DomainError::conflict(
                "The server is opening another report. Try again shortly.",
                "REPORT_BUSY",
            )
        })?;
        let result = tokio::time::timeout(
            MAX_JOB_TIME,
            self.vaults.open_for(
                user_id.into(),
                "Morpheus assistant report",
                |key| async move {
                    let key = keys_of(&key)
                        .map_err(|error| DomainError::internal("api.report.key", error))?;
                    let local_id = Uuid::nil();
                    let snapshot = Arc::new(RecordSnapshot::default());
                    let reports = Arc::new(ReportService::new(Arc::clone(&snapshot) as _));
                    let mut bytes = 0;
                    self.load(user_id, &snapshot, &key, &mut bytes).await?;
                    let answer = report(Arc::clone(&reports), local_id).await?;
                    let wanted = snapshot.take_wanted();
                    if wanted.len() > MAX_RECORDINGS {
                        return Err(limited().into());
                    }
                    for batch in wanted.chunks(RECORDINGS_PER_BATCH) {
                        for id in batch {
                            snapshot.put_recording(*id, None);
                        }
                        for row in self.records.find_recordings(user_id, batch).await? {
                            count_bytes(
                                &mut bytes,
                                row.body.as_ref().map_or(0, Content::encoded_len),
                            )?;
                            match row
                                .open(std::slice::from_ref(&key))
                                .map_err(|_| needs_sync())?
                            {
                                Some(Body::Recording(recording)) => {
                                    snapshot.put_recording(row.id, Some(recording))
                                }
                                _ => return Err(needs_sync().into()),
                            }
                        }
                    }
                    let answer = if wanted.is_empty() {
                        answer
                    } else {
                        report(reports, local_id).await?
                    };
                    if !self.vaults.server_can_open(user_id.into()).await? {
                        return Err(JobError::from(AuthError::VaultClosed));
                    }
                    Ok::<_, JobError>(answer)
                },
            ),
        )
        .await
        .map_err(|_| limited())?;
        result.map_err(|JobError(error)| error)
    }

    async fn load(
        &self,
        user_id: Uuid,
        snapshot: &RecordSnapshot,
        keys: &Keys,
        bytes: &mut usize,
    ) -> Result<(), DomainError> {
        let mut cursor = None;
        let mut count = 0;
        loop {
            let (page, synced_at) = self
                .records
                .list_changes_chunk(user_id, cursor, METADATA_PER_PAGE)
                .await?;
            count += page.records.len();
            if count > MAX_METADATA {
                return Err(limited());
            }
            snapshot.start_update(synced_at);
            for row in page.records {
                count_bytes(bytes, row.body.as_ref().map_or(0, Content::encoded_len))?;
                let opened = row
                    .open(std::slice::from_ref(keys))
                    .map_err(|_| needs_sync())?;
                snapshot.put(row.kind, row.id, row.revision, opened);
            }
            if !page.more {
                return Ok(());
            }
            cursor = Some(page.cursor);
        }
    }
}

fn count_bytes(total: &mut usize, size: usize) -> Result<(), DomainError> {
    *total = total.saturating_add(size);
    if *total > MAX_ENVELOPE_BYTES {
        Err(limited())
    } else {
        Ok(())
    }
}

fn limited() -> DomainError {
    DomainError::conflict(
        "This report exceeds the server's processing limit. Use a device to open it.",
        "REPORT_LIMIT",
    )
}

fn needs_sync() -> DomainError {
    DomainError::conflict(
        "Sync an unlocked device before requesting this report again.",
        "REPORT_NEEDS_SYNC",
    )
}

struct JobError(DomainError);

impl From<DomainError> for JobError {
    fn from(error: DomainError) -> Self {
        Self(error)
    }
}

impl From<AuthError> for JobError {
    fn from(error: AuthError) -> Self {
        let failure = match error {
            AuthError::VaultClosed => DomainError::conflict(
                "This account can only be opened on your devices.",
                "VAULT_CLOSED",
            ),
            AuthError::VaultMissing | AuthError::ServerKeyLost => needs_sync(),
            error => DomainError::internal("api.report.open-vault", error),
        };
        Self(failure)
    }
}

#[cfg(test)]
mod tests {
    use crate::helpers::report_job::{MAX_ENVELOPE_BYTES, count_bytes};

    #[test]
    fn encrypted_input_budget_is_enforced_across_pages() {
        let mut bytes = 0;
        assert!(count_bytes(&mut bytes, MAX_ENVELOPE_BYTES - 1024).is_ok());
        assert!(count_bytes(&mut bytes, 1024).is_ok());
        let error = count_bytes(&mut bytes, 1).expect_err("over budget");
        assert_eq!(error.code(), "REPORT_LIMIT");
    }
}
