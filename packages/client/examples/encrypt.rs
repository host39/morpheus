//! Changes the encryption of an account as the settings of the app do, for the tests of the web
//! viewer and for a look at it during development:
//!
//! `cargo run -p morpheus-client --example encrypt -- on localhost:3000 demo PASSWORD PASSPHRASE`
//!
//! The first argument is `on`, `replace` for another key, or `off`. The password and the passphrase
//! both unlock. Prints the recovery key of a new key.

use std::collections::BTreeMap;
use std::error::Error;
use std::io::{Read, Write, stdout};
use std::net::TcpStream;
use std::sync::{Mutex, MutexGuard, PoisonError};

use morpheus_client::{
    Answer, Held, Method, NewWays, Phone, PhoneError, Request, Secret, Server, Standing,
    Unreachable, create_recovery_key, replace_key, sign_in, sign_out, turn_off_encryption,
    turn_on_encryption, unlock,
};
use morpheus_records::{Body, Kind, VersionedRecording};
use uuid::Uuid;

fn main() -> Result<(), Box<dyn Error>> {
    let arguments: Vec<String> = std::env::args().skip(1).collect();
    let [action, address, username, password, passphrase] = arguments.as_slice() else {
        return Err("Arguments: on|replace|off ADDRESS USERNAME PASSWORD PASSPHRASE".into());
    };
    let phone = EmptyPhone::default();
    let server = LocalServer {
        address: address.clone(),
    };
    let ways = NewWays {
        recovery_key: create_recovery_key(),
        passphrase: Some(passphrase.clone()),
        with_password: true,
    };
    let token = sign_in(&server, username, password)?.token;
    if action != "on" {
        let secret = Secret::Passphrase {
            passphrase: passphrase.clone(),
        };
        unlock(&phone, &server, &token, &secret)?;
    }
    match action.as_str() {
        "on" => turn_on_encryption(&phone, &server, &token, username, password, &ways)?,
        "replace" => replace_key(&phone, &server, &token, username, password, &ways)?,
        "off" => turn_off_encryption(&phone, &server, &token)?,
        _ => return Err("The first argument is on, replace or off.".into()),
    };
    sign_out(&server, token)?;
    if action != "off" {
        writeln!(stdout(), "{}", ways.recovery_key)?;
    }
    Ok(())
}

/// A server without TLS on this computer.
struct LocalServer {
    address: String,
}

impl Server for LocalServer {
    fn address(&self) -> String {
        format!("http://{}", self.address)
    }

    fn load_device(&self, _: String) -> Option<String> {
        None
    }

    fn save_device(&self, _: String, _: String) {}

    fn send(&self, request: Request) -> Result<Answer, Unreachable> {
        self.exchange(&request)
            .map_err(|error| Unreachable::Failed {
                reason: error.to_string(),
            })
    }
}

impl LocalServer {
    /// One request per connection. HTTP/1.0 keeps the answer free of chunks.
    fn exchange(&self, request: &Request) -> Result<Answer, Box<dyn Error>> {
        let method = match request.method {
            Method::Get => "GET",
            Method::Post => "POST",
            Method::Patch => "PATCH",
        };
        let mut head = format!(
            "{method} {} HTTP/1.0\r\nHost: {}\r\nContent-Type: application/json\r\nContent-Length: {}\r\n",
            request.path,
            self.address,
            request.body.len(),
        );
        if let Some(token) = &request.token {
            head += &format!("Authorization: Bearer {token}\r\n");
        }
        head += "\r\n";
        let mut stream = TcpStream::connect(&self.address)?;
        stream.write_all(head.as_bytes())?;
        stream.write_all(&request.body)?;
        let mut answer = Vec::new();
        stream.read_to_end(&mut answer)?;
        let end = answer
            .windows(4)
            .position(|bytes| bytes == b"\r\n\r\n")
            .ok_or("The answer is not HTTP.")?;
        let status = std::str::from_utf8(&answer[..end])?
            .split(' ')
            .nth(1)
            .ok_or("The answer has no status.")?
            .parse()?;
        Ok(Answer {
            status,
            body: answer.split_off(end + 4),
        })
    }
}

/// A new phone, which keeps everything in memory.
#[derive(Default)]
struct EmptyPhone(Mutex<Storage>);

#[derive(Default)]
struct Storage {
    records: BTreeMap<(Kind, Uuid), Body>,
    state: Option<String>,
    key: Option<String>,
}

impl EmptyPhone {
    fn lock(&self) -> MutexGuard<'_, Storage> {
        self.0.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

impl Phone for EmptyPhone {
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
        let records = storage.records.iter();
        Ok(records
            .filter(|((kind, _), _)| *kind != Kind::Recording)
            .map(|((_, id), body)| Held {
                id: *id,
                body: body.clone(),
                standing: Standing::Normal,
            })
            .collect())
    }

    fn list_recordings(&self) -> Result<Vec<Uuid>, PhoneError> {
        let storage = self.lock();
        let records = storage.records.keys();
        Ok(records
            .filter(|(kind, _)| *kind == Kind::Recording)
            .map(|(_, id)| *id)
            .collect())
    }

    fn read_recording(&self, night_id: Uuid) -> Result<Option<VersionedRecording>, PhoneError> {
        Ok(
            match self.lock().records.get(&(Kind::Recording, night_id)) {
                Some(Body::Recording(recording)) => Some(recording.clone()),
                _ => None,
            },
        )
    }

    fn replace(
        &self,
        kind: Kind,
        id: Uuid,
        old: Option<Body>,
        new: Option<Body>,
    ) -> Result<bool, PhoneError> {
        let records = &mut self.lock().records;
        if records.get(&(kind, id)) != old.as_ref() {
            return Ok(false);
        }
        match new {
            Some(body) => records.insert((kind, id), body),
            None => records.remove(&(kind, id)),
        };
        Ok(true)
    }
}
