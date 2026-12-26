//! What a phone does with a server: sign in, exchange records (`docs/sync.md`), and encrypt them.
//!
//! The phone brings its storage and its network as [`Phone`] and [`Server`]. Everything that
//! decides something is here, so the same tests cover it against the real server.

mod account;
mod encryption;
mod error;
mod exchange;
mod export;
mod phone;
mod server;
mod state;

pub use account::{Session, SignUps, Welcome, greet, sign_in, sign_out, sign_up};
pub use encryption::{
    Encryption, NewWays, Secret, Way, WayKind, add_way, allow_server, create_recovery_key,
    list_ways, lock, only_my_devices, remember_moved_vault, remove_way, repair_server_copy,
    replace_key, unlock, unlock_with_session,
};
pub use error::ClientError;
pub use exchange::{Conflict, Status, find_status, resolve, synchronize};
pub use export::{ExportFile, export_records};
pub use phone::{Held, Phone, PhoneError, Standing};
pub use server::{Answer, Method, Request, Server, Unreachable};

uniffi::setup_scaffolding!();
use uuid::Uuid;
uniffi::use_remote_type!(morpheus_records::Uuid);
