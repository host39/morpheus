//! Account keys and proofs come from RSAuth. A phone checks its remembered vault before any sync.

use morpheus_records::keys_with_retired;
use rsauth::vault::{
    self, Current, DeviceKey, Header, Identity, Keys, Memory, OsRandom, RecoveryKey, RetiredKey,
    Sharing, Slot, SlotKind, Standing, VaultError, new_id, standing,
};
use serde::Deserialize;

use crate::account::{Session, sign_in, sign_out};
use crate::error::ClientError;
use crate::exchange::{Status, synchronize};
use crate::phone::Phone;
use crate::server::{Connection, Data, Method, Server};
use crate::state::State;

const VAULT: &str = "/api/auth/vault";
const VAULT_SERVER: &str = "/api/auth/vault/server";
const MOST_ATTEMPTS: u32 = 3;

#[derive(
    Debug, Clone, Copy, Default, PartialEq, Eq, serde::Serialize, Deserialize, uniffi::Enum,
)]
pub enum Encryption {
    #[default]
    Pending,
    Server,
    OnlyMyDevices,
    Locked,
}

impl From<vault::Access> for Encryption {
    fn from(access: vault::Access) -> Self {
        match access {
            vault::Access::Server => Self::Server,
            vault::Access::OnlyMyDevices => Self::OnlyMyDevices,
        }
    }
}

/// The current data key followed by the keys it replaced.
pub(crate) struct Access {
    pub keys: Vec<Keys>,
}

impl Access {
    pub fn current(&self) -> &Keys {
        &self.keys[0]
    }
}

struct VaultView {
    place: String,
    memory: Memory,
    header: Option<Header>,
    retired: Vec<RetiredKey>,
    keys: Option<Keys>,
}

impl VaultView {
    fn read(phone: &dyn Phone, connection: Connection<'_>) -> Result<Self, ClientError> {
        let place = Memory::place(&connection.server.address(), &phone.vault_username());
        let memory: Memory = phone
            .load_vault_memory(place.clone())?
            .map(|text| {
                serde_json::from_str(&text).map_err(|_| ClientError::Untrusted {
                    reason: "This device could not read what it remembers about the account key."
                        .to_owned(),
                })
            })
            .transpose()?
            .unwrap_or_default();
        let header = read_vault(connection)?;
        let keys = phone
            .load_key()?
            .map(|text| Keys::import(&text))
            .transpose()?;
        let retired = if keys.is_some() || memory.epoch() != 0 || header.is_some() {
            read_retired(connection)?
        } else {
            Vec::new()
        };
        Ok(Self {
            place,
            memory,
            header,
            retired,
            keys,
        })
    }

    fn standing(&self) -> Result<Standing, VaultError> {
        standing(
            self.keys.as_ref(),
            &self.memory,
            self.header.as_ref(),
            &self.retired,
        )
    }

    fn unlocked(&self, phone: &dyn Phone) -> Result<(&Header, &Keys), ClientError> {
        let Standing::Ready(memory) = self.standing()? else {
            return Err(locked());
        };
        self.remember(phone, &memory)?;
        self.header
            .as_ref()
            .zip(self.keys.as_ref())
            .ok_or_else(locked)
    }

    fn remember(&self, phone: &dyn Phone, memory: &Memory) -> Result<(), ClientError> {
        if &self.memory != memory {
            let text = serde_json::to_string(memory).map_err(|_| ClientError::NotUnderstood)?;
            phone.save_vault_memory(self.place.clone(), text)?;
        }
        Ok(())
    }

    fn keep(&self, phone: &dyn Phone, keys: &Keys) -> Result<(), ClientError> {
        self.keep_header(
            phone,
            self.header.as_ref().ok_or_else(locked)?,
            keys,
            &self.retired,
        )
    }

    fn keep_header(
        &self,
        phone: &dyn Phone,
        header: &Header,
        keys: &Keys,
        retired: &[RetiredKey],
    ) -> Result<(), ClientError> {
        let Standing::Ready(memory) = standing(Some(keys), &self.memory, Some(header), retired)?
        else {
            return Err(locked());
        };
        self.remember(phone, &memory)?;
        Ok(phone.save_key(Some(keys.export().to_string()))?)
    }
}

