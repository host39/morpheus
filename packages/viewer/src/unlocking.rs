//! Ways to unlock an account in a browser. The keys and their protocol come from RSAuth.

use rsauth::vault::{
    Header, Keys, OsRandom, RecoveryKey, Secret, Slot, SlotKind, encoding, new_id, new_prf_salt,
    prf::{self, Credential, Setup, Target},
    unlock,
};

use crate::error::ViewerError;

/// Shown by the browser and on the security key.
const NAME: &str = "Morpheus";

/// Opens the vault with whichever way of this kind fits. `secret` is what the user typed, the
/// OPAQUE export key of a sign-in for a password, or the JSON of a security key's answer.
pub(crate) fn open(header: &Header, kind: SlotKind, secret: &str) -> Result<Keys, ViewerError> {
    match kind {
        SlotKind::Password => {
            let export_key = encoding::decode(secret, "exportKey")?;
            try_ways(header, kind, &Secret::Password(&export_key))
        }
        SlotKind::Passphrase => try_ways(header, kind, &Secret::Passphrase(secret)),
        SlotKind::RecoveryKey => {
            let recovery_key = RecoveryKey::parse(secret)?;
            try_ways(header, kind, &Secret::RecoveryKey(&recovery_key))
        }
        SlotKind::SecurityKey => {
            let credential: Credential = serde_json::from_str(secret)?;
            Ok(prf::open(header, &credential, None)?.0)
        }
        _ => Err(ViewerError::MissingWay),
    }
}

fn try_ways(header: &Header, kind: SlotKind, secret: &Secret<'_>) -> Result<Keys, ViewerError> {
    let mut failure = ViewerError::MissingWay;
    for slot in header.slots.iter().filter(|slot| slot.kind == kind) {
        match unlock(header, &slot.id, secret, None) {
            Ok(keys) => return Ok(keys),
            Err(error) => failure = error.into(),
        }
    }
    Err(failure)
}

/// What the browser asks the security keys of the account for. `site` is the domain of the page.
pub(crate) fn ask_for_key(header: &Header, site: &str) -> Result<String, ViewerError> {
    let targets = Target::slots(site, &header.slots)?;
    let options = prf::request_options(&mut OsRandom, site, &targets)?;
    Ok(serde_json::to_string(&options)?)
}

/// A security key on its way to become a way to unlock.
pub(crate) struct NewKey {
    site: String,
    salt: Vec<u8>,
    credential_id: Vec<u8>,
    secret: Option<Vec<u8>>,
}

impl NewKey {
    pub fn new(site: &str) -> Self {
        Self {
            site: site.to_owned(),
            salt: new_prf_salt(&mut OsRandom).to_vec(),
            credential_id: Vec::new(),
            secret: None,
        }
    }

    /// What the browser creates a credential with, on a key that is no way to unlock yet.
    pub fn ask_to_create(
        &self,
        header: &Header,
        user_id: &str,
        username: &str,
    ) -> Result<String, ViewerError> {
        let options = Setup::new(&self.site, NAME, user_id, username)
            .exclude(&header.slots)
            .options(&mut OsRandom, &self.salt)?;
        Ok(serde_json::to_string(&options)?)
    }

    /// Reads the created credential. Many keys tell their secret only when they are asked again,
    /// with the options that this returns.
    pub fn read_created(&mut self, credential: &str) -> Result<Option<String>, ViewerError> {
        let created = serde_json::from_str::<Credential>(credential)?.created()?;
        self.credential_id = created.credential_id;
        self.secret = created.output.map(|output| output.bytes().to_vec());
        if self.secret.is_some() {
            return Ok(None);
        }
        let target = Target::new(&self.credential_id, &self.salt)?;
        let options = prf::request_options(&mut OsRandom, &self.site, &[target])?;
        Ok(Some(serde_json::to_string(&options)?))
    }

    pub fn read_answer(&mut self, credential: &str) -> Result<(), ViewerError> {
        let answer = serde_json::from_str::<Credential>(credential)?.asserted()?;
        self.secret = Some(answer.output.bytes().to_vec());
        Ok(())
    }

    fn wrap(&self, keys: &Keys, label: &str) -> Result<Slot, ViewerError> {
        let secret = self.secret.as_deref().ok_or(ViewerError::MissingWay)?;
        let target = Target::new(&self.credential_id, &self.salt)?;
        let id = new_id(&mut OsRandom);
        Ok(keys.security_key(&mut OsRandom, &id, label, &target, secret, &self.site)?)
    }
}

/// The body of `PATCH /api/auth/vault` that adds the security key.
pub(crate) fn add_key(
    keys: &Keys,
    header: &Header,
    key: &NewKey,
    label: &str,
) -> Result<String, ViewerError> {
    let slot = key.wrap(keys, label)?;
    let (change, _) = keys.change(header, None).insert(slot).finish()?;
    Ok(serde_json::to_string(&change)?)
}

/// The body of `PATCH /api/auth/vault` that removes a security key.
pub(crate) fn remove_key(keys: &Keys, header: &Header, id: &str) -> Result<String, ViewerError> {
    let is_key = |slot: &Slot| slot.id == id && slot.kind == SlotKind::SecurityKey;
    if !header.slots.iter().any(is_key) {
        return Err(ViewerError::MissingWay);
    }
    let (change, _) = keys.change(header, None).remove(id).finish()?;
    Ok(serde_json::to_string(&change)?)
}
