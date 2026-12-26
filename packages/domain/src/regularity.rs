use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};

use crate::{
    analysis::NightAnalysis,
    recording::EPOCH_MS,
    stages::Stage,
    trends::{DAY_MS, HOUR_MS, local_time, night_day},
};

/// Days looked at, ending with the night in question.
pub const REGULARITY_DAYS: i64 = 14;
/// Pairs of recorded days in a row that are needed before regularity is shown.
pub const REGULARITY_PAIRS: u32 = 4;

const MINUTES_PER_DAY: usize = 24 * 60;
const MINUTE_EPOCHS: usize = 2;

/// One analyzed night or nap in time. The offset is the one at waking up, so a night in which the
/// clocks change is compared by the clock of its morning.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct SleepPeriod {
    pub started_at_ms: i64,
    pub offset_minutes: i32,
    pub nap: bool,
    pub analysis: NightAnalysis,
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct Regularity {
    /// Sleep Regularity Index. 100 is the same schedule every day, 0 is no pattern at all.
    pub index: Option<f64>,
    /// Pairs of recorded days in a row that were compared, out of [`REGULARITY_PAIRS`] needed.
    pub pairs: u32,
    /// How far the middle of sleep moved from one night to the next on average.
    pub midpoint_shift_seconds: Option<u32>,
}

type Day = Vec<Option<bool>>;

/// Compares every minute with the same minute one day later, over the last [`REGULARITY_DAYS`]
/// days up to `last_day`. Days without a recorded night are unknown, not awake.
#[cfg_attr(feature = "uniffi", uniffi::export)]
pub fn calculate_regularity(periods: &[SleepPeriod], last_day: i64) -> Regularity {
    let recent: Vec<&SleepPeriod> = periods
        .iter()
        .filter(|period| (last_day - REGULARITY_DAYS + 1..=last_day).contains(&owning_day(period)))
        .collect();
    let days = fill_days(&recent);
    let midpoints = find_midpoints(&recent);

    let mut pairs = 0;
    let mut same = 0_u32;
    let mut compared = 0_u32;
    for (day, minutes) in &days {
        let Some(next) = days.get(&(day + 1)) else {
            continue;
        };
        pairs += 1;
        for (today, tomorrow) in minutes.iter().zip(next) {
            if let (Some(today), Some(tomorrow)) = (today, tomorrow) {
                compared += 1;
                same += u32::from(today == tomorrow);
            }
        }
    }
    let shifts: Vec<i64> = midpoints
        .iter()
        .filter_map(|(day, midpoint)| Some((midpoints.get(&(day + 1))? - midpoint).abs()))
        .collect();
    let enough = pairs >= REGULARITY_PAIRS;
    Regularity {
        index: (enough && compared > 0)
            .then(|| (f64::from(same) * 200.0 / f64::from(compared) - 100.0).max(0.0)),
        pairs,
        midpoint_shift_seconds: shifts
            .iter()
            .sum::<i64>()
            .checked_div(shifts.len() as i64)
            .filter(|_| enough)
            .map(|shift_ms| (shift_ms / 1000) as u32),
    }
}

fn owning_day(period: &SleepPeriod) -> i64 {
    night_day(period.started_at_ms, period.offset_minutes, period.nap)
}

/// Every day runs from noon to noon, so that a night is in one piece.
fn fill_days(periods: &[&SleepPeriod]) -> BTreeMap<i64, Day> {
    let mut days: BTreeMap<i64, Day> = periods
        .iter()
        .filter(|period| !period.nap)
        .map(|period| (owning_day(period), vec![Some(false); MINUTES_PER_DAY]))
        .collect();
    for period in periods {
        let start_ms = local_time(period.started_at_ms, period.offset_minutes)
            + period.analysis.start_ms
            - DAY_MS / 2;
        for (minute, epochs) in period.analysis.epochs.chunks(MINUTE_EPOCHS).enumerate() {
            let minute_ms = start_ms + (minute * MINUTE_EPOCHS) as i64 * EPOCH_MS;
            let position = (minute_ms.rem_euclid(DAY_MS) / (HOUR_MS / 60)) as usize;
            if let Some(day) = days.get_mut(&minute_ms.div_euclid(DAY_MS)) {
                day[position] = epochs
                    .iter()
                    .all(|epoch| epoch.stage != Stage::Unknown)
                    .then(|| epochs[0].stage.is_asleep());
            }
        }
    }
    days
}

/// A split night has the same midpoint as one recording with an awakening in between.
/// Combine elapsed times first, then compare the nights by the clock at final waking.
fn find_midpoints(periods: &[&SleepPeriod]) -> BTreeMap<i64, i64> {
    struct SleepBounds {
        onset_ms: i64,
        wake_ms: i64,
        offset_minutes: i32,
    }

    let mut nights = BTreeMap::new();
    for period in periods.iter().filter(|period| !period.nap) {
        let statistics = &period.analysis.statistics;
        let (Some(onset), Some(wake)) = (statistics.fell_asleep_ms, statistics.woke_up_ms) else {
            continue;
        };
        let onset_ms = period.started_at_ms + onset;
        let wake_ms = period.started_at_ms + wake;
        let bounds = nights.entry(owning_day(period)).or_insert(SleepBounds {
            onset_ms,
            wake_ms,
            offset_minutes: period.offset_minutes,
        });
        bounds.onset_ms = bounds.onset_ms.min(onset_ms);
        if wake_ms > bounds.wake_ms {
            bounds.wake_ms = wake_ms;
            bounds.offset_minutes = period.offset_minutes;
        }
    }
    nights
        .into_iter()
        .map(|(day, bounds)| {
            let middle = bounds.onset_ms.midpoint(bounds.wake_ms);
            (
                day,
                local_time(middle, bounds.offset_minutes) - day * DAY_MS,
            )
        })
        .collect()
}
