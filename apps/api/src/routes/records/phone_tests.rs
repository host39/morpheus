//! Phones that sync through `morpheus-client` with the real app and database.

use std::collections::BTreeMap;
use std::sync::{Arc, Mutex, MutexGuard};

use axum::Router;
use axum::body::Body as RequestBody;
use axum::http::Request as HttpRequest;
use morpheus_client::{
    Answer, ClientError, ExportFile, Held, Method, Phone, PhoneError, Request, Server, Session,
    SignUps, Standing, Status, Unreachable, export_records, find_status, greet, resolve, sign_in,
    sign_out, sign_up, synchronize,
};
use morpheus_database::DbPool;
use morpheus_database::operations::migrate;
use morpheus_domain::{Epoch, NightSource};
use morpheus_records::{
    Alarm, Body, Challenge, ChallengeUse, Content, Difficulty, Graph, Kind, Lullaby, LullabySound,
    Night, Outcome, Ring, SETTINGS_ID, Settings, Tag, VersionedRecording, Weekday,
};
use tokio::runtime::Handle;
use uuid::Uuid;

use crate::helpers::testing::{PASSWORD, SERVER, SETUP_TOKEN, app_on};

/// Something that goes wrong, or happens at the same time, with one request.
type Accident = Box<dyn FnOnce() -> bool + Send>;

/// The network between a phone and the app.
struct Network {
    app: Router,
    address: &'static str,
    runtime: Handle,
    devices: Mutex<BTreeMap<String, String>>,
    accident: Mutex<Option<Accident>>,
    /// Requests that still work before the connection breaks, if it does.
    left: Mutex<Option<usize>>,
}

impl Network {
    fn new(app: Router) -> Self {
        Self {
            app,
            address: SERVER,
            runtime: Handle::current(),
            devices: Mutex::default(),
            accident: Mutex::default(),
            left: Mutex::default(),
        }
    }

    /// Runs `accident` once the server has handled the next exchange of records. If that returns true, the
    /// answer gets lost.
    fn plan(&self, accident: impl FnOnce() -> bool + Send + 'static) {
        *self.accident.lock().expect("lock") = Some(Box::new(accident));
    }
}

impl Server for Network {
    fn address(&self) -> String {
        self.address.to_owned()
    }

    fn load_device(&self, username: String) -> Option<String> {
        self.devices.lock().expect("lock").get(&username).cloned()
    }

    fn save_device(&self, username: String, token: String) {
        self.devices.lock().expect("lock").insert(username, token);
    }

    fn send(&self, request: Request) -> Result<Answer, Unreachable> {
        let lost = || Unreachable::Failed {
            reason: "connection reset".to_owned(),
        };
        // The server handles the last request before the break, but nobody hears about it.
        let breaks = match &mut *self.left.lock().expect("lock") {
            Some(0) => return Err(lost()),
            Some(left) => {
                *left -= 1;
                *left == 0
            }
            None => false,
        };
        let exchanges = request.path.ends_with("/v1/sync");
        let method = match request.method {
            Method::Get => "GET",
            Method::Post => "POST",
            Method::Patch => "PATCH",
            Method::Put => "PUT",
        };
        let mut builder = HttpRequest::builder()
            .method(method)
            .uri(request.path)
            .header("content-type", "application/json");
        if let Some(token) = request.token {
            builder = builder.header("authorization", format!("Bearer {token}"));
        }
        let request = builder
            .body(RequestBody::from(request.body))
            .expect("request");
        let response = self
            .runtime
            .block_on(crate::helpers::testing::send(self.app.clone(), request));
        let accident = match exchanges {
            true => self.accident.lock().expect("lock").take(),
            false => None,
        };
        if accident.is_some_and(|accident| accident()) || breaks {
            return Err(lost());
        }
        Ok(Answer {
            status: response.status.as_u16(),
            body: response.text.into_bytes(),
        })
    }
}

#[derive(Default)]
struct Storage {
    records: BTreeMap<(Kind, Uuid), Body>,
    /// Alarms that are on.
    on: Vec<Uuid>,
    settings_touched: bool,
    state: Option<String>,
    key: Option<String>,
    vault_memory: BTreeMap<String, String>,
}

struct Pocket(Mutex<Storage>);

impl Pocket {
    /// A phone on which the app was just installed.
    fn new() -> Arc<Self> {
        let settings = ((Kind::Settings, SETTINGS_ID), settings(480));
        Arc::new(Self(Mutex::new(Storage {
            records: BTreeMap::from([settings]),
            ..Storage::default()
        })))
    }

