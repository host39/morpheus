//! What the web app shows. `make contracts` writes these types to `apps/web/src/generated`.

use morpheus_domain::{
    HeartReport, NightEvent, Regularity, Score, SoundEvent, StageSpan, Statistics, TrendReport,
};
use morpheus_records::{Alarm, Night, Ring};
use serde::Serialize;
#[cfg(feature = "typescript")]
use ts_rs::TS;
use utoipa::ToSchema;
use uuid::Uuid;

#[derive(Debug, Serialize, ToSchema)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "typescript", derive(TS), ts(export))]
pub struct AccountDetails {
    pub goal_minutes: u16,
    /// When a phone last synced, in UTC milliseconds.
    pub synced_at_ms: Option<i64>,
}

/// A night or nap in a list. Times inside a night are milliseconds since it started.
#[derive(Debug, Serialize, ToSchema)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "typescript", derive(TS), ts(export))]
pub struct NightOverview {
    pub id: Uuid,
    /// The evening a night belongs to, or the day of a nap.
    pub day: String,
    #[schema(value_type = Object)]
    pub night: Night,
    /// Null only while the recording of a tracked night is missing.
    pub estimate: Option<NightEstimate>,
    /// Alarms that went off during the night.
    #[schema(value_type = Vec<Object>)]
    pub rings: Vec<Ring>,
}

/// Estimated stages and totals with the corrections applied.
#[derive(Debug, Serialize, ToSchema)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "typescript", derive(TS), ts(export))]
pub struct NightEstimate {
    #[schema(value_type = Object)]
    pub statistics: Statistics,
    /// The whole time in bed. Time without readings has the stage `unknown`.
    #[schema(value_type = Vec<Object>)]
    pub spans: Vec<StageSpan>,
}

#[derive(Debug, Serialize, ToSchema)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "typescript", derive(TS), ts(export))]
pub struct NightDetails {
    pub id: Uuid,
    pub day: String,
    #[schema(value_type = Object)]
    pub night: Night,
    /// Null only while the recording of a tracked night is missing.
    pub report: Option<NightReport>,
    pub rings: Vec<RingDetails>,
    pub goal_minutes: u16,
    /// The nights before and after this one, naps included.
    pub previous: Option<Uuid>,
    pub next: Option<Uuid>,
}

#[derive(Debug, Serialize, ToSchema)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "typescript", derive(TS), ts(export))]
pub struct NightReport {
    pub estimate: NightEstimate,
    #[schema(value_type = Object)]
    pub score: Score,
    #[schema(value_type = Object)]
    pub regularity: Regularity,
    /// Readings in steps of 30 seconds from the start of the first span. Null is a gap.
    pub readings: Readings,
    #[schema(value_type = Vec<Object>)]
    pub events: Vec<NightEvent>,
    #[schema(value_type = Vec<Object>)]
    pub sounds: Vec<SoundEvent>,
    /// Time in which the microphone ran.
    pub listened_seconds: u32,
    pub snoring_seconds: u32,
    /// Heart rate while asleep, from a watch.
    #[schema(value_type = Object)]
    pub heart: HeartReport,
    pub versions: Versions,
}

#[derive(Debug, Serialize, ToSchema)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "typescript", derive(TS), ts(export))]
pub struct Readings {
    /// Movement from 0 to 1 against the rest of the night.
    pub activity: Vec<Option<f32>>,
    /// Light in lux.
    pub lux: Vec<Option<f32>>,
    /// Noise in dB above the quietest part of the night.
    pub noise: Vec<Option<f32>>,
    /// Beats per minute from a watch.
    pub heart_rates: Vec<Option<f32>>,
    /// Whether the movement comes from a watch and not from the phone.
    pub from_wrist: Vec<bool>,
}

/// Versions of the rules behind a report. Those of the phone are null without a recording.
#[derive(Debug, Serialize, ToSchema)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "typescript", derive(TS), ts(export))]
pub struct Versions {
    pub analysis: u32,
    pub score: u32,
    pub movement: Option<u32>,
    pub sound: Option<u32>,
}

#[derive(Debug, Serialize, ToSchema)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "typescript", derive(TS), ts(export))]
pub struct RingDetails {
    #[schema(value_type = Object)]
    pub ring: Ring,
    /// The alarm as it is set now, or null once it is deleted.
    #[schema(value_type = Option<Object>)]
    pub alarm: Option<Alarm>,
}

/// Days are counted from 1970-01-01, and clock times in minutes from noon of their day.
#[derive(Debug, Serialize, ToSchema)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "typescript", derive(TS), ts(export))]
pub struct TrendDetails {
    pub goal_minutes: u16,
    /// Nights of the period whose recording is missing. They are in no average.
    pub incomplete_nights: u32,
    #[schema(value_type = Object)]
    pub report: TrendReport,
}
