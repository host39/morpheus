//! What a phone keeps and a server copies, one record at a time (`docs/sync.md`).
//!
//! Every value names its unit. Moments are UTC milliseconds, and times inside a night are
//! milliseconds since its start. The crate does no IO, so both sides apply the same rules.

mod alarm;
mod limits;
mod merge;
mod night;
mod record;
mod settings;

pub use alarm::{Alarm, Challenge, ChallengeUse, Difficulty, Outcome, Ring, Weekday};
pub use limits::Invalid;
pub use merge::{Change, Decision, decide};
pub use night::{Night, Recording};
pub use record::{Body, Kind, ReadError, Record, SETTINGS_ID};
pub use settings::{Graph, Lullaby, LullabySound, Settings};
