//! An assistant that asks about synced records, through the whole app on a real database.

use axum::http::StatusCode;
use morpheus_database::DbPool;
use morpheus_database::operations::migrate;
use serde_json::{Value, json};

use crate::helpers::fixtures::{NAP, NIGHT, RING, change, everything, night};
use crate::helpers::testing::{Device, TestResponse, app_on, get};

async fn sign_up(db: &DbPool) -> Device {
    migrate::prepare(db, true).await.expect("migrated");
    let phone = Device::sign_up(&app_on(db.clone()).await, "ada").await;
    let answer = phone.sync(None, &everything()).await;
    assert_eq!(answer.status, StatusCode::OK, "{}", answer.text);
    phone
}

async fn request(caller: &Device, method: &str, params: Value) -> TestResponse {
    let body = json!({ "jsonrpc": "2.0", "id": 1, "method": method, "params": params });
    caller.call("POST", "/mcp", Some(&body)).await
}

async fn call(caller: &Device, tool: &str, arguments: Value) -> Value {
    let params = json!({ "name": tool, "arguments": arguments });
    let mut answer = request(caller, "tools/call", params).await;
    assert_eq!(answer.status, StatusCode::OK, "{}", answer.text);
    answer.body["result"].take()
}

async fn ask(caller: &Device, tool: &str, arguments: Value) -> Value {
    let mut result = call(caller, tool, arguments).await;
    assert_ne!(result["isError"], json!(true), "{result}");
    result["structuredContent"].take()
}

#[sqlx::test(migrations = false)]
#[ignore = "needs PostgreSQL (DATABASE_URL)"]
async fn a_client_finds_the_tools_and_none_of_them_writes(db: DbPool) {
    let (assistant, _) = sign_up(&db).await.create_access_token().await;
    for version in ["2025-03-26", "2025-11-25"] {
        let hello = json!({
            "protocolVersion": version,
            "capabilities": {},
            "clientInfo": { "name": "test", "version": "1" },
        });
        let answer = request(&assistant, "initialize", hello).await;
        assert_eq!(answer.body["result"]["protocolVersion"], json!(version));
        assert_eq!(answer.body["result"]["serverInfo"]["name"], "morpheus");
    }

    let answer = request(&assistant, "tools/list", json!({})).await;
    let tools = answer.body["result"]["tools"].as_array().expect("tools");
    let mut names: Vec<&str> = tools
        .iter()
        .map(|tool| {
            assert_eq!(tool["annotations"]["readOnlyHint"], json!(true));
            assert!(tool["description"].is_string() && tool["outputSchema"].is_object());
            tool["name"].as_str().expect("a name")
        })
        .collect();
    names.sort_unstable();
    assert_eq!(
        names,
        ["get_night", "list_alarms", "list_nights", "summarize_days"]
    );
}

#[sqlx::test(migrations = false)]
#[ignore = "needs PostgreSQL (DATABASE_URL)"]
async fn how_long_did_i_sleep_last_night(db: DbPool) {
    let (assistant, _) = sign_up(&db).await.create_access_token().await;
    let days = json!({ "from": "2025-12-22", "to": "2025-12-23" });
    let answer = ask(&assistant, "list_nights", days).await;
    let nights = answer["nights"].as_array().expect("nights");
    assert_eq!(nights.len(), 2);
    assert_eq!(
        (&nights[0]["id"], &nights[0]["nap"]),
        (&json!(NAP), &json!(true))
    );
    assert_eq!(nights[0]["basis"], "times_only");

    let night = &nights[1];
    assert_eq!(night["day"], "2025-12-22");
    assert_eq!(night["basis"], "estimated");
    assert_eq!(night["timeZone"], "Europe/Berlin");
    assert_eq!(night["intoBedAt"], "2025-12-22T23:00:00+01:00");
    assert_eq!(night["outOfBedAt"], "2025-12-23T07:00:00+01:00");
    assert_eq!(night["inBedMinutes"], 480);
    assert_eq!(night["unknownMinutes"], 0);
    let asleep = night["asleepMinutes"].as_u64().expect("an estimate");
    assert!((400..480).contains(&asleep), "{asleep}");
    assert_eq!(night["alarms"][0]["snoozes"], 1);
    assert!(answer["syncedAt"].is_string());

    let detail = ask(&assistant, "get_night", json!({ "id": NIGHT })).await;
    assert_eq!(detail["night"]["asleepMinutes"], asleep);
    assert_eq!(detail["night"]["alarms"][0]["label"], "Work");
    assert_eq!(detail["goalMinutes"], 480);
    assert_eq!(detail["details"]["scoreStatus"], "scored");
    assert_eq!(detail["nextId"], NAP);

    let summary = ask(
        &assistant,
        "summarize_days",
        json!({ "from": "2025-12-22", "to": "2025-12-28" }),
    )
    .await;
    assert_eq!(summary["average"]["nights"], 1);
    assert_eq!(summary["average"]["asleepMinutes"], asleep);
    assert_eq!(summary["average"]["intoBed"], "23:00");
    assert_eq!(summary["averageBefore"]["asleepMinutes"], Value::Null);
}

