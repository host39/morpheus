//! The copy of the records that phones keep on the server (`docs/sync.md`).

mod entities;
mod repository;
mod service;

pub use crate::domains::records::entities::{Accepted, Cursor, NightEntry, SyncResult};
pub use crate::domains::records::repository::RecordRepository;
pub use crate::domains::records::service::{MAX_CHANGES, MAX_PULL, RecordService};
