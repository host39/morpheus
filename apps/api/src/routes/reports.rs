//! Read-only reports on the nights of the signed-in account, behind the guard of RSAuth.

use axum::Json;
use axum::extract::State;
use jiff::civil::Date;
use morpheus_contracts::{
    AccountDetails, DetailsResponse, ErrorResponse, ListResponse, NightDetails, NightEstimate,
    NightOverview, NightReport, Readings, RingDetails, TrendDetails, Versions,
};
use morpheus_domain::list_spans;
use morpheus_middleware::{Caller, HttpError, PathParams, QueryParams};
use morpheus_records::Tag;
use serde::Deserialize;
use utoipa::IntoParams;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;
use uuid::Uuid;

use crate::config::AppState;

pub fn router() -> OpenApiRouter<AppState> {
    OpenApiRouter::new()
        .routes(routes!(read_account))
        .routes(routes!(list_nights))
        .routes(routes!(search_nights))
        .routes(routes!(read_night))
        .routes(routes!(compare_days))
}

/// The sleep goal, and how fresh the records are.
#[utoipa::path(
    get,
    path = "/v1/account",
    tag = "reports",
    security(("bearerAuth" = [])),
    responses(
        (status = OK, body = DetailsResponse<AccountDetails>),
        (status = UNAUTHORIZED, body = ErrorResponse),
    )
)]
async fn read_account(
    State(state): State<AppState>,
    caller: Caller,
) -> Result<Json<DetailsResponse<AccountDetails>>, HttpError> {
    let account = state.reports.describe_account(caller.user_id).await?;
    Ok(Json(DetailsResponse {
        data: AccountDetails {
            goal_minutes: account.goal_minutes,
            synced_at_ms: account.synced_at_ms,
        },
    }))
}

#[derive(Deserialize, IntoParams)]
#[into_params(parameter_in = Query)]
struct Days {
    /// First day, for example `2026-12-01`.
    #[param(value_type = String)]
    from: Date,
    /// Last day, at most 400 days in all.
    #[param(value_type = String)]
    to: Date,
}

/// Nights and naps of a range of days, the oldest first.
#[utoipa::path(
    get,
    path = "/v1/nights",
    tag = "reports",
    security(("bearerAuth" = [])),
    params(Days),
    responses(
        (status = OK, body = ListResponse<NightOverview>),
        (status = BAD_REQUEST, body = ErrorResponse),
        (status = UNAUTHORIZED, body = ErrorResponse),
    )
)]
async fn list_nights(
    State(state): State<AppState>,
    caller: Caller,
    QueryParams(days): QueryParams<Days>,
) -> Result<Json<ListResponse<NightOverview>>, HttpError> {
    let nights = state
        .reports
        .list_nights(caller.user_id, days.from, days.to)
        .await?;
    Ok(Json(to_list(nights)))
}

#[derive(Deserialize, IntoParams)]
#[into_params(parameter_in = Query)]
struct Search {
    /// Part of a note, in any case.
    #[serde(default)]
    text: String,
    /// For example `late_meal`.
    #[param(value_type = Option<String>)]
    tag: Option<Tag>,
}

/// The latest 100 nights with a word in their note or with a tag.
#[utoipa::path(
    get,
    path = "/v1/nights/search",
    tag = "reports",
    security(("bearerAuth" = [])),
    params(Search),
    responses(
        (status = OK, body = ListResponse<NightOverview>),
        (status = BAD_REQUEST, body = ErrorResponse),
        (status = UNAUTHORIZED, body = ErrorResponse),
    )
)]
async fn search_nights(
    State(state): State<AppState>,
    caller: Caller,
    QueryParams(search): QueryParams<Search>,
) -> Result<Json<ListResponse<NightOverview>>, HttpError> {
    let nights = state
        .reports
        .search_nights(caller.user_id, &search.text, search.tag)
        .await?;
    Ok(Json(to_list(nights)))
}

