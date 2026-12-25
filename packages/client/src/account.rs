//! Accounts of the server, which come from RSAuth. A password never leaves the phone.

use rsauth::base64url::{decode, encode};
use rsauth::bind_to_server;
use rsauth::opaque::{self, Login, Registration};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::error::ClientError;
use crate::server::{Data, Method, Request, Server, call, send};

/// What the sign-in screen has to know about a server.
#[derive(Debug, Clone, PartialEq, Eq, Deserialize, uniffi::Record)]
#[serde(rename_all = "camelCase")]
pub struct Welcome {
    /// Nobody has an account yet. The first one needs the setup token of the server.
    pub needs_setup: bool,
    pub registration: SignUps,
    /// Ways to sign in. The app knows `password`.
    pub methods: Vec<String>,
}

/// Who may create an account.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, uniffi::Enum)]
#[serde(rename_all = "lowercase")]
pub enum SignUps {
    Off,
    /// An administrator approves each account.
    Pending,
    Open,
}

/// A device that is signed in.
#[derive(Clone, PartialEq, Eq, uniffi::Record)]
pub struct Session {
    /// Secret.
    pub token: String,
    pub user_id: Uuid,
    pub username: String,
    /// Secret, and never stored. Opens the encryption of an account that its password unlocks.
    pub export_key: Vec<u8>,
}

#[derive(Deserialize)]
struct SignedIn {
    token: String,
    user: User,
    device: Option<String>,
}

