use std::fs::File;
use std::io::{self, Read};

use rsauth::{base64url, opaque};

/// Fresh values for the secrets that a server needs once, as lines for its environment file.
pub fn create_secrets() -> io::Result<String> {
    let mut key = [0; 32];
    File::open("/dev/urandom")?.read_exact(&mut key)?;
    Ok(format!(
        "AUTH_OPAQUE_SETUP={}\nAUTH_ENCRYPTION_KEY={}\n",
        opaque::generate_setup(),
        base64url::encode(&key)
    ))
}
