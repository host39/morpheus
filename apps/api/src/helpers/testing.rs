//! Helpers for tests of the whole app. Accounts live in the memory of RSAuth's test storage, or in
//! PostgreSQL for tests that look at records.

use std::collections::HashMap;
use std::sync::Arc;
use std::time::Duration;

use axum::Router;
use axum::body::Body;
use axum::http::{HeaderMap, Request, StatusCode};
use http_body_util::BodyExt;
use morpheus_core::{Environment, LogLevel};
use morpheus_database::{DbConfig, DbPool, DbSsl, SqlxRecordRepository};
use rsauth::base64url::{decode, encode};
use rsauth::opaque::{Login, Registration, Server, generate_setup};
use rsauth::testing::Fakes;
use rsauth::vault::{Keys, OsRandom, RecoveryKey, new_id};
use rsauth::{AuthConfig, RsAuth, bind_to_server};
use serde_json::{Value, json};
use tower::ServiceExt;

use crate::config::AppConfig;
use crate::helpers::secrets::create_secrets;
use crate::{AppDependencies, create_app};

/// Where people open the server.
pub const SERVER: &str = "https://morpheus.example.com";
pub const SETUP_TOKEN: &str = "a-long-enough-setup-token";
pub const PASSWORD: &str = "correct horse battery";

/// Local config whose database is unreachable (port 1), so readiness reports `down`.
pub fn config() -> AppConfig {
    AppConfig {
        environment: Environment::Local,
        host: "127.0.0.1".to_owned(),
        port: 3000,
        log_level: LogLevel::Error,
        auto_migrate: false,
        cors_allowed_origins: Vec::new(),
        web_dir: None,
        db: DbConfig {
            host: "127.0.0.1".to_owned(),
            port: 1,
            database: "test".to_owned(),
            username: "postgres".to_owned(),
            password: "postgres".to_owned(),
            ssl: DbSsl::Disabled,
            pool_max: 1,
            connection_timeout: Duration::from_millis(500),
        },
    }
}

/// The app without a database.
pub async fn app() -> Router {
    app_with(config()).await
}

pub async fn app_with(config: AppConfig) -> Router {
    let settings = AuthConfig::builder()
        .public_url(SERVER)
        .setup_token(SETUP_TOKEN)
        .opaque_setup(generate_setup())
        .build()
        .expect("valid auth config");
    let auth = RsAuth::builder()
        .ports(Fakes::new().ports().opaque(Arc::new(Server::new())))
        .config(settings)
        .build()
        .await
        .expect("built");
    let db = morpheus_database::create_pool(&config.db);
    create(config, db, auth)
}

/// The app on a migrated database, with open registration.
pub async fn app_on(db: DbPool) -> Router {
    let mut variables: HashMap<String, String> = create_secrets()
        .expect("random bytes")
        .lines()
        .filter_map(|line| line.split_once('='))
        .map(|(name, value)| (name.to_owned(), value.to_owned()))
        .collect();
    variables.insert("AUTH_PUBLIC_URL".to_owned(), SERVER.to_owned());
    variables.insert("AUTH_SETUP_TOKEN".to_owned(), SETUP_TOKEN.to_owned());
    variables.insert("AUTH_REGISTRATION".to_owned(), "open".to_owned());
    variables.insert("AUTH_ACCESS_TOKENS".to_owned(), "true".to_owned());
    variables.insert("AUTH_VAULT".to_owned(), "true".to_owned());
    let settings = AuthConfig::parse(&variables).expect("valid auth config");
    let auth = RsAuth::builder()
        .pool(db.clone())
        .config(settings)
        .build()
        .await
        .expect("built");
    create(config(), db, auth)
}

fn create(config: AppConfig, db: DbPool, auth: RsAuth) -> Router {
    create_app(AppDependencies {
        config,
        db: db.clone(),
        auth,
        records: Arc::new(SqlxRecordRepository::new(db)),
    })
}

pub struct TestResponse {
    pub status: StatusCode,
    pub headers: HeaderMap,
    pub text: String,
    /// Null when the answer is not JSON.
    pub body: Value,
}

pub async fn send(app: Router, request: Request<Body>) -> TestResponse {
    let response = app.oneshot(request).await.expect("infallible router");
    let status = response.status();
    let headers = response.headers().clone();
    let bytes = response
        .into_body()
        .collect()
        .await
        .expect("body")
        .to_bytes();
    TestResponse {
        status,
        headers,
        text: String::from_utf8_lossy(&bytes).into_owned(),
        body: serde_json::from_slice(&bytes).unwrap_or(Value::Null),
    }
}

pub async fn get(app: Router, uri: &str) -> TestResponse {
    let request = Request::builder()
        .uri(uri)
        .body(Body::empty())
        .expect("request");
    send(app, request).await
}

