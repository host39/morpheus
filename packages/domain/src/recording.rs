use serde::{Deserialize, Serialize};

use crate::sound::{HeardSound, NoiseLevel};

/// Length of one entry in every nightly series.
pub const EPOCH_SECONDS: u32 = 30;
pub const EPOCH_MS: i64 = EPOCH_SECONDS as i64 * 1000;

/// Version of the movement and orientation rules for recording sensor data. Raw samples are
/// discarded, so new rules apply to new nights only.
pub const MOVEMENT_VERSION: u32 = 2;

/// Unscaled movement in one epoch, in m/s² with gravity removed.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct Movement {
    pub mean: f32,
    pub peak: f32,
}

/// What the sensors of the phone and the watch reported in one epoch. `None` means unknown, never
/// zero.
#[derive(Debug, Clone, Copy, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct Epoch {
    /// Movement of the phone.
    pub movement: Option<Movement>,
    /// Movement of the watch while it was worn.
    pub wrist: Option<Movement>,
    /// Beats per minute, measured by the watch.
    pub heart_rate: Option<f32>,
    pub lux: Option<f32>,
    pub noise: Option<NoiseLevel>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub enum NightEventKind {
    ScreenOn,
    Unlocked,
    PickedUp,
    ChargerConnected,
    ChargerDisconnected,
    Paused,
    Resumed,
    WatchRemoved,
    WatchWorn,
}

/// Something that happened `at_ms` after the recording started.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct NightEvent {
    pub at_ms: i64,
    pub kind: NightEventKind,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub enum NightSource {
    /// Sensors ran. A gap stays unknown.
    Recorded,
    /// Only times are known, typed in by the user. There are no sensor readings.
    Manual,
    /// Suggested from phone use and accepted by the user. There are no sensor readings.
    PhoneUse,
}

/// The original observations of one night. Corrections never change them.
///
/// Every time inside is elapsed time since the start, so a clock change during the night cannot
/// stretch or shrink it.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct Recording {
    pub source: NightSource,
    pub epochs: Vec<Epoch>,
    pub events: Vec<NightEvent>,
    pub sounds: Vec<HeardSound>,
}
