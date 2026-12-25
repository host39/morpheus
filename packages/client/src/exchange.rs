use std::collections::{BTreeMap, BTreeSet};

use morpheus_records::{Body, Content, Kind, OpenError, ReadError};
use rsauth::vault::{OsRandom, VaultError};
use serde::{Deserialize, Serialize};
use serde_json::value::{RawValue, to_raw_value};
use uuid::Uuid;

use crate::encryption::{
    Access, Encryption, Wish, check_access, check_disable, disable, read_vault,
};
use crate::error::ClientError;
use crate::phone::{Held, Phone, Standing};
use crate::server::{Connection, Data, Method, Server};
use crate::state::{Digest, Exchanged, Key, Refused, State, digest, recording_digest};

const MOST_CHANGES: usize = 500;
/// A recording takes about 100 kB, so this is a month of nights. The server allows 16 MiB.
const MOST_BYTES: usize = 4 * 1024 * 1024;
/// How often a sync starts again because the encryption of the account changed under way.
const MOST_ATTEMPTS: u32 = 4;
/// Requests for records of an earlier key in one sync, 50 records each.
const MOST_PAGES: u32 = 1000;

/// A record that this phone and another device changed.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Conflict {
    pub kind: Kind,
    pub id: Uuid,
    /// `None` when it was deleted here.
    pub here: Option<Body>,
    /// `None` when it was deleted on the other device.
    pub there: Option<Body>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Status {
    /// Nights, alarms and so on that the server does not have as they are here.
    pub waiting: u32,
    /// Wait for the user. Nothing else waits for them.
    pub conflicts: Vec<Conflict>,
    pub encryption: Encryption,
    /// Records that this phone lacks, because they are damaged or no key here opens them.
    pub unreadable: u32,
}

#[derive(Serialize)]
struct SyncRequest<'a> {
    cursor: Option<&'a str>,
    changes: Vec<Change>,
}

#[derive(Serialize)]
struct Change {
    kind: Kind,
    id: Uuid,
    base: Option<i64>,
    body: Option<Box<RawValue>>,
}

#[derive(Deserialize)]
struct SyncResponse {
    cursor: String,
    accepted: Vec<Accepted>,
    conflicts: Vec<Record>,
    changes: Vec<Record>,
    more: bool,
    outdated: bool,
}

#[derive(Deserialize)]
struct Accepted {
    kind: Kind,
    id: Uuid,
    revision: i64,
}

#[derive(Deserialize)]
struct Record {
    kind: Kind,
    id: Uuid,
    revision: i64,
    body: Option<Box<RawValue>>,
}

/// Sends what changed here and stores what changed elsewhere, until both sides agree on everything
/// but the conflicts. It can stop anywhere, also in the middle of an upload, and start again.
///
/// It also finishes what turning encryption on or replacing the key left to do. Without the key of
/// an encrypted account it sends nothing.
///
/// The caller must not run it, or any other function that takes a [`Phone`], twice at the same time.
#[uniffi::export]
pub fn synchronize(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
) -> Result<Status, ClientError> {
    synchronize_with(phone, server, token, Wish::Sync)
}

pub(crate) fn synchronize_with(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
    wish: Wish,
) -> Result<Status, ClientError> {
    let connection = Connection { server, token };
    for _ in 0..MOST_ATTEMPTS {
        let mut state = State::load(phone)?;
        let Some(access) = check_access(phone, connection, &mut state, wish)? else {
            return Ok(describe(&Snapshot::take(phone)?, &state));
        };
        if access.ends.is_some() {
            check_disable(connection)?;
            // If this stops, plain records of this phone are true.
            state.settled = None;
            state.save(phone)?;
        }
        let mut session = Exchange {
            phone,
            connection,
            access,
            state,
            knows_vault: true,
        };
        match session.run() {
            // Another device replaced the key, or turned encryption on or off.
            Err(ClientError::Refused { code, .. }) if code.starts_with("ENCRYPTION_") => continue,
            result => result?,
        }
        if session.access.ends.is_some() {
            // Another device may still encrypt something before it notices, so one more turn follows.
            disable(phone, connection, &session.access, &mut session.state)?;
            continue;
        }
        if session.access.seals_with.is_none() && !session.access.keys.is_empty() {
            // Encryption ended, and nothing is left that needs the key.
            phone.save_key(None)?;
        }
        return Ok(describe(&Snapshot::take(phone)?, &session.state));
    }
    Err(ClientError::Changing)
}

