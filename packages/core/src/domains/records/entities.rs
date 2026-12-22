use std::fmt;
use std::str::FromStr;

use jiff::civil::Date;
use morpheus_records::{Kind, Night, Record};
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
    /// Whether records are left that the current key did not encrypt.
    pub outdated: bool,
}

/// Everything in an account but its recordings, a page at a time.
#[derive(Clone, Debug, PartialEq)]
pub struct RecordPage {
    pub cursor: Cursor,
    /// Changes after the cursor of the request, the oldest first.
    pub records: Vec<Record>,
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