#[sqlx::test(migrations = false)]
#[ignore = "needs PostgreSQL (DATABASE_URL)"]
async fn how_many_times_did_i_snooze_this_week(db: DbPool) {
    let phone = sign_up(&db).await;
    // This alarm went off without any night around it, ten minutes after midnight in Berlin.
    let mut ring = everything()
        .into_iter()
        .find(|change| change["id"] == RING)
        .expect("a ring");
    ring["id"] = json!("0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a99");
    ring["body"]["startedAtMs"] = json!(1_766_704_200_000_i64);
    ring["body"]["endedAtMs"] = json!(1_766_704_800_000_i64);
    ring["body"]["snoozes"] = json!(2);
    assert_eq!(phone.sync(None, &[ring]).await.status, StatusCode::OK);
    let (assistant, _) = phone.create_access_token().await;

    let week = json!({ "from": "2025-12-22", "to": "2025-12-28" });
    let answer = ask(&assistant, "list_alarms", week).await;
    assert_eq!(
        (&answer["totalAlarms"], &answer["totalSnoozes"]),
        (&json!(2), &json!(3))
    );
    assert_eq!(answer["timeZone"], "Europe/Berlin");
    assert_eq!(answer["alarms"][1]["rangAt"], "2025-12-26T00:10:00+01:00");

    let day = json!({ "from": "2025-12-25", "to": "2025-12-25" });
    let answer = ask(&assistant, "list_alarms", day).await;
    assert_eq!(answer["totalAlarms"], 0, "it was the next day already");
}

#[sqlx::test(migrations = false)]
#[ignore = "needs PostgreSQL (DATABASE_URL)"]
async fn notes_stay_private_and_missing_readings_are_no_zeros(db: DbPool) {
    let phone = sign_up(&db).await;
    let id = "0b0e7f6e-6c1d-4c57-9d5e-4b7f6c1f2a98";
    let mut waiting = night();
    waiting["startedAtMs"] = json!(1_766_527_200_000_i64);
    waiting["endedAtMs"] = json!(1_766_556_000_000_i64);
    let changes = [change("night", id, None, waiting)];
    assert_eq!(phone.sync(None, &changes).await.status, StatusCode::OK);
    let (assistant, _) = phone.create_access_token().await;

    for (tool, arguments) in [
        ("list_nights", json!({})),
        ("get_night", json!({ "id": NIGHT })),
        (
            "summarize_days",
            json!({ "from": "2025-12-20", "to": "2025-12-28" }),
        ),
        (
            "list_alarms",
            json!({ "from": "2025-12-20", "to": "2025-12-28" }),
        ),
    ] {
        let text = call(&assistant, tool, arguments).await.to_string();
        assert!(!text.contains("secret dream"), "{tool}: {text}");
    }
    let found = ask(&assistant, "get_night", json!({ "id": id })).await;
    assert_eq!(found["night"]["hasPrivateNote"], json!(true));
    assert_eq!(found["night"]["basis"], "readings_missing");
    assert_eq!(found["night"]["asleepMinutes"], Value::Null);
    assert_eq!(found["details"], Value::Null);
}

#[sqlx::test(migrations = false)]
#[ignore = "needs PostgreSQL (DATABASE_URL)"]
async fn long_lists_come_in_pages(db: DbPool) {
    let phone = sign_up(&db).await;
    let changes: Vec<Value> = (1..=5_i64)
        .map(|back| {
            let mut night = night();
            for field in ["startedAtMs", "endedAtMs"] {
                let moment = night[field].as_i64().expect("a moment");
                night[field] = json!(moment - back * 24 * 3_600_000);
            }
            let id = format!("0b0e7f6e-6c1d-4c57-9d5e-{back:012}");
            change("night", &id, None, night)
        })
        .collect();
    assert_eq!(phone.sync(None, &changes).await.status, StatusCode::OK);
    let (assistant, _) = phone.create_access_token().await;

    let mut query = json!({
        "from": "2025-12-01", "to": "2025-12-22", "tag": "caffeine", "limit": 4,
    });
    let first = ask(&assistant, "list_nights", query.clone()).await;
    query["cursor"] = first["nextCursor"].clone();
    let second = ask(&assistant, "list_nights", query).await;
    assert_eq!(second["nextCursor"], Value::Null);
    let days: Vec<&str> = [&first, &second]
        .iter()
        .flat_map(|page| page["nights"].as_array().expect("nights"))
        .map(|night| night["day"].as_str().expect("a day"))
        .collect();
    assert_eq!(
        days,
        [
            "2025-12-22",
            "2025-12-21",
            "2025-12-20",
            "2025-12-19",
            "2025-12-18",
            "2025-12-17"
        ]
    );
}

