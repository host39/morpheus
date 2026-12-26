use std::process::{Command, Output};

use serde_json::Value;

fn replay(args: &[&str]) -> Output {
    Command::new(env!("CARGO_BIN_EXE_morpheus-replay"))
        .current_dir(concat!(env!("CARGO_MANIFEST_DIR"), "/tests/fixtures"))
        .args(args)
        .output()
        .expect("replay started")
}

#[test]
fn compares_room_sound() {
    let output = replay(&["--recording", "room.json", "reference.csv"]);
    assert!(
        output.status.success(),
        "{}",
        String::from_utf8_lossy(&output.stderr)
    );
    let report: Value = serde_json::from_slice(&output.stdout).expect("comparison");
    // One grouped event overlaps two epochs, including one measured only by the watch.
    let snoring = &report["monitored_with_snoring"];
    assert_eq!(snoring["compared_epochs"], 2);
    assert_eq!(snoring["accuracy"], 50.0);
    // Speech and one isolated snoring window do not make a snoring event. The following
    // epoch has no reference. An unspecific sleep label counts only toward sleep/wake.
    let other = &report["monitored_without_snoring"];
    assert_eq!(other["compared_epochs"], 0);
    assert_eq!(other["sleep_wake"]["compared_seconds"], 30);
    assert_eq!(other["sleep_wake"]["sleep_sensitivity"], 0.0);
    // A group with no microphone coverage stays unmonitored. The movement gap is absent.
    assert_eq!(report["unmonitored"]["compared_epochs"], 2);
    assert_eq!(report["overall"]["sleep_wake"]["compared_seconds"], 150);
    assert!(report.get("recording").is_none());
    assert!(report.get("analysis").is_none());
}

#[test]
fn preserves_sensor_output() {
    let output = replay(&["motion.csv", "reference.csv"]);
    assert!(output.status.success());
    let report: Value = serde_json::from_slice(&output.stdout).expect("sensor report");
    assert_eq!(report["recording"]["source"], "recorded");
    assert_eq!(report["analysis"]["epochs"][0]["stage"], "unknown");
    assert_eq!(report["agreement"]["compared_epochs"], 0);
    assert_eq!(report.as_object().expect("report").len(), 3);
}

#[test]
fn rejects_private_input_errors() {
    for paths in [
        &["--recording", "room.json"][..],
        &["--recording", "motion.csv", "reference.csv"],
        &["--recording", "room.json", "room.json"],
    ] {
        let output = replay(paths);
        assert!(!output.status.success());
        assert!(output.stdout.is_empty());
        let error = String::from_utf8_lossy(&output.stderr);
        assert!(!error.contains("9.81") && !error.contains('{'));
    }
}
