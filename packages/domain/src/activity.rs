use crate::recording::{EPOCH_MS, Epoch, Movement, Recording};

/// Share of the epochs that counts as lying still, whose level is the noise of the sensor.
const FLOOR_PERCENT: usize = 20;
/// No phone sensor is noisier than this, in m/s². A level above it is a restless night and not
/// noise.
const LARGEST_FLOOR: f64 = 0.06;
/// Movement at this percentile fills the graph. The rest is cut off, so one pick-up cannot
/// flatten the night.
const CEILING_PERCENT: usize = 98;
/// Smallest range that fills the graph, in m/s². A night without real movement stays flat instead
/// of showing amplified sensor noise.
const SMALLEST_RANGE: f64 = 0.05;

/// Movement from 0 to 1 against the rest of the same night, so that different phones, watches and
/// mattresses give comparable graphs. The wrist tells more than the mattress, so the phone only
/// fills the time without a watch. Each device has its own scale.
pub(crate) fn scale_movement(recording: &Recording) -> Vec<Option<f64>> {
    let wrist = scale(recording, |epoch| epoch.wrist);
    let phone = scale(recording, |epoch| epoch.movement);
    wrist
        .into_iter()
        .zip(phone)
        .map(|(wrist, phone)| wrist.or(phone))
        .collect()
}

fn scale(recording: &Recording, read: impl Fn(&Epoch) -> Option<Movement>) -> Vec<Option<f64>> {
    let mut levels: Vec<f64> = recording
        .epochs
        .iter()
        .enumerate()
        .filter(|(index, _)| !has_event(recording, *index))
        .filter_map(|(_, epoch)| Some(f64::from(read(epoch)?.mean)))
        .collect();
    levels.sort_by(f64::total_cmp);
    let percentile = |percent: usize| {
        levels
            .get(levels.len().saturating_sub(1) * percent / 100)
            .copied()
            .unwrap_or_default()
    };
    let floor = percentile(FLOOR_PERCENT).min(LARGEST_FLOOR);
    let range = (percentile(CEILING_PERCENT) - floor).max(SMALLEST_RANGE);

    recording
        .epochs
        .iter()
        .map(|epoch| {
            let movement = f64::from(read(epoch)?.mean);
            Some(((movement - floor) / range).clamp(0.0, 1.0))
        })
        .collect()
}

fn has_event(recording: &Recording, epoch: usize) -> bool {
    recording
        .events
        .iter()
        .any(|event| event.at_ms / EPOCH_MS == epoch as i64)
}
