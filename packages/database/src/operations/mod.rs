//! Database operations for API startup and the one-shot migration command.

pub mod migrate;

use morpheus_core::{BoxError, Environment, LogLevel};
use morpheus_logger::LoggerOptions;

use crate::env::{Env, EnvParser};

/// Parses `ENVIRONMENT` and `LOG_LEVEL` and installs the logger for a one-shot binary.
pub fn start(env: &Env) -> Result<Environment, BoxError> {
    let mut parser = EnvParser::new(env);
    let environment = parser.parse::<Environment>("ENVIRONMENT");
    let level = parser.parse_or("LOG_LEVEL", LogLevel::Info);
    parser.finish("database.env.invalid")?;
    morpheus_logger::init(LoggerOptions { environment, level })?;
    Ok(environment)
}
