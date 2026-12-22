//! Records of the signed-in account (`docs/sync.md`), behind the guard of RSAuth.

use std::sync::Arc;

use axum::Json;
use axum::body::{Body as ResponseBody, Bytes};
use axum::extract::{DefaultBodyLimit, State};
use axum::http::header::{CONTENT_DISPOSITION, CONTENT_TYPE};
use axum::http::{HeaderName, StatusCode};
use futures_util::stream;
use morpheus_contracts::{
    AcceptedChange, DetailsResponse, ErrorResponse, ListResponse, OutdatedQuery, RecordChange,
    RecordState, RecordsQuery, RecordsResponse, SyncRequest, SyncResponse,
};
use morpheus_core::{BoxError, Cursor, DomainError, DomainResult, MAX_CHANGES, RecordService};
use morpheus_middleware::{Caller, HttpError, JsonBody, PathParams, QueryParams};
use morpheus_records::{Change, Content, Kind, ReadError, Record};
use serde::Serialize;
use serde_json::value::to_raw_value;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;
use uuid::Uuid;

use crate::config::AppState;
use crate::helpers::encryption::Encryption;

/// Room for more than a hundred recordings. A device with more of them syncs several times.
const BODY_LIMIT: usize = 16 * 1024 * 1024;

pub fn router() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(sync))
        .routes(routes!(decrypt))
        .layer(DefaultBodyLimit::max(BODY_LIMIT))
        .routes(routes!(list_records, clear))
        .routes(routes!(list_outdated))
        .routes(routes!(read_recording))
        .routes(routes!(export))
}

/// Sends the changes of this device and gets those of the others.
#[utoipa::path(
    post,
    path = "/v1/sync",
    tag = "records",
    security(("bearerAuth" = [])),
    request_body = SyncRequest,
    responses(
        (status = OK, body = SyncResponse),
        (status = BAD_REQUEST, description = "A change is not valid, and none was stored", body = ErrorResponse),
        (status = UNAUTHORIZED, body = ErrorResponse),
        (status = CONFLICT, description = "The cursor is of another history (`CURSOR_UNKNOWN`). Or the account is encrypted \
            and a record is not (`ENCRYPTION_REQUIRED`), or not with the current key (`ENCRYPTION_KEY_REPLACED`), or a record \
            is encrypted and the account is not (`ENCRYPTION_OFF`)", body = ErrorResponse),
        (status = PAYLOAD_TOO_LARGE, description = "Over 16 MiB", body = ErrorResponse),
    )
)]
async fn sync(
    State(state): State<AppState>,
    caller: Caller,
    JsonBody(request): JsonBody<SyncRequest>,
) -> Result<Json<SyncResponse>, HttpError> {
    let changes = read_changes(&request)?;
    let kid = state.encryption.admit(caller.user_id, &changes).await?;
    exchange(
        &state,
        caller.user_id,
        request.cursor,
        &changes,
        kid.as_deref(),
    )
    .await
}

/// `/v1/sync` for a device that turns encryption off: it takes plain records only, although the
/// account is still encrypted. That lasts until none is left that needs the key.
#[utoipa::path(
    post,
    path = "/v1/decrypt",
    tag = "records",
    security(("bearerAuth" = [])),
    request_body = SyncRequest,
    responses(
        (status = OK, description = "`outdated` tells whether encrypted records are left", body = SyncResponse),
        (status = BAD_REQUEST, description = "A change is not valid, and none was stored", body = ErrorResponse),
        (status = UNAUTHORIZED, body = ErrorResponse),
        (status = CONFLICT, description = "The cursor is of another history (`CURSOR_UNKNOWN`), or a record is encrypted (`ENCRYPTION_OFF`)", body = ErrorResponse),
        (status = PAYLOAD_TOO_LARGE, description = "Over 16 MiB", body = ErrorResponse),
    )
)]
async fn decrypt(
    State(state): State<AppState>,
    caller: Caller,
    JsonBody(request): JsonBody<SyncRequest>,
) -> Result<Json<SyncResponse>, HttpError> {
    let changes = read_changes(&request)?;
    Encryption::admit_plain(&changes)?;
    exchange(&state, caller.user_id, request.cursor, &changes, None).await
}

