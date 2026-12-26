//! What two devices and two accounts see through the whole app, on a real database.

use axum::http::StatusCode;
use morpheus_database::DbPool;
use morpheus_database::operations::migrate;
use morpheus_records::{Content, Kind};
use rsauth::vault::{Keys, OsRandom};
use serde_json::{Value, json};

use crate::helpers::fixtures::{
    NAP, NIGHT, SETTINGS, change, everything, nap, night, rated, recording, seal,
};
use crate::helpers::testing::{Device, app, app_on, get};

/// The bodies in the order of the revisions.
fn bodies(records: &Value) -> Vec<&Value> {
    records
        .as_array()
        .expect("a list")
        .iter()
        .map(|record| &record["body"])
        .collect()
}

fn open(kind: Kind, id: &str, body: &Value, keys: &Keys) -> Value {
    let sealed = Content::read(kind, &body.to_string()).expect("content");
    assert!(sealed.kid().is_some(), "encrypted record");
    let body = sealed
        .open(kind, id.parse().expect("id"), std::slice::from_ref(keys))
        .expect("opened");
    serde_json::from_str(&serde_json::to_string(&body).expect("JSON")).expect("value")
}

#[tokio::test]
async fn records_need_an_account() {
    for uri in [
        "/api/v1/recordings/0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a01",
        "/api/v1/export",
        "/api/v1/records",
        "/api/v1/records/outdated",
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
    let keys = phone.keys().await;
    let sent: Vec<Value> = everything()
        .into_iter()
        .map(|change| seal(change, &keys))
        .collect();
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
    assert_eq!(
        open(
            Kind::Night,
            NIGHT,
            &late.body["conflicts"][0]["body"],
            &phone.keys().await
        ),
        rated(4)
    );

    let base = late.body["conflicts"][0]["revision"].as_i64();
    let decided = phone
        .sync(None, &[change("night", NIGHT, base, rated(2))])
        .await;
    assert_eq!(decided.body["conflicts"], json!([]));
    let seen = tablet.sync(edited.body["cursor"].as_str(), &[]).await;
    assert_eq!(
        open(
            Kind::Night,
            NIGHT,
            &seen.body["changes"][0]["body"],
            &tablet.keys().await
        ),
        rated(2)
    );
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

    let uri = format!("/api/v1/recordings/{NIGHT}");
    assert_eq!(eve.get(&uri).await.status, StatusCode::NOT_FOUND);
    assert_eq!(eve.get("/api/v1/export").await.text, "");
    assert_eq!(eve.sync(None, &[]).await.body["changes"], json!([]));
    let stolen = eve.sync(created.body["cursor"].as_str(), &[]).await;
    assert_eq!(stolen.status, StatusCode::CONFLICT);

    // The same id in another account is another record.
    let base = created.body["accepted"][0]["revision"].as_i64();
    eve.sync(None, &[change("night", NIGHT, base, Value::Null)])
        .await;
    eve.call("DELETE", "/api/v1/records", None).await;
    assert_eq!(
        open(
            Kind::Recording,
            NIGHT,
            &ada.get(&uri).await.body["data"],
            &ada.keys().await
        ),
        recording()
    );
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
    let keys = phone.keys().await;
    let valid = seal(change("night", NAP, None, nap()), &keys);
    let mut broken = seal(change("night", NIGHT, None, rated(4)), &keys);
    broken["body"]["sealed"] = json!("!");
    let refused = phone.sync_raw(None, &[valid, broken]).await;
    assert_eq!(refused.status, StatusCode::BAD_REQUEST);
    assert_eq!(refused.body["field"], "changes[1].body.sealed");

    let mut newer = night();
    newer["A secret dream"] = json!(1);
    let unknown = phone
        .sync_raw(None, &[change("night", NIGHT, None, newer)])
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
    assert_eq!(
        lost.sync_raw(None, &[]).await.status,
        StatusCode::UNAUTHORIZED
    );
    assert_eq!(phone.sync(None, &[]).await.status, StatusCode::OK);
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn every_account_takes_only_what_its_key_encrypted(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db.clone()).await;
    let phone = Device::sign_up(&app, "ada").await;
    let plain = change("night", NIGHT, None, night());
    let stranger = Keys::generate(&mut OsRandom);
    let early = phone
        .sync_raw(None, &[seal(plain.clone(), &stranger)])
        .await;
    assert_eq!(early.status, StatusCode::CONFLICT);
    assert_eq!(early.body["code"], "ENCRYPTION_NOT_SET_UP");

    let keys = phone.keys().await;
    let mixed = [seal(change("night", NAP, None, nap()), &keys), plain];
    let refused = phone.sync_raw(None, &mixed).await;
    assert_eq!(refused.status, StatusCode::CONFLICT);
    assert_eq!(refused.body["code"], "ENCRYPTION_REQUIRED");
    let refused = phone
        .sync_raw(None, &[seal(change("night", NAP, None, nap()), &stranger)])
        .await;
    assert_eq!(refused.body["code"], "ENCRYPTION_KEY_REPLACED");
    assert_eq!(phone.get("/api/v1/export").await.text, "");

    let stored = phone.sync(None, &everything()).await;
    assert_eq!(stored.body["outdated"], json!(false), "{}", stored.text);
    assert_eq!(
        phone.get("/api/v1/records/outdated").await.body["items"],
        json!([])
    );
    let export = phone.get("/api/v1/export").await.text;
    assert_eq!(export.lines().count(), 6);
    assert!(!export.contains("dream"), "{export}");
    let rows: Vec<String> = sqlx::query_scalar("SELECT body::text FROM records")
        .fetch_all(&db)
        .await
        .expect("database copy");
    assert_eq!(rows.len(), 6);
    for row in rows {
        let value: Value = serde_json::from_str(&row).expect("envelope");
        assert_eq!(value.as_object().expect("object").len(), 2);
        assert!(value["kid"].is_string() && value["sealed"].is_string());
    }
    let recording = phone.get(&format!("/api/v1/recordings/{NIGHT}")).await;
    assert!(recording.body["data"]["sealed"].is_string());
    let removed = phone
        .call("POST", "/api/v1/decrypt", Some(&json!({"changes": []})))
        .await;
    assert_eq!(removed.status, StatusCode::NOT_FOUND);
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_browser_lists_everything_but_recordings(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db).await;
    let phone = Device::sign_up(&app, "ada").await;
    let empty = phone.get("/api/v1/records").await;
    assert_eq!(empty.body["records"], json!([]));
    assert_eq!(empty.body["syncedAtMs"], Value::Null, "this is no sync");

    phone.sync(None, &everything()).await;
    let listed = phone.get("/api/v1/records").await;
    let kinds: Vec<_> = listed.body["records"]
        .as_array()
        .expect("records")
        .iter()
        .map(|record| record["kind"].as_str().expect("a kind"))
        .collect();
    assert_eq!(kinds, ["night", "night", "alarm", "ring", "settings"]);
    assert!(listed.body["syncedAtMs"].is_i64());

    phone
        .sync(None, &[change("night", NAP, Some(3), Value::Null)])
        .await;
    let cursor = listed.body["cursor"].as_str().expect("a cursor");
    let uri = format!("/api/v1/records?cursor={cursor}");
    let changed = phone.get(&uri).await;
    assert_eq!(bodies(&changed.body["records"]), [&Value::Null]);
    phone.call("DELETE", "/api/v1/records", None).await;
    assert_eq!(phone.get(&uri).await.body["code"], "CURSOR_UNKNOWN");
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn storage_requires_the_vault_key_that_is_current_in_its_transaction(db: DbPool) {
    use morpheus_core::RecordRepository;
    use morpheus_database::SqlxRecordRepository;

    migrate::prepare(&db, true).await.expect("migrated");
    let phone = Device::sign_up(&app_on(db.clone()).await, "matrix").await;
    let current = phone.keys().await;
    let me = phone.get("/api/auth/me").await;
    let id = me.body["data"]["id"]
        .as_str()
        .expect("account id")
        .parse()
        .expect("UUID");
    let records = SqlxRecordRepository::new(db);
    let stale = Keys::generate(&mut OsRandom).kid().to_string();
    let result = records
        .sync(id, None, &[], &stale, 100)
        .await
        .expect_err("stale admission");
    assert_eq!(result.code(), "ENCRYPTION_KEY_REPLACED");
    assert!(records.find_last_sync(id).await.expect("lookup").is_none());
    records
        .sync(id, None, &[], &current.kid().to_string(), 100)
        .await
        .expect("current admission");
}
