//! API configuration parsed from environment variables. See `docs/server.md`.

use std::path::PathBuf;

use morpheus_core::{Environment, LogLevel};
use morpheus_database::{DbConfig, Env, EnvError, EnvParser};
use morpheus_middleware::origin;

/// The setup token of `.env.sample`, which everyone can read.
const SAMPLE_SETUP_TOKEN: &str = "local-setup-token-change-me";

#[derive(Clone, Debug, Eq, PartialEq)]
pub struct AppConfig {
    pub environment: Environment,
    pub host: String,
    pub port: u16,
    pub log_level: LogLevel,
    pub auto_migrate: bool,
    /// Exact origins browsers may call the API from, besides localhost in `local`.
    pub cors_allowed_origins: Vec<String>,
    /// The built web app (`apps/web/dist`). Without it the server only has its API.
    pub web_dir: Option<PathBuf>,
    pub db: DbConfig,
}

impl AppConfig {
    pub fn parse(env: &Env) -> Result<Self, EnvError> {
        let mut parser = EnvParser::new(env);
        let environment = parser.parse::<Environment>("ENVIRONMENT");
        let host = parser
            .optional("HOST")
            .unwrap_or_else(|| "127.0.0.1".to_owned());
        let port = parser.parse_or::<u16>("PORT", 3000);
        let log_level = parser.parse_or("LOG_LEVEL", LogLevel::Info);
        let auto_migrate = parser.parse_or("AUTO_MIGRATE", true);
        let cors_entries = parser
            .optional("CORS_ALLOWED_ORIGINS")
            .map(|value| comma_list(&value))
            .unwrap_or_default();
        let cors_allowed_origins: Vec<String> = cors_entries
            .iter()
            .filter_map(|entry| origin(entry))
            .collect();

        let web_dir = parser.optional("WEB_DIR").map(PathBuf::from);
        // Found at the start instead of with the first visitor.
        if web_dir
            .as_ref()
            .is_some_and(|dir| !dir.join("index.html").is_file())
        {
            parser.reject("WEB_DIR");
        }

        if port == 0 {
            parser.reject("PORT");
        }
        // One bad entry refuses the whole list, so a typo never narrows or widens it unnoticed.
        if cors_allowed_origins.len() != cors_entries.len() {
            parser.reject("CORS_ALLOWED_ORIGINS");
        }
        // With a public token, a stranger could become the first administrator.
        if !environment.is_local()
            && parser.optional("AUTH_SETUP_TOKEN").as_deref() == Some(SAMPLE_SETUP_TOKEN)
        {
            parser.reject("AUTH_SETUP_TOKEN");
        }
        parser.finish("api.config.env.invalid")?;

        Ok(Self {
            environment,
            host,
            port,
            log_level,
            auto_migrate,
            cors_allowed_origins,
            web_dir,
            db: DbConfig::parse(env)?,
        })
    }
}

fn comma_list(value: &str) -> Vec<String> {
    value
        .split(',')
        .map(str::trim)
        .filter(|entry| !entry.is_empty())
        .map(str::to_owned)
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    const DB: [(&str, &str); 5] = [
        ("DB_HOST", "localhost"),
        ("DB_PORT", "5432"),
        ("DB_NAME", "morpheus"),
        ("DB_USER", "postgres"),
        ("DB_PASSWORD", "postgres"),
    ];

    fn env(extra: &[(&str, &str)]) -> Env {
        DB.iter()
            .chain(extra)
            .map(|(name, value)| ((*name).to_owned(), (*value).to_owned()))
            .collect()
    }

    #[test]
    fn refuses_the_sample_setup_token_outside_local() {
        let parse = |environment| {
            AppConfig::parse(&env(&[
                ("ENVIRONMENT", environment),
                ("AUTH_SETUP_TOKEN", SAMPLE_SETUP_TOKEN),
            ]))
        };
        assert!(parse("local").is_ok());
        assert_eq!(
            parse("production").expect_err("refused").fields,
            ["AUTH_SETUP_TOKEN"]
        );
        let sample = include_str!("../../.env.sample");
        assert!(sample.contains(&format!("AUTH_SETUP_TOKEN={SAMPLE_SETUP_TOKEN}\n")));
    }

    #[test]
    fn applies_defaults() {
        let config = AppConfig::parse(&env(&[("ENVIRONMENT", "local")])).expect("valid");
        assert_eq!(config.host, "127.0.0.1");
        assert_eq!(config.port, 3000);
        assert_eq!(config.log_level, LogLevel::Info);
        assert!(config.auto_migrate);
        assert!(config.cors_allowed_origins.is_empty());
    }

    #[test]
    fn parses_auto_migrate() {
        let parse = |value| {
            AppConfig::parse(&env(&[
                ("ENVIRONMENT", "production"),
                ("AUTO_MIGRATE", value),
            ]))
        };
        assert!(parse("true").expect("enabled").auto_migrate);
        assert!(!parse("false").expect("manual mode").auto_migrate);
        assert_eq!(
            parse("never").expect_err("invalid").fields,
            ["AUTO_MIGRATE"]
        );
    }

    #[test]
    fn reports_invalid_values() {
        let error = AppConfig::parse(&env(&[
            ("ENVIRONMENT", "qa"),
            ("PORT", "http"),
            ("LOG_LEVEL", "loud"),
        ]))
        .expect_err("invalid");
        assert_eq!(error.fields, vec!["ENVIRONMENT", "PORT", "LOG_LEVEL"]);
    }

    #[test]
    fn refuses_a_folder_without_the_web_app() {
        let error = AppConfig::parse(&env(&[
            ("ENVIRONMENT", "local"),
            ("WEB_DIR", "/nonexistent"),
        ]))
        .expect_err("refused");
        assert_eq!(error.fields, ["WEB_DIR"]);
    }

    #[test]
    fn splits_cors_origins() {
        let config = AppConfig::parse(&env(&[
            ("ENVIRONMENT", "local"),
            (
                "CORS_ALLOWED_ORIGINS",
                "https://app.example.com, tauri://localhost,",
            ),
        ]))
        .expect("valid");
        assert_eq!(
            config.cors_allowed_origins,
            vec!["https://app.example.com", "tauri://localhost"]
        );
    }

    #[test]
    fn refuses_cors_entries_that_are_not_origins() {
        let error = AppConfig::parse(&env(&[
            ("ENVIRONMENT", "local"),
            (
                "CORS_ALLOWED_ORIGINS",
                "https://app.example.com,.example.org",
            ),
        ]))
        .expect_err("refused");
        assert_eq!(error.fields, vec!["CORS_ALLOWED_ORIGINS"]);
    }
}
