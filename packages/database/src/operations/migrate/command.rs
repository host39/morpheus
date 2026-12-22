use std::process::ExitCode;

use morpheus_core::BoxError;

use crate::config::{connect_options, pool_options};
use crate::operations::{migrate, start};
use crate::{DbConfig, Env};

/// The `migrate` command of the server.
pub async fn execute() -> ExitCode {
    let env = Env::load();
    if let Err(error) = start(&env) {
        #[expect(
            clippy::print_stderr,
            reason = "the logger is not installed yet, so stderr is the only output"
        )]
        {
            eprintln!("database.migrate.start.failed {error}");
        }
        return ExitCode::FAILURE;
    }

    match run(&env).await {
        Ok(()) => ExitCode::SUCCESS,
        Err(error) => {
            tracing::error!(error = %error, source = ?error.source(), "database.migrate.failed");
            ExitCode::FAILURE
        }
    }
}

async fn run(env: &Env) -> Result<(), BoxError> {
    let config = DbConfig::parse(env)?;
    let pool = pool_options(&config)
        .max_connections(1)
        .connect_with(connect_options(&config))
        .await?;

    let result = migrate::prepare(&pool, true).await;

    pool.close().await;
    result
}
