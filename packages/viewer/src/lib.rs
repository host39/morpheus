//! The web viewer of an encrypted account (`docs/adr/003-web-viewer.md`), as WebAssembly. The
//! server only has records that it cannot read, so this opens them and calculates the same
//! answers in the browser. It does no IO: the page fetches, and everything stays in its memory.
//!
//! Answers and requests cross as the JSON text of the API. A failure is thrown as an `Error` whose
//! `name` is the code that the API uses.

mod error;
mod viewer;

use rsauth::vault::{Keys, RetiredKey};
use serde::Deserialize;
use uuid::Uuid;
use wasm_bindgen::JsValue;
use wasm_bindgen::prelude::wasm_bindgen;

use crate::error::ViewerError;
use crate::viewer::Account;

fn throw(error: ViewerError) -> JsValue {
    let thrown = js_sys::Error::new(&error.to_string());
    thrown.set_name(error.code());
    thrown.into()
}

fn read<'a, T: Deserialize<'a>>(json: &'a str) -> Result<T, JsValue> {
    serde_json::from_str(json).map_err(|error| throw(error.into()))
}

/// An unlocked account. It lives as long as the page shows it.
#[wasm_bindgen]
pub struct Viewer(Account);

#[wasm_bindgen]
impl Viewer {
    /// Opens a report reader with keys the browser obtained and checked with RSAuth.
    #[wasm_bindgen(js_name = fromKey)]
    pub fn from_key(key: &str, retired: &str) -> Result<Viewer, JsValue> {
        let keys = Keys::import(key).map_err(|error| throw(error.into()))?;
        let retired: Vec<RetiredKey> = read(retired)?;
        Ok(Self(Account::new(keys, &retired)))
    }

    /// Records that do not open here.
    #[wasm_bindgen(js_name = countUnreadable)]
    pub fn count_unreadable(&self) -> usize {
        self.0.count_unreadable()
    }

    /// Before the records of the account are read from the start.
    pub fn clear(&mut self) {
        self.0.clear();
    }

    /// Takes one page of `/v1/records`.
    #[wasm_bindgen(js_name = addPage)]
    pub fn add_page(&mut self, page: &str) -> Result<(), JsValue> {
        self.0.add_page(page).map_err(throw)
    }

    /// Takes the answer of `/v1/recordings/{id}`, or none if the server has no such recording.
    #[wasm_bindgen(js_name = addRecording)]
    pub fn add_recording(&mut self, night_id: &str, answer: Option<String>) -> Result<(), JsValue> {
        let night_id = Uuid::try_parse(night_id).map_err(|_| throw(ViewerError::MissingWay))?;
        self.0
            .add_recording(night_id, answer.as_deref())
            .map_err(throw)
    }

    /// One line of an export with its record in plain text.
    #[wasm_bindgen(js_name = openLine)]
    pub fn open_line(&self, line: &str) -> Result<String, JsValue> {
        self.0.open_line(line).map_err(throw)
    }

    /// Like every report, `{ "ready": … }` with the answer of the API, or `{ "missing": […] }` with
    /// the nights whose recordings are needed first.
    #[wasm_bindgen(js_name = describeAccount)]
    pub fn describe_account(&self) -> Result<String, JsValue> {
        self.0.describe_account().map_err(throw)
    }

    #[wasm_bindgen(js_name = listNights)]
    pub fn list_nights(&self, from: &str, to: &str) -> Result<String, JsValue> {
        self.0.list_nights(from, to).map_err(throw)
    }

    #[wasm_bindgen(js_name = searchNights)]
    pub fn search_nights(&self, text: &str, tag: Option<String>) -> Result<String, JsValue> {
        self.0.search_nights(text, tag.as_deref()).map_err(throw)
    }

    #[wasm_bindgen(js_name = describeNight)]
    pub fn describe_night(&self, id: &str) -> Result<String, JsValue> {
        self.0.describe_night(id).map_err(throw)
    }

    #[wasm_bindgen(js_name = compareDays)]
    pub fn compare_days(
        &self,
        from: &str,
        to: &str,
        tag: Option<String>,
    ) -> Result<String, JsValue> {
        self.0.compare_days(from, to, tag.as_deref()).map_err(throw)
    }
}
