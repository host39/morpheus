//! End-to-end encryption of an account. The keys and their protocol come from RSAuth, and this
//! decides when a phone uses them (`docs/sync.md`).

use rsauth::vault::{
    self, Header, Keys, OsRandom, RecoveryKey, RetiredKey, Slot, SlotKind, Standing, VaultError,
    new_id, standing,
};
use serde::{Deserialize, Serialize};

use crate::account::{Session, sign_in, sign_out};
use crate::error::ClientError;
use crate::exchange::{Status, synchronize, synchronize_with};
use crate::phone::Phone;
use crate::server::{Connection, Data, Method, Server};
use crate::state::State;

const VAULT: &str = "/api/auth/vault";
const DISABLE: &str = "/api/auth/vault/disable";

/// How often a change of the keys starts again because another device was faster.
const MOST_ATTEMPTS: u32 = 3;

/// What this phone knows about the encryption of the account.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
pub enum Encryption {
    /// The server can read the records.
    #[default]
    Off,
    /// Only devices with the key can read them, and this phone has it.
    On,
    /// This phone lacks the key, so it sends and receives nothing.
    Locked,
    /// The server says that encryption is off, and nobody turned it off here. This phone sends
    /// nothing until the user confirms it with [`accept_unencrypted`].
    Doubtful,
}

/// What the user asked for. It ends with the call and is never stored, because a server can keep a
/// signed end of encryption that it refused, and show it at any later time.
#[derive(Clone, Copy, PartialEq, Eq)]
pub(crate) enum Wish {
    Sync,
    TurnOff,
    /// Follow an end of encryption that began elsewhere.
    AcceptEnd,
}

/// What a phone may do with the records on the server.
pub(crate) struct Access {
    /// Opens records. The first one is the current key, and the others came before it.
    pub keys: Vec<Keys>,
    /// Encrypts what goes to the server. `None` sends plain records.
    pub seals_with: Option<Keys>,
    /// The vault to disable once every record is plain, while the user turns encryption off here.
    pub ends: Option<Header>,
}

/// Looks at the vault before anything is sent. `None` means that nothing may be sent.
pub(crate) fn check_access(
    phone: &dyn Phone,
    connection: Connection<'_>,
    state: &mut State,
    wish: Wish,
) -> Result<Option<Access>, ClientError> {
    let mut held = load_keys(phone)?;
    let header = read_vault(connection)?;
    let retired = if held.is_some() || header.is_some() {
        read_retired(connection)?
    } else {
        Vec::new()
    };
    let is_off = state.encryption == Encryption::Off && held.is_none() && header.is_none();
    // After the end, the epoch only keeps the server from showing the old vault again.
    let seen = if is_off { 0 } else { state.epoch };
    let turning_off = wish == Wish::TurnOff;
    let found = standing(held.as_ref(), seen, header.as_ref(), &retired, turning_off);
    let (encryption, epoch) = match found {
        Ok(Standing::Off) => (Encryption::Off, state.epoch),
        // One is less than any epoch that a key confirmed. It only stops the server from taking
        // back that there is a vault.
        Ok(Standing::Locked) => (Encryption::Locked, state.epoch.max(1)),
        Ok(Standing::Unlocked) => {
            let epoch = header.as_ref().map_or(state.epoch, |header| header.epoch);
            (Encryption::On, epoch)
        }
        Ok(Standing::Ended) | Err(VaultError::Unproven) if wish != Wish::AcceptEnd => {
            (Encryption::Doubtful, state.epoch)
        }
        Ok(Standing::Ended) | Err(VaultError::Unproven) if header.is_none() => (Encryption::Off, 0),
        // The account was encrypted again since, with a key that this phone knows nothing about.
        Ok(Standing::Ended) | Err(VaultError::Unproven) => {
            phone.save_key(None)?;
            held = None;
            (Encryption::Locked, 1)
        }
        Err(error) => return Err(error.into()),
    };
    if (state.encryption, state.epoch) != (encryption, epoch) {
        (state.encryption, state.epoch) = (encryption, epoch);
        if encryption == Encryption::Off {
            state.unsettle();
        }
        state.save(phone)?;
    }
    let keys = held.map_or_else(Vec::new, |held| collect_keys(held, &retired));
    Ok(match encryption {
        Encryption::Off => Some(Access {
            keys,
            seals_with: None,
            ends: None,
        }),
        Encryption::On => Some(Access {
            seals_with: keys.first().filter(|_| !turning_off).cloned(),
            keys,
            ends: header.filter(|_| turning_off),
        }),
        Encryption::Locked | Encryption::Doubtful => None,
    })
}

