use jiff::tz::TimeZone;
use morpheus_domain::{NightAnalysis, NightEvent, NightReport, TrendReport};
use morpheus_records::{Alarm, Ring};
use uuid::Uuid;

use crate::domains::records::NightEntry;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct Account {
    pub goal_minutes: u16,
    /// When a phone last synced, in UTC milliseconds.
    pub synced_at_ms: Option<i64>,
}

/// A night or nap in a list.
#[derive(Clone, Debug, PartialEq)]
pub struct NightOverview {
    pub entry: NightEntry,
    /// Absent only while the recording of a tracked night is missing.
    pub analysis: Option<NightAnalysis>,
    /// Alarms that went off during the night.
    pub rings: Vec<Ring>,
}

/// Some of the nights that were asked for, the latest first.
#[derive(Clone, Debug, PartialEq)]
pub struct NightPage {
    pub nights: Vec<NightOverview>,
    /// The night to continue after, or `None` at the end.
    pub next: Option<Uuid>,
}

/// Alarms that went off in a range of days, the oldest first.
#[derive(Clone, Debug, PartialEq)]
pub struct AlarmHistory {
    /// Where the days begin and end: the zone of the latest night, or UTC without any.
    pub zone: TimeZone,
    /// With the alarm as it is now if it still exists.
    pub rings: Vec<(Ring, Option<Alarm>)>,
}

#[derive(Clone, Debug, PartialEq)]
pub struct NightDetail {
    pub entry: NightEntry,
    /// Absent only while the recording of a tracked night is missing.
    pub measured: Option<MeasuredNight>,
    /// Alarms that went off during the night, with the alarm as it is now if it still exists.
    pub rings: Vec<(Ring, Option<Alarm>)>,
    pub goal_minutes: u16,
    /// The nights before and after this one, naps included.
    pub previous: Option<Uuid>,
    pub next: Option<Uuid>,
}

/// Everything the rules say about a night, and what they looked at.
#[derive(Clone, Debug, PartialEq)]
pub struct MeasuredNight {
    pub report: NightReport,
    pub events: Vec<NightEvent>,
    /// Versions of the formulas on the phone behind the readings, if there are any.
    pub movement_version: Option<u32>,
    pub sound_version: Option<u32>,
}

#[derive(Clone, Debug, PartialEq)]
pub struct Trends {
    pub goal_minutes: u16,
    pub report: TrendReport,
    /// Nights of the period whose recording is missing. They are in no average.
    pub incomplete_nights: u32,
}
