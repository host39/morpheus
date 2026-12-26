use morpheus_domain::{Epoch, NightEvent, NightEventKind, Place, Recorder};

const GRAVITY: f32 = 9.81;

/// Ten samples a second lying still, or shaking by `amplitude` on one axis.
fn add_seconds(recorder: &mut Recorder, seconds: std::ops::Range<i64>, amplitude: f32) {
    for sample in seconds.start * 10..seconds.end * 10 {
        let shake = if sample % 2 == 0 {
            amplitude
        } else {
            -amplitude
        };
        recorder.add_motion(sample * 100, [shake, 0.0, GRAVITY]);
    }
}

fn movement(epoch: &Epoch) -> (f32, f32) {
    let movement = epoch.movement.expect("epoch has movement");
    (movement.mean, movement.peak)
}

fn assert_near(actual: f32, expected: f32) {
    assert!(
        (actual - expected).abs() < 1e-3,
        "{actual} is not {expected}"
    );
}

#[test]
fn removes_gravity_and_keeps_the_peak() {
    let mut recorder = Recorder::new(Place::Bed, 0);
    add_seconds(&mut recorder, 0..30, 0.0);
    add_seconds(&mut recorder, 30..45, 0.0);
    add_seconds(&mut recorder, 45..60, 0.2);

    let epochs = recorder.finish(60_000).epochs;

    assert_eq!(epochs.len(), 2);
    assert_near(movement(&epochs[0]).0, 0.0);
    assert_near(movement(&epochs[1]).0, 0.1);
    assert_near(movement(&epochs[1]).1, 0.2);
}

#[test]
fn reports_missing_samples_as_unknown() {
    let mut recorder = Recorder::new(Place::Bed, 0);
    add_seconds(&mut recorder, 0..30, 0.1);
    add_seconds(&mut recorder, 50..60, 0.1);

    let epochs = recorder.finish(90_000).epochs;

    assert!(epochs[0].movement.is_some());
    assert_eq!(epochs[1].movement, None);
    assert_eq!(epochs[2].movement, None);
}

#[test]
fn accepts_a_late_batch_until_the_epoch_is_finished() {
    let mut recorder = Recorder::new(Place::Bed, 0);
    add_seconds(&mut recorder, 30..60, 0.1);
    add_seconds(&mut recorder, 0..30, 0.1);
    assert_eq!(recorder.finish(59_999).epochs.len(), 1);

    add_seconds(&mut recorder, 0..30, 5.0);
    let epochs = recorder.finish(60_000).epochs;

    assert_eq!(epochs.len(), 1);
    assert_near(movement(&epochs[0]).0, 0.1);
}

#[test]
fn fills_an_interruption_with_unknown_epochs() {
    let mut recorder = Recorder::new(Place::Bed, 2);
    add_seconds(&mut recorder, 150..180, 0.1);

    let epochs = recorder.finish(180_000).epochs;

    assert_eq!(epochs.len(), 4);
    assert!(epochs[..3].iter().all(|epoch| epoch.movement.is_none()));
    assert!(epochs[3].movement.is_some());
}

#[test]
fn keeps_an_unchanged_light_reading_in_force() {
    let mut recorder = Recorder::new(Place::Bed, 0);
    recorder.add_light(0, Some(10.0));
    recorder.add_light(75_000, Some(0.0));

    let first = recorder.finish(30_000).epochs;
    let rest = recorder.finish(120_000).epochs;

    assert_eq!(first[0].lux, Some(10.0));
    let lux: Vec<Option<f32>> = rest.iter().map(|epoch| epoch.lux).collect();
    assert_eq!(lux, [Some(10.0), Some(5.0), Some(0.0)]);
}

#[test]
fn never_reports_a_covered_or_face_down_sensor_as_dark() {
    let mut covered = Recorder::new(Place::Bed, 0);
    covered.add_light(0, Some(8.0));
    covered.add_light(10_000, None);
    let epochs = covered.finish(60_000).epochs;
    assert_eq!(epochs[0].lux, Some(8.0));
    assert_eq!(epochs[1].lux, None);

    let mut face_down = Recorder::new(Place::Bed, 0);
    face_down.add_light(0, Some(0.0));
    for sample in 0..300 {
        face_down.add_motion(sample * 100, [0.0, 0.0, -GRAVITY]);
    }
    assert_eq!(face_down.finish(30_000).epochs[0].lux, None);
}

#[test]
fn sparse_motion_can_show_a_face_down_phone() {
    let mut recorder = Recorder::new(Place::Bed, 0);
    recorder.add_light(0, Some(0.0));
    for sample in 0..100 {
        recorder.add_motion(sample * 100, [0.0, 0.0, -GRAVITY]);
    }
    add_seconds(&mut recorder, 30..40, 0.0);

    let epochs = recorder.finish(60_000).epochs;
    assert_eq!(epochs[0].movement, None);
    assert_eq!(epochs[0].lux, None);
    assert_eq!(epochs[1].movement, None);
    assert_eq!(epochs[1].lux, Some(0.0));
}

#[test]
fn reports_a_pick_up_and_passes_events_on_in_order() {
    let mut recorder = Recorder::new(Place::Bed, 0);
    recorder.add_event(NightEvent {
        at_ms: 25_000,
        kind: NightEventKind::ScreenOn,
    });
    add_seconds(&mut recorder, 0..20, 0.0);
    add_seconds(&mut recorder, 20..30, 6.0);

    let events = recorder.finish(30_000).events;

    let kinds: Vec<(i64, NightEventKind)> = events
        .iter()
        .map(|event| (event.at_ms, event.kind))
        .collect();
    assert_eq!(
        kinds,
        [
            (20_000, NightEventKind::PickedUp),
            (25_000, NightEventKind::ScreenOn)
        ]
    );
}

#[test]
fn a_watch_measures_the_wrist_only_while_it_is_worn() {
    let mut recorder = Recorder::new(Place::Wrist, 0);
    add_seconds(&mut recorder, 0..120, 5.0);
    for second in 0..120 {
        recorder.add_heart_rate(second * 1000, if second < 30 { 60.0 } else { 58.0 });
    }
    recorder.add_heart_rate(5_500, 0.0);
    recorder.add_event(NightEvent {
        at_ms: 60_000,
        kind: NightEventKind::WatchRemoved,
    });
    recorder.add_event(NightEvent {
        at_ms: 90_000,
        kind: NightEventKind::WatchWorn,
    });

    let first = recorder.finish(30_000);
    let rest = recorder.finish(120_000);

    assert_eq!(first.epochs[0].movement, None, "the phone measured nothing");
    assert_near(first.epochs[0].wrist.expect("worn").mean, 5.0);
    let rates: Vec<Option<f32>> = rest.epochs.iter().map(|epoch| epoch.heart_rate).collect();
    assert_eq!(first.epochs[0].heart_rate, Some(60.0));
    assert_eq!(rates, [Some(58.0), None, Some(58.0)]);
    assert_eq!(rest.epochs[1].wrist, None);
    assert!(
        [first.events, rest.events]
            .concat()
            .iter()
            .all(|event| event.kind != NightEventKind::PickedUp),
        "an arm moves more than a phone"
    );
}
