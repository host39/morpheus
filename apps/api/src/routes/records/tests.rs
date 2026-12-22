//! What two devices and two accounts see through the whole app, on a real database.

use axum::http::StatusCode;
use morpheus_database::DbPool;
use morpheus_database::operations::migrate;
use serde_json::{Value, json};

use crate::helpers::testing::{Device, app, app_on, get};

const NIGHT: &str = "0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a01";
const NAP: &str = "0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a02";
const ALARM: &str = "0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a03";
const RING: &str = "0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a04";
const SETTINGS: &str = "00000000-0000-0000-0000-000000000000";

fn change(kind: &str, id: &str, base: Option<i64>, body: Value) -> Value {
    json!({ "kind": kind, "id": id, "base": base, "body": body })
}

/// Eight hours in Berlin from the evening of 22 December 2025.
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

fn rated(rating: u8) -> Value {
    let mut night = night();
    night["rating"] = json!(rating);
    night
}

/// A nap typed in by hand on 23 December 2025.
fn nap() -> Value {
    let mut nap = night();
    nap["nap"] = json!(true);
    nap["source"] = json!("manual");
    nap["startedAtMs"] = json!(1_766_494_800_000_i64);
    nap["endedAtMs"] = json!(1_766_498_400_000_i64);
    nap["correction"]["intoBedMs"] = json!(0);
    nap["correction"]["outOfBedMs"] = json!(3_600_000);
    nap
}

