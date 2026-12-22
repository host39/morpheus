use std::collections::BTreeMap;

use crate::{
    recording::{EPOCH_MS, EPOCH_SECONDS, Epoch, Movement, NightEvent, NightEventKind},
    sound::{Background, HeardSound, NoiseLevel, SOUND_MS},
};

const WINDOW_MS: i64 = 1000;
/// Fewer samples than this cannot show how much a one second window varied.
const WINDOW_SAMPLES: u32 = 3;
/// An epoch needs half of its windows, otherwise its movement is unknown.
const EPOCH_WINDOWS: usize = EPOCH_SECONDS as usize / 2;
/// An epoch needs half of its time with sound, otherwise its level is unknown.
const EPOCH_SOUNDS: usize = (EPOCH_MS / 2 / SOUND_MS) as usize;
/// Only a hand moves a phone this much, a mattress does not. In m/s².
const PICKED_UP_MOVEMENT: f64 = 3.0;
/// Gravity along the screen's axis when the phone lies face down, in m/s².
const FACE_DOWN_GRAVITY: f64 = -7.0;

#[derive(Debug, Clone, PartialEq)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct FinishedEpochs {
    pub epochs: Vec<Epoch>,
    pub events: Vec<NightEvent>,
    pub sounds: Vec<HeardSound>,
}

#[derive(Debug, Default)]
struct Window {
    samples: u32,
    sum: [f64; 3],
    squares: [f64; 3],
}

impl Window {
    fn add(&mut self, sample: [f64; 3]) {
        self.samples += 1;
        for (axis, value) in sample.into_iter().enumerate() {
            self.sum[axis] += value;
            self.squares[axis] += value * value;
        }
    }

    fn mean(&self, axis: usize) -> f64 {
        self.sum[axis] / f64::from(self.samples)
    }

    /// Standard deviation over the three axes. Gravity is constant within a second, so
    /// subtracting the mean removes it whatever way the phone lies.
    fn movement(&self) -> f64 {
        (0..3)
            .map(|axis| {
                let mean = self.mean(axis);
                (self.squares[axis] / f64::from(self.samples) - mean * mean).max(0.0)
            })
            .sum::<f64>()
            .sqrt()
    }
}

/// Turns raw sensor samples into epochs. Every time is elapsed milliseconds since the night began.
///
/// Samples may arrive late and in batches, so an epoch is closed by [`Recorder::finish`] and not
/// by the arrival of a newer sample.
#[derive(Debug)]
pub struct Recorder {
    next_epoch: i64,
    windows: BTreeMap<i64, Window>,
    /// Light readings since the last finished epoch, led by the reading still in force there.
    light: Vec<(i64, Option<f32>)>,
    events: Vec<NightEvent>,
    background: Background,
    /// Sound level by the time it was measured.
    levels: BTreeMap<i64, f32>,
    sounds: Vec<HeardSound>,
}

impl Recorder {
    /// `next_epoch` is the number of epochs already stored, which is zero for a new night. After
    /// an interruption the missing epochs come out as unknown.
    pub fn new(next_epoch: u32) -> Self {
        Self {
            next_epoch: i64::from(next_epoch),
            windows: BTreeMap::new(),
            light: Vec::new(),
            events: Vec::new(),
            background: Background::default(),
            levels: BTreeMap::new(),
            sounds: Vec::new(),
        }
    }

    /// Adds an accelerometer sample in m/s², gravity included.
    pub fn add_motion(&mut self, at_ms: i64, sample: [f32; 3]) {
        if at_ms >= self.next_epoch * EPOCH_MS && sample.iter().all(|value| value.is_finite()) {
            self.windows
                .entry(at_ms / WINDOW_MS)
                .or_default()
                .add(sample.map(f64::from));
        }
    }

    /// Adds a light reading, or `None` when the sensor is covered. A reading holds until the next
    /// one, because light sensors report changes only.
    pub fn add_light(&mut self, at_ms: i64, lux: Option<f32>) {
        let position = self.light.partition_point(|(other, _)| *other <= at_ms);
        self.light.insert(position, (at_ms, lux));
    }

    pub fn add_event(&mut self, event: NightEvent) {
        if event.kind == NightEventKind::Paused {
            self.add_light(event.at_ms, None);
        }
        self.events.push(event);
    }

    /// Whether a sound of this level is worth judging. The model needs far more power than the
    /// microphone, and most of a night is quiet.
    pub fn is_audible(&self, level: f32) -> bool {
        self.background.is_audible(level)
    }

