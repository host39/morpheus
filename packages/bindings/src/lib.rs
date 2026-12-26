//! What Kotlin sees of the shared code. The functions and types of `morpheus-domain`,
//! `morpheus-records` and `morpheus-client` are exported as they are. Only the recorder needs a wrapper, because Kotlin shares objects between threads.

use std::sync::{Mutex, MutexGuard, PoisonError};

use morpheus_domain::{
    FinishedEpochs, MOVEMENT_VERSION, NightEvent, Place, Recorder, SOUND_VERSION, SoundKind,
};

uniffi::setup_scaffolding!();
morpheus_client::uniffi_reexport_scaffolding!();
morpheus_domain::uniffi_reexport_scaffolding!();
morpheus_records::uniffi_reexport_scaffolding!();

/// Version of the movement formula, stored with every recording.
#[uniffi::export]
pub fn movement_version() -> u32 {
    MOVEMENT_VERSION
}

/// Version of the rules that name a sound, stored with every recording.
#[uniffi::export]
pub fn sound_version() -> u32 {
    SOUND_VERSION
}

/// One accelerometer sample in m/s², `at_ms` after the night began.
#[derive(uniffi::Record)]
pub struct MotionSample {
    pub at_ms: i64,
    pub x: f32,
    pub y: f32,
    pub z: f32,
}

/// Turns the samples of a running night into epochs.
#[derive(uniffi::Object)]
pub struct NightRecorder {
    recorder: Mutex<Recorder>,
}

#[uniffi::export]
impl NightRecorder {
    /// `next_epoch` is the number of epochs already stored, zero for a new night.
    #[uniffi::constructor]
    pub fn new(place: Place, next_epoch: u32) -> Self {
        Self {
            recorder: Mutex::new(Recorder::new(place, next_epoch)),
        }
    }

    pub fn add_motion(&self, samples: Vec<MotionSample>) {
        let mut recorder = self.lock();
        for sample in samples {
            recorder.add_motion(sample.at_ms, [sample.x, sample.y, sample.z]);
        }
    }

    /// `lux` is null when the sensor is covered.
    pub fn add_light(&self, at_ms: i64, lux: Option<f32>) {
        self.lock().add_light(at_ms, lux);
    }

    pub fn add_event(&self, event: NightEvent) {
        self.lock().add_event(event);
    }

    pub fn add_heart_rate(&self, at_ms: i64, beats: f32) {
        self.lock().add_heart_rate(at_ms, beats);
    }

    /// Whether the model should judge a sound of this level.
    pub fn is_audible(&self, level: f32) -> bool {
        self.lock().is_audible(level)
    }

    /// `level` is in dB. `scores` has one value for every class of the model, or is null when the
    /// sound was not judged. Returns the kind if this window qualifies for a preview.
    pub fn add_sound(&self, at_ms: i64, level: f32, scores: Option<Vec<f32>>) -> Option<SoundKind> {
        self.lock().add_sound(at_ms, level, scores.as_deref())
    }

    /// Closes every epoch that ended by `until_ms`.
    pub fn finish(&self, until_ms: i64) -> FinishedEpochs {
        self.lock().finish(until_ms)
    }
}

impl NightRecorder {
    fn lock(&self) -> MutexGuard<'_, Recorder> {
        self.recorder.lock().unwrap_or_else(PoisonError::into_inner)
    }
}