/// Looks only at the phone.
#[uniffi::export]
pub fn find_status(phone: &dyn Phone) -> Result<Status, ClientError> {
    Ok(describe(&Snapshot::take(phone)?, &State::load(phone)?))
}

/// Ends a conflict as the user decided. The next sync tells the server. Returns false when the
/// record cannot change right now, because its alarm rings.
#[uniffi::export]
pub fn resolve(
    phone: &dyn Phone,
    kind: Kind,
    id: Uuid,
    keeps_here: bool,
) -> Result<bool, ClientError> {
    let key = (kind, id);
    let mut state = State::load(phone)?;
    let Some(Refused { revision, body }) = state.conflicts.get(&key).cloned() else {
        return Ok(true);
    };
    let theirs = body.as_ref().map(digest).transpose()?;
    if !keeps_here {
        let snapshot = Snapshot::take(phone)?;
        let here = snapshot.held.get(&key).map(|held| held.body.clone());
        if snapshot.digest(key) != theirs && !phone.replace(kind, id, here, body)? {
            return Ok(false);
        }
    }
    // What is kept here now counts as a change of what the server holds.
    state.conflicts.remove(&key);
    let digest = theirs;
    state.exchanged.insert(key, Exchanged { revision, digest });
    state.save(phone)?;
    Ok(true)
}

/// A record of the server after the encryption was taken off.
struct Received {
    kind: Kind,
    id: Uuid,
    revision: i64,
    content: Opened,
}

enum Opened {
    /// `None` for a deleted record.
    Body(Option<Body>),
    /// Nobody can read it any more.
    Damaged,
    /// Encrypted by a device that did not know that encryption was turned off. It repairs this.
    Foreign,
    /// Plain or with an earlier key, although every record has the current one. Either the server
    /// made it up, or another device is turning encryption off.
    Unproven,
}

/// One sync, with what the phone may do.
struct Exchange<'a> {
    phone: &'a dyn Phone,
    connection: Connection<'a>,
    access: Access,
    state: State,
    /// Whether an unknown key can still mean that the vault changed since the start.
    knows_vault: bool,
}