    fn lock(&self) -> MutexGuard<'_, Storage> {
        self.0.lock().expect("lock")
    }

    fn put(&self, id: Uuid, body: Body) {
        let mut storage = self.lock();
        storage.settings_touched |= body.kind() == Kind::Settings;
        storage.records.insert((body.kind(), id), body);
    }

    fn delete(&self, kind: Kind, id: Uuid) {
        let mut storage = self.lock();
        storage.records.remove(&(kind, id));
        if kind == Kind::Night {
            storage.records.remove(&(Kind::Recording, id));
        }
    }

    fn get(&self, kind: Kind, id: Uuid) -> Option<Body> {
        self.lock().records.get(&(kind, id)).cloned()
    }

    fn records(&self) -> BTreeMap<(Kind, Uuid), Body> {
        self.lock().records.clone()
    }
}

impl Phone for Pocket {
    fn vault_username(&self) -> String {
        "sleeper".to_owned()
    }

    fn load_vault_memory(&self, place: String) -> Result<Option<String>, PhoneError> {
        Ok(self
            .0
            .lock()
            .expect("lock")
            .vault_memory
            .get(&place)
            .cloned())
    }

    fn save_vault_memory(&self, place: String, memory: String) -> Result<(), PhoneError> {
        self.0
            .lock()
            .expect("lock")
            .vault_memory
            .insert(place, memory);
        Ok(())
    }

    fn load_state(&self) -> Result<Option<String>, PhoneError> {
        Ok(self.lock().state.clone())
    }

    fn save_state(&self, state: String) -> Result<(), PhoneError> {
        self.lock().state = Some(state);
        Ok(())
    }

    fn load_key(&self) -> Result<Option<String>, PhoneError> {
        Ok(self.lock().key.clone())
    }

    fn save_key(&self, key: Option<String>) -> Result<(), PhoneError> {
        self.lock().key = key;
        Ok(())
    }

    fn list(&self) -> Result<Vec<Held>, PhoneError> {
        let storage = self.lock();
        Ok(storage
            .records
            .iter()
            .filter(|((kind, _), _)| *kind != Kind::Recording)
            .map(|((kind, id), body)| Held {
                id: *id,
                body: body.clone(),
                standing: match kind {
                    Kind::Settings if !storage.settings_touched => Standing::Default,
                    Kind::Alarm if storage.on.contains(id) => Standing::Needed,
                    _ => Standing::Normal,
                },
            })
            .collect())
    }

    fn list_recordings(&self) -> Result<Vec<Uuid>, PhoneError> {
        let storage = self.lock();
        let recordings = storage
            .records
            .keys()
            .filter(|(kind, _)| *kind == Kind::Recording);
        Ok(recordings.map(|(_, id)| *id).collect())
    }

    fn read_recording(&self, night_id: Uuid) -> Result<Option<VersionedRecording>, PhoneError> {
        Ok(match self.get(Kind::Recording, night_id) {
            Some(Body::Recording(recording)) => Some(recording),
            _ => None,
        })
    }

    fn replace(
        &self,
        kind: Kind,
        id: Uuid,
        old: Option<Body>,
        new: Option<Body>,
    ) -> Result<bool, PhoneError> {
        if self.get(kind, id) != old {
            return Ok(false);
        }
        match new {
            Some(body) => self.put(id, body),
            None => self.delete(kind, id),
        }
        Ok(true)
    }
}

fn night(day: i64, note: &str) -> Body {
    let started_at_ms = 1_766_440_800_000 + day * 86_400_000;
    Body::Night(Night {
        nap: false,
        source: NightSource::Recorded,
        started_at_ms,
        ended_at_ms: started_at_ms + 28_800_000,
        zone: "Europe/Berlin".to_owned(),
        offset_minutes: 60,
        correction: Default::default(),
        rating: Some(4),
        tags: vec![Tag::Workout, Tag::Caffeine],
        note: note.to_owned(),
    })
}

fn recording(epochs: usize) -> Body {
    Body::Recording(VersionedRecording {
        movement_version: 1,
        sound_version: Some(1),
        readings: morpheus_domain::Recording {
            source: NightSource::Recorded,
            epochs: vec![
                Epoch {
                    lux: Some(0.1),
                    ..Epoch::default()
                };
                epochs
            ],
            events: Vec::new(),
            sounds: Vec::new(),
        },
    })
}

