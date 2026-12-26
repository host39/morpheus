//! Read-only tools for an assistant over the Model Context Protocol (docs/assistants.md).
//!
//! Each request stands on its own, so an access token that was revoked is refused at once.

use std::sync::Arc;

use axum::http::request::Parts;
use jiff::Timestamp;
use morpheus_core::DomainError;
use morpheus_presenter::assistant::{
    self, AlarmList, AlarmsQuery, DaysSummary, NightList, NightQuery, NightReport, NightsQuery,
    SummaryQuery,
};
use rmcp::handler::server::common::Extension;
use rmcp::handler::server::router::tool::ToolRouter;
use rmcp::handler::server::wrapper::Parameters;
use rmcp::model::{Implementation, ServerCapabilities, ServerConfig};
use rmcp::transport::streamable_http_server::session::never::NeverSessionManager;
use rmcp::transport::streamable_http_server::{StreamableHttpServerConfig, StreamableHttpService};
use rmcp::{Json, ServerHandler, tool, tool_handler, tool_router};
use rsauth::AuthUser;
use uuid::Uuid;

use crate::config::AppState;
use crate::helpers::report_job::ReportJobs;

const INSTRUCTIONS: &str = "Sleep history that a phone recorded, read-only. \
    A night belongs to the day on which it began: last night is usually dated yesterday. \
    Compare syncedAt and the date of the latest night with today before you call it last night. \
    Totals and stages are estimates from movement, not measurements, and no medical advice. \
    A missing value means unknown, never zero.";

pub type McpService = StreamableHttpService<Assistant, NeverSessionManager>;

/// The handler of `/mcp`. The guard of RSAuth has to be in front of it.
pub fn service(state: &AppState) -> McpService {
    // A page that a browser shows has no business here. The name of the host does not matter,
    // because nobody gets in without a token.
    let config = StreamableHttpServerConfig::default()
        .with_legacy_session_mode(false)
        .with_json_response(true)
        .disable_allowed_hosts()
        .enforce_origin_validation();
    let assistant = Assistant {
        jobs: ReportJobs::new(
            Arc::clone(&state.records),
            Arc::clone(&state.encryption.vaults),
        ),
        tools: Assistant::tools(),
    };
    StreamableHttpService::new(move || Ok(assistant.clone()), Arc::default(), config)
}

#[derive(Clone)]
pub struct Assistant {
    jobs: ReportJobs,
    tools: ToolRouter<Self>,
}

#[tool_router(router = tools)]
impl Assistant {
    /// Nights and naps, the latest first, with times, totals and the alarms that rang.
    #[tool(annotations(title = "List Nights", read_only_hint = true, open_world_hint = false))]
    async fn list_nights(
        &self,
        Extension(parts): Extension<Parts>,
        Parameters(query): Parameters<NightsQuery>,
    ) -> Result<Json<NightList>, String> {
        let user_id = Self::find_reader(&parts)?;
        let query = &query;
        self.jobs
            .run(user_id, |reports, account| async move {
                assistant::list_nights(&reports, account, query, Timestamp::now()).await
            })
            .await
            .map(Json)
            .map_err(explain)
    }

    /// One night in detail: estimated stages, awakenings, score, snoring and alarms.
    #[tool(annotations(title = "Get Night", read_only_hint = true, open_world_hint = false))]
    async fn get_night(
        &self,
        Extension(parts): Extension<Parts>,
        Parameters(query): Parameters<NightQuery>,
    ) -> Result<Json<NightReport>, String> {
        let user_id = Self::find_reader(&parts)?;
        let query = &query;
        self.jobs
            .run(user_id, |reports, account| async move {
                assistant::get_night(&reports, account, query).await
            })
            .await
            .map(Json)
            .map_err(explain)
    }

    /// Averages, sleep debt and regularity of a range of days, week by week and against as many
    /// days before.
    #[tool(annotations(
        title = "Summarize Days",
        read_only_hint = true,
        open_world_hint = false
    ))]
    async fn summarize_days(
        &self,
        Extension(parts): Extension<Parts>,
        Parameters(query): Parameters<SummaryQuery>,
    ) -> Result<Json<DaysSummary>, String> {
        let user_id = Self::find_reader(&parts)?;
        let query = &query;
        self.jobs
            .run(user_id, |reports, account| async move {
                assistant::summarize_days(&reports, account, query).await
            })
            .await
            .map(Json)
            .map_err(explain)
    }

    /// Every alarm that rang in a range of days, with its snoozes, and the totals.
    #[tool(annotations(title = "List Alarms", read_only_hint = true, open_world_hint = false))]
    async fn list_alarms(
        &self,
        Extension(parts): Extension<Parts>,
        Parameters(query): Parameters<AlarmsQuery>,
    ) -> Result<Json<AlarmList>, String> {
        let user_id = Self::find_reader(&parts)?;
        let query = &query;
        self.jobs
            .run(user_id, |reports, account| async move {
                assistant::list_alarms(&reports, account, query).await
            })
            .await
            .map(Json)
            .map_err(explain)
    }
}

#[tool_handler(router = self.tools)]
impl ServerHandler for Assistant {
    fn get_info(&self) -> ServerConfig {
        ServerConfig::new(ServerCapabilities::builder().enable_tools().build())
            .with_server_info(
                Implementation::new("morpheus", env!("CARGO_PKG_VERSION")).with_title("Morpheus"),
            )
            .with_instructions(INSTRUCTIONS)
    }
}

impl Assistant {
    /// The account of the access token that the guard accepted.
    fn find_reader(parts: &Parts) -> Result<Uuid, String> {
        parts
            .extensions
            .get::<AuthUser>()
            .map(|user| user.user_id.as_uuid())
            .ok_or_else(|| {
                tracing::error!("api.mcp.guard-missing");
                "The server is not set up correctly.".to_owned()
            })
    }
}

/// What the assistant reads. The reason of a failure in the server stays in its log.
fn explain(error: DomainError) -> String {
    match error {
        DomainError::Internal { key, source } => {
            tracing::error!(key, error = ?source, "api.mcp.failed");
            "The server failed. Try again later.".to_owned()
        }
        error => error.to_string(),
    }
}

#[cfg(test)]
mod tests;
