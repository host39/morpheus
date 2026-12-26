use std::collections::VecDeque;

use serde::{Deserialize, Serialize};

use crate::{
    recording::{EPOCH_MS, Recording},
    statistics::Interval,
};

/// Version of the rules that turn a second of sound into a [`HeardSound`]. Optional previews
/// cannot reconstruct a night, so a new rule applies to new nights only.
pub const SOUND_VERSION: u32 = 1;

/// Length of sound that the model judges at once.
pub(crate) const SOUND_MS: i64 = 975;
/// The background is the level that the last five minutes exceed most of the time.
const BACKGROUND_WINDOWS: usize = 300;
const BACKGROUND_PERCENT: usize = 20;
/// Until then the background is not known well enough to skip anything.
const SETTLED_WINDOWS: usize = 30;
/// Sound closer to the background than this is not worth the battery to judge. In dB.
const AUDIBLE_DB: f32 = 6.0;
/// Sound of an unknown kind is kept only when it is this loud. In dB above the background.
const LOUD_DB: f32 = 20.0;

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub enum SoundKind {
    Snoring,
    Coughing,
    Talking,
    /// Loud, and none of the others.
    Noise,
}

/// What the model has to say about one kind before it counts.
struct KindRule {
    kind: SoundKind,
    /// Positions in the output of the model.
    classes: &'static [usize],
    lowest_score: f32,
}

/// The classes are speech, a child, conversation, narration and whispering, then snoring, then
/// coughing and clearing the throat.
const KIND_RULES: [KindRule; 3] = [
    KindRule {
        kind: SoundKind::Talking,
        classes: &[0, 1, 2, 3, 12],
        lowest_score: 0.5,
    },
    KindRule {
        kind: SoundKind::Snoring,
        classes: &[38],
        lowest_score: 0.3,
    },
    KindRule {
        kind: SoundKind::Coughing,
        classes: &[42, 43],
        lowest_score: 0.3,
    },
];

/// About one second of a recognized sound, `at_ms` after the recording started.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct HeardSound {
    pub at_ms: i64,
    pub kind: SoundKind,
    /// Score of the model from 0 to 100, which is not a probability. Zero for noise.
    pub confidence: u8,
}

/// Level in one epoch, in dB below the loudest sound the microphone can report. Microphones are
/// not calibrated, so levels compare only within a night.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct NoiseLevel {
    pub mean: f32,
    pub peak: f32,
}

/// Follows the background, so that a fan or rain is neither judged nor reported.
#[derive(Debug, Default)]
pub(crate) struct Background {
    levels: VecDeque<f32>,
}

impl Background {
    pub fn add(&mut self, level: f32) {
        if self.levels.len() == BACKGROUND_WINDOWS {
            self.levels.pop_front();
        }
        self.levels.push_back(level);
    }

    /// How far `level` is above the background, or `None` while that is not known yet.
    fn difference(&self, level: f32) -> Option<f32> {
        if self.levels.len() < SETTLED_WINDOWS {
            return None;
        }
        let mut sorted: Vec<f32> = self.levels.iter().copied().collect();
        sorted.sort_by(f32::total_cmp);
        Some(level - sorted[sorted.len() * BACKGROUND_PERCENT / 100])
    }

    pub fn is_audible(&self, level: f32) -> bool {
        self.difference(level).is_none_or(|db| db >= AUDIBLE_DB)
    }

    fn is_loud(&self, level: f32) -> bool {
        self.difference(level).is_some_and(|db| db >= LOUD_DB)
    }

    /// Names a sound from the scores that the model gave to each of its classes.
    pub fn recognize(&self, at_ms: i64, level: f32, scores: &[f32]) -> Option<HeardSound> {
        let known = KIND_RULES
            .iter()
            .map(|rule| {
                let score = rule
                    .classes
                    .iter()
                    .filter_map(|class| scores.get(*class))
                    .fold(0.0, |highest: f32, score| highest.max(*score));
                (rule, score)
            })
            .filter(|(rule, score)| *score >= rule.lowest_score)
            .max_by(|(_, first), (_, second)| first.total_cmp(second))
            .map(|(rule, score)| HeardSound {
                at_ms,
                kind: rule.kind,
                confidence: (score.min(1.0) * 100.0) as u8,
            });
        known.or_else(|| {
            self.is_loud(level).then_some(HeardSound {
                at_ms,
                kind: SoundKind::Noise,
                confidence: 0,
            })
        })
    }
}

/// Seconds of the same kind that belong together.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct SoundEvent {
    pub kind: SoundKind,
    pub interval: Interval,
    /// Average score of the model from 0 to 100. Zero for noise.
    pub confidence: u8,
}

/// What was heard in a night. A partner, a pet or a television sounds the same as the user.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct SoundReport {
    /// Average level of each epoch in dB above the quietest one. `None` without a microphone.
    pub levels: Vec<Option<f32>>,
    pub events: Vec<SoundEvent>,
    /// Time in which the microphone ran.
    pub listened_seconds: u32,
    /// Time within snoring events, breaths in between included.
    pub snoring_seconds: u32,
}

/// Groups what was heard into events.
#[cfg_attr(feature = "uniffi", uniffi::export)]
pub fn summarize_sounds(recording: &Recording) -> SoundReport {
    let means: Vec<Option<f32>> = recording
        .epochs
        .iter()
        .map(|epoch| epoch.noise.map(|noise| noise.mean))
        .collect();
    let quietest = means.iter().flatten().copied().fold(f32::MAX, f32::min);
    let listened = means.iter().flatten().count() as i64 * EPOCH_MS;
    let mut events: Vec<SoundEvent> = [
        SoundKind::Snoring,
        SoundKind::Coughing,
        SoundKind::Talking,
        SoundKind::Noise,
    ]
    .into_iter()
    .flat_map(|kind| group_sounds(&recording.sounds, kind))
    .collect();
    events.sort_by_key(|event| event.interval.start_ms);
    let snoring: i64 = events
        .iter()
        .filter(|event| event.kind == SoundKind::Snoring)
        .map(|event| event.interval.end_ms - event.interval.start_ms)
        .sum();
    SoundReport {
        levels: means
            .iter()
            .map(|mean| mean.map(|mean| mean - quietest))
            .collect(),
        events,
        listened_seconds: (listened / 1000) as u32,
        snoring_seconds: (snoring / 1000) as u32,
    }
}

impl SoundKind {
    /// Longest pause in milliseconds and fewest windows that make an event.
    pub(crate) fn grouping(self) -> (i64, usize) {
        match self {
            // Snoring pauses with every breath, and a single second is usually something else.
            Self::Snoring => (10_000, 3),
            Self::Talking => (5_000, 2),
            Self::Coughing | Self::Noise => (5_000, 1),
        }
    }
}

fn group_sounds(sounds: &[HeardSound], kind: SoundKind) -> Vec<SoundEvent> {
    let (longest_pause, fewest) = kind.grouping();
    let mut heard: Vec<&HeardSound> = sounds.iter().filter(|sound| sound.kind == kind).collect();
    heard.sort_by_key(|sound| sound.at_ms);
    heard
        .chunk_by(|before, after| after.at_ms - before.at_ms - SOUND_MS <= longest_pause)
        .filter(|group| group.len() >= fewest)
        .map(|group| {
            let total: usize = group
                .iter()
                .map(|sound| usize::from(sound.confidence))
                .sum();
            SoundEvent {
                kind,
                interval: Interval {
                    start_ms: group[0].at_ms,
                    end_ms: group[group.len() - 1].at_ms + SOUND_MS,
                },
                confidence: (total / group.len()) as u8,
            }
        })
        .collect()
}
