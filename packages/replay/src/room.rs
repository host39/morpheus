use std::io::Read;

use morpheus_domain::{
    Basis, Correction, EPOCH_MS, NightSource, Recording, SOUND_VERSION, SoundKind, Stage,
    analyze_night, summarize_sounds,
};
use morpheus_replay::{Agreement, compare_stages};
use serde::Serialize;

#[derive(Serialize)]
pub struct Comparison {
    analysis_version: u32,
    sound_version: u32,
    overall: Agreement,
    monitored_with_snoring: Agreement,
    monitored_without_snoring: Agreement,
    unmonitored: Agreement,
}

/// A local copy of one recording. Never include parts of the input in a diagnostic.
pub fn read_recording(file: impl Read) -> Result<Recording, &'static str> {
    const LIMIT: u64 = 8 * 1024 * 1024;
    let mut bytes = Vec::new();
    file.take(LIMIT + 1)
        .read_to_end(&mut bytes)
        .map_err(|_| "Could not read the recording")?;
    if bytes.len() as u64 > LIMIT {
        return Err("The recording exceeds 8 MiB");
    }
    let recording: Recording =
        serde_json::from_slice(&bytes).map_err(|_| "Expected a Recording JSON object")?;
    if recording.source != NightSource::Recorded {
        return Err("The comparison needs a recorded night");
    }
    // Reference files cover at most one week.
    if recording.epochs.len() > 7 * 24 * 60 * 2 {
        return Err("The recording exceeds one week");
    }
    if recording.epochs.iter().any(|epoch| {
        [epoch.movement, epoch.wrist]
            .into_iter()
            .flatten()
            .any(|motion| !motion.mean.is_finite() || !motion.peak.is_finite())
            || epoch
                .noise
                .is_some_and(|level| !level.mean.is_finite() || !level.peak.is_finite())
    }) {
        return Err("Invalid movement or noise level");
    }
    // A final incomplete epoch may still have events.
    let times = 0..(recording.epochs.len() as i64 + 1) * EPOCH_MS;
    if recording
        .events
        .iter()
        .any(|event| !times.contains(&event.at_ms))
        || recording
            .sounds
            .iter()
            .any(|sound| !times.contains(&sound.at_ms) || sound.confidence > 100)
    {
        return Err("Invalid recording event time or sound confidence");
    }
    Ok(recording)
}

/// Run the uncorrected estimate once. Mask the reference to compare the same timeline
/// separately for each group, keeping gaps in place.
pub fn compare_room(recording: &Recording, reference: &[Stage]) -> Comparison {
    let analysis = analyze_night(recording, &Correction::default());
    let sounds = summarize_sounds(recording);
    let mut snoring = sounds
        .events
        .iter()
        .filter(|event| event.kind == SoundKind::Snoring)
        .map(|event| event.interval)
        .peekable();
    let estimate = &analysis.epochs;
    let length = estimate.len().min(reference.len());
    let mut with_snoring = vec![Stage::Unknown; length];
    let mut without_snoring = vec![Stage::Unknown; length];
    let mut unmonitored = vec![Stage::Unknown; length];

    for (index, (epoch, expected)) in estimate.iter().zip(reference).enumerate() {
        if epoch.activity.is_none() || epoch.basis == Basis::Correction {
            continue;
        }
        let start = index as i64 * EPOCH_MS;
        while snoring.peek().is_some_and(|event| event.end_ms <= start) {
            snoring.next();
        }
        if sounds.levels[index].is_none() {
            unmonitored[index] = *expected;
        } else if snoring
            .peek()
            .is_some_and(|interval| interval.start_ms < start + EPOCH_MS)
        {
            with_snoring[index] = *expected;
        } else {
            without_snoring[index] = *expected;
        }
    }
    Comparison {
        analysis_version: analysis.version,
        sound_version: SOUND_VERSION,
        overall: compare_stages(estimate, reference),
        monitored_with_snoring: compare_stages(estimate, &with_snoring),
        monitored_without_snoring: compare_stages(estimate, &without_snoring),
        unmonitored: compare_stages(estimate, &unmonitored),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn rejects_unusable_recordings() {
        let night = json!({"source":"recorded", "epochs":[{}], "events":[], "sounds":[]});
        for (field, invalid) in [
            ("source", json!("manual")),
            ("source", json!("phone_use")),
            ("events", json!([{"atMs": -1, "kind":"unlocked"}])),
            (
                "sounds",
                json!([{"atMs": i64::MAX, "kind":"snoring", "confidence":50}]),
            ),
            ("epochs", json!([{"movement":{"mean":1e300, "peak":1e300}}])),
        ] {
            let mut recording = night.clone();
            recording[field] = invalid;
            assert!(read_recording(recording.to_string().as_bytes()).is_err());
        }
    }

    #[test]
    fn preserves_movement_only_agreement() {
        let recording = read_recording(
            br#"{
            "source":"recorded", "epochs":[{"movement":{"mean":0,"peak":0}}],
            "events":[], "sounds":[]
        }"#
            .as_slice(),
        )
        .expect("valid recording");
        let comparison = compare_room(&recording, &[Stage::Awake]);
        assert_eq!(comparison.unmonitored.compared_epochs, 1);
        assert_eq!(comparison.overall, comparison.unmonitored);
        assert_eq!(comparison.monitored_with_snoring.accuracy, None);
        assert_eq!(comparison.monitored_without_snoring.accuracy, None);
    }
}
