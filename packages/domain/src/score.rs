use serde::{Deserialize, Serialize};

use crate::{
    analysis::NightAnalysis,
    recording::EPOCH_MS,
    regularity::Regularity,
    sound::{SoundKind, SoundReport},
};

pub const SCORE_VERSION: u32 = 2;

/// Minimum coverage of the night for a score, and of sleep for the optional sound part.
const SMALLEST_COVERAGE: f64 = 70.0;

const EFFICIENCY_TARGET: f64 = 90.0;
const EFFICIENCY_WORST: f64 = 60.0;
const AWAKENINGS_TARGET: f64 = 2.0;
const AWAKENINGS_WORST: f64 = 10.0;
const REGULARITY_TARGET: f64 = 90.0;
const REGULARITY_WORST: f64 = 40.0;
const DEEP_TARGET: f64 = 15.0;
const DEEP_WORST: f64 = 0.0;
/// Sleeping this share of the goal or less gives no points for duration.
const DURATION_WORST: f64 = 0.4;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub enum ScorePartKind {
    /// Seconds asleep against the goal.
    Duration,
    /// Share of the time in bed spent asleep.
    Efficiency,
    /// Number of awakenings.
    Awakenings,
    /// Sleep Regularity Index.
    Regularity,
    /// Estimated deep sleep as a share of the time asleep.
    Deep,
    /// Share of monitored sleep in estimated snoring events.
    Snoring,
}

impl ScorePartKind {
    const ALL: [Self; 6] = [
        Self::Duration,
        Self::Efficiency,
        Self::Awakenings,
        Self::Regularity,
        Self::Deep,
        Self::Snoring,
    ];

    /// Estimates count less. The microphone cannot tell whose snoring it heard.
    fn weight(self) -> u8 {
        match self {
            Self::Duration => 35,
            Self::Efficiency | Self::Regularity => 20,
            Self::Awakenings => 15,
            Self::Deep => 10,
            Self::Snoring => 5,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct ScorePart {
    pub kind: ScorePartKind,
    pub weight: u8,
    /// Value and target in the unit of the kind. `None` when there is no usable data, and the
    /// part is then left out of the total.
    pub value: Option<f64>,
    pub target: f64,
    /// From 0 to 100.
    pub points: Option<u8>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
#[cfg_attr(feature = "schemars", derive(schemars::JsonSchema))]
pub enum ScoreStatus {
    Scored,
    /// Naps have no goal to be measured against.
    Nap,
    /// Too little of the night has readings.
    TooManyGaps,
    /// No sleep was found.
    NoSleep,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct Score {
    pub version: u32,
    pub status: ScoreStatus,
    /// From 0 to 100, present when the status is `Scored`.
    pub total: Option<u8>,
    pub parts: Vec<ScorePart>,
}

/// Scores a night as the weighted average of the parts that have usable data.
#[cfg_attr(feature = "uniffi", uniffi::export)]
pub fn score_night(
    analysis: &NightAnalysis,
    regularity: &Regularity,
    sounds: &SoundReport,
    goal_seconds: u32,
    nap: bool,
) -> Score {
    let parts: Vec<ScorePart> = ScorePartKind::ALL
        .into_iter()
        .map(|kind| score_part(kind, analysis, regularity, sounds, goal_seconds))
        .collect();
    let status = if nap {
        ScoreStatus::Nap
    } else if analysis.coverage() < SMALLEST_COVERAGE {
        ScoreStatus::TooManyGaps
    } else if analysis.statistics.asleep_seconds == 0 {
        ScoreStatus::NoSleep
    } else {
        ScoreStatus::Scored
    };
    Score {
        version: SCORE_VERSION,
        status,
        total: (status == ScoreStatus::Scored).then(|| average_points(&parts)),
        parts,
    }
}

fn score_part(
    kind: ScorePartKind,
    analysis: &NightAnalysis,
    regularity: &Regularity,
    sounds: &SoundReport,
    goal_seconds: u32,
) -> ScorePart {
    let statistics = &analysis.statistics;
    let goal = f64::from(goal_seconds);
    let (value, target, worst) = match kind {
        ScorePartKind::Duration => (
            Some(f64::from(statistics.asleep_seconds)),
            goal,
            goal * DURATION_WORST,
        ),
        ScorePartKind::Efficiency => (statistics.efficiency, EFFICIENCY_TARGET, EFFICIENCY_WORST),
        ScorePartKind::Awakenings => (
            Some(statistics.awakenings.len() as f64),
            AWAKENINGS_TARGET,
            AWAKENINGS_WORST,
        ),
        ScorePartKind::Regularity => (regularity.index, REGULARITY_TARGET, REGULARITY_WORST),
        ScorePartKind::Deep => (statistics.deep_share, DEEP_TARGET, DEEP_WORST),
        ScorePartKind::Snoring => (snoring_share(analysis, sounds), 0.0, 100.0),
    };
    ScorePart {
        kind,
        weight: kind.weight(),
        value,
        target,
        points: value.map(|value| {
            let reached = (value - worst) / (target - worst);
            (reached.clamp(0.0, 1.0) * 100.0).round() as u8
        }),
    }
}

/// Snoring events are ordered and disjoint. Count only their overlap with sleep that the
/// microphone actually covered. An event spanning two epochs remains open for the next one.
fn snoring_share(analysis: &NightAnalysis, sounds: &SoundReport) -> Option<f64> {
    let mut events = sounds
        .events
        .iter()
        .filter(|event| event.kind == SoundKind::Snoring)
        .map(|event| event.interval)
        .peekable();
    let mut listened_ms = 0;
    let mut snoring_ms = 0;
    for (index, epoch) in analysis.epochs.iter().enumerate() {
        let start = analysis.start_ms + index as i64 * EPOCH_MS;
        let level = usize::try_from(start.div_euclid(EPOCH_MS))
            .ok()
            .and_then(|position| sounds.levels.get(position))
            .copied()
            .flatten();
        if !epoch.stage.is_asleep() || level.is_none() {
            continue;
        }
        listened_ms += EPOCH_MS;
        let end = start + EPOCH_MS;
        while let Some(event) = events.peek() {
            if event.start_ms >= end {
                break;
            }
            snoring_ms += (end.min(event.end_ms) - start.max(event.start_ms)).max(0);
            if event.end_ms > end {
                break;
            }
            events.next();
        }
    }
    let asleep_ms = i64::from(analysis.statistics.asleep_seconds) * 1000;
    if listened_ms == 0 || listened_ms as f64 * 100.0 < asleep_ms as f64 * SMALLEST_COVERAGE {
        return None;
    }
    Some(snoring_ms as f64 * 100.0 / listened_ms as f64)
}

fn average_points(parts: &[ScorePart]) -> u8 {
    let (points, weights) = parts
        .iter()
        .filter_map(|part| Some((u32::from(part.points?), u32::from(part.weight))))
        .fold((0, 0), |(sum, weights), (points, weight)| {
            (sum + points * weight, weights + weight)
        });
    ((points + weights / 2) / weights.max(1)) as u8
}
