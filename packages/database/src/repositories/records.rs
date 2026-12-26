use async_trait::async_trait;
use morpheus_core::{
    Accepted, Cursor, DomainError, DomainResult, RecordPage, RecordRepository, SyncResult,
};
use morpheus_records::{Change, Content, Decision, Kind, Record, decide};
use sqlx::types::Json;
use sqlx::{FromRow, PgConnection};
use uuid::Uuid;

use crate::types::DbPool;

pub struct SqlxRecordRepository {
    pool: DbPool,
}

impl SqlxRecordRepository {
    pub fn new(pool: DbPool) -> Self {
        Self { pool }
    }
}

#[derive(FromRow)]
struct Row {
    kind: String,
    id: Uuid,
    revision: i64,
    /// As text, so that numbers of 32 bits come back exactly.
    body: Option<String>,
}

impl Row {
    fn read(self) -> DomainResult<Record> {
        let kind: Kind = self.kind.parse().map_err(unreadable)?;
        Ok(Record {
            kind,
            id: self.id,
            revision: self.revision,
            body: self
                .body
                .map(|body| Content::read(kind, &body).map_err(unreadable))
                .transpose()?,
        })
    }
}

fn unreadable(error: impl Into<morpheus_core::BoxError>) -> DomainError {
    DomainError::internal("database.records.read.failed", error)
}

fn sync_failed(error: sqlx::Error) -> DomainError {
    DomainError::internal("database.records.sync.failed", error)
}

#[async_trait]
impl RecordRepository for SqlxRecordRepository {
    async fn find_last_sync(&self, user_id: Uuid) -> DomainResult<Option<i64>> {
        sqlx::query_scalar(
            "SELECT floor(extract(epoch FROM synced_at) * 1000)::bigint FROM histories
             WHERE user_id = $1",
        )
        .bind(user_id)
        .fetch_optional(&self.pool)
        .await
        .map_err(|error| DomainError::internal("database.records.find-last-sync.failed", error))
    }

    async fn find(&self, user_id: Uuid, kind: Kind, id: Uuid) -> DomainResult<Option<Record>> {
        let row = sqlx::query_as::<_, Row>(
            "SELECT kind, id, revision, body::text AS body FROM records
             WHERE user_id = $1 AND kind = $2 AND id = $3 AND body IS NOT NULL",
        )
        .bind(user_id)
        .bind(kind.as_str())
        .bind(id)
        .fetch_optional(&self.pool)
        .await
        .map_err(|error| DomainError::internal("database.records.find.failed", error))?;
        row.map(Row::read).transpose()
    }

    async fn find_recordings(&self, user_id: Uuid, ids: &[Uuid]) -> DomainResult<Vec<Record>> {
        let rows = sqlx::query_as::<_, Row>(
            "SELECT kind, id, revision, body::text AS body FROM records
             WHERE user_id = $1 AND kind = 'recording' AND id = ANY($2) AND body IS NOT NULL",
        )
        .bind(user_id)
        .bind(ids)
        .fetch_all(&self.pool)
        .await
        .map_err(|error| DomainError::internal("database.records.find-recordings.failed", error))?;
        rows.into_iter().map(Row::read).collect()
    }

    async fn sync(
        &self,
        user_id: Uuid,
        cursor: Option<Cursor>,
        changes: &[Change],
        kid: &str,
        limit: usize,
    ) -> DomainResult<SyncResult> {
        let mut transaction = self.pool.begin().await.map_err(sync_failed)?;
        // A rotation may commit between HTTP admission and starting this transaction.
        // Lock the vault first so the admitted key stays current until the records commit.
        let current: Option<String> =
            sqlx::query_scalar("SELECT kid FROM auth.vaults WHERE user_id = $1 FOR SHARE")
                .bind(user_id)
                .fetch_optional(&mut *transaction)
                .await
                .map_err(sync_failed)?;
        match current.as_deref() {
            None => {
                return Err(DomainError::conflict(
                    "Set up this account's encryption before syncing.",
                    "ENCRYPTION_NOT_SET_UP",
                ));
            }
            Some(current) if current != kid => {
                return Err(DomainError::conflict(
                    "The encryption key was replaced. Refresh the vault and sync again.",
                    "ENCRYPTION_KEY_REPLACED",
                ));
            }
            Some(_) => {}
        }
        let start = lock_history(&mut transaction, user_id).await?;
        let seen = find_seen(cursor, start)?;

        let mut writer = Writer {
            connection: &mut transaction,
            user_id,
            revision: start.revision,
            accepted: Vec::with_capacity(changes.len()),
            conflicts: Vec::new(),
        };
        for change in changes {
            writer.apply(change).await?;
        }
        let Writer {
            revision,
            accepted,
            conflicts,
            ..
        } = writer;

        // The device knows what it just sent, so it only gets what was there before.
        let mut rows = sqlx::query_as::<_, Row>(
            "SELECT kind, id, revision, body::text AS body FROM records
             WHERE user_id = $1 AND revision > $2 AND revision <= $3
             ORDER BY revision LIMIT $4",
        )
        .bind(user_id)
        .bind(seen)
        .bind(start.revision)
        .bind(limit as i64 + 1)
        .fetch_all(&mut *transaction)
        .await
        .map_err(sync_failed)?;
        let more = rows.len() > limit;
        rows.truncate(limit);
        let changes = rows
            .into_iter()
            .map(Row::read)
            .collect::<DomainResult<Vec<_>>>()?;

        if revision > start.revision {
            sqlx::query("UPDATE histories SET revision = $2 WHERE user_id = $1")
                .bind(user_id)
                .bind(revision)
                .execute(&mut *transaction)
                .await
                .map_err(sync_failed)?;
        }
        let outdated = sqlx::query_scalar(
            "SELECT EXISTS (SELECT 1 FROM records
             WHERE user_id = $1 AND body IS NOT NULL AND kid IS DISTINCT FROM $2)",
        )
        .bind(user_id)
        .bind(kid)
        .fetch_one(&mut *transaction)
        .await
        .map_err(sync_failed)?;
        transaction.commit().await.map_err(sync_failed)?;