impl Exchange<'_> {
    fn run(&mut self) -> Result<(), ClientError> {
        if self.agree()? {
            self.convert()?;
        }
        self.settle()?;
        self.fetch_recordings()
    }

    /// Notes that every record has the current key now.
    fn settle(&mut self) -> Result<(), ClientError> {
        let kid = self.access.seals_with.as_ref();
        let kid = kid.map(|keys| keys.kid().to_string());
        if kid.is_some() && self.state.settled != kid {
            self.state.settled = kid;
            self.state.save(self.phone)?;
        }
        Ok(())
    }

    /// Returns whether the server has records that are not encrypted as they should be.
    fn agree(&mut self) -> Result<bool, ClientError> {
        let mut starts_over = false;
        loop {
            let snapshot = Snapshot::take(self.phone)?;
            let batch = Batch::collect(self.phone, &snapshot, &self.state, &self.access)?;
            let response = match self.send(batch.changes) {
                // The account was cleared, or the server restored from a backup.
                Err(ClientError::Refused { code, .. })
                    if code == "CURSOR_UNKNOWN" && !starts_over =>
                {
                    starts_over = true;
                    self.state.start_over();
                    continue;
                }
                response => response?,
            };
            let answered = !response.accepted.is_empty() || !response.conflicts.is_empty();
            if !batch.sent.is_empty() && !answered {
                return Err(ClientError::NotUnderstood);
            }
            for Accepted { kind, id, revision } in response.accepted {
                // The server also deletes the recording of a deleted night, which nobody sent.
                let digest = batch.sent.get(&(kind, id)).cloned().flatten();
                let held = Exchanged { revision, digest };
                self.state.exchanged.insert((kind, id), held);
                self.state.conflicts.remove(&(kind, id));
                self.state.unreadable.remove(&(kind, id));
            }
            let mut received = Vec::new();
            for record in response.conflicts.into_iter().chain(response.changes) {
                received.push(self.open(record)?);
            }
            let repairs = self.store(received)?;
            self.state.cursor = Some(response.cursor);
            self.state.save(self.phone)?;
            if !response.more && !batch.more && !repairs {
                return Ok(response.outdated);
            }
        }
    }

    /// Encrypts every record again that another key encrypted, or none. Where encryption is off or
    /// ends, it takes the encryption off instead. Each record can be done by any device, so
    /// this goes on wherever the last sync stopped.
    fn convert(&mut self) -> Result<(), ClientError> {
        let plain = self.access.seals_with.is_none();
        let mut after = 0;
        for _ in 0..MOST_PAGES {
            let path = format!("/api/v1/records/outdated?plain={plain}&after={after}");
            let page: Page = self.connection.get(&path)?;
            let Some(last) = page.items.last() else {
                return Ok(());
            };
            if last.revision <= after {
                return Err(ClientError::NotUnderstood);
            }
            after = last.revision;
            let mut changes = Vec::new();
            let mut bodies = BTreeMap::new();
            let mut received = Vec::new();
            for record in page.items {
                let record = self.open(record)?;
                let Opened::Body(Some(body)) = record.content else {
                    received.push(record);
                    continue;
                };
                changes.push(Change {
                    kind: record.kind,
                    id: record.id,
                    base: Some(record.revision),
                    body: Some(write(&self.access, record.id, body.clone())?),
                });
                bodies.insert((record.kind, record.id), body);
            }
            let mut cursor = self.state.cursor.clone();
            let mut more = false;
            if !changes.is_empty() {
                let response = self.send(changes)?;
                // For the phone, this is a change by another device that says nothing new.
                for Accepted { kind, id, revision } in response.accepted {
                    received.extend(bodies.remove(&(kind, id)).map(|body| Received {
                        kind,
                        id,
                        revision,
                        content: Opened::Body(Some(body)),
                    }));
                }
                for record in response.conflicts.into_iter().chain(response.changes) {
                    received.push(self.open(record)?);
                }
                cursor = Some(response.cursor);
                more = response.more;
            }
            let repairs = self.store(received)?;
            self.state.cursor = cursor;
            self.state.save(self.phone)?;
            if more || repairs {
                self.agree()?;
            }
        }
        Err(ClientError::Changing)
    }

    fn send(&self, changes: Vec<Change>) -> Result<SyncResponse, ClientError> {
        let path = match self.access.ends {
            Some(_) => "/api/v1/decrypt",
            None => "/api/v1/sync",
        };
        let cursor = self.state.cursor.as_deref();
        let request = SyncRequest { cursor, changes };
        let answer = self.connection.write(Method::Post, path, &request)?;
        serde_json::from_slice(&answer).map_err(|_| ClientError::NotUnderstood)
    }

    fn open(&mut self, record: Record) -> Result<Received, ClientError> {
        let Record {
            kind,
            id,
            revision,
            body,
        } = record;
        let content = match body {
            Some(body) => self.open_body(kind, id, &body)?,
            None => Opened::Body(None),
        };
        Ok(Received {
            kind,
            id,
            revision,
            content,
        })
    }

    fn open_body(&mut self, kind: Kind, id: Uuid, body: &RawValue) -> Result<Opened, ClientError> {
        // A newer app wrote something that this one would lose.
        let content = Content::read(kind, body.get()).map_err(|_| ClientError::NotUnderstood)?;
        let is_late = self.is_settled() && self.state.settled.as_deref() != content.kid();
        match content.open(kind, id, &self.access.keys) {
            Ok(body) if is_late && !self.is_known(id, &body)? => {
                self.check_vault()?;
                Ok(Opened::Unproven)
            }
            Ok(body) => Ok(Opened::Body(Some(body))),
            Err(OpenError::Vault(VaultError::OtherKey)) => {
                self.check_vault()?;
                Ok(match self.access.seals_with {
                    Some(_) => Opened::Damaged,
                    None => Opened::Foreign,
                })
            }
            Err(OpenError::Vault(VaultError::UnknownAlgorithm(_)))
            | Err(OpenError::Read(ReadError::Json(_) | ReadError::Invalid(_))) => {
                Err(ClientError::NotUnderstood)
            }
            Err(OpenError::Vault(_)) => Ok(Opened::Damaged),
        }
    }

    /// Whether every record had the current key before.
    fn is_settled(&self) -> bool {
        let keys = self.access.seals_with.as_ref();
        keys.is_some_and(|keys| self.state.settled == Some(keys.kid().to_string()))
    }

    /// Whether the body says nothing that this phone does not know already.
    fn is_known(&self, id: Uuid, body: &Body) -> Result<bool, ClientError> {
        if let Body::Recording(recording) = body {
            return Ok(self.phone.read_recording(id)?.as_ref() == Some(recording));
        }
        let key = (body.kind(), id);
        let theirs = digest(body)?;
        let is_waiting = |refused: &Refused| refused.body.as_ref() == Some(body);
        Ok(self.state.server_digest(key) == Some(&theirs)
            || self.state.conflicts.get(&key).is_some_and(is_waiting)
            || Snapshot::take(self.phone)?.digest(key) == Some(theirs))
    }

    /// A record with an unknown key can mean that another device replaced the key a moment ago.
    fn check_vault(&mut self) -> Result<(), ClientError> {
        if !self.knows_vault {
            return Ok(());
        }
        self.knows_vault = false;
        let current = read_vault(self.connection)?.map(|header| header.kid);
        let known = match self.access.ends.is_some() || self.access.seals_with.is_some() {
            true => self.access.keys.first().map(|keys| keys.kid().to_string()),
            false => None,
        };
        if current == known {
            return Ok(());
        }
        Err(ClientError::Refused {
            code: "ENCRYPTION_KEY_REPLACED".to_owned(),
            reason: "The encryption key was replaced.".to_owned(),
        })
    }

    /// Returns whether the phone has something to send in place of what it received.
    fn store(&mut self, records: Vec<Received>) -> Result<bool, ClientError> {
        let mut repairs = false;
        // The user may have changed something while the request was under way.
        let mut receiver = Receiver {
            phone: self.phone,
            snapshot: Snapshot::take(self.phone)?,
            state: &mut self.state,
        };
        for Received {
            kind,
            id,
            revision,
            content,
        } in records
        {
            let key = (kind, id);
            match content {
                Opened::Body(body) => repairs |= receiver.receive(key, revision, body)?,
                Opened::Damaged => repairs |= receiver.replace_damaged(key, revision),
                Opened::Foreign | Opened::Unproven => {
                    receiver.state.unreadable.insert(key);
                }
            }
        }
        Ok(repairs)
    }

    fn fetch_recordings(&mut self) -> Result<(), ClientError> {
        for id in Snapshot::take(self.phone)?.find_missing_recordings(&self.state) {
            let path = format!("/api/v1/recordings/{id}");
            let recording: Data<Box<RawValue>> = match self.connection.get(&path) {
                // Another phone has not sent it yet, or the night was deleted since the last answer.
                Err(ClientError::Refused { code, .. }) if code == "ENTITY_NOT_FOUND" => continue,
                response => response?,
            };
            match self.open_body(Kind::Recording, id, &recording.data)? {
                Opened::Body(body) => {
                    self.phone.replace(Kind::Recording, id, None, body)?;
                }
                Opened::Damaged | Opened::Foreign | Opened::Unproven => {
                    self.state.unreadable.insert((Kind::Recording, id));
                    self.state.save(self.phone)?;
                }
            }
        }
        Ok(())
    }
}

