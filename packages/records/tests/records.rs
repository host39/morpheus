use morpheus_records::{
    Body, Change, Content, Decision, Kind, OpenError, ReadError, Record, decide,
};
use rsauth::vault::{Keys, OsRandom, VaultError};
use serde_json::{Value, json};
use uuid::Uuid;

fn night() -> Value {
    json!({
        "nap": false,
        "source": "recorded",
        "startedAtMs": 1_766_440_800_000_i64,
        "endedAtMs": 1_766_469_600_000_i64,
        "zone": "Europe/Berlin",
        "offsetMinutes": 60,
        "correction": {
            "intoBedMs": null,
            "fellAsleepMs": 600_000,
            "wokeUpMs": null,
            "outOfBedMs": null,
            "awakeEdits": [
                { "interval": { "startMs": 3_600_000, "endMs": 4_200_000 }, "awake": true },
            ],
        },
        "rating": 4,
        "tags": ["late_meal", "caffeine"],
        "note": "Slept with the window open.",
    })
}

fn recording() -> Value {
    json!({
        "movementVersion": 1,
        "soundVersion": 1,
        "readings": {
            "source": "recorded",
            "epochs": [
                { "movement": { "mean": 0.1, "peak": 0.7 }, "wrist": { "mean": 0.2, "peak": 1.4 }, "heartRate": 56.5, "lux": 0.0, "noise": null },
                { "movement": null, "wrist": null, "heartRate": null, "lux": null, "noise": { "mean": -61.3, "peak": -40.0 } },
            ],
            "events": [{ "atMs": 12_000, "kind": "screen_on" }],
            "sounds": [{ "atMs": 31_000, "kind": "snoring", "confidence": 74 }],
        },
    })
}

fn alarm() -> Value {
    json!({
        "minuteOfDay": 390,
        "days": ["monday", "friday"],
        "label": "Work",
        "smartMinutes": 20,
        "snoozeMinutes": 9,
        "snoozeLimit": 2,
        "challengeUse": "dismiss",
        "challenge": "barcode",
        "barcode": "4006381333931",
        "difficulty": "easy",
        "checkAfterMinutes": 5,
        "checkAnswerMinutes": 2,
        "riseSeconds": 60,
        "vibrate": true,
    })
}

fn ring() -> Value {
    json!({
        "alarmId": "6f1c3c52-3d0f-4a57-8e0f-0f8a3e6f2b11",
        "scheduledAtMs": 1_766_469_600_000_i64,
        "startedAtMs": 1_766_469_000_000_i64,
        "endedAtMs": 1_766_469_660_000_i64,
        "snoozes": 1,
        "checks": 0,
        "outcome": "dismissed",
    })
}

fn settings() -> Value {
    json!({
        "goalMinutes": 480,
        "graphs": ["hypnogram", "phases", "actigraph", "heart_rate", "light", "noise"],
        "hiddenGraphs": ["light"],
        "lullaby": {
            "sound": "night_sea",
            "volumePercent": 40,
            "minutes": 30,
            "fadeMinutes": 3,
            "stopsOnSleep": true,
            "playsTonight": false,
        },
        "suggestsNights": false,
        "listens": true,
    })
}

fn read(kind: Kind, body: &Value) -> Result<Body, ReadError> {
    Body::read(kind, &body.to_string())
}

fn with(mut body: Value, pointer: &str, value: Value) -> Value {
    *body.pointer_mut(pointer).expect("field exists") = value;
    body
}

#[test]
fn every_kind_survives_a_round_trip() {
    for (kind, json) in [
        (Kind::Night, night()),
        (Kind::Recording, recording()),
        (Kind::Alarm, alarm()),
        (Kind::Ring, ring()),
        (Kind::Settings, settings()),
    ] {
        let body = read(kind, &json).expect("valid");
        assert_eq!(body.kind(), kind);
        // Compared as text, because a number of 32 bits changes when it is widened.
        let written = serde_json::to_string(&body).expect("written");
        assert_eq!(
            serde_json::from_str::<Value>(&written).expect("json"),
            json,
            "{kind}"
        );
        assert_eq!(Body::read(kind, &written).expect("valid"), body);
    }
}

