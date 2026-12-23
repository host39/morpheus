//! Records of one account as a phone sends them.

use morpheus_records::{Body, Content};
use rsauth::vault::{Keys, OsRandom};
use serde_json::{Value, json};

pub const NIGHT: &str = "0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a01";
pub const NAP: &str = "0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a02";
pub const ALARM: &str = "0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a03";
pub const RING: &str = "0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a04";
pub const SETTINGS: &str = "00000000-0000-0000-0000-000000000000";

pub fn change(kind: &str, id: &str, base: Option<i64>, body: Value) -> Value {
    json!({ "kind": kind, "id": id, "base": base, "body": body })
}

/// The same change with an encrypted body.
pub fn seal(mut change: Value, keys: &Keys) -> Value {
    let kind = change["kind"].as_str().and_then(|kind| kind.parse().ok());
    let id = change["id"].as_str().and_then(|id| id.parse().ok());
    let (kind, id) = kind.zip(id).expect("a kind and an id");
    let body = Body::read(kind, &change["body"].to_string()).expect("valid");
    let content = Content::seal(&body, id, keys, &mut OsRandom).expect("sealed");
    change["body"] = json!(content);
    change
}

/// Eight hours in Berlin from the evening of 22 December 2025.
pub fn night() -> Value {
    json!({
        "nap": false,
        "source": "recorded",
        "startedAtMs": 1_766_440_800_000_i64,
        "endedAtMs": 1_766_469_600_000_i64,
        "zone": "Europe/Berlin",
        "offsetMinutes": 60,
        "correction": {
            "intoBedMs": null,
            "fellAsleepMs": null,
            "wokeUpMs": null,
            "outOfBedMs": null,
            "awakeEdits": [],
        },
        "rating": null,
        "tags": ["caffeine"],
        "note": "A secret dream",
    })
}

pub fn rated(rating: u8) -> Value {
    let mut night = night();
    night["rating"] = json!(rating);
    night
}

/// A nap typed in by hand on 23 December 2025.
pub fn nap() -> Value {
    let mut nap = night();
    nap["nap"] = json!(true);
    nap["source"] = json!("manual");
    nap["startedAtMs"] = json!(1_766_494_800_000_i64);
    nap["endedAtMs"] = json!(1_766_498_400_000_i64);
    nap["correction"]["intoBedMs"] = json!(0);
    nap["correction"]["outOfBedMs"] = json!(3_600_000);
    nap
}

pub fn recording() -> Value {
    let epochs: Vec<Value> = (0..960)
        .map(|position| {
            let restless = position % 97 == 0;
            json!({
                "movement": {
                    "mean": if restless { 0.31 } else { 0.004 },
                    "peak": if restless { 1.7 } else { 0.01 },
                },
                "wrist": null,
                "heartRate": 56.0,
                "lux": 0.1,
                "noise": null,
            })
        })
        .collect();
    json!({
        "movementVersion": 1,
        "soundVersion": 1,
        "readings": {
            "source": "recorded",
            "epochs": epochs,
            "events": [{ "atMs": 28_700_000, "kind": "picked_up" }],
            "sounds": [{ "atMs": 7_200_000, "kind": "snoring", "confidence": 74 }],
        },
    })
}

pub fn everything() -> Vec<Value> {
    vec![
        change("night", NIGHT, None, night()),
        change("recording", NIGHT, None, recording()),
        change("night", NAP, None, nap()),
        change(
            "alarm",
            ALARM,
            None,
            json!({
                "minuteOfDay": 390,
                "days": ["monday", "friday"],
                "label": "Work",
                "smartMinutes": 20,
                "snoozeMinutes": 9,
                "snoozeLimit": 2,
                "challengeUse": "dismiss",
                "challenge": "memory",
                "barcode": null,
                "difficulty": "easy",
                "checkAfterMinutes": 5,
                "checkAnswerMinutes": 2,
                "riseSeconds": 60,
                "vibrate": true,
            }),
        ),
        change(
            "ring",
            RING,
            None,
            json!({
                "alarmId": ALARM,
                "scheduledAtMs": 1_766_469_600_000_i64,
                "startedAtMs": 1_766_469_000_000_i64,
                "endedAtMs": 1_766_469_660_000_i64,
                "snoozes": 1,
                "checks": 0,
                "outcome": "dismissed",
            }),
        ),
        change(
            "settings",
            SETTINGS,
            None,
            json!({
                "goalMinutes": 480,
                "graphs": ["hypnogram", "phases", "actigraph", "heart_rate", "light", "noise"],
                "hiddenGraphs": [],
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
            }),
        ),
    ]
}
