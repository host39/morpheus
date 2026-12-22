use std::sync::Arc;

use morpheus_core::{RecordService, ReportService};
use morpheus_database::DbPool;

use crate::config::AppConfig;

/// Shared state handed to every handler via `State<AppState>`.
#[derive(Clone)]
pub struct AppState {
    pub config: Arc<AppConfig>,
    pub db: DbPool,
    pub records: Arc<RecordService>,
    pub reports: Arc<ReportService>,
}
