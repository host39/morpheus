use serde::{Deserialize, Serialize};

use crate::{correction::Timeline, recording::EPOCH_SECONDS, sleep_wake::find_runs, stages::Stage};

/// Shorter interruptions are not counted as awakenings.
const AWAKENING_EPOCHS: usize = 2;

/// Elapsed milliseconds since the recording started, end exclusive.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct Interval {
    pub start_ms: i64,
    pub end_ms: i64,
}

/// Totals of one night. Shares are from 0 to 100 and missing when there is nothing to divide by.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct Statistics {
    pub in_bed_seconds: u32,
    pub asleep_seconds: u32,
    pub awake_seconds: u32,
    /// Time without readings. Part of `in_bed_seconds` and of nothing else.
    pub unknown_seconds: u32,
    pub light_seconds: u32,
    pub deep_seconds: u32,
    pub rem_seconds: u32,
    /// Asleep as a share of the time in bed with readings.
    pub efficiency: Option<f64>,
    /// Time awake divided by total time in bed, including gaps. Missing if all time is unknown.
    pub awake_share: Option<f64>,
    /// Shares of the time asleep with a known stage.
    pub light_share: Option<f64>,
    pub deep_share: Option<f64>,
    pub rem_share: Option<f64>,
    pub fell_asleep_ms: Option<i64>,
    pub woke_up_ms: Option<i64>,
    pub latency_seconds: Option<u32>,
    pub awakenings: Vec<Interval>,
}

pub(crate) fn calculate_statistics(timeline: &Timeline) -> Statistics {
    let seconds = |matches: fn(Stage) -> bool| {
        let count = timeline
            .epochs
            .iter()
            .filter(|epoch| matches(epoch.stage))
            .count();
        count as u32 * EPOCH_SECONDS
    };
    let asleep_seconds = seconds(Stage::is_asleep);
    let awake_seconds = seconds(|stage| stage == Stage::Awake);
    let light_seconds = seconds(|stage| stage == Stage::Light);
    let deep_seconds = seconds(|stage| stage == Stage::Deep);
    let rem_seconds = seconds(|stage| stage == Stage::Rem);
    let in_bed_seconds = seconds(|_| true);
    let known_seconds = asleep_seconds + awake_seconds;
    let staged_seconds = light_seconds + deep_seconds + rem_seconds;
    let bounds = timeline.sleep_bounds();

    Statistics {
        in_bed_seconds,
        asleep_seconds,
        awake_seconds,
        unknown_seconds: seconds(|stage| stage == Stage::Unknown),
        light_seconds,
        deep_seconds,
        rem_seconds,
        efficiency: share(asleep_seconds, known_seconds),
        awake_share: if known_seconds == 0 {
            None
        } else {
            share(awake_seconds, in_bed_seconds)
        },
        light_share: share(light_seconds, staged_seconds),
        deep_share: share(deep_seconds, staged_seconds),
        rem_share: share(rem_seconds, staged_seconds),
        fell_asleep_ms: bounds.map(|(first, _)| timeline.start_ms(first)),
        woke_up_ms: bounds.map(|(_, end)| timeline.start_ms(end)),
        latency_seconds: bounds.map(|(first, _)| first as u32 * EPOCH_SECONDS),
        awakenings: bounds.map_or_else(Vec::new, |bounds| find_awakenings(timeline, bounds)),
    }
}

fn share(part: u32, whole: u32) -> Option<f64> {
    (whole > 0).then(|| f64::from(part) * 100.0 / f64::from(whole))
}

fn find_awakenings(timeline: &Timeline, (first, end): (usize, usize)) -> Vec<Interval> {
    find_runs(&timeline.epochs[first..end], |epoch| {
        epoch.stage == Stage::Awake
    })
    .into_iter()
    .filter(|(start, stop)| stop - start >= AWAKENING_EPOCHS)
    .map(|(start, stop)| Interval {
        start_ms: timeline.start_ms(first + start),
        end_ms: timeline.start_ms(first + stop),
    })
    .collect()
}
