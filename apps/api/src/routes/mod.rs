//! Route modules. Each exposes `router()` with its OpenAPI-documented handlers; mount it here.

#[cfg(feature = "docs")]
pub mod docs;
pub mod health;
pub mod records;
pub mod reports;
pub mod web;

use axum::extract::DefaultBodyLimit;
use axum::middleware::from_fn;
use morpheus_contracts::ErrorResponse;
use morpheus_middleware::receive_body;
use rsauth::{RsAuth, Scope};
use utoipa::OpenApi;
use utoipa_axum::router::OpenApiRouter;

use crate::config::AppState;
use crate::mcp;

#[derive(OpenApi)]
#[openapi(
    info(
        title = "Morpheus API",
        version = "0.1.0",
        description = "Keeps a copy of the nights of its accounts and merges the changes of their devices."
    ),
    tags(
        (name = "health", description = "Liveness and readiness checks"),
        (name = "records", description = "Nights, recordings, alarms, rings and settings (docs/sync.md)"),
        (name = "reports", description = "Estimates and trends for the web app")
    ),
    components(schemas(ErrorResponse))
)]
pub struct ApiDoc;

/// The health checks are public. RSAuth brings its own routes under `/api/auth` and `/api/admin`
/// and guards everything under `/api/v1`.
///
/// Assistants reach `/mcp` with an access token, which opens nothing else, as a session does not
/// open `/mcp`.
///
/// The guard waits a minute for a body, and a first sync on a slow line takes longer. So a transfer
/// has one guard that lets no stranger send a body, and another one that checks the session again
/// once the body is there.
pub fn router(auth: &RsAuth, state: &AppState) -> OpenApiRouter<AppState> {
    let assistant = OpenApiRouter::new()
        .route_service("/mcp", mcp::service(state))
        .layer(auth.guard().scope(Scope::Read));
    let transfers = records::transfers()
        .layer(auth.guard())
        .layer(from_fn(receive_body))
        .layer(auth.guard().stream())
        .layer(DefaultBodyLimit::max(records::BODY_LIMIT));
    let guarded = records::router()
        .merge(reports::router())
        .layer(auth.guard())
        .merge(transfers);
    OpenApiRouter::with_openapi(ApiDoc::openapi())
        .merge(health::router())
        .nest("/api", auth.router().merge(guarded))
        .merge(assistant)
}