/// The key and those that it replaced, one after the other.
fn collect_keys(held: Keys, retired: &[RetiredKey]) -> Vec<Keys> {
    let mut keys = vec![held];
    // Each key replaced at most one other, so this ends.
    while keys.len() <= retired.len() {
        let older = keys
            .last()
            .and_then(|key| retired.iter().find_map(|old| key.open_retired(old).ok()));
        let Some(older) = older else { break };
        keys.push(older);
    }
    keys
}

fn load_keys(phone: &dyn Phone) -> Result<Option<Keys>, ClientError> {
    let Some(text) = phone.load_key()? else {
        return Ok(None);
    };
    let keys = Keys::import(&text).map_err(|error| ClientError::Phone {
        reason: error.to_string(),
    })?;
    Ok(Some(keys))
}

/// `None` where the account has no vault, or the server keeps none at all.
pub(crate) fn read_vault(connection: Connection<'_>) -> Result<Option<Header>, ClientError> {
    match connection.get::<Data<Header>>(VAULT) {
        Ok(Data { data }) => Ok(Some(data)),
        Err(error) if is_missing(&error) => Ok(None),
        Err(error) => Err(error),
    }
}

#[derive(Deserialize)]
struct RetiredKeys {
    items: Vec<RetiredKey>,
}

fn read_retired(connection: Connection<'_>) -> Result<Vec<RetiredKey>, ClientError> {
    match connection.get::<RetiredKeys>("/api/auth/vault/retired") {
        Ok(RetiredKeys { items }) => Ok(items),
        Err(error) if is_missing(&error) => Ok(Vec::new()),
        Err(error) => Err(error),
    }
}

fn is_missing(error: &ClientError) -> bool {
    matches!(error, ClientError::Refused { code, .. } if code == "VAULT_MISSING" || code == "NOT_FOUND")
}

fn is_conflict(error: &ClientError) -> bool {
    matches!(error, ClientError::Refused { code, .. } if code == "VAULT_CONFLICT")
}

fn refuse(code: &str, reason: &str) -> ClientError {
    ClientError::Refused {
        code: code.to_owned(),
        reason: reason.to_owned(),
    }
}

/// Whether the server would let encryption end. Asked before anything is sent in plain text and
/// before the end is signed, which cannot be taken back.
pub(crate) fn check_disable(connection: Connection<'_>) -> Result<(), ClientError> {
    connection.ask(DISABLE)
}

