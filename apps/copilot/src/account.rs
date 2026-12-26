//! One password sign-in for this device. RSAuth checks the vault on every call.

use jiff::Timestamp;
use morpheus_records::keys_with_retired;
use rsauth::base64url::{decode, encode};
use rsauth::opaque::Login;
use rsauth::vault::{
    Header, Keys, Memory, RecoveryKey, RetiredKey, Secret, SlotKind, Standing, VaultError,
    standing, unlock,
};
use serde::{Deserialize, Serialize};
use serde_json::json;
use uuid::Uuid;
use zeroize::Zeroizing;

use crate::reports::Query;
use crate::{Data, Device, Error, Result, Server};

/// One secret-store entry. The binding is to the address and name the user entered.
#[derive(Deserialize, Serialize)]
struct Session {
    place: String,
    account: Uuid,
    token: Zeroizing<String>,
    key: Option<Zeroizing<String>>,
}

impl Session {
    async fn save(&self, device: &impl Device) -> Result<()> {
        let text = Zeroizing::new(serde_json::to_string(self).map_err(|_| Error::Storage)?);
        device.keep("session", Some(&text)).await
    }
}

async fn take(device: &impl Device, name: &str) -> Result<Option<Zeroizing<String>>> {
    let entered = device.secret(name).await?.map(Zeroizing::new);
    if entered.is_some() {
        device.keep(name, None).await?;
    }
    Ok(entered.filter(|secret| !secret.is_empty()))
}

pub(crate) async fn run(
    server: &Server<'_, impl Device>,
    query: Query,
    now: Timestamp,
) -> Result<String> {
    let device = server.device;
    let password = take(device, "password").await?;
    let typed = take(device, "passphrase").await?;
    let username = device.secret("username").await?.ok_or(Error::SignedOut)?;
    let username = username.trim();
    let place = Memory::place(&server.origin, username);
    let saved = device.secret("session").await?.map(Zeroizing::new);
    let session: Option<Session> = saved
        .as_ref()
        .map(|text| serde_json::from_str(text))
        .transpose()
        .map_err(|_| Error::Storage)?;
    let session = session.filter(|session| session.place == place);
    let (mut session, export) = if let Some(password) = password {
        device.keep("session", None).await?;
        let (signed, export) = sign_in(server, username, &password, place).await?;
        signed.save(device).await?;
        if let Some(previous) = session {
            let url = format!("{}/api/auth/logout", server.origin);
            let _ = device
                .request(&url, Some(&previous.token), Some(&json!({})))
                .await;
        }
        (signed, Some(export))
    } else {
        (session.ok_or(Error::SignedOut)?, None)
    };
    let keys = open(
        server,
        &mut session,
        export.as_ref().map(|key| key.as_slice()),
        typed.as_ref().map(|text| text.as_str()),
    )
    .await?;
    query
        .answer(server, session.account, &session.token, &keys, now)
        .await
}

async fn sign_in(
    server: &Server<'_, impl Device>,
    username: &str,
    password: &str,
    place: String,
) -> Result<(Session, Zeroizing<Vec<u8>>)> {
    #[derive(Deserialize)]
    #[serde(rename_all = "camelCase")]
    struct Started {
        login: String,
        credential_response: String,
    }
    #[derive(Deserialize)]
    struct Signed {
        token: Zeroizing<String>,
        user: User,
    }
    #[derive(Deserialize)]
    struct User {
        id: Uuid,
        username: String,
        pending: bool,
    }

    let (login, request) = Login::start(password).map_err(|_| Error::SignedOut)?;
    let Data { data: start }: Data<Started> = server
        .send(
            "auth/opaque/login/start",
            None,
            Some(&json!({"username": username, "credentialRequest": encode(&request)})),
        )
        .await?;
    let response = decode(&start.credential_response).ok_or(Error::Refused)?;
    let proof = login
        .finish(password, &response)
        .map_err(|_| Error::SignedOut)?;
    let Data { data }: Data<Signed> = server
        .send(
            "auth/opaque/login/finish",
            None,
            Some(&json!({
                "login": start.login,
                "credentialFinalization": encode(&proof.finalization),
                "serverProof": rsauth::bind_to_server(&server.origin, &encode(&proof.session_key)),
            })),
        )
        .await?;
    if data.user.pending || !data.user.username.eq_ignore_ascii_case(username) {
        return Err(Error::Refused);
    }
    Ok((
        Session {
            place,
            account: data.user.id,
            token: data.token,
            key: None,
        },
        proof.export_key,
    ))
}