/// Carries the checked memory forward when an existing library moves to a new address.
#[uniffi::export]
pub fn remember_moved_vault(
    phone: &dyn Phone,
    previous_server: &str,
    server: &str,
    username: &str,
) -> Result<(), ClientError> {
    let source = Memory::place(previous_server, username);
    let destination = Memory::place(server, username);
    if source != destination
        && phone.load_vault_memory(destination.clone())?.is_none()
        && let Some(memory) = phone.load_vault_memory(source)?
    {
        phone.save_vault_memory(destination, memory)?;
    }
    Ok(())
}

/// Looks at the vault before any uploaded record. No key means no record traffic.
pub(crate) fn check_access(
    phone: &dyn Phone,
    connection: Connection<'_>,
    state: &mut State,
) -> Result<Option<Access>, ClientError> {
    for _ in 0..MOST_ATTEMPTS {
        let view = VaultView::read(phone, connection)?;
        match view.standing() {
            Ok(Standing::Create) => create_vault(phone, connection, &view)?,
            Ok(Standing::AskServer) => match open_at_server(phone, connection, &view) {
                Err(ClientError::Refused { code, .. })
                    if matches!(code.as_str(), "VAULT_CLOSED" | "VAULT_MISSING") =>
                {
                    continue;
                }
                result => result?,
            },
            Ok(Standing::Locked) => {
                set_encryption(phone, state, Encryption::Locked)?;
                return Ok(None);
            }
            Ok(Standing::Ready(memory)) => {
                view.remember(phone, &memory)?;
                let keys = view.keys.ok_or(ClientError::NotUnderstood)?;
                let mode = memory.access().ok_or(ClientError::NotUnderstood)?;
                let kid = keys.kid().to_string();
                if state.server_copy_pending.as_deref() == Some(&kid)
                    && mode == vault::Access::OnlyMyDevices
                {
                    return Err(copy_may_have_escaped());
                }
                if state.server_copy_pending.take().is_some() {
                    state.save(phone)?;
                }
                if state.settled.as_deref() != Some(&kid)
                    && view
                        .retired
                        .iter()
                        .any(|old| old.next_kid.as_deref() == Some(&kid))
                    && !state.reencrypting
                {
                    state.reencrypting = true;
                    state.save(phone)?;
                }
                set_encryption(phone, state, mode.into())?;
                return Ok(Some(Access {
                    keys: keys_with_retired(keys, &view.retired),
                }));
            }
            Err(error @ VaultError::StartedOver) => {
                phone.save_key(None)?;
                set_encryption(phone, state, Encryption::Locked)?;
                return Err(error.into());
            }
            Err(error) => return Err(error.into()),
        }
    }
    Err(ClientError::Changing)
}

fn set_encryption(
    phone: &dyn Phone,
    state: &mut State,
    mode: Encryption,
) -> Result<(), ClientError> {
    if state.encryption != mode {
        state.encryption = mode;
        state.save(phone)?;
    }
    Ok(())
}

#[derive(Deserialize)]
struct Me {
    id: String,
    username: String,
}

fn account_name(phone: &dyn Phone, connection: Connection<'_>) -> Result<String, ClientError> {
    let me = connection.get::<Data<Me>>("/api/auth/me")?.data;
    if !me
        .username
        .eq_ignore_ascii_case(phone.vault_username().trim())
    {
        return Err(ClientError::Untrusted {
            reason: "The server answered with another account.".to_owned(),
        });
    }
    Ok(me.id)
}

fn server_key(connection: Connection<'_>) -> Result<String, ClientError> {
    #[derive(Deserialize)]
    #[serde(rename_all = "camelCase")]
    struct ServerKey {
        public_key: String,
    }
    Ok(connection
        .get::<Data<ServerKey>>(VAULT_SERVER)?
        .data
        .public_key)
}

fn create_vault(
    phone: &dyn Phone,
    connection: Connection<'_>,
    view: &VaultView,
) -> Result<(), ClientError> {
    #[derive(Deserialize)]
    struct Next {
        epoch: i64,
    }
    let next = connection.get::<Data<Next>>("/api/auth/vault/next")?.data;
    let keys = view
        .keys
        .clone()
        .unwrap_or_else(|| Keys::generate(&mut OsRandom));
    let identity = Identity::generate(&mut OsRandom, &account_name(phone, connection)?)?;
    let request = keys.create(
        &mut OsRandom,
        &identity,
        Vec::new(),
        Some(&server_key(connection)?),
        next.epoch.max(
            view.memory
                .epoch()
                .checked_add(1)
                .ok_or(ClientError::NotUnderstood)?,
        ),
    )?;
    match connection.write(Method::Post, VAULT, &request) {
        Ok(_) => Ok(phone.save_key(Some(keys.export().to_string()))?),
        Err(ClientError::Refused { code, .. }) if code == "VAULT_EXISTS" => Ok(()),
        Err(error) => Err(error),
    }
}

