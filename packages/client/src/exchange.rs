use std::collections::{BTreeMap, BTreeSet};

use morpheus_records::{Body, Kind, VersionedRecording};
use serde::{Deserialize, Serialize};
use serde_json::value::{RawValue, to_raw_value};
use uuid::Uuid;

use crate::error::ClientError;
use crate::phone::{Held, Phone, Standing};
use crate::server::{Method, Request, Server, call};
use crate::state::{Digest, Exchanged, Key, Refused, State, digest, recording_digest};

const MOST_CHANGES: usize = 500;
/// A recording takes about 100 kB, so this is a month of nights. The server allows 16 MiB.
const MOST_BYTES: usize = 4 * 1024 * 1024;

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
/// The caller must not run it, or [`resolve`], twice at the same time.
#[uniffi::export]
pub fn synchronize(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
) -> Result<Status, ClientError> {
    let mut state = State::load(phone)?;
    let mut starts_over = false;
    loop {
        let snapshot = Snapshot::take(phone)?;
        let batch = Batch::collect(phone, &snapshot, &state)?;
        let response = match exchange(server, token, state.cursor.as_deref(), batch.changes) {
            // The account was cleared, or the server restored from a backup.
            Err(ClientError::Refused { code, .. }) if code == "CURSOR_UNKNOWN" && !starts_over => {
                starts_over = true;
                state = State::default();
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
            state.exchanged.insert((kind, id), held);
            state.conflicts.remove(&(kind, id));
        }
        // The user may have changed something while the request was under way.
        let mut receiver = Receiver {
            phone,
            snapshot: Snapshot::take(phone)?,
            state: &mut state,
        };
        for record in response.conflicts.into_iter().chain(response.changes) {
            receiver.receive(record)?;
        }
        state.cursor = Some(response.cursor);
        state.save(phone)?;
        if !response.more && !batch.more {
            fetch_recordings(phone, server, token, &state)?;
            return Ok(describe(&Snapshot::take(phone)?, &state));
        }
    }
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

fn exchange(
    server: &dyn Server,
    token: &str,
    cursor: Option<&str>,
    changes: Vec<Change>,
) -> Result<SyncResponse, ClientError> {
    let body = serde_json::to_vec(&SyncRequest { cursor, changes })
        .map_err(|_| ClientError::NotUnderstood)?;
    call(
        server,
        Request {
            method: Method::Post,
            path: "/api/v1/sync".to_owned(),
            token: Some(token.to_owned()),
            body,
        },
    )
}

#[derive(Deserialize)]
struct NightResponse {
    data: NightDetails,
}

#[derive(Deserialize)]
struct NightDetails {
    recording: Option<VersionedRecording>,
}

fn fetch_recordings(
    phone: &dyn Phone,
    server: &dyn Server,
    token: &str,
    state: &State,
) -> Result<(), ClientError> {
    for id in Snapshot::take(phone)?.find_missing_recordings(state) {
        let request = Request {
            method: Method::Get,
            path: format!("/api/v1/nights/{id}"),
            token: Some(token.to_owned()),
            body: Vec::new(),
        };
        let night: NightResponse = match call(server, request) {
            // Deleted since the last answer. The next sync tells.
            Err(ClientError::Refused { code, .. }) if code == "ENTITY_NOT_FOUND" => continue,
            response => response?,
        };
        if let Some(recording) = night.data.recording {
            phone.replace(Kind::Recording, id, None, Some(Body::Recording(recording)))?;
        }
    }
    Ok(())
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
    fn collect(phone: &dyn Phone, snapshot: &Snapshot, state: &State) -> Result<Self, ClientError> {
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
            let body = body.as_ref().map(to_raw_value).transpose();
            let body = body.map_err(|_| ClientError::NotUnderstood)?;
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
    fn receive(&mut self, record: Record) -> Result<(), ClientError> {
        let Record {
            kind,
            id,
            revision,
            body,
        } = record;
        let key = (kind, id);
        // A newer app wrote something that this one would lose.
        let body = body
            .map(|body| Body::read(kind, body.get()))
            .transpose()
            .map_err(|_| ClientError::NotUnderstood)?;
        let theirs = body.as_ref().map(digest).transpose()?;
        if self.takes(key, &body, &theirs)? {
            self.state.conflicts.remove(&key);
            let digest = theirs;
            self.state
                .exchanged
                .insert(key, Exchanged { revision, digest });
        } else {
            self.state.conflicts.insert(key, Refused { revision, body });
        }
        Ok(())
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
