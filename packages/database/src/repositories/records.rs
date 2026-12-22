use async_trait::async_trait;
use jiff::civil::Date;
use morpheus_core::{
    Accepted, Cursor, DomainError, DomainResult, NightEntry, RecordPage, RecordReader,
    RecordRepository, SyncResult,
};
use morpheus_records::{
    Body, Change, Content, Decision, Kind, Record, Ring, Tag, VersionedRecording, decide,
};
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

fn read_night(row: Row) -> DomainResult<NightEntry> {
    match row.read()? {
        Record {
            id,
            revision,
            body: Some(Content::Plain(Body::Night(night))),
            ..
        } => Ok(NightEntry {
            id,
            revision,
            night,
        }),
        _ => Err(unreadable("a day on a record that is not a night")),
    }
}

fn sync_failed(error: sqlx::Error) -> DomainError {
    DomainError::internal("database.records.sync.failed", error)
}

#[async_trait]
impl RecordReader for SqlxRecordRepository {
    async fn list_nights(
        &self,
        user_id: Uuid,
        from: Date,
        to: Date,
    ) -> DomainResult<Vec<NightEntry>> {
        let rows = sqlx::query_as::<_, Row>(
            "SELECT kind, id, revision, body::text AS body FROM records
             WHERE user_id = $1 AND day BETWEEN $2::text::date AND $3::text::date
             ORDER BY (body ->> 'startedAtMs')::bigint, id",
        )
        .bind(user_id)
        .bind(from.to_string())
        .bind(to.to_string())
        .fetch_all(&self.pool)
        .await
        .map_err(|error| DomainError::internal("database.records.list-nights.failed", error))?;
        rows.into_iter().map(read_night).collect()
    }

    async fn search_nights(
        &self,
        user_id: Uuid,
        text: &str,
        tag: Option<Tag>,
        limit: usize,
    ) -> DomainResult<Vec<NightEntry>> {
        let tags: Vec<Tag> = tag.into_iter().collect();
        let rows = sqlx::query_as::<_, Row>(
            "SELECT kind, id, revision, body::text AS body FROM records
             WHERE user_id = $1 AND day IS NOT NULL
               AND strpos(lower(body ->> 'note'), lower($2)) > 0
               AND body -> 'tags' @> $3
             ORDER BY day DESC, (body ->> 'startedAtMs')::bigint DESC, id LIMIT $4",
        )
        .bind(user_id)
        .bind(text)
        .bind(Json(tags))
        .bind(limit as i64)
        .fetch_all(&self.pool)
        .await
        .map_err(|error| DomainError::internal("database.records.search-nights.failed", error))?;
        rows.into_iter().map(read_night).collect()
    }

    async fn find_neighbors(
        &self,
        user_id: Uuid,
        night: &NightEntry,
    ) -> DomainResult<(Option<Uuid>, Option<Uuid>)> {
        sqlx::query_as(
            "WITH nights AS (
               SELECT id, (body ->> 'startedAtMs')::bigint AS started_at_ms FROM records
               WHERE user_id = $1 AND day IS NOT NULL
             )
             SELECT
               (SELECT id FROM nights WHERE (started_at_ms, id) < ($2, $3)
                ORDER BY started_at_ms DESC, id DESC LIMIT 1),
               (SELECT id FROM nights WHERE (started_at_ms, id) > ($2, $3)
                ORDER BY started_at_ms, id LIMIT 1)",
        )
        .bind(user_id)
        .bind(night.night.started_at_ms)
        .bind(night.id)
        .fetch_one(&self.pool)
        .await
        .map_err(|error| DomainError::internal("database.records.find-neighbors.failed", error))
    }

    async fn list_recordings(
        &self,
        user_id: Uuid,
        night_ids: &[Uuid],
    ) -> DomainResult<Vec<(Uuid, VersionedRecording)>> {
        let rows = sqlx::query_as::<_, Row>(
            "SELECT kind, id, revision, body::text AS body FROM records
             WHERE user_id = $1 AND kind = 'recording' AND id = ANY($2) AND body IS NOT NULL
               AND kid IS NULL",
        )
        .bind(user_id)
        .bind(night_ids)
        .fetch_all(&self.pool)
        .await
        .map_err(|error| DomainError::internal("database.records.list-recordings.failed", error))?;
        rows.into_iter()
            .map(|row| match row.read()? {
                Record {
                    id,
                    body: Some(Content::Plain(Body::Recording(recording))),
                    ..
                } => Ok((id, recording)),
                _ => Err(unreadable("a recording without readings")),
            })
            .collect()
    }

    async fn list_rings(&self, user_id: Uuid, from_ms: i64, to_ms: i64) -> DomainResult<Vec<Ring>> {
        let rows = sqlx::query_as::<_, Row>(
            "SELECT kind, id, revision, body::text AS body FROM records
             WHERE user_id = $1 AND kind = 'ring'
               AND (body ->> 'startedAtMs')::bigint BETWEEN $2 AND $3
             ORDER BY (body ->> 'startedAtMs')::bigint, id",
        )
        .bind(user_id)
        .bind(from_ms)
        .bind(to_ms)
        .fetch_all(&self.pool)
        .await
        .map_err(|error| DomainError::internal("database.records.list-rings.failed", error))?;
        rows.into_iter()
            .map(|row| match row.read()?.body {
                Some(Content::Plain(Body::Ring(ring))) => Ok(ring),
                _ => Err(unreadable("a ring without its times")),
            })
            .collect()
    }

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
}

#[async_trait]
impl RecordRepository for SqlxRecordRepository {
    async fn sync(
        &self,
        user_id: Uuid,
        cursor: Option<Cursor>,
        changes: &[Change],
        kid: Option<&str>,
        limit: usize,
    ) -> DomainResult<SyncResult> {
        let mut transaction = self.pool.begin().await.map_err(sync_failed)?;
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
        kid: Option<&str>,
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
        let day = match &change.body {
            Some(Content::Plain(Body::Night(night))) => Some(night.day().to_string()),
            _ => None,
        };
        sqlx::query(
            "INSERT INTO records (user_id, kind, id, revision, day, body)
             VALUES ($1, $2, $3, $4, $5::text::date, $6)
             ON CONFLICT (user_id, kind, id) DO UPDATE SET
               revision = excluded.revision, day = excluded.day, body = excluded.body,
               stored_at = now()",
        )
        .bind(self.user_id)
        .bind(change.kind.as_str())
        .bind(change.id)
        .bind(self.revision)
        .bind(day)
        .bind(change.body.as_ref().map(Json))
        .execute(&mut *self.connection)
        .await
        .map_err(sync_failed)?;
        Ok(self.revision)
    }
}
