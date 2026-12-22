use serde::{Deserialize, Serialize};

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

/// Sleep of one night or nap that counts towards the goal of its day.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct NightTotal {
    pub day: i64,
    pub asleep_seconds: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct SleepDebt {
    pub debt_seconds: u32,
    /// Days with a recorded sleep. The others are left out and not counted as sleepless.
    pub days: u32,
}

/// Sleep missing against the goal over the days given. Naps and longer nights pay it back.
#[cfg_attr(feature = "uniffi", uniffi::export)]
pub fn calculate_debt(totals: &[NightTotal], goal_seconds: u32) -> SleepDebt {
    let mut days: Vec<i64> = totals.iter().map(|total| total.day).collect();
    days.sort_unstable();
    days.dedup();
    let asleep: i64 = totals
        .iter()
        .map(|total| i64::from(total.asleep_seconds))
        .sum();
    let wanted = days.len() as i64 * i64::from(goal_seconds);
    SleepDebt {
        debt_seconds: (wanted - asleep).max(0) as u32,
        days: days.len() as u32,
    }
}
