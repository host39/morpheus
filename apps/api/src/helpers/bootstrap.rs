//! The composition root: prepares the schema, then builds sign-in, the services and the app.

use std::sync::Arc;
use std::time::Duration;

use axum::Router;
use morpheus_core::BoxError;
use morpheus_database::operations::migrate;
use morpheus_database::{DbPool, Env, SqlxRecordRepository};
use morpheus_logger::LoggerOptions;
use rsauth::{AuthConfig, RsAuth};

use crate::config::AppConfig;
use crate::{AppDependencies, create_app};

/// How often expired sessions and old failed sign-ins are deleted.
const PURGE_INTERVAL: Duration = Duration::from_secs(60 * 60);

/// The settings of RSAuth. Two of them are on unless they are turned off: access tokens, because an
/// assistant gets in only with one that a person made for it, and the vault, which keeps the locked
/// keys of the accounts that turn on encryption.
fn parse_auth(env: &Env) -> Result<AuthConfig, BoxError> {
    let mut variables = env.vars().clone();
    for name in ["AUTH_ACCESS_TOKENS", "AUTH_VAULT"] {
        variables
            .entry(name.to_owned())
            .or_insert_with(|| "true".to_owned());
    }
    Ok(AuthConfig::parse(&variables)?)
}

pub struct ApiContext {
    pub config: AppConfig,
    pub app: Router,
    pub db: DbPool,
    pub auth: RsAuth,
}

impl ApiContext {
    /// Builds the context from the process environment. Must run inside a Tokio runtime.
    pub async fn create() -> Result<Self, BoxError> {
        // An error only means that a provider is installed already.
        let _ = rustls::crypto::aws_lc_rs::default_provider().install_default();
        let env = Env::load();
        let config = AppConfig::parse(&env)?;
        morpheus_logger::init(LoggerOptions {
            environment: config.environment,
            level: config.log_level,
        })?;

        let db = morpheus_database::create_pool(&config.db);
        migrate::prepare(&db, config.auto_migrate).await?;
        let auth = RsAuth::builder()
            .pool(db.clone())
            .config(parse_auth(&env)?)
            .build()
            .await?;
        let app = create_app(AppDependencies {
            config: config.clone(),
            db: db.clone(),
            auth: auth.clone(),
            records: Arc::new(SqlxRecordRepository::new(db.clone())),
        });
        Ok(Self {
            config,
            app,
            db,
            auth,
        })
    }

    /// Deletes expired sessions and old failed sign-ins for as long as the server runs.
    pub fn purge_hourly(&self) {
        let service = self.auth.service().clone();
        tokio::spawn(async move {
            let mut hourly = tokio::time::interval(PURGE_INTERVAL);
            loop {
                hourly.tick().await;
                if let Err(error) = service.purge().await {
                    tracing::warn!(error = %error, "api.auth.purge-failed");
                }
            }
        });
    }
}