async fn open(
    server: &Server<'_, impl Device>,
    session: &mut Session,
    export: Option<&[u8]>,
    typed: Option<&str>,
) -> Result<Vec<Keys>> {
    #[derive(Deserialize)]
    struct Retired {
        items: Vec<RetiredKey>,
    }

    let memory: Memory = server
        .device
        .read(&session.place)
        .await?
        .map(|text| serde_json::from_str(&text))
        .transpose()
        .map_err(|_| Error::Storage)?
        .unwrap_or_default();
    let held = session
        .key
        .as_ref()
        .map(|text| Keys::import(text))
        .transpose()
        .map_err(|_| Error::Storage)?;
    let header = match server
        .read::<Data<Header>>("auth/vault", &session.token)
        .await
    {
        Err(Error::MissingVault) => None,
        answer => Some(answer?.data),
    };
    let Retired { items } = server.read("auth/vault/retired", &session.token).await?;
    if items.len() > 256 {
        return Err(Error::Limit);
    }
    let check = |keys: Option<&Keys>| {
        standing(keys, &memory, header.as_ref(), &items).map_err(|failure| match failure {
            VaultError::StartedOver => Error::StartedOver,
            _ => Error::Untrusted,
        })
    };
    let status = check(held.as_ref())?;
    // A read-only plugin never provisions a vault.
    let header = header.as_ref().ok_or(Error::MissingVault)?;
    if !matches!(status, Standing::Ready(_)) && session.key.take().is_some() {
        session.save(server.device).await?;
    }
    let keys = match status {
        Standing::Ready(_) => held.ok_or(Error::Untrusted)?,
        Standing::AskServer => {
            #[derive(Deserialize)]
            struct Wrapped {
                kid: String,
                sealed: String,
            }
            let device = server.device.device_key();
            let Data { data }: Data<Wrapped> = server
                .send(
                    "auth/vault/open",
                    Some(&session.token),
                    Some(&json!({"deviceKey": device.public()})),
                )
                .await?;
            if data.kid != header.kid {
                return Err(Error::Untrusted);
            }
            device
                .open(&memory, header, &session.account.to_string(), &data.sealed)
                .map_err(|_| Error::Untrusted)?
        }
        Standing::Locked => unlock_device(header, &memory, export, typed)?,
        Standing::Create => return Err(Error::MissingVault),
    };
    let Standing::Ready(next) = check(Some(&keys))? else {
        return Err(Error::Untrusted);
    };
    if next != memory {
        let text = serde_json::to_string(&next).map_err(|_| Error::Storage)?;
        server.device.write(&session.place, &text).await?;
    }
    if session.key.is_none() {
        session.key = Some(keys.export());
        session.save(server.device).await?;
    }
    Ok(keys_with_retired(keys, &items))
}

fn unlock_device(
    header: &Header,
    memory: &Memory,
    export: Option<&[u8]>,
    typed: Option<&str>,
) -> Result<Keys> {
    let try_slots = |kind, secret: Secret<'_>| {
        header
            .slots
            .iter()
            .filter(|slot| slot.kind == kind)
            .find_map(|slot| unlock(header, &slot.id, &secret, memory.seen()).ok())
    };
    if let Some(key) = export
        && let Some(keys) = try_slots(SlotKind::Password, Secret::Password(key))
    {
        return Ok(keys);
    }
    let typed = typed.ok_or(Error::Locked)?;
    if let Ok(recovery) = RecoveryKey::parse(typed)
        && let Some(keys) = try_slots(SlotKind::RecoveryKey, Secret::RecoveryKey(&recovery))
    {
        return Ok(keys);
    }
    try_slots(SlotKind::Passphrase, Secret::Passphrase(typed)).ok_or(Error::Locked)
}
