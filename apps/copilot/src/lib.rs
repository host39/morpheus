//! Copilot runs this read-only client on the device that displays the chat.

mod account;
#[cfg(target_arch = "wasm32")]
mod plugin;
mod reports;

use http::Uri;
use jiff::Timestamp;
use rsauth::vault::DeviceKey;
use serde::Deserialize;
use serde::de::DeserializeOwned;
use serde_json::Value;
use zeroize::Zeroizing;

use crate::reports::Query;

type Result<T> = std::result::Result<T, Error>;

/// The only errors a model can see. Never forward a server, storage or parser message.
#[derive(Debug, PartialEq, thiserror::Error)]
pub enum Error {
    #[error(
        "Check the tool name, dates and arguments. Only the listed read-only tools are available."
    )]
    Arguments,
    #[error("Set the Morpheus server's HTTPS address in Copilot's plugin settings.")]
    Address,
    #[error("Morpheus could not reach its server. Check the address and connection.")]
    Network,
    #[error("Check this device's storage for the Morpheus plugin.")]
    Storage,
    #[error(
        "Enter the Morpheus username and password in Copilot's plugin settings, never in chat."
    )]
    SignedOut,
    #[error("This plugin needs a password sign-in without a second factor.")]
    SecondFactor,
    #[error(
        "Enter a vault passphrase or recovery key in Copilot's plugin settings, never in chat."
    )]
    Locked,
    #[error("Check the vault in Morpheus. This device could not verify it.")]
    Untrusted,
    #[error("Open the account in Morpheus first. The server returned no vault.")]
    MissingVault,
    #[error(
        "The account started over. Check it in Morpheus before forgetting the plugin on this device."
    )]
    StartedOver,
    #[error("The Morpheus server refused the request or returned an invalid answer.")]
    Refused,
    #[error("This report exceeds the plugin's limits. Try a shorter range.")]
    Limit,
    #[error("Morpheus could not open all the records needed for this report.")]
    Unreadable,
    #[error("The recording has not been synced yet.")]
    MissingRecording,
    #[error("Check the date range or night ID. Morpheus could not calculate this report.")]
    Report,
}

/// The plugin host. Only the vault memory may use ordinary storage.
pub trait Device {
    fn secret(&self, name: &str) -> impl Future<Output = Result<Option<String>>>;
    fn keep(&self, name: &str, value: Option<&str>) -> impl Future<Output = Result<()>>;
    fn read(&self, place: &str) -> impl Future<Output = Result<Option<String>>>;
    fn write(&self, place: &str, value: &str) -> impl Future<Output = Result<()>>;
    fn device_key(&self) -> DeviceKey;
    /// A GET, or a POST when there is a JSON body. No cookies or redirects.
    fn request(
        &self,
        url: &str,
        token: Option<&str>,
        body: Option<&Value>,
    ) -> impl Future<Output = Result<(u16, Vec<u8>)>>;
}

/// One call. No data or records from an earlier call are available.
pub async fn call(
    device: &impl Device,
    address: &str,
    name: &str,
    arguments: Value,
    now: Timestamp,
) -> Result<String> {
    let query = Query::parse(name, arguments)?;
    let server = Server::new(device, address)?;
    let answer = account::run(&server, query, now).await;
    if matches!(answer, Err(Error::SignedOut | Error::StartedOver)) {
        device.keep("session", None).await?;
    }
    answer
}

struct Server<'a, D> {
    device: &'a D,
    origin: String,
}

#[derive(Deserialize)]
struct Data<T> {
    data: T,
}

impl<'a, D: Device> Server<'a, D> {
    fn new(device: &'a D, address: &str) -> Result<Self> {
        let address = address.trim_end_matches('/');
        let uri = address.parse::<Uri>().map_err(|_| Error::Address)?;
        let host = uri.host().ok_or(Error::Address)?.to_lowercase();
        let scheme = match uri.scheme_str() {
            Some("https") => "https",
            Some("http") if matches!(host.as_str(), "localhost" | "127.0.0.1" | "[::1]") => "http",
            _ => return Err(Error::Address),
        };
        let mut origin = format!("{scheme}://{host}");
        let mut canonical = origin.clone();
        if let Some(port) = uri.port_u16() {
            canonical.push_str(&format!(":{port}"));
            if !matches!((scheme, port), ("http", 80) | ("https", 443)) {
                origin = canonical.clone();
            }
        }
        if !canonical.eq_ignore_ascii_case(address) {
            return Err(Error::Address);
        }
        Ok(Self { device, origin })
    }

    async fn read<T: DeserializeOwned>(&self, path: &str, token: &str) -> Result<T> {
        self.send(path, Some(token), None).await
    }

    async fn send<T: DeserializeOwned>(
        &self,
        path: &str,
        token: Option<&str>,
        body: Option<&Value>,
    ) -> Result<T> {
        let url = format!("{}/api/{path}", self.origin);
        let (status, bytes) = self.device.request(&url, token, body).await?;
        let bytes = Zeroizing::new(bytes);
        match status {
            200 => serde_json::from_slice(&bytes).map_err(|_| Error::Refused),
            202 if token.is_none() => Err(Error::SecondFactor),
            401 => Err(Error::SignedOut),
            404 if path == "auth/vault" => Err(Error::MissingVault),
            404 if path.starts_with("v1/recordings/") => Err(Error::MissingRecording),
            _ => Err(Error::Refused),
        }
    }
}

#[cfg(test)]
mod tests;