/// Deletes the vault. Every record has to be plain before.
pub(crate) fn disable(
    phone: &dyn Phone,
    connection: Connection<'_>,
    access: &Access,
    state: &mut State,
) -> Result<(), ClientError> {
    let (Some(header), Some(keys)) = (&access.ends, access.keys.first()) else {
        return Ok(());
    };
    let result = check_disable(connection).and_then(|()| {
        let request = keys.disable(header, Some(state.epoch))?;
        connection.write(Method::Post, DISABLE, &request)
    });
    match result {
        // The next look at the vault tells what happened to it.
        Err(error) if is_conflict(&error) || is_missing(&error) => return Ok(()),
        result => result?,
    };
    // A server that keeps the vault after this answer has an old one.
    state.epoch = header.epoch + 1;
    state.save(phone)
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
        let mut slots = vec![wrap_recovery_key(keys, &self.recovery_key)?];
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

fn keep(
    phone: &dyn Phone,
    keys: &Keys,
    epoch: i64,
    encryption: Encryption,
) -> Result<(), ClientError> {
    phone.save_key(Some(keys.export().to_string()))?;
    let mut state = State::load(phone)?;
    (state.encryption, state.epoch) = (encryption, epoch);
    state.save(phone)
}

/// Makes a key, and encrypts everything on the server with it. If this stops after the key was
/// made, the next sync goes on, or the phone asks to be unlocked first.
#[uniffi::export]
pub fn turn_on_encryption(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
    username: &str,
    password: &str,
    ways: &NewWays,
) -> Result<Status, ClientError> {
    // Whatever an older key encrypted has to become plain before this phone forgets that key.
    let before = synchronize(phone, server, token)?;
    if before.encryption != Encryption::Off {
        return Err(refuse("VAULT_EXISTS", "This account is encrypted already."));
    }
    with_fresh_session(server, username, password, |session| {
        #[derive(Deserialize)]
        struct Next {
            epoch: i64,
        }
        let connection = Connection {
            server,
            token: &session.token,
        };
        let Data { data: next } = connection.get::<Data<Next>>("/api/auth/vault/next")?;
        let epoch = next.epoch.max(State::load(phone)?.epoch + 1);
        let keys = Keys::generate(&mut OsRandom);
        let request = keys.create(ways.wrap(&keys, session)?, epoch)?;
        connection.write(Method::Post, VAULT, &request)?;
        keep(phone, &keys, epoch, Encryption::On)
    })?;
    synchronize(phone, server, token)
}

/// Makes every record on the server plain, and then deletes the key there. If this stops, the
/// account stays encrypted, and the next sync encrypts again what is plain already.
#[uniffi::export]
pub fn turn_off_encryption(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
) -> Result<Status, ClientError> {
    synchronize_with(phone, server, token, Wish::TurnOff)
}

/// Makes another key, and encrypts everything on the server again with it. The old key and the old
/// ways to unlock open nothing that is stored from then on.
#[uniffi::export]
pub fn replace_key(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
    username: &str,
    password: &str,
    ways: &NewWays,
) -> Result<Status, ClientError> {
    with_fresh_session(server, username, password, |session| {
        let connection = Connection { server, token };
        let (header, old, seen) = require_unlocked(phone, connection)?;
        let keys = Keys::generate(&mut OsRandom);
        let slots = ways.wrap(&keys, session)?;
        let (request, next) = keys.rotate(&mut OsRandom, &old, &header, slots, Some(seen), None)?;
        match connection.write(Method::Post, "/api/auth/vault/rotate", &request) {
            Err(error) if is_conflict(&error) => return Err(ClientError::Changing),
            result => result?,
        };
        keep(phone, &keys, next.epoch, Encryption::On)
    })?;
    synchronize(phone, server, token)
}

/// The vault with its key, for a change that needs both.
fn require_unlocked(
    phone: &dyn Phone,
    connection: Connection<'_>,
) -> Result<(Header, Keys, i64), ClientError> {
    let header = read_vault(connection)?;
    let state = State::load(phone)?;
    let (Some(header), Some(keys)) = (header, load_keys(phone)?) else {
        return Err(refuse(
            "LOCKED",
            "Unlock the encryption on this phone first.",
        ));
    };
    if keys.kid().to_string() != header.kid {
        return Err(refuse(
            "LOCKED",
            "Unlock the encryption on this phone first.",
        ));
    }
    keys.verify(&header, Some(state.epoch))?;
    Ok((header, keys, state.epoch))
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
/// when the account is not encrypted.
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
    let Some(header) = read_vault(connection)? else {
        return Err(refuse("VAULT_MISSING", "This account is not encrypted."));
    };
    let seen = State::load(phone)?.epoch;
    let mut failure = refuse(
        "WAY_MISSING",
        "This account cannot be unlocked like that. Choose another way.",
    );
    for slot in header.slots.iter().filter(|slot| slot.kind == kind) {
        match vault::unlock(&header, &slot.id, secret, Some(seen)) {
            Ok(keys) => {
                keep(phone, &keys, header.epoch, Encryption::On)?;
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
    Ok(header.map_or_else(Vec::new, |header| {
        header.slots.into_iter().map(Way::from).collect()
    }))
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
        let stays = |slot: &Slot| slot.id != id && slot.kind == SlotKind::RecoveryKey;
        if !header.slots.iter().any(stays) {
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
        let (header, keys, seen) = require_unlocked(phone, connection)?;
        let changes = change(keys.change(&header, Some(seen)), &keys, &header)?;
        let (request, next) = changes.finish()?;
        match connection.write(Method::Patch, VAULT, &request) {
            Err(error) if is_conflict(&error) => continue,
            result => result?,
        };
        let mut state = State::load(phone)?;
        state.epoch = next.epoch;
        state.save(phone)?;
        return Ok(next.slots.into_iter().map(Way::from).collect());
    }
    Err(ClientError::Changing)
}

/// The user confirms that encryption was turned off elsewhere. This phone then sends plain records,
/// also in place of those that only its key still opens, and forgets the key. If this stops before
/// that, the next sync asks again.
#[uniffi::export]
pub fn accept_unencrypted(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
) -> Result<Status, ClientError> {
    synchronize_with(phone, server, token, Wish::AcceptEnd)
}

/// Forgets the key, for a phone that signs out.
#[uniffi::export]
pub fn lock(phone: &dyn Phone) -> Result<(), ClientError> {
    phone.save_key(None)?;
    let mut state = State::load(phone)?;
    if state.encryption == Encryption::On {
        state.encryption = Encryption::Locked;
        state.save(phone)?;
    }
    Ok(())
}
