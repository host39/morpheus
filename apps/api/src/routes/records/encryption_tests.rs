//! Account key lifecycle, encrypted sync and failure handling on an unreliable connection.

use std::sync::{Arc, Mutex};

use morpheus_client::{
    Answer, ClientError, Encryption, Method, NewWays, Phone, Request, Secret, Server, Status,
    Unreachable, WayKind, add_way, allow_server, create_recovery_key, find_status, list_ways, lock,
    only_my_devices, remove_way, replace_key, resolve, sign_in, synchronize, unlock,
    unlock_with_session,
};
use morpheus_database::DbPool;
use morpheus_database::operations::migrate;
use morpheus_records::{Kind, SETTINGS_ID};

use crate::helpers::testing::{PASSWORD, app_on};
use crate::routes::records::phone_tests::{
    Network, Pocket, alarm, assert_done, id, join, night, recording, ring, settings, sync,
};

const USER: &str = "sleeper";
const PASSPHRASE: &str = "seven sheep jumped over it";

struct Lab {
    network: Network,
    db: DbPool,
    token: String,
}

impl Lab {
    /// Runs a test on a thread that may block, as the phone does.
    async fn run(db: DbPool, test: impl FnOnce(&Self) + Send + 'static) {
        migrate::prepare(&db, true).await.expect("migrated");
        let network = Network::new(app_on(db.clone()).await);
        tokio::task::spawn_blocking(move || {
            let token = join(&network, USER).token;
            test(&Self { network, db, token });
        })
        .await
        .expect("the test passes");
    }

    fn sync(&self, phone: &Pocket) -> Status {
        sync(phone, &self.network, &self.token)
    }

    fn only_devices(&self, phone: &Pocket, ways: &NewWays) -> Result<Status, ClientError> {
        only_my_devices(phone, &self.network, &self.token, USER, PASSWORD, ways)
    }

    fn allow_server(&self, phone: &Pocket) -> Result<Status, ClientError> {
        allow_server(phone, &self.network, &self.token)
    }

    fn replace_key(&self, phone: &Pocket, ways: &NewWays) -> Result<Status, ClientError> {
        replace_key(phone, &self.network, &self.token, USER, PASSWORD, ways)
    }

    fn unlock(&self, phone: &Pocket, recovery_key: &str) -> Result<(), ClientError> {
        let secret = Secret::RecoveryKey {
            recovery_key: recovery_key.to_owned(),
        };
        unlock(phone, &self.network, &self.token, &secret)
    }

    /// Everything that the server stores about the records of the account.
    fn dump(&self) -> Vec<String> {
        self.network
            .runtime
            .block_on(
                sqlx::query_scalar("SELECT records::text FROM records ORDER BY kind, id")
                    .fetch_all(&self.db),
            )
            .expect("read")
    }

    /// Ids of the keys that encrypt records, with an empty one for plain records.
    fn kids(&self) -> Vec<String> {
        let query = "SELECT DISTINCT coalesce(kid, '') FROM records WHERE body IS NOT NULL";
        self.network
            .runtime
            .block_on(sqlx::query_scalar(query).fetch_all(&self.db))
            .expect("read")
    }

    fn assert_encrypted(&self) {
        let kids = self.kids();
        assert!(kids.len() == 1 && !kids[0].is_empty(), "{kids:?}");
    }
}

fn create_ways() -> NewWays {
    NewWays {
        recovery_key: create_recovery_key(),
        passphrase: None,
        with_password: false,
    }
}

