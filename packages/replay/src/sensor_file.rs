use std::io::{self, BufRead};

use morpheus_domain::{NightEvent, NightEventKind, NightSource, Place, Recorder, Recording};

#[derive(Debug, thiserror::Error)]
pub enum ReplayError {
    #[error("The file could not be read: {0}")]
    Read(#[from] io::Error),
    #[error("Line {line} is not valid: {text}")]
    Line { line: usize, text: String },
}

enum Entry {
    Motion(i64, [f32; 3]),
    Light(i64, Option<f32>),
    Event(NightEvent),
    End(i64),
}

/// Runs a sensor file through the recorder.
///
/// Each line is one reading, with the milliseconds since the start in the second column:
/// `motion,ms,x,y,z`, `light,ms,lux` (no lux when covered), `event,ms,kind` and `end,ms`. Lines
/// that start with `#` are notes.
pub fn replay_night(file: impl BufRead) -> Result<Recording, ReplayError> {
    let mut recorder = Recorder::new(Place::Bed, 0);
    let mut end_ms = 0;
    for (index, line) in file.lines().enumerate() {
        let line = line?;
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        let entry = parse_line(&line).ok_or_else(|| ReplayError::Line {
            line: index + 1,
            text: line.clone(),
        })?;
        let at_ms = match entry {
            Entry::Motion(at_ms, sample) => {
                recorder.add_motion(at_ms, sample);
                at_ms
            }
            Entry::Light(at_ms, lux) => {
                recorder.add_light(at_ms, lux);
                at_ms
            }
            Entry::Event(event) => {
                recorder.add_event(event);
                event.at_ms
            }
            Entry::End(at_ms) => at_ms,
        };
        end_ms = end_ms.max(at_ms);
    }
    let finished = recorder.finish(end_ms);
    Ok(Recording {
        source: NightSource::Recorded,
        epochs: finished.epochs,
        events: finished.events,
        sounds: finished.sounds,
    })
}

fn parse_line(line: &str) -> Option<Entry> {
    let mut fields = line.split(',');
    let (kind, at_ms) = (fields.next()?, fields.next()?.parse().ok()?);
    match kind {
        "motion" => {
            let mut axis = || fields.next()?.parse().ok();
            Some(Entry::Motion(at_ms, [axis()?, axis()?, axis()?]))
        }
        "light" => match fields.next()? {
            "" => Some(Entry::Light(at_ms, None)),
            lux => Some(Entry::Light(at_ms, Some(lux.parse().ok()?))),
        },
        "event" => Some(Entry::Event(NightEvent {
            at_ms,
            kind: parse_event_kind(fields.next()?)?,
        })),
        "end" => Some(Entry::End(at_ms)),
        _ => None,
    }
}

fn parse_event_kind(name: &str) -> Option<NightEventKind> {
    serde_json::from_value(name.into()).ok()
}
