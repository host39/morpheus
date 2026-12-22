//! Requests and answers of the API. Names are camelCase in JSON. The records inside them come from
//! `morpheus-records`, which the phone uses too.

pub mod envelopes;
pub mod error;
pub mod health;
pub mod records;
pub mod reports;

pub use crate::envelopes::{DetailsResponse, ListResponse};
pub use crate::error::ErrorResponse;
pub use crate::health::{HealthResponse, ReadyResponse};
pub use crate::records::{
    AcceptedChange, OutdatedQuery, RecordChange, RecordState, RecordsQuery, RecordsResponse,
    SyncRequest, SyncResponse,
};
pub use crate::reports::{
    AccountDetails, NightDetails, NightEstimate, NightOverview, NightReport, Readings, RingDetails,
    TrendDetails, Versions,
};
