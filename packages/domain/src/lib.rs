//! Sleep rules shared by every Morpheus client.
//!
//! The same input gives the same result on the phone, the server and the web, so this crate does
//! no IO, reads no clock and uses only arithmetic that IEEE 754 defines exactly.

mod activity;
mod analysis;
mod correction;
mod heart;
mod quiet_period;
mod recorder;
mod recording;
mod regularity;
mod report;
mod score;
mod sleep_wake;
mod smart_wake;
mod sound;
mod stages;
mod statistics;
mod trends;

pub use analysis::{ANALYSIS_VERSION, NightAnalysis, analyze_night};
pub use correction::{AwakeEdit, Correction};
pub use heart::{HeartReport, summarize_heart};
pub use quiet_period::{QuietPeriod, find_quiet_period};
pub use recorder::{FinishedEpochs, Place, Recorder};
pub use recording::{
    EPOCH_MS, EPOCH_SECONDS, Epoch, MOVEMENT_VERSION, Movement, NightEvent, NightEventKind,
    NightSource, Recording,
};
pub use regularity::{
    REGULARITY_DAYS, REGULARITY_PAIRS, Regularity, SleepPeriod, calculate_regularity,
};
pub use report::{
    NightReport, StageSpan, TrendDay, TrendReport, TrendWeek, compare_days, list_spans,
    report_night,
};
pub use score::{SCORE_VERSION, Score, ScorePart, ScorePartKind, ScoreStatus, score_night};
pub use smart_wake::sleeps_lightly;
pub use sound::{
    HeardSound, NoiseLevel, SOUND_VERSION, SoundEvent, SoundKind, SoundReport, summarize_sounds,
};
pub use stages::{Basis, Stage, StagedEpoch};
pub use statistics::{Interval, Statistics};
pub use trends::{Trend, TrendPoint, build_trend_point, night_day, summarize_trend};

#[cfg(feature = "uniffi")]
uniffi::setup_scaffolding!();