fn recording() -> Value {
    let epochs: Vec<Value> = (0..960)
        .map(|position| {
            let restless = position % 97 == 0;
            json!({
                "movement": {
                    "mean": if restless { 0.31 } else { 0.004 },
                    "peak": if restless { 1.7 } else { 0.01 },
                },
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

fn everything() -> Vec<Value> {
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
                "enabled": true,
                "skippedDay": "2025-12-26",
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
                "graphs": ["hypnogram", "phases", "actigraph", "light", "noise"],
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

/// The bodies in the order of the revisions.
fn bodies(records: &Value) -> Vec<&Value> {
    records
        .as_array()
        .expect("a list")
        .iter()
        .map(|record| &record["body"])
        .collect()
}

#[tokio::test]
async fn records_need_an_account() {
    for uri in [
        "/api/v1/nights?from=2025-12-22&to=2025-12-22",
        "/api/v1/export",
    ] {
        let response = get(app().await, uri).await;
        assert_eq!(response.status, StatusCode::UNAUTHORIZED, "{uri}");
    }
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_second_device_gets_everything_unchanged(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db).await;
    let phone = Device::sign_up(&app, "ada").await;
    let sent = everything();
    let first = phone.sync(None, &sent).await;
    assert_eq!(first.status, StatusCode::OK, "{}", first.text);
    assert_eq!(first.body["accepted"].as_array().map(Vec::len), Some(6));
    assert_eq!(first.body["changes"], json!([]), "a device knows its own");

    // The answer got lost, so the phone sends everything again.
    let again = phone.sync(None, &sent).await;
    assert_eq!(again.body["accepted"], first.body["accepted"]);
    assert_eq!(again.body["conflicts"], json!([]));

    let tablet = Device::sign_in(&app, "ada").await;
    let received = tablet.sync(None, &[]).await;
    assert_eq!(received.body["more"], json!(false));
    let expected: Vec<&Value> = sent.iter().map(|change| &change["body"]).collect();
    assert_eq!(bodies(&received.body["changes"]), expected);

    let cursor = received.body["cursor"].as_str().expect("cursor");
    let nothing = tablet.sync(Some(cursor), &[]).await;
    assert_eq!(nothing.body["changes"], json!([]));
    assert_eq!(nothing.body["cursor"], received.body["cursor"]);
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn edits_on_two_devices_conflict(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db).await;
    let phone = Device::sign_up(&app, "ada").await;
    let tablet = Device::sign_in(&app, "ada").await;
    let created = phone
        .sync(None, &[change("night", NIGHT, None, night())])
        .await;
    let base = created.body["accepted"][0]["revision"].as_i64();

    let edited = tablet
        .sync(None, &[change("night", NIGHT, base, rated(4))])
        .await;
    assert_eq!(edited.body["accepted"].as_array().map(Vec::len), Some(1));

    let late = phone
        .sync(None, &[change("night", NIGHT, base, rated(2))])
        .await;
    assert_eq!(late.body["accepted"], json!([]));
    assert_eq!(late.body["conflicts"][0]["body"], rated(4));

    let base = late.body["conflicts"][0]["revision"].as_i64();
    let decided = phone
        .sync(None, &[change("night", NIGHT, base, rated(2))])
        .await;
    assert_eq!(decided.body["conflicts"], json!([]));
    let seen = tablet.sync(edited.body["cursor"].as_str(), &[]).await;
    assert_eq!(bodies(&seen.body["changes"]), [&rated(2)]);
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_deleted_night_takes_its_readings_and_stays_deleted(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db.clone()).await;
    let phone = Device::sign_up(&app, "ada").await;
    let tablet = Device::sign_in(&app, "ada").await;
    let created = phone.sync(None, &everything()).await;
    let synced = tablet.sync(None, &[]).await;

    let base = created.body["accepted"][0]["revision"].as_i64();
    let deleted = phone
        .sync(None, &[change("night", NIGHT, base, Value::Null)])
        .await;
    assert_eq!(deleted.body["accepted"].as_array().map(Vec::len), Some(2));

    let seen = tablet.sync(synced.body["cursor"].as_str(), &[]).await;
    let kinds: Vec<_> = seen.body["changes"]
        .as_array()
        .expect("changes")
        .iter()
        .map(|change| (change["kind"].as_str(), change["body"].is_null()))
        .collect();
    assert_eq!(kinds, [(Some("night"), true), (Some("recording"), true)]);

    // A device that still has the night cannot bring it back by accident.
    let late = tablet
        .sync(
            None,
            &[
                change("night", NIGHT, None, night()),
                change("recording", NIGHT, None, recording()),
            ],
        )
        .await;
    assert_eq!(late.body["conflicts"].as_array().map(Vec::len), Some(2));
    let left: i64 =
        sqlx::query_scalar("SELECT count(*) FROM records WHERE body::text LIKE '%epochs%'")
            .fetch_one(&db)
            .await
            .expect("counted");
    assert_eq!(left, 0);
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn an_account_cannot_reach_the_records_of_another(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db).await;
    let ada = Device::sign_up(&app, "ada").await;
    let eve = Device::sign_up(&app, "eve").await;
    let created = ada.sync(None, &everything()).await;

    let uri = format!("/api/v1/nights/{NIGHT}");
    assert_eq!(eve.get(&uri).await.status, StatusCode::NOT_FOUND);
    let nights = eve
        .get("/api/v1/nights?from=2025-12-01&to=2025-12-31")
        .await;
    assert_eq!(nights.body["total"], json!(0));
    assert_eq!(eve.get("/api/v1/export").await.text, "");
    assert_eq!(eve.sync(None, &[]).await.body["changes"], json!([]));
    let stolen = eve.sync(created.body["cursor"].as_str(), &[]).await;
    assert_eq!(stolen.status, StatusCode::CONFLICT);

    // The same id in another account is another record.
    let base = created.body["accepted"][0]["revision"].as_i64();
    eve.sync(None, &[change("night", NIGHT, base, Value::Null)])
        .await;
    eve.call("DELETE", "/api/v1/records", None).await;
    let detail = ada.get(&uri).await;
    assert_eq!(detail.body["data"]["night"], night());
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn nights_are_found_by_day_with_their_estimates(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db).await;
    let phone = Device::sign_up(&app, "ada").await;
    let mut changes = everything();
    changes.retain(|change| change["kind"] != "recording");
    phone.sync(None, &changes).await;

    let days = |from: &str, to: &str| format!("/api/v1/nights?from={from}&to={to}");
    let both = phone.get(&days("2025-12-22", "2025-12-23")).await;
    let found: Vec<_> = both.body["items"]
        .as_array()
        .expect("items")
        .iter()
        .map(|night| (night["id"].as_str(), night["day"].as_str()))
        .collect();
    assert_eq!(
        found,
        [
            (Some(NIGHT), Some("2025-12-22")),
            (Some(NAP), Some("2025-12-23")),
        ]
    );
    let one = phone.get(&days("2025-12-23", "2025-12-23")).await;
    assert_eq!(one.body["total"], json!(1));
    for (from, to) in [
        ("2025-12-23", "2025-12-22"),
        ("2024-01-01", "2025-12-22"),
        ("0000-01-01", "0000-01-02"),
        ("-000001-01-01", "-000001-01-02"),
    ] {
        let refused = phone.get(&days(from, to)).await;
        assert_eq!(refused.status, StatusCode::BAD_REQUEST, "{from} to {to}");
    }

    let uri = format!("/api/v1/nights/{NIGHT}");
    let waiting = phone.get(&uri).await;
    assert_eq!(waiting.body["data"]["analysis"], Value::Null);
    phone
        .sync(None, &[change("recording", NIGHT, None, recording())])
        .await;
    let detail = phone.get(&uri).await;
    let data = &detail.body["data"];
    assert_eq!(data["recording"], recording());
    assert_eq!(
        data["analysis"]["epochs"].as_array().map(Vec::len),
        Some(960)
    );
    assert!(data["analysis"]["statistics"]["asleepSeconds"].as_i64() > Some(0));

    let nap = phone.get(&format!("/api/v1/nights/{NAP}")).await;
    let statistics = &nap.body["data"]["analysis"]["statistics"];
    assert_eq!(statistics["asleepSeconds"], json!(3600));
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn an_export_restores_a_cleared_account(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db).await;
    let phone = Device::sign_up(&app, "ada").await;
    // More than one page.
    let mut naps: Vec<Value> = (0..130)
        .map(|number| {
            let id = format!("0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f{number:04}");
            change("night", &id, None, nap())
        })
        .collect();
    naps.extend(everything());
    let before = phone.sync(None, &naps).await;
    assert_eq!(before.status, StatusCode::OK, "{}", before.text);

    let export = phone.get("/api/v1/export").await;
    assert_eq!(export.headers["content-type"], "application/x-ndjson");
    let lines: Vec<Value> = export
        .text
        .lines()
        .map(|line| serde_json::from_str(line).expect("json"))
        .collect();
    assert_eq!(lines.len(), naps.len());

    let cleared = phone.call("DELETE", "/api/v1/records", None).await;
    assert_eq!(cleared.status, StatusCode::NO_CONTENT);
    assert_eq!(phone.get("/api/v1/export").await.text, "");
    // Every device notices that its cursor belongs to the past, before anything is stored.
    let cursor = before.body["cursor"].as_str();
    let old = phone.sync(cursor, &lines[..1]).await;
    assert_eq!(old.status, StatusCode::CONFLICT);
    assert_eq!(old.body["code"], "CURSOR_UNKNOWN");
    assert_eq!(phone.get("/api/v1/export").await.text, "");

    phone.sync(None, &lines).await;
    assert_eq!(phone.get("/api/v1/export").await.text, export.text);

    let first = phone.sync(None, &[]).await;
    assert_eq!(first.body["changes"].as_array().map(Vec::len), Some(100));
    assert_eq!(first.body["more"], json!(true));
    let rest = phone.sync(first.body["cursor"].as_str(), &[]).await;
    assert_eq!(rest.body["changes"].as_array().map(Vec::len), Some(36));
    assert_eq!(rest.body["more"], json!(false));
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_broken_change_stores_nothing_and_is_not_repeated(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db).await;
    let phone = Device::sign_up(&app, "ada").await;
    let refused = phone
        .sync(
            None,
            &[
                change("night", NAP, None, nap()),
                change("night", NIGHT, None, rated(9)),
            ],
        )
        .await;
    assert_eq!(refused.status, StatusCode::BAD_REQUEST);
    assert_eq!(refused.body["field"], "changes[1].body.rating");

    let mut newer = night();
    newer["A secret dream"] = json!(1);
    let unknown = phone
        .sync(None, &[change("night", NIGHT, None, newer)])
        .await;
    assert_eq!(unknown.status, StatusCode::BAD_REQUEST);
    assert!(!unknown.text.contains("secret"), "{}", unknown.text);

    let misplaced = phone
        .sync(None, &[change("night", SETTINGS, None, night())])
        .await;
    assert_eq!(misplaced.status, StatusCode::BAD_REQUEST);
    assert_eq!(phone.get("/api/v1/export").await.text, "");
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_lost_phone_can_be_signed_out(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db).await;
    let lost = Device::sign_up(&app, "ada").await;
    let phone = Device::sign_in(&app, "ada").await;
    let sessions = phone.get("/api/auth/sessions").await;
    let other = sessions.body["items"]
        .as_array()
        .expect("sessions")
        .iter()
        .find(|session| session["current"] == json!(false))
        .and_then(|session| session["id"].as_str())
        .expect("the other session");
    let ended = phone
        .call("DELETE", &format!("/api/auth/sessions/{other}"), None)
        .await;
    assert!(ended.status.is_success(), "{}", ended.text);
    assert_eq!(lost.sync(None, &[]).await.status, StatusCode::UNAUTHORIZED);
    assert_eq!(phone.sync(None, &[]).await.status, StatusCode::OK);
}
