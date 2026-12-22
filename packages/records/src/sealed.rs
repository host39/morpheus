use rsauth::vault::{Envelope, Keys, Random, VaultError};
use serde::Serialize;
use uuid::Uuid;

use crate::{
    limits::require,
    record::{Body, Kind, ReadError},
};

/// Part of every encryption, so that nothing else ever opens as a record.
const LABEL: &str = "morpheus/record/v1";

/// What a record holds on its way to the server and there: its body, or the encrypted body of an
/// account with end-to-end encryption.
#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(untagged)]
pub enum Content {
    Plain(Body),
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
        let Ok(envelope) = serde_json::from_str::<Envelope>(json) else {
            return Body::read(kind, json).map(Self::Plain);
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

    /// Id of the key that encrypted it, or `None` for a plain body.
    pub fn kid(&self) -> Option<&str> {
        match self {
            Self::Plain(_) => None,
            Self::Sealed(envelope) => Some(&envelope.kid),
        }
    }

    /// The body of the record with this kind and id, by whichever of `keys` encrypted it.
    pub fn open(self, kind: Kind, id: Uuid, keys: &[Keys]) -> Result<Body, OpenError> {
        let envelope = match self {
            Self::Plain(body) => return Ok(body),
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
