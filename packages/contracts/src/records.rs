use morpheus_domain::{NightAnalysis, SoundReport};
use morpheus_records::{Kind, Night, VersionedRecording};
use serde::{Deserialize, Serialize};
use serde_json::value::RawValue;
use utoipa::ToSchema;
use uuid::Uuid;

/// `POST /api/v1/sync`: what this device changed, and how far it has read.
#[derive(Debug, Deserialize, ToSchema)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct SyncRequest {
    /// The cursor of the previous answer. Without one, the answer starts at the oldest record.
    #[serde(default)]
    pub cursor: Option<String>,
    #[serde(default)]
    pub changes: Vec<RecordChange>,
}

#[derive(Debug, Deserialize, ToSchema)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct RecordChange {
    /// `night`, `recording`, `alarm`, `ring` or `settings`.
    #[schema(value_type = String)]
    pub kind: Kind,
    pub id: Uuid,
    /// The revision that was changed, or null for a record that is new to the device.
    #[serde(default)]
    pub base: Option<i64>,
    /// The record as `docs/sync.md` describes it, or null to delete it.
    #[schema(value_type = Option<Object>)]
    pub body: Option<Box<RawValue>>,
}

#[derive(Debug, Serialize, ToSchema)]
#[serde(rename_all = "camelCase")]
pub struct SyncResponse {
    pub cursor: String,
    pub accepted: Vec<AcceptedChange>,
    /// What the server holds in place of each change that it refused.
    pub conflicts: Vec<RecordState>,
    /// Changes of other devices, the oldest first.
    pub changes: Vec<RecordState>,
    /// Sync again with the new cursor for the rest.
    pub more: bool,
}

#[derive(Debug, Serialize, ToSchema)]
#[serde(rename_all = "camelCase")]
pub struct AcceptedChange {
    #[schema(value_type = String)]
    pub kind: Kind,
    pub id: Uuid,
    pub revision: i64,
}

#[derive(Debug, Serialize, ToSchema)]
#[serde(rename_all = "camelCase")]
pub struct RecordState {
    #[schema(value_type = String)]
    pub kind: Kind,
    pub id: Uuid,
    pub revision: i64,
    /// Null for a deleted record.
    #[schema(value_type = Option<Object>)]
    pub body: Option<Box<RawValue>>,
}

#[derive(Debug, Serialize, ToSchema)]
#[serde(rename_all = "camelCase")]
pub struct NightSummary {
    pub id: Uuid,
    pub revision: i64,
    /// The evening a night belongs to, or the day of a nap.
    pub day: String,
    #[schema(value_type = Object)]
    pub night: Night,
}

#[derive(Debug, Serialize, ToSchema)]
#[serde(rename_all = "camelCase")]
pub struct NightDetails {
    #[serde(flatten)]
    pub summary: NightSummary,
    /// Sensor readings, or null for a night without them.
    #[schema(value_type = Option<Object>)]
    pub recording: Option<VersionedRecording>,
    /// Estimated stages and totals with the corrections applied. Null only while the recording of
    /// a tracked night is missing.
    #[schema(value_type = Option<Object>)]
    pub analysis: Option<NightAnalysis>,
    #[schema(value_type = Option<Object>)]
    pub sounds: Option<SoundReport>,
}
