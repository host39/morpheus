use std::fmt;
use std::str::FromStr;

use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::{
    alarm::{Alarm, Ring},
    limits::Invalid,
    night::{Night, VersionedRecording},
    sealed::Content,
    settings::Settings,
};

/// Id of the settings, because an account has only one of them.
pub const SETTINGS_ID: Uuid = Uuid::nil();

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
pub enum Kind {
    Night,
    /// The sensor readings of the night with the same id.
    Recording,
    Alarm,
    Ring,
    Settings,
}

impl Kind {
    pub const ALL: [Self; 5] = [
        Self::Night,
        Self::Recording,
        Self::Alarm,
        Self::Ring,
        Self::Settings,
    ];

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Night => "night",
            Self::Recording => "recording",
            Self::Alarm => "alarm",
            Self::Ring => "ring",
            Self::Settings => "settings",
        }
    }
}

impl fmt::Display for Kind {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter.write_str(self.as_str())
    }
}

impl FromStr for Kind {
    type Err = String;

    fn from_str(name: &str) -> Result<Self, Self::Err> {
        Self::ALL
            .into_iter()
            .find(|kind| kind.as_str() == name)
            .ok_or_else(|| format!("unknown kind of record: {name}"))
    }
}

/// The content of a record, written as the plain JSON object of its kind.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(untagged)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
pub enum Body {
    Night(Night),
    Recording(VersionedRecording),
    Alarm(Alarm),
    Ring(Ring),
    Settings(Settings),
}

#[derive(Debug, thiserror::Error)]
pub enum ReadError {
    #[error("the record must be encrypted")]
    Unsealed,
    #[error(transparent)]
    Json(#[from] serde_json::Error),
    #[error(transparent)]
    Invalid(#[from] Invalid),
}

impl Body {
    /// Reads a body from another device. An unknown field is an error, because dropping it would
    /// lose what a newer app stored.
    pub fn read(kind: Kind, json: &str) -> Result<Self, ReadError> {
        let body = match kind {
            Kind::Night => Self::Night(serde_json::from_str(json)?),
            Kind::Recording => Self::Recording(serde_json::from_str(json)?),
            Kind::Alarm => Self::Alarm(serde_json::from_str(json)?),
            Kind::Ring => Self::Ring(serde_json::from_str(json)?),
            Kind::Settings => Self::Settings(serde_json::from_str(json)?),
        };
        body.check()?;
        Ok(body)
    }

    pub fn kind(&self) -> Kind {
        match self {
            Self::Night(_) => Kind::Night,
            Self::Recording(_) => Kind::Recording,
            Self::Alarm(_) => Kind::Alarm,
            Self::Ring(_) => Kind::Ring,
            Self::Settings(_) => Kind::Settings,
        }
    }

    /// Whether a server and other devices would accept this.
    pub fn check(&self) -> Result<(), Invalid> {
        match self {
            Self::Night(night) => night.check(),
            Self::Recording(recording) => recording.check(),
            Self::Alarm(alarm) => alarm.check(),
            Self::Ring(ring) => ring.check(),
            Self::Settings(settings) => settings.check(),
        }
    }
}

/// A record as the server holds it.
#[derive(Debug, Clone, PartialEq)]
pub struct Record {
    pub kind: Kind,
    pub id: Uuid,
    /// Grows with every change in the account.
    pub revision: i64,
    /// `None` marks a deleted record, so that every device learns about it.
    pub body: Option<Content>,
}

/// One line of an export, which any account can take in as a change.
#[derive(Debug, Serialize)]
pub struct ExportLine<Body> {
    pub kind: Kind,
    pub id: Uuid,
    pub body: Body,
}
