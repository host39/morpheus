use std::{collections::BTreeMap, ops::RangeInclusive};

use crate::{
    recording::{EPOCH_MS, EPOCH_SECONDS, Epoch, Movement, NightEvent, NightEventKind},
    sound::{Background, HeardSound, NoiseLevel, SOUND_MS, SoundKind},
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

/// Beats per minute that a person can have. Sensors report zero while they search.
const HEART_RATES: RangeInclusive<f32> = 25.0..=250.0;

#[derive(Debug, Clone, PartialEq)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct FinishedEpochs {
    pub epochs: Vec<Epoch>,
    pub events: Vec<NightEvent>,
    pub sounds: Vec<HeardSound>,
}

/// Where the accelerometer is.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
pub enum Place {
    /// The phone lies on the bed.
    Bed,
    /// The watch is worn. An arm moves more than a phone, so no movement is a pick-up.
    Wrist,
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
    place: Place,
    next_epoch: i64,
    windows: BTreeMap<i64, Window>,
    /// Light readings since the last finished epoch, led by the reading still in force there.
    light: Vec<(i64, Option<f32>)>,
    events: Vec<NightEvent>,
    /// Moments at which the watch was taken off (`false`) or put on, in order.
    worn: Vec<(i64, bool)>,
    /// Beats per minute by the time they were measured.
    heart_rates: BTreeMap<i64, f32>,
    background: Background,
    /// Sound level by the time it was measured.
    levels: BTreeMap<i64, f32>,
    sounds: Vec<HeardSound>,
    /// Last time and count per kind across epoch flushes. Audio stays with the caller.
    groups: BTreeMap<SoundKind, (i64, usize)>,
}

impl Recorder {
    /// `next_epoch` is the number of epochs already stored, which is zero for a new night. After
    /// an interruption the missing epochs come out as unknown.
    pub fn new(place: Place, next_epoch: u32) -> Self {
        Self {
            place,
            next_epoch: i64::from(next_epoch),
            windows: BTreeMap::new(),
            light: Vec::new(),
            events: Vec::new(),
            worn: Vec::new(),
            heart_rates: BTreeMap::new(),
            background: Background::default(),
            levels: BTreeMap::new(),
            sounds: Vec::new(),
            groups: BTreeMap::new(),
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
        let worn = match event.kind {
            NightEventKind::WatchRemoved => Some(false),
            NightEventKind::WatchWorn => Some(true),
            _ => None,
        };
        self.worn.extend(worn.map(|worn| (event.at_ms, worn)));
        self.events.push(event);
    }

    /// Adds what a watch measured, in beats per minute.
    pub fn add_heart_rate(&mut self, at_ms: i64, beats: f32) {
        if at_ms >= self.next_epoch * EPOCH_MS && HEART_RATES.contains(&beats) {
            self.heart_rates.insert(at_ms, beats);
        }
    }

    /// Whether a sound of this level is worth judging. The model needs far more power than the
    /// microphone, and most of a night is quiet.
    pub fn is_audible(&self, level: f32) -> bool {
        self.background.is_audible(level)
    }

    /// Adds [`SOUND_MS`] of sound that began at `at_ms`: its level in dB, and the scores of the
    /// model when it was judged. Time without a working microphone is left out.
    /// Returns the kind only on the first window that qualifies an event for a preview.
    pub fn add_sound(
        &mut self,
        at_ms: i64,
        level: f32,
        scores: Option<&[f32]>,
    ) -> Option<SoundKind> {
        if at_ms < self.next_epoch * EPOCH_MS || !level.is_finite() {
            return None;
        }
        let heard = scores.and_then(|scores| self.background.recognize(at_ms, level, scores));
        self.sounds.extend(heard);
        self.background.add(level);
        self.levels.insert(at_ms, level);

        let kind = heard?.kind;
        let (longest_pause, fewest) = kind.grouping();
        let (last, count) = self.groups.entry(kind).or_insert((at_ms, 0));
        if at_ms - *last > longest_pause + SOUND_MS {
            *count = 0;
        }
        *last = at_ms;
        *count += 1;
        (*count == fewest).then_some(kind)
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
        self.heart_rates = self.heart_rates.split_off(&(end * EPOCH_MS));
        let changed = self
            .worn
            .partition_point(|(at_ms, _)| *at_ms <= end * EPOCH_MS)
            .saturating_sub(1);
        self.worn.drain(..changed);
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
            .filter(|(second, window)| {
                window.samples >= WINDOW_SAMPLES && self.is_worn(**second * WINDOW_MS)
            })
            .map(|(second, window)| (*second, window))
            .collect();
        let count = windows.len();
        let face_down = windows
            .iter()
            .filter(|(_, window)| window.mean(2) < FACE_DOWN_GRAVITY)
            .count();
        // Orientation can rule out a light reading even when movement coverage is too sparse.
        let lux = if self.place == Place::Bed && face_down * 2 > count {
            None
        } else {
            self.average_light(start_ms)
        };
        if count < EPOCH_WINDOWS {
            return Epoch {
                movement: None,
                wrist: None,
                heart_rate: self.average_heart_rate(start_ms),
                lux,
                noise: self.measure_noise(start_ms),
            };
        }

        let mut sum = 0.0;
        let mut peak: f64 = 0.0;
        let mut picked_up_at = None;
        for (second, window) in &windows {
            let movement = window.movement();
            sum += movement;
            peak = peak.max(movement);
            let picked_up = self.place == Place::Bed && movement >= PICKED_UP_MOVEMENT;
            if picked_up && picked_up_at.is_none() {
                picked_up_at = Some(second * WINDOW_MS);
            }
        }
        self.events.extend(picked_up_at.map(|at_ms| NightEvent {
            at_ms,
            kind: NightEventKind::PickedUp,
        }));
        let measured = Some(Movement {
            mean: (sum / count as f64) as f32,
            peak: peak as f32,
        });
        let (movement, wrist) = match self.place {
            Place::Bed => (measured, None),
            Place::Wrist => (None, measured),
        };
        Epoch {
            movement,
            wrist,
            heart_rate: self.average_heart_rate(start_ms),
            lux,
            noise: self.measure_noise(start_ms),
        }
    }

    /// A watch counts as worn until it says otherwise.
    fn is_worn(&self, at_ms: i64) -> bool {
        let changes = self.worn.partition_point(|(other, _)| *other <= at_ms);
        self.worn[..changes].last().is_none_or(|(_, worn)| *worn)
    }

    fn average_heart_rate(&self, start_ms: i64) -> Option<f32> {
        let rates: Vec<f32> = self
            .heart_rates
            .range(start_ms..start_ms + EPOCH_MS)
            .filter(|(at_ms, _)| self.is_worn(**at_ms))
            .map(|(_, rate)| *rate)
            .collect();
        (!rates.is_empty()).then(|| rates.iter().sum::<f32>() / rates.len() as f32)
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
        (known_ms > 0).then_some((weighted / known_ms as f64) as f32)
    }
}
