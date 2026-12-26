use rsauth::vault::{Envelope, Keys, Random, RetiredKey, VaultError};
use serde::Serialize;
use uuid::Uuid;

use crate::{
    limits::require,
    record::{Body, Kind, ReadError, Record},
};

/// Part of every encryption, so that nothing else ever opens as a record.
const LABEL: &str = "morpheus/record/v1";

/// The envelope that a record holds on the wire and in storage.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(untagged)]
pub enum Content {
    Sealed(Envelope),
}

/// Why an encrypted record stays closed.
#[derive(Debug, thiserror::Error)]
pub enum OpenError {
    /// It was damaged or moved here from another record, or its key is another one.
    #[error(transparent)]
    Vault(#[from] VaultError),
    /// A device with the key wrote something that this version does not know.
    #[error(transparent)]
    Read(#[from] ReadError),
}

impl Content {
    /// Reads what another device wrote. No body has the fields of an envelope.
    pub fn read(kind: Kind, json: &str) -> Result<Self, ReadError> {
        let envelope = match serde_json::from_str::<Envelope>(json) {
            Ok(envelope) => envelope,
            Err(error) if error.is_data() => {
                if Body::read(kind, json).is_ok() {
                    return Err(ReadError::Unsealed);
                }
                return Err(error.into());
            }
            Err(error) => return Err(error.into()),
        };
        let is_encoded = |text: &str| {
            !text.is_empty()
                && text
                    .bytes()
                    .all(|byte| byte.is_ascii_alphanumeric() || matches!(byte, b'-' | b'_'))
        };
        require(is_encoded(&envelope.kid), "kid", "is not encoded")?;
        require(is_encoded(&envelope.sealed), "sealed", "is not encoded")?;
        Ok(Self::Sealed(envelope))
    }

    /// Encrypts a body for the record with this id.
    pub fn seal(
        body: &Body,
        id: Uuid,
        keys: &Keys,
        random: &mut dyn Random,
    ) -> Result<Self, VaultError> {
        keys.seal_value(random, LABEL, body.kind().as_str(), &id.to_string(), body)
            .map(Self::Sealed)
    }

    /// Size of the sealed record before JSON framing.
    pub fn encoded_len(&self) -> usize {
        match self {
            Self::Sealed(envelope) => envelope.kid.len().saturating_add(envelope.sealed.len()),
        }
    }

    /// Id of the key that encrypted the record.
    pub fn kid(&self) -> Option<&str> {
        match self {
            Self::Sealed(envelope) => Some(&envelope.kid),
        }
    }

    /// The body of the record with this kind and id, by whichever of `keys` encrypted it.
    pub fn open(self, kind: Kind, id: Uuid, keys: &[Keys]) -> Result<Body, OpenError> {
        let envelope = match self {
            Self::Sealed(envelope) => envelope,
        };
        let key = keys
            .iter()
            .find(|keys| keys.kid().to_string() == envelope.kid)
            .ok_or(VaultError::OtherKey)?;
        let json = key.open_json(LABEL, kind.as_str(), &id.to_string(), &envelope)?;
        Ok(Body::read(kind, &json)?)
    }
}

impl Record {
    /// Opens a live record, or returns no body for a deletion.
    pub fn open(&self, keys: &[Keys]) -> Result<Option<Body>, OpenError> {
        self.body
            .clone()
            .map(|body| body.open(self.kind, self.id, keys))
            .transpose()
    }
}

/// The current account key and its predecessors, in the order in which they can be opened.
pub fn keys_with_retired(current: Keys, retired: &[RetiredKey]) -> Vec<Keys> {
    let mut keys = vec![current];
    for _ in 0..retired.len() {
        let next = keys.last().and_then(|current| {
            retired
                .iter()
                .find_map(|key| current.open_retired(key).ok())
        });
        let Some(next) = next else {
            break;
        };
        keys.push(next);
    }
    keys
}
