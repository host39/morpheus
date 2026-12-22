//! Domain layer: entities, services, repository ports, and shared errors.
//!
//! This crate must not depend on HTTP, database, or logging implementations.

pub mod domains;
pub mod ports;
pub mod shared;

pub use crate::domains::records::{
    Accepted, Cursor, MAX_CHANGES, MAX_DAYS, MAX_PULL, NightDetail, NightEntry, RecordRepository,
    RecordService, SyncResult,
};
pub use crate::ports::logger::LogLevel;
pub use crate::shared::errors::{BoxError, Context, DomainError, DomainResult};
pub use crate::shared::types::Environment;