fn open_at_server(
    phone: &dyn Phone,
    connection: Connection<'_>,
    view: &VaultView,
) -> Result<(), ClientError> {
    #[derive(Deserialize)]
    struct Opened {
        kid: String,
        sealed: String,
    }
    let header = view.header.as_ref().ok_or(ClientError::NotUnderstood)?;
    let account = account_name(phone, connection)?;
    let device = DeviceKey::generate(&mut OsRandom);
    let response = connection.write(
        Method::Post,
        "/api/auth/vault/open",
        &serde_json::json!({ "deviceKey": device.public() }),
    )?;
    let Data { data: opened } = serde_json::from_slice::<Data<Opened>>(&response)
        .map_err(|_| ClientError::NotUnderstood)?;
    if opened.kid != header.kid {
        return Err(ClientError::Changing);
    }
    let keys = device.open(&view.memory, header, &account, &opened.sealed)?;
    view.keep(phone, &keys)
}

pub(crate) fn read_vault(connection: Connection<'_>) -> Result<Option<Header>, ClientError> {
    match connection.get::<Data<Header>>(VAULT) {
        Ok(Data { data }) => Ok(Some(data)),
        Err(ClientError::Refused { code, .. }) if code == "VAULT_MISSING" => Ok(None),
        Err(error) => Err(error),
    }
}

fn read_retired(connection: Connection<'_>) -> Result<Vec<RetiredKey>, ClientError> {
    #[derive(Deserialize)]
    struct Retired {
        items: Vec<RetiredKey>,
    }
    connection
        .get::<Retired>("/api/auth/vault/retired")
        .map(|retired| retired.items)
}

fn is_conflict(error: &ClientError) -> bool {
    matches!(error, ClientError::Refused { code, .. }
        if matches!(code.as_str(), "VAULT_CONFLICT" | "SHARING_CONFLICT"))
}

fn refuse(code: &str, reason: &str) -> ClientError {
    ClientError::Refused {
        code: code.to_owned(),
        reason: reason.to_owned(),
    }
}

fn locked() -> ClientError {
    refuse("LOCKED", "Unlock the account on this phone first.")
}

fn copy_may_have_escaped() -> ClientError {
    refuse(
        "SERVER_COPY_MAY_EXIST",
        "The server may have received a copy of the key. Replace the key before syncing again.",
    )
}

fn ways(slots: Vec<Slot>) -> Vec<Way> {
    slots
        .into_iter()
        .filter(|slot| slot.kind != SlotKind::Server)
        .map(Way::from)
        .collect()
}

/// The ways to unlock that the user chooses with a new key.
#[derive(Clone, uniffi::Record)]
pub struct NewWays {
    /// From [`create_recovery_key`]. Without it, a forgotten password would lose every night.
    pub recovery_key: String,
    pub passphrase: Option<String>,
    /// Whether signing in also unlocks.
    pub with_password: bool,
}

impl NewWays {
    fn wrap(&self, keys: &Keys, session: &Session) -> Result<Vec<Slot>, ClientError> {
        let recovery = RecoveryKey::parse(&self.recovery_key)?;
        let slot = keys.recovery(
            &mut OsRandom,
            &new_id(&mut OsRandom),
            "Recovery Key",
            &recovery,
        )?;
        keys.confirm(&slot, &vault::Secret::RecoveryKey(&recovery))?;
        let mut slots = vec![slot];
        if let Some(passphrase) = &self.passphrase {
            slots.push(wrap_passphrase(keys, passphrase)?);
        }
        if self.with_password {
            slots.push(wrap_password(keys, None, session)?);
        }
        Ok(slots)
    }
}

/// What the user unlocks with.
#[derive(Clone, uniffi::Enum)]
pub enum Secret {
    Password { username: String, password: String },
    Passphrase { passphrase: String },
    RecoveryKey { recovery_key: String },
}

