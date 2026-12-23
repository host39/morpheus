use std::collections::BTreeSet;

use serde::{Deserialize, Serialize};

use crate::limits::{Invalid, check_order, require};

/// Preferences that move with the user to another phone. An account has one of these.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct Settings {
    /// Sleep that the user aims for.
    pub goal_minutes: u16,
    /// Graphs of the night view in the order they are shown.
    pub graphs: Vec<Graph>,
    pub hidden_graphs: Vec<Graph>,
    pub lullaby: Lullaby,
    /// Looks at phone use for nights that were not tracked.
    pub suggests_nights: bool,
    /// Listens for snoring while a night is tracked.
    pub listens: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
pub enum Graph {
    Hypnogram,
    Phases,
    Actigraph,
    HeartRate,
    Light,
    Noise,
}

/// What plays at bedtime. A file that the user picked instead stays on that phone.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct Lullaby {
    pub sound: LullabySound,
    pub volume_percent: u8,
    pub minutes: u16,
    pub fade_minutes: u16,
    /// Fades out early once tracking finds that the user sleeps.
    pub stops_on_sleep: bool,
    pub plays_tonight: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Enum))]
pub enum LullabySound {
    RainOnLeaves,
    NightSea,
    Crickets,
    DistantThunder,
    BrownNoise,
}

impl Settings {
    pub(crate) fn check(&self) -> Result<(), Invalid> {
        require(
            (1..=24 * 60).contains(&self.goal_minutes),
            "goalMinutes",
            "is not within a day",
        )?;
        let different: BTreeSet<_> = self.graphs.iter().collect();
        require(
            different.len() == self.graphs.len(),
            "graphs",
            "has a graph twice",
        )?;
        check_order(&self.hidden_graphs, "hiddenGraphs")?;
        require(
            self.lullaby.volume_percent <= 100,
            "lullaby.volumePercent",
            "is over 100",
        )
    }
}
