//! What the web app sees of synced records through the whole app, on a real database.

use std::fmt::Debug;
use std::sync::Arc;

use axum::extract::Query;

use axum::http::StatusCode;
use morpheus_contracts::DetailsResponse;
use morpheus_core::{DomainError, DomainResult, RecordSnapshot, ReportService};
use morpheus_database::DbPool;
use morpheus_database::operations::migrate;
use morpheus_presenter::{to_account, to_details, to_list, to_trends};
use morpheus_records::{Body, Content, Kind, Tag};
use morpheus_viewer::Viewer;
use rsauth::vault::{OsRandom, RecoveryKey};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use uuid::Uuid;

use crate::helpers::fixtures::{ALARM, NAP, NIGHT, change, everything, night, recording, seal};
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
    let answer = phone.sync(None, &create_nights(count)).await;
    assert_eq!(answer.status, StatusCode::OK, "{}", answer.text);
}

fn create_nights(count: i64) -> Vec<Value> {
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
    changes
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
async fn the_old_report_routes_are_gone() {
    for uri in [
        "/api/v1/account",
        "/api/v1/nights?from=2025-12-22&to=2025-12-22",
        "/api/v1/nights/search?text=a",
        "/api/v1/nights/0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a01",
        "/api/v1/trends?from=2025-12-22&to=2025-12-22",
    ] {
        let response = get(app().await, uri).await;
        assert_eq!(response.status, StatusCode::NOT_FOUND, "{uri}");
    }
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn an_account_sees_only_its_own_nights(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db).await;
    let ada = Device::sign_up(&app, "ada").await;
    let eve = Device::sign_up(&app, "eve").await;
    let account = eve.report("/api/v1/account").await;
    assert_eq!(
        account.body["data"],
        json!({ "goalMinutes": 480, "syncedAtMs": null })
    );
    ada.sync(None, &everything()).await;
    assert!(ada.report("/api/v1/account").await.body["data"]["syncedAtMs"].is_i64());

    for uri in [
        "/api/v1/nights?from=2025-12-01&to=2025-12-31",
        "/api/v1/nights/search?text=dream",
    ] {
        assert_eq!(eve.report(uri).await.body["total"], json!(0), "{uri}");
        assert_ne!(ada.report(uri).await.body["total"], json!(0), "{uri}");
    }
    let foreign = eve.report(&format!("/api/v1/nights/{NIGHT}")).await;
    assert_eq!(foreign.status, StatusCode::NOT_FOUND);
    let trends = eve
        .report("/api/v1/trends?from=2025-12-22&to=2025-12-23")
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
    let both = phone.report(&days("2025-12-22", "2025-12-23")).await;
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
        ids(&phone.report(&days("2025-12-23", "2025-12-23")).await),
        [NAP]
    );
    for (from, to) in [
        ("2025-12-23", "2025-12-22"),
        ("2024-01-01", "2025-12-22"),
        ("0000-01-01", "0000-01-02"),
        ("-000001-01-01", "-000001-01-02"),
    ] {
        let refused = phone.report(&days(from, to)).await;
        assert_eq!(refused.status, StatusCode::BAD_REQUEST, "{from} to {to}");
    }

    let uri = format!("/api/v1/nights/{NIGHT}");
    let waiting = phone.report(&uri).await;
    assert_eq!(waiting.body["data"]["report"], Value::Null);
    let trends = phone
        .report("/api/v1/trends?from=2025-12-22&to=2025-12-22")
        .await;
    assert_eq!(trends.body["data"]["incompleteNights"], json!(1));
    assert_eq!(trends.body["data"]["report"]["trend"]["nights"], json!(0));

    phone
        .sync(None, &[change("recording", NIGHT, None, recording())])
        .await;
    let detail = phone.report(&uri).await;
    let data = &detail.body["data"];
    assert_eq!(data["night"], night());
    assert_eq!(data["next"], json!(NAP));
    assert_eq!(data["previous"], Value::Null);
    assert_eq!(data["rings"][0]["ring"]["snoozes"], json!(1));
    assert_eq!(data["rings"][0]["alarm"]["label"], json!("Work"));
    let report = &data["report"];
    for readings in ["activity", "lux", "noise", "heartRates", "fromWrist"] {
        let length = report["readings"][readings].as_array().map(Vec::len);
        assert_eq!(length, Some(960), "{readings}");
    }
    assert_eq!(report["readings"]["noise"][0], Value::Null);
    assert_eq!(report["heart"]["average"], json!(56.0));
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
    let listed = phone.report(&days("2025-12-22", "2025-12-22")).await;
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
        async move { phone.report(&format!("/api/v1/trends?{query}")).await }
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
        async move {
            phone
                .report(&format!("/api/v1/nights/search?{query}"))
                .await
        }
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
async fn even_a_signed_in_device_has_no_server_report_route(db: DbPool) {
    let phone = sign_up(db).await;
    phone.sync(None, &everything()).await;
    for uri in [
        "/api/v1/account",
        "/api/v1/nights?from=2025-12-22&to=2025-12-22",
        "/api/v1/nights/search?text=dream",
        "/api/v1/nights/0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a01",
        "/api/v1/trends?from=2025-12-22&to=2025-12-22",
    ] {
        let refused = phone.get(uri).await;
        assert_eq!(refused.status, StatusCode::NOT_FOUND, "{uri}");
    }
}

/// What the page of the web app does with a report that the browser calculates.
async fn calculate<Failure: Debug>(
    device: &Device,
    viewer: &mut Viewer,
    report: impl Fn(&Viewer) -> Result<String, Failure>,
) -> Value {
    loop {
        let mut answer: Value =
            serde_json::from_str(&report(viewer).expect("an answer")).expect("JSON");
        let Some(missing) = answer["missing"].as_array() else {
            return answer["ready"].take();
        };
        for id in missing {
            let id = id.as_str().expect("an id");
            let found = device.get(&format!("/api/v1/recordings/{id}")).await;
            let recording = found.status.is_success().then_some(found.text);
            viewer.add_recording(id, recording).expect("taken");
        }
    }
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_browser_calculates_the_same_for_both_access_modes(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db).await;
    let plain = Device::sign_up(&app, "ada").await;
    let encrypted = Device::sign_up(&app, "eve").await;
    let recovery_key = RecoveryKey::generate(&mut OsRandom);
    let keys = encrypted.encrypt_with(&recovery_key).await;
    let mut changes = everything();
    changes.extend(create_nights(40));
    // The phone has not sent this one yet.
    changes.retain(|change| change["kind"] != "recording" || change["id"] != json!(night_id(3)));
    let sealed: Vec<Value> = changes
        .iter()
        .cloned()
        .map(|change| seal(change, &keys))
        .collect();
    for (device, changes) in [(&plain, &changes), (&encrypted, &sealed)] {
        let answer = device.sync(None, changes).await;
        assert_eq!(answer.status, StatusCode::OK, "{}", answer.text);
    }

    let retired = encrypted.get("/api/auth/vault/retired").await.body["items"].to_string();
    let mut viewer = Viewer::from_key(&keys.export(), &retired).expect("unlocked");
    let page = encrypted.get("/api/v1/records").await;
    assert_eq!(page.body["more"], json!(false));
    viewer.add_page(&page.text).expect("read");
    assert_eq!(viewer.count_unreadable(), 0);

    let days = ("2025-12-01", "2025-12-23");
    let range = format!("from={}&to={}", days.0, days.1);
    let account = calculate(&encrypted, &mut viewer, Viewer::describe_account).await;
    assert_eq!(account["data"]["goalMinutes"], json!(480));
    assert!(account["data"]["syncedAtMs"].is_i64());
    let nights = calculate(&encrypted, &mut viewer, |viewer| {
        viewer.list_nights(days.0, days.1)
    })
    .await;
    let expected = plain.report(&format!("/api/v1/nights?{range}")).await;
    assert_eq!(expected.body["total"], json!(24));
    assert_eq!(nights, expected.body);
    for tag in [None, Some("workout")] {
        let query = tag.map_or(String::new(), |tag| format!("&tag={tag}"));
        let tag = tag.map(str::to_owned);
        let trends = calculate(&encrypted, &mut viewer, |viewer| {
            viewer.compare_days(days.0, days.1, tag.clone())
        })
        .await;
        assert_eq!(
            trends,
            plain
                .report(&format!("/api/v1/trends?{range}{query}"))
                .await
                .body
        );
        let found = calculate(&encrypted, &mut viewer, |viewer| {
            viewer.search_nights("tent, 100%", tag.clone())
        })
        .await;
        let query = format!("text=tent,%20100%25{query}");
        let expected = plain
            .report(&format!("/api/v1/nights/search?{query}"))
            .await;
        assert_eq!(expected.body["total"], json!(20));
        assert_eq!(found, expected.body);
    }
    for id in [NIGHT, NAP, &night_id(3), &night_id(39)] {
        let night = calculate(&encrypted, &mut viewer, |viewer| viewer.describe_night(id)).await;
        assert_eq!(
            night,
            plain.report(&format!("/api/v1/nights/{id}")).await.body,
            "{id}"
        );
    }

    let export = encrypted.get("/api/v1/export").await.text;
    let opened: Vec<String> = export
        .lines()
        .map(|line| {
            serde_json::from_str::<Value>(&viewer.open_line(line).expect("opened"))
                .expect("JSON")
                .to_string()
        })
        .collect();
    let plain_keys = plain.keys().await;
    let mut expected: Vec<String> = plain
        .get("/api/v1/export")
        .await
        .text
        .lines()
        .map(|line| {
            let mut line: Value = serde_json::from_str(line).expect("line");
            let kind = line["kind"]
                .as_str()
                .expect("kind")
                .parse()
                .expect("known kind");
            let id = Uuid::parse_str(line["id"].as_str().expect("id")).expect("UUID");
            let content = Content::read(kind, &line["body"].to_string()).expect("content");
            line["body"] = serialized(
                content
                    .open(kind, id, std::slice::from_ref(&plain_keys))
                    .expect("opened"),
            );
            serde_json::to_string(&line).expect("json")
        })
        .collect();
    let mut opened = opened;
    opened.sort();
    expected.sort();
    assert_eq!(opened, expected);
}

#[derive(Deserialize)]
struct ReportQuery {
    from: Option<jiff::civil::Date>,
    to: Option<jiff::civil::Date>,
    tag: Option<Tag>,
    text: Option<String>,
}

fn serialized(value: impl Serialize) -> Value {
    serde_json::from_str(&serde_json::to_string(&value).expect("JSON")).expect("value")
}

/// Runs the legacy test scenarios against the shared engine rather than a production HTTP route.
impl Device {
    async fn report(&self, uri: &str) -> TestResponse {
        let uri = uri.parse().expect("URI");
        let body = self.report_value(&uri).await;
        let (status, body) = match body {
            Ok(body) => (StatusCode::OK, body),
            Err(DomainError::EntityNotFound { .. }) => (StatusCode::NOT_FOUND, Value::Null),
            Err(_) => (StatusCode::BAD_REQUEST, Value::Null),
        };
        TestResponse {
            status,
            text: body.to_string(),
            headers: Default::default(),
            body,
        }
    }

    async fn report_value(&self, uri: &axum::http::Uri) -> DomainResult<Value> {
        let Query(query) = Query::<ReportQuery>::try_from_uri(uri)
            .map_err(|_| DomainError::validation("Invalid report query"))?;
        let keys = self.keys().await;
        let snapshot = Arc::new(RecordSnapshot::default());
        let page = self.get("/api/v1/records").await;
        snapshot.start_update(page.body["syncedAtMs"].as_i64());
        for row in page.body["records"].as_array().expect("records") {
            let kind: Kind = row["kind"]
                .as_str()
                .expect("kind")
                .parse()
                .expect("known kind");
            let id = Uuid::parse_str(row["id"].as_str().expect("id")).expect("UUID");
            let revision = row["revision"].as_i64().expect("revision");
            let content = Content::read(kind, &row["body"].to_string()).expect("record");
            let body = content
                .open(kind, id, std::slice::from_ref(&keys))
                .expect("opened");
            snapshot.put(kind, id, revision, Some(body));
            if kind == Kind::Night {
                let recording = self.get(&format!("/api/v1/recordings/{id}")).await;
                let opened = recording.status.is_success().then(|| {
                    let content =
                        Content::read(Kind::Recording, &recording.body["data"].to_string())
                            .expect("recording");
                    match content
                        .open(Kind::Recording, id, std::slice::from_ref(&keys))
                        .expect("opened")
                    {
                        Body::Recording(recording) => recording,
                        _ => panic!("expected recording"),
                    }
                });
                snapshot.put_recording(id, opened);
            }
        }
        let reports = ReportService::new(snapshot);
        let id = Uuid::nil();
        let range = || {
            query
                .from
                .zip(query.to)
                .ok_or_else(|| DomainError::validation("Missing date range"))
        };
        Ok(match uri.path() {
            "/api/v1/account" => serialized(DetailsResponse {
                data: to_account(reports.describe_account(id).await?),
            }),
            "/api/v1/nights" => {
                let (from, to) = range()?;
                serialized(to_list(reports.list_nights(id, from, to).await?))
            }
            "/api/v1/trends" => {
                let (from, to) = range()?;
                serialized(DetailsResponse {
                    data: to_trends(reports.compare_days(id, from, to, query.tag).await?),
                })
            }
            "/api/v1/nights/search" => serialized(to_list(
                reports
                    .search_nights(id, query.text.as_deref().unwrap_or_default(), query.tag)
                    .await?,
            )),
            path => {
                let night = Uuid::parse_str(path.rsplit('/').next().expect("night"))
                    .map_err(|_| DomainError::validation("Invalid night id"))?;
                serialized(DetailsResponse {
                    data: to_details(reports.describe_night(id, night).await?),
                })
            }
        })
    }
}
