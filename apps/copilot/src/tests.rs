//! Exercise the same entry point as the Wasm host, with RSAuth on both ends.

use std::cell::{Cell, RefCell};
use std::collections::BTreeMap;

use jiff::Timestamp;
use morpheus_domain::{Correction, Epoch, Movement, NightSource, Recording};
use morpheus_records::{Body, Content, Night, VersionedRecording};
use rsauth::base64url::{decode, encode};
use rsauth::opaque::{Registration, Server, generate_setup};
use rsauth::ports::{KeyBoxes, Kid, OpaqueServer, VaultBoxes};
use rsauth::vault::{DeviceKey, Header, Identity, Keys, Memory, OsRandom, RecoveryKey, new_id};
use serde_json::{Value, json};
use uuid::Uuid;

use crate::{Device, Error, Result, call};

const ADDRESS: &str = "https://sleep.example.org";
const ACCOUNT: &str = "ce96af51-a0a8-4599-ad7b-8f02dd6dbd19";
const PASSWORD: &str = "local test password";
const NAME: &str = "sleeper";
const NOTE: &str = "never return my dream";
const TOKEN: &str = "test session token";

struct Host {
    secrets: RefCell<BTreeMap<String, String>>,
    memory: RefCell<Option<String>>,
    setup: Vec<u8>,
    record: Vec<u8>,
    login: RefCell<Vec<u8>>,
    keys: Keys,
    header: Header,
    deposit: Option<String>,
    opened: Cell<usize>,
    reads: Cell<usize>,
    revoked: bool,
    plain: bool,
    missing: bool,
    recording: Option<Content>,
}

impl Host {
    fn new(server_access: bool) -> Self {
        let setup = decode(generate_setup().split_once(':').unwrap().1).unwrap();
        let (start, request) = Registration::start(PASSWORD).unwrap();
        let response = Server
            .register(&setup, &request, NAME.as_bytes())
            .unwrap()
            .unwrap();
        let registered = start.finish(PASSWORD, &response).unwrap();
        let record = Server.record(&registered.upload).unwrap();
        let keys = Keys::generate(&mut OsRandom);
        let identity = Identity::generate(&mut OsRandom, ACCOUNT).unwrap();
        let mut secrets: BTreeMap<String, String> = [
            ("username".into(), NAME.into()),
            ("password".into(), PASSWORD.into()),
        ]
        .into();
        let server = VaultBoxes.public_key(&[17; 32]);
        let mut slots = Vec::new();
        if !server_access {
            let recovery = RecoveryKey::generate(&mut OsRandom);
            let slot = keys
                .recovery(&mut OsRandom, &new_id(&mut OsRandom), "Recovery", &recovery)
                .unwrap();
            slots.push(slot);
            secrets.insert("passphrase".into(), recovery.format());
        }
        let vault = keys
            .create(
                &mut OsRandom,
                &identity,
                slots,
                server_access.then_some(server.as_str()),
                2,
            )
            .unwrap();
        Self {
            secrets: RefCell::new(secrets),
            memory: RefCell::default(),
            setup,
            record,
            login: RefCell::default(),
            keys,
            header: vault.header(),
            deposit: vault.server_key,
            opened: Cell::new(0),
            reads: Cell::new(0),
            revoked: false,
            plain: false,
            missing: false,
            recording: None,
        }
    }

    async fn nights(&self) -> Result<String> {
        call(
            self,
            ADDRESS,
            "list_nights",
            json!({}),
            "2025-12-24T00:00:00Z".parse().unwrap(),
        )
        .await
    }

    fn night(&self) -> Value {
        let id = Uuid::from_u128(42);
        let night = Body::Night(Night {
            nap: false,
            source: NightSource::Recorded,
            started_at_ms: 1_766_440_800_000,
            ended_at_ms: 1_766_469_600_000,
            zone: "Europe/Berlin".into(),
            offset_minutes: 60,
            correction: Correction::default(),
            rating: Some(4),
            tags: vec![],
            note: NOTE.into(),
        });
        let body = if self.plain {
            json!(night)
        } else {
            json!(Content::seal(&night, id, &self.keys, &mut OsRandom).unwrap())
        };
        json!({"kind":"night", "id":id, "revision":1, "body":body})
    }

