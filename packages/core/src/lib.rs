//! Domain layer: entities, services, repository ports, and shared errors.
//!
//! This crate must not depend on HTTP, database, or logging implementations.

pub mod domains;
pub mod ports;
pub mod shared;

pub use crate::domains::records::{
    Accepted, Cursor, MAX_CHANGES, MAX_PULL, NightEntry, RecordPage, RecordReader,
    RecordRepository, RecordService, RecordSnapshot, SyncResult,
};
pub use crate::domains::reports::{
    Account, AlarmHistory, DEFAULT_GOAL_MINUTES, MAX_ALARM_DAYS, MAX_FOUND, MAX_LISTED_DAYS,
    MAX_TREND_DAYS, MeasuredNight, NightDetail, NightOverview, NightPage, ReportService, Trends,
    find_zone,
};
pub use crate::ports::logger::LogLevel;
pub use crate::shared::errors::{BoxError, Context, DomainError, DomainResult};
pub use crate::shared::types::Environment;
