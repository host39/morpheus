//! What Kotlin sees of the sleep rules. The functions and types of `morpheus-domain` are exported
//! as they are. Only the recorder needs a wrapper, because Kotlin shares objects between threads.

use std::sync::{Mutex, MutexGuard, PoisonError};

use morpheus_domain::{FinishedEpochs, MOVEMENT_VERSION, NightEvent, Recorder};

uniffi::setup_scaffolding!();
morpheus_domain::uniffi_reexport_scaffolding!();

/// Version of the movement formula, stored with every recording.
#[uniffi::export]
pub fn movement_version() -> u32 {
    MOVEMENT_VERSION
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
    pub fn new(next_epoch: u32) -> Self {
        Self {
            recorder: Mutex::new(Recorder::new(next_epoch)),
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