fn alarm(minute_of_day: u16) -> Body {
    Body::Alarm(Alarm {
        minute_of_day,
        days: vec![Weekday::Monday, Weekday::Friday],
        label: "Work".to_owned(),
        smart_minutes: 20,
        snooze_minutes: 9,
        snooze_limit: 2,
        challenge_use: ChallengeUse::Never,
        challenge: Challenge::Arithmetic,
        barcode: None,
        difficulty: Difficulty::Easy,
        check_after_minutes: 0,
        check_answer_minutes: 2,
        rise_seconds: 60,
        vibrate: true,
    })
}

fn ring(alarm_id: Uuid) -> Body {
    Body::Ring(Ring {
        alarm_id,
        scheduled_at_ms: 1_766_469_600_000,
        started_at_ms: 1_766_469_000_000,
        ended_at_ms: 1_766_469_660_000,
        snoozes: 1,
        checks: 0,
        outcome: Outcome::Dismissed,
    })
}

fn settings(goal_minutes: u16) -> Body {
    Body::Settings(Settings {
        goal_minutes,
        graphs: vec![Graph::Hypnogram, Graph::Light],
        hidden_graphs: Vec::new(),
        lullaby: Lullaby {
            sound: LullabySound::NightSea,
            volume_percent: 40,
            minutes: 30,
            fade_minutes: 3,
            stops_on_sleep: false,
            plays_tonight: false,
        },
        suggests_nights: false,
        listens: false,
    })
}

fn id(number: u128) -> Uuid {
    Uuid::from_u128(number)
}

/// Runs a test on a thread that may block, as the phone does.
async fn on_phones(db: DbPool, test: impl FnOnce(&Network, &str) + Send + 'static) {
    let network = Network::new(app_on(db).await);
    tokio::task::spawn_blocking(move || {
        let session = join(&network, "sleeper");
        test(&network, &session.token);
    })
    .await
    .expect("the test passes");
}

fn join(network: &Network, username: &str) -> Session {
    sign_up(network, username, PASSWORD, Some(SETUP_TOKEN.to_owned())).expect("signed up")
}

fn sync(phone: &Pocket, network: &Network, token: &str) -> Status {
    synchronize(phone, network, token).expect("synced")
}

