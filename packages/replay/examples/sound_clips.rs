//! Applies the phone's sound rules to the YAMNet scores from scripts/check-sounds.py.

use std::{error::Error, io};

use morpheus_domain::{NightSource, Place, Recorder, Recording, SoundEvent, summarize_sounds};
use serde::Deserialize;

#[derive(Deserialize)]
struct Clip {
    duration_ms: i64,
    windows: Vec<Window>,
}

#[derive(Deserialize)]
struct Window {
    at_ms: i64,
    level: f32,
    scores: Vec<f32>,
}

fn events(clip: Clip) -> Vec<SoundEvent> {
    // Each clip has a different room and its own timeline. Never join separate recordings.
    let mut recorder = Recorder::new(Place::Bed, 0);
    for window in clip.windows {
        let scores = recorder
            .is_audible(window.level)
            .then_some(window.scores.as_slice());
        recorder.add_sound(window.at_ms, window.level, scores);
    }
    let finished = recorder.finish(clip.duration_ms);
    summarize_sounds(&Recording {
        source: NightSource::Recorded,
        epochs: finished.epochs,
        events: finished.events,
        sounds: finished.sounds,
    })
    .events
}

fn main() -> Result<(), Box<dyn Error>> {
    let clips: Vec<Clip> = serde_json::from_reader(io::stdin().lock())?;
    let reports: Vec<_> = clips.into_iter().map(events).collect();
    serde_json::to_writer(io::stdout().lock(), &reports)?;
    Ok(())
}
