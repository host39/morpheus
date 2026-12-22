use morpheus_core::DomainError;
use morpheus_records::{OpenError, ReadError};
use rsauth::vault::VaultError;

/// Why the browser cannot open or show something, in words for the user.
#[derive(Debug, thiserror::Error)]
pub(crate) enum ViewerError {
    #[error(transparent)]
    Vault(#[from] VaultError),
    #[error(transparent)]
    Report(#[from] DomainError),
    #[error("This page does not understand what the server sent. Reload it.")]
    Json(#[from] serde_json::Error),
    #[error("This record is of a newer app. Update the server.")]
    Read(#[from] ReadError),
    #[error("This account cannot be unlocked like that. Choose another way.")]
    MissingWay,
}

impl From<OpenError> for ViewerError {
    fn from(error: OpenError) -> Self {
        match error {
            OpenError::Vault(error) => Self::Vault(error),
            OpenError::Read(error) => Self::Read(error),
        }
    }
}

impl ViewerError {
    /// The code that the API uses for the same failure.
    pub fn code(&self) -> &str {
        match self {
            Self::Vault(
                VaultError::WrongSecret | VaultError::StalePassword | VaultError::RecoveryTypo,
            ) => "WRONG_SECRET",
            Self::Vault(VaultError::NoPrf) => "SECURITY_KEY_UNSUPPORTED",
            Self::Vault(_) => "ENCRYPTION_FAILED",
            Self::Report(error) => error.code(),
            Self::Json(_) | Self::Read(_) => "NOT_UNDERSTOOD",
            Self::MissingWay => "WAY_MISSING",
        }
    }
}
