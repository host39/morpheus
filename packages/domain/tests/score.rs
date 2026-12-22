mod support;

use morpheus_domain::{
    Correction, NightAnalysis, NightTotal, Regularity, ScorePartKind, ScoreStatus, SleepPeriod,
    analyze_night, calculate_debt, calculate_regularity, night_day, score_night,
};
use support::{TURNING, analyze, build_night, build_normal_night};

const GOAL: u32 = 8 * 3600;
const HOUR_MS: i64 = 3_600_000;
const DAY_MS: i64 = 24 * HOUR_MS;
/// 2026-12-01 23:00 UTC.
const BEDTIME: i64 = 1_796_166_000_000;

const NO_HISTORY: Regularity = Regularity {
    index: None,
    pairs: 0,
    midpoint_shift_seconds: None,
};

fn period(started_at_ms: i64, analysis: &NightAnalysis) -> SleepPeriod {
    SleepPeriod {
        started_at_ms,
        offset_minutes: 0,
        nap: false,
        analysis: analysis.clone(),
    }
}

fn points(analysis: &NightAnalysis, regularity: &Regularity) -> Vec<Option<u8>> {
    score_night(analysis, regularity, GOAL, false)
        .parts
        .iter()
        .map(|part| part.points)
        .collect()
}

#[test]
fn scores_a_normal_night_without_history() {
    let analysis = analyze(&build_normal_night());

    let score = score_night(&analysis, &NO_HISTORY, GOAL, false);

    assert_eq!(
        points(&analysis, &NO_HISTORY),
        [Some(82), Some(98), Some(100), None, Some(100)]
    );
    assert_eq!(score.status, ScoreStatus::Scored);
    assert_eq!(score.total, Some(92));
}

#[test]
fn scores_a_short_night_lower() {
    let analysis = analyze(&build_night(&[(300, Some((6, TURNING)))]));

    let score = score_night(&analysis, &NO_HISTORY, GOAL, false);

    assert_eq!(
        points(&analysis, &NO_HISTORY),
        [Some(38), Some(100), Some(100), None, Some(0)]
    );
    assert_eq!(score.total, Some(60));
}

#[test]
fn withholds_the_score_when_it_would_mislead() {
    let gaps = analyze(&build_night(&[(200, Some((6, TURNING))), (100, None)]));
    assert_eq!(
        score_night(&gaps, &NO_HISTORY, GOAL, false).status,
        ScoreStatus::TooManyGaps
    );

    let nap = analyze(&build_night(&[(40, Some((6, TURNING)))]));
    let score = score_night(&nap, &NO_HISTORY, GOAL, true);
    assert_eq!((score.status, score.total), (ScoreStatus::Nap, None));
    assert_eq!(nap.statistics.asleep_seconds, 40 * 60);
}

#[test]
fn reports_a_perfect_schedule_after_five_nights() {
    let analysis = analyze(&build_normal_night());
    let nights = |count: i64| -> Vec<SleepPeriod> {
        (0..count)
            .map(|day| period(BEDTIME + day * DAY_MS, &analysis))
            .collect()
    };
    let first_day = night_day(BEDTIME, 0, false);

    let early = calculate_regularity(&nights(4), first_day + 3);
    assert_eq!((early.index, early.pairs), (None, 3));

    let regular = calculate_regularity(&nights(5), first_day + 4);
    assert_eq!(regular.index, Some(100.0));
    assert_eq!(regular.midpoint_shift_seconds, Some(0));
    let score = score_night(&analysis, &regular, GOAL, false);
    assert_eq!(score.total, Some(93));
}

#[test]
fn lowers_regularity_when_bedtime_moves() {
    let analysis = analyze(&build_night(&[(480, Some((6, TURNING)))]));
    let nights: Vec<SleepPeriod> = (0..5)
        .map(|day| period(BEDTIME + day * DAY_MS + (day % 2) * 2 * HOUR_MS, &analysis))
        .collect();

    let regularity = calculate_regularity(&nights, night_day(BEDTIME, 0, false) + 4);

    // Two of 24 hours differ at each end of the night, which leaves 20 of 24 the same.
    let index = regularity.index.expect("five nights in a row");
    assert!((index - (20.0 / 24.0 * 200.0 - 100.0)).abs() < 1e-9);
    assert_eq!(regularity.midpoint_shift_seconds, Some(2 * 3600));
}

#[test]
fn leaves_missing_days_out_of_regularity() {
    let analysis = analyze(&build_normal_night());
    let nights: Vec<SleepPeriod> = [0, 1, 2, 4, 5, 6]
        .into_iter()
        .map(|day| period(BEDTIME + day * DAY_MS, &analysis))
        .collect();

    let regularity = calculate_regularity(&nights, night_day(BEDTIME, 0, false) + 6);

    assert_eq!((regularity.pairs, regularity.index), (4, Some(100.0)));
}

#[test]
fn compares_the_clock_across_a_daylight_saving_change() {
    let analysis = analyze(&build_night(&[(480, Some((6, TURNING)))]));
    // The clock moves one hour ahead on the third day, and so does the person.
    let nights: Vec<SleepPeriod> = (0..5)
        .map(|day| SleepPeriod {
            started_at_ms: BEDTIME + day * DAY_MS - i64::from(day >= 2) * HOUR_MS,
            offset_minutes: if day >= 2 { 60 } else { 0 },
            nap: false,
            analysis: analysis.clone(),
        })
        .collect();

    let regularity = calculate_regularity(&nights, night_day(BEDTIME, 0, false) + 4);

    assert_eq!(regularity.index, Some(100.0));
}

#[test]
fn assigns_a_night_to_the_evening_before() {
    let evening = night_day(BEDTIME, 0, false);
    assert_eq!(night_day(BEDTIME + 3 * HOUR_MS, 0, false), evening);
    assert_eq!(night_day(BEDTIME + 3 * HOUR_MS, 0, true), evening + 1);
    // 23:00 UTC is the next morning in Tokyo.
    assert_eq!(night_day(BEDTIME, 9 * 60, true), evening + 1);
}

#[test]
fn pays_sleep_debt_back_with_naps_and_skips_missing_days() {
    let night = |day, hours: u32| NightTotal {
        day,
        asleep_seconds: hours * 3600,
    };

    let debt = calculate_debt(&[night(1, 6), night(1, 1), night(4, 7)], GOAL);
    assert_eq!((debt.debt_seconds, debt.days), (2 * 3600, 2));

    assert_eq!(calculate_debt(&[night(1, 10)], GOAL).debt_seconds, 0);
}

#[test]
fn lists_every_part_with_its_target() {
    let analysis = analyze_night(&build_normal_night(), &Correction::default());
    let score = score_night(&analysis, &NO_HISTORY, GOAL, false);

    let regularity = score
        .parts
        .iter()
        .find(|part| part.kind == ScorePartKind::Regularity)
        .expect("part is listed without data");
    assert_eq!(regularity.points, None);
    assert_eq!(score.parts.iter().map(|part| part.weight).sum::<u8>(), 100);
}