/// One signed-in device.
#[derive(Clone)]
pub struct Device {
    app: Router,
    token: String,
}

impl Device {
    /// Creates an account with the client side of OPAQUE, as the phone does.
    pub async fn sign_up(app: &Router, username: &str) -> Self {
        let (registration, request) = Registration::start(PASSWORD).expect("starts");
        let started = Self::post(
            app,
            "/api/auth/opaque/register/start",
            &json!({ "username": username, "registrationRequest": encode(&request) }),
        )
        .await;
        let answer = started["registrationResponse"]
            .as_str()
            .and_then(decode)
            .expect("registration response");
        let registered = registration.finish(PASSWORD, &answer).expect("finishes");
        let finished = Self::post(
            app,
            "/api/auth/opaque/register/finish",
            &json!({
                "registration": started["registration"],
                "displayName": username,
                "setupToken": SETUP_TOKEN,
                "registrationRecord": encode(&registered.upload),
            }),
        )
        .await;
        Self {
            app: app.clone(),
            token: finished["token"].as_str().expect("token").to_owned(),
        }
    }

    /// Another device of an existing account.
    pub async fn sign_in(app: &Router, username: &str) -> Self {
        let (login, request) = Login::start(PASSWORD).expect("starts");
        let started = Self::post(
            app,
            "/api/auth/opaque/login/start",
            &json!({ "username": username, "credentialRequest": encode(&request) }),
        )
        .await;
        let answer = started["credentialResponse"]
            .as_str()
            .and_then(decode)
            .expect("credential response");
        let finished = login.finish(PASSWORD, &answer).expect("finishes");
        let session = Self::post(
            app,
            "/api/auth/opaque/login/finish",
            &json!({
                "login": started["login"],
                "credentialFinalization": encode(&finished.finalization),
                "serverProof": bind_to_server(SERVER, &encode(&finished.session_key)),
            }),
        )
        .await;
        Self {
            app: app.clone(),
            token: session["token"].as_str().expect("token").to_owned(),
        }
    }

    async fn post(app: &Router, uri: &str, body: &Value) -> Value {
        let request = Request::post(uri)
            .header("content-type", "application/json")
            .body(Body::from(body.to_string()))
            .expect("request");
        let mut response = send(app.clone(), request).await;
        assert!(response.status.is_success(), "{uri}: {}", response.text);
        response.body["data"].take()
    }

    pub async fn call(&self, method: &str, uri: &str, body: Option<&Value>) -> TestResponse {
        let body = body.map_or_else(Body::empty, |body| Body::from(body.to_string()));
        self.send(method, uri, body).await
    }

    pub async fn send(&self, method: &str, uri: &str, body: Body) -> TestResponse {
        let request = Request::builder()
            .method(method)
            .uri(uri)
            .header("authorization", format!("Bearer {}", self.token))
            .header("content-type", "application/json")
            .header("host", "morpheus.example.com")
            .header("accept", "application/json, text/event-stream")
            .body(body)
            .expect("request");
        send(self.app.clone(), request).await
    }

    /// Turns encryption on as a phone does. The account has nothing stored yet.
    pub async fn encrypt(&self) -> Keys {
        self.encrypt_with(&RecoveryKey::generate(&mut OsRandom))
            .await
    }

    pub async fn encrypt_with(&self, recovery_key: &RecoveryKey) -> Keys {
        let keys = Keys::generate(&mut OsRandom);
        let slot = keys
            .recovery(
                &mut OsRandom,
                &new_id(&mut OsRandom),
                "Recovery Key",
                recovery_key,
            )
            .expect("wrapped");
        let vault = keys.create(vec![slot], 1).expect("sealed");
        let vault = serde_json::to_value(vault).expect("json");
        let created = self.call("POST", "/api/auth/vault", Some(&vault)).await;
        assert!(created.status.is_success(), "{}", created.text);
        keys
    }

    /// The same calls with an access token that can read, and the id to revoke it.
    pub async fn create_access_token(&self) -> (Self, String) {
        let body = json!({ "name": "Assistant", "scopes": ["read"], "expiresInDays": 30 });
        let mut created = self.call("POST", "/api/auth/tokens", Some(&body)).await;
        assert!(created.status.is_success(), "{}", created.text);
        let created = created.body["data"].take();
        let assistant = Self {
            app: self.app.clone(),
            token: created["token"].as_str().expect("token").to_owned(),
        };
        let id = created["accessToken"]["id"].as_str().unwrap_or_default();
        (assistant, id.to_owned())
    }

    pub async fn get(&self, uri: &str) -> TestResponse {
        self.call("GET", uri, None).await
    }

    pub async fn sync(&self, cursor: Option<&str>, changes: &[Value]) -> TestResponse {
        let body = json!({ "cursor": cursor, "changes": changes });
        self.call("POST", "/api/v1/sync", Some(&body)).await
    }
}