    /// Adds [`SOUND_MS`] of sound that began at `at_ms`: its level in dB, and the scores of the
    /// model when it was judged. Time without a working microphone is left out.
    pub fn add_sound(&mut self, at_ms: i64, level: f32, scores: Option<&[f32]>) {
        if at_ms < self.next_epoch * EPOCH_MS || !level.is_finite() {
            return;
        }
        let heard = scores.and_then(|scores| self.background.recognize(at_ms, level, scores));
        self.sounds.extend(heard);
        self.background.add(level);
        self.levels.insert(at_ms, level);
    }

    /// Closes every epoch that ended by `until_ms`. Samples that arrive for them later are ignored.
    pub fn finish(&mut self, until_ms: i64) -> FinishedEpochs {
        let end = (until_ms / EPOCH_MS).max(self.next_epoch);
        let epochs = (self.next_epoch..end)
            .map(|epoch| self.finish_epoch(epoch))
            .collect();
        self.next_epoch = end;
        self.windows = self.windows.split_off(&(end * EPOCH_MS / WINDOW_MS));
        self.levels = self.levels.split_off(&(end * EPOCH_MS));
        let in_force = self
            .light
            .partition_point(|(at_ms, _)| *at_ms <= end * EPOCH_MS)
            .saturating_sub(1);
        self.light.drain(..in_force);
        self.events.sort_by_key(|event| event.at_ms);
        FinishedEpochs {
            epochs,
            events: std::mem::take(&mut self.events),
            sounds: std::mem::take(&mut self.sounds),
        }
    }

    fn finish_epoch(&mut self, epoch: i64) -> Epoch {
        let start_ms = epoch * EPOCH_MS;
        let seconds = start_ms / WINDOW_MS..(start_ms + EPOCH_MS) / WINDOW_MS;
        let windows: Vec<(i64, &Window)> = self
            .windows
            .range(seconds)
            .filter(|(_, window)| window.samples >= WINDOW_SAMPLES)
            .map(|(second, window)| (*second, window))
            .collect();
        if windows.len() < EPOCH_WINDOWS {
            return Epoch {
                movement: None,
                lux: self.average_light(start_ms),
                noise: self.measure_noise(start_ms),
            };
        }

        let count = windows.len();
        let mut sum = 0.0;
        let mut peak: f64 = 0.0;
        let mut picked_up_at = None;
        for (second, window) in &windows {
            let movement = window.movement();
            sum += movement;
            peak = peak.max(movement);
            if movement >= PICKED_UP_MOVEMENT && picked_up_at.is_none() {
                picked_up_at = Some(second * WINDOW_MS);
            }
        }
        let face_down = windows
            .iter()
            .filter(|(_, window)| window.mean(2) < FACE_DOWN_GRAVITY)
            .count();
        let lux = if face_down * 2 > count {
            None
        } else {
            self.average_light(start_ms)
        };
        self.events.extend(picked_up_at.map(|at_ms| NightEvent {
            at_ms,
            kind: NightEventKind::PickedUp,
        }));
        Epoch {
            movement: Some(Movement {
                mean: (sum / count as f64) as f32,
                peak: peak as f32,
            }),
            lux,
            noise: self.measure_noise(start_ms),
        }
    }

    fn measure_noise(&self, start_ms: i64) -> Option<NoiseLevel> {
        let levels: Vec<f32> = self
            .levels
            .range(start_ms..start_ms + EPOCH_MS)
            .map(|(_, level)| *level)
            .collect();
        (levels.len() >= EPOCH_SOUNDS).then(|| NoiseLevel {
            mean: levels.iter().sum::<f32>() / levels.len() as f32,
            peak: levels.iter().copied().fold(f32::MIN, f32::max),
        })
    }

    /// Average over the part of the epoch with a known reading, weighted by time.
    fn average_light(&self, start_ms: i64) -> Option<f32> {
        let end_ms = start_ms + EPOCH_MS;
        let next_changes = self
            .light
            .iter()
            .skip(1)
            .map(|(at_ms, _)| *at_ms)
            .chain([i64::MAX]);
        let (weighted, known_ms) = self
            .light
            .iter()
            .zip(next_changes)
            .filter_map(|((from_ms, lux), to_ms)| {
                let duration = to_ms.min(end_ms) - (*from_ms).max(start_ms);
                (duration > 0).then_some(((*lux)?, duration))
            })
            .fold((0.0, 0), |(weighted, known_ms), (lux, duration)| {
                (
                    weighted + f64::from(lux) * duration as f64,
                    known_ms + duration,
                )
            });
        (known_ms > 0).then(|| (weighted / known_ms as f64) as f32)
    }
}
