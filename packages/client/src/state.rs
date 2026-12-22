use std::collections::BTreeMap;

use morpheus_records::{Body, Kind};
use rsauth::base64url;
use serde::{Deserialize, Serialize};
use serde_json::value::RawValue;
use sha2::{Digest as _, Sha256};
use uuid::Uuid;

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
}

#[derive(Serialize, Deserialize)]
struct Saved {
    cursor: Option<String>,
    exchanged: Vec<(Kind, Uuid, i64, Digest)>,
    conflicts: Vec<(Kind, Uuid, i64, Option<Box<RawValue>>)>,
}

impl State {
    pub(crate) fn load(phone: &dyn Phone) -> Result<Self, ClientError> {
        Ok(phone
            .load_state()?
            .and_then(|text| Self::read(&text))
            .unwrap_or_default())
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
        })
    }

    /// Digest of what the server is known to hold.
    pub(crate) fn server_digest(&self, key: Key) -> Option<&str> {
        self.exchanged.get(&key)?.digest.as_deref()
    }
}
