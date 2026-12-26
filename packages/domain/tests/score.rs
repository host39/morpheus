mod support;

use morpheus_domain::{
    Correction, HeardSound, NightAnalysis, NoiseLevel, Recording, Regularity, Score, ScorePart,
    ScorePartKind, ScoreStatus, SleepPeriod, SoundKind, SoundReport, analyze_night,
    calculate_regularity, night_day, report_night, score_night,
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

const NO_SOUND: SoundReport = SoundReport {
    levels: Vec::new(),
    events: Vec::new(),
    listened_seconds: 0,
    snoring_seconds: 0,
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
    score_night(analysis, regularity, &NO_SOUND, GOAL, false)
        .parts
        .iter()
        .map(|part| part.points)
        .collect()
}

#[test]
fn scores_a_normal_night_without_history() {
    let analysis = analyze(&build_normal_night());

    let score = score_night(&analysis, &NO_HISTORY, &NO_SOUND, GOAL, false);

    assert_eq!(
        points(&analysis, &NO_HISTORY),
        [Some(82), Some(98), Some(100), None, Some(100), None]
    );
    assert_eq!(score.status, ScoreStatus::Scored);
    assert_eq!(score.total, Some(92));
}

#[test]
fn scores_a_short_night_lower() {
    let analysis = analyze(&build_night(&[(300, Some((6, TURNING)))]));

    let score = score_night(&analysis, &NO_HISTORY, &NO_SOUND, GOAL, false);

    assert_eq!(
        points(&analysis, &NO_HISTORY),
        [Some(38), Some(100), Some(100), None, Some(0), None]
    );
    assert_eq!(score.total, Some(60));
}

#[test]
fn withholds_the_score_when_it_would_mislead() {
    let gaps = analyze(&build_night(&[(200, Some((6, TURNING))), (100, None)]));
    assert_eq!(
        score_night(&gaps, &NO_HISTORY, &NO_SOUND, GOAL, false).status,
        ScoreStatus::TooManyGaps
    );

    let nap = analyze(&build_night(&[(40, Some((6, TURNING)))]));
    let score = score_night(&nap, &NO_HISTORY, &NO_SOUND, GOAL, true);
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
    let score = score_night(&analysis, &regular, &NO_SOUND, GOAL, false);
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
fn lists_every_part_with_its_target() {
    let analysis = analyze_night(&build_normal_night(), &Correction::default());
    let score = score_night(&analysis, &NO_HISTORY, &NO_SOUND, GOAL, false);

    let regularity = score
        .parts
        .iter()
        .find(|part| part.kind == ScorePartKind::Regularity)
        .expect("part is listed without data");
    assert_eq!(regularity.points, None);
    assert_eq!(score.parts.iter().map(|part| part.weight).sum::<u8>(), 105);
}

fn recorded_sleep(heard_epochs: usize) -> Recording {
    let mut recording = build_night(&[(300, Some((6, TURNING)))]);
    for epoch in recording.epochs.iter_mut().take(heard_epochs) {
        epoch.noise = Some(NoiseLevel {
            mean: -61.0,
            peak: -50.0,
        });
    }
    recording
}

fn snoring(score: &Score) -> ScorePart {
    *score
        .parts
        .iter()
        .find(|part| part.kind == ScorePartKind::Snoring)
        .expect("snoring part")
}

#[test]
fn distinguishes_too_little_listening_from_quiet_sleep() {
    // Five hours of sleep contain 600 epochs. The first 420 cover exactly 70%.
    let score = |epochs| {
        report_night(
            &recorded_sleep(epochs),
            &Correction::default(),
            false,
            &[],
            0,
            GOAL,
        )
        .score
    };
    for epochs in [0, 419] {
        let missing = score(epochs);
        assert_eq!(snoring(&missing).value, None);
        assert_eq!(snoring(&missing).points, None);
        assert_eq!(missing.total, Some(60));
    }
    let quiet = score(420);
    assert_eq!(quiet.version, 2);
    assert_eq!(
        snoring(&quiet),
        ScorePart {
            kind: ScorePartKind::Snoring,
            weight: 5,
            value: Some(0.0),
            target: 0.0,
            points: Some(100),
        }
    );
    assert_eq!(quiet.total, Some(63));
}

#[test]
fn scores_grouped_snoring_only_during_monitored_corrected_sleep() {
    let mut recording = recorded_sleep(600);
    // One event in the first two hours. Leave out the first hour of microphone readings.
    recording.sounds = (0..2 * HOUR_MS)
        .step_by(5_000)
        .map(|at_ms| HeardSound {
            at_ms,
            kind: SoundKind::Snoring,
            confidence: 83,
        })
        .collect();
    recording.sounds.push(HeardSound {
        at_ms: 3 * HOUR_MS,
        kind: SoundKind::Coughing,
        confidence: 89,
    });
    recording.sounds.push(HeardSound {
        at_ms: 4 * HOUR_MS,
        kind: SoundKind::Snoring,
        confidence: 90,
    });
    for epoch in &mut recording.epochs[..120] {
        epoch.noise = None;
    }
    let before = report_night(&recording, &Correction::default(), false, &[], 0, GOAL);
    // Just under one hour of snoring in the four hours of sleep with readings.
    assert_eq!(snoring(&before.score).points, Some(75));
    assert_eq!(before.score.total, Some(61));
    let correction = Correction {
        into_bed_ms: Some(HOUR_MS),
        fell_asleep_ms: Some(2 * HOUR_MS),
        ..Correction::default()
    };
    let after = report_night(&recording, &correction, false, &[], 0, GOAL);
    assert_eq!(after.sounds, before.sounds);
    assert_eq!(snoring(&after.score).value, Some(0.0));
    assert_eq!(snoring(&after.score).points, Some(100));
}
