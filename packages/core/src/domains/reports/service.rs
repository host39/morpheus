use std::collections::HashMap;
use std::sync::Arc;

use jiff::civil::Date;
use jiff::tz::{Offset, TimeZone};
use jiff::{Timestamp, ToSpan};
use morpheus_domain::{
    NightAnalysis, NightSource, REGULARITY_DAYS, Recording, SleepPeriod, analyze_night,
    build_trend_point, compare_days, report_night,
};
use morpheus_records::{
    Alarm, Body, Content, Kind, Night, Record, Ring, SETTINGS_ID, Tag, VersionedRecording,
};
use uuid::Uuid;

use crate::domains::records::{NightEntry, RecordReader};
use crate::domains::reports::entities::{
    Account, AlarmHistory, MeasuredNight, NightDetail, NightOverview, NightPage, Trends,
};
use crate::shared::errors::{DomainError, DomainResult};

pub const MAX_LISTED_DAYS: i64 = 400;
/// The days before are read as well, so this is half of what one request can load.
pub const MAX_TREND_DAYS: i64 = 200;
pub const MAX_FOUND: usize = 100;
pub const MAX_ALARM_DAYS: i64 = 100;
/// The goal of an account whose phone never sent settings.
pub const DEFAULT_GOAL_MINUTES: u16 = 8 * 60;

/// Recordings held in memory at once, about 100 kB each.
const RECORDINGS_AT_ONCE: usize = 32;

pub struct ReportService {
    repository: Arc<dyn RecordReader>,
}

impl ReportService {
    pub fn new(repository: Arc<dyn RecordReader>) -> Self {
        Self { repository }
    }

    pub async fn describe_account(&self, user_id: Uuid) -> DomainResult<Account> {
        Ok(Account {
            goal_minutes: self.find_goal(user_id).await?,
            synced_at_ms: self.repository.find_last_sync(user_id).await?,
        })
    }

    /// Nights and naps of these days, both included, the oldest first.
    pub async fn list_nights(
        &self,
        user_id: Uuid,
        from: Date,
        to: Date,
    ) -> DomainResult<Vec<NightOverview>> {
        check_days(from, to, MAX_LISTED_DAYS)?;
        let nights = self.repository.list_nights(user_id, from, to).await?;
        self.describe_nights(user_id, nights).await
    }

    /// At most `limit` nights and naps of these days, both included, the latest first. `after` is
    /// the last night of the page before.
    pub async fn page_nights(
        &self,
        user_id: Uuid,
        (from, to): (Date, Date),
        tag: Option<Tag>,
        after: Option<Uuid>,
        limit: usize,
    ) -> DomainResult<NightPage> {
        check_days(from, to, MAX_LISTED_DAYS)?;
        let mut nights = self.repository.list_nights(user_id, from, to).await?;
        if let Some(after) = after {
            let position = nights
                .iter()
                .position(|entry| entry.id == after)
                .ok_or_else(|| {
                    DomainError::validation("This page does not exist. Start with the first one.")
                        .with_field("cursor")
                })?;
            nights.truncate(position);
        }
        nights.retain(|entry| tag.is_none_or(|tag| entry.night.tags.contains(&tag)));
        nights.reverse();
        let more = nights.len() > limit;
        nights.truncate(limit);
        Ok(NightPage {
            next: nights.last().filter(|_| more).map(|entry| entry.id),
            nights: self.describe_nights(user_id, nights).await?,
        })
    }

    /// Alarms that went off on these days, both included, also outside of any night.
    pub async fn list_alarms(
        &self,
        user_id: Uuid,
        from: Date,
        to: Date,
    ) -> DomainResult<AlarmHistory> {
        check_days(from, to, MAX_ALARM_DAYS)?;
        let latest = self.repository.search_nights(user_id, "", None, 1).await?;
        let zone = latest
            .first()
            .map_or(TimeZone::UTC, |entry| find_zone(&entry.night));
        let start_of = |day: Date| {
            day.to_zoned_datetime(zone.clone())
                .map(|start| start.timestamp().as_millisecond())
                .map_err(|_| DomainError::validation("This day is out of range.").with_field("to"))
        };
        let until_ms = start_of(to.saturating_add(1.day()))? - 1;
        let rings = self
            .repository
            .list_rings(user_id, start_of(from)?, until_ms)
            .await?;
        Ok(AlarmHistory {
            zone,
            rings: self.add_alarms(user_id, rings).await?,
        })
    }

