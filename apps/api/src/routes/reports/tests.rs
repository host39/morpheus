//! What the web app sees of synced records through the whole app, on a real database.

use axum::http::StatusCode;
use morpheus_database::DbPool;
use morpheus_database::operations::migrate;
use serde_json::{Value, json};

use crate::helpers::fixtures::{ALARM, NAP, NIGHT, change, everything, night, recording};
use crate::helpers::testing::{Device, TestResponse, app, app_on, get};

const DAY_MS: i64 = 24 * 3_600_000;

async fn sign_up(db: DbPool) -> Device {
    migrate::prepare(&db, true).await.expect("migrated");
    Device::sign_up(&app_on(db).await, "ada").await
}

fn night_id(position: i64) -> String {
    format!("0b0e7f6e-6c1d-4c57-9d5e-{position:012}")
}

/// Uploads the night of 22 December 2025 and copies of it on the days before.
async fn upload_nights(phone: &Device, count: i64) {
    let mut changes = Vec::new();
    for position in 0..count {
        let id = night_id(position);
        let mut night = night();
        for field in ["startedAtMs", "endedAtMs"] {
            let moment = night[field].as_i64().expect("a moment");
            night[field] = json!(moment - position * DAY_MS);
        }
        if position % 2 == 1 {
            night["tags"] = json!(["workout"]);
            night["note"] = json!("Slept in the TENT, 100% fine");
        }
        changes.push(change("night", &id, None, night));
        changes.push(change("recording", &id, None, recording()));
    }
    let answer = phone.sync(None, &changes).await;
    assert_eq!(answer.status, StatusCode::OK, "{}", answer.text);
}

fn ids(response: &TestResponse) -> Vec<&str> {
    response.body["items"]
        .as_array()
        .expect("items")
        .iter()
        .map(|night| night["id"].as_str().expect("an id"))
        .collect()
}

