use serde::{Deserialize, Serialize};

use crate::sleep_wake::{SleepState, find_runs};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub enum Stage {
    Awake,
    /// Asleep according to the user, at an unknown depth.
    Asleep,
    Light,
    Deep,
    Rem,
    /// The sensors reported nothing. Never counted as sleep.
    Unknown,
}

impl Stage {
    pub fn is_asleep(self) -> bool {
        matches!(self, Self::Asleep | Self::Light | Self::Deep | Self::Rem)
    }
}

/// What a stage was decided from.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub enum Basis {
    Nothing,
    Movement,
    /// Phone use or the charger showed that the person was awake.
    Event,
    /// The user entered or corrected it.
    Correction,
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct StagedEpoch {
    pub stage: Stage,
    pub basis: Basis,
    /// From 0 to 100. A judgement about the method, not a measured accuracy.
    pub confidence: u8,
    /// Movement from 0 to 1 against the rest of the night, for the actigraph.
    pub activity: Option<f32>,
}

const MINUTE: usize = 2;

/// Movement is averaged over this many epochs on each side.
const RESTLESSNESS_EPOCHS: usize = 5 * MINUTE;
/// The person hardly moves in deep sleep.
const DEEP_RESTLESSNESS: f64 = 0.04;
const DEEP_EPOCHS: usize = 10 * MINUTE;
/// Deep sleep fades towards the morning, so the second half of the sleep asks for longer stillness.
const LATE_DEEP_EPOCHS: usize = 25 * MINUTE;

/// REM rarely starts within the first hour.
const REM_LATENCY_EPOCHS: usize = 60 * MINUTE;
/// The lighter minutes on the way from deep sleep to REM.
const REM_DELAY_EPOCHS: usize = 5 * MINUTE;
/// REM periods grow from about ten minutes to about half an hour during the night.
const FIRST_REM_EPOCHS: usize = 10 * MINUTE;
const REM_GROWTH_EPOCHS: usize = 25 * MINUTE;

/// Shorter stretches of a sleep stage join the stage before them.
const SHORTEST_STAGE_EPOCHS: usize = 3 * MINUTE;

const EVENT_CONFIDENCE: u8 = 90;
const AWAKE_CONFIDENCE: u8 = 60;
const LIGHT_CONFIDENCE: u8 = 50;
const DEEP_CONFIDENCE: u8 = 40;
const REM_CONFIDENCE: u8 = 20;

/// Splits sleep into stages from movement alone.
///
/// Deep means lying very still for long. REM is a guess from the usual order of the stages, since
/// movement cannot show it.
pub(crate) fn stage_epochs(states: &[SleepState], activity: &[Option<f64>]) -> Vec<StagedEpoch> {
    let mut stages: Vec<Stage> = states
        .iter()
        .map(|state| match state {
            SleepState::Awake | SleepState::AwakeByEvent => Stage::Awake,
            SleepState::Asleep => Stage::Light,
            SleepState::Unknown => Stage::Unknown,
        })
        .collect();
    if let Some(onset) = stages.iter().position(|stage| *stage == Stage::Light) {
        let end = stages
            .iter()
            .rposition(|stage| *stage == Stage::Light)
            .map_or(onset, |last| last + 1);
        mark_deep(&mut stages, activity, onset, end);
        mark_rem(&mut stages, onset, end);
        join_short_stages(&mut stages);
    }

    stages
        .into_iter()
        .zip(states)
        .zip(activity)
        .map(|((stage, state), activity)| {
            let (basis, confidence) = match (stage, state) {
                (Stage::Unknown, _) => (Basis::Nothing, 0),
                (_, SleepState::AwakeByEvent) => (Basis::Event, EVENT_CONFIDENCE),
                (Stage::Awake, _) => (Basis::Movement, AWAKE_CONFIDENCE),
                (Stage::Deep, _) => (Basis::Movement, DEEP_CONFIDENCE),
                (Stage::Rem, _) => (Basis::Movement, REM_CONFIDENCE),
                (Stage::Light | Stage::Asleep, _) => (Basis::Movement, LIGHT_CONFIDENCE),
            };
            StagedEpoch {
                stage,
                basis,
                confidence,
                activity: activity.map(|level| level as f32),
            }
        })
        .collect()
}

fn mark_deep(stages: &mut [Stage], activity: &[Option<f64>], onset: usize, end: usize) {
    let still: Vec<bool> = (0..stages.len())
        .map(|epoch| {
            stages[epoch] == Stage::Light
                && measure_restlessness(activity, epoch) < DEEP_RESTLESSNESS
        })
        .collect();
    let middle = onset + (end - onset) / 2;
    for (start, stop) in find_runs(&still, |still| still) {
        let shortest = if start < middle {
            DEEP_EPOCHS
        } else {
            LATE_DEEP_EPOCHS
        };
        if stop - start >= shortest {
            stages[start..stop].fill(Stage::Deep);
        }
    }
}

fn measure_restlessness(activity: &[Option<f64>], epoch: usize) -> f64 {
    let around = epoch.saturating_sub(RESTLESSNESS_EPOCHS)
        ..(epoch + RESTLESSNESS_EPOCHS + 1).min(activity.len());
    let known: Vec<f64> = activity[around].iter().copied().flatten().collect();
    known.iter().sum::<f64>() / known.len().max(1) as f64
}

fn mark_rem(stages: &mut [Stage], onset: usize, end: usize) {
    for (_, deep_end) in find_runs(stages, |stage| stage == Stage::Deep) {
        let start = (deep_end + REM_DELAY_EPOCHS).max(onset + REM_LATENCY_EPOCHS);
        let length = FIRST_REM_EPOCHS + REM_GROWTH_EPOCHS * (deep_end - onset) / (end - onset);
        // A period that would start long after its deep sleep belongs to the next cycle.
        if start < deep_end + REM_DELAY_EPOCHS + length
            && let Some(rest) = stages.get_mut(start..end)
        {
            rest.iter_mut()
                .take(length)
                .take_while(|stage| **stage == Stage::Light)
                .for_each(|stage| *stage = Stage::Rem);
        }
    }
}

fn join_short_stages(stages: &mut [Stage]) {
    let mut start = 0;
    while start < stages.len() {
        let stage = stages[start];
        let length = stages[start..]
            .iter()
            .take_while(|other| **other == stage)
            .count();
        if start > 0
            && length < SHORTEST_STAGE_EPOCHS
            && stage.is_asleep()
            && stages[start - 1].is_asleep()
        {
            let before = stages[start - 1];
            stages[start..start + length].fill(before);
        }
        start += length;
    }
}
