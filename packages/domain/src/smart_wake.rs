use crate::{
    Correction,
    analysis::analyze_night,
    recording::{EPOCH_MS, Recording},
    stages::Stage,
};

const MINUTE_EPOCHS: usize = 2;
/// Readings that are older say nothing about this moment.
const LATEST_READING_MS: i64 = 3 * 60_000;
/// How recent a movement has to be.
const MOVED_EPOCHS: usize = 5 * MINUTE_EPOCHS;
/// About one turn in bed within half a minute.
const MOVED_ACTIVITY: f32 = 0.1;

/// Whether waking up is likely to be easier now than out of deep sleep: the person moved within
/// the last minutes after having slept. Without fresh readings the answer is no.
#[cfg_attr(feature = "uniffi", uniffi::export)]
pub fn sleeps_lightly(recording: &Recording, now_ms: i64) -> bool {
    let epochs = analyze_night(recording, &Correction::default()).epochs;
    let Some(last) = epochs.iter().rposition(|epoch| epoch.activity.is_some()) else {
        return false;
    };
    let read_until_ms = (last as i64 + 1) * EPOCH_MS;
    let recent = &epochs[(last + 1).saturating_sub(MOVED_EPOCHS)..=last];
    now_ms - read_until_ms <= LATEST_READING_MS
        && epochs[last].stage != Stage::Deep
        && epochs.iter().any(|epoch| epoch.stage.is_asleep())
        && recent
            .iter()
            .any(|epoch| epoch.activity.is_some_and(|level| level >= MOVED_ACTIVITY))
}
