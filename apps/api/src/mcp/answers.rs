//! What an assistant reads: names with their units, times with their offset, and no private notes.

use jiff::Timestamp;
use jiff::tz::TimeZone;
use morpheus_core::{
    Account, AlarmHistory, NightDetail, NightOverview, NightPage, Trends, find_zone,
};
use morpheus_domain::{
    Correction, NightAnalysis, NightSource, ScoreStatus, Statistics, Trend, TrendWeek,
};
use morpheus_records::{Alarm, Night, Outcome, Ring, Tag};
use schemars::JsonSchema;
use serde::Serialize;
use uuid::Uuid;

const NOTE: &str = "Totals and stages are estimates. A missing value is unknown, not zero.";

/// Where the numbers of a night come from.
#[derive(Serialize, JsonSchema)]
#[serde(rename_all = "snake_case")]
enum Basis {
    /// Estimated from the movement that the phone or a watch recorded.
    Estimated,
    /// Only the times are known, typed in or found from the use of the phone.
    TimesOnly,
    /// The phone recorded the night and has not sent its readings yet.
    ReadingsMissing,
}

#[derive(Serialize, JsonSchema)]
#[serde(rename_all = "camelCase")]
pub struct NightList {
    nights: Vec<NightSummary>,
    /// Pass it as `cursor` for older nights. Missing at the end.
    #[serde(skip_serializing_if = "Option::is_none")]
    next_cursor: Option<Uuid>,
    goal_minutes: u16,
    /// When a phone last sent its nights, in UTC. Later nights are missing here.
    synced_at: Option<String>,
    note: &'static str,
}

impl NightList {
    pub fn new(page: NightPage, account: &Account) -> Self {
        Self {
            nights: page.nights.iter().map(NightSummary::from).collect(),
            next_cursor: page.next,
            goal_minutes: account.goal_minutes,
            synced_at: account
                .synced_at_ms
                .map(|at_ms| format_moment(at_ms, &TimeZone::UTC)),
            note: NOTE,
        }
    }
}

#[derive(Serialize, JsonSchema)]
#[serde(rename_all = "camelCase")]
struct NightSummary {
    id: Uuid,
    /// The day on which the night began.
    day: String,
    nap: bool,
    basis: Basis,
    /// Whether the user changed times or states by hand.
    corrected: bool,
    time_zone: String,
    into_bed_at: String,
    out_of_bed_at: String,
    fell_asleep_at: Option<String>,
    woke_up_at: Option<String>,
    in_bed_minutes: Option<u32>,
    asleep_minutes: Option<u32>,
    awake_minutes: Option<u32>,
    /// Time in bed without readings, neither asleep nor awake.
    unknown_minutes: Option<u32>,
    /// Asleep as a share of the time in bed with readings.
    efficiency_percent: Option<u32>,
    awakenings: Option<usize>,
    /// By the user, from 1 to 5.
    rating: Option<u8>,
    tags: Vec<Tag>,
    /// The user wrote a private note. It is not available here.
    has_private_note: bool,
    alarms: Vec<AlarmRing>,
}

impl From<&NightOverview> for NightSummary {
    fn from(overview: &NightOverview) -> Self {
        let rings = overview.rings.iter().map(|ring| (ring, None));
        Self::new(
            overview.entry.id,
            &overview.entry.night,
            overview.analysis.as_ref(),
            rings,
        )
    }
}

impl NightSummary {
    fn new<'a>(
        id: Uuid,
        night: &Night,
        analysis: Option<&NightAnalysis>,
        rings: impl Iterator<Item = (&'a Ring, Option<&'a Alarm>)>,
    ) -> Self {
        let zone = find_zone(night);
        let statistics = analysis.map(|analysis| &analysis.statistics);
        let correction = &night.correction;
        let at = |within_ms: i64| format_moment(night.started_at_ms + within_ms, &zone);
        let minutes = |read: fn(&Statistics) -> u32| {
            statistics.map(|statistics| to_minutes(read(statistics)))
        };
        let into_bed_ms = analysis.map_or(correction.into_bed_ms.unwrap_or(0), |analysis| {
            analysis.start_ms
        });
        let out_of_bed_ms = statistics.map_or(
            correction
                .out_of_bed_ms
                .unwrap_or(night.ended_at_ms - night.started_at_ms),
            |statistics| into_bed_ms + i64::from(statistics.in_bed_seconds) * 1000,
        );
        Self {
            id,
            day: night.day().to_string(),
            nap: night.nap,
            basis: match (night.source, analysis) {
                (_, None) => Basis::ReadingsMissing,
                (NightSource::Recorded, _) => Basis::Estimated,
                (NightSource::Manual | NightSource::PhoneUse, _) => Basis::TimesOnly,
            },
            corrected: *correction != Correction::default(),
            time_zone: night.zone.clone(),
            into_bed_at: at(into_bed_ms),
            out_of_bed_at: at(out_of_bed_ms),
            fell_asleep_at: statistics
                .and_then(|statistics| statistics.fell_asleep_ms)
                .map(at),
            woke_up_at: statistics
                .and_then(|statistics| statistics.woke_up_ms)
                .map(at),
            in_bed_minutes: minutes(|statistics| statistics.in_bed_seconds),
            asleep_minutes: minutes(|statistics| statistics.asleep_seconds),
            awake_minutes: minutes(|statistics| statistics.awake_seconds),
            unknown_minutes: minutes(|statistics| statistics.unknown_seconds),
            efficiency_percent: statistics
                .and_then(|statistics| statistics.efficiency)
                .map(round),
            awakenings: statistics.map(|statistics| statistics.awakenings.len()),
            rating: night.rating,
            tags: night.tags.clone(),
            has_private_note: !night.note.is_empty(),
            alarms: rings
                .map(|(ring, alarm)| AlarmRing::new(ring, alarm, &zone))
                .collect(),
        }
    }
}

