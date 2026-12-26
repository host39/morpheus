//! Vault admission for encrypted records. Only the authorized report job can ask for a key.

use std::sync::Arc;

use morpheus_core::{DomainError, DomainResult};
use morpheus_records::Change;
use rsauth::{RsAuth, VaultService, VaultStatus, admit};
use uuid::Uuid;

#[derive(Clone)]
pub struct Encryption {
    pub(crate) vaults: Arc<VaultService>,
}

impl Encryption {
    pub fn new(auth: &RsAuth) -> Self {
        Self {
            vaults: Arc::clone(auth.vault()),
        }
    }

    async fn find_status(&self, user_id: Uuid) -> DomainResult<VaultStatus> {
        self.vaults
            .status(user_id.into())
            .await
            .map_err(|error| DomainError::internal("api.encryption.find-status.failed", error))?
            .ok_or_else(|| {
                DomainError::conflict(
                    "Set up this account's encryption before syncing.",
                    "ENCRYPTION_NOT_SET_UP",
                )
            })
    }

    pub async fn find_kid(&self, user_id: Uuid) -> DomainResult<String> {
        Ok(self.find_status(user_id).await?.kid.as_str().to_owned())
    }

    /// Lets a device store only envelopes under the account's current key.
    pub async fn admit(&self, user_id: Uuid, changes: &[Change]) -> DomainResult<String> {
        let status = self.find_status(user_id).await?;
        changes
            .iter()
            .filter_map(|change| change.body.as_ref())
            .try_for_each(|content| admit(Some(&status), content.kid()))
            .map_err(|refusal| DomainError::conflict(refusal.to_string(), refusal.code()))?;
        Ok(status.kid.as_str().to_owned())
    }
}
