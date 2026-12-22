//! Read-only reports on the nights of the signed-in account, behind the guard of RSAuth.

use axum::Json;
use axum::extract::State;
use jiff::civil::Date;
use morpheus_contracts::{
    AccountDetails, DetailsResponse, ErrorResponse, ListResponse, NightDetails, NightOverview,
    TrendDetails,
};
use morpheus_middleware::{HttpError, PathParams, QueryParams};
use morpheus_presenter::{to_account, to_details, to_list, to_trends};
use morpheus_records::Tag;
use serde::Deserialize;
use utoipa::IntoParams;
use utoipa_axum::router::OpenApiRouter;
use utoipa_axum::routes;
use uuid::Uuid;

use crate::config::AppState;
use crate::helpers::encryption::Reader;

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
        (status = CONFLICT, description = "The account is encrypted, so only its devices can calculate this (`ACCOUNT_ENCRYPTED`)", body = ErrorResponse),
    )
)]
async fn read_account(
    State(state): State<AppState>,
    reader: Reader,
) -> Result<Json<DetailsResponse<AccountDetails>>, HttpError> {
    let account = state.reports.describe_account(reader.user_id).await?;
    Ok(Json(DetailsResponse {
        data: to_account(account),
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
        (status = CONFLICT, description = "The account is encrypted, so only its devices can calculate this (`ACCOUNT_ENCRYPTED`)", body = ErrorResponse),
    )
)]
async fn list_nights(
    State(state): State<AppState>,
    reader: Reader,
    QueryParams(days): QueryParams<Days>,
) -> Result<Json<ListResponse<NightOverview>>, HttpError> {
    let nights = state
        .reports
        .list_nights(reader.user_id, days.from, days.to)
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
        (status = CONFLICT, description = "The account is encrypted, so only its devices can calculate this (`ACCOUNT_ENCRYPTED`)", body = ErrorResponse),
    )
)]
async fn search_nights(
    State(state): State<AppState>,
    reader: Reader,
    QueryParams(search): QueryParams<Search>,
) -> Result<Json<ListResponse<NightOverview>>, HttpError> {
    let nights = state
        .reports
        .search_nights(reader.user_id, &search.text, search.tag)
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
        (status = CONFLICT, description = "The account is encrypted, so only its devices can calculate this (`ACCOUNT_ENCRYPTED`)", body = ErrorResponse),
        (status = NOT_FOUND, body = ErrorResponse),
    )
)]
async fn read_night(
    State(state): State<AppState>,
    reader: Reader,
    PathParams(id): PathParams<Uuid>,
) -> Result<Json<DetailsResponse<NightDetails>>, HttpError> {
    let night = state.reports.describe_night(reader.user_id, id).await?;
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
        (status = CONFLICT, description = "The account is encrypted, so only its devices can calculate this (`ACCOUNT_ENCRYPTED`)", body = ErrorResponse),
    )
)]
async fn compare_days(
    State(state): State<AppState>,
    reader: Reader,
    QueryParams(period): QueryParams<Period>,
) -> Result<Json<DetailsResponse<TrendDetails>>, HttpError> {
    let trends = state
        .reports
        .compare_days(reader.user_id, period.from, period.to, period.tag)
        .await?;
    Ok(Json(DetailsResponse {
        data: to_trends(trends),
    }))
}

#[cfg(test)]
#[path = "reports/tests.rs"]
mod tests;