#[derive(Deserialize)]
struct Page {
    items: Vec<Record>,
}

/// The JSON of a record as the server may have it.
fn write(access: &Access, id: Uuid, body: Body) -> Result<Box<RawValue>, ClientError> {
    let content = match &access.seals_with {
        Some(keys) => Content::seal(&body, id, keys, &mut OsRandom)?,
        None => Content::Plain(body),
    };
    to_raw_value(&content).map_err(|_| ClientError::NotUnderstood)
}

fn describe(snapshot: &Snapshot, state: &State) -> Status {
    let waiting: BTreeSet<Uuid> = snapshot
        .find_changes(state)
        .into_iter()
        .map(|(_, id)| id)
        .collect();
    Status {
        waiting: waiting.len() as u32,
        conflicts: state
            .conflicts
            .iter()
            .map(|(key, refused)| Conflict {
                kind: key.0,
                id: key.1,
                here: snapshot.held.get(key).map(|held| held.body.clone()),
                there: refused.body.clone(),
            })
            .collect(),
        encryption: state.encryption,
        unreadable: state.unreadable.len() as u32,
    }
}

/// What the phone holds at one moment.
struct Snapshot {
    held: BTreeMap<Key, Held>,
    digests: BTreeMap<Key, String>,
}

impl Snapshot {
    fn take(phone: &dyn Phone) -> Result<Self, ClientError> {
        let held: BTreeMap<Key, Held> = phone
            .list()?
            .into_iter()
            .map(|held| ((held.body.kind(), held.id), held))
            .collect();
        let mut digests = held
            .iter()
            .map(|(key, held)| Ok((*key, digest(&held.body)?)))
            .collect::<Result<BTreeMap<_, _>, ClientError>>()?;
        for id in phone.list_recordings()? {
            digests.extend(recording_digest().map(|digest| ((Kind::Recording, id), digest)));
        }
        Ok(Self { held, digests })
    }