    /// The latest nights whose note contains `text` and that have `tag`.
    pub async fn search_nights(
        &self,
        user_id: Uuid,
        text: &str,
        tag: Option<Tag>,
    ) -> DomainResult<Vec<NightOverview>> {
        let text = text.trim();
        if text.is_empty() && tag.is_none() {
            return Err(DomainError::validation("Search for a word or a tag.").with_field("text"));
        }
        let nights = self
            .repository
            .search_nights(user_id, text, tag, MAX_FOUND)
            .await?;
        self.describe_nights(user_id, nights).await
    }

    pub async fn describe_night(&self, user_id: Uuid, id: Uuid) -> DomainResult<NightDetail> {
        let Some(Record {
            revision,
            body: Some(Content::Plain(Body::Night(night))),
            ..
        }) = self.repository.find(user_id, Kind::Night, id).await?
        else {
            return Err(DomainError::not_found("Night", id.to_string()));
        };
        let entry = NightEntry {
            id,
            revision,
            night,
        };
        let recording = self
            .repository
            .list_recordings(user_id, &[id])
            .await?
            .pop()
            .map(|(_, recording)| recording);
        let goal_minutes = self.find_goal(user_id).await?;
        let night = &entry.night;
        let day = night.day();
        let first = day.saturating_sub((REGULARITY_DAYS - 1).days());
        let around = self.repository.list_nights(user_id, first, day).await?;
        let analyses = self.analyze(user_id, &around).await?;
        let periods: Vec<SleepPeriod> = around
            .iter()
            .zip(analyses)
            .filter_map(|(entry, analysis)| Some(to_period(&entry.night, analysis?)))
            .collect();
        let movement_version = recording.as_ref().map(|found| found.movement_version);
        let sound_version = recording.as_ref().and_then(|found| found.sound_version);
        let measured = recording
            .map(|found| found.readings)
            .or_else(|| without_sensors(night.source))
            .map(|readings| MeasuredNight {
                report: report_night(
                    &readings,
                    &night.correction,
                    night.nap,
                    &periods,
                    count_days(day),
                    goal_seconds(goal_minutes),
                ),
                events: readings.events,
                movement_version,
                sound_version,
            });
        let rings = self
            .repository
            .list_rings(user_id, night.started_at_ms, night.ended_at_ms)
            .await?;
        let rings = self.add_alarms(user_id, rings).await?;
        let (previous, next) = self.repository.find_neighbors(user_id, &entry).await?;
        Ok(NightDetail {
            measured,
            rings,
            goal_minutes,
            previous,
            next,
            entry,
        })
    }

    /// Compares the days from `from` to `to` with as many days before them. A `tag` leaves nights
    /// without it out of the averages.
    pub async fn compare_days(
        &self,
        user_id: Uuid,
        from: Date,
        to: Date,
        tag: Option<Tag>,
    ) -> DomainResult<Trends> {
        check_days(from, to, MAX_TREND_DAYS)?;
        let (first_day, last_day) = (count_days(from), count_days(to));
        let day_count = last_day - first_day + 1;
        // The regularity of the first day before needs the days that lead up to it.
        let earliest = from.saturating_sub((day_count + REGULARITY_DAYS - 1).days());
        let nights = self.repository.list_nights(user_id, earliest, to).await?;
        let analyses = self.analyze(user_id, &nights).await?;
        let mut periods = Vec::with_capacity(nights.len());
        let mut points = Vec::new();
        let mut incomplete_nights = 0;
        for (NightEntry { night, .. }, analysis) in nights.iter().zip(analyses) {
            let has_tag = tag.is_none_or(|tag| night.tags.contains(&tag));
            let Some(analysis) = analysis else {
                incomplete_nights += u32::from(has_tag && night.day() >= from);
                continue;
            };
            let period = to_period(night, analysis);
            if has_tag {
                points.push(build_trend_point(&period));
            }
            periods.push(period);
        }
        let goal_minutes = self.find_goal(user_id).await?;
        Ok(Trends {
            goal_minutes,
            report: compare_days(
                &periods,
                &points,
                last_day,
                day_count as u32,
                goal_seconds(goal_minutes),
            ),
            incomplete_nights,
        })
    }

    async fn describe_nights(
        &self,
        user_id: Uuid,
        nights: Vec<NightEntry>,
    ) -> DomainResult<Vec<NightOverview>> {
        let analyses = self.analyze(user_id, &nights).await?;
        let started = nights.iter().map(|entry| entry.night.started_at_ms).min();
        let ended = nights.iter().map(|entry| entry.night.ended_at_ms).max();
        let rings = match started.zip(ended) {
            Some((from_ms, to_ms)) => self.repository.list_rings(user_id, from_ms, to_ms).await?,
            None => Vec::new(),
        };
        Ok(nights
            .into_iter()
            .zip(analyses)
            .map(|(entry, analysis)| NightOverview {
                rings: rings
                    .iter()
                    .filter(|ring| rang_during(ring, &entry.night))
                    .cloned()
                    .collect(),
                entry,
                analysis,
            })
            .collect())
    }

