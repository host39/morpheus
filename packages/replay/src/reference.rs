use std::io::BufRead;

use morpheus_domain::{EPOCH_SECONDS, Stage};

use crate::sensor_file::ReplayError;

/// Reads a reference hypnogram as one stage per epoch.
///
/// Each line is `start_seconds,end_seconds,stage`, counted from the start of the recording. Time
/// that no line covers is unknown and left out of the comparison.
pub fn read_reference(file: impl BufRead) -> Result<Vec<Stage>, ReplayError> {
    let mut stages = Vec::new();
    for (index, line) in file.lines().enumerate() {
        let line = line?;
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        let (start, end, stage) = parse_line(&line).ok_or_else(|| ReplayError::Line {
            line: index + 1,
            text: line.clone(),
        })?;
        if stages.len() < end {
            stages.resize(end, Stage::Unknown);
        }
        stages[start..end].fill(stage);
    }
    Ok(stages)
}

fn parse_line(line: &str) -> Option<(usize, usize, Stage)> {
    let mut fields = line.split(',');
    let mut epoch = || -> Option<usize> {
        let seconds: u32 = fields.next()?.parse().ok()?;
        // A week is far beyond any night and keeps a typing error from filling the memory.
        (seconds <= 7 * 24 * 3600).then_some((seconds / EPOCH_SECONDS) as usize)
    };
    let (start, end) = (epoch()?, epoch()?);
    let stage = serde_json::from_value(fields.next()?.into()).ok()?;
    (start <= end).then_some((start, end, stage))
}
