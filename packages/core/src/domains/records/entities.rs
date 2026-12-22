use std::fmt;
use std::str::FromStr;

use jiff::civil::Date;
use morpheus_domain::{NightAnalysis, SoundReport};
use morpheus_records::{Kind, Night, Record, VersionedRecording};
use uuid::Uuid;

/// How far a device has read the changes of its account.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct Cursor {
    /// Names one history of the account. A cleared or restored account starts another one, in
    /// which the revisions of the old one mean nothing.
    pub history: Uuid,
    pub revision: i64,
}

impl fmt::Display for Cursor {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(formatter, "{}.{}", self.history.simple(), self.revision)
    }
}

impl FromStr for Cursor {
    type Err = ();

    fn from_str(text: &str) -> Result<Self, Self::Err> {
        let (history, revision) = text.split_once('.').ok_or(())?;
        Ok(Self {
            history: Uuid::try_parse(history).map_err(drop)?,
            revision: revision.parse().map_err(drop)?,
        })
    }
}

/// The revision that a record has after its change was taken.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct Accepted {
    pub kind: Kind,
    pub id: Uuid,
    pub revision: i64,
}

#[derive(Clone, Debug, PartialEq)]
pub struct SyncResult {
    pub cursor: Cursor,
    pub accepted: Vec<Accepted>,
    /// What the server holds in place of each change that it refused.
    pub conflicts: Vec<Record>,
    /// Changes of other devices, the oldest first.
    pub changes: Vec<Record>,
    pub more: bool,
}

#[derive(Clone, Debug, PartialEq)]
pub struct NightEntry {
    pub id: Uuid,
    pub revision: i64,
    pub night: Night,
}

impl NightEntry {
    pub fn day(&self) -> Date {
        self.night.day()
    }
}

/// A night with everything that the rules make of it. The estimates are calculated on each
/// request and never stored, so they always follow the latest rules and corrections.
#[derive(Clone, Debug, PartialEq)]
pub struct NightDetail {
    pub entry: NightEntry,
    /// Absent for a night without sensors, and until the phone has sent it.
    pub recording: Option<VersionedRecording>,
    /// Absent only while the recording of a tracked night is missing.
    pub analysis: Option<NightAnalysis>,
    pub sounds: Option<SoundReport>,
}
