use std::collections::BTreeSet;
use std::sync::Arc;

use futures_util::FutureExt;
use jiff::civil::Date;
use morpheus_contracts::DetailsResponse;
use morpheus_core::{DomainError, DomainResult, RecordSnapshot, ReportService};
use morpheus_presenter::{to_account, to_details, to_list, to_trends};
use morpheus_records::{Body, Content, Kind, OpenError, Tag, keys_with_retired};
use rsauth::vault::{Keys, RetiredKey, VaultError};
use serde::{Deserialize, Serialize};
use serde_json::value::RawValue;
use uuid::Uuid;

use crate::error::ViewerError;

/// Reports look at one account only, and here there is just the one that was unlocked.
const USER: Uuid = Uuid::nil();

/// One page of `GET /api/v1/records`.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Page {
    records: Vec<Line>,
    synced_at_ms: Option<i64>,
}

/// A record in a page, or a line of an export, which has no revision.
#[derive(Deserialize)]
struct Line {
    kind: Kind,
    id: Uuid,
    #[serde(default)]
    revision: i64,
    body: Option<Box<RawValue>>,
}

#[derive(Serialize)]
struct ExportLine<T> {
    kind: Kind,
    id: Uuid,
    body: Option<T>,
}

/// What a report is, or what has to be fetched before it can be calculated.
#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) enum Answer<T> {
    Ready(T),
    /// Nights whose recordings the report needs.
    Missing(Vec<Uuid>),
}

/// An unlocked account: its keys, its opened records, and the reports about them.
pub(crate) struct Account {
    /// The current key first, then those that it replaced.
    keys: Vec<Keys>,
    store: Arc<RecordSnapshot>,
    reports: ReportService,
    unreadable: BTreeSet<(Kind, Uuid)>,
}

impl Account {
    pub fn new(keys: Keys, retired: &[RetiredKey]) -> Self {
        let store = Arc::new(RecordSnapshot::default());
        Self {
            keys: keys_with_retired(keys, retired),
            reports: ReportService::new(Arc::clone(&store) as _),
            store,
            unreadable: BTreeSet::new(),
        }
    }

    /// Records that do not open here: damaged, or written by a newer app.
    pub fn count_unreadable(&self) -> usize {
        self.unreadable.len()
    }

    /// Forgets the records, but not the keys.
    pub fn clear(&mut self) {
        self.store.clear();
        self.unreadable.clear();
    }

    /// Opens one page of `GET /api/v1/records`.
    pub fn add_page(&mut self, page: &str) -> Result<(), ViewerError> {
        let page: Page = serde_json::from_str(page)?;
        self.store.start_update(page.synced_at_ms);
        for line in page.records {
            match self.open(&line) {
                Ok(body) => {
                    self.unreadable.remove(&(line.kind, line.id));
                    self.store.put(line.kind, line.id, line.revision, body);
                }
                Err(_) => {
                    self.store.put(line.kind, line.id, line.revision, None);
                    self.unreadable.insert((line.kind, line.id));
                }
            }
        }
        Ok(())
    }

    /// Opens the answer of `GET /api/v1/recordings/{id}`, or notes that there is none.
    pub fn add_recording(
        &mut self,
        night_id: Uuid,
        answer: Option<&str>,
    ) -> Result<(), ViewerError> {
        let recording = match answer {
            None => None,
            Some(answer) => {
                #[derive(Deserialize)]
                struct Found {
                    data: Box<RawValue>,
                }
                let found: Found = serde_json::from_str(answer)?;
                match self.open_body(Kind::Recording, night_id, &found.data) {
                    Ok(Body::Recording(recording)) => Some(recording),
                    _ => {
                        self.unreadable.insert((Kind::Recording, night_id));
                        None
                    }
                }
            }
        };
        self.store.put_recording(night_id, recording);
        Ok(())
    }

    /// One line of an export. An envelope this device cannot read stays sealed.
    pub fn open_line(&self, line: &str) -> Result<String, ViewerError> {
        let line: Line = serde_json::from_str(line)?;
        let content = line
            .body
            .as_deref()
            .map(|body| read_sealed(line.kind, body))
            .transpose()?;
        let body = content
            .clone()
            .map(|body| body.open(line.kind, line.id, &self.keys))
            .transpose();
        Ok(match body {
            Ok(body) => serde_json::to_string(&ExportLine {
                kind: line.kind,
                id: line.id,
                body,
            })?,
            Err(_) => serde_json::to_string(&ExportLine {
                kind: line.kind,
                id: line.id,
                body: content,
            })?,
        })
    }

    fn open(&self, line: &Line) -> Result<Option<Body>, ViewerError> {
        line.body
            .as_ref()
            .map(|body| self.open_body(line.kind, line.id, body))
            .transpose()
    }

    fn open_body(&self, kind: Kind, id: Uuid, body: &RawValue) -> Result<Body, ViewerError> {
        Ok(read_sealed(kind, body)?.open(kind, id, &self.keys)?)
    }

    pub fn describe_account(&self) -> Result<String, ViewerError> {
        self.answer(self.reports.describe_account(USER), |account| {
            DetailsResponse {
                data: to_account(account),
            }
        })
    }

    pub fn list_nights(&self, from: &str, to: &str) -> Result<String, ViewerError> {
        let (from, to) = (read_day(from)?, read_day(to)?);
        self.answer(self.reports.list_nights(USER, from, to), to_list)
    }

    pub fn search_nights(&self, text: &str, tag: Option<&str>) -> Result<String, ViewerError> {
        let tag = read_tag(tag)?;
        self.answer(self.reports.search_nights(USER, text, tag), to_list)
    }

    pub fn describe_night(&self, id: &str) -> Result<String, ViewerError> {
        let night_id =
            Uuid::try_parse(id).map_err(|_| DomainError::not_found("Night", id.to_owned()))?;
        self.answer(self.reports.describe_night(USER, night_id), |night| {
            DetailsResponse {
                data: to_details(night),
            }
        })
    }

    pub fn compare_days(
        &self,
        from: &str,
        to: &str,
        tag: Option<&str>,
    ) -> Result<String, ViewerError> {
        let (from, to, tag) = (read_day(from)?, read_day(to)?, read_tag(tag)?);
        self.answer(self.reports.compare_days(USER, from, to, tag), |trends| {
            DetailsResponse {
                data: to_trends(trends),
            }
        })
    }

    fn answer<Report, Response: Serialize>(
        &self,
        report: impl Future<Output = DomainResult<Report>>,
        present: impl FnOnce(Report) -> Response,
    ) -> Result<String, ViewerError> {
        // The store has every answer at once, so no report ever waits.
        let report = report
            .now_or_never()
            .ok_or_else(|| DomainError::new("The report did not finish.", "REPORT_FAILED"))?;
        let missing = self.store.take_wanted();
        let answer = match missing.is_empty() {
            true => Answer::Ready(present(report?)),
            false => Answer::Missing(missing),
        };
        Ok(serde_json::to_string(&answer)?)
    }
}

fn read_sealed(kind: Kind, body: &RawValue) -> Result<Content, ViewerError> {
    let content = Content::read(kind, body.get())?;
    if content.kid().is_none() {
        return Err(OpenError::Vault(VaultError::Damaged).into());
    }
    Ok(content)
}

fn read_day(text: &str) -> DomainResult<Date> {
    text.parse()
        .map_err(|_| DomainError::validation("This is not a day."))
}

fn read_tag(tag: Option<&str>) -> DomainResult<Option<Tag>> {
    tag.map(|tag| serde_json::from_value(tag.into()))
        .transpose()
        .map_err(|_| DomainError::validation("This is not a tag."))
}
