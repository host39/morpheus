use std::io;
use std::sync::{Arc, Mutex};

use axum::Router;
use axum::body::Body;
use axum::http::{Request, StatusCode};
use axum::routing::post;
use http_body_util::BodyExt;
use morpheus_middleware::JsonBody;
use serde::Deserialize;
use tower::ServiceExt;

#[tokio::test]
async fn rejects_invalid_json_values_without_echoing_them() {
    let output = LogBuffer::default();
    let writer = output.clone();
    let subscriber = tracing_subscriber::fmt()
        .without_time()
        .with_ansi(false)
        .with_writer(move || writer.clone())
        .finish();
    tracing::subscriber::set_global_default(subscriber).expect("install test logger");

    #[derive(Deserialize)]
    struct Page {
        limit: u32,
    }

    let app = Router::new().route(
        "/",
        post(|JsonBody(page): JsonBody<Page>| async move { page.limit.to_string() }),
    );
    let marker = "private-value-should-not-appear";
    let response = app
        .oneshot(
            Request::builder()
                .method("POST")
                .uri("/")
                .header("content-type", "application/json")
                .body(Body::from(format!(r#"{{"limit":"{marker}"}}"#)))
                .expect("request"),
        )
        .await
        .expect("response");
    assert_eq!(response.status(), StatusCode::BAD_REQUEST);
    let bytes = response
        .into_body()
        .collect()
        .await
        .expect("body")
        .to_bytes();
    let body: serde_json::Value = serde_json::from_slice(&bytes).expect("json");
    assert_eq!(body["code"], "VALIDATION_ERROR");
    assert_eq!(body["field"], "body");
    assert!(!body.to_string().contains(marker));

    let log = output.0.lock().expect("lock log");
    let log = std::str::from_utf8(&log).expect("log is UTF-8");
    assert!(log.contains("middleware.error.client"), "{log}");
    assert!(log.contains("JSON body does not match"), "{log}");
    assert!(!log.contains(marker), "{log}");
}

#[derive(Clone, Default)]
struct LogBuffer(Arc<Mutex<Vec<u8>>>);

impl io::Write for LogBuffer {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        self.0.lock().expect("lock log").write(buf)
    }

    fn flush(&mut self) -> io::Result<()> {
        Ok(())
    }
}