fn wrap_recovery_key(keys: &Keys, recovery_key: &str) -> Result<Slot, ClientError> {
    let recovery_key = RecoveryKey::parse(recovery_key)?;
    let id = new_id(&mut OsRandom);
    Ok(keys.recovery(&mut OsRandom, &id, "Recovery Key", &recovery_key)?)
}

fn wrap_passphrase(keys: &Keys, passphrase: &str) -> Result<Slot, ClientError> {
    let id = new_id(&mut OsRandom);
    Ok(keys.passphrase(&mut OsRandom, &id, "Passphrase", passphrase)?)
}

/// `old` is the slot that this one replaces.
fn wrap_password(keys: &Keys, old: Option<&Slot>, session: &Session) -> Result<Slot, ClientError> {
    let id = old.map_or_else(|| new_id(&mut OsRandom), |old| old.id.clone());
    Ok(keys.password(&mut OsRandom, &id, "Password", &session.export_key)?)
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum WayKind {
    Password,
    Passphrase,
    RecoveryKey,
    /// Added in the web viewer, which is also where it unlocks.
    SecurityKey,
    /// Made by a newer app.
    Other,
}

/// A way to unlock that the account has.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Way {
    pub id: String,
    pub kind: WayKind,
    pub label: String,
    /// The password was changed since, so that this no longer opens.
    pub outdated: bool,
}

impl From<Slot> for Way {
    fn from(slot: Slot) -> Self {
        Self {
            id: slot.id,
            kind: match slot.kind {
                SlotKind::Password => WayKind::Password,
                SlotKind::Passphrase => WayKind::Passphrase,
                SlotKind::RecoveryKey => WayKind::RecoveryKey,
                SlotKind::SecurityKey => WayKind::SecurityKey,
                _ => WayKind::Other,
            },
            label: slot.label,
            outdated: slot.stale,
        }
    }
}

/// A new recovery key, to show and to write down before anything is encrypted.
#[uniffi::export]
pub fn create_recovery_key() -> String {
    RecoveryKey::generate(&mut OsRandom).format()
}

/// Signs in once more, because only the password proves that this is the owner of the account.
/// The session ends with `run`.
fn with_fresh_session<T>(
    server: &dyn Server,
    username: &str,
    password: &str,
    run: impl FnOnce(&Session) -> Result<T, ClientError>,
) -> Result<T, ClientError> {
    let session = sign_in(server, username, password)?;
    let result = run(&session);
    // One session too many is no reason to fail.
    let _ = sign_out(server, session.token);
    result
}

/// Replaces the account key and removes the server's access.
#[uniffi::export]
pub fn only_my_devices(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
    username: &str,
    password: &str,
    ways: &NewWays,
) -> Result<Status, ClientError> {
    rotate(phone, server, token, username, password, ways, true)
}

/// Replaces the key without changing who can open the account.
#[uniffi::export]
pub fn replace_key(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
    username: &str,
    password: &str,
    ways: &NewWays,
) -> Result<Status, ClientError> {
    rotate(phone, server, token, username, password, ways, false)
}

fn rotate(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
    username: &str,
    password: &str,
    ways: &NewWays,
    close_to_server: bool,
) -> Result<Status, ClientError> {
    with_fresh_session(server, username, password, |session| {
        let connection = Connection { server, token };
        let view = VaultView::read(phone, connection)?;
        let (header, old) = view.unlocked(phone)?;
        let account = account_name(phone, connection)?;
        if session.user_id.to_string() != account {
            return Err(ClientError::Untrusted {
                reason: "The server answered with another account.".to_owned(),
            });
        }
        let sharing = connection.get::<Data<Sharing>>("/api/auth/sharing")?.data;
        let (identity, trust) = sharing.open(old, &account, 0, header.access())?;
        let sharing = vault::State {
            identity: &identity,
            trust: &trust,
            revision: sharing.revision,
        };
        let current = Current {
            keys: old,
            header,
            seen: view.memory.seen(),
        };
        let fresh = Keys::generate(&mut OsRandom);
        let slots = ways.wrap(&fresh, session)?;
        let pending_copy = State::load(phone)?.server_copy_pending;
        let reseal = pending_copy.as_deref() == Some(&header.kid)
            && header.access() == vault::Access::OnlyMyDevices;
        let (rotation, next) = if close_to_server || reseal {
            // Morpheus has no shared collections. Refuse an unexpected membership rather than
            // leaving an existing group on a key that no longer opens it.
            #[derive(Deserialize)]
            struct Groups {
                total: u64,
            }
            if connection.get::<Groups>("/api/auth/sharing/groups")?.total != 0 {
                return Err(refuse(
                    "SHARING_ACTIVE",
                    "This account belongs to a sharing group. Resolve that membership before changing access.",
                ));
            }
            let closing = fresh.only_my_devices(&mut OsRandom, current, slots, sharing, &[])?;
            (closing.rotation, closing.header)
        } else {
            let server_key = (header.access() == vault::Access::Server)
                .then(|| server_key(connection))
                .transpose()?;
            fresh.rotate(
                &mut OsRandom,
                current,
                slots,
                sharing,
                server_key.as_deref(),
            )?
        };
        match connection.write(Method::Post, "/api/auth/vault/rotate", &rotation) {
            Err(error) if is_conflict(&error) => return Err(ClientError::Changing),
            result => result?,
        };
        let retired = RetiredKey {
            kid: header.kid.clone(),
            epoch: header.epoch,
            next_kid: Some(next.kid.clone()),
            seal: Some(rotation.retired_seal),
            wrap: Some(rotation.retired_wrap),
        };
        let mut chain = view.retired.clone();
        chain.push(retired);
        view.keep_header(phone, &next, &fresh, &chain)
    })?;
    synchronize(phone, server, token)
}

