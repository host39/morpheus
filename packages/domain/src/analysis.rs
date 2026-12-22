use serde::{Deserialize, Serialize};

use crate::{
    activity::scale_movement,
    correction::{Correction, Timeline, apply_correction},
    recording::{EPOCH_SECONDS, NightSource, Recording},
    sleep_wake::classify_epochs,
    stages::{Basis, Stage, StagedEpoch, stage_epochs},
    statistics::{Statistics, calculate_statistics},
};

/// Version of every rule behind [`NightAnalysis`]. Raise it when the same recording would give a
/// different result, so that stored results are calculated again.
pub const ANALYSIS_VERSION: u32 = 1;

/// The estimate for one night, after the user's corrections.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct NightAnalysis {
    pub version: u32,
    /// Start of the first epoch, in milliseconds since the recording started. Only a corrected
    /// bedtime moves it away from zero.
    pub start_ms: i64,
    pub epochs: Vec<StagedEpoch>,
    pub statistics: Statistics,
}

/// Estimates stages and totals for one night.
#[cfg_attr(feature = "uniffi", uniffi::export)]
pub fn analyze_night(recording: &Recording, correction: &Correction) -> NightAnalysis {
    let estimate = match recording.source {
        NightSource::Recorded => {
            let activity = scale_movement(recording);
            stage_epochs(&classify_epochs(&activity, &recording.events), &activity)
        }
        NightSource::Manual | NightSource::PhoneUse => Vec::new(),
    };
    let mut timeline = apply_correction(estimate, correction);
    if recording.source != NightSource::Recorded {
        fill_unmeasured_night(&mut timeline);
    }
    NightAnalysis {
        version: ANALYSIS_VERSION,
        start_ms: timeline.start_ms(0),
        statistics: calculate_statistics(&timeline),
        epochs: timeline.epochs,
    }
}

/// Without sensors no reading can be missing, so what is not awake is asleep.
fn fill_unmeasured_night(timeline: &mut Timeline) {
    for epoch in &mut timeline.epochs {
        if epoch.stage == Stage::Unknown {
            *epoch = StagedEpoch {
                stage: Stage::Asleep,
                basis: Basis::Correction,
                confidence: 100,
                activity: None,
            };
        }
    }
}

impl NightAnalysis {
    /// Share of the night with readings, from 0 to 100.
    pub fn coverage(&self) -> f64 {
        let known = self.statistics.in_bed_seconds - self.statistics.unknown_seconds;
        f64::from(known) * 100.0 / f64::from(self.statistics.in_bed_seconds.max(EPOCH_SECONDS))
    }
}
