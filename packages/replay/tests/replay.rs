use std::fmt::Write;

use morpheus_domain::{
    Basis, Correction, Movement, NightEvent, NightEventKind, Stage, StagedEpoch, analyze_night,
    night_day,
};
use morpheus_replay::{ReplayError, compare_stages, read_reference, replay_night};

const MINUTE: i64 = 60;
const SAMPLES_PER_SECOND: i64 = 4;
const IDLE_MOVEMENT: f32 = 0.015625;
const CLOCK_CHANGE_NOTE: &str = "# wall clock moved back an hour at elapsed 3600000 ms\n";

/// Four samples a second. The phone shakes during the first three seconds of every tenth minute.
fn write_motion(file: &mut String, minutes: std::ops::Range<i64>) {
    for sample in
        minutes.start * MINUTE * SAMPLES_PER_SECOND..minutes.end * MINUTE * SAMPLES_PER_SECOND
    {
        let turning = sample / SAMPLES_PER_SECOND % (10 * MINUTE) < 3;
        let shake = if turning { 0.5 } else { IDLE_MOVEMENT };
        let x = if sample % 2 == 0 { shake } else { -shake };
        writeln!(file, "motion,{},{x},0.0,9.81", sample * 250).expect("a string takes any text");
    }
}

fn staged(stage: Stage) -> StagedEpoch {
    StagedEpoch {
        stage,
        basis: Basis::Movement,
        confidence: 50,
        activity: None,
    }
}

#[test]
fn replays_exact_epochs_across_midnight_and_a_movement_gap() {
    let mut file = String::from("# phone=Test, started 2026-12-01 23:00\nlight,0,12.5\n");
    write_motion(&mut file, 0..60);
    file.push_str(CLOCK_CHANGE_NOTE);
    file.push_str("light,3600000,0\n");
    write_motion(&mut file, 60..120);
    write_motion(&mut file, 150..240);
    file.push_str("event,14390000,unlocked\nend,14400000\n");

    let recording = replay_night(file.as_bytes()).expect("the file is valid");
    let analysis = analyze_night(&recording, &Correction::default());

    assert_eq!(recording.epochs.len(), 480);
    for (index, epoch) in recording.epochs.iter().enumerate() {
        let movement = if (240..300).contains(&index) {
            None
        } else if index % 20 == 0 {
            Some(Movement {
                mean: (3.0 * 0.5 + 27.0 * IDLE_MOVEMENT) / 30.0,
                peak: 0.5,
            })
        } else {
            Some(Movement {
                mean: IDLE_MOVEMENT,
                peak: IDLE_MOVEMENT,
            })
        };
        assert_eq!(epoch.movement, movement, "movement in epoch {index}");
        assert_eq!(epoch.lux, Some(if index < 120 { 12.5 } else { 0.0 }));
    }
    assert_eq!(
        recording.events,
        [NightEvent {
            at_ms: 14_390_000,
            kind: NightEventKind::Unlocked,
        }]
    );
    assert_eq!(analysis.statistics.in_bed_seconds, 4 * 3600);
    assert_eq!(analysis.statistics.unknown_seconds, 30 * 60);

    let without_note = file.replace(CLOCK_CHANGE_NOTE, "");
    assert_eq!(
        replay_night(without_note.as_bytes()).expect("the file is valid without the note"),
        recording
    );

    // The night started at 23:00 and belongs to that evening, whatever the clock did later.
    let started_at_ms = 1_796_166_000_000;
    assert_eq!(night_day(started_at_ms, 0, false), 20_788);
}

#[test]
fn names_the_line_that_is_wrong() {
    let error = replay_night("motion,0,1,2,3\nmotion,x\n".as_bytes()).expect_err("not a number");

    assert!(matches!(error, ReplayError::Line { line: 2, .. }));
}

#[test]
fn compares_stages_with_a_reference() {
    let estimate = [
        Stage::Awake,
        Stage::Light,
        Stage::Deep,
        Stage::Light,
        Stage::Unknown,
    ]
    .map(staged);
    let reference =
        read_reference("0,30,awake\n30,60,light\n60,120,deep\n120,150,rem\n".as_bytes())
            .expect("the reference is valid");

    let agreement = compare_stages(&estimate, &reference);

    assert_eq!(agreement.compared_epochs, 4);
    assert_eq!(agreement.accuracy, Some(75.0));
    // Chance is (1 * 1 + 2 * 1 + 1 * 2) / 16.
    let kappa = agreement.kappa.expect("both sides vary");
    assert!((kappa - (0.75 - 0.3125) / 0.6875).abs() < 1e-9);
    let deep = &agreement.stages[2];
    assert_eq!(
        (deep.sensitivity, deep.precision),
        (Some(50.0), Some(100.0))
    );
}
