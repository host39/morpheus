use std::collections::{BTreeMap, BTreeSet};

use morpheus_records::{Body, Kind};
use rsauth::base64url;
use serde::{Deserialize, Serialize};
use serde_json::value::RawValue;
use sha2::{Digest as _, Sha256};
use uuid::Uuid;

use crate::encryption::Encryption;
use crate::error::ClientError;
use crate::phone::Phone;

pub(crate) type Key = (Kind, Uuid);

/// Stands for the content of a record. `None` stands for no record.
pub(crate) type Digest = Option<String>;

/// Recordings never change, so it is enough to know that there is one.
const RECORDING: &str = "recording";

pub(crate) fn digest(body: &Body) -> Result<String, ClientError> {
    if body.kind() == Kind::Recording {
        return Ok(RECORDING.to_owned());
    }
    let text = serde_json::to_vec(body).map_err(|_| ClientError::NotUnderstood)?;
    Ok(base64url::encode(&Sha256::digest(text)[..16]))
}

pub(crate) fn recording_digest() -> Digest {
    Some(RECORDING.to_owned())
}

/// What the server is known to hold.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct Exchanged {
    pub revision: i64,
    pub digest: Digest,
}

/// A record of the server that the phone did not take over, because it holds something else.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct Refused {
    pub revision: i64,
    pub body: Option<Body>,
}

/// What the phone remembers between two syncs. Every exchange can be repeated, so losing this
/// costs a comparison of all records and nothing else.
#[derive(Debug, Default)]
pub(crate) struct State {
    pub cursor: Option<String>,
    pub exchanged: BTreeMap<Key, Exchanged>,
    pub conflicts: BTreeMap<Key, Refused>,
    /// Records of the server that no key of this phone opens.
    pub unreadable: BTreeSet<Key>,
    pub encryption: Encryption,
    /// The key that may already have reached the server in a failed change to server access.
    pub server_copy_pending: Option<String>,
    /// There are records to re-encrypt after changing the account's data key.
    pub reencrypting: bool,
    /// The key that encrypts every record since a sync with it completed its conversion.
    pub settled: Option<String>,
}

#[derive(Serialize, Deserialize)]
struct Saved {
    cursor: Option<String>,
    exchanged: Vec<(Kind, Uuid, i64, Digest)>,
    conflicts: Vec<(Kind, Uuid, i64, Option<Box<RawValue>>)>,
    unreadable: BTreeSet<Key>,
    encryption: Encryption,
    server_copy_pending: Option<String>,
    #[serde(default)]
    reencrypting: bool,
    settled: Option<String>,
}

impl State {
    pub(crate) fn load(phone: &dyn Phone) -> Result<Self, ClientError> {
        match phone.load_state()? {
            Some(text) => Self::read(&text).ok_or_else(|| ClientError::Untrusted {
                reason: "This device could not read its saved sync state. Sync is paused."
                    .to_owned(),
            }),
            None => Ok(Self::default()),
        }
    }

    pub(crate) fn save(&self, phone: &dyn Phone) -> Result<(), ClientError> {
        let saved = Saved {
            cursor: self.cursor.clone(),
            exchanged: self
                .exchanged
                .iter()
                .map(|((kind, id), held)| (*kind, *id, held.revision, held.digest.clone()))
                .collect(),
            conflicts: self
                .conflicts
                .iter()
                .map(|((kind, id), refused)| {
                    let body = refused.body.as_ref().map(serde_json::value::to_raw_value);
                    Ok((*kind, *id, refused.revision, body.transpose()?))
                })
                .collect::<Result<_, serde_json::Error>>()
                .map_err(|_| ClientError::NotUnderstood)?,
            unreadable: self.unreadable.clone(),
            encryption: self.encryption,
            server_copy_pending: self.server_copy_pending.clone(),
            reencrypting: self.reencrypting,
            settled: self.settled.clone(),
        };
        let text = serde_json::to_string(&saved).map_err(|_| ClientError::NotUnderstood)?;
        Ok(phone.save_state(text)?)
    }

    fn read(text: &str) -> Option<Self> {
        let saved: Saved = serde_json::from_str(text).ok()?;
        let conflicts = saved
            .conflicts
            .into_iter()
            .map(|(kind, id, revision, body)| {
                let body = body
                    .map(|body| Body::read(kind, body.get()))
                    .transpose()
                    .ok()?;
                Some(((kind, id), Refused { revision, body }))
            })
            .collect::<Option<_>>()?;
        Some(Self {
            cursor: saved.cursor,
            exchanged: saved
                .exchanged
                .into_iter()
                .map(|(kind, id, revision, digest)| ((kind, id), Exchanged { revision, digest }))
                .collect(),
            conflicts,
            unreadable: saved.unreadable,
            encryption: saved.encryption,
            server_copy_pending: saved.server_copy_pending,
            reencrypting: saved.reencrypting,
            settled: saved.settled,
        })
    }

    /// Forgets the records of the server, but not what is known about its vault.
    pub(crate) fn start_over(&mut self) {
        *self = Self {
            encryption: self.encryption,
            server_copy_pending: self.server_copy_pending.clone(),
            reencrypting: self.reencrypting,
            settled: self.settled.take(),
            ..Self::default()
        };
    }

    /// Digest of what the server is known to hold.
    pub(crate) fn server_digest(&self, key: Key) -> Option<&str> {
        self.exchanged.get(&key)?.digest.as_deref()
    }
}
