use std::{
    env,
    error::Error,
    fs::File,
    io::{BufRead, BufReader},
};

use flate2::read::MultiGzDecoder;
use morpheus_domain::{Correction, NightAnalysis, Recording, analyze_night};
use morpheus_replay::{Agreement, compare_stages, read_reference, replay_night};
use serde::Serialize;

const USAGE: &str = "Usage: morpheus-replay <night.csv[.gz]> [reference.csv]";

#[derive(Serialize)]
struct Report {
    recording: Recording,
    analysis: NightAnalysis,
    agreement: Option<Agreement>,
}

#[expect(clippy::print_stdout, reason = "the report is the output")]
fn main() -> Result<(), Box<dyn Error>> {
    let mut paths = env::args().skip(1);
    let night = paths.next().ok_or(USAGE)?;
    let recording = replay_night(open(&night)?)?;
    let analysis = analyze_night(&recording, &Correction::default());
    let agreement = paths
        .next()
        .map(|path| -> Result<Agreement, Box<dyn Error>> {
            let reference = read_reference(open(&path)?)?;
            Ok(compare_stages(&analysis.epochs, &reference))
        })
        .transpose()?;
    let report = Report {
        recording,
        analysis,
        agreement,
    };
    println!("{}", serde_json::to_string_pretty(&report)?);
    Ok(())
}

fn open(path: &str) -> Result<Box<dyn BufRead>, Box<dyn Error>> {
    let file = File::open(path)?;
    Ok(if path.ends_with(".gz") {
        // The app writes one gzip member per flush, so that a crash loses little.
        Box::new(BufReader::new(MultiGzDecoder::new(file)))
    } else {
        Box::new(BufReader::new(file))
    })
}
