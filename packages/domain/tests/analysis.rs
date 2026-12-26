mod support;

use morpheus_domain::{
    AwakeEdit, Basis, Correction, Epoch, Interval, Movement, NightEvent, NightEventKind,
    NightSource, Recording, SleepPeriod, Stage, analyze_night, calculate_regularity,
    summarize_heart,
};
use support::{RESTLESS, STILL, TURNING, analyze, build_night, build_normal_night};

const MINUTE_MS: i64 = 60_000;

#[test]
fn estimates_a_normal_night() {
    let statistics = analyze(&build_normal_night()).statistics;

    assert_eq!(statistics.in_bed_seconds, 8 * 3600);
    assert_eq!(statistics.asleep_seconds, 25_740);
    assert_eq!(statistics.awake_seconds, 3_060);
    assert_eq!(statistics.unknown_seconds, 0);
    assert_eq!(statistics.latency_seconds, Some(26 * 60));
    assert_eq!(statistics.efficiency, Some(89.375));
    assert_eq!(statistics.deep_seconds, 7_500);
    assert_eq!(statistics.rem_seconds, 2_100);
    assert_eq!(
        statistics.awakenings,
        [Interval {
            start_ms: 280 * MINUTE_MS,
            end_ms: 295 * MINUTE_MS,
        }]
    );
    let shares = [
        statistics.light_share,
        statistics.deep_share,
        statistics.rem_share,
    ];
    let total: f64 = shares.into_iter().flatten().sum();
    assert!((total - 100.0).abs() < 1e-9);
}

#[test]
fn never_counts_a_gap_as_sleep() {
    let analysis = analyze(&build_night(&[
        (120, Some((6, TURNING))),
        (30, None),
        (120, Some((6, TURNING))),
    ]));

    assert_eq!(analysis.statistics.unknown_seconds, 30 * 60);
    assert_eq!(analysis.statistics.asleep_seconds, 240 * 60);
    assert!(
        analysis.epochs[240..300]
            .iter()
            .all(|epoch| epoch.stage == Stage::Unknown && epoch.activity.is_none())
    );
    assert!(analysis.statistics.awakenings.is_empty());
}

#[test]
fn measures_awake_time_across_the_whole_session() {
    // The short stretch before the gap is awake. Fourteen still minutes follow it.
    let night = build_night(&[(2, Some((1, STILL))), (4, None), (14, Some((1, STILL)))]);
    let statistics = analyze(&night).statistics;

    assert_eq!(statistics.in_bed_seconds, 20 * 60);
    assert_eq!(statistics.awake_seconds, 2 * 60);
    assert_eq!(statistics.unknown_seconds, 4 * 60);
    assert_eq!(statistics.asleep_seconds, 14 * 60);
    assert_eq!(statistics.awake_share, Some(10.0));
    assert_eq!(statistics.efficiency, Some(87.5));
    assert_eq!(statistics.deep_share, Some(100.0));
}

#[test]
fn finds_no_sleep_in_a_restless_or_empty_recording() {
    let restless = analyze(&build_night(&[
        (60, Some((1, RESTLESS))),
        (5, Some((9, STILL))),
    ]));
    assert_eq!(restless.statistics.asleep_seconds, 0);
    assert_eq!(restless.statistics.fell_asleep_ms, None);

    let empty = analyze(&build_night(&[]));
    assert_eq!(empty.statistics.in_bed_seconds, 0);
    assert_eq!(empty.statistics.efficiency, None);
    assert_eq!(empty.statistics.awake_share, None);

    let missing = analyze(&build_night(&[(15, None)]));
    assert_eq!(missing.statistics.awake_share, None);
}

#[test]
fn does_not_amplify_noise_in_a_night_without_movement() {
    let analysis = analyze(&build_night(&[(300, Some((7, STILL * 1.5)))]));

    assert_eq!(analysis.statistics.awake_seconds, 0);
    assert_eq!(analysis.statistics.awake_share, Some(0.0));
    assert!(
        analysis
            .epochs
            .iter()
            .all(|epoch| epoch.activity.is_some_and(|level| level < 0.2))
    );
}

#[test]
fn treats_phone_use_as_awake_and_a_notification_as_nothing() {
    let mut recording = build_night(&[(240, Some((11, TURNING)))]);
    let quiet_minute = 113;
    let event = |kind| NightEvent {
        at_ms: quiet_minute * MINUTE_MS,
        kind,
    };

    recording.events = vec![event(NightEventKind::ScreenOn)];
    let notified = analyze(&recording);
    assert!(notified.statistics.awakenings.is_empty());

    recording.events.push(event(NightEventKind::Unlocked));
    let used = analyze(&recording);
    assert_eq!(
        used.statistics.awakenings,
        [Interval {
            start_ms: quiet_minute * MINUTE_MS,
            end_ms: (quiet_minute + 2) * MINUTE_MS,
        }]
    );
    let epoch = used.epochs[quiet_minute as usize * 2];
    assert_eq!((epoch.basis, epoch.confidence), (Basis::Event, 90));
}

