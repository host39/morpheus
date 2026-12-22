//! HTTP adapter: builds the axum app from its dependencies.
//!
//! The server gets its dependencies from [`helpers::bootstrap::ApiContext::create`].
//! Route handlers never wire services themselves.

pub mod config;
pub mod helpers;
pub mod mcp;
pub mod routes;

use std::sync::Arc;

use axum::Router;
use axum::middleware::from_fn;
use morpheus_core::{RecordRepository, RecordService, ReportService};
use morpheus_database::DbPool;
use morpheus_middleware::{
    CorsOptions, catch_panics, cors, deadline, method_not_allowed, not_found, request_id,
    request_logger, security_headers,
};
use rsauth::RsAuth;

pub use crate::config::{AppConfig, AppState};
use crate::helpers::encryption::Encryption;

pub struct AppDependencies {
    pub config: AppConfig,
    pub db: DbPool,
    pub auth: RsAuth,
    pub records: Arc<dyn RecordRepository>,
}

pub fn create_app(dependencies: AppDependencies) -> Router {
    let AppDependencies {
        config,
        db,
        auth,
        records,
    } = dependencies;

    let cors_options = CorsOptions {
        allow_localhost: config.environment.is_local(),
        allowed_origins: config.cors_allowed_origins.clone(),
    };
    let state = AppState {
        config: Arc::new(config),
        db,
        encryption: Encryption::new(&auth),
        records: Arc::new(RecordService::new(
            Arc::clone(&records) as Arc<dyn RecordRepository>
        )),
        reports: Arc::new(ReportService::new(records)),
    };

    let (router, openapi) = routes::router(&auth, &state).split_for_parts();

    let router = router.method_not_allowed_fallback(method_not_allowed);
    let router = match &state.config.web_dir {
        Some(dir) => router.fallback_service(routes::web::router(dir)),
        None => router.fallback(not_found),
    };
    #[cfg(feature = "docs")]
    let router = if state.config.environment.is_local() {
        router.merge(routes::docs::router(openapi))
    } else {
        router
    };
    #[cfg(not(feature = "docs"))]
    drop(openapi);

    // The last layer is the outermost.
    router
        .layer(from_fn(deadline))
        .layer(catch_panics())
        .layer(from_fn(request_logger))
        .layer(from_fn(request_id))
        .layer(from_fn(security_headers))
        .layer(cors(cors_options))
        .with_state(state)
}
