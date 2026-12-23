mod support;

use morpheus_domain::{
    AwakeEdit, Basis, Correction, Epoch, Interval, Movement, NightEvent, NightEventKind,
    NightSource, Recording, Stage, analyze_night, summarize_heart,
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
}

#[test]
fn does_not_amplify_noise_in_a_night_without_movement() {
    let analysis = analyze(&build_night(&[(300, Some((7, STILL * 1.5)))]));

    assert_eq!(analysis.statistics.awake_seconds, 0);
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