#[test]
fn applies_corrections_without_touching_the_recording() {
    let recording = build_normal_night();
    let correction = Correction {
        into_bed_ms: Some(-10 * MINUTE_MS),
        fell_asleep_ms: Some(20 * MINUTE_MS),
        woke_up_ms: Some(460 * MINUTE_MS),
        out_of_bed_ms: Some(470 * MINUTE_MS),
        awake_edits: vec![
            AwakeEdit {
                interval: Interval {
                    start_ms: 280 * MINUTE_MS,
                    end_ms: 295 * MINUTE_MS,
                },
                awake: false,
            },
            AwakeEdit {
                interval: Interval {
                    start_ms: 100 * MINUTE_MS,
                    end_ms: 105 * MINUTE_MS,
                },
                awake: true,
            },
        ],
    };

    let analysis = analyze_night(&recording, &correction);

    let statistics = &analysis.statistics;
    assert_eq!(analysis.start_ms, -10 * MINUTE_MS);
    assert_eq!(statistics.in_bed_seconds, 480 * 60);
    assert_eq!(statistics.fell_asleep_ms, Some(20 * MINUTE_MS));
    assert_eq!(statistics.woke_up_ms, Some(460 * MINUTE_MS));
    assert_eq!(statistics.latency_seconds, Some(30 * 60));
    assert_eq!(statistics.asleep_seconds, 435 * 60);
    assert_eq!(statistics.unknown_seconds, 0);
    assert_eq!(
        statistics.awakenings,
        [Interval {
            start_ms: 100 * MINUTE_MS,
            end_ms: 105 * MINUTE_MS,
        }]
    );
    let corrected = analysis.epochs[(10 + 285) * 2];
    assert_eq!(
        (corrected.stage, corrected.basis),
        (Stage::Asleep, Basis::Correction)
    );
}

#[test]
fn keeps_a_gap_unknown_after_a_correction_elsewhere() {
    let recording = build_night(&[
        (120, Some((6, TURNING))),
        (30, None),
        (120, Some((6, TURNING))),
    ]);
    let correction = Correction {
        fell_asleep_ms: Some(10 * MINUTE_MS),
        ..Correction::default()
    };

    let analysis = analyze_night(&recording, &correction);

    assert_eq!(analysis.statistics.unknown_seconds, 30 * 60);
}

#[test]
fn builds_a_night_entered_by_hand() {
    let recording = Recording {
        source: NightSource::Manual,
        epochs: Vec::<Epoch>::new(),
        events: Vec::new(),
        sounds: Vec::new(),
    };
    let correction = Correction {
        into_bed_ms: Some(0),
        fell_asleep_ms: Some(20 * MINUTE_MS),
        woke_up_ms: Some(450 * MINUTE_MS),
        out_of_bed_ms: Some(470 * MINUTE_MS),
        awake_edits: Vec::new(),
    };

    let statistics = analyze_night(&recording, &correction).statistics;

    assert_eq!(statistics.in_bed_seconds, 470 * 60);
    assert_eq!(statistics.asleep_seconds, 430 * 60);
    assert_eq!(statistics.latency_seconds, Some(20 * 60));
    assert_eq!(statistics.deep_share, None);
}

#[test]
fn the_wrist_counts_before_the_phone_which_fills_its_gaps() {
    let phone = build_normal_night();
    let mut both = phone.clone();
    for (position, epoch) in both.epochs.iter_mut().enumerate() {
        // The watch came off for the second half, and another person moved the bed before that.
        epoch.wrist = (position < 480).then_some(Movement {
            mean: 0.02,
            peak: 0.05,
        });
    }
    let analysis = analyze(&both);
    assert!(
        analysis.epochs[..480]
            .iter()
            .all(|epoch| epoch.activity == Some(0.0))
    );
    let alone = analyze(&phone);
    assert_eq!(
        analysis.epochs[480..]
            .iter()
            .map(|epoch| epoch.activity)
            .collect::<Vec<_>>(),
        alone.epochs[480..]
            .iter()
            .map(|epoch| epoch.activity)
            .collect::<Vec<_>>()
    );
}

