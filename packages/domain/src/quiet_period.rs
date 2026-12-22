use serde::{Deserialize, Serialize};

use crate::statistics::Interval;

const MINUTE_MS: i64 = 60_000;
const SHORTEST_PERIOD_MS: i64 = 180 * MINUTE_MS;
/// A longer one means that the phone lay somewhere else.
const LONGEST_PERIOD_MS: i64 = 16 * 60 * MINUTE_MS;
/// A look at the clock, or a notification that lights the screen.
const BRIEF_USE_MS: i64 = 5 * MINUTE_MS;
/// Without the phone for this long before and after a brief use, the person was in bed.
const QUIET_AROUND_MS: i64 = 60 * MINUTE_MS;

/// A long time without phone use, which may have been sleep.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct QuietPeriod {
    pub period: Interval,
    /// Brief phone use in between.
    pub uses: Vec<Interval>,
}

/// Finds the longest time without phone use that is long enough to be a night. `uses` are the
/// times with the screen on in milliseconds, in order.
///
/// The period starts and ends with phone use, so time before the first use is never suggested.
#[cfg_attr(feature = "uniffi", uniffi::export)]
pub fn find_quiet_period(uses: &[Interval]) -> Option<QuietPeriod> {
    let quiet = |before: &Interval, after: &Interval| after.start_ms - before.end_ms;
    let is_brief = |index: usize| {
        index > 0
            && index + 1 < uses.len()
            && uses[index].end_ms - uses[index].start_ms <= BRIEF_USE_MS
            && quiet(&uses[index - 1], &uses[index]) >= QUIET_AROUND_MS
            && quiet(&uses[index], &uses[index + 1]) >= QUIET_AROUND_MS
    };
    let bounds: Vec<usize> = (0..uses.len()).filter(|index| !is_brief(*index)).collect();
    bounds
        .windows(2)
        .map(|pair| QuietPeriod {
            period: Interval {
                start_ms: uses[pair[0]].end_ms,
                end_ms: uses[pair[1]].start_ms,
            },
            uses: uses[pair[0] + 1..pair[1]].to_vec(),
        })
        .filter(|quiet| {
            let length = quiet.period.end_ms - quiet.period.start_ms;
            (SHORTEST_PERIOD_MS..=LONGEST_PERIOD_MS).contains(&length)
        })
        .max_by_key(|quiet| quiet.period.end_ms - quiet.period.start_ms)
}
