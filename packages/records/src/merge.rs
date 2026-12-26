use uuid::Uuid;

use crate::{
    record::{Kind, Record},
    sealed::Content,
};

/// What a device did to one record since it last saw the server.
#[derive(Debug, Clone, PartialEq)]
pub struct Change {
    pub kind: Kind,
    pub id: Uuid,
    /// The revision that the device changed, or `None` when it never saw one.
    pub base: Option<i64>,
    /// `None` deletes the record.
    pub body: Option<Content>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Decision {
    Store,
    /// The server already holds exactly this, for example from an upload whose answer got lost.
    Keep,
    /// Another device changed the record first. The device has to look at both.
    Conflict,
}

/// Decides about a change by what the server holds now.
pub fn decide(change: &Change, current: Option<&Record>) -> Decision {
    let Some(current) = current else {
        return Decision::Store;
    };
    if current.body == change.body {
        return Decision::Keep;
    }
    // Encrypting readings again also replaces them. Whether they stayed the same is up to the
    // device, because a server cannot see it.
    let replaces_readings = change.kind == Kind::Recording
        && current
            .body
            .as_ref()
            .zip(change.body.as_ref())
            .is_some_and(|(current, replacement)| current.kid() == replacement.kid());
    if replaces_readings || change.base != Some(current.revision) {
        return Decision::Conflict;
    }
    Decision::Store
}