/// One night with the estimates of the current rules and the readings behind them.
#[utoipa::path(
    get,
    path = "/v1/nights/{id}",
    tag = "reports",
    security(("bearerAuth" = [])),
    params(("id" = Uuid, Path)),
    responses(
        (status = OK, body = DetailsResponse<NightDetails>),
        (status = UNAUTHORIZED, body = ErrorResponse),
        (status = NOT_FOUND, body = ErrorResponse),
    )
)]
async fn read_night(
    State(state): State<AppState>,
    caller: Caller,
    PathParams(id): PathParams<Uuid>,
) -> Result<Json<DetailsResponse<NightDetails>>, HttpError> {
    let night = state.reports.describe_night(caller.user_id, id).await?;
    Ok(Json(DetailsResponse {
        data: to_details(night),
    }))
}

#[derive(Deserialize, IntoParams)]
#[into_params(parameter_in = Query)]
struct Period {
    /// First day, for example `2026-12-01`.
    #[param(value_type = String)]
    from: Date,
    /// Last day, at most 200 days in all.
    #[param(value_type = String)]
    to: Date,
    /// Leaves nights without this tag out of the averages.
    #[param(value_type = Option<String>)]
    tag: Option<Tag>,
}

/// A range of days against the same number of days before it.
#[utoipa::path(
    get,
    path = "/v1/trends",
    tag = "reports",
    security(("bearerAuth" = [])),
    params(Period),
    responses(
        (status = OK, body = DetailsResponse<TrendDetails>),
        (status = BAD_REQUEST, body = ErrorResponse),
        (status = UNAUTHORIZED, body = ErrorResponse),
    )
)]
async fn compare_days(
    State(state): State<AppState>,
    caller: Caller,
    QueryParams(period): QueryParams<Period>,
) -> Result<Json<DetailsResponse<TrendDetails>>, HttpError> {
    let trends = state
        .reports
        .compare_days(caller.user_id, period.from, period.to, period.tag)
        .await?;
    Ok(Json(DetailsResponse {
        data: TrendDetails {
            goal_minutes: trends.goal_minutes,
            incomplete_nights: trends.incomplete_nights,
            report: trends.report,
        },
    }))
}

fn to_list(nights: Vec<morpheus_core::NightOverview>) -> ListResponse<NightOverview> {
    ListResponse {
        total: nights.len() as u64,
        items: nights
            .into_iter()
            .map(|overview| NightOverview {
                id: overview.entry.id,
                day: overview.entry.day().to_string(),
                night: overview.entry.night,
                estimate: overview.analysis.map(|analysis| NightEstimate {
                    spans: list_spans(&analysis),
                    statistics: analysis.statistics,
                }),
                rings: overview.rings,
            })
            .collect(),
    }
}

fn to_details(detail: morpheus_core::NightDetail) -> NightDetails {
    NightDetails {
        id: detail.entry.id,
        day: detail.entry.day().to_string(),
        night: detail.entry.night,
        report: detail.measured.map(to_report),
        rings: detail
            .rings
            .into_iter()
            .map(|(ring, alarm)| RingDetails { ring, alarm })
            .collect(),
        goal_minutes: detail.goal_minutes,
        previous: detail.previous,
        next: detail.next,
    }
}

fn to_report(measured: morpheus_core::MeasuredNight) -> NightReport {
    let morpheus_domain::NightReport {
        analysis,
        regularity,
        score,
        lux,
        noise,
        sounds,
    } = measured.report;
    NightReport {
        readings: Readings {
            activity: analysis.epochs.iter().map(|epoch| epoch.activity).collect(),
            lux,
            noise,
        },
        versions: Versions {
            analysis: analysis.version,
            score: score.version,
            movement: measured.movement_version,
            sound: measured.sound_version,
        },
        estimate: NightEstimate {
            spans: list_spans(&analysis),
            statistics: analysis.statistics,
        },
        score,
        regularity,
        events: measured.events,
        sounds: sounds.events,
        listened_seconds: sounds.listened_seconds,
        snoring_seconds: sounds.snoring_seconds,
    }
}

#[cfg(test)]
#[path = "reports/tests.rs"]
mod tests;