    fn login(&self, path: &str, body: &Value) -> Value {
        assert!(!body.to_string().contains(PASSWORD));
        match path {
            "/api/auth/opaque/login/start" => {
                let request = decode(body["credentialRequest"].as_str().unwrap()).unwrap();
                let (state, response) = Server
                    .start(&self.setup, Some(&self.record), &request, NAME.as_bytes())
                    .unwrap()
                    .unwrap();
                self.login.replace(state);
                json!({"data":{"login":"step","credentialResponse":encode(&response)}})
            }
            "/api/auth/opaque/login/finish" => {
                let proof = decode(body["credentialFinalization"].as_str().unwrap()).unwrap();
                let key = Server.finish(&self.login.take(), &proof).unwrap();
                assert_eq!(
                    body["serverProof"],
                    rsauth::bind_to_server(ADDRESS, &encode(&key))
                );
                json!({"data":{"token":TOKEN, "user":{"username":NAME,"id":ACCOUNT,"pending":false}}})
            }
            _ => panic!("unexpected sign-in request"),
        }
    }
}

impl Device for Host {
    async fn secret(&self, name: &str) -> Result<Option<String>> {
        Ok(self.secrets.borrow().get(name).cloned())
    }

    async fn keep(&self, name: &str, value: Option<&str>) -> Result<()> {
        if let Some(value) = value {
            self.secrets
                .borrow_mut()
                .insert(name.to_string(), value.to_owned());
        } else {
            self.secrets.borrow_mut().remove(name);
        }
        Ok(())
    }

    async fn read(&self, place: &str) -> Result<Option<String>> {
        assert_eq!(place, Memory::place(ADDRESS, NAME));
        Ok(self.memory.borrow().clone())
    }

    async fn write(&self, place: &str, value: &str) -> Result<()> {
        assert_eq!(place, Memory::place(ADDRESS, NAME));
        let _: Memory = serde_json::from_str(value).unwrap();
        assert!(!value.contains(TOKEN) && !value.contains(self.keys.export().as_str()));
        self.memory.replace(Some(value.to_owned()));
        Ok(())
    }

    fn device_key(&self) -> DeviceKey {
        DeviceKey::generate(&mut OsRandom)
    }

    async fn request(
        &self,
        url: &str,
        token: Option<&str>,
        body: Option<&Value>,
    ) -> Result<(u16, Vec<u8>)> {
        let path = url.strip_prefix(ADDRESS).expect("only the chosen address");
        let answer = match (token, body, path) {
            (None, Some(request), _) => self.login(path, request),
            (Some(TOKEN), _, _) if self.revoked => return Ok((401, Vec::new())),
            (Some(TOKEN), None, "/api/auth/vault") if self.missing => return Ok((404, Vec::new())),
            (Some(TOKEN), None, "/api/auth/vault") => json!({"data":self.header}),
            (Some(TOKEN), None, "/api/auth/vault/retired") => json!({"items":[]}),
            (Some(TOKEN), Some(request), "/api/auth/vault/open") => {
                self.opened.set(self.opened.get() + 1);
                let device = request["deviceKey"].as_str().unwrap();
                let account = Uuid::parse_str(ACCOUNT).unwrap().into();
                let kid = Kid::parse(&self.header.kid, "kid").unwrap();
                let key = VaultBoxes
                    .receive(&[17; 32], account, &kid, self.deposit.as_ref().unwrap())
                    .unwrap();
                let sealed = VaultBoxes.hand_over(device, account, &key).unwrap();
                json!({"data":{"kid":self.header.kid, "sealed":sealed}})
            }
            (Some(TOKEN), None, "/api/v1/records") => {
                assert!(self.memory.borrow().is_some());
                self.reads.set(self.reads.get() + 1);
                json!({"records":[self.night()], "cursor":"end","more":false})
            }
            (Some(TOKEN), None, "/api/v1/recordings/00000000-0000-0000-0000-00000000002a") => {
                let Some(content) = &self.recording else {
                    return Ok((404, Vec::new()));
                };
                json!({"data":content})
            }
            _ => panic!("unexpected endpoint or method"),
        };
        Ok((200, serde_json::to_vec(&answer).unwrap()))
    }
}

