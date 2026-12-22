use serde::{Deserialize, Serialize};

use crate::{
    recording::EPOCH_MS,
    stages::{Basis, Stage, StagedEpoch},
    statistics::Interval,
};

const CORRECTION_CONFIDENCE: u8 = 100;

/// A stretch the user marked awake, or asleep where the estimate said awake.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct AwakeEdit {
    pub interval: Interval,
    pub awake: bool,
}

/// What the user changed. Every time is elapsed milliseconds since the recording started and can
/// be negative when the user went to bed before pressing start. `None` keeps the estimate.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase", deny_unknown_fields)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct Correction {
    pub into_bed_ms: Option<i64>,
    pub fell_asleep_ms: Option<i64>,
    pub woke_up_ms: Option<i64>,
    pub out_of_bed_ms: Option<i64>,
    /// Applied in order, so a later edit wins.
    pub awake_edits: Vec<AwakeEdit>,
}

/// Epochs of a night whose first one starts `first_epoch` epochs after the recording did.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct Timeline {
    pub first_epoch: i64,
    pub epochs: Vec<StagedEpoch>,
}

impl Timeline {
    pub(crate) fn start_ms(&self, position: usize) -> i64 {
        (self.first_epoch + position as i64) * EPOCH_MS
    }

    /// First and last position (exclusive) asleep.
    pub(crate) fn sleep_bounds(&self) -> Option<(usize, usize)> {
        let first = self
            .epochs
            .iter()
            .position(|epoch| epoch.stage.is_asleep())?;
        let last = self
            .epochs
            .iter()
            .rposition(|epoch| epoch.stage.is_asleep())?;
        Some((first, last + 1))
    }

    fn position(&self, at_ms: i64) -> usize {
        let position = nearest_epoch(at_ms) - self.first_epoch;
        position.clamp(0, self.epochs.len() as i64) as usize
    }
}

fn nearest_epoch(at_ms: i64) -> i64 {
    (at_ms + EPOCH_MS / 2).div_euclid(EPOCH_MS)
}

/// Applies the edits on top of the estimate. Unknown time turns into sleep or waking only where an
/// edit covers it, so a gap in the middle of the night stays unknown.
pub(crate) fn apply_correction(epochs: Vec<StagedEpoch>, correction: &Correction) -> Timeline {
    let mut timeline = resize(epochs, correction);
    let estimate = timeline.sleep_bounds();

    if let Some(at_ms) = correction.fell_asleep_ms {
        let asleep = timeline.position(at_ms);
        mark(&mut timeline.epochs[..asleep], Stage::Awake);
        if let Some((first, _)) = estimate
            && asleep < first
        {
            mark_asleep(&mut timeline.epochs[asleep..first]);
        }
    }
    if let Some(at_ms) = correction.woke_up_ms {
        let awake = timeline.position(at_ms);
        mark(&mut timeline.epochs[awake..], Stage::Awake);
        if let Some((_, last)) = estimate
            && last < awake
        {
            mark_asleep(&mut timeline.epochs[last..awake]);
        }
    }
    for edit in &correction.awake_edits {
        let start = timeline.position(edit.interval.start_ms);
        let end = timeline.position(edit.interval.end_ms).max(start);
        if edit.awake {
            mark(&mut timeline.epochs[start..end], Stage::Awake);
        } else {
            mark_asleep(&mut timeline.epochs[start..end]);
        }
    }
    timeline
}

/// Moves the ends of the night. Time the recording did not cover is unknown.
fn resize(epochs: Vec<StagedEpoch>, correction: &Correction) -> Timeline {
    let first_epoch = correction.into_bed_ms.map_or(0, nearest_epoch);
    let end_epoch = correction
        .out_of_bed_ms
        .map_or(epochs.len() as i64, nearest_epoch)
        .max(first_epoch);
    let epochs = (first_epoch..end_epoch)
        .map(|epoch| {
            usize::try_from(epoch)
                .ok()
                .and_then(|epoch| epochs.get(epoch))
                .copied()
                .unwrap_or(StagedEpoch {
                    stage: Stage::Unknown,
                    basis: Basis::Nothing,
                    confidence: 0,
                    activity: None,
                })
        })
        .collect();
    Timeline {
        first_epoch,
        epochs,
    }
}

fn mark(epochs: &mut [StagedEpoch], stage: Stage) {
    for epoch in epochs.iter_mut().filter(|epoch| epoch.stage != stage) {
        epoch.stage = stage;
        epoch.basis = Basis::Correction;
        epoch.confidence = CORRECTION_CONFIDENCE;
    }
}

/// Keeps estimated stages. What was awake or unknown is asleep at an unknown depth, because the
/// user said so.
fn mark_asleep(epochs: &mut [StagedEpoch]) {
    for epoch in epochs.iter_mut().filter(|epoch| !epoch.stage.is_asleep()) {
        mark(std::slice::from_mut(epoch), Stage::Asleep);
    }
}
