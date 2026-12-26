//! The copy of the records that phones keep on the server (`docs/sync.md`).

mod entities;
mod repository;
mod service;
mod snapshot;

pub use crate::domains::records::entities::{Accepted, Cursor, NightEntry, RecordPage, SyncResult};
pub use crate::domains::records::repository::{RecordReader, RecordRepository};
pub use crate::domains::records::service::{MAX_CHANGES, MAX_PULL, RecordService};
pub use crate::domains::records::snapshot::RecordSnapshot;
