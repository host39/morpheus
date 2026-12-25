//! Phones that encrypt their account, replace its key and turn encryption off again, on a network
//! and a server that cannot be trusted.

use std::sync::{Arc, Mutex};

use morpheus_client::{
    Answer, ClientError, Encryption, Method, NewWays, Phone, Request, Secret, Server, Status,
    Unreachable, WayKind, accept_unencrypted, add_way, create_recovery_key, find_status, list_ways,
    lock, remove_way, replace_key, resolve, sign_in, synchronize, turn_off_encryption,
    turn_on_encryption, unlock, unlock_with_session,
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

    fn turn_on(&self, phone: &Pocket, ways: &NewWays) -> Result<Status, ClientError> {
        turn_on_encryption(phone, &self.network, &self.token, USER, PASSWORD, ways)
    }

    fn turn_off(&self, phone: &Pocket) -> Result<Status, ClientError> {
        turn_off_encryption(phone, &self.network, &self.token)
    }

    /// The user confirms on this phone that encryption ended.
    fn accept(&self, phone: &Pocket) -> Status {
        accept_unencrypted(phone, &self.network, &self.token).expect("synced")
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

    fn change_database(&self, statement: &'static str) {
        self.network
            .runtime
            .block_on(sqlx::raw_sql(statement).execute(&self.db))
            .expect("changed");
    }

    /// Everything that the server stores about the records of the account.
    fn dump(&self) -> Vec<String> {
        self.network
            .runtime
            .block_on(sqlx::query_scalar("SELECT records::text FROM records").fetch_all(&self.db))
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

    fn assert_plain(&self) {
        assert_eq!(self.kids(), [""]);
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
        assert_done(&lab.sync(&one));
        lab.assert_plain();
        let ways = NewWays {
            passphrase: Some(PASSPHRASE.to_owned()),
            with_password: true,
            ..create_ways()
        };
        let status = lab.turn_on(&one, &ways).expect("turned on");
        assert_done(&status);
        assert_eq!(status.encryption, Encryption::On);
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
        let first = create_ways();
        lab.turn_on(&phone, &first).expect("turned on");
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
        let old = create_ways();
        lab.turn_on(&one, &old).expect("turned on");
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
async fn turning_encryption_off_leaves_plain_records(db: DbPool) {
    Lab::run(db, |lab| {
        let (one, two, locked) = (full_phone(60), Pocket::new(), Pocket::new());
        let ways = create_ways();
        lab.turn_on(&one, &ways).expect("turned on");
        lab.unlock(&two, &ways.recovery_key).expect("unlocked");
        assert_done(&lab.sync(&two));
        lab.sync(&locked);

        let status = lab.turn_off(&one).expect("turned off");
        assert_done(&status);
        assert_eq!(status.encryption, Encryption::Off);
        lab.assert_plain();
        assert!(!phone_keeps_its_key(&one));
        // Every other phone asks, whether it has the key or not.
        two.put(id(1), night(1, "plain again"));
        locked.put(id(900), night(99, "typed while locked"));
        let before = lab.dump();
        for (phone, waiting) in [(&two, 1), (&locked, 2)] {
            let status = lab.sync(phone);
            assert_eq!(status.encryption, Encryption::Doubtful);
            assert_eq!(status.waiting, waiting);
        }
        assert_eq!(lab.dump(), before);
        for phone in [&two, &locked] {
            let status = lab.accept(phone);
            assert_done(&status);
            assert_eq!(status.encryption, Encryption::Off);
            assert!(!phone_keeps_its_key(phone));
        }
        assert_done(&lab.sync(&one));
        assert_done(&lab.sync(&two));
        assert_eq!(one.records(), two.records());
        assert_eq!(one.records(), locked.records());

        // It can be turned on again.
        let status = lab.turn_on(&two, &create_ways()).expect("turned on");
        assert_eq!(status.encryption, Encryption::On);
        lab.assert_encrypted();
        assert_eq!(lab.sync(&one).encryption, Encryption::Locked);
    })
    .await;
}

/// The connection breaks after each request in turn, once with its answer lost.
#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn every_step_can_be_interrupted(db: DbPool) {
    Lab::run(db, |lab| {
        let (one, two) = (full_phone(3), Pocket::new());
        let expected = one.records();
        assert_done(&lab.sync(&one));
        let mut current = create_ways();
        // Repeats a step with a break after ever more requests, until it gets through.
        let interrupt = |step: &dyn Fn() -> Result<Status, ClientError>, repair: &dyn Fn()| {
            for requests in 1.. {
                *lab.network.left.lock().expect("lock") = Some(requests);
                let result = step();
                *lab.network.left.lock().expect("lock") = None;
                match result {
                    Ok(_) => break,
                    Err(ClientError::Unreachable { .. }) => repair(),
                    Err(error) => panic!("after {requests} requests: {error}"),
                }
            }
        };

        // The user wrote the recovery key down before, so a lost answer locks nobody out.
        let continue_with = |ways: &NewWays| {
            let status = lab.sync(&one);
            if status.encryption == Encryption::Locked {
                lab.unlock(&one, &ways.recovery_key).expect("unlocked");
                lab.sync(&one);
            }
        };
        let turn_on = || match find_status(&*one).expect("status").encryption {
            Encryption::Off => lab.turn_on(&one, &current),
            _ => synchronize(&*one, &lab.network, &lab.token),
        };
        interrupt(&turn_on, &|| continue_with(&current));
        assert_done(&lab.sync(&one));
        lab.assert_encrypted();

        let next = create_ways();
        let is_replaced = || lab.unlock(&Pocket::new(), &next.recovery_key).is_ok();
        let replace = || {
            let left = lab.network.left.lock().expect("lock").take();
            let replaced = is_replaced();
            *lab.network.left.lock().expect("lock") = left;
            match replaced {
                true => synchronize(&*one, &lab.network, &lab.token),
                false => lab.replace_key(&one, &next),
            }
        };
        interrupt(&replace, &|| {
            let status = lab.sync(&one);
            if status.encryption == Encryption::Locked {
                lab.unlock(&one, &next.recovery_key).expect("unlocked");
            }
        });
        assert_done(&lab.sync(&one));
        lab.assert_encrypted();
        current = next;
        lab.unlock(&two, &current.recovery_key).expect("unlocked");
        assert_done(&lab.sync(&two));
        assert_eq!(two.records(), expected);

        interrupt(&|| lab.turn_off(&one), &|| {});
        assert_done(&lab.sync(&one));
        lab.assert_plain();
        assert_eq!(lab.sync(&two).encryption, Encryption::Doubtful);
        let accept = || accept_unencrypted(&*two, &lab.network, &lab.token);
        interrupt(&accept, &|| {});
        assert_done(&lab.sync(&two));
        assert_eq!(one.records(), expected);
        assert_eq!(two.records(), expected);
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_changed_record_does_not_open(db: DbPool) {
    Lab::run(db, |lab| {
        let (one, two) = (full_phone(3), Pocket::new());
        let ways = create_ways();
        lab.turn_on(&one, &ways).expect("turned on");
        // The server swaps two nights.
        lab.change_database(
            "UPDATE records r SET body = other.body, revision = r.revision + 1000
             FROM records other
             WHERE r.kind = 'night' AND other.kind = 'night' AND r.user_id = other.user_id
               AND (r.id, other.id) IN (
                 ('00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000002'),
                 ('00000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000001'));
             UPDATE histories SET revision = revision + 1000;",
        );
        lab.unlock(&two, &ways.recovery_key).expect("unlocked");
        let status = lab.sync(&two);
        assert_eq!((status.unreadable, status.waiting), (2, 0));
        assert_eq!(two.get(Kind::Night, id(1)), None);
        assert_eq!(two.get(Kind::Night, id(3)), one.get(Kind::Night, id(3)));

        // The phone that still has them repairs both.
        assert_done(&lab.sync(&one));
        let status = lab.sync(&two);
        assert_done(&status);
        assert_eq!(status.unreadable, 0);
        assert_eq!(one.records(), two.records());
        assert_eq!(one.records(), full_phone(3).records());
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_server_cannot_talk_a_phone_out_of_encryption(db: DbPool) {
    Lab::run(db, |lab| {
        let (one, two) = (full_phone(1), Pocket::new());
        let first = create_ways();
        lab.turn_on(&one, &first).expect("turned on");
        lab.sync(&two);
        lab.change_database(
            "CREATE TABLE old_vaults AS SELECT * FROM auth.vaults;
             CREATE TABLE old_slots AS SELECT * FROM auth.vault_slots;",
        );
        let second = create_ways();
        lab.replace_key(&one, &second).expect("replaced");
        one.put(id(2), night(2, "a secret dream"));
        two.put(id(3), night(3, "a secret dream"));

        // It shows the vault from before.
        lab.change_database(
            "DELETE FROM auth.vaults;
             INSERT INTO auth.vaults SELECT * FROM old_vaults;
             INSERT INTO auth.vault_slots SELECT * FROM old_slots;",
        );
        let refused = synchronize(&*one, &lab.network, &lab.token);
        assert!(
            matches!(refused, Err(ClientError::Untrusted { .. })),
            "{refused:?}"
        );

        // It hides the vault, and what it knows about earlier keys.
        lab.change_database("DELETE FROM auth.vaults; DELETE FROM auth.vault_retired_keys;");
        for phone in [&one, &two] {
            assert_eq!(lab.sync(phone).encryption, Encryption::Doubtful);
        }
        assert!(!lab.dump().iter().any(|row| row.contains("secret")));
        assert!(phone_keeps_its_key(&one));
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_vault_that_a_phone_ended_does_not_come_back(db: DbPool) {
    Lab::run(db, |lab| {
        let phone = full_phone(1);
        let ways = create_ways();
        lab.turn_on(&phone, &ways).expect("turned on");
        lab.change_database(
            "CREATE TABLE old_vaults AS SELECT * FROM auth.vaults;
             CREATE TABLE old_slots AS SELECT * FROM auth.vault_slots;",
        );
        let status = lab.turn_off(&phone).expect("turned off");
        assert_eq!(status.encryption, Encryption::Off);
        assert_eq!(lab.sync(&phone).encryption, Encryption::Off);

        // The server said that it is gone, and has it all the same.
        lab.change_database(
            "INSERT INTO auth.vaults SELECT * FROM old_vaults;
             INSERT INTO auth.vault_slots SELECT * FROM old_slots;",
        );
        let refused = synchronize(&*phone, &lab.network, &lab.token);
        assert!(
            matches!(refused, Err(ClientError::Untrusted { .. })),
            "{refused:?}"
        );
        assert!(lab.unlock(&phone, &ways.recovery_key).is_err());

        lab.change_database("DELETE FROM auth.vaults;");
        assert_eq!(lab.sync(&phone).encryption, Encryption::Off);
        let status = lab.turn_on(&phone, &create_ways()).expect("turned on");
        assert_eq!(status.encryption, Encryption::On);
    })
    .await;
}

/// What a server could have kept from before, or made up.
#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_server_cannot_add_records_to_an_encrypted_account(db: DbPool) {
    Lab::run(db, |lab| {
        let phone = full_phone(3);
        assert_done(&lab.sync(&phone));
        lab.change_database("CREATE TABLE plain_records AS SELECT * FROM records;");
        lab.turn_on(&phone, &create_ways()).expect("turned on");
        lab.change_database("CREATE TABLE old_records AS SELECT * FROM records;");
        phone.put(id(1), night(1, "the truth"));
        phone.put(id(500), alarm(400));
        lab.replace_key(&phone, &create_ways()).expect("replaced");
        assert_done(&lab.sync(&phone));
        let truth = phone.records();

        // An earlier night and a made up one in plain text, an earlier alarm with the earlier key,
        // and a night that says the same as before.
        lab.change_database(
            "UPDATE records r SET body = old.body, day = old.day, revision = r.revision + 1000
             FROM plain_records old
             WHERE r.kind = 'night' AND old.kind = 'night' AND r.user_id = old.user_id
               AND r.id = old.id AND r.id <> '00000000-0000-0000-0000-000000000003';
             UPDATE records r SET body = old.body, revision = r.revision + 1000
             FROM old_records old
             WHERE r.kind = 'alarm' AND old.kind = 'alarm' AND r.user_id = old.user_id
               AND r.id = old.id;
             INSERT INTO records (stored_at, revision, user_id, id, day, kind, body)
             SELECT stored_at, 5000, user_id, '00000000-0000-0000-0000-000000000900', day, kind, body
             FROM plain_records
             WHERE kind = 'night' AND id = '00000000-0000-0000-0000-000000000003';
             UPDATE histories SET revision = 5000;",
        );
        for _ in 0..2 {
            let status = lab.sync(&phone);
            assert_eq!((status.unreadable, status.waiting), (3, 0));
            assert_eq!(phone.records(), truth);
            // Only the night that says nothing new was encrypted again.
            assert_eq!(lab.kids().len(), 3, "a plain, an earlier and the current key");
        }

        // Replacing the key takes over what is there.
        let status = lab.replace_key(&phone, &create_ways()).expect("replaced");
        assert_eq!(status.unreadable, 0);
        assert!(phone.get(Kind::Night, id(0x900)).is_some());
        lab.assert_encrypted();
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_phone_gets_what_changed_while_another_one_turned_encryption_off(db: DbPool) {
    Lab::run(db, |lab| {
        let (one, two) = (full_phone(3), Pocket::new());
        let ways = create_ways();
        lab.turn_on(&one, &ways).expect("turned on");
        lab.unlock(&two, &ways.recovery_key).expect("unlocked");
        assert_done(&lab.sync(&two));

        one.put(id(1), night(1, "edited on the way"));
        one.put(id(4), night(4, "added on the way"));
        let mut refused = 0;
        for requests in 1.. {
            *lab.network.left.lock().expect("lock") = Some(requests);
            let result = lab.turn_off(&one);
            *lab.network.left.lock().expect("lock") = None;
            let status = lab.sync(&two);
            refused = refused.max(status.unreadable);
            assert_eq!(status.waiting, 0);
            if result.is_ok() {
                break;
            }
        }
        assert_eq!(refused, 2, "the server could have made them up");
        assert_done(&lab.sync(&one));
        let status = lab.accept(&two);
        assert_done(&status);
        assert_eq!((status.encryption, status.unreadable), (Encryption::Off, 0));
        assert_eq!(one.records(), two.records());
        assert_eq!(
            two.get(Kind::Night, id(1)),
            Some(night(1, "edited on the way"))
        );
        lab.assert_plain();
    })
    .await;
}

/// A server that keeps the vault although it got a signed end of it.
struct Refusing<'a> {
    network: &'a Network,
    /// Refuses before anything is signed.
    warns: bool,
    /// The requests that would change something.
    writes: Mutex<Vec<String>>,
}

impl Server for Refusing<'_> {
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
        let writes = request.method != Method::Get;
        if writes {
            self.writes.lock().expect("lock").push(request.path.clone());
        }
        let refuses = request.path == "/api/auth/vault/disable" && (writes || self.warns);
        let answer = self.network.send(request)?;
        if !refuses {
            return Ok(answer);
        }
        Ok(Answer {
            status: 409,
            body: br#"{"error":"Something still needs the encryption.","code":"VAULT_IN_USE"}"#
                .to_vec(),
        })
    }
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn a_server_cannot_use_an_end_that_it_refused(db: DbPool) {
    Lab::run(db, |lab| {
        let phone = full_phone(1);
        let ways = create_ways();
        lab.turn_on(&phone, &ways).expect("turned on");
        lab.change_database(
            "CREATE TABLE old_vaults AS SELECT * FROM auth.vaults;
             CREATE TABLE old_slots AS SELECT * FROM auth.vault_slots;",
        );
        let refuse = |warns: bool| {
            let server = Refusing {
                network: &lab.network,
                warns,
                writes: Mutex::default(),
            };
            let refused = turn_off_encryption(&*phone, &server, &lab.token);
            assert!(
                matches!(&refused, Err(ClientError::Refused { code, .. }) if code == "VAULT_IN_USE"),
                "{refused:?}"
            );
            server.writes.into_inner().expect("lock")
        };

        // Asked first, the server gets neither a plain record nor a signed end.
        assert_eq!(refuse(true), [""; 0]);
        lab.assert_encrypted();
        // Now it gets both, and says that encryption goes on.
        let writes = refuse(false);
        assert_eq!(writes.last().map(String::as_str), Some("/api/auth/vault/disable"));
        lab.change_database(
            "INSERT INTO auth.vaults SELECT * FROM old_vaults;
             INSERT INTO auth.vault_slots SELECT * FROM old_slots;",
        );
        let status = lab.sync(&phone);
        assert_done(&status);
        assert_eq!(status.encryption, Encryption::On);
        lab.assert_encrypted();

        // Later it hides the vault and shows the end.
        lab.change_database("DELETE FROM auth.vaults;");
        phone.put(id(2), night(2, "a secret dream"));
        let before = lab.dump();
        for _ in 0..2 {
            let status = lab.sync(&phone);
            assert_eq!((status.encryption, status.waiting), (Encryption::Doubtful, 1));
        }
        assert_eq!(lab.dump(), before);
        assert!(phone_keeps_its_key(&phone));

        // Without a confirmation the phone goes on as soon as the vault is back.
        lab.change_database(
            "INSERT INTO auth.vaults SELECT * FROM old_vaults;
             INSERT INTO auth.vault_slots SELECT * FROM old_slots;",
        );
        let status = lab.sync(&phone);
        assert_done(&status);
        assert_eq!(status.encryption, Encryption::On);
        lab.assert_encrypted();

        // The user can still end it, on this phone or by confirming.
        lab.change_database("DELETE FROM auth.vaults;");
        let status = lab.accept(&phone);
        assert_done(&status);
        assert_eq!(status.encryption, Encryption::Off);
        lab.assert_plain();
    })
    .await;
}

#[sqlx::test(migrations = false)]
#[ignore = "requires PostgreSQL"]
async fn an_account_stays_encrypted_when_turning_it_off_is_interrupted(db: DbPool) {
    Lab::run(db, |lab| {
        let phone = full_phone(1);
        lab.turn_on(&phone, &create_ways()).expect("turned on");
        // The records are plain by then, and the vault is still there.
        let mut requests = 1;
        while lab.kids() != [""] {
            *lab.network.left.lock().expect("lock") = Some(requests);
            lab.turn_off(&phone).expect_err("interrupted");
            *lab.network.left.lock().expect("lock") = None;
            requests += 1;
        }
        let status = lab.sync(&phone);
        assert_done(&status);
        assert_eq!(status.encryption, Encryption::On);
        lab.assert_encrypted();
    })
    .await;
}

fn phone_keeps_its_key(phone: &Pocket) -> bool {
    phone.load_key().is_ok_and(|key| key.is_some())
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
        let recover = |phone: &Pocket, written: &[String]| {
            let status = find_status(phone).expect("status");
            match status.encryption {
                Encryption::Locked => {
                    // The answer to the latest change may have been lost.
                    let _ = written
                        .iter()
                        .rev()
                        .find(|key| lab.unlock(phone, key).is_ok());
                }
                Encryption::Doubtful => {
                    let _ = accept_unencrypted(phone, &lab.network, &lab.token);
                }
                _ => {}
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
                        Encryption::Off => lab.turn_on(phone, &ways),
                        _ => lab.replace_key(phone, &ways),
                    };
                }
                12 => {
                    let _ = lab.turn_off(phone);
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
