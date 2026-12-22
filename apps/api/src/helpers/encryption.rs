//! What the server knows about end-to-end encryption: which key is the current one of an account,
//! but never the key itself.

use std::sync::Arc;

use axum::extract::FromRequestParts;
use axum::http::request::Parts;
use morpheus_core::{DomainError, DomainResult};
use morpheus_middleware::{Caller, HttpError};
use morpheus_records::Change;
use rsauth::{RsAuth, VaultService, VaultStatus, admit};
use uuid::Uuid;

use crate::config::AppState;

#[derive(Clone)]
pub struct Encryption {
    /// `None` when `AUTH_VAULT` is off, so that no account is encrypted.
    vaults: Option<Arc<VaultService>>,
}

impl Encryption {
    pub fn new(auth: &RsAuth) -> Self {
        Self {
            vaults: auth.vault().cloned(),
        }
    }

    /// `None` for an account whose records are plain.
    async fn find_status(&self, user_id: Uuid) -> DomainResult<Option<VaultStatus>> {
        let Some(vaults) = &self.vaults else {
            return Ok(None);
        };
        vaults
            .status(user_id.into())
            .await
            .map_err(|error| DomainError::internal("api.encryption.find-status.failed", error))
    }

    /// Id of the key that encrypts the account.
    pub async fn find_kid(&self, user_id: Uuid) -> DomainResult<Option<String>> {
        let status = self.find_status(user_id).await?;
        Ok(status.map(|status| status.kid.as_str().to_owned()))
    }

    /// Lets an encrypted account store only what its current key encrypted, and any other account
    /// only plain records. Returns the id of that key.
    pub async fn admit(&self, user_id: Uuid, changes: &[Change]) -> DomainResult<Option<String>> {
        let status = self.find_status(user_id).await?;
        check(status.as_ref(), changes)?;
        Ok(status.map(|status| status.kid.as_str().to_owned()))
    }

    /// Refuses encrypted records, for a device that turns encryption off.
    pub fn admit_plain(changes: &[Change]) -> DomainResult<()> {
        check(None, changes)
    }

    /// Refuses to calculate anything for an account that the server cannot read.
    pub async fn require_readable(&self, user_id: Uuid) -> DomainResult<()> {
        if self.find_status(user_id).await?.is_none() {
            return Ok(());
        }
        Err(DomainError::conflict(
            "This account is encrypted end to end, so the server cannot read its nights.",
            "ACCOUNT_ENCRYPTED",
        ))
    }
}

fn check(status: Option<&VaultStatus>, changes: &[Change]) -> DomainResult<()> {
    changes
        .iter()
        .filter_map(|change| change.body.as_ref())
        .try_for_each(|content| admit(status, content.kid()))
        .map_err(|refusal| DomainError::conflict(refusal.to_string(), refusal.code()))
}

/// The signed-in account, if the server can read its records.
pub struct Reader {
    pub user_id: Uuid,
}

impl FromRequestParts<AppState> for Reader {
    type Rejection = HttpError;

    async fn from_request_parts(
        parts: &mut Parts,
        state: &AppState,
    ) -> Result<Self, Self::Rejection> {
        let Caller { user_id } = Caller::from_request_parts(parts, state).await?;
        state.encryption.require_readable(user_id).await?;
        Ok(Self { user_id })
    }
}
