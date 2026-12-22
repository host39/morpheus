use morpheus_domain::{Interval, find_quiet_period};

/// Phone use given in minutes.
fn uses(minutes: &[(i64, i64)]) -> Vec<Interval> {
    minutes
        .iter()
        .map(|(start, end)| Interval {
            start_ms: start * 60_000,
            end_ms: end * 60_000,
        })
        .collect()
}

#[test]
fn finds_the_night_between_evening_and_morning() {
    let day = uses(&[(0, 30), (95, 120), (560, 570), (700, 760)]);

    let quiet = find_quiet_period(&day).unwrap();

    assert_eq!(quiet.period, uses(&[(120, 560)])[0]);
    assert!(quiet.uses.is_empty());
}

#[test]
fn joins_the_night_around_a_look_at_the_clock() {
    let brief = uses(&[(0, 60), (300, 302), (540, 600)]);
    let quiet = find_quiet_period(&brief).unwrap();
    assert_eq!(quiet.period, uses(&[(60, 540)])[0]);
    assert_eq!(quiet.uses, uses(&[(300, 302)]));

    // Half an hour with the phone splits it.
    let awake = uses(&[(0, 60), (300, 330), (540, 600)]);
    assert_eq!(
        find_quiet_period(&awake).unwrap().period,
        uses(&[(60, 300)])[0]
    );
}

#[test]
fn finds_sleep_during_the_day_after_a_night_shift() {
    let shift = uses(&[(0, 5), (90, 100), (180, 190), (480, 500), (920, 940)]);

    assert_eq!(
        find_quiet_period(&shift).unwrap().period,
        uses(&[(500, 920)])[0]
    );
}

#[test]
fn suggests_nothing_without_a_plausible_period() {
    // A nap, a phone left elsewhere for a day, and too little to go by.
    assert_eq!(find_quiet_period(&uses(&[(0, 10), (100, 110)])), None);
    assert_eq!(find_quiet_period(&uses(&[(0, 10), (1_200, 1_210)])), None);
    assert_eq!(find_quiet_period(&uses(&[(500, 510)])), None);
    assert_eq!(find_quiet_period(&[]), None);
}