fn read_cursor(cursor: Option<String>) -> DomainResult<Option<Cursor>> {
    cursor
        .map(|cursor| cursor.parse::<Cursor>())
        .transpose()
        .map_err(|()| DomainError::validation("The cursor is malformed.").with_field("cursor"))
}

fn read_changes(request: &SyncRequest) -> DomainResult<Vec<Change>> {
    request
        .changes
        .iter()
        // One more than allowed, so that the service refuses the request without reading the rest.
        .take(MAX_CHANGES + 1)
        .enumerate()
        .map(|(position, change)| read_change(position, change))
        .collect()
}

async fn exchange(
    state: &AppState,
    user_id: Uuid,
    cursor: Option<String>,
    changes: &[Change],
    kid: Option<&str>,
) -> Result<Json<SyncResponse>, HttpError> {
    let cursor = read_cursor(cursor)?;
    let result = state.records.sync(user_id, cursor, changes, kid).await?;
    tracing::info!(
        user_id = %user_id,
        accepted = result.accepted.len(),
        conflicts = result.conflicts.len(),
        sent = result.changes.len(),
        "api.records.synced"
    );
    Ok(Json(SyncResponse {
        cursor: result.cursor.to_string(),
        accepted: result
            .accepted
            .into_iter()
            .map(|accepted| AcceptedChange {
                kind: accepted.kind,
                id: accepted.id,
                revision: accepted.revision,
            })
            .collect(),
        conflicts: to_states(result.conflicts)?,
        changes: to_states(result.changes)?,
        more: result.more,
        outdated: result.outdated,
    }))
}

/// Everything but the recordings, for a browser that opens the records itself. Unlike a sync it
/// changes nothing.
#[utoipa::path(
    get,
    path = "/v1/records",
    tag = "records",
    security(("bearerAuth" = [])),
    params(RecordsQuery),
    responses(
        (status = OK, body = RecordsResponse),
        (status = BAD_REQUEST, body = ErrorResponse),
        (status = UNAUTHORIZED, body = ErrorResponse),
        (status = CONFLICT, description = "The cursor is of another history (`CURSOR_UNKNOWN`)", body = ErrorResponse),
    )
)]
async fn list_records(
    State(state): State<AppState>,
    caller: Caller,
    QueryParams(query): QueryParams<RecordsQuery>,
) -> Result<Json<RecordsResponse>, HttpError> {
    let cursor = read_cursor(query.cursor)?;
    let (page, synced_at_ms) = state.records.list_changes(caller.user_id, cursor).await?;
    Ok(Json(RecordsResponse {
        cursor: page.cursor.to_string(),
        records: to_states(page.records)?,
        more: page.more,
        synced_at_ms,
    }))
}

/// Some of the records that the current key did not encrypt, the oldest first. A device sends them
/// back encrypted again, or plain once encryption is off.
#[utoipa::path(
    get,
    path = "/v1/records/outdated",
    tag = "records",
    security(("bearerAuth" = [])),
    params(OutdatedQuery),
    responses(
        (status = OK, description = "Empty at the end", body = ListResponse<RecordState>),
        (status = BAD_REQUEST, body = ErrorResponse),
        (status = UNAUTHORIZED, body = ErrorResponse),
    )
)]
async fn list_outdated(
    State(state): State<AppState>,
    caller: Caller,
    QueryParams(query): QueryParams<OutdatedQuery>,
) -> Result<Json<ListResponse<RecordState>>, HttpError> {
    let kid = match query.plain {
        true => None,
        false => state.encryption.find_kid(caller.user_id).await?,
    };
    let items = state
        .records
        .list_outdated(caller.user_id, kid.as_deref(), query.after)
        .await?;
    Ok(Json(ListResponse {
        total: items.len() as u64,
        items: to_states(items)?,
    }))
}

fn read_change(position: usize, change: &RecordChange) -> DomainResult<Change> {
    let body = change
        .body
        .as_ref()
        .map(|body| Content::read(change.kind, body.get()))
        .transpose()
        .map_err(|error| refuse(position, &error))?;
    Ok(Change {
        kind: change.kind,
        id: change.id,
        base: change.base,
        body,
    })
}