/// A phone with a record of every kind, and more recordings than one request converts.
fn full_phone(nights: u128) -> Arc<Pocket> {
    let phone = Pocket::new();
    for number in 1..=nights {
        phone.put(id(number), night(number as i64, "a secret dream"));
        phone.put(id(number), recording(20));
    }
    phone.put(id(500), alarm(390));
    phone.put(id(501), ring(id(500)));
    phone.put(SETTINGS_ID, settings(420));
    phone
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn only_phones_with_the_key_can_read_an_encrypted_account(db: DbPool) {
    Lab::run(db, |lab| {
        let one = full_phone(70);
        let first = lab.sync(&one);
        assert_done(&first);
        assert_eq!(first.encryption, Encryption::Server);
        lab.assert_encrypted();
        let other = Pocket::new();
        assert_eq!(lab.sync(&other).encryption, Encryption::Server);
        assert_eq!(one.records(), other.records());
        let ways = NewWays {
            passphrase: Some(PASSPHRASE.to_owned()),
            with_password: true,
            ..create_ways()
        };
        let status = lab.only_devices(&one, &ways).expect("turned on");
        assert_done(&status);
        assert_eq!(status.encryption, Encryption::OnlyMyDevices);
        lab.assert_encrypted();
        for row in lab.dump() {
            // Short words need a sign that base64 does not have, or they turn up by chance.
            for content in [
                "secret",
                "Berlin",
                "Work\"",
                "epochs",
                "goalMinutes",
                "2025-",
            ] {
                let stored_at = row.split(',').next().unwrap_or_default();
                let rest = row.replace(stored_at, "");
                assert!(!rest.contains(content), "{content} in {row}");
            }
        }
        // The key and the ways to it are not there either.
        let key = one.lock().key.clone().expect("a key");
        let secret = key.split_once('.').expect("two parts").1.to_owned();
        let vault = lab.network.runtime.block_on(
            sqlx::query_scalar::<_, String>("SELECT s::text FROM auth.vault_slots s")
                .fetch_all(&lab.db),
        );
        assert!(!vault.expect("read").iter().any(|row| row.contains(&secret)));

        let two = Pocket::new();
        two.put(id(900), night(99, "typed while locked"));
        let locked = lab.sync(&two);
        assert_eq!((locked.encryption, locked.waiting), (Encryption::Locked, 2));
        assert_eq!(two.records().len(), 2, "nothing was received");
        assert!(
            !lab.dump()
                .iter()
                .any(|row| row.contains(&id(900).to_string()))
        );
        assert_eq!(find_status(&*two), Ok(locked));

        // Signing in unlocks, and so does everything else.
        let session = sign_in(&lab.network, USER, PASSWORD).expect("signed in");
        assert_eq!(unlock_with_session(&*two, &lab.network, &session), Ok(true));
        assert_done(&lab.sync(&two));
        assert_done(&lab.sync(&one));
        assert_eq!(one.records(), two.records());
        for secret in [
            Secret::Password {
                username: USER.to_owned(),
                password: PASSWORD.to_owned(),
            },
            Secret::Passphrase {
                passphrase: PASSPHRASE.to_owned(),
            },
            Secret::RecoveryKey {
                recovery_key: ways.recovery_key.to_lowercase(),
            },
        ] {
            let three = Pocket::new();
            unlock(&*three, &lab.network, &lab.token, &secret).expect("unlocked");
            assert_done(&lab.sync(&three));
            assert_eq!(three.records(), one.records());
        }
        let wrong = Secret::Passphrase {
            passphrase: "another long passphrase".to_owned(),
        };
        let refused = unlock(&*Pocket::new(), &lab.network, &lab.token, &wrong);
        assert!(
            matches!(refused, Err(ClientError::Refused { code, .. }) if code == "WRONG_SECRET")
        );

        // Signing out forgets the key and nothing else.
        lock(&*two).expect("locked");
        assert_eq!(lab.sync(&two).encryption, Encryption::Locked);
        assert_eq!(one.records(), two.records());
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn an_account_keeps_a_recovery_key(db: DbPool) {
    Lab::run(db, |lab| {
        let phone = Pocket::new();
        assert_done(&lab.sync(&phone));
        let first = create_ways();
        lab.only_devices(&phone, &first).expect("turned on");
        let ways = list_ways(&lab.network, &lab.token).expect("listed");
        assert_eq!(ways.len(), 1);
        let remove = |id: &str| remove_way(&*phone, &lab.network, &lab.token, id);
        let add = |secret: Secret| add_way(&*phone, &lab.network, &lab.token, &secret);
        let refused = remove(&ways[0].id);
        assert!(
            matches!(refused, Err(ClientError::Refused { code, .. }) if code == "LAST_RECOVERY_KEY")
        );

        let password = Secret::Password {
            username: USER.to_owned(),
            password: PASSWORD.to_owned(),
        };
        add(password.clone()).expect("added");
        // The second one replaces the first one.
        let ways = add(password).expect("replaced");
        assert_eq!(ways.len(), 2);
        assert!(ways.iter().any(|way| way.kind == WayKind::Password));
        let short = add(Secret::Passphrase {
            passphrase: "short".to_owned(),
        });
        assert!(matches!(short, Err(ClientError::Refused { reason, .. }) if reason.contains("12")));
        let recovery_key = create_recovery_key();
        add(Secret::RecoveryKey {
            recovery_key: recovery_key.clone(),
        })
        .expect("added");

        let old = ways.iter().find(|way| way.kind == WayKind::RecoveryKey);
        let left = remove(&old.expect("the first one").id).expect("removed");
        assert_eq!(left.len(), 2);
        let other = Pocket::new();
        lab.unlock(&other, &first.recovery_key)
            .expect_err("removed");
        lab.unlock(&other, &recovery_key).expect("unlocked");
        assert_done(&lab.sync(&phone));
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_replaced_key_opens_nothing_any_more(db: DbPool) {
    Lab::run(db, |lab| {
        let (one, two) = (full_phone(3), Pocket::new());
        assert_done(&lab.sync(&one));
        let old = create_ways();
        lab.only_devices(&one, &old).expect("turned on");
        lab.unlock(&two, &old.recovery_key).expect("unlocked");
        assert_done(&lab.sync(&two));
        let before = lab.kids();

        // Edits on both sides survive it.
        two.put(id(1), night(1, "edited by two"));
        one.put(id(2), night(2, "edited by one"));
        let new = create_ways();
        assert_done(&lab.replace_key(&one, &new).expect("replaced"));
        lab.assert_encrypted();
        assert_ne!(lab.kids(), before);

        let status = lab.sync(&two);
        assert_eq!((status.encryption, status.waiting), (Encryption::Locked, 1));
        lab.unlock(&two, &old.recovery_key).expect_err("replaced");
        lab.unlock(&two, &new.recovery_key).expect("unlocked");
        assert_done(&lab.sync(&two));
        assert_done(&lab.sync(&one));
        assert_eq!(one.records(), two.records());
        assert_eq!(one.get(Kind::Night, id(1)), Some(night(1, "edited by two")));
        assert_eq!(one.get(Kind::Night, id(2)), Some(night(2, "edited by one")));
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn both_access_modes_keep_the_same_encrypted_record_format(db: DbPool) {
    Lab::run(db, |lab| {
        let (one, two, three) = (full_phone(12), Pocket::new(), Pocket::new());
        assert_eq!(lab.sync(&one).encryption, Encryption::Server);
        assert_eq!(lab.sync(&two).encryption, Encryption::Server);
        assert_eq!(one.records(), two.records());

        let ways = create_ways();
        assert_eq!(
            lab.only_devices(&one, &ways)
                .expect("only devices")
                .encryption,
            Encryption::OnlyMyDevices,
        );
        let locked = lab.sync(&two);
        assert_eq!(locked.encryption, Encryption::Locked);
        lab.unlock(&two, &ways.recovery_key).expect("unlocked");
        assert_done(&lab.sync(&two));
        assert_eq!(one.records(), two.records());

        let encrypted = lab.dump();
        let status = lab.allow_server(&one).expect("server access");
        assert_done(&status);
        assert_eq!(status.encryption, Encryption::Server);
        assert_eq!(
            lab.dump(),
            encrypted,
            "adding server access leaves every record encrypted as it was"
        );
        assert_eq!(lab.sync(&two).encryption, Encryption::Server);
        assert_eq!(lab.sync(&three).encryption, Encryption::Server);
        assert_eq!(one.records(), two.records());
        assert_eq!(one.records(), three.records());
        lab.assert_encrypted();
    })
    .await;
}

/// A lost answer to any request can be recovered with the device's existing key or the new slot.
#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn every_step_can_be_interrupted(db: DbPool) {
    Lab::run(db, |lab| {
        let (one, two) = (full_phone(3), Pocket::new());
        let expected = one.records();
        let interrupt = |step: &dyn Fn() -> Result<Status, ClientError>| {
            for requests in 1..100 {
                *lab.network.left.lock().expect("lock") = Some(requests);
                let result = step();
                *lab.network.left.lock().expect("lock") = None;
                match result {
                    Ok(_) => return,
                    Err(ClientError::Unreachable { .. }) => {}
                    Err(error) => panic!("after {requests} requests: {error}"),
                }
            }
            panic!("operation did not complete");
        };
        let sync = |phone: &Pocket| synchronize(phone, &lab.network, &lab.token);
        interrupt(&|| sync(&one));
        assert_done(&lab.sync(&one));
        lab.assert_encrypted();

        let ways = create_ways();
        let close = || {
            let left = lab.network.left.lock().expect("lock").take();
            let rotated = lab.unlock(&Pocket::new(), &ways.recovery_key).is_ok();
            if rotated
                && find_status(&*one).expect("status").encryption != Encryption::OnlyMyDevices
            {
                lab.unlock(&one, &ways.recovery_key)
                    .expect("recovery slot opens");
            }
            *lab.network.left.lock().expect("lock") = left;
            if rotated {
                sync(&one)
            } else {
                lab.only_devices(&one, &ways)
            }
        };
        interrupt(&close);
        assert_eq!(lab.sync(&one).encryption, Encryption::OnlyMyDevices);
        lab.unlock(&two, &ways.recovery_key).expect("unlocked");
        assert_done(&lab.sync(&two));
        assert_eq!(one.records(), expected);
        assert_eq!(two.records(), expected);
        lab.assert_encrypted();
    })
    .await;
}

/// Supplies an unavailable or stale vault read without changing the database.
struct VaultRead<'a> {
    network: &'a Network,
    vault: Answer,
    writes: Mutex<Vec<String>>,
}

impl Server for VaultRead<'_> {
    fn address(&self) -> String {
        self.network.address()
    }

    fn load_device(&self, username: String) -> Option<String> {
        self.network.load_device(username)
    }

    fn save_device(&self, username: String, token: String) {
        self.network.save_device(username, token);
    }

    fn send(&self, request: Request) -> Result<Answer, Unreachable> {
        if request.method != Method::Get {
            self.writes.lock().expect("lock").push(request.path.clone());
        }
        if request.method == Method::Get && request.path == "/api/auth/vault" {
            return Ok(self.vault.clone());
        }
        self.network.send(request)
    }
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_device_remembers_its_closed_vault_across_sign_out(db: DbPool) {
    Lab::run(db, |lab| {
        let phone = full_phone(1);
        assert_eq!(lab.sync(&phone).encryption, Encryption::Server);
        let old = lab
            .network
            .send(Request {
                method: Method::Get,
                path: "/api/auth/vault".to_owned(),
                token: Some(lab.token.clone()),
                body: Vec::new(),
            })
            .expect("old vault");
        assert_eq!(old.status, 200);
        let ways = create_ways();
        assert_eq!(
            lab.only_devices(&phone, &ways)
                .expect("only devices")
                .encryption,
            Encryption::OnlyMyDevices
        );
        lock(&*phone).expect("clear the local key");
        phone.put(id(2), night(2, "locally recorded"));
        let before = lab.dump();

        for vault in [
            old,
            Answer {
                status: 404,
                body: br#"{"error":"Vault missing","code":"VAULT_MISSING"}"#.to_vec(),
            },
        ] {
            let server = VaultRead {
                network: &lab.network,
                vault,
                writes: Mutex::default(),
            };
            let result = synchronize(&*phone, &server, &lab.token);
            assert!(
                matches!(result, Err(ClientError::Untrusted { .. })),
                "{result:?}"
            );
            assert!(server.writes.into_inner().expect("lock").is_empty());
            assert_eq!(lab.dump(), before);
        }
        lab.unlock(&phone, &ways.recovery_key)
            .expect("correct vault opens");
        assert_done(&lab.sync(&phone));
        lab.assert_encrypted();
    })
    .await;
}

struct RefuseAccessChange<'a>(&'a Network, bool);

impl Server for RefuseAccessChange<'_> {
    fn address(&self) -> String {
        self.0.address()
    }

    fn load_device(&self, username: String) -> Option<String> {
        self.0.load_device(username)
    }

    fn save_device(&self, username: String, token: String) {
        self.0.save_device(username, token);
    }

    fn send(&self, request: Request) -> Result<Answer, Unreachable> {
        if request.method == Method::Patch && request.path == "/api/auth/vault" {
            if self.1 {
                let accepted = self.0.send(request)?;
                assert_eq!(accepted.status, 200);
                return Err(Unreachable::Failed {
                    reason: "connection lost after writing".to_owned(),
                });
            }
            return Ok(Answer {
                status: 409,
                body: br#"{"error":"The vault changed","code":"VAULT_CONFLICT"}"#.to_vec(),
            });
        }
        self.0.send(request)
    }
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_refused_server_access_change_requires_a_new_key(db: DbPool) {
    Lab::run(db, |lab| {
        let phone = full_phone(1);
        assert_done(&lab.sync(&phone));
        lab.only_devices(&phone, &create_ways()).expect("only devices");
        let before = lab.kids();
        let server = RefuseAccessChange(&lab.network, false);
        let refused = allow_server(&*phone, &server, &lab.token);
        assert!(matches!(refused, Err(ClientError::Refused { code, .. }) if code == "SERVER_COPY_MAY_EXIST"));
        let refused = synchronize(&*phone, &lab.network, &lab.token);
        assert!(matches!(refused, Err(ClientError::Refused { code, .. }) if code == "SERVER_COPY_MAY_EXIST"));
        let fixed = lab.replace_key(&phone, &create_ways()).expect("rotated after refusal");
        assert_done(&fixed);
        assert_eq!(fixed.encryption, Encryption::OnlyMyDevices);
        lab.assert_encrypted();
        assert_ne!(lab.kids(), before);
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_successful_access_change_recovers_from_a_lost_answer(db: DbPool) {
    Lab::run(db, |lab| {
        let phone = full_phone(1);
        assert_done(&lab.sync(&phone));
        lab.only_devices(&phone, &create_ways())
            .expect("only devices");
        let before = lab.dump();
        let network = RefuseAccessChange(&lab.network, true);
        assert!(allow_server(&*phone, &network, &lab.token).is_err());
        assert_eq!(lab.sync(&phone).encryption, Encryption::Server);
        assert_eq!(lab.dump(), before);
        assert_eq!(lab.sync(&Pocket::new()).encryption, Encryption::Server);
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn setup_interruption_leaves_records_on_the_phone(db: DbPool) {
    Lab::run(db, |lab| {
        let phone = full_phone(1);
        let expected = phone.records();
        *lab.network.left.lock().expect("lock") = Some(2);
        let result = synchronize(&*phone, &lab.network, &lab.token);
        *lab.network.left.lock().expect("lock") = None;
        assert!(matches!(result, Err(ClientError::Unreachable { .. })));
        assert!(lab.dump().is_empty());
        assert_eq!(phone.records(), expected);
        assert_done(&lab.sync(&phone));
        lab.assert_encrypted();
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn an_existing_device_can_repair_the_servers_copy(db: DbPool) {
    Lab::run(db, |lab| {
        let phone = full_phone(1);
        assert_done(&lab.sync(&phone));
        let before = lab.dump();
        morpheus_client::repair_server_copy(&*phone, &lab.network, &lab.token)
            .expect("restored copy");
        assert_eq!(lab.dump(), before);
        let other = Pocket::new();
        assert_eq!(lab.sync(&other).encryption, Encryption::Server);
        assert_eq!(phone.records(), other.records());
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_device_stops_after_an_explicit_start_over(db: DbPool) {
    Lab::run(db, |lab| {
        let phone = full_phone(1);
        assert_done(&lab.sync(&phone));
        lab.only_devices(&phone, &create_ways())
            .expect("only devices");
        let kid = lab.kids().pop().expect("encrypted records");
        let body = serde_json::to_vec(&serde_json::json!({ "kid": kid })).expect("request");
        let response = lab
            .network
            .send(Request {
                method: Method::Post,
                path: "/api/auth/vault/start-over".to_owned(),
                token: Some(lab.token.clone()),
                body,
            })
            .expect("request");
        assert_eq!(
            response.status, 204,
            "start over must end the stored history"
        );
        assert!(lab.dump().is_empty());
        assert!(matches!(
            synchronize(&*phone, &lab.network, &lab.token),
            Err(ClientError::Untrusted { .. }),
        ));
        assert!(phone.load_key().expect("key storage").is_none());
        assert!(lab.dump().is_empty());
        assert!(phone.get(Kind::Night, id(1)).is_some());
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_phone_keeps_edits_made_before_an_access_change(db: DbPool) {
    Lab::run(db, |lab| {
        let (one, two) = (full_phone(3), Pocket::new());
        assert_done(&lab.sync(&one));
        assert_done(&lab.sync(&two));
        let addition = night(4, "made before changing access");
        two.put(id(4), addition.clone());
        let before = lab.dump();
        let ways = create_ways();
        lab.only_devices(&one, &ways).expect("only devices");
        assert!(
            !lab.dump()
                .iter()
                .any(|row| row.contains("made before changing access"))
        );
        assert_eq!(lab.sync(&two).encryption, Encryption::Locked);
        assert!(one.get(Kind::Night, id(4)).is_none());
        lab.unlock(&two, &ways.recovery_key).expect("unlocked");
        assert_done(&lab.sync(&two));
        assert_done(&lab.sync(&one));
        assert_eq!(one.get(Kind::Night, id(4)), Some(addition));
        assert_ne!(before, lab.dump());
        lab.assert_encrypted();
    })
    .await;
}

/// Three phones do random things with a bad network, while the encryption of their account
/// changes. Once everything is decided and synced, they have to agree.
#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn encrypted_phones_always_agree_in_the_end(db: DbPool) {
    Lab::run(db, |lab| {
        let phones = [Pocket::new(), Pocket::new(), Pocket::new()];
        let mut seed = 46_u64;
        // Xorshift, so that a failure can be repeated.
        let mut roll = move |sides: u64| {
            seed ^= seed << 13;
            seed ^= seed >> 7;
            seed ^= seed << 17;
            seed % sides
        };
        // The recovery keys that the user wrote down, the latest last.
        let mut written: Vec<String> = Vec::new();
        for phone in &phones {
            assert_eq!(lab.sync(phone).encryption, Encryption::Server);
        }
        let recover = |phone: &Pocket, written: &[String]| {
            let status = find_status(phone).expect("status");
            if status.encryption == Encryption::Locked {
                // The answer to the latest change may have been lost.
                let _ = written
                    .iter()
                    .rev()
                    .find(|key| lab.unlock(phone, key).is_ok());
            }
        };
        for step in 0..500 {
            let phone = &phones[roll(3) as usize];
            let number = id(u128::from(roll(6)) + 1);
            if roll(6) == 0 {
                *lab.network.left.lock().expect("lock") = Some(roll(12) as usize);
            }
            match roll(20) {
                0..=3 => {
                    let is_new = phone.get(Kind::Night, number).is_none();
                    phone.put(number, night(1, &format!("step {}", roll(4))));
                    if is_new {
                        phone.put(number, recording(3));
                    }
                }
                4 | 5 => phone.delete(Kind::Night, number),
                6 => phone.put(number, alarm(step)),
                7 => phone.delete(Kind::Alarm, number),
                8 => phone.put(SETTINGS_ID, settings(400 + roll(5) as u16)),
                9 | 10 => {
                    if let Some(conflict) = find_status(&**phone).expect("status").conflicts.first()
                    {
                        resolve(&**phone, conflict.kind, conflict.id, roll(2) == 0)
                            .expect("resolved");
                    }
                }
                11 => {
                    let ways = create_ways();
                    written.push(ways.recovery_key.clone());
                    let _ = match find_status(&**phone).expect("status").encryption {
                        Encryption::Server => lab.only_devices(phone, &ways),
                        _ => lab.replace_key(phone, &ways),
                    };
                }
                12 => {
                    // Continue work under whichever key the account currently permits.
                    let _ = synchronize(&**phone, &lab.network, &lab.token);
                }
                13 | 14 => recover(phone, &written),
                _ => {
                    let _ = synchronize(&**phone, &lab.network, &lab.token);
                }
            }
            *lab.network.left.lock().expect("lock") = None;
        }
        for _ in 0..5 {
            for phone in &phones {
                lab.sync(phone);
                recover(phone, &written);
                for conflict in lab.sync(phone).conflicts {
                    resolve(&**phone, conflict.kind, conflict.id, roll(2) == 0).expect("resolved");
                }
                lab.sync(phone);
            }
        }
        for phone in &phones {
            let status = lab.sync(phone);
            assert_done(&status);
            assert_eq!(status.unreadable, 0);
        }
        assert_eq!(phones[0].records(), phones[1].records());
        assert_eq!(phones[1].records(), phones[2].records());
        assert_eq!(lab.kids().len(), 1);
    })
    .await;
}
