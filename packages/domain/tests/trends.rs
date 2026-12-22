mod support;

use morpheus_domain::{SleepPeriod, TrendPoint, build_trend_point, summarize_trend};
use support::{analyze, build_night, build_normal_night};

const GOAL: u32 = 8 * 3600;
const HOUR_MS: i64 = 3_600_000;
/// 2026-12-01 23:00 UTC.
const BEDTIME: i64 = 1_796_166_000_000;

fn point(day: i64, nap: bool, hours: u32) -> TrendPoint {
    TrendPoint {
        day,
        nap,
        asleep_seconds: hours * 3600,
        into_bed_minutes: 11 * 60,
        woke_up_minutes: Some(19 * 60),
        efficiency: Some(90.0),
    }
}

#[test]
fn places_a_night_on_the_clock_of_its_evening() {
    let mut period = SleepPeriod {
        started_at_ms: BEDTIME,
        offset_minutes: 0,
        nap: false,
        analysis: analyze(&build_normal_night()),
    };
    let night = build_trend_point(&period);
    assert_eq!(night.into_bed_minutes, 11 * 60);
    assert_eq!(night.woke_up_minutes, Some(11 * 60 + 470));

    // Two hours later is one in the morning, on the same evening.
    period.started_at_ms += 2 * HOUR_MS;
    let late = build_trend_point(&period);
    assert_eq!((late.day, late.into_bed_minutes), (night.day, 13 * 60));
}

#[test]
fn averages_across_midnight() {
    let mut late = point(2, false, 6);
    late.into_bed_minutes = 13 * 60;
    late.efficiency = None;

    let trend = summarize_trend(&[point(1, false, 8), late, point(2, true, 1)], GOAL);

    assert_eq!(trend.nights, 2);
    assert_eq!(trend.asleep_seconds, Some(7 * 3600));
    assert_eq!(trend.into_bed_minutes, Some(12 * 60));
    assert_eq!(trend.efficiency, Some(90.0));
}

#[test]
fn pays_sleep_debt_back_with_naps_and_skips_missing_days() {
    let trend = summarize_trend(
        &[point(1, false, 6), point(1, true, 1), point(4, false, 7)],
        GOAL,
    );
    assert_eq!((trend.debt_seconds, trend.nights), (2 * 3600, 2));

    let rested = summarize_trend(&[point(1, false, 10)], GOAL);
    assert_eq!(rested.debt_seconds, 0);
}

#[test]
fn has_no_averages_without_nights() {
    let trend = summarize_trend(&[], GOAL);
    assert_eq!((trend.nights, trend.asleep_seconds), (0, None));
    assert_eq!((trend.into_bed_minutes, trend.efficiency), (None, None));

    let sleepless = build_trend_point(&SleepPeriod {
        started_at_ms: BEDTIME,
        offset_minutes: 60,
        nap: false,
        analysis: analyze(&build_night(&[])),
    });
    assert_eq!(sleepless.woke_up_minutes, None);
}
