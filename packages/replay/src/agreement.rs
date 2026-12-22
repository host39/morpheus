use std::collections::HashMap;

use morpheus_domain::{Stage, StagedEpoch};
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
    pub compared_epochs: u32,
    /// Share of the compared epochs with the same stage, from 0 to 100.
    pub accuracy: Option<f64>,
    /// Cohen's kappa, the agreement beyond chance. 1 is perfect and 0 is chance.
    pub kappa: Option<f64>,
    pub stages: Vec<StageAgreement>,
}

pub fn compare_stages(estimate: &[StagedEpoch], reference: &[Stage]) -> Agreement {
    let mut pairs: HashMap<(Stage, Stage), u32> = HashMap::new();
    for (estimated, expected) in estimate.iter().zip(reference) {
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
    }
}

fn share(part: u32, whole: u32) -> Option<f64> {
    (whole > 0).then(|| f64::from(part) * 100.0 / f64::from(whole))
}
