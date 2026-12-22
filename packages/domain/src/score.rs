use serde::{Deserialize, Serialize};

use crate::{analysis::NightAnalysis, regularity::Regularity};

pub const SCORE_VERSION: u32 = 1;

/// Share of the night that needs readings before it gets a score.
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
}

impl ScorePartKind {
    const ALL: [Self; 5] = [
        Self::Duration,
        Self::Efficiency,
        Self::Awakenings,
        Self::Regularity,
        Self::Deep,
    ];

    /// Deep sleep counts least, because its estimate is the weakest.
    fn weight(self) -> u8 {
        match self {
            Self::Duration => 35,
            Self::Efficiency | Self::Regularity => 20,
            Self::Awakenings => 15,
            Self::Deep => 10,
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
    goal_seconds: u32,
    nap: bool,
) -> Score {
    let parts: Vec<ScorePart> = ScorePartKind::ALL
        .into_iter()
        .map(|kind| score_part(kind, analysis, regularity, goal_seconds))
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

fn average_points(parts: &[ScorePart]) -> u8 {
    let (points, weights) = parts
        .iter()
        .filter_map(|part| Some((u32::from(part.points?), u32::from(part.weight))))
        .fold((0, 0), |(sum, weights), (points, weight)| {
            (sum + points * weight, weights + weight)
        });
    ((points + weights / 2) / weights.max(1)) as u8
}
