use std::collections::HashMap;

use morpheus_domain::{EPOCH_SECONDS, Stage, StagedEpoch};
use serde::Serialize;

const COMPARED: [Stage; 4] = [Stage::Awake, Stage::Light, Stage::Deep, Stage::Rem];

#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct StageAgreement {
    pub stage: Stage,
    pub reference_epochs: u32,
    pub estimated_epochs: u32,
    /// Share of the reference epochs that the estimate found, from 0 to 100.
    pub sensitivity: Option<f64>,
    /// Share of the estimated epochs that the reference confirms, from 0 to 100.
    pub precision: Option<f64>,
}

/// How far an estimate matches a reference. Epochs unknown to either side are left out.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct Agreement {
    /// Number of epochs with a specific stage on both sides.
    pub compared_epochs: u32,
    /// Share of the compared epochs with the same stage, from 0 to 100.
    pub accuracy: Option<f64>,
    /// Cohen's kappa, the agreement beyond chance. 1 is perfect and 0 is chance.
    pub kappa: Option<f64>,
    pub stages: Vec<StageAgreement>,
    pub sleep_wake: SleepWakeAgreement,
}

/// Compares sleep intervals without requiring the reference to say how deep the sleep was.
#[derive(Debug, Clone, PartialEq, Serialize)]
pub struct SleepWakeAgreement {
    /// Time with a sleep or wake label on both sides.
    pub compared_seconds: u32,
    pub reference_sleep_seconds: u32,
    pub estimated_sleep_seconds: u32,
    /// Percentage of reference sleep that was also estimated as sleep.
    pub sleep_sensitivity: Option<f64>,
    /// Percentage of reference wake that was also estimated as wake.
    pub wake_specificity: Option<f64>,
}

pub fn compare_stages(estimate: &[StagedEpoch], reference: &[Stage]) -> Agreement {
    let mut pairs: HashMap<(Stage, Stage), u32> = HashMap::new();
    let mut sleep_wake = SleepWakeCounts::default();
    for (estimated, expected) in estimate.iter().zip(reference) {
        if estimated.stage != Stage::Unknown && *expected != Stage::Unknown {
            sleep_wake.record(estimated.stage.is_asleep(), expected.is_asleep());
        }
        if COMPARED.contains(&estimated.stage) && COMPARED.contains(expected) {
            *pairs.entry((estimated.stage, *expected)).or_default() += 1;
        }
    }
    let count = |matches: &dyn Fn(Stage, Stage) -> bool| -> u32 {
        pairs
            .iter()
            .filter(|((estimated, expected), _)| matches(*estimated, *expected))
            .map(|(_, epochs)| epochs)
            .sum()
    };
    let compared = count(&|_, _| true);
    let matching = count(&|estimated, expected| estimated == expected);
    let stages: Vec<StageAgreement> = COMPARED
        .into_iter()
        .map(|stage| {
            let reference_epochs = count(&|_, expected| expected == stage);
            let estimated_epochs = count(&|estimated, _| estimated == stage);
            let both = count(&|estimated, expected| estimated == stage && expected == stage);
            StageAgreement {
                stage,
                reference_epochs,
                estimated_epochs,
                sensitivity: share(both, reference_epochs),
                precision: share(both, estimated_epochs),
            }
        })
        .collect();

    let total = f64::from(compared);
    let chance: f64 = stages
        .iter()
        .map(|stage| {
            f64::from(stage.reference_epochs) / total * f64::from(stage.estimated_epochs) / total
        })
        .sum();
    Agreement {
        compared_epochs: compared,
        accuracy: share(matching, compared),
        kappa: (compared > 0 && chance < 1.0)
            .then(|| (f64::from(matching) / total - chance) / (1.0 - chance)),
        stages,
        sleep_wake: sleep_wake.agreement(),
    }
}

#[derive(Default)]
struct SleepWakeCounts {
    compared: u32,
    reference_sleep: u32,
    estimated_sleep: u32,
    both_asleep: u32,
    both_awake: u32,
}

impl SleepWakeCounts {
    fn record(&mut self, estimated_asleep: bool, reference_asleep: bool) {
        self.compared += 1;
        self.reference_sleep += u32::from(reference_asleep);
        self.estimated_sleep += u32::from(estimated_asleep);
        self.both_asleep += u32::from(reference_asleep && estimated_asleep);
        self.both_awake += u32::from(!reference_asleep && !estimated_asleep);
    }

    fn agreement(&self) -> SleepWakeAgreement {
        SleepWakeAgreement {
            compared_seconds: self.compared * EPOCH_SECONDS,
            reference_sleep_seconds: self.reference_sleep * EPOCH_SECONDS,
            estimated_sleep_seconds: self.estimated_sleep * EPOCH_SECONDS,
            sleep_sensitivity: share(self.both_asleep, self.reference_sleep),
            wake_specificity: share(self.both_awake, self.compared - self.reference_sleep),
        }
    }
}

fn share(part: u32, whole: u32) -> Option<f64> {
    (whole > 0).then(|| f64::from(part) * 100.0 / f64::from(whole))
}
