use serde::de::DeserializeOwned;
use serde::{Deserialize, Serialize};

use crate::error::ClientError;

/// The server that the user chose, with what the phone keeps for it.
#[uniffi::export(with_foreign)]
pub trait Server: Send + Sync {
    /// Where [`Server::send`] sends requests to, for example `https://sleep.example.com`. A sign-in
    /// is made for this address, so it never comes from an answer of the server.
    fn address(&self) -> String;

    /// The token that [`Server::save_device`] stored last for this server and username.
    fn load_device(&self, username: String) -> Option<String>;

    /// Keeps the token that names this phone at the next sign-in, also after signing out. Strangers
    /// who guess the password then lock the account for themselves, but not for this phone.
    fn save_device(&self, username: String, token: String);

    /// Any status is an answer. Only a request that got none fails.
    fn send(&self, request: Request) -> Result<Answer, Unreachable>;
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Method {
    Get,
    Post,
    Patch,
}

#[derive(Clone, uniffi::Record)]
pub struct Request {
    pub method: Method,
    /// Follows the address of the server, for example `/api/v1/sync`.
    pub path: String,
    /// For the header `Authorization: Bearer`.
    pub token: Option<String>,
    /// JSON.
    pub body: Vec<u8>,
}

#[derive(Clone, uniffi::Record)]
pub struct Answer {
    pub status: u16,
    pub body: Vec<u8>,
}

#[derive(Debug, Clone, thiserror::Error, uniffi::Error)]
pub enum Unreachable {
    #[error("{reason}")]
    Failed { reason: String },
}

impl From<uniffi::UnexpectedUniFFICallbackError> for Unreachable {
    fn from(error: uniffi::UnexpectedUniFFICallbackError) -> Self {
        Self::Failed {
            reason: error.reason,
        }
    }
}

#[derive(Deserialize)]
pub(crate) struct Data<T> {
    pub data: T,
}

#[derive(Deserialize)]
struct Refusal {
    error: String,
    code: String,
}

/// The server for a device that is signed in.
#[derive(Clone, Copy)]
pub(crate) struct Connection<'a> {
    pub server: &'a dyn Server,
    pub token: &'a str,
}

impl Connection<'_> {
    fn request(self, method: Method, path: &str, body: Vec<u8>) -> Request {
        Request {
            method,
            path: path.to_owned(),
            token: Some(self.token.to_owned()),
            body,
        }
    }

    pub(crate) fn get<T: DeserializeOwned>(self, path: &str) -> Result<T, ClientError> {
        call(self.server, self.request(Method::Get, path, Vec::new()))
    }

    /// Asks something that a success alone answers.
    pub(crate) fn ask(self, path: &str) -> Result<(), ClientError> {
        send(self.server, self.request(Method::Get, path, Vec::new())).map(drop)
    }

    /// Gives the body of the answer, which is empty for some.
    pub(crate) fn write(
        self,
        method: Method,
        path: &str,
        body: &impl Serialize,
    ) -> Result<Vec<u8>, ClientError> {
        let body = serde_json::to_vec(body).map_err(|_| ClientError::NotUnderstood)?;
        send(self.server, self.request(method, path, body))
    }
}

pub(crate) fn call<T: DeserializeOwned>(
    server: &dyn Server,
    request: Request,
) -> Result<T, ClientError> {
    let answer = send(server, request)?;
    serde_json::from_slice(&answer).map_err(|_| ClientError::NotUnderstood)
}

/// Gives the body of a success.
pub(crate) fn send(server: &dyn Server, request: Request) -> Result<Vec<u8>, ClientError> {
    let signed_in = request.token.is_some();
    let Answer { status, body } = server.send(request)?;
    match status {
        200..=299 => Ok(body),
        401 if signed_in => Err(ClientError::SignedOut),
        // A proxy answers like this while the server behind it restarts.
        502..=504 => Err(ClientError::Unreachable {
            reason: format!("status {status}"),
        }),
        _ => Err(serde_json::from_slice(&body).map_or(
            ClientError::NotUnderstood,
            |Refusal { error, code }| ClientError::Refused {
                code,
                reason: error,
            },
        )),
    }
}
