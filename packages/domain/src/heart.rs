use serde::{Deserialize, Serialize};

use crate::{analysis::NightAnalysis, recording::EPOCH_SECONDS};

/// Neighboring epochs that are averaged before the lowest one is looked for, so that a single bad
/// reading does not count.
const LOWEST_EPOCHS: usize = 10;

/// Heart rate during the estimated sleep, in beats per minute. `None` without enough readings.
#[derive(Debug, Clone, Copy, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct HeartReport {
    pub average: Option<f32>,
    /// Lowest average over five minutes.
    pub lowest: Option<f32>,
    /// Time in bed with a heart rate.
    pub measured_seconds: u32,
}

/// `rates` has one value for every epoch of the analysis.
pub fn summarize_heart(analysis: &NightAnalysis, rates: &[Option<f32>]) -> HeartReport {
    let asleep: Vec<Option<f32>> = analysis
        .epochs
        .iter()
        .zip(rates)
        .map(|(epoch, rate)| rate.filter(|_| epoch.stage.is_asleep()))
        .collect();
    HeartReport {
        average: average(&asleep, 1),
        lowest: asleep
            .windows(LOWEST_EPOCHS)
            .filter_map(|epochs| average(epochs, LOWEST_EPOCHS))
            .min_by(f32::total_cmp),
        measured_seconds: rates.iter().flatten().count() as u32 * EPOCH_SECONDS,
    }
}

fn average(rates: &[Option<f32>], fewest: usize) -> Option<f32> {
    let known: Vec<f32> = rates.iter().copied().flatten().collect();
    (known.len() >= fewest).then(|| known.iter().sum::<f32>() / known.len() as f32)
}
