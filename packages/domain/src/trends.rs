use std::collections::BTreeSet;

use serde::{Deserialize, Serialize};

use crate::regularity::SleepPeriod;

const MINUTE_MS: i64 = 60_000;
pub(crate) const HOUR_MS: i64 = 60 * MINUTE_MS;
pub(crate) const DAY_MS: i64 = 24 * HOUR_MS;

/// Calendar day a sleep belongs to, in days since 1970-01-01 by the clock at the start.
///
/// A night belongs to the evening it follows, so going to bed at one in the morning still counts
/// for the day before. A nap belongs to the day it started on.
#[cfg_attr(feature = "uniffi", uniffi::export)]
pub fn night_day(started_at_ms: i64, offset_minutes: i32, nap: bool) -> i64 {
    let local_ms = local_time(started_at_ms, offset_minutes);
    let evening_ms = if nap {
        local_ms
    } else {
        local_ms - 12 * HOUR_MS
    };
    evening_ms.div_euclid(DAY_MS)
}

pub(crate) fn local_time(at_ms: i64, offset_minutes: i32) -> i64 {
    at_ms + i64::from(offset_minutes) * MINUTE_MS
}

/// One night or nap as a point in the trends. Clock times are minutes since noon of `day`, so that
/// a bedtime before and one after midnight can be averaged.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct TrendPoint {
    pub day: i64,
    pub nap: bool,
    pub asleep_seconds: u32,
    pub into_bed_minutes: i32,
    pub woke_up_minutes: Option<i32>,
    pub efficiency: Option<f64>,
}

/// Averages of a period. Days without a recording are left out and never counted as sleepless.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct Trend {
    /// Days with a recorded night. The averages cover these and leave naps out.
    pub nights: u32,
    pub asleep_seconds: Option<u32>,
    pub into_bed_minutes: Option<i32>,
    pub woke_up_minutes: Option<i32>,
    pub efficiency: Option<f64>,
    /// Sleep missing against the goal. Naps and longer nights pay it back.
    pub debt_seconds: u32,
}

#[cfg_attr(feature = "uniffi", uniffi::export)]
pub fn build_trend_point(period: &SleepPeriod) -> TrendPoint {
    let day = night_day(period.started_at_ms, period.offset_minutes, period.nap);
    let noon_ms = day * DAY_MS + DAY_MS / 2;
    let clock_minutes = |at_ms: i64| {
        let local_ms = local_time(period.started_at_ms + at_ms, period.offset_minutes);
        (local_ms - noon_ms).div_euclid(MINUTE_MS) as i32
    };
    let statistics = &period.analysis.statistics;
    TrendPoint {
        day,
        nap: period.nap,
        asleep_seconds: statistics.asleep_seconds,
        into_bed_minutes: clock_minutes(period.analysis.start_ms),
        woke_up_minutes: statistics.woke_up_ms.map(clock_minutes),
        efficiency: statistics.efficiency,
    }
}

#[cfg_attr(feature = "uniffi", uniffi::export)]
pub fn summarize_trend(points: &[TrendPoint], goal_seconds: u32) -> Trend {
    let nights: Vec<&TrendPoint> = points.iter().filter(|point| !point.nap).collect();
    let night_days = count_days(nights.iter().map(|point| point.day));
    let night_seconds: u32 = nights.iter().map(|point| point.asleep_seconds).sum();
    let into_bed: Vec<f64> = nights
        .iter()
        .map(|point| f64::from(point.into_bed_minutes))
        .collect();
    let woke_up: Vec<f64> = nights
        .iter()
        .filter_map(|point| point.woke_up_minutes.map(f64::from))
        .collect();
    let efficiency: Vec<f64> = nights.iter().filter_map(|point| point.efficiency).collect();
    let minutes = |values: &[f64]| average(values).map(|minutes| minutes.round() as i32);

    let wanted =
        u64::from(count_days(points.iter().map(|point| point.day))) * u64::from(goal_seconds);
    let asleep: u64 = points
        .iter()
        .map(|point| u64::from(point.asleep_seconds))
        .sum();
    Trend {
        nights: night_days,
        asleep_seconds: night_seconds.checked_div(night_days),
        into_bed_minutes: minutes(&into_bed),
        woke_up_minutes: minutes(&woke_up),
        efficiency: average(&efficiency),
        debt_seconds: wanted.saturating_sub(asleep) as u32,
    }
}

fn count_days(days: impl Iterator<Item = i64>) -> u32 {
    days.collect::<BTreeSet<i64>>().len() as u32
}

fn average(values: &[f64]) -> Option<f64> {
    (!values.is_empty()).then(|| values.iter().sum::<f64>() / values.len() as f64)
}