/// Restores the server's ability to open the existing encrypted records without rewriting them.
#[uniffi::export]
pub fn allow_server(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
) -> Result<Status, ClientError> {
    let connection = Connection { server, token };
    let view = VaultView::read(phone, connection)?;
    let (header, keys) = view.unlocked(phone)?;
    if header.access() == vault::Access::Server {
        return synchronize(phone, server, token);
    }
    let account = account_name(phone, connection)?;
    let server_key = server_key(connection)?;
    let (request, next) = keys
        .change(header, view.memory.seen())
        .open_to_server(&mut OsRandom, &server_key, &account)?
        .finish()?;
    // The request discloses a copy even if it is refused or the answer is lost.
    let mut state = State::load(phone)?;
    state.server_copy_pending = Some(header.kid.clone());
    state.save(phone)?;
    if connection.write(Method::Patch, VAULT, &request).is_err() {
        return Err(copy_may_have_escaped());
    }
    view.keep_header(phone, &next, keys, &view.retired)?;
    synchronize(phone, server, token)
}

/// Gives the server its copy again after replacement of the server key.
#[uniffi::export]
pub fn repair_server_copy(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
) -> Result<(), ClientError> {
    let connection = Connection { server, token };
    let view = VaultView::read(phone, connection)?;
    let (header, keys) = view.unlocked(phone)?;
    let account = account_name(phone, connection)?;
    let request = keys.repair(&mut OsRandom, header, &server_key(connection)?, &account)?;
    connection.write(Method::Put, VAULT_SERVER, &request)?;
    Ok(())
}

/// Gives this phone the key. The next sync restores what it lacks.
#[uniffi::export]
pub fn unlock(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
    secret: &Secret,
) -> Result<(), ClientError> {
    let connection = Connection { server, token };
    match secret {
        Secret::Password { username, password } => {
            with_fresh_session(server, username, password, |session| {
                let secret = vault::Secret::Password(&session.export_key);
                open(phone, connection, SlotKind::Password, &secret)
            })
        }
        Secret::Passphrase { passphrase } => open(
            phone,
            connection,
            SlotKind::Passphrase,
            &vault::Secret::Passphrase(passphrase),
        ),
        Secret::RecoveryKey { recovery_key } => open(
            phone,
            connection,
            SlotKind::RecoveryKey,
            &vault::Secret::RecoveryKey(&RecoveryKey::parse(recovery_key)?),
        ),
    }
}

/// Unlocks right after a sign-in if the password can do that. Returns false when it cannot, or
/// when the account has no password slot.
#[uniffi::export]
pub fn unlock_with_session(
    phone: &dyn Phone,
    server: &dyn Server,
    session: &Session,
) -> Result<bool, ClientError> {
    let connection = Connection {
        server,
        token: &session.token,
    };
    let secret = vault::Secret::Password(&session.export_key);
    match open(phone, connection, SlotKind::Password, &secret) {
        Ok(()) => Ok(true),
        Err(ClientError::Refused { .. }) => Ok(false),
        Err(error) => Err(error),
    }
}

