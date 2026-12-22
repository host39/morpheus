use morpheus_domain::{
    Correction, Epoch, Movement, NightAnalysis, NightSource, Recording, analyze_night,
};

pub const STILL: f32 = 0.01;
pub const TURNING: f32 = 0.3;
pub const RESTLESS: f32 = 0.4;

/// Builds a night from (minutes, movement every `n`th minute, movement level). `None` is a gap.
pub fn build_night(blocks: &[(usize, Option<(usize, f32)>)]) -> Recording {
    let epochs = blocks
        .iter()
        .flat_map(|(minutes, movement)| {
            (0..minutes * 2).map(move |epoch| Epoch {
                movement: movement.map(|(every, level)| {
                    let mean = if epoch % (every * 2) == 0 || every == 1 {
                        level
                    } else {
                        STILL
                    };
                    Movement {
                        mean,
                        peak: mean * 2.0,
                    }
                }),
                lux: None,
                noise: None,
            })
        })
        .collect();
    Recording {
        source: NightSource::Recorded,
        epochs,
        events: Vec::new(),
        sounds: Vec::new(),
    }
}

pub fn analyze(recording: &Recording) -> NightAnalysis {
    analyze_night(recording, &Correction::default())
}

/// Eight hours in bed: 20 minutes to fall asleep, then deep and lighter sleep, one awakening of
/// 10 minutes, and 10 restless minutes before getting up.
pub fn build_normal_night() -> Recording {
    build_night(&[
        (20, Some((1, RESTLESS))),
        (30, Some((6, TURNING))),
        (60, Some((200, STILL))),
        (60, Some((6, TURNING))),
        (50, Some((200, STILL))),
        (60, Some((6, TURNING))),
        (10, Some((1, RESTLESS))),
        (180, Some((6, TURNING))),
        (10, Some((1, RESTLESS))),
    ])
}