    fn digest(&self, key: Key) -> Digest {
        self.digests.get(&key).cloned()
    }

    /// Records that differ from what the server holds, without those that wait for the user.
    fn find_changes(&self, state: &State) -> BTreeSet<Key> {
        self.digests
            .keys()
            .chain(state.exchanged.keys())
            .filter(|key| self.digests.get(key).map(String::as_str) != state.server_digest(**key))
            // The server deletes readings together with their night.
            .filter(|key| key.0 != Kind::Recording || self.digests.contains_key(key))
            .filter(|key| self.is_settled(state, **key))
            .copied()
            .collect()
    }

    /// Nights whose readings only the server has, because the user got the night back.
    fn find_missing_recordings(&self, state: &State) -> Vec<Uuid> {
        state
            .exchanged
            .iter()
            .filter(|(key, held)| key.0 == Kind::Recording && held.digest.is_some())
            .filter(|(key, _)| !self.digests.contains_key(key) && self.is_settled(state, **key))
            .map(|(key, _)| key.1)
            .collect()
    }

    /// Whether the user has nothing to decide first. Readings follow their night.
    fn is_settled(&self, state: &State, key: Key) -> bool {
        let night = (Kind::Night, key.1);
        let follows = key.0 != Kind::Recording || self.held.contains_key(&night);
        let owner = if key.0 == Kind::Recording { night } else { key };
        follows && !state.conflicts.contains_key(&owner)
    }

    fn set(&mut self, key: Key, body: Option<Body>, digest: Digest) {
        self.held.remove(&key);
        self.digests.remove(&key);
        if key.0 == Kind::Night && digest.is_none() {
            // The phone deletes the recording together with its night.
            self.digests.remove(&(Kind::Recording, key.1));
        }
        self.digests.extend(digest.map(|digest| (key, digest)));
        self.held.extend(body.map(|body| {
            let standing = Standing::Normal;
            let id = key.1;
            (key, Held { id, body, standing })
        }));
    }
}

/// The changes of one request.
struct Batch {
    changes: Vec<Change>,
    sent: BTreeMap<Key, Digest>,
    /// There are more changes than fit.
    more: bool,
}

impl Batch {
    fn collect(
        phone: &dyn Phone,
        snapshot: &Snapshot,
        state: &State,
        access: &Access,
    ) -> Result<Self, ClientError> {
        let mut batch = Self {
            changes: Vec::new(),
            sent: BTreeMap::new(),
            more: false,
        };
        let mut keys: Vec<Key> = snapshot.find_changes(state).into_iter().collect();
        // What the user wrote goes first. Readings are large and can follow.
        keys.sort_by_key(|(kind, _)| *kind == Kind::Recording);
        let mut bytes = 0;
        for key in keys {
            let (kind, id) = key;
            let body = if kind == Kind::Recording && snapshot.digests.contains_key(&key) {
                let Some(recording) = phone.read_recording(id)? else {
                    // Deleted a moment ago.
                    continue;
                };
                Some(Body::Recording(recording))
            } else {
                snapshot.held.get(&key).map(|held| held.body.clone())
            };
            // One record that the server refuses would stop all others. It stays on the phone and
            // counts as waiting.
            if body.as_ref().is_some_and(|body| body.check().is_err()) {
                continue;
            }
            let body = body.map(|body| write(access, id, body)).transpose()?;
            bytes += body.as_ref().map_or(0, |body| body.get().len());
            let full = batch.changes.len() == MOST_CHANGES || bytes > MOST_BYTES;
            if full && !batch.changes.is_empty() {
                batch.more = true;
                break;
            }
            let base = state.exchanged.get(&key).map(|held| held.revision);
            batch.sent.insert(key, snapshot.digest(key));
            batch.changes.push(Change {
                kind,
                id,
                base,
                body,
            });
        }
        Ok(batch)
    }
}