#[sqlx::test(migrations = false)]
#[ignore = "needs PostgreSQL (DATABASE_URL)"]
async fn only_a_live_token_of_the_account_gets_in(db: DbPool) {
    let phone = sign_up(&db).await;
    let app = app_on(db.clone()).await;
    assert_eq!(get(app, "/mcp").await.status, StatusCode::UNAUTHORIZED);
    let refused = request(&phone, "tools/list", json!({})).await;
    assert_eq!(refused.status, StatusCode::UNAUTHORIZED, "a session");

    let (assistant, id) = phone.create_access_token().await;
    assert_eq!(
        assistant.get("/api/v1/records").await.status,
        StatusCode::UNAUTHORIZED
    );
    assert_eq!(
        assistant.get("/api/auth/tokens").await.status,
        StatusCode::UNAUTHORIZED
    );
    ask(&assistant, "get_night", json!({ "id": NIGHT })).await;

    let revoked = phone
        .call("DELETE", &format!("/api/auth/tokens/{id}"), None)
        .await;
    assert!(revoked.status.is_success(), "{}", revoked.text);
    let answer = request(&assistant, "tools/list", json!({})).await;
    assert_eq!(answer.status, StatusCode::UNAUTHORIZED, "revoked");

    let (assistant, _) = phone.create_access_token().await;
    assert_eq!(
        request(&assistant, "tools/list", json!({})).await.status,
        StatusCode::OK
    );
    sqlx::query("UPDATE auth.access_tokens SET created_at = now() - interval '9 days', expires_at = now() - interval '1 day'")
        .execute(&db)
        .await
        .expect("expired");
    let answer = request(&assistant, "tools/list", json!({})).await;
    assert_eq!(answer.status, StatusCode::UNAUTHORIZED, "expired");
}

#[sqlx::test(migrations = false)]
#[ignore = "needs PostgreSQL (DATABASE_URL)"]
async fn another_account_sees_nothing(db: DbPool) {
    sign_up(&db).await;
    let other = Device::sign_up(&app_on(db).await, "grace").await;
    // Both apps share the database, and this one knows nothing about the first account.
    let (assistant, _) = other.create_access_token().await;
    let answer = ask(&assistant, "list_nights", json!({})).await;
    assert_eq!(answer["nights"], json!([]));
    assert_eq!(answer["syncedAt"], Value::Null);
    let answer = call(&assistant, "get_night", json!({ "id": NIGHT })).await;
    assert_eq!(answer["isError"], json!(true));
    let answer = call(
        &assistant,
        "summarize_days",
        json!({ "from": "2025-01-01", "to": "2025-12-31" }),
    )
    .await;
    assert_eq!(answer["isError"], json!(true));
    assert!(answer.to_string().contains("1 to 200 days"), "{answer}");
}

#[sqlx::test(migrations = false)]
#[ignore = "needs PostgreSQL (DATABASE_URL)"]
async fn an_assistant_cannot_read_an_encrypted_account(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let phone = Device::sign_up(&app_on(db).await, "ada").await;
    phone.encrypt().await;
    assert!(phone.sync(None, &everything()).await.status.is_success());
    let (assistant, _) = phone.create_access_token().await;
    let days = json!({ "from": "2025-12-22", "to": "2025-12-23" });
    for (tool, arguments) in [
        ("list_nights", days.clone()),
        ("get_night", json!({ "id": NIGHT })),
        ("summarize_days", days.clone()),
        ("list_alarms", days),
    ] {
        let refused = call(&assistant, tool, arguments).await;
        assert_eq!(refused["isError"], json!(true), "{tool}");
        assert!(
            refused
                .to_string()
                .contains("only be opened on your devices"),
            "{refused}"
        );
    }
}

#[sqlx::test(migrations = false)]
#[ignore = "needs PostgreSQL (DATABASE_URL)"]
async fn a_full_range_of_recordings_fits_one_server_job(db: DbPool) {
    use std::time::Instant;

    use uuid::Uuid;

    use crate::helpers::fixtures::{change, night, recording};

    migrate::prepare(&db, true).await.expect("migrated");
    let phone = Device::sign_up(&app_on(db).await, "benchmark").await;
    let readings = recording();
    for start in (0..200).step_by(20) {
        let changes: Vec<_> = (start..start + 20)
            .flat_map(|day| {
                let id = Uuid::from_u128(day as u128 + 1).to_string();
                let mut night = night();
                for field in ["startedAtMs", "endedAtMs"] {
                    night[field] = json!(night[field].as_i64().expect("time") - day * 86_400_000);
                }
                [
                    change("night", &id, None, night),
                    change("recording", &id, None, readings.clone()),
                ]
            })
            .collect();
        let response = phone.sync(None, &changes).await;
        assert!(response.status.is_success(), "{}", response.status);
    }
    let (assistant, _) = phone.create_access_token().await;
    let started = Instant::now();
    let answer = ask(
        &assistant,
        "summarize_days",
        json!({
            "from": "2025-06-06",
            "to": "2025-12-22",
        }),
    )
    .await;
    assert_eq!(answer["average"]["nights"], 200);
    #[expect(
        clippy::print_stderr,
        reason = "report benchmark timing with --nocapture"
    )]
    {
        eprintln!(
            "200 recorded nights, hosted report: {:?}",
            started.elapsed()
        );
    }
}
