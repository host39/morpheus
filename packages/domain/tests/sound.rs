use morpheus_domain::{
    NightSource, Place, Recorder, Recording, SoundKind, SoundReport, summarize_sounds,
};

const WINDOW_MS: i64 = 975;
const QUIET: f32 = -70.0;
const SPEECH: usize = 0;
const SNORING: usize = 38;
const COUGH: usize = 42;

/// A sound that is played for one window every `every` windows, from one window up to another.
struct Clip {
    windows: std::ops::Range<i64>,
    every: i64,
    level: f32,
    class: Option<usize>,
}

/// Listens to a room with `background` noise the way the app does.
fn listen(minutes: i64, background: f32, clips: &[Clip]) -> (Recording, usize) {
    let mut recorder = Recorder::new(Place::Bed, 0);
    let mut judged = 0;
    for window in 0..minutes * 60_000 / WINDOW_MS {
        let clip = clips.iter().find(|clip| {
            clip.windows.contains(&window) && (window - clip.windows.start) % clip.every == 0
        });
        let level = clip.map_or(background, |clip| clip.level);
        let scores = recorder.is_audible(level).then(|| {
            judged += 1;
            let mut scores = vec![0.01; 521];
            if let Some(class) = clip.and_then(|clip| clip.class) {
                scores[class] = 0.8;
            }
            scores
        });
        recorder.add_sound(window * WINDOW_MS, level, scores.as_deref());
    }
    let finished = recorder.finish(minutes * 60_000);
    let recording = Recording {
        source: NightSource::Recorded,
        epochs: finished.epochs,
        events: finished.events,
        sounds: finished.sounds,
    };
    (recording, judged)
}

fn kinds(report: &SoundReport) -> Vec<SoundKind> {
    report.events.iter().map(|event| event.kind).collect()
}

#[test]
fn joins_snoring_across_breaths() {
    let snoring = Clip {
        windows: 100..400,
        every: 4,
        level: QUIET + 25.0,
        class: Some(SNORING),
    };
    let report = summarize_sounds(&listen(10, QUIET, &[snoring]).0);

    assert_eq!(kinds(&report), [SoundKind::Snoring]);
    assert_eq!(report.events[0].confidence, 80);
    assert_eq!(report.snoring_seconds, 289);
    assert_eq!(report.listened_seconds, 600);
}

#[test]
fn ignores_a_single_second_that_sounds_like_snoring() {
    let creak = Clip {
        windows: 100..101,
        every: 1,
        level: QUIET + 15.0,
        class: Some(SNORING),
    };
    assert!(
        summarize_sounds(&listen(5, QUIET, &[creak]).0)
            .events
            .is_empty()
    );
}

#[test]
fn keeps_kinds_apart_and_in_order() {
    let clip = |start, length, class| Clip {
        windows: start..start + length,
        every: 1,
        level: QUIET + 30.0,
        class,
    };
    let clips = [
        clip(60, 1, Some(COUGH)),
        clip(100, 5, Some(SPEECH)),
        clip(150, 2, None),
    ];
    let report = summarize_sounds(&listen(5, QUIET, &clips).0);

    assert_eq!(
        kinds(&report),
        [SoundKind::Coughing, SoundKind::Talking, SoundKind::Noise]
    );
    assert_eq!(report.events[2].confidence, 0);
}

#[test]
fn does_not_judge_a_steady_fan() {
    let (recording, judged) = listen(60, -40.0, &[]);

    assert_eq!(judged, 30);
    let report = summarize_sounds(&recording);
    assert!(report.events.is_empty());
    assert!(report.levels.iter().all(|level| *level == Some(0.0)));
}

#[test]
fn shows_levels_above_the_quietest_epoch() {
    let truck = Clip {
        windows: 123..185,
        every: 1,
        level: QUIET + 12.0,
        class: None,
    };
    let report = summarize_sounds(&listen(5, QUIET, &[truck]).0);

    assert_eq!(report.levels[0], Some(0.0));
    assert_eq!(report.levels[4], Some(12.0));
    // Not loud enough to be an event of its own.
    assert!(report.events.is_empty());
}

#[test]
fn leaves_epochs_without_a_microphone_unknown() {
    let mut recorder = Recorder::new(Place::Bed, 0);
    for window in 0..10 {
        recorder.add_sound(window * WINDOW_MS, QUIET, None);
    }
    let finished = recorder.finish(60_000);

    assert!(finished.epochs.iter().all(|epoch| epoch.noise.is_none()));
}

#[test]
fn previews_only_the_window_that_qualifies_each_event() {
    let mut recorder = Recorder::new(Place::Bed, 0);
    let mut previews = Vec::new();
    let mut sounds = Vec::new();
    for (second, class) in [
        (0, SNORING),
        (1, SPEECH),
        (2, COUGH),
        (3, COUGH),
        (4, SPEECH),
        (5, SNORING),
        (12, SNORING),
        (13, SNORING),
        (28, SNORING),
        (29, COUGH),
    ] {
        let mut scores = [0.0; 521];
        scores[class] = 0.8;
        let at_ms = second * 1000;
        if let Some(kind) = recorder.add_sound(at_ms, -40.0, Some(&scores)) {
            previews.push((at_ms, kind));
        }
        // A flush must not break a group.
        sounds.extend(recorder.finish(at_ms).sounds);
    }
    assert_eq!(
        previews,
        [
            (2_000, SoundKind::Coughing),
            (4_000, SoundKind::Talking),
            (12_000, SoundKind::Snoring),
            (29_000, SoundKind::Coughing),
        ]
    );
    assert_eq!(sounds.len(), 10);
    let report = summarize_sounds(&Recording {
        source: NightSource::Recorded,
        epochs: vec![],
        events: vec![],
        sounds,
    });
    assert_eq!(report.events.len(), previews.len());
    for (at_ms, kind) in previews {
        assert!(report.events.iter().any(|event| event.kind == kind
            && event.interval.start_ms <= at_ms
            && at_ms < event.interval.end_ms));
    }
}