#[tokio::test]
async fn server_slot_is_used_once_and_the_session_can_end() {
    let mut host = Host::new(true);
    let list = host.nights().await.unwrap();
    let answer: Value = serde_json::from_str(&list).unwrap();
    let night = &answer["nights"][0];
    assert_eq!(night["rating"], 4);
    assert_eq!(night["hasPrivateNote"], true);
    assert!(night["asleepMinutes"].is_null());
    assert!(!list.contains(NOTE));
    let epoch = Epoch {
        movement: Some(Movement {
            mean: 0.004,
            peak: 0.01,
        }),
        heart_rate: Some(56.0),
        ..Epoch::default()
    };
    let recording = Body::Recording(VersionedRecording {
        movement_version: 1,
        sound_version: None,
        readings: Recording {
            source: NightSource::Recorded,
            epochs: vec![epoch; 960],
            events: vec![],
            sounds: vec![],
        },
    });
    host.recording =
        Some(Content::seal(&recording, Uuid::from_u128(42), &host.keys, &mut OsRandom).unwrap());
    let detail = call(
        &host,
        ADDRESS,
        "get_night",
        json!({"id":night["id"]}),
        Timestamp::UNIX_EPOCH,
    )
    .await
    .unwrap();
    assert!(!detail.contains(NOTE) && !detail.contains(TOKEN));
    let detail: Value = serde_json::from_str(&detail).unwrap();
    assert_eq!(detail["details"]["averageHeartRate"], 56);
    host.recording = None;
    for (name, field, expected) in [
        ("summarize_days", "nightsWithMissingReadings", 1),
        ("list_alarms", "totalAlarms", 0),
    ] {
        let days = json!({"from": "2025-12-22", "to": "2025-12-23"});
        let text = call(&host, ADDRESS, name, days, Timestamp::UNIX_EPOCH)
            .await
            .unwrap();
        let report: Value = serde_json::from_str(&text).unwrap();
        assert_eq!(report[field], expected);
        assert!(!text.contains(NOTE));
    }
    assert_eq!(host.opened.get(), 1);
    assert!(host.secret("password").await.unwrap().is_none());
    host.revoked = true;
    assert_eq!(host.nights().await, Err(Error::SignedOut));
    assert!(host.secret("session").await.unwrap().is_none());
    assert!(host.memory.borrow().is_some());
}

#[tokio::test]
async fn recovery_stays_local_and_a_changed_header_stops_reads() {
    let mut host = Host::new(false);
    let list = host.nights().await.unwrap();
    assert!(!list.contains(NOTE));
    assert!(host.secret("passphrase").await.unwrap().is_none());
    assert_eq!(host.opened.get(), 0);
    host.missing = true;
    assert_eq!(host.nights().await, Err(Error::Untrusted));
    host.missing = false;
    host.header.epoch -= 1;
    assert_eq!(host.nights().await, Err(Error::Untrusted));
    assert_eq!(host.reads.get(), 1);
    // A real change to server access, made under the same key, is accepted.
    host.header.epoch += 1;
    let server = VaultBoxes.public_key(&[17; 32]);
    let (_, header) = host
        .keys
        .change(&host.header, Some(host.header.epoch))
        .open_to_server(&mut OsRandom, &server, ACCOUNT)
        .unwrap()
        .finish()
        .unwrap();
    host.header = header;
    assert_eq!(host.nights().await.unwrap(), list);
    assert_eq!(host.opened.get(), 0);
}

#[tokio::test]
async fn only_the_listed_queries_can_use_the_bound_session() {
    let mut host = Host::new(true);
    let ask = |name, args| call(&host, ADDRESS, name, args, Timestamp::UNIX_EPOCH);
    assert_eq!(ask("sync", json!({})).await, Err(Error::Arguments));
    assert_eq!(
        ask("list_nights", json!({"note":true})).await,
        Err(Error::Arguments)
    );
    assert!(host.secret("password").await.unwrap().is_some());
    host.plain = true;
    assert_eq!(host.nights().await, Err(Error::Refused));
    assert_eq!(
        call(
            &host,
            "https://another.example.org",
            "list_nights",
            json!({}),
            Timestamp::UNIX_EPOCH
        )
        .await,
        Err(Error::SignedOut)
    );
    assert!(host.secret("session").await.unwrap().is_none());
}
