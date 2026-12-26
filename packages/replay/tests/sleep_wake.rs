use std::fmt::Write;

use morpheus_domain::{Basis, Correction, Stage, StagedEpoch, analyze_night};
use morpheus_replay::{SleepWakeAgreement, compare_stages, read_reference, replay_night};

#[test]
fn compares_annotated_sleep_and_wake_intervals_without_counting_gaps() {
    let estimate = [
        Stage::Awake,
        Stage::Light,
        Stage::Deep,
        Stage::Awake,
        Stage::Light,
        Stage::Unknown,
        Stage::Rem,
    ]
    .map(|stage| StagedEpoch {
        stage,
        basis: Basis::Movement,
        confidence: 50,
        activity: None,
    });
    let reference = read_reference("0,60,awake\n60,120,asleep\n150,180,asleep\n".as_bytes())
        .expect("the reference is valid");

    let agreement = compare_stages(&estimate, &reference);
    assert_eq!(agreement.compared_epochs, 2);
    assert_eq!(
        agreement.sleep_wake,
        SleepWakeAgreement {
            compared_seconds: 120,
            reference_sleep_seconds: 60,
            estimated_sleep_seconds: 60,
            sleep_sensitivity: Some(50.0),
            wake_specificity: Some(50.0),
        }
    );
    assert_eq!(
        compare_stages(&estimate, &[]).sleep_wake,
        SleepWakeAgreement {
            compared_seconds: 0,
            reference_sleep_seconds: 0,
            estimated_sleep_seconds: 0,
            sleep_sensitivity: None,
            wake_specificity: None,
        }
    );
}

#[test]
fn compares_replayed_sleep_with_a_synthetic_annotation() {
    let mut sensor_file = String::from("event,0,unlocked\n");
    // Each observed second has five motion samples. No samples arrive in minute eight.
    for second in (0..8 * 60).chain(9 * 60..20 * 60) {
        for sample in 0..5 {
            writeln!(
                sensor_file,
                "motion,{},0,0,9.81",
                second * 1000 + sample * 200
            )
            .expect("writing to a string succeeds");
        }
    }
    sensor_file.push_str("end,1200000\n");
    let recording = replay_night(sensor_file.as_bytes()).expect("the sensor file is valid");
    let analysis = analyze_night(&recording, &Correction::default());
    let reference = read_reference("0,120,awake\n120,1200,asleep\n".as_bytes())
        .expect("the reference is valid");

    let agreement = compare_stages(&analysis.epochs, &reference).sleep_wake;
    assert_eq!(agreement.compared_seconds, 19 * 60);
    assert_eq!(agreement.reference_sleep_seconds, 17 * 60);
    // The gap breaks the ten minutes of continuous readings needed to establish sleep onset.
    assert_eq!(agreement.estimated_sleep_seconds, 11 * 60);
    assert_eq!(agreement.sleep_sensitivity, Some(1100.0 / 17.0));
    assert_eq!(agreement.wake_specificity, Some(100.0));
}