    async fn add_alarms(
        &self,
        user_id: Uuid,
        rings: Vec<Ring>,
    ) -> DomainResult<Vec<(Ring, Option<Alarm>)>> {
        let mut alarms: HashMap<Uuid, Option<Alarm>> = HashMap::new();
        for ring in &rings {
            if alarms.contains_key(&ring.alarm_id) {
                continue;
            }
            let found = self
                .repository
                .find(user_id, Kind::Alarm, ring.alarm_id)
                .await?;
            let alarm = match found.and_then(|record| record.body) {
                Some(Content::Plain(Body::Alarm(alarm))) => Some(alarm),
                _ => None,
            };
            alarms.insert(ring.alarm_id, alarm);
        }
        Ok(rings
            .into_iter()
            .map(|ring| {
                let alarm = alarms.get(&ring.alarm_id).cloned().flatten();
                (ring, alarm)
            })
            .collect())
    }

    /// The estimate of each night in the same order. `None` while its recording is missing.
    async fn analyze(
        &self,
        user_id: Uuid,
        nights: &[NightEntry],
    ) -> DomainResult<Vec<Option<NightAnalysis>>> {
        let mut analyses = Vec::with_capacity(nights.len());
        for nights in nights.chunks(RECORDINGS_AT_ONCE) {
            let ids: Vec<Uuid> = nights.iter().map(|entry| entry.id).collect();
            let recordings: HashMap<Uuid, VersionedRecording> = self
                .repository
                .list_recordings(user_id, &ids)
                .await?
                .into_iter()
                .collect();
            analyses.extend(nights.iter().map(|NightEntry { id, night, .. }| {
                match recordings.get(id) {
                    Some(recording) => Some(analyze_night(&recording.readings, &night.correction)),
                    None => without_sensors(night.source)
                        .map(|recording| analyze_night(&recording, &night.correction)),
                }
            }));
        }
        Ok(analyses)
    }

    async fn find_goal(&self, user_id: Uuid) -> DomainResult<u16> {
        let settings = self
            .repository
            .find(user_id, Kind::Settings, SETTINGS_ID)
            .await?;
        Ok(match settings.and_then(|settings| settings.body) {
            Some(Content::Plain(Body::Settings(settings))) => settings.goal_minutes,
            _ => DEFAULT_GOAL_MINUTES,
        })
    }
}

fn check_days(from: Date, to: Date, most: i64) -> DomainResult<()> {
    // PostgreSQL reads no date before the year 1 in this form, and trends read up to a year back.
    if from.year() < 2 || to < from || from.saturating_add(most.days()) <= to {
        return Err(DomainError::validation(format!(
            "Ask for 1 to {most} days, the earliest first."
        ))
        .with_field("to"));
    }
    Ok(())
}

/// A night that was typed in or found from phone use has no readings to wait for.
fn without_sensors(source: NightSource) -> Option<Recording> {
    (source != NightSource::Recorded).then(|| Recording {
        source,
        epochs: Vec::new(),
        events: Vec::new(),
        sounds: Vec::new(),
    })
}

fn rang_during(ring: &Ring, night: &Night) -> bool {
    (night.started_at_ms..=night.ended_at_ms).contains(&ring.started_at_ms)
}

fn to_period(night: &Night, analysis: NightAnalysis) -> SleepPeriod {
    SleepPeriod {
        started_at_ms: night.started_at_ms,
        offset_minutes: find_offset(night),
        nap: night.nap,
        analysis,
    }
}

/// The time zone of the bedroom. One that this server does not know keeps the offset of the start.
pub fn find_zone(night: &Night) -> TimeZone {
    TimeZone::get(&night.zone).unwrap_or_else(|_| {
        Offset::from_seconds(night.offset_minutes * 60).map_or(TimeZone::UTC, TimeZone::fixed)
    })
}

/// The offset from UTC at the end of a night, which differs from the start when the clocks change.
fn find_offset(night: &Night) -> i32 {
    Timestamp::from_millisecond(night.ended_at_ms).map_or(night.offset_minutes, |ended_at| {
        find_zone(night).to_offset(ended_at).seconds() / 60
    })
}

fn count_days(date: Date) -> i64 {
    let epoch = Date::constant(1970, 1, 1);
    date.duration_since(epoch).as_hours() / 24
}

fn goal_seconds(goal_minutes: u16) -> u32 {
    u32::from(goal_minutes) * 60
}
