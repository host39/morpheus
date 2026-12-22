use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::limits::{Invalid, check_moment, check_order, check_text, require};

/// The schedule of one alarm. The phone rings on its own, without asking a server.
///
/// Whether it is on, which day it skips and a sound from the files of the phone stay on that phone.
/// Another device can therefore never turn an alarm off, and two phones ring only if both should.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct Alarm {
    /// Local time in minutes since midnight, wherever the phone is.
    pub minute_of_day: u16,
    /// From Monday on. Empty for an alarm that rings once.
    pub days: Vec<Weekday>,
    pub label: String,
    /// How long before the time light sleep may start the alarm. Zero turns that off.
    pub smart_minutes: u16,
    pub snooze_minutes: u16,
    pub snooze_limit: u16,
    pub challenge_use: ChallengeUse,
    pub challenge: Challenge,
    /// Text of the code to scan, or null while none is chosen.
    pub barcode: Option<String>,
    pub difficulty: Difficulty,
    /// Asks this long after the alarm was dismissed whether the user is awake. Zero is never.
    pub check_after_minutes: u16,
    pub check_answer_minutes: u16,
    pub rise_seconds: u16,
    pub vibrate: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub enum Weekday {
    Monday,
    Tuesday,
    Wednesday,
    Thursday,
    Friday,
    Saturday,
    Sunday,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub enum ChallengeUse {
    Never,
    Snooze,
    Dismiss,
    Both,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub enum Challenge {
    Arithmetic,
    Memory,
    Barcode,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub enum Difficulty {
    Easy,
    Medium,
    Hard,
}

impl Alarm {
    pub(crate) fn check(&self) -> Result<(), Invalid> {
        require(
            self.minute_of_day < 24 * 60,
            "minuteOfDay",
            "is not a time of day",
        )?;
        check_order(&self.days, "days")?;
        check_text(&self.label, 1_000, "label")?;
        // The longest QR code holds 7089 characters.
        check_text(self.barcode.as_deref().unwrap_or(""), 7_089, "barcode")
    }
}

/// One time that an alarm went off, stored once it is over.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct Ring {
    pub alarm_id: Uuid,
    pub scheduled_at_ms: i64,
    /// Earlier than scheduled when light sleep started the alarm.
    pub started_at_ms: i64,
    pub ended_at_ms: i64,
    pub snoozes: u16,
    /// How often the user was asked whether they are awake.
    pub checks: u16,
    pub outcome: Outcome,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
#[cfg_attr(feature = "schemars", derive(schemars::JsonSchema))]
pub enum Outcome {
    Dismissed,
    /// The user stopped it without the challenge.
    Stopped,
    Missed,
}

impl Ring {
    pub(crate) fn check(&self) -> Result<(), Invalid> {
        check_moment(self.scheduled_at_ms, "scheduledAtMs")?;
        check_moment(self.started_at_ms, "startedAtMs")?;
        check_moment(self.ended_at_ms, "endedAtMs")
    }
}
