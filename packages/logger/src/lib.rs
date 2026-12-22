//! Logger implementations.
//!
//! Every crate logs through the `tracing` macros with a dotted key as the message and structured
//! fields for context:
//!
//! ```
//! tracing::info!(port = 3000, "api.server.listening");
//! ```
//!
//! [`init`] installs the global subscriber once per process: a compact human-readable format for
//! `ENVIRONMENT=local` and one JSON object per line everywhere else.

use morpheus_core::{Environment, LogLevel};
use tracing::level_filters::LevelFilter;
use tracing_subscriber::filter::Targets;
use tracing_subscriber::prelude::*;

#[derive(Clone, Copy, Debug)]
pub struct LoggerOptions {
    pub environment: Environment,
    pub level: LogLevel,
}

#[derive(Debug, thiserror::Error)]
pub enum LoggerError {
    #[error("logger.init.failed")]
    Init(#[source] Box<dyn std::error::Error + Send + Sync>),
}

/// Installs the global subscriber. Fails if one is already installed.
pub fn init(options: LoggerOptions) -> Result<(), LoggerError> {
    let lines = tracing_subscriber::fmt::layer().with_writer(std::io::stdout);
    let lines = if options.environment.is_local() {
        lines.compact().with_target(false).boxed()
    } else {
        lines
            .json()
            .flatten_event(true)
            .with_current_span(false)
            .with_span_list(false)
            .boxed()
    };
    tracing_subscriber::registry()
        .with(lines.with_filter(select(options.level)))
        .try_init()
        .map_err(|error| LoggerError::Init(error.into()))
}

/// The MCP library writes whole answers to its log, and those are somebody's nights.
fn select(level: LogLevel) -> Targets {
    let level = level_filter(level);
    Targets::new()
        .with_default(level)
        .with_target("rmcp", level.min(LevelFilter::WARN))
}

fn level_filter(level: LogLevel) -> LevelFilter {
    match level {
        LogLevel::Debug => LevelFilter::DEBUG,
        LogLevel::Info => LevelFilter::INFO,
        LogLevel::Warn => LevelFilter::WARN,
        LogLevel::Error => LevelFilter::ERROR,
    }
}

#[cfg(test)]
mod tests {
    use tracing::Level;

    use super::*;

    #[test]
    fn maps_levels() {
        assert_eq!(level_filter(LogLevel::Warn), LevelFilter::WARN);
    }

    #[test]
    fn answers_to_assistants_stay_out_of_the_log() {
        let targets = select(LogLevel::Debug);
        assert!(targets.would_enable("morpheus_api::mcp", &Level::DEBUG));
        assert!(!targets.would_enable("rmcp::service", &Level::INFO));
        assert!(targets.would_enable("rmcp::service", &Level::WARN));
        assert!(!select(LogLevel::Error).would_enable("rmcp::service", &Level::WARN));
    }

    #[test]
    fn refuses_a_second_subscriber() {
        let options = LoggerOptions {
            environment: Environment::Production,
            level: LogLevel::Error,
        };
        let _ = init(options);
        assert!(init(options).is_err());
    }
}