#[test]
fn heart_rate_is_summarized_over_the_sleep() {
    let mut night = build_normal_night();
    for (position, epoch) in night.epochs.iter_mut().enumerate() {
        epoch.heart_rate = match position {
            0..40 => Some(80.0),
            300 => Some(30.0),
            400..420 => Some(50.0),
            500..520 => None,
            _ => Some(60.0),
        };
    }
    let analysis = analyze(&night);
    let rates: Vec<Option<f32>> = night.epochs.iter().map(|epoch| epoch.heart_rate).collect();
    let heart = summarize_heart(&analysis, &rates);
    assert_eq!(heart.lowest, Some(50.0), "one bad reading does not count");
    assert!(
        heart
            .average
            .is_some_and(|rate| (59.0..60.5).contains(&rate))
    );
    assert_eq!(heart.measured_seconds, (960 - 20) * 30);
    assert_eq!(summarize_heart(&analysis, &[None; 960]).average, None);
}

#[test]
fn keeps_either_missing_half_minute_unknown_until_watch_data_arrives() {
    for missing in [60, 61] {
        let mut night = build_night(&[(60, Some((6, STILL)))]);
        let reading = night.epochs[missing].movement.take();
        let before = analyze(&night);
        let gap = before.epochs[missing];
        assert_eq!(
            (gap.stage, gap.basis, gap.confidence),
            (Stage::Unknown, Basis::Nothing, 0)
        );
        assert_eq!(gap.activity, None);
        assert_eq!(before.statistics.unknown_seconds, 30);
        assert_eq!(before.statistics.asleep_seconds, 3570);
        assert_eq!(before.statistics.efficiency, Some(100.0));

        night.epochs[missing].wrist = reading;
        let after = analyze(&night);
        assert!(after.epochs[missing].stage.is_asleep());
        assert_eq!(after.statistics.unknown_seconds, 0);
        assert_eq!(after.statistics.asleep_seconds, 3600);
    }
}

#[test]
fn an_unlock_does_not_fill_a_missing_half_minute() {
    let mut night = build_night(&[(60, Some((6, STILL)))]);
    night.epochs[61].movement = None;
    night.events.push(NightEvent {
        at_ms: 30 * MINUTE_MS,
        kind: NightEventKind::Unlocked,
    });
    let analysis = analyze(&night);
    assert_eq!(analysis.epochs[60].basis, Basis::Event);
    assert_eq!(analysis.epochs[61].stage, Stage::Unknown);
    assert_eq!(analysis.statistics.awake_seconds, 90);
    assert_eq!(analysis.statistics.unknown_seconds, 30);
    assert_eq!(analysis.statistics.asleep_seconds, 3480);
    assert_eq!(
        analysis.statistics.awakenings,
        [Interval {
            start_ms: 31 * MINUTE_MS,
            end_ms: 32 * MINUTE_MS,
        }]
    );
}

#[test]
fn sleep_onset_needs_twenty_consecutive_observed_epochs() {
    let mut night = build_night(&[(20, Some((6, STILL)))]);
    night.epochs[18].movement = None;
    let statistics = analyze(&night).statistics;
    assert_eq!(statistics.fell_asleep_ms, Some(570_000));
    assert_eq!(statistics.asleep_seconds, 630);
    assert_eq!(statistics.awake_seconds, 540);
    assert_eq!(statistics.unknown_seconds, 30);

    night.epochs.truncate(38);
    let interrupted = analyze(&night).statistics;
    assert_eq!(interrupted.fell_asleep_ms, None);
    assert_eq!(interrupted.asleep_seconds, 0);
    assert_eq!(interrupted.unknown_seconds, 30);

    let mut night = build_night(&[(10, Some((6, STILL)))]);
    night.epochs.pop();
    assert_eq!(analyze(&night).statistics.asleep_seconds, 0);
    night.epochs.push(night.epochs[0]);
    assert_eq!(analyze(&night).statistics.asleep_seconds, 600);
}

#[test]
fn regularity_skips_a_minute_with_either_half_missing() {
    let quiet = build_night(&[(60, Some((6, STILL)))]);
    let mut periods: Vec<_> = (0..5)
        .map(|day| SleepPeriod {
            started_at_ms: (day * 24 + 22) * 60 * MINUTE_MS,
            offset_minutes: 0,
            nap: false,
            analysis: analyze(&quiet),
        })
        .collect();
    for missing in [40, 41] {
        let mut interrupted = quiet.clone();
        interrupted.epochs[missing].movement = None;
        interrupted.events.push(NightEvent {
            at_ms: 20 * MINUTE_MS,
            kind: NightEventKind::Unlocked,
        });
        periods[2].analysis = analyze(&interrupted);
        let regularity = calculate_regularity(&periods, 4);
        // Four day pairs. Leave out the incomplete minute in two comparisons.
        // The next minute was fully observed awake and differs in those two pairs.
        let compared = 4 * 1440 - 2;
        let expected = 100.0 - 2.0 * 200.0 / f64::from(compared);
        assert!((regularity.index.expect("four pairs") - expected).abs() < 1e-9);
    }
}