/// An alarm that went off.
#[derive(Serialize, JsonSchema)]
#[serde(rename_all = "camelCase")]
struct AlarmRing {
    #[serde(skip_serializing_if = "Option::is_none")]
    label: Option<String>,
    set_for: String,
    /// Earlier than `setFor` when light sleep started the alarm.
    rang_at: String,
    ended_at: String,
    snoozes: u16,
    outcome: Outcome,
}

impl AlarmRing {
    fn new(ring: &Ring, alarm: Option<&Alarm>, zone: &TimeZone) -> Self {
        Self {
            label: alarm
                .map(|alarm| alarm.label.clone())
                .filter(|label| !label.is_empty()),
            set_for: format_moment(ring.scheduled_at_ms, zone),
            rang_at: format_moment(ring.started_at_ms, zone),
            ended_at: format_moment(ring.ended_at_ms, zone),
            snoozes: ring.snoozes,
            outcome: ring.outcome,
        }
    }
}

#[derive(Serialize, JsonSchema)]
#[serde(rename_all = "camelCase")]
pub struct NightReport {
    night: NightSummary,
    goal_minutes: u16,
    /// Missing while the readings are.
    details: Option<Details>,
    previous_id: Option<Uuid>,
    next_id: Option<Uuid>,
    note: &'static str,
}

#[derive(Serialize, JsonSchema)]
#[serde(rename_all = "camelCase")]
struct Details {
    /// Rough estimates from movement. Deep means lying very still.
    light_minutes: u32,
    deep_minutes: u32,
    rem_minutes: u32,
    minutes_to_fall_asleep: Option<u32>,
    awake_periods: Vec<Period>,
    /// From 0 to 100. Missing for naps, nights without sleep and nights with large gaps.
    score: Option<u8>,
    score_status: ScoreStatus,
    /// Sleep Regularity Index of the 14 days up to this night, at most 100.
    regularity: Option<u32>,
    /// Missing when the microphone was off.
    snoring_minutes: Option<u32>,
    /// Beats per minute while asleep. Missing without a watch.
    average_heart_rate: Option<u32>,
    /// Lowest average over five minutes of sleep, in beats per minute.
    lowest_heart_rate: Option<u32>,
}

#[derive(Serialize, JsonSchema)]
struct Period {
    from: String,
    to: String,
}

impl From<NightDetail> for NightReport {
    fn from(detail: NightDetail) -> Self {
        let night = &detail.entry.night;
        let zone = find_zone(night);
        let report = detail.measured.as_ref().map(|measured| &measured.report);
        let at = |within_ms: i64| format_moment(night.started_at_ms + within_ms, &zone);
        Self {
            night: NightSummary::new(
                detail.entry.id,
                night,
                report.map(|report| &report.analysis),
                detail
                    .rings
                    .iter()
                    .map(|(ring, alarm)| (ring, alarm.as_ref())),
            ),
            details: report.map(|report| {
                let statistics = &report.analysis.statistics;
                Details {
                    light_minutes: to_minutes(statistics.light_seconds),
                    deep_minutes: to_minutes(statistics.deep_seconds),
                    rem_minutes: to_minutes(statistics.rem_seconds),
                    minutes_to_fall_asleep: statistics.latency_seconds.map(to_minutes),
                    awake_periods: statistics
                        .awakenings
                        .iter()
                        .map(|awake| Period {
                            from: at(awake.start_ms),
                            to: at(awake.end_ms),
                        })
                        .collect(),
                    score: report.score.total,
                    score_status: report.score.status,
                    regularity: report.regularity.index.map(round),
                    snoring_minutes: (report.sounds.listened_seconds > 0)
                        .then(|| to_minutes(report.sounds.snoring_seconds)),
                    average_heart_rate: report.heart.average.map(|rate| round(rate.into())),
                    lowest_heart_rate: report.heart.lowest.map(|rate| round(rate.into())),
                }
            }),
            goal_minutes: detail.goal_minutes,
            previous_id: detail.previous,
            next_id: detail.next,
            note: NOTE,
        }
    }
}