/// Refused requests are logged, so the message must not repeat what the record says.
fn refuse(position: usize, error: &ReadError) -> DomainError {
    let field = format!("changes[{position}].body");
    match error {
        ReadError::Invalid(invalid) => {
            DomainError::validation(format!("{invalid}.")).with_field(format!("{field}.{}", invalid.field))
        }
        ReadError::Json(error) => DomainError::validation(
            "The record does not have the form that this server knows. Update the server if the app is newer.",
        )
        .with_field(field)
        .with_context("column", error.column()),
    }
}

fn to_states(records: Vec<Record>) -> DomainResult<Vec<RecordState>> {
    records
        .into_iter()
        .map(|record| {
            Ok(RecordState {
                kind: record.kind,
                id: record.id,
                revision: record.revision,
                body: record
                    .body
                    .map(|body| to_raw_value(&body))
                    .transpose()
                    .map_err(|error| DomainError::internal("api.records.write.failed", error))?,
            })
        })
        .collect()
}

/// The sensor readings of a night, for a phone that lacks them.
#[utoipa::path(
    get,
    path = "/v1/recordings/{id}",
    tag = "records",
    security(("bearerAuth" = [])),
    params(("id" = Uuid, Path, description = "Id of the night")),
    responses(
        (status = OK, description = "`data` is the body of the record", body = DetailsResponse<Object>),
        (status = UNAUTHORIZED, body = ErrorResponse),
        (status = NOT_FOUND, body = ErrorResponse),
    )
)]
async fn read_recording(
    State(state): State<AppState>,
    caller: Caller,
    PathParams(id): PathParams<Uuid>,
) -> Result<Json<DetailsResponse<Content>>, HttpError> {
    let data = state.records.find_recording(caller.user_id, id).await?;
    Ok(Json(DetailsResponse { data }))
}

/// Everything in the account as a file. Each line is a change that `/v1/sync` accepts, so an export
/// can go into another account or server. The records of an encrypted account stay encrypted, and
/// their key does not leave the account.
#[utoipa::path(
    get,
    path = "/v1/export",
    tag = "records",
    security(("bearerAuth" = [])),
    responses(
        (status = OK, content_type = "application/x-ndjson", body = String),
        (status = UNAUTHORIZED, body = ErrorResponse),
    )
)]
async fn export(
    State(state): State<AppState>,
    caller: Caller,
) -> ([(HeaderName, &'static str); 2], ResponseBody) {
    let headers = [
        (CONTENT_TYPE, "application/x-ndjson"),
        (
            CONTENT_DISPOSITION,
            "attachment; filename=\"morpheus.ndjson\"",
        ),
    ];
    let pages = stream::try_unfold(0, move |revision| {
        write_page(Arc::clone(&state.records), caller.user_id, revision)
    });
    (headers, ResponseBody::from_stream(pages))
}

/// One line of an export.
#[derive(Serialize)]
struct Line<'a> {
    kind: Kind,
    id: Uuid,
    body: &'a Option<Content>,
}

async fn write_page(
    records: Arc<RecordService>,
    user_id: Uuid,
    revision: i64,
) -> Result<Option<(Bytes, i64)>, BoxError> {
    let page = records.list_after(user_id, revision).await?;
    let Some(last) = page.last().map(|record| record.revision) else {
        return Ok(None);
    };
    let mut lines = Vec::new();
    for record in page {
        let line = Line {
            kind: record.kind,
            id: record.id,
            body: &record.body,
        };
        serde_json::to_writer(&mut lines, &line)?;
        lines.push(b'\n');
    }
    Ok(Some((lines.into(), last)))
}

/// Deletes every record of the account at once. The account itself stays.
#[utoipa::path(
    delete,
    path = "/v1/records",
    tag = "records",
    security(("bearerAuth" = [])),
    responses(
        (status = NO_CONTENT),
        (status = UNAUTHORIZED, body = ErrorResponse),
    )
)]
async fn clear(State(state): State<AppState>, caller: Caller) -> Result<StatusCode, HttpError> {
    let deleted = state.records.clear(caller.user_id).await?;
    tracing::info!(user_id = %caller.user_id, deleted, "api.records.cleared");
    Ok(StatusCode::NO_CONTENT)
}

#[cfg(test)]
mod phone_tests;
#[cfg(test)]
mod tests;
