use rsauth::vault::VaultError;

use crate::phone::PhoneError;
use crate::server::Unreachable;

/// Why something with a server did not work. Nothing on the phone is lost by any of these.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error, uniffi::Error)]
pub enum ClientError {
    /// No answer. Worth another try later.
    #[error("The server cannot be reached: {reason}")]
    Unreachable { reason: String },
    /// The session has ended. The user has to sign in again.
    #[error("The session has ended.")]
    SignedOut,
    /// The server said no, in words for the user.
    #[error("{reason}")]
    Refused { code: String, reason: String },
    /// Something else answered, or a server that this app does not understand.
    #[error("The answer is not one of a Morpheus server that this app knows.")]
    NotUnderstood,
    /// What the server says about the encryption keys was changed without them. Nothing was sent.
    #[error("{reason}")]
    Untrusted { reason: String },
    /// Another device replaces the key, or turns encryption on or off, at the same time.
    #[error("Another device is changing the encryption of this account. Try again later.")]
    Changing,
    #[error("The phone could not read or store its records: {reason}")]
    Phone { reason: String },
}

impl From<Unreachable> for ClientError {
    fn from(error: Unreachable) -> Self {
        let Unreachable::Failed { reason } = error;
        Self::Unreachable { reason }
    }
}

impl From<VaultError> for ClientError {
    fn from(error: VaultError) -> Self {
        let reason = error.to_string();
        let code = match error {
            VaultError::Seal
            | VaultError::Rollback
            | VaultError::Unproven
            | VaultError::StartedOver
            | VaultError::OnlyMyDevices => {
                return Self::Untrusted { reason };
            }
            VaultError::WrongSecret | VaultError::StalePassword | VaultError::RecoveryTypo => {
                "WRONG_SECRET"
            }
            VaultError::WeakPassphrase(_) => "VALIDATION_ERROR",
            _ => "ENCRYPTION_FAILED",
        };
        Self::Refused {
            code: code.to_owned(),
            reason,
        }
    }
}

impl From<PhoneError> for ClientError {
    fn from(error: PhoneError) -> Self {
        let PhoneError::Failed { reason } = error;
        Self::Phone { reason }
    }
}
