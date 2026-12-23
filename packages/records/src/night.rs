use std::ops::RangeInclusive;

use jiff::{ToSpan, civil::Date};
use morpheus_domain::{Correction, NightSource, night_day};
use serde::{Deserialize, Serialize};

use crate::limits::{DAY_MS, Invalid, check_moment, check_order, check_text, require};

const LONGEST_NIGHT_MS: i64 = 2 * DAY_MS;
/// Times inside a night, counted from its start. A correction may begin before it.
const NIGHT_TIMES: RangeInclusive<i64> = -DAY_MS..=LONGEST_NIGHT_MS + DAY_MS;
const OFFSETS: RangeInclusive<i32> = -18 * 60..=18 * 60;
const MOST_EPOCHS: usize = 2 * 24 * 60 * 2;
const MOST_ENTRIES: usize = 20_000;
const MOST_EDITS: usize = 1_000;

/// One finished night or nap with everything the user added, but without sensor readings.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct Night {
    pub nap: bool,
    pub source: NightSource,
    pub started_at_ms: i64,
    pub ended_at_ms: i64,
    /// IANA name of the time zone of the bedroom, for example `Europe/Berlin`.
    pub zone: String,
    /// Offset from UTC at the start.
    pub offset_minutes: i32,
    pub correction: Correction,
    /// From 1 to 5.
    pub rating: Option<u8>,
    /// In the order of [`Tag`].
    pub tags: Vec<Tag>,
    pub note: String,
}

/// What may have influenced a night.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
#[cfg_attr(feature = "schemars", derive(schemars::JsonSchema))]
pub enum Tag {
    Workout,
    LateMeal,
    Alcohol,
    Caffeine,
    Stress,
    LateScreen,
    Travel,
    Illness,
}

impl Night {
    /// The evening a night belongs to, or the day of a nap.
    pub fn day(&self) -> Date {
        let days = night_day(self.started_at_ms, self.offset_minutes, self.nap);
        Date::constant(1970, 1, 1).saturating_add(days.days())
    }

    pub(crate) fn check(&self) -> Result<(), Invalid> {
        check_moment(self.started_at_ms, "startedAtMs")?;
        check_moment(self.ended_at_ms, "endedAtMs")?;
        let length_ms = self.ended_at_ms - self.started_at_ms;
        require(
            (0..=LONGEST_NIGHT_MS).contains(&length_ms),
            "endedAtMs",
            "is not within two days of the start",
        )?;
        require(!self.zone.is_empty(), "zone", "is empty")?;
        check_text(&self.zone, 64, "zone")?;
        require(
            OFFSETS.contains(&self.offset_minutes),
            "offsetMinutes",
            "is not an offset from UTC",
        )?;
        self.check_correction()?;
        require(
            self.rating.is_none_or(|rating| (1..=5).contains(&rating)),
            "rating",
            "is not from 1 to 5",
        )?;
        check_order(&self.tags, "tags")?;
        check_text(&self.note, 10_000, "note")
    }

    fn check_correction(&self) -> Result<(), Invalid> {
        let correction = &self.correction;
        let edits = &correction.awake_edits;
        require(
            edits.len() <= MOST_EDITS,
            "correction",
            "has too many edits",
        )?;
        let mut times = [
            correction.into_bed_ms,
            correction.fell_asleep_ms,
            correction.woke_up_ms,
            correction.out_of_bed_ms,
        ]
        .into_iter()
        .flatten()
        .chain(
            edits
                .iter()
                .flat_map(|edit| [edit.interval.start_ms, edit.interval.end_ms]),
        );
        require(
            times.all(|at_ms| NIGHT_TIMES.contains(&at_ms)),
            "correction",
            "has a time far outside the night",
        )
    }
}

/// The sensor readings of a night. They have the id of the night and never change.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct VersionedRecording {
    /// Versions of the formulas on the phone that turned raw samples into these readings.
    pub movement_version: u32,
    pub sound_version: Option<u32>,
    pub readings: morpheus_domain::Recording,
}

impl VersionedRecording {
    pub(crate) fn check(&self) -> Result<(), Invalid> {
        let readings = &self.readings;
        require(
            readings.source == NightSource::Recorded,
            "readings.source",
            "must be recorded",
        )?;
        require(
            readings.epochs.len() <= MOST_EPOCHS,
            "readings.epochs",
            "is longer than two days",
        )?;
        let levels = readings.epochs.iter().flat_map(|epoch| {
            let movement = epoch
                .movement
                .map(|movement| [movement.mean, movement.peak]);
            let noise = epoch.noise.map(|noise| [noise.mean, noise.peak]);
            let wrist = epoch.wrist.map(|wrist| [wrist.mean, wrist.peak]);
            let single = |value: Option<f32>| value.map(|value| [value, value]);
            [
                movement,
                wrist,
                noise,
                single(epoch.lux),
                single(epoch.heart_rate),
            ]
        });
        // JSON has no word for infinity, so it would come back as unknown.
        require(
            levels.flatten().flatten().all(f32::is_finite),
            "readings.epochs",
            "has a number that is too large",
        )?;
        let events = readings.events.iter().map(|event| event.at_ms);
        let sounds = readings.sounds.iter().map(|sound| sound.at_ms);
        require(
            events.len() + sounds.len() <= MOST_ENTRIES,
            "readings",
            "has too many events",
        )?;
        require(
            events
                .chain(sounds)
                .all(|at_ms| (0..=LONGEST_NIGHT_MS).contains(&at_ms)),
            "readings",
            "has an event outside the night",
        )
    }
}
