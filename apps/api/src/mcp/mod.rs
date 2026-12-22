//! Read-only tools for an assistant over the Model Context Protocol (docs/assistants.md).
//!
//! Each request stands on its own, so an access token that was revoked is refused at once.

mod answers;

use std::sync::Arc;

use axum::http::request::Parts;
use jiff::civil::Date;
use jiff::{Timestamp, ToSpan, tz::TimeZone};
use morpheus_core::{DomainError, MAX_LISTED_DAYS, ReportService};
use morpheus_records::Tag;
use rmcp::handler::server::common::Extension;
use rmcp::handler::server::router::tool::ToolRouter;
use rmcp::handler::server::wrapper::Parameters;
use rmcp::model::{Implementation, ServerCapabilities, ServerConfig};
use rmcp::transport::streamable_http_server::session::never::NeverSessionManager;
use rmcp::transport::streamable_http_server::{StreamableHttpServerConfig, StreamableHttpService};
use rmcp::{Json, ServerHandler, tool, tool_handler, tool_router};
use rsauth::AuthUser;
use schemars::JsonSchema;
use serde::Deserialize;
use uuid::Uuid;

use crate::config::AppState;
use crate::helpers::encryption::Encryption;
use crate::mcp::answers::{AlarmList, DaysSummary, NightList, NightReport};

const INSTRUCTIONS: &str = "Sleep history that a phone recorded, read-only. \
    A night belongs to the day on which it began: last night is usually dated yesterday. \
    Compare syncedAt and the date of the latest night with today before you call it last night. \
    Totals and stages are estimates from movement, not measurements, and no medical advice. \
    A missing value means unknown, never zero.";

const USUAL_NIGHTS: usize = 7;
const MAX_NIGHTS: usize = 31;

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
        reports: Arc::clone(&state.reports),
        encryption: state.encryption.clone(),
        tools: Assistant::tools(),
    };
    StreamableHttpService::new(move || Ok(assistant.clone()), Arc::default(), config)
}

#[derive(Clone)]
pub struct Assistant {
    reports: Arc<ReportService>,
    encryption: Encryption,
    tools: ToolRouter<Self>,
}

#[derive(Deserialize, JsonSchema)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct NightsQuery {
    /// First day, for example 2026-12-01. Leave both days out for the latest nights.
    #[schemars(with = "Option<String>")]
    from: Option<Date>,
    /// Last day, at most 400 days in all.
    #[schemars(with = "Option<String>")]
    to: Option<Date>,
    tag: Option<Tag>,
    /// Nights in one answer, from 1 to 31. Usually 7.
    limit: Option<usize>,
    /// `nextCursor` of the answer before, with the same other values.
    cursor: Option<Uuid>,
}

#[derive(Deserialize, JsonSchema)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct NightQuery {
    /// The id from `list_nights`.
    id: Uuid,
}

#[derive(Deserialize, JsonSchema)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct SummaryQuery {
    /// First day, for example 2026-12-01.
    #[schemars(with = "String")]
    from: Date,
    /// Last day, at most 200 days in all.
    #[schemars(with = "String")]
    to: Date,
    /// Leaves nights without this tag out of the averages.
    tag: Option<Tag>,
}

#[derive(Deserialize, JsonSchema)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct AlarmsQuery {
    /// First day, for example 2026-12-01.
    #[schemars(with = "String")]
    from: Date,
    /// Last day, at most 100 days in all.
    #[schemars(with = "String")]
    to: Date,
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
        let user_id = self.find_reader(&parts).await?;
        // Tomorrow, because it can already be the next day where the bed is.
        let to = query.to.unwrap_or_else(|| {
            let today = Timestamp::now().to_zoned_datetime(TimeZone::UTC).date();
            today.saturating_add(1.day())
        });
        let from = query
            .from
            .unwrap_or_else(|| to.saturating_sub((MAX_LISTED_DAYS - 1).days()));
        let limit = query.limit.unwrap_or(USUAL_NIGHTS).clamp(1, MAX_NIGHTS);
        let page = self
            .reports
            .page_nights(user_id, (from, to), query.tag, query.cursor, limit)
            .await
            .map_err(explain)?;
        let account = self
            .reports
            .describe_account(user_id)
            .await
            .map_err(explain)?;
        Ok(Json(NightList::new(page, &account)))
    }

    /// One night in detail: estimated stages, awakenings, score, snoring and alarms.
    #[tool(annotations(title = "Get Night", read_only_hint = true, open_world_hint = false))]
    async fn get_night(
        &self,
        Extension(parts): Extension<Parts>,
        Parameters(query): Parameters<NightQuery>,
    ) -> Result<Json<NightReport>, String> {
        let night = self
            .reports
            .describe_night(self.find_reader(&parts).await?, query.id)
            .await
            .map_err(explain)?;
        Ok(Json(NightReport::from(night)))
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
        let trends = self
            .reports
            .compare_days(
                self.find_reader(&parts).await?,
                query.from,
                query.to,
                query.tag,
            )
            .await
            .map_err(explain)?;
        Ok(Json(DaysSummary::from(trends)))
    }

    /// Every alarm that rang in a range of days, with its snoozes, and the totals.
    #[tool(annotations(title = "List Alarms", read_only_hint = true, open_world_hint = false))]
    async fn list_alarms(
        &self,
        Extension(parts): Extension<Parts>,
        Parameters(query): Parameters<AlarmsQuery>,
    ) -> Result<Json<AlarmList>, String> {
        let history = self
            .reports
            .list_alarms(self.find_reader(&parts).await?, query.from, query.to)
            .await
            .map_err(explain)?;
        Ok(Json(AlarmList::from(history)))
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
    /// The account of the access token that the guard accepted, if the server can read it.
    async fn find_reader(&self, parts: &Parts) -> Result<Uuid, String> {
        let user_id = parts
            .extensions
            .get::<AuthUser>()
            .map(|user| user.user_id.as_uuid())
            .ok_or_else(|| {
                tracing::error!("api.mcp.guard-missing");
                "The server is not set up correctly.".to_owned()
            })?;
        self.encryption
            .require_readable(user_id)
            .await
            .map_err(explain)?;
        Ok(user_id)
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