        let reached = match changes.last() {
            Some(last) if more => last.revision,
            _ => revision,
        };
        Ok(SyncResult {
            cursor: Cursor {
                history: start.history,
                revision: reached,
            },
            accepted,
            conflicts,
            changes,
            more,
            outdated,
        })
    }

    async fn list_changes(
        &self,
        user_id: Uuid,
        cursor: Option<Cursor>,
        limit: usize,
    ) -> DomainResult<RecordPage> {
        let failed = |error| DomainError::internal("database.records.list-changes.failed", error);
        let latest: Option<(Uuid, i64)> =
            sqlx::query_as("SELECT id, revision FROM histories WHERE user_id = $1")
                .bind(user_id)
                .fetch_optional(&self.pool)
                .await
                .map_err(failed)?;
        let latest = match latest {
            Some((history, revision)) => Cursor { history, revision },
            // Fits no history that begins later.
            None => Cursor {
                history: Uuid::nil(),
                revision: 0,
            },
        };
        let mut rows = sqlx::query_as::<_, Row>(
            "SELECT kind, id, revision, body::text AS body FROM records
             WHERE user_id = $1 AND kind <> 'recording' AND revision > $2 AND revision <= $3
             ORDER BY revision LIMIT $4",
        )
        .bind(user_id)
        .bind(find_seen(cursor, latest)?)
        .bind(latest.revision)
        .bind(limit as i64 + 1)
        .fetch_all(&self.pool)
        .await
        .map_err(failed)?;
        let more = rows.len() > limit;
        rows.truncate(limit);
        Ok(RecordPage {
            cursor: Cursor {
                history: latest.history,
                revision: match rows.last() {
                    Some(last) if more => last.revision,
                    _ => latest.revision,
                },
            },
            records: rows
                .into_iter()
                .map(Row::read)
                .collect::<DomainResult<_>>()?,
            more,
        })
    }

    async fn list_outdated(
        &self,
        user_id: Uuid,
        kid: &str,
        revision: i64,
        limit: usize,
    ) -> DomainResult<Vec<Record>> {
        let rows = sqlx::query_as::<_, Row>(
            "SELECT kind, id, revision, body::text AS body FROM records
             WHERE user_id = $1 AND revision > $2 AND body IS NOT NULL
               AND kid IS DISTINCT FROM $3
             ORDER BY revision LIMIT $4",
        )
        .bind(user_id)
        .bind(revision)
        .bind(kid)
        .bind(limit as i64)
        .fetch_all(&self.pool)
        .await
        .map_err(|error| DomainError::internal("database.records.list-outdated.failed", error))?;
        rows.into_iter().map(Row::read).collect()
    }

    async fn list_after(
        &self,
        user_id: Uuid,
        revision: i64,
        limit: usize,
    ) -> DomainResult<Vec<Record>> {
        let rows = sqlx::query_as::<_, Row>(
            "SELECT kind, id, revision, body::text AS body FROM records
             WHERE user_id = $1 AND revision > $2 AND body IS NOT NULL
             ORDER BY revision LIMIT $3",
        )
        .bind(user_id)
        .bind(revision)
        .bind(limit as i64)
        .fetch_all(&self.pool)
        .await
        .map_err(|error| DomainError::internal("database.records.list-after.failed", error))?;
        rows.into_iter().map(Row::read).collect()
    }

    async fn clear(&self, user_id: Uuid) -> DomainResult<u64> {
        let failed = |error| DomainError::internal("database.records.clear.failed", error);
        let mut transaction = self.pool.begin().await.map_err(failed)?;
        lock_history(&mut transaction, user_id).await?;
        let deleted = sqlx::query("DELETE FROM records WHERE user_id = $1")
            .bind(user_id)
            .execute(&mut *transaction)
            .await
            .map_err(failed)?
            .rows_affected();
        sqlx::query("DELETE FROM histories WHERE user_id = $1")
            .bind(user_id)
            .execute(&mut *transaction)
            .await
            .map_err(failed)?;
        transaction.commit().await.map_err(failed)?;
        Ok(deleted)
    }
}