#[derive(Deserialize)]
struct User {
    id: Uuid,
    username: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct LoginStart<'a> {
    username: &'a str,
    credential_request: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    device: Option<String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct LoginStarted {
    login: String,
    credential_response: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct LoginFinish {
    login: String,
    credential_finalization: String,
    server_proof: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct RegisterStart<'a> {
    username: &'a str,
    registration_request: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct RegisterStarted {
    registration: String,
    registration_response: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct RegisterFinish<'a> {
    registration: String,
    display_name: &'a str,
    #[serde(skip_serializing_if = "Option::is_none")]
    setup_token: Option<&'a str>,
    registration_record: String,
}

/// Finds out whether a Morpheus server answers, and who can sign in.
#[uniffi::export]
pub fn greet(server: &dyn Server) -> Result<Welcome, ClientError> {
    let Data { data } = call(
        server,
        Request {
            method: Method::Get,
            path: "/api/auth/setup".to_owned(),
            token: None,
            body: Vec::new(),
        },
    )?;
    Ok(data)
}

/// Takes a second or more, because the password is stretched on the phone.
#[uniffi::export]
pub fn sign_in(
    server: &dyn Server,
    username: &str,
    password: &str,
) -> Result<Session, ClientError> {
    let (login, request) = Login::start(password).map_err(explain)?;
    let place = username.trim().to_lowercase();
    let started: LoginStarted = post(
        server,
        "/api/auth/opaque/login/start",
        &LoginStart {
            username,
            credential_request: encode(&request),
            device: server.load_device(place.clone()),
        },
    )?;
    let response = decode(&started.credential_response).ok_or(ClientError::NotUnderstood)?;
    let proof = login.finish(password, &response).map_err(explain)?;
    let mut signed_in: SignedIn = post(
        server,
        "/api/auth/opaque/login/finish",
        &LoginFinish {
            login: started.login,
            credential_finalization: encode(&proof.finalization),
            server_proof: bind_to_server(
                &read_origin(&server.address()),
                &encode(&proof.session_key),
            ),
        },
    )?;
    let device = signed_in.device.take();
    let session = to_session(signed_in, username, &proof.export_key)?;
    if let Some(device) = device {
        server.save_device(place, device);
    }
    Ok(session)
}

/// Creates an account and signs in. Only the first one of a server needs `setup_token`.
#[uniffi::export]
pub fn sign_up(
    server: &dyn Server,
    username: &str,
    password: &str,
    setup_token: Option<String>,
) -> Result<Session, ClientError> {
    let (registration, request) = Registration::start(password).map_err(explain)?;
    let started: RegisterStarted = post(
        server,
        "/api/auth/opaque/register/start",
        &RegisterStart {
            username,
            registration_request: encode(&request),
        },
    )?;
    let response = decode(&started.registration_response).ok_or(ClientError::NotUnderstood)?;
    let registered = registration.finish(password, &response).map_err(explain)?;
    let signed_in = post(
        server,
        "/api/auth/opaque/register/finish",
        &RegisterFinish {
            registration: started.registration,
            display_name: username,
            setup_token: setup_token.as_deref(),
            registration_record: encode(&registered.upload),
        },
    )?;
    to_session(signed_in, username, &registered.export_key)
}

/// Ends the session on the server. The records on the phone stay.
#[uniffi::export]
pub fn sign_out(server: &dyn Server, token: String) -> Result<(), ClientError> {
    send(
        server,
        Request {
            method: Method::Post,
            path: "/api/auth/logout".to_owned(),
            token: Some(token),
            body: Vec::new(),
        },
    )
    .map(drop)
}

/// The scheme, host and port of an address, as the server names itself in `AUTH_PUBLIC_URL`.
fn read_origin(address: &str) -> String {
    let (scheme, rest) = address.split_once("://").unwrap_or(("https", address));
    let host = rest.split('/').next().unwrap_or_default();
    let usual_port = if scheme == "http" { ":80" } else { ":443" };
    let host = host.strip_suffix(usual_port).unwrap_or(host);
    format!("{scheme}://{host}")
}

fn post<T: serde::de::DeserializeOwned>(
    server: &dyn Server,
    path: &str,
    body: &impl Serialize,
) -> Result<T, ClientError> {
    let Data { data } = call(
        server,
        Request {
            method: Method::Post,
            path: path.to_owned(),
            token: None,
            body: serde_json::to_vec(body).map_err(|_| ClientError::NotUnderstood)?,
        },
    )?;
    Ok(data)
}

/// The phone finds what it knows about the encryption of an account by its name, so a server must
/// not answer with another one.
fn to_session(
    SignedIn { token, user, .. }: SignedIn,
    username: &str,
    export_key: &[u8],
) -> Result<Session, ClientError> {
    if !user.username.eq_ignore_ascii_case(username.trim()) {
        return Err(ClientError::Untrusted {
            reason: "The server answered with another account.".to_owned(),
        });
    }
    Ok(Session {
        token,
        user_id: user.id,
        username: user.username,
        export_key: export_key.to_vec(),
    })
}

fn explain(error: opaque::ClientError) -> ClientError {
    let (code, reason) = match error {
        opaque::ClientError::Rejected => (
            "INVALID_CREDENTIALS",
            "The username or the password is wrong.".to_owned(),
        ),
        opaque::ClientError::Password(error) => ("VALIDATION_ERROR", error.public_message()),
        _ => return ClientError::NotUnderstood,
    };
    ClientError::Refused {
        code: code.to_owned(),
        reason,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_sign_in_is_made_for_the_origin_of_an_address() {
        for (address, origin) in [
            ("https://sleep.example.com", "https://sleep.example.com"),
            ("https://example.com:443/sleep", "https://example.com"),
            ("https://example.com:8443/sleep", "https://example.com:8443"),
            ("https://[2001:db8::1]:443", "https://[2001:db8::1]"),
            ("http://localhost:80", "http://localhost"),
            ("http://localhost:3000", "http://localhost:3000"),
        ] {
            assert_eq!(read_origin(address), origin);
        }
    }

    #[test]
    fn a_server_cannot_answer_with_another_account() {
        let answer = |username: &str| SignedIn {
            token: "token".to_owned(),
            user: User {
                id: Uuid::nil(),
                username: username.to_owned(),
            },
            device: None,
        };
        assert!(to_session(answer("Sleeper"), " sleeper ", &[]).is_ok());
        let refused = to_session(answer("sleeper2"), "sleeper", &[]);
        assert!(matches!(refused, Err(ClientError::Untrusted { .. })));
    }
}