/// Tries the secret on every slot of its kind.
fn open(
    phone: &dyn Phone,
    connection: Connection<'_>,
    kind: SlotKind,
    secret: &vault::Secret<'_>,
) -> Result<(), ClientError> {
    let view = VaultView::read(phone, connection)?;
    let header = view.header.as_ref().ok_or_else(locked)?;
    let _ = view.standing()?;
    let mut failure = refuse(
        "WAY_MISSING",
        "This account cannot be unlocked like that. Choose another way.",
    );
    for slot in header.slots.iter().filter(|slot| slot.kind == kind) {
        match vault::unlock(header, &slot.id, secret, view.memory.seen()) {
            Ok(keys) => {
                view.keep(phone, &keys)?;
                // Only for the list of ways. It does not matter if it gets lost.
                let path = format!("/api/auth/vault/slots/{}/used", slot.id);
                let _ = connection.write(Method::Post, &path, &());
                return Ok(());
            }
            Err(error) => failure = error.into(),
        }
    }
    Err(failure)
}

#[uniffi::export]
pub fn list_ways(server: &dyn Server, token: &str) -> Result<Vec<Way>, ClientError> {
    let header = read_vault(Connection { server, token })?;
    Ok(header.map_or_else(Vec::new, |header| ways(header.slots)))
}

/// Adds a way to unlock. A password takes the place of an earlier one.
#[uniffi::export]
pub fn add_way(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
    secret: &Secret,
) -> Result<Vec<Way>, ClientError> {
    match secret {
        Secret::Password { username, password } => {
            with_fresh_session(server, username, password, |session| {
                change_ways(phone, server, token, |changes, keys, header| {
                    let mut slots = header.slots.iter();
                    let old = slots.find(|slot| slot.kind == SlotKind::Password);
                    let slot = wrap_password(keys, old, session)?;
                    Ok(match old {
                        Some(_) => changes.replace(slot),
                        None => changes.insert(slot),
                    })
                })
            })
        }
        Secret::Passphrase { passphrase } => {
            change_ways(phone, server, token, |changes, keys, _| {
                Ok(changes.insert(wrap_passphrase(keys, passphrase)?))
            })
        }
        Secret::RecoveryKey { recovery_key } => {
            change_ways(phone, server, token, |changes, keys, _| {
                Ok(changes.insert(wrap_recovery_key(keys, recovery_key)?))
            })
        }
    }
}

/// Removes a way to unlock, but never the last recovery key. Someone who already has a copy of the
/// key keeps it until [`replace_key`].
#[uniffi::export]
pub fn remove_way(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
    id: &str,
) -> Result<Vec<Way>, ClientError> {
    change_ways(phone, server, token, |changes, _, header| {
        if header
            .slots
            .iter()
            .any(|slot| slot.kind == SlotKind::Server && slot.id == id)
        {
            return Err(refuse(
                "VAULT_MODE",
                "Change who can open the account in settings.",
            ));
        }
        let stays = |slot: &Slot| slot.id != id && slot.kind == SlotKind::RecoveryKey;
        if header.access() == vault::Access::OnlyMyDevices && !header.slots.iter().any(stays) {
            return Err(refuse(
                "LAST_RECOVERY_KEY",
                "The account needs a recovery key. Add another one first.",
            ));
        }
        Ok(changes.remove(id))
    })
}

fn change_ways(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
    change: impl for<'a> Fn(
        vault::Changes<'a>,
        &'a Keys,
        &Header,
    ) -> Result<vault::Changes<'a>, ClientError>,
) -> Result<Vec<Way>, ClientError> {
    let connection = Connection { server, token };
    for _ in 0..MOST_ATTEMPTS {
        let view = VaultView::read(phone, connection)?;
        let (header, keys) = view.unlocked(phone)?;
        let changes = change(keys.change(header, view.memory.seen()), keys, header)?;
        let (request, next) = changes.finish()?;
        match connection.write(Method::Patch, VAULT, &request) {
            Err(error) if is_conflict(&error) => continue,
            result => result?,
        };
        view.keep_header(phone, &next, keys, &view.retired)?;
        return Ok(ways(next.slots));
    }
    Err(ClientError::Changing)
}

/// Forgets the key on sign-out. The memory belongs to this device and stays.
#[uniffi::export]
pub fn lock(phone: &dyn Phone) -> Result<(), ClientError> {
    phone.save_key(None)?;
    set_encryption(phone, &mut State::load(phone)?, Encryption::Pending)
}
