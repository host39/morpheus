//! Records of the signed-in account (`docs/sync.md`), behind the guard of RSAuth.

use std::sync::Arc;

use axum::Json;
use axum::body::{Body as ResponseBody, Bytes};
use axum::extract::{DefaultBodyLimit, State};
use axum::http::header::{CONTENT_DISPOSITION, CONTENT_TYPE};
use axum::http::{HeaderName, StatusCode};
use futures_util::stream;
use morpheus_contracts::{
    AcceptedChange, DetailsResponse, ErrorResponse, RecordChange, RecordState, SyncRequest,
    SyncResponse,
};
use morpheus_core::{BoxError, Cursor, DomainError, DomainResult, MAX_CHANGES, RecordService};
use morpheus_middleware::{Caller, HttpError, JsonBody, PathParams};
use morpheus_records::{Body, Change, Kind, ReadError, Record, VersionedRecording};
use serde::Serialize;
use serde_json::value::to_raw_value;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;
use uuid::Uuid;

use crate::config::AppState;

/// Room for more than a hundred recordings. A device with more of them syncs several times.
const BODY_LIMIT: usize = 16 * 1024 * 1024;

pub fn router() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(sync))
        .layer(DefaultBodyLimit::max(BODY_LIMIT))
        .routes(routes!(read_recording))
        .routes(routes!(export))
        .routes(routes!(clear))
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
        (status = CONFLICT, description = "The cursor is of another history (`CURSOR_UNKNOWN`)", body = ErrorResponse),
        (status = PAYLOAD_TOO_LARGE, description = "Over 16 MiB", body = ErrorResponse),
    )
)]
async fn sync(
    State(state): State<AppState>,
    caller: Caller,
    JsonBody(request): JsonBody<SyncRequest>,
) -> Result<Json<SyncResponse>, HttpError> {
    let cursor = request
        .cursor
        .map(|cursor| cursor.parse::<Cursor>())
        .transpose()
        .map_err(|()| DomainError::validation("The cursor is malformed.").with_field("cursor"))?;
    let changes = request
        .changes
        .iter()
        // One more than allowed, so that the service refuses the request without reading the rest.
        .take(MAX_CHANGES + 1)
        .enumerate()
        .map(|(position, change)| read_change(position, change))
        .collect::<DomainResult<Vec<_>>>()?;
    let result = state.records.sync(caller.user_id, cursor, &changes).await?;
    tracing::info!(
        user_id = %caller.user_id,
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
    }))
}

fn read_change(position: usize, change: &RecordChange) -> DomainResult<Change> {
    let body = change
        .body
        .as_ref()
        .map(|body| Body::read(change.kind, body.get()))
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
) -> Result<Json<DetailsResponse<VersionedRecording>>, HttpError> {
    let data = state.records.find_recording(caller.user_id, id).await?;
    Ok(Json(DetailsResponse { data }))
}

/// Everything in the account as a file. Each line is a change that `/v1/sync` accepts, so an export
/// can go into another account or server.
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
    body: &'a Option<Body>,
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