#[test]
fn an_unknown_field_is_refused_instead_of_lost() {
    let mut newer = night();
    newer["mood"] = json!("rested");
    let error = read(Kind::Night, &newer).expect_err("refused");
    assert!(error.to_string().contains("mood"), "{error}");

    let mut newer = recording();
    newer["readings"]["epochs"][0]["skinTemperature"] = json!(34);
    assert!(read(Kind::Recording, &newer).is_err());
}

#[test]
fn values_that_no_app_writes_are_refused() {
    let cases = [
        (Kind::Night, with(night(), "/rating", json!(6)), "rating"),
        (
            Kind::Night,
            with(night(), "/endedAtMs", json!(1)),
            "endedAtMs",
        ),
        (
            Kind::Night,
            with(night(), "/startedAtMs", json!(i64::MAX)),
            "startedAtMs",
        ),
        (
            Kind::Night,
            with(night(), "/correction/outOfBedMs", json!(i64::MAX)),
            "correction",
        ),
        (
            Kind::Night,
            with(
                night(),
                "/correction/awakeEdits/0/interval/endMs",
                json!(i64::MIN),
            ),
            "correction",
        ),
        (Kind::Night, with(night(), "/note", json!("a\0b")), "note"),
        (
            Kind::Night,
            with(night(), "/tags", json!(["caffeine", "late_meal"])),
            "tags",
        ),
        (
            Kind::Alarm,
            with(alarm(), "/days", json!(["monday", "monday"])),
            "days",
        ),
        (
            Kind::Recording,
            with(recording(), "/readings/source", json!("manual")),
            "readings.source",
        ),
        (
            Kind::Recording,
            with(recording(), "/readings/epochs/0/lux", json!(1e300)),
            "readings.epochs",
        ),
        (
            Kind::Recording,
            with(recording(), "/readings/epochs/0/heartRate", json!(1e300)),
            "readings.epochs",
        ),
        (
            Kind::Recording,
            with(recording(), "/readings/events/0/atMs", json!(-1)),
            "readings",
        ),
        (
            Kind::Alarm,
            with(alarm(), "/minuteOfDay", json!(1440)),
            "minuteOfDay",
        ),
        (
            Kind::Settings,
            with(settings(), "/goalMinutes", json!(0)),
            "goalMinutes",
        ),
        (
            Kind::Settings,
            with(settings(), "/graphs", json!(["light", "light"])),
            "graphs",
        ),
    ];
    for (kind, body, field) in cases {
        match read(kind, &body) {
            Err(ReadError::Invalid(invalid)) => assert_eq!(invalid.field, field),
            other => panic!("{field}: {other:?}"),
        }
    }
}

#[test]
fn a_night_belongs_to_its_evening() {
    // Bed at half past one in the morning of 23 December in Berlin.
    let late = with(night(), "/startedAtMs", json!(1_766_449_800_000_i64));
    let Ok(Body::Night(mut late)) = read(Kind::Night, &late) else {
        panic!("a valid night");
    };
    assert_eq!(late.day().to_string(), "2025-12-22");
    late.nap = true;
    assert_eq!(late.day().to_string(), "2025-12-23");
}

fn change(kind: Kind, base: Option<i64>, body: Option<Value>) -> Change {
    Change {
        kind,
        id: Uuid::nil(),
        base,
        body: body.map(|body| {
            let bytes = serde_json::to_vec(&body).expect("fixture body");
            Content::read(
                kind,
                &json!({
                    "kid": "fixture",
                    "sealed": rsauth::base64url::encode(&bytes),
                })
                .to_string(),
            )
            .expect("fixture envelope")
        }),
    }
}

fn held(kind: Kind, body: Option<Value>) -> Record {
    let Change { kind, id, body, .. } = change(kind, None, body);
    Record {
        kind,
        id,
        revision: 7,
        body,
    }
}