/// The revision that a device has read up to.
fn find_seen(cursor: Option<Cursor>, latest: Cursor) -> DomainResult<i64> {
    match cursor {
        None => Ok(0),
        Some(cursor)
            if cursor.history == latest.history
                && (0..=latest.revision).contains(&cursor.revision) =>
        {
            Ok(cursor.revision)
        }
        Some(_) => Err(DomainError::conflict(
            "The records on this server start over. Sync again without a cursor.",
            "CURSOR_UNKNOWN",
        )),
    }
}

/// Makes other syncs of the account wait until the transaction ends.
async fn lock_history(connection: &mut PgConnection, user_id: Uuid) -> DomainResult<Cursor> {
    let (history, revision) = sqlx::query_as(
        "INSERT INTO histories (user_id) VALUES ($1)
         ON CONFLICT (user_id) DO UPDATE SET synced_at = now()
         RETURNING id, revision",
    )
    .bind(user_id)
    .fetch_one(connection)
    .await
    .map_err(sync_failed)?;
    Ok(Cursor { history, revision })
}

/// Applies the changes of one sync in order.
struct Writer<'a> {
    connection: &'a mut PgConnection,
    user_id: Uuid,
    revision: i64,
    accepted: Vec<Accepted>,
    conflicts: Vec<Record>,
}

impl Writer<'_> {
    async fn apply(&mut self, change: &Change) -> DomainResult<()> {
        let taken = self.apply_one(change).await?;
        if taken && change.kind == Kind::Night && change.body.is_none() {
            let recording = self.load(Kind::Recording, change.id).await?;
            self.apply_one(&Change {
                kind: Kind::Recording,
                id: change.id,
                base: recording.map(|recording| recording.revision),
                body: None,
            })
            .await?;
        }
        Ok(())
    }

    /// Returns false for a conflict.
    async fn apply_one(&mut self, change: &Change) -> DomainResult<bool> {
        let current = self.load(change.kind, change.id).await?;
        let decision = if self.lacks_its_night(change).await? {
            Decision::Conflict
        } else {
            decide(change, current.as_ref())
        };
        let revision = match (decision, current) {
            (Decision::Store, _) => self.store(change).await?,
            (_, None) => return Err(sync_failed(sqlx::Error::RowNotFound)),
            (Decision::Keep, Some(current)) => current.revision,
            (Decision::Conflict, Some(current)) => {
                self.conflicts.push(current);
                return Ok(false);
            }
        };
        self.accepted.push(Accepted {
            kind: change.kind,
            id: change.id,
            revision,
        });
        Ok(true)
    }

    /// Readings of a deleted night would stay forever, because no device shows them.
    async fn lacks_its_night(&mut self, change: &Change) -> DomainResult<bool> {
        if change.kind != Kind::Recording || change.body.is_none() {
            return Ok(false);
        }
        let night = self.load(Kind::Night, change.id).await?;
        Ok(night.is_some_and(|night| night.body.is_none()))
    }

    async fn load(&mut self, kind: Kind, id: Uuid) -> DomainResult<Option<Record>> {
        sqlx::query_as::<_, Row>(
            "SELECT kind, id, revision, body::text AS body FROM records
             WHERE user_id = $1 AND kind = $2 AND id = $3",
        )
        .bind(self.user_id)
        .bind(kind.as_str())
        .bind(id)
        .fetch_optional(&mut *self.connection)
        .await
        .map_err(sync_failed)?
        .map(Row::read)
        .transpose()
    }

    async fn store(&mut self, change: &Change) -> DomainResult<i64> {
        self.revision += 1;
        sqlx::query(
            "INSERT INTO records (user_id, kind, id, revision, body)
             VALUES ($1, $2, $3, $4, $5)
             ON CONFLICT (user_id, kind, id) DO UPDATE SET
               revision = excluded.revision, body = excluded.body,
               stored_at = now()",
        )
        .bind(self.user_id)
        .bind(change.kind.as_str())
        .bind(change.id)
        .bind(self.revision)
        .bind(change.body.as_ref().map(Json))
        .execute(&mut *self.connection)
        .await
        .map_err(sync_failed)?;
        Ok(self.revision)
    }
}
