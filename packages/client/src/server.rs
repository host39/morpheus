use serde::Deserialize;
use serde::de::DeserializeOwned;

use crate::error::ClientError;

/// Sends requests to the server that the user chose.
#[uniffi::export(with_foreign)]
pub trait Server: Send + Sync {
    /// Any status is an answer. Only a request that got none fails.
    fn send(&self, request: Request) -> Result<Answer, Unreachable>;
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Method {
    Get,
    Post,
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
struct Refusal {
    error: String,
    code: String,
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
