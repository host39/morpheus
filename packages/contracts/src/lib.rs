//! Requests and answers of the API. Names are camelCase in JSON. The records inside them come from
//! `morpheus-records`, which the phone uses too.

pub mod envelopes;
pub mod error;
pub mod health;
pub mod records;

pub use crate::envelopes::{DetailsResponse, ListResponse};
pub use crate::error::ErrorResponse;
pub use crate::health::{HealthResponse, ReadyResponse, RootResponse};
pub use crate::records::{
    AcceptedChange, NightDetails, NightSummary, RecordChange, RecordState, SyncRequest,
    SyncResponse,
};
