//! Route modules. Each exposes `router()` with its OpenAPI-documented handlers; mount it here.

#[cfg(feature = "docs")]
pub mod docs;
pub mod health;
pub mod records;
pub mod reports;
pub mod web;

use std::sync::Arc;

use morpheus_contracts::ErrorResponse;
use morpheus_core::ReportService;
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
pub fn router(auth: &RsAuth, reports: Arc<ReportService>) -> OpenApiRouter<AppState> {
    let assistant = OpenApiRouter::new()
        .route_service("/mcp", mcp::service(reports))
        .layer(auth.guard().scope(Scope::Read));
    let guarded = records::router()
        .merge(reports::router())
        .layer(auth.guard());
    OpenApiRouter::with_openapi(ApiDoc::openapi())
        .merge(health::router())
        .nest("/api", auth.router().merge(guarded))
        .merge(assistant)
}
