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
    #[error("The phone could not read or store its records: {reason}")]
    Phone { reason: String },
}

impl From<Unreachable> for ClientError {
    fn from(error: Unreachable) -> Self {
        let Unreachable::Failed { reason } = error;
        Self::Unreachable { reason }
    }
}

impl From<PhoneError> for ClientError {
    fn from(error: PhoneError) -> Self {
        let PhoneError::Failed { reason } = error;
        Self::Phone { reason }
    }
}
