//! Open the account for one call, then fetch just the recordings the shared reports requested.

use std::sync::Arc;

use jiff::Timestamp;
use morpheus_core::{Cursor, DomainResult, RecordSnapshot, ReportService};
use morpheus_presenter::assistant::{self, AlarmsQuery, NightQuery, NightsQuery, SummaryQuery};
use morpheus_records::{Body, Content, Kind};
use rsauth::vault::{Envelope, Keys};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use uuid::Uuid;

use crate::{Data, Device, Error, Result, Server};

// Leave room in Copilot's 256 MiB for the allocator, analysis and the next page.
const MAX_RECORDS: usize = 20_000;
const MAX_RECORDINGS: usize = 512;
const MAX_BYTES: usize = 64 * 1024 * 1024;

pub(crate) enum Query {
    Nights(NightsQuery),
    Night(NightQuery),
    Summary(SummaryQuery),
    Alarms(AlarmsQuery),
}

impl Query {
    pub fn parse(name: &str, arguments: Value) -> Result<Self> {
        // The MCP arguments field is optional. The kit passes null when it is absent.
        let arguments = match arguments {
            Value::Null => Value::Object(Default::default()),
            other => other,
        };
        match name {
            "list_nights" => serde_json::from_value(arguments).map(Self::Nights),
            "get_night" => serde_json::from_value(arguments).map(Self::Night),
            "summarize_days" => serde_json::from_value(arguments).map(Self::Summary),
            "list_alarms" => serde_json::from_value(arguments).map(Self::Alarms),
            _ => return Err(Error::Arguments),
        }
        .map_err(|_| Error::Arguments)
    }

    async fn report(
        &self,
        reports: &ReportService,
        account: Uuid,
        now: Timestamp,
    ) -> Result<String> {
        fn present(answer: DomainResult<impl Serialize>) -> Result<String> {
            let answer = answer.map_err(|_| Error::Report)?;
            serde_json::to_string(&answer).map_err(|_| Error::Report)
        }
        match self {
            Self::Nights(query) => {
                present(assistant::list_nights(reports, account, query, now).await)
            }
            Self::Night(query) => present(assistant::get_night(reports, account, query).await),
            Self::Summary(query) => {
                present(assistant::summarize_days(reports, account, query).await)
            }
            Self::Alarms(query) => present(assistant::list_alarms(reports, account, query).await),
        }
    }

    pub async fn answer(
        self,
        server: &Server<'_, impl Device>,
        account: Uuid,
        token: &str,
        keys: &[Keys],
        now: Timestamp,
    ) -> Result<String> {
        let snapshot = Arc::new(RecordSnapshot::default());
        let mut bytes = MAX_BYTES;
        load(server, token, keys, &snapshot, &mut bytes).await?;
        let reports = ReportService::new(snapshot.clone());
        let first = self.report(&reports, account, now).await?;
        let wanted = snapshot.take_wanted();
        if wanted.is_empty() {
            return Ok(first);
        }
        if wanted.len() > MAX_RECORDINGS {
            return Err(Error::Limit);
        }
        for id in wanted {
            let path = format!("v1/recordings/{id}");
            let recording = match server.read::<Data<Envelope>>(&path, token).await {
                Err(Error::MissingRecording) => None,
                answer => {
                    let body = open(answer?.data, Kind::Recording, id, keys, &mut bytes)?;
                    let Body::Recording(recording) = body else {
                        return Err(Error::Unreadable);
                    };
                    Some(recording)
                }
            };
            snapshot.put_recording(id, recording);
        }
        self.report(&reports, account, now).await
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Page {
    cursor: String,
    more: bool,
    synced_at_ms: Option<i64>,
    records: Vec<Line>,
}

#[derive(Deserialize)]
struct Line {
    kind: Kind,
    id: Uuid,
    revision: i64,
    body: Option<Envelope>,
}

async fn load(
    server: &Server<'_, impl Device>,
    token: &str,
    keys: &[Keys],
    snapshot: &RecordSnapshot,
    bytes: &mut usize,
) -> Result<()> {
    let mut path = "v1/records".to_owned();
    let mut cursor: Option<Cursor> = None;
    let mut remaining = MAX_RECORDS;
    loop {
        let page: Page = server.read(&path, token).await?;
        remaining = remaining
            .checked_sub(page.records.len())
            .ok_or(Error::Limit)?;
        if page.more && page.records.is_empty() {
            return Err(Error::Refused);
        }
        snapshot.start_update(page.synced_at_ms);
        for line in page.records {
            let body = line
                .body
                .map(|body| open(body, line.kind, line.id, keys, bytes))
                .transpose()?;
            snapshot.put(line.kind, line.id, line.revision, body);
        }
        if !page.more {
            return Ok(());
        }
        let next = page.cursor.parse::<Cursor>().map_err(|_| Error::Refused)?;
        if cursor.is_some_and(|last| last.history != next.history || next.revision <= last.revision)
        {
            return Err(Error::Refused);
        }
        cursor = Some(next);
        path = format!("v1/records?cursor={next}");
    }
}

fn open(
    envelope: Envelope,
    kind: Kind,
    id: Uuid,
    keys: &[Keys],
    bytes: &mut usize,
) -> Result<Body> {
    *bytes = bytes
        .checked_sub(envelope.sealed.len())
        .ok_or(Error::Limit)?;
    Content::Sealed(envelope)
        .open(kind, id, keys)
        .map_err(|_| Error::Unreadable)
}
