//! The web viewer of an encrypted account (`docs/adr/003-web-viewer.md`), as WebAssembly. The
//! server only has records that it cannot read, so this opens them and calculates the same
//! answers in the browser. It does no IO: the page fetches, and everything stays in its memory.
//!
//! Answers and requests cross as the JSON text of the API. A failure is thrown as an `Error` whose
//! `name` is the code that the API uses.

mod error;
mod store;
mod unlocking;
mod viewer;

use rsauth::vault::{Header, RetiredKey, SlotKind};
use serde::Deserialize;
use uuid::Uuid;
use wasm_bindgen::JsValue;
use wasm_bindgen::prelude::wasm_bindgen;

use crate::error::ViewerError;
use crate::unlocking::NewKey;
use crate::viewer::Account;

fn throw(error: ViewerError) -> JsValue {
    let thrown = js_sys::Error::new(&error.to_string());
    thrown.set_name(error.code());
    thrown.into()
}

fn read<'a, T: Deserialize<'a>>(json: &'a str) -> Result<T, JsValue> {
    serde_json::from_str(json).map_err(|error| throw(error.into()))
}

/// What the browser asks the security keys of the account for. `site` is the domain of the page.
#[wasm_bindgen(js_name = askForSecurityKey)]
pub fn ask_for_security_key(header: &str, site: &str) -> Result<String, JsValue> {
    unlocking::ask_for_key(&read(header)?, site).map_err(throw)
}

/// An unlocked account. It lives as long as the page shows it.
#[wasm_bindgen]
pub struct Viewer(Account);

#[wasm_bindgen]
impl Viewer {
    /// `header` is the vault, `retired` lists the keys before the current one, and `kind` says what
    /// `secret` is: `password` with the OPAQUE export key of a sign-in, `passphrase`,
    /// `recovery_key`, or `security_key` with the JSON of its answer.
    pub fn unlock(
        header: &str,
        retired: &str,
        kind: &str,
        secret: &str,
    ) -> Result<Viewer, JsValue> {
        let header: Header = read(header)?;
        let retired: Vec<RetiredKey> = read(retired)?;
        let kind: SlotKind =
            serde_json::from_value(kind.into()).map_err(|_| throw(ViewerError::MissingWay))?;
        let keys = unlocking::open(&header, kind, secret).map_err(throw)?;
        Ok(Self(Account::new(keys, &retired)))
    }

    /// Whether this still is the key of the account.
    #[wasm_bindgen(js_name = isCurrent)]
    pub fn is_current(&self, header: &str) -> Result<bool, JsValue> {
        Ok(self.0.is_current(&read(header)?))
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

    /// The body of `PATCH /auth/vault` that makes a security key a way to unlock.
    #[wasm_bindgen(js_name = addSecurityKey)]
    pub fn add_security_key(
        &self,
        header: &str,
        key: &SecurityKey,
        label: &str,
    ) -> Result<String, JsValue> {
        unlocking::add_key(self.0.keys(), &read(header)?, &key.0, label).map_err(throw)
    }

    /// The body of `PATCH /auth/vault` that removes a security key.
    #[wasm_bindgen(js_name = removeSecurityKey)]
    pub fn remove_security_key(&self, header: &str, id: &str) -> Result<String, JsValue> {
        unlocking::remove_key(self.0.keys(), &read(header)?, id).map_err(throw)
    }
}

/// A security key on its way to become a way to unlock.
#[wasm_bindgen]
pub struct SecurityKey(NewKey);

#[wasm_bindgen]
impl SecurityKey {
    #[wasm_bindgen(constructor)]
    pub fn new(site: &str) -> Self {
        Self(NewKey::new(site))
    }

    /// What the browser creates a credential with.
    #[wasm_bindgen(js_name = askToCreate)]
    pub fn ask_to_create(
        &self,
        header: &str,
        user_id: &str,
        username: &str,
    ) -> Result<String, JsValue> {
        self.0
            .ask_to_create(&read(header)?, user_id, username)
            .map_err(throw)
    }

    /// Takes the created credential. Returns what the key has to be asked next, if anything.
    #[wasm_bindgen(js_name = readCreated)]
    pub fn read_created(&mut self, credential: &str) -> Result<Option<String>, JsValue> {
        self.0.read_created(credential).map_err(throw)
    }

    #[wasm_bindgen(js_name = readAnswer)]
    pub fn read_answer(&mut self, credential: &str) -> Result<(), JsValue> {
        self.0.read_answer(credential).map_err(throw)
    }
}
