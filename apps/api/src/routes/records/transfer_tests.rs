//! Large and slow bodies through the whole app.

use std::convert::Infallible;
use std::time::Duration;

use axum::body::{Body, Bytes};
use axum::http::StatusCode;
use futures_util::{StreamExt, stream};
use morpheus_database::DbPool;
use morpheus_database::operations::migrate;
use serde_json::{Value, json};
use tokio::sync::oneshot;
use uuid::Uuid;

use crate::helpers::fixtures::{NIGHT, change, night, recording, seal};
use crate::helpers::testing::{Device, TestResponse, app, app_on};
use crate::routes::records::BODY_LIMIT;

/// A body in two parts, with something that has to happen between them.
fn halves(body: &Value, between: impl Future<Output = ()> + Send + 'static) -> Body {
    let mut start = body.to_string().into_bytes();
    let end = start.split_off(start.len() / 2);
    let start = stream::once(async { Bytes::from(start) });
    let end = stream::once(async {
        between.await;
        Bytes::from(end)
    });
    Body::from_stream(start.chain(end).map(Ok::<_, Infallible>))
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_large_sync_gets_in(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let phone = Device::sign_up(&app_on(db).await, "ada").await;
    let keys = phone.keys().await;
    let changes: Vec<Value> = (1..=40)
        .flat_map(|number| {
            let id = Uuid::from_u128(number).to_string();
            [
                change("night", &id, None, night()),
                change("recording", &id, None, recording()),
            ]
        })
        .map(|change| seal(change, &keys))
        .collect();
    let body = json!({ "changes": changes });
    assert!(body.to_string().len() > 2 * 1024 * 1024);
    let stored = phone.call("POST", "/api/v1/sync", Some(&body)).await;
    assert_eq!(stored.status, StatusCode::OK, "{}", stored.text);
    assert_eq!(stored.body["accepted"].as_array().map(Vec::len), Some(80));
}

#[tokio::test]
async fn only_a_sync_may_be_large() {
    let phone = Device::sign_up(&app().await, "ada").await;
    for (method, uri, size) in [
        ("POST", "/api/v1/sync", BODY_LIMIT + 1),
        ("DELETE", "/api/v1/records", 2 * 1024 * 1024 + 1),
    ] {
        let refused = phone.send(method, uri, Body::from(vec![b' '; size])).await;
        assert_eq!(refused.status, StatusCode::PAYLOAD_TOO_LARGE, "{uri}");
        assert_eq!(refused.body["code"], "PAYLOAD_TOO_LARGE", "{uri}");
    }
}

/// The guard waits a minute, and a sync has ten.
#[tokio::test(start_paused = true)]
async fn a_slow_line_has_time() {
    let phone = Device::sign_up(&app().await, "ada").await;
    let send = async |minutes: u64| -> TestResponse {
        let wait = tokio::time::sleep(Duration::from_secs(minutes * 60));
        // Read to the end and then refused, because this test has no database.
        let body = halves(&json!({ "changes": "none" }), wait);
        phone.send("POST", "/api/v1/sync", body).await
    };
    assert_eq!(send(9).await.body["code"], "VALIDATION_ERROR");
    assert_eq!(send(11).await.status, StatusCode::REQUEST_TIMEOUT);
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_session_that_ends_during_a_sync_stores_nothing(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db).await;
    let mut lost = Device::sign_up(&app, "ada").await;
    let phone = Device::sign_in(&app, "ada").await;
    let keys = phone.keys().await;
    for _ in 0..2 {
        let uri = "/api/v1/sync";
        let (started, has_started) = oneshot::channel();
        let (go_on, may_go_on) = oneshot::channel();
        let body = halves(
            &json!({ "changes": [seal(change("night", NIGHT, None, night()), &keys)] }),
            async {
                started.send(()).expect("the test waits");
                may_go_on.await.expect("the session has ended");
            },
        );
        let device = lost.clone();
        let sync = tokio::spawn(async move { device.send("POST", uri, body).await });
        has_started.await.expect("the first guard let it in");
        let ended = phone
            .call("POST", "/api/auth/sessions/revoke-others", None)
            .await;
        assert!(ended.status.is_success(), "{}", ended.text);
        go_on.send(()).expect("the body goes on");
        let refused = sync.await.expect("answered");
        assert_eq!(refused.status, StatusCode::UNAUTHORIZED, "{uri}");
        assert_eq!(phone.get("/api/v1/export").await.text, "");
        lost = Device::sign_in(&app, "ada").await;
    }
}
