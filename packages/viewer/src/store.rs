use std::cmp::Reverse;
use std::collections::{BTreeMap, HashMap, HashSet};
use std::sync::{Mutex, MutexGuard, PoisonError};

use async_trait::async_trait;
use jiff::civil::Date;
use morpheus_core::{DomainResult, NightEntry, RecordReader};
use morpheus_domain::NightSource;
use morpheus_records::{Body, Content, Kind, Record, Ring, Tag, VersionedRecording};
use uuid::Uuid;

/// The opened records of one account, in the memory of the page that shows them.
#[derive(Default)]
pub(crate) struct Store {
    held: Mutex<Held>,
}

#[derive(Default)]
struct Held {
    /// Everything but the recordings.
    records: BTreeMap<(Kind, Uuid), (i64, Body)>,
    /// `None` for a night whose recording the server does not have.
    recordings: HashMap<Uuid, Option<VersionedRecording>>,
    /// Recordings that a report asked for and that nobody looked for yet.
    wanted: HashSet<Uuid>,
    synced_at_ms: Option<i64>,
}

impl Store {
    fn lock(&self) -> MutexGuard<'_, Held> {
        self.held.lock().unwrap_or_else(PoisonError::into_inner)
    }

    pub fn put(&self, kind: Kind, id: Uuid, revision: i64, body: Option<Body>) {
        let mut held = self.lock();
        match body {
            Some(body) => {
                held.records.insert((kind, id), (revision, body));
            }
            None => {
                held.records.remove(&(kind, id));
                if kind == Kind::Night {
                    held.recordings.remove(&id);
                }
            }
        }
    }

    pub fn put_recording(&self, night_id: Uuid, recording: Option<VersionedRecording>) {
        self.lock().recordings.insert(night_id, recording);
    }

    /// The server can have recordings by now that it lacked before.
    pub fn start_update(&self, synced_at_ms: Option<i64>) {
        let mut held = self.lock();
        held.synced_at_ms = synced_at_ms;
        held.recordings.retain(|_, recording| recording.is_some());
    }

    /// For another history of the account, in which the old revisions mean nothing.
    pub fn clear(&self) {
        *self.lock() = Held::default();
    }

    /// What the reports since the last call lacked.
    pub fn take_wanted(&self) -> Vec<Uuid> {
        self.lock().wanted.drain().collect()
    }
}

impl Held {
    /// Whether the night came from the sensors of a phone, so that it has a recording.
    fn is_tracked(&self, night_id: Uuid) -> bool {
        matches!(
            self.records.get(&(Kind::Night, night_id)),
            Some((_, Body::Night(night))) if night.source == NightSource::Recorded
        )
    }

    fn nights(&self) -> impl Iterator<Item = NightEntry> {
        self.records
            .iter()
            .filter_map(|((_, id), held)| match held {
                (revision, Body::Night(night)) => Some(NightEntry {
                    id: *id,
                    revision: *revision,
                    night: night.clone(),
                }),
                _ => None,
            })
    }
}

/// The same answers as `morpheus-database` gives for records that the server can read. The user is
/// always the one who unlocked the page.
#[async_trait]
impl RecordReader for Store {
    async fn list_nights(
        &self,
        _user_id: Uuid,
        from: Date,
        to: Date,
    ) -> DomainResult<Vec<NightEntry>> {
        let held = self.lock();
        let mut nights: Vec<NightEntry> = held
            .nights()
            .filter(|entry| (from..=to).contains(&entry.day()))
            .collect();
        nights.sort_by_key(|entry| (entry.night.started_at_ms, entry.id));
        Ok(nights)
    }

    async fn search_nights(
        &self,
        _user_id: Uuid,
        text: &str,
        tag: Option<Tag>,
        limit: usize,
    ) -> DomainResult<Vec<NightEntry>> {
        let text = text.to_lowercase();
        let held = self.lock();
        let mut nights: Vec<NightEntry> = held
            .nights()
            .filter(|NightEntry { night, .. }| {
                night.note.to_lowercase().contains(&text)
                    && tag.is_none_or(|tag| night.tags.contains(&tag))
            })
            .collect();
        nights.sort_by_key(|entry| {
            let latest = Reverse((entry.day(), entry.night.started_at_ms));
            (latest, entry.id)
        });
        nights.truncate(limit);
        Ok(nights)
    }

    async fn find_neighbors(
        &self,
        _user_id: Uuid,
        night: &NightEntry,
    ) -> DomainResult<(Option<Uuid>, Option<Uuid>)> {
        let place = |entry: &NightEntry| (entry.night.started_at_ms, entry.id);
        let places: Vec<(i64, Uuid)> = self.lock().nights().map(|entry| place(&entry)).collect();
        let here = place(night);
        let before = places.iter().filter(|other| **other < here).max();
        let after = places.iter().filter(|other| **other > here).min();
        Ok((before.map(|(_, id)| *id), after.map(|(_, id)| *id)))
    }

    async fn list_recordings(
        &self,
        _user_id: Uuid,
        night_ids: &[Uuid],
    ) -> DomainResult<Vec<(Uuid, VersionedRecording)>> {
        let mut held = self.lock();
        let mut found = Vec::new();
        for id in night_ids {
            match held.recordings.get(id) {
                Some(Some(recording)) => found.push((*id, recording.clone())),
                Some(None) => {}
                None if held.is_tracked(*id) => {
                    held.wanted.insert(*id);
                }
                None => {}
            }
        }
        Ok(found)
    }

    async fn list_rings(
        &self,
        _user_id: Uuid,
        from_ms: i64,
        to_ms: i64,
    ) -> DomainResult<Vec<Ring>> {
        let mut rings: Vec<Ring> = self
            .lock()
            .records
            .values()
            .filter_map(|(_, body)| match body {
                Body::Ring(ring) => Some(ring.clone()),
                _ => None,
            })
            .filter(|ring| (from_ms..=to_ms).contains(&ring.started_at_ms))
            .collect();
        // Those of the same moment stay in the order of their ids.
        rings.sort_by_key(|ring| ring.started_at_ms);
        Ok(rings)
    }

    async fn find_last_sync(&self, _user_id: Uuid) -> DomainResult<Option<i64>> {
        Ok(self.lock().synced_at_ms)
    }

    async fn find(&self, _user_id: Uuid, kind: Kind, id: Uuid) -> DomainResult<Option<Record>> {
        let held = self.lock();
        Ok(held
            .records
            .get(&(kind, id))
            .map(|(revision, body)| Record {
                kind,
                id,
                revision: *revision,
                body: Some(Content::Plain(body.clone())),
            }))
    }
}
