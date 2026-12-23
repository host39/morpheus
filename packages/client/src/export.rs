use morpheus_records::{Body, ExportLine};
use uuid::Uuid;

use crate::error::ClientError;
use crate::phone::{Phone, PhoneError};

/// The file that the user chose for an export.
#[uniffi::export(with_foreign)]
pub trait ExportFile: Send + Sync {
    /// Adds one line, without its end.
    fn write_line(&self, line: String) -> Result<(), PhoneError>;
}

/// Writes everything on the phone as the lines that `GET /api/v1/export` has. They are readable
/// text, also when the account is encrypted.
#[uniffi::export]
pub fn export_records(phone: &dyn Phone, file: &dyn ExportFile) -> Result<(), ClientError> {
    for held in phone.list()? {
        write(file, held.id, &held.body)?;
    }
    // One at a time, because the readings of all nights may not fit into the memory.
    for id in phone.list_recordings()? {
        if let Some(recording) = phone.read_recording(id)? {
            write(file, id, &Body::Recording(recording))?;
        }
    }
    Ok(())
}

fn write(file: &dyn ExportFile, id: Uuid, body: &Body) -> Result<(), ClientError> {
    let kind = body.kind();
    let line = serde_json::to_string(&ExportLine { kind, id, body }).map_err(|error| {
        ClientError::Phone {
            reason: error.to_string(),
        }
    })?;
    Ok(file.write_line(line)?)
}