/// Stores what the server sent.
struct Receiver<'a> {
    phone: &'a dyn Phone,
    snapshot: Snapshot,
    state: &'a mut State,
}

impl Receiver<'_> {
    /// Returns whether the server still holds what the user changed here since.
    fn receive(
        &mut self,
        key: Key,
        revision: i64,
        body: Option<Body>,
    ) -> Result<bool, ClientError> {
        self.state.unreadable.remove(&key);
        let theirs = body.as_ref().map(digest).transpose()?;
        let is_known = theirs.is_some() && self.state.server_digest(key) == theirs.as_deref();
        let is_edited = is_known && self.snapshot.digest(key) != theirs;
        if self.takes(key, &body, &theirs)? {
            self.state.conflicts.remove(&key);
            let digest = theirs;
            self.state
                .exchanged
                .insert(key, Exchanged { revision, digest });
            Ok(is_edited)
        } else {
            self.state.conflicts.insert(key, Refused { revision, body });
            Ok(false)
        }
    }

    /// Lets the copy of this phone take the place of a record that nobody can read. Returns false
    /// without one.
    fn replace_damaged(&mut self, key: Key, revision: i64) -> bool {
        self.state.conflicts.remove(&key);
        let digest = None;
        self.state
            .exchanged
            .insert(key, Exchanged { revision, digest });
        let repairs = self.snapshot.digest(key).is_some();
        if !repairs {
            self.state.unreadable.insert(key);
        }
        repairs
    }

    /// Whether the user deleted a night that the server still has.
    fn is_deleted_here(&self, night_id: Uuid) -> bool {
        let night = (Kind::Night, night_id);
        let known = self.state.server_digest(night).is_some();
        !self.snapshot.held.contains_key(&night)
            && (known || self.state.conflicts.contains_key(&night))
    }

    /// Whether the phone knows now what the server holds. Otherwise the user decides.
    fn takes(
        &mut self,
        key: Key,
        body: &Option<Body>,
        theirs: &Digest,
    ) -> Result<bool, ClientError> {
        let (kind, id) = key;
        let here = self.snapshot.digest(key);
        if here == *theirs {
            return Ok(true);
        }
        let known = self.state.exchanged.get(&key);
        if theirs.is_some() && self.state.server_digest(key) == theirs.as_deref() {
            // The server holds what it held before, only encrypted with another key. What the user
            // did here since then goes there with the next sync.
            return Ok(true);
        }
        let unchanged = here.as_deref() == known.and_then(|held| held.digest.as_deref());
        if kind == Kind::Recording && (theirs.is_none() || self.is_deleted_here(id)) {
            // Readings follow their night. If it stays or comes back, they are sent or fetched.
            return Ok(true);
        }
        let held = self.snapshot.held.get(&key);
        let standing = held.map_or(Standing::Normal, |held| held.standing);
        let may_replace = match standing {
            _ if kind == Kind::Recording => true,
            Standing::Normal => unchanged,
            Standing::Default => unchanged || known.is_none(),
            Standing::Needed => unchanged && theirs.is_some(),
        };
        let old = held.map(|held| held.body.clone());
        if !may_replace || !self.phone.replace(kind, id, old, body.clone())? {
            return Ok(false);
        }
        let held = body.clone().filter(|_| kind != Kind::Recording);
        self.snapshot.set(key, held, theirs.clone());
        Ok(true)
    }
}
