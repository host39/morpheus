mod support;

use morpheus_domain::{
    SleepPeriod, TrendPoint, build_trend_point, calculate_regularity, night_day, summarize_trend,
};
use support::{STILL, analyze, build_night, build_normal_night};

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

fn sleep(started_at_ms: i64, hours: usize, offset_minutes: i32) -> SleepPeriod {
    SleepPeriod {
        started_at_ms,
        offset_minutes,
        nap: false,
        analysis: analyze(&build_night(&[(hours * 60, Some((6, STILL)))])),
    }
}

#[test]
fn a_split_night_uses_the_first_sleep_and_last_waking_in_either_order() {
    let day = |day: i64| BEDTIME + day * 24 * HOUR_MS;
    let last = night_day(BEDTIME, 0, false) + 4;
    let mut periods: Vec<_> = (0..5).map(|index| sleep(day(index), 8, 0)).collect();
    // The usual midpoint is 03:00. On night three it moves to 04:00 and back.
    periods[2] = sleep(day(2) + HOUR_MS, 8, 0);
    let shift = |nights: &[SleepPeriod]| calculate_regularity(nights, last).midpoint_shift_seconds;
    assert_eq!(shift(&periods), Some(1800));

    // Split midnight to 08:00 at 02:00, resuming at 03:00. A nap is separate.
    periods[2] = sleep(day(2) + HOUR_MS, 2, 0);
    periods.push(sleep(day(2) + 4 * HOUR_MS, 5, 0));
    periods.push(SleepPeriod {
        nap: true,
        ..sleep(day(2) - 8 * HOUR_MS, 1, 0)
    });
    assert_eq!(shift(&periods), Some(1800));
    periods.reverse();
    assert_eq!(shift(&periods), Some(1800));
}

#[test]
fn split_and_whole_nights_use_the_same_morning_clock() {
    let last = night_day(BEDTIME, 0, false) + 4;
    let start = BEDTIME + 2 * 24 * HOUR_MS;
    for change in [-1, 1] {
        let offset = change * 60;
        let mut periods: Vec<_> = (0..5)
            .map(|day| {
                let bedtime = BEDTIME + day * 24 * HOUR_MS;
                if day < 2 {
                    sleep(bedtime, 8, 0)
                } else {
                    sleep(bedtime - i64::from(change) * HOUR_MS, 8, offset)
                }
            })
            .collect();
        // On the transition night the clock changes after the first recording ends.
        periods[2] = sleep(start, 8, offset);
        let shift =
            |nights: &[SleepPeriod]| calculate_regularity(nights, last).midpoint_shift_seconds;
        assert_eq!(shift(&periods), Some(1800));
        periods[2] = sleep(start, 2, 0);
        periods.push(sleep(start + 4 * HOUR_MS, 4, offset));
        assert_eq!(shift(&periods), Some(1800));
        periods.reverse();
        assert_eq!(shift(&periods), Some(1800));
    }
}