#[test]
fn a_repeated_upload_changes_nothing() {
    let current = held(Kind::Night, Some(night()));
    for base in [None, Some(3), Some(7)] {
        let again = change(Kind::Night, base, Some(night()));
        assert_eq!(decide(&again, Some(&current)), Decision::Keep);
    }
    let deletion = change(Kind::Night, None, None);
    assert_eq!(decide(&deletion, None), Decision::Store);
    assert_eq!(
        decide(&deletion, Some(&held(Kind::Night, None))),
        Decision::Keep
    );
}

#[test]
fn only_a_change_of_the_latest_revision_is_stored() {
    let edited = with(night(), "/rating", json!(2));
    let current = held(Kind::Night, Some(night()));
    for (base, expected) in [
        (Some(7), Decision::Store),
        (Some(6), Decision::Conflict),
        (None, Decision::Conflict),
    ] {
        let edit = change(Kind::Night, base, Some(edited.clone()));
        assert_eq!(decide(&edit, Some(&current)), expected);
        let deletion = change(Kind::Night, base, None);
        assert_eq!(decide(&deletion, Some(&current)), expected);
        assert_eq!(decide(&edit, Some(&held(Kind::Night, None))), expected);
    }
}

#[test]
fn readings_never_change() {
    let current = held(Kind::Recording, Some(recording()));
    let other = with(recording(), "/readings/epochs/0/lux", json!(3.0));
    assert_eq!(
        decide(
            &change(Kind::Recording, Some(7), Some(other)),
            Some(&current)
        ),
        Decision::Conflict
    );
    assert_eq!(
        decide(&change(Kind::Recording, Some(7), None), Some(&current)),
        Decision::Store
    );
}

#[test]
fn an_encrypted_record_opens_only_where_it_belongs() {
    let keys = Keys::generate(&mut OsRandom);
    let body = read(Kind::Night, &night()).expect("valid");
    let id = Uuid::new_v4();
    let sealed = Content::seal(&body, id, &keys, &mut OsRandom).expect("sealed");
    let text = serde_json::to_string(&sealed).expect("written");
    assert!(
        !text.contains("window") && !text.contains("Berlin"),
        "{text}"
    );
    assert_eq!(sealed.kid(), Some(keys.kid().to_string().as_str()));

    let read = Content::read(Kind::Night, &text).expect("valid");
    assert_eq!(read, sealed);
    let held = [Keys::generate(&mut OsRandom), keys];
    assert_eq!(read.open(Kind::Night, id, &held).expect("opens"), body);

    let open = |kind, id, keys: &[Keys]| match sealed.clone().open(kind, id, keys) {
        Err(OpenError::Vault(error)) => error,
        other => panic!("{other:?}"),
    };
    assert_eq!(
        open(Kind::Night, Uuid::new_v4(), &held),
        VaultError::Damaged
    );
    assert_eq!(open(Kind::Recording, id, &held), VaultError::Damaged);
    assert_eq!(open(Kind::Night, id, &held[..1]), VaultError::OtherKey);
}

#[test]
fn an_envelope_holds_nothing_readable() {
    for envelope in [
        json!({ "kid": "abc", "sealed": "a secret dream" }),
        json!({ "kid": "a dream", "sealed": "abc" }),
        json!({ "kid": "abc", "sealed": "" }),
        json!({ "kid": "abc", "sealed": "abc", "note": "a dream" }),
    ] {
        assert!(Content::read(Kind::Night, &envelope.to_string()).is_err());
    }
}

#[test]
fn encrypted_readings_can_be_encrypted_again() {
    let sealed = |keys: &Keys| {
        let body = read(Kind::Recording, &recording()).expect("valid");
        Some(Content::seal(&body, Uuid::nil(), keys, &mut OsRandom).expect("sealed"))
    };
    let (old, new) = (Keys::generate(&mut OsRandom), Keys::generate(&mut OsRandom));
    let mut current = held(Kind::Recording, Some(recording()));
    let mut again = change(Kind::Recording, Some(7), None);
    again.body = sealed(&old);
    assert_eq!(decide(&again, Some(&current)), Decision::Store);
    current.body = again.body.take();
    again.body = sealed(&new);
    assert_eq!(decide(&again, Some(&current)), Decision::Store);
    again.base = Some(6);
    assert_eq!(decide(&again, Some(&current)), Decision::Conflict);
}
