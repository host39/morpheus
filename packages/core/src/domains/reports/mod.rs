//! What the web app and assistants show of an account. Everything is calculated on each request
//! from the records and never stored, so it follows the latest rules and corrections.

mod entities;
mod service;

pub use crate::domains::reports::entities::{
    Account, AlarmHistory, MeasuredNight, NightDetail, NightOverview, NightPage, Trends,
};
pub use crate::domains::reports::service::{
    DEFAULT_GOAL_MINUTES, MAX_ALARM_DAYS, MAX_FOUND, MAX_LISTED_DAYS, MAX_TREND_DAYS,
    ReportService, find_zone,
};
