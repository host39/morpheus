//! The WebAssembly boundary. The only imports are Copilot's send, request, now and random.

use std::cell::Cell;

use copilot_plugin::{
    HttpRequest, Plugin, address, fetch, now, plugin, random, read, read_secret, write,
    write_secret,
};
use jiff::Timestamp;
use rsauth::vault::DeviceKey;
use serde_json::Value;
use zeroize::Zeroizing;

use crate::{Device, Error, Result, call};

struct Morpheus;

thread_local! {
    static BUSY: Cell<bool> = const { Cell::new(false) };
}

/// Never race two sign-ins or vault checks. Cancellation drops this guard too.
struct Active;

impl Drop for Active {
    fn drop(&mut self) {
        BUSY.set(false);
    }
}

impl Plugin for Morpheus {
    const TOOLS: &'static str = include_str!(concat!(env!("OUT_DIR"), "/tools.json"));

    async fn call(name: String, arguments: Value) -> std::result::Result<String, String> {
        if BUSY.replace(true) {
            return Err("Another Morpheus call is running. Please retry.".to_owned());
        }
        let _active = Active;
        let address = address()
            .await
            .ok()
            .flatten()
            .ok_or_else(|| Error::Address.to_string())?;
        let time =
            Timestamp::from_millisecond(now() as i64).map_err(|_| Error::Report.to_string())?;
        call(&Self, &address, &name, arguments, time)
            .await
            .map_err(|error| error.to_string())
    }
}

plugin!(Morpheus);

impl Device for Morpheus {
    async fn secret(&self, name: &str) -> Result<Option<String>> {
        read_secret(name).await.map_err(|_| Error::Storage)
    }

    async fn keep(&self, name: &str, value: Option<&str>) -> Result<()> {
        write_secret(name, value).await.map_err(|_| Error::Storage)
    }

    async fn read(&self, place: &str) -> Result<Option<String>> {
        read(place).await.map_err(|_| Error::Storage)
    }

    async fn write(&self, place: &str, value: &str) -> Result<()> {
        write(place, Some(value)).await.map_err(|_| Error::Storage)
    }

    fn device_key(&self) -> DeviceKey {
        DeviceKey::new(&Zeroizing::new(random::<32>()))
    }

    async fn request(
        &self,
        url: &str,
        token: Option<&str>,
        body: Option<&Value>,
    ) -> Result<(u16, Vec<u8>)> {
        let mut headers = vec![("accept", "application/json")];
        let authorization = token.map(|token| Zeroizing::new(format!("Bearer {token}")));
        if let Some(bearer) = &authorization {
            headers.push(("authorization", bearer.as_str()));
        }
        if body.is_some() {
            headers.push(("content-type", "application/json"));
        }
        let body = body.map(Value::to_string);
        let response = fetch(HttpRequest {
            method: if body.is_some() { "POST" } else { "GET" },
            url,
            headers: &headers,
            body: body.as_deref().map(str::as_bytes),
        })
        .await
        .map_err(|_| Error::Network)?;
        Ok((response.status, response.body))
    }
}

/// Randomness for the OPAQUE client in RSAuth.
fn fill(bytes: &mut [u8]) -> std::result::Result<(), getrandom_legacy::Error> {
    for chunk in bytes.chunks_mut(32) {
        chunk.copy_from_slice(&random::<32>()[..chunk.len()]);
    }
    Ok(())
}

getrandom_legacy::register_custom_getrandom!(fill);
