use morpheus_records::{Body, Kind, VersionedRecording};
use uuid::Uuid;

/// The storage of one account on a phone. It never has to remember what changed: a change is
/// found by comparing what is there with what the server got last.
#[uniffi::export(with_foreign)]
pub trait Phone: Send + Sync {
    /// The name the person typed when they signed in.
    fn vault_username(&self) -> String;

    /// Vault memory is account-scoped and must survive sign-out and replacement of sync state.
    fn load_vault_memory(&self, place: String) -> Result<Option<String>, PhoneError>;

    fn save_vault_memory(&self, place: String, memory: String) -> Result<(), PhoneError>;

    /// What [`Phone::save_state`] stored last, or `None` before the first sync.
    fn load_state(&self) -> Result<Option<String>, PhoneError>;

    /// Replaces the notes of this crate all at once, or not at all.
    fn save_state(&self, state: String) -> Result<(), PhoneError>;

    /// The key that [`Phone::save_key`] stored last. Fails, instead of forgetting it, when the
    /// phone cannot read it right now.
    fn load_key(&self) -> Result<Option<String>, PhoneError>;

    /// Keeps the encryption key of the account where the phone keeps its secrets, or forgets it.
    fn save_key(&self, key: Option<String>) -> Result<(), PhoneError>;

    /// Every finished night and ring, every alarm and the settings, but no recordings.
    fn list(&self) -> Result<Vec<Held>, PhoneError>;

    /// The nights that have readings on this phone.
    fn list_recordings(&self) -> Result<Vec<Uuid>, PhoneError>;

    fn read_recording(&self, night_id: Uuid) -> Result<Option<VersionedRecording>, PhoneError>;

    /// Stores `new`, or deletes the record without one, but only while the phone still holds
    /// `old`. Returns false when it holds something else by now, or cannot change it because the
    /// alarm rings. A recording never changes, so `old` is always `None` for one.
    fn replace(
        &self,
        kind: Kind,
        id: Uuid,
        old: Option<Body>,
        new: Option<Body>,
    ) -> Result<bool, PhoneError>;
}

/// A record on the phone.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Held {
    pub id: Uuid,
    pub body: Body,
    pub standing: Standing,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Standing {
    Normal,
    /// The app made it and the user never touched it, like the settings of a new phone. What the
    /// server has wins without a question.
    Default,
    /// The user relies on it here, like an alarm that is on. Another device cannot delete it
    /// without a question.
    Needed,
}

#[derive(Debug, Clone, thiserror::Error, uniffi::Error)]
pub enum PhoneError {
    #[error("{reason}")]
    Failed { reason: String },
}

impl From<uniffi::UnexpectedUniFFICallbackError> for PhoneError {
    fn from(error: uniffi::UnexpectedUniFFICallbackError) -> Self {
        Self::Failed {
            reason: error.reason,
        }
    }
}
