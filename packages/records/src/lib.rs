//! What a phone keeps and a server copies, one record at a time (`docs/sync.md`).
//!
//! Every value names its unit. Moments are UTC milliseconds, and times inside a night are
//! milliseconds since its start. The crate does no IO, so both sides apply the same rules.

// Crates that export functions to Kotlin find the conversion of ids through this name.
#[cfg(feature = "uniffi")]
pub use uuid::Uuid;

mod alarm;
mod limits;
mod merge;
mod night;
mod record;
mod sealed;
mod settings;

pub use alarm::{Alarm, Challenge, ChallengeUse, Difficulty, Outcome, Ring, Weekday};
pub use limits::Invalid;
pub use merge::{Change, Decision, decide};
pub use night::{Night, Tag, VersionedRecording};
pub use record::{Body, ExportLine, Kind, ReadError, Record, SETTINGS_ID};
pub use sealed::{Content, OpenError, keys_with_retired};
pub use settings::{Graph, Lullaby, LullabySound, Settings};

#[cfg(feature = "uniffi")]
uniffi::setup_scaffolding!();

// Kotlin sees an id as text.
#[cfg(feature = "uniffi")]
uniffi::custom_type!(Uuid, String, {
    remote,
    lower: |id| id.to_string(),
    try_lift: |text| Ok(Uuid::parse_str(&text)?),
});