#[derive(Serialize, JsonSchema)]
#[serde(rename_all = "camelCase")]
pub struct DaysSummary {
    from: String,
    to: String,
    goal_minutes: u16,
    average: Average,
    /// As many days just before `from`.
    average_before: Average,
    /// The latest week first.
    weeks: Vec<Week>,
    /// Recorded nights that are in no average, because the phone has not sent their readings.
    nights_with_missing_readings: u32,
    note: &'static str,
}

/// Averages over nights with sleep. Clock times are those of the bedroom.
#[derive(Serialize, JsonSchema)]
#[serde(rename_all = "camelCase")]
struct Average {
    nights: u32,
    asleep_minutes: Option<u32>,
    /// For example 22:45.
    into_bed: Option<String>,
    woke_up: Option<String>,
    efficiency_percent: Option<u32>,
    /// Sleep missing against the goal, over all of these days. Naps pay it back, and days without a
    /// night do not count.
    sleep_debt_minutes: u32,
    /// Sleep Regularity Index of the last 14 of these days, at most 100.
    regularity: Option<u32>,
}

#[derive(Serialize, JsonSchema)]
#[serde(rename_all = "camelCase")]
struct Week {
    first_day: String,
    average: Average,
}

impl Average {
    fn new(trend: &Trend, regularity: Option<f64>) -> Self {
        Self {
            nights: trend.nights,
            asleep_minutes: trend.asleep_seconds.map(to_minutes),
            into_bed: trend.into_bed_minutes.map(format_clock),
            woke_up: trend.woke_up_minutes.map(format_clock),
            efficiency_percent: trend.efficiency.map(round),
            sleep_debt_minutes: to_minutes(trend.debt_seconds),
            regularity: regularity.map(round),
        }
    }
}

impl From<Trends> for DaysSummary {
    fn from(trends: Trends) -> Self {
        let report = trends.report;
        Self {
            from: format_day(report.first_day),
            to: format_day(report.last_day),
            goal_minutes: trends.goal_minutes,
            average: Average::new(&report.trend, report.regularity.index),
            average_before: Average::new(&report.before, report.regularity_before.index),
            weeks: report
                .weeks
                .iter()
                .map(|week: &TrendWeek| Week {
                    first_day: format_day(week.first_day),
                    average: Average::new(&week.trend, week.regularity.index),
                })
                .collect(),
            nights_with_missing_readings: trends.incomplete_nights,
            note: NOTE,
        }
    }
}

#[derive(Serialize, JsonSchema)]
#[serde(rename_all = "camelCase")]
pub struct AlarmList {
    time_zone: String,
    total_alarms: usize,
    total_snoozes: u32,
    /// The oldest first.
    alarms: Vec<AlarmRing>,
}

impl From<AlarmHistory> for AlarmList {
    fn from(history: AlarmHistory) -> Self {
        Self {
            time_zone: history.zone.iana_name().unwrap_or("UTC").to_owned(),
            total_alarms: history.rings.len(),
            total_snoozes: history
                .rings
                .iter()
                .map(|(ring, _)| u32::from(ring.snoozes))
                .sum(),
            alarms: history
                .rings
                .iter()
                .map(|(ring, alarm)| AlarmRing::new(ring, alarm.as_ref(), &history.zone))
                .collect(),
        }
    }
}

/// For example `2026-12-21T23:38:00+05:30`.
fn format_moment(at_ms: i64, zone: &TimeZone) -> String {
    Timestamp::from_millisecond(at_ms).map_or_else(
        |_| "unknown".to_owned(),
        |at| {
            at.to_zoned_datetime(zone.clone())
                .strftime("%Y-%m-%dT%H:%M:%S%:z")
                .to_string()
        },
    )
}

/// `minutes` since noon as a clock time.
fn format_clock(minutes: i32) -> String {
    let of_day = (minutes + 12 * 60).rem_euclid(24 * 60);
    format!("{:02}:{:02}", of_day / 60, of_day % 60)
}

fn format_day(day: i64) -> String {
    jiff::civil::Date::constant(1970, 1, 1)
        .saturating_add(jiff::Span::new().days(day))
        .to_string()
}

fn to_minutes(seconds: u32) -> u32 {
    (seconds + 30) / 60
}

fn round(value: f64) -> u32 {
    value.round() as u32
}
