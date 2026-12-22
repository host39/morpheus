mod support;

use morpheus_domain::{Recording, Stage, sleeps_lightly};
use support::{RESTLESS, STILL, TURNING, analyze, build_night, build_normal_night};

const MINUTE_MS: i64 = 60_000;

fn end_ms(recording: &Recording) -> i64 {
    recording.epochs.len() as i64 * MINUTE_MS / 2
}

#[test]
fn wakes_after_a_movement_in_light_sleep() {
    let turning = build_night(&[
        (20, Some((1, RESTLESS))),
        (240, Some((6, TURNING))),
        (1, Some((1, TURNING))),
    ]);

    assert!(sleeps_lightly(&turning, end_ms(&turning) + MINUTE_MS));
}

#[test]
fn waits_while_the_person_lies_still() {
    let still = build_night(&[
        (20, Some((1, RESTLESS))),
        (240, Some((6, TURNING))),
        (30, Some((200, STILL))),
    ]);

    assert_eq!(analyze(&still).epochs.last().unwrap().stage, Stage::Deep);
    assert!(!sleeps_lightly(&still, end_ms(&still)));
}

#[test]
fn does_not_guess_without_fresh_readings() {
    let night = build_normal_night();
    assert!(!sleeps_lightly(&night, end_ms(&night) + 4 * MINUTE_MS));

    let gap = build_night(&[(240, Some((6, TURNING))), (10, None)]);
    assert!(!sleeps_lightly(&gap, end_ms(&gap)));
    assert!(!sleeps_lightly(&build_night(&[]), 0));
}

#[test]
fn does_not_wake_someone_who_never_slept() {
    let restless = build_night(&[(60, Some((1, RESTLESS)))]);

    assert!(!sleeps_lightly(&restless, end_ms(&restless)));
}