fn assert_done(status: &Status) {
    assert_eq!((status.waiting, status.conflicts.len()), (0, 0));
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn an_account_opens_with_its_password_only(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let network = Network::new(app_on(db).await);
    let work = move || {
        let welcome = greet(&network).expect("a server");
        assert!(welcome.needs_setup);
        assert_eq!(welcome.registration, SignUps::Open);
        assert_eq!(welcome.methods, ["password"]);

        let refused = sign_up(&network, "sleeper", PASSWORD, None);
        assert!(
            matches!(refused, Err(ClientError::Refused { code, .. }) if code == "SETUP_REQUIRED")
        );
        let short = sign_up(&network, "sleeper", "short", Some(SETUP_TOKEN.to_owned()));
        assert!(matches!(short, Err(ClientError::Refused { reason, .. }) if reason.contains("12")));

        let first = join(&network, "sleeper");
        assert!(!greet(&network).expect("a server").needs_setup);
        let second = sign_in(&network, "sleeper", PASSWORD).expect("signed in");
        assert_eq!(first.user_id, second.user_id);
        assert_eq!(
            sign_in(&network, " Sleeper", PASSWORD)
                .expect("signed in")
                .user_id,
            first.user_id
        );
        let wrong = sign_in(&network, "sleeper", "another long password");
        assert!(
            matches!(wrong, Err(ClientError::Refused { code, .. }) if code == "INVALID_CREDENTIALS")
        );

        let phone = Pocket::new();
        sync(&phone, &network, &second.token);
        sign_out(&network, second.token.clone()).expect("signed out");
        phone.put(id(1), night(0, "still here"));
        let ended = synchronize(&*phone, &network, &second.token);
        assert_eq!(ended, Err(ClientError::SignedOut));
        // Signing in again continues where it stopped.
        assert_eq!(find_status(&*phone).expect("status").waiting, 1);
        assert_done(&sync(&phone, &network, &first.token));
    };
    tokio::task::spawn_blocking(work).await.expect("passes");
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_sign_in_is_worth_nothing_at_another_server(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db).await;
    let network = Network::new(app.clone());
    // It passes everything on to the server that the person really uses.
    let dishonest = Network {
        address: "https://other.example.com",
        ..Network::new(app)
    };
    let work = move || {
        join(&network, "sleeper");
        let refused = sign_in(&dishonest, "sleeper", PASSWORD);
        assert!(matches!(refused, Err(ClientError::Refused { .. })));
        sign_in(&network, "sleeper", PASSWORD).expect("signed in");
    };
    tokio::task::spawn_blocking(work).await.expect("passes");
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_stranger_cannot_lock_a_known_phone_out(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    let app = app_on(db).await;
    let (phone, stranger) = (Network::new(app.clone()), Network::new(app));
    let work = move || {
        join(&phone, "sleeper");
        let session = sign_in(&phone, "Sleeper", PASSWORD).expect("signed in");
        sign_out(&phone, session.token).expect("signed out");
        for _ in 0..10 {
            assert!(sign_in(&stranger, "sleeper", "another long password").is_err());
        }
        assert!(sign_in(&stranger, "sleeper", PASSWORD).is_err(), "locked");
        sign_in(&phone, "sleeper", PASSWORD).expect("a known phone");
    };
    tokio::task::spawn_blocking(work).await.expect("passes");
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_new_phone_gets_everything_back(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    on_phones(db, |network, token| {
        let old = Pocket::new();
        old.put(SETTINGS_ID, settings(420));
        // More than one request and more than one answer hold.
        for day in 0..120 {
            old.put(id(day + 1), night(day as i64, "night"));
            old.put(id(day + 1), recording(960));
        }
        old.put(id(500), alarm(390));
        old.put(id(501), ring(id(500)));
        assert_eq!(find_status(&*old).expect("status").waiting, 123);
        assert_done(&sync(&old, network, token));

        let new = Pocket::new();
        assert_done(&sync(&new, network, token));
        assert_eq!(new.records(), old.records());

        // Neither has anything left to say.
        assert_done(&sync(&old, network, token));
        assert_eq!(new.records(), old.records());
    })
    .await;
}

#[derive(Default)]
struct Lines(Mutex<Vec<String>>);

impl ExportFile for Lines {
    fn write_line(&self, line: String) -> Result<(), PhoneError> {
        self.0.lock().expect("lock").push(line);
        Ok(())
    }
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_phone_exports_the_same_lines_as_the_server(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    on_phones(db, |network, token| {
        let phone = Pocket::new();
        phone.put(SETTINGS_ID, settings(420));
        phone.put(id(1), night(0, "one"));
        phone.put(id(1), recording(10));
        phone.put(id(2), alarm(390));
        phone.put(id(3), ring(id(2)));
        assert_done(&sync(&phone, network, token));

        let answer = network
            .send(Request {
                method: Method::Get,
                path: "/api/v1/export".to_owned(),
                token: Some(token.to_owned()),
                body: Vec::new(),
            })
            .expect("an answer");
        let text = String::from_utf8(answer.body).expect("text");
        let keys = rsauth::vault::Keys::import(&phone.load_key().expect("key").expect("present"))
            .expect("valid key");
        let mut server: Vec<String> = text
            .lines()
            .map(|line| {
                let mut line: serde_json::Value = serde_json::from_str(line).expect("line");
                let kind: Kind = line["kind"]
                    .as_str()
                    .expect("kind")
                    .parse()
                    .expect("known kind");
                let id = Uuid::parse_str(line["id"].as_str().expect("id")).expect("UUID");
                let content = Content::read(kind, &line["body"].to_string()).expect("envelope");
                let body = content
                    .open(kind, id, std::slice::from_ref(&keys))
                    .expect("opened");
                line["body"] = serde_json::from_str(&serde_json::to_string(&body).expect("JSON"))
                    .expect("value");
                line.to_string()
            })
            .collect();
        let file = Lines::default();
        export_records(&*phone, &file).expect("exported");
        let mut lines: Vec<String> = file
            .0
            .into_inner()
            .expect("lock")
            .into_iter()
            .map(|line| {
                serde_json::from_str::<serde_json::Value>(&line)
                    .expect("JSON")
                    .to_string()
            })
            .collect();
        server.sort_unstable();
        lines.sort_unstable();
        assert_eq!(lines, server);
        assert_eq!(lines.len(), 5);
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_lost_answer_is_repeated_without_harm(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    on_phones(db, |network, token| {
        let phone = Pocket::new();
        phone.put(id(1), night(0, "one"));
        network.plan(|| true);
        let lost = synchronize(&*phone, network, token);
        assert!(matches!(lost, Err(ClientError::Unreachable { .. })));
        // The user goes on in the meantime.
        phone.put(id(2), night(1, "two"));
        phone.put(id(3), alarm(400));
        assert_done(&sync(&phone, network, token));

        phone.delete(Kind::Alarm, id(3));
        network.plan(|| true);
        synchronize(&*phone, network, token).expect_err("the answer is lost");
        assert_done(&sync(&phone, network, token));

        let other = Pocket::new();
        assert_done(&sync(&other, network, token));
        assert_eq!(other.records(), phone.records());
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_change_during_a_sync_is_sent_with_the_next_one(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    on_phones(db, |network, token| {
        let phone = Pocket::new();
        phone.put(id(1), night(0, "sent"));
        let edited = Arc::clone(&phone);
        network.plan(move || {
            edited.put(id(1), night(0, "changed meanwhile"));
            false
        });
        assert_eq!(sync(&phone, network, token).waiting, 1);
        assert_done(&sync(&phone, network, token));
        let other = Pocket::new();
        sync(&other, network, token);
        assert_eq!(
            other.get(Kind::Night, id(1)),
            Some(night(0, "changed meanwhile"))
        );
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_record_that_the_server_would_refuse_holds_up_nothing_else(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    on_phones(db, |network, token| {
        let phone = Pocket::new();
        phone.put(id(1), night(0, &"long ".repeat(10_000)));
        phone.put(id(2), night(1, "short"));
        assert_eq!(sync(&phone, network, token).waiting, 1);

        let other = Pocket::new();
        sync(&other, network, token);
        assert_eq!(other.get(Kind::Night, id(1)), None);
        assert_eq!(other.get(Kind::Night, id(2)), Some(night(1, "short")));
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn the_user_decides_between_two_edits(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    on_phones(db, |network, token| {
        let (one, two) = (Pocket::new(), Pocket::new());
        for number in 1..=3 {
            one.put(id(number), night(number as i64, "before"));
        }
        sync(&one, network, token);
        sync(&two, network, token);
        for number in 1..=3 {
            one.put(id(number), night(number as i64, "one"));
            two.put(id(number), night(number as i64, "two"));
        }
        // The same edit on both is no conflict.
        two.put(id(3), night(3, "one"));
        two.put(id(4), night(4, "new"));
        assert_done(&sync(&one, network, token));
        let status = sync(&two, network, token);
        assert_eq!((status.waiting, status.conflicts.len()), (0, 2));
        assert_eq!(status.conflicts[0].here, Some(night(1, "two")));
        assert_eq!(status.conflicts[0].there, Some(night(1, "one")));
        // Nothing changes while the user thinks.
        assert_eq!(sync(&two, network, token), status);

        assert!(resolve(&*two, Kind::Night, id(1), true).expect("resolved"));
        assert!(resolve(&*two, Kind::Night, id(2), false).expect("resolved"));
        assert_eq!(two.get(Kind::Night, id(2)), Some(night(2, "one")));
        assert_done(&sync(&two, network, token));
        assert_done(&sync(&one, network, token));
        assert_eq!(one.get(Kind::Night, id(1)), Some(night(1, "two")));
        assert_eq!(one.records(), two.records());
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_deleted_night_stays_deleted(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    on_phones(db, |network, token| {
        let (one, two) = (Pocket::new(), Pocket::new());
        for number in 1..=3 {
            one.put(id(number), night(number as i64, "night"));
            one.put(id(number), recording(10));
        }
        sync(&one, network, token);
        sync(&two, network, token);
        for number in 1..=3 {
            one.delete(Kind::Night, id(number));
        }
        two.put(id(2), night(2, "edited"));
        two.put(id(3), night(3, "edited"));
        sync(&one, network, token);
        let status = sync(&two, network, token);
        assert_eq!(two.get(Kind::Night, id(1)), None);
        assert_eq!(two.get(Kind::Recording, id(1)), None);
        assert_eq!((status.waiting, status.conflicts.len()), (0, 2));
        assert_eq!(status.conflicts[0].there, None);

        // Keeping the edited night also brings its readings back.
        assert!(resolve(&*two, Kind::Night, id(2), true).expect("resolved"));
        assert!(resolve(&*two, Kind::Night, id(3), false).expect("resolved"));
        assert_done(&sync(&two, network, token));
        assert_done(&sync(&one, network, token));
        assert_eq!(one.get(Kind::Night, id(2)), Some(night(2, "edited")));
        assert_eq!(one.get(Kind::Recording, id(2)), Some(recording(10)));
        assert_eq!(one.records(), two.records());
        assert_eq!(one.records().len(), 3);
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn no_other_phone_takes_away_an_alarm_that_is_on(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    on_phones(db, |network, token| {
        let (one, two) = (Pocket::new(), Pocket::new());
        one.put(id(1), alarm(390));
        sync(&one, network, token);
        sync(&two, network, token);
        two.lock().on.push(id(1));

        // A new time is taken over.
        one.put(id(1), alarm(420));
        sync(&one, network, token);
        assert_done(&sync(&two, network, token));
        assert_eq!(two.get(Kind::Alarm, id(1)), Some(alarm(420)));

        one.delete(Kind::Alarm, id(1));
        sync(&one, network, token);
        let status = sync(&two, network, token);
        assert_eq!(status.conflicts.len(), 1);
        assert_eq!(two.get(Kind::Alarm, id(1)), Some(alarm(420)));
        assert!(resolve(&*two, Kind::Alarm, id(1), true).expect("resolved"));
        assert_done(&sync(&two, network, token));
        sync(&one, network, token);
        assert_eq!(one.records(), two.records());
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn phones_fill_a_server_that_starts_over(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    on_phones(db, |network, token| {
        let (one, two) = (Pocket::new(), Pocket::new());
        one.put(id(1), night(1, "one"));
        one.put(id(1), recording(10));
        one.put(SETTINGS_ID, settings(420));
        sync(&one, network, token);
        sync(&two, network, token);
        let request = HttpRequest::delete("/api/v1/records")
            .header("authorization", format!("Bearer {token}"))
            .body(RequestBody::empty())
            .expect("request");
        let cleared = network
            .runtime
            .block_on(crate::helpers::testing::send(network.app.clone(), request));
        assert_eq!(cleared.status, 204);
        two.put(id(2), night(2, "two"));
        assert_done(&sync(&two, network, token));
        assert_done(&sync(&one, network, token));
        assert_eq!(one.records(), two.records());
        assert_eq!(one.records().len(), 4);
    })
    .await;
}

/// Three phones do random things with a bad network. Once everything is decided and synced, they
/// have to agree.
#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn phones_always_agree_in_the_end(db: DbPool) {
    migrate::prepare(&db, true).await.expect("migrated");
    on_phones(db, |network, token| {
        let phones = [Pocket::new(), Pocket::new(), Pocket::new()];
        let mut seed = 39_u64;
        // Xorshift, so that a failure can be repeated.
        let mut roll = move |sides: u64| {
            seed ^= seed << 13;
            seed ^= seed >> 7;
            seed ^= seed << 17;
            seed % sides
        };
        for step in 0..600 {
            let phone = &phones[roll(3) as usize];
            let number = id(u128::from(roll(6)) + 1);
            match roll(8) {
                0 | 1 => {
                    let is_new = phone.get(Kind::Night, number).is_none();
                    phone.put(number, night(1, &format!("step {}", roll(4))));
                    if is_new {
                        phone.put(number, recording(3));
                    }
                }
                2 => phone.delete(Kind::Night, number),
                3 => phone.put(number, alarm(step)),
                4 => phone.delete(Kind::Alarm, number),
                5 => phone.put(SETTINGS_ID, settings(400 + roll(5) as u16)),
                6 => {
                    if let Some(conflict) = find_status(&**phone).expect("status").conflicts.first()
                    {
                        resolve(&**phone, conflict.kind, conflict.id, roll(2) == 0)
                            .expect("resolved");
                    }
                }
                _ => {
                    if roll(3) == 0 {
                        network.plan(|| true);
                    }
                    let _ = synchronize(&**phone, network, token);
                }
            }
        }
        *network.accident.lock().expect("lock") = None;
        for _ in 0..4 {
            for phone in &phones {
                for conflict in sync(phone, network, token).conflicts {
                    resolve(&**phone, conflict.kind, conflict.id, roll(2) == 0).expect("resolved");
                }
                sync(phone, network, token);
            }
        }
        assert_done(&sync(&phones[0], network, token));
        assert_eq!(phones[0].records(), phones[1].records());
        assert_eq!(phones[1].records(), phones[2].records());
        for (kind, number) in phones[0].records().into_keys() {
            let night = phones[0].get(Kind::Night, number);
            assert!(kind != Kind::Recording || night.is_some());
        }
    })
    .await;
}

#[path = "encryption_tests.rs"]
mod encryption_tests;