#[tokio::test]
async fn reports_need_an_account() {
    for uri in [
        "/api/v1/account",
        "/api/v1/nights?from=2025-12-22&to=2025-12-22",
        "/api/v1/nights/search?text=a",
        "/api/v1/nights/0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a01",
        "/api/v1/trends?from=2025-12-22&to=2025-12-22",
    ] {
        let response = get(app().await, uri).await;
        assert_eq!(response.status, StatusCode::UNAUTHORIZED, "{uri}");
    }
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn an_account_sees_only_its_own_nights(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db).await;
    let ada = Device::sign_up(&app, "ada").await;
    let eve = Device::sign_up(&app, "eve").await;
    let account = eve.get("/api/v1/account").await;
    assert_eq!(
        account.body["data"],
        json!({ "goalMinutes": 480, "syncedAtMs": null })
    );
    ada.sync(None, &everything()).await;
    assert!(ada.get("/api/v1/account").await.body["data"]["syncedAtMs"].is_i64());

    for uri in [
        "/api/v1/nights?from=2025-12-01&to=2025-12-31",
        "/api/v1/nights/search?text=dream",
    ] {
        assert_eq!(eve.get(uri).await.body["total"], json!(0), "{uri}");
        assert_ne!(ada.get(uri).await.body["total"], json!(0), "{uri}");
    }
    let foreign = eve.get(&format!("/api/v1/nights/{NIGHT}")).await;
    assert_eq!(foreign.status, StatusCode::NOT_FOUND);
    let trends = eve
        .get("/api/v1/trends?from=2025-12-22&to=2025-12-23")
        .await;
    assert_eq!(
        trends.body["data"]["report"]["trend"]["asleepSeconds"],
        Value::Null
    );
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn nights_are_found_by_day_with_their_estimates(db: DbPool) {
    let phone = sign_up(db).await;
    let mut changes = everything();
    changes.retain(|change| change["kind"] != "recording");
    phone.sync(None, &changes).await;

    let days = |from: &str, to: &str| format!("/api/v1/nights?from={from}&to={to}");
    let both = phone.get(&days("2025-12-22", "2025-12-23")).await;
    assert_eq!(ids(&both), [NIGHT, NAP]);
    assert_eq!(both.body["items"][0]["day"], json!("2025-12-22"));
    assert_eq!(both.body["items"][1]["day"], json!("2025-12-23"));
    assert_eq!(
        both.body["items"][0]["estimate"],
        Value::Null,
        "the recording is still on the phone"
    );
    assert_eq!(both.body["items"][0]["rings"][0]["alarmId"], json!(ALARM));
    assert_eq!(both.body["items"][1]["rings"], json!([]));
    assert_eq!(
        both.body["items"][1]["estimate"]["statistics"]["asleepSeconds"],
        json!(3600)
    );
    assert_eq!(
        ids(&phone.get(&days("2025-12-23", "2025-12-23")).await),
        [NAP]
    );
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
    assert_eq!(waiting.body["data"]["report"], Value::Null);
    let trends = phone
        .get("/api/v1/trends?from=2025-12-22&to=2025-12-22")
        .await;
    assert_eq!(trends.body["data"]["incompleteNights"], json!(1));
    assert_eq!(trends.body["data"]["report"]["trend"]["nights"], json!(0));

    phone
        .sync(None, &[change("recording", NIGHT, None, recording())])
        .await;
    let detail = phone.get(&uri).await;
    let data = &detail.body["data"];
    assert_eq!(data["night"], night());
    assert_eq!(data["next"], json!(NAP));
    assert_eq!(data["previous"], Value::Null);
    assert_eq!(data["rings"][0]["ring"]["snoozes"], json!(1));
    assert_eq!(data["rings"][0]["alarm"]["label"], json!("Work"));
    let report = &data["report"];
    for readings in ["activity", "lux", "noise"] {
        let length = report["readings"][readings].as_array().map(Vec::len);
        assert_eq!(length, Some(960), "{readings}");
    }
    assert_eq!(report["readings"]["noise"][0], Value::Null);
    assert_eq!(report["versions"]["movement"], json!(1));
    assert_eq!(report["listenedSeconds"], json!(0));
    assert_eq!(report["score"]["status"], json!("scored"));
    assert_eq!(
        report["estimate"]["spans"]
            .as_array()
            .and_then(|spans| spans.last())
            .map(|span| &span["interval"]["endMs"]),
        Some(&json!(28_800_000))
    );
    let listed = phone.get(&days("2025-12-22", "2025-12-22")).await;
    assert_eq!(listed.body["items"][0]["estimate"], report["estimate"]);
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn trends_compare_a_period_with_the_one_before(db: DbPool) {
    let phone = sign_up(db).await;
    // More nights than are read at once, so that an average cannot miss a part of them.
    upload_nights(&phone, 40).await;
    let trends = |query: &'static str| {
        let phone = phone.clone();
        async move { phone.get(&format!("/api/v1/trends?{query}")).await }
    };
    let month = trends("from=2025-12-03&to=2025-12-22").await;
    let report = &month.body["data"]["report"];
    assert_eq!(report["trend"]["nights"], json!(20));
    assert_eq!(report["before"]["nights"], json!(20));
    // From eleven in the evening in Berlin, which is one hour ahead of UTC.
    assert_eq!(report["trend"]["intoBedMinutes"], json!(11 * 60));
    assert_eq!(report["regularity"]["index"], json!(100.0));
    assert_eq!(report["points"].as_array().map(Vec::len), Some(20));

    let tagged = trends("from=2025-12-03&to=2025-12-22&tag=workout").await;
    let report = &tagged.body["data"]["report"];
    assert_eq!(report["trend"]["nights"], json!(10));
    assert_eq!(report["regularity"]["index"], json!(100.0));

    for query in [
        "from=2025-12-22&to=2025-12-03",
        "from=2025-01-01&to=2025-12-22",
        "from=2025-12-22&to=2025-12-22&tag=party",
        "from=2025-12-22",
    ] {
        let refused = trends(query).await;
        assert_eq!(refused.status, StatusCode::BAD_REQUEST, "{query}");
    }
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_search_looks_at_notes_and_tags(db: DbPool) {
    let phone = sign_up(db).await;
    upload_nights(&phone, 4).await;
    let search = |query: &'static str| {
        let phone = phone.clone();
        async move { phone.get(&format!("/api/v1/nights/search?{query}")).await }
    };
    let (first, second) = (night_id(0), night_id(1));
    let (third, fourth) = (night_id(2), night_id(3));
    assert_eq!(ids(&search("text=tent").await), [&second, &fourth]);
    assert_eq!(ids(&search("tag=caffeine").await), [&first, &third]);
    assert_eq!(ids(&search("text=tent&tag=caffeine").await), [""; 0]);
    // A percent sign is a letter like any other.
    assert_eq!(ids(&search("text=100%25").await), [&second, &fourth]);
    assert_eq!(ids(&search("text=%25tent").await), [""; 0]);
    let empty = search("text=%20").await;
    assert_eq!(empty.status, StatusCode::BAD_REQUEST);
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn the_server_calculates_nothing_for_an_encrypted_account(db: DbPool) {
    let phone = sign_up(db).await;
    phone.sync(None, &everything()).await;
    phone.encrypt().await;
    for uri in [
        "/api/v1/account",
        "/api/v1/nights?from=2025-12-22&to=2025-12-22",
        "/api/v1/nights/search?text=dream",
        "/api/v1/nights/0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a01",
        "/api/v1/trends?from=2025-12-22&to=2025-12-22",
    ] {
        let refused = phone.get(uri).await;
        assert_eq!(refused.status, StatusCode::CONFLICT, "{uri}");
        assert_eq!(refused.body["code"], "ACCOUNT_ENCRYPTED", "{uri}");
    }
}
