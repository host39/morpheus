//! What a phone does with a server: sign in, and exchange records (`docs/sync.md`).
//!
//! The phone brings its storage and its network as [`Phone`] and [`Server`]. Everything that
//! decides something is here, so the same tests cover it against the real server.

mod account;
mod error;
mod exchange;
mod phone;
mod server;
mod state;

pub use account::{Session, SignUps, Welcome, greet, sign_in, sign_out, sign_up};
pub use error::ClientError;
pub use exchange::{Conflict, Status, find_status, resolve, synchronize};
pub use phone::{Held, Phone, PhoneError, Standing};
pub use server::{Answer, Method, Request, Server, Unreachable};

uniffi::setup_scaffolding!();
use uuid::Uuid;
uniffi::use_remote_type!(morpheus_records::Uuid);
