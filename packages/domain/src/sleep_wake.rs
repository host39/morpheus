use crate::recording::{EPOCH_MS, NightEvent, NightEventKind};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum SleepState {
    Awake,
    AwakeByEvent,
    Asleep,
    Unknown,
}

impl SleepState {
    pub(crate) fn is_awake(self) -> bool {
        matches!(self, Self::Awake | Self::AwakeByEvent)
    }
}

const MINUTE_EPOCHS: usize = 2;

/// Cole-Kripke weights for the four minutes before, the minute itself and the two after.
const WEIGHTS: [f64; 7] = [0.106, 0.054, 0.058, 0.076, 0.230, 0.074, 0.067];
const MINUTES_BEFORE: usize = 4;
/// Maps scaled movement to the wrist activity the weights were made for. Chosen so that one turn
/// in bed stays asleep and a few restless minutes do not. Not validated against a sleep lab.
const ACTIVITY_SCALE: f64 = 5.0;
const AWAKE_THRESHOLD: f64 = 1.0;

/// Movement that turns a lit screen or a removed watch into a sign of being awake. A notification
/// alone is not one.
const EVENT_ACTIVITY: f64 = 0.1;

/// Webster's rules: after this many minutes awake, the next few that look asleep are awake too.
const SETTLING_MINUTES: [(usize, usize); 3] = [(4, 1), (10, 3), (15, 4)];
/// Webster's rules: sleep up to this long between two awake periods of at least the second length.
const SURROUNDED_MINUTES: [(usize, usize); 2] = [(6, 10), (10, 20)];
/// Sleep starts with the first run of this many minutes asleep.
const ONSET_MINUTES: usize = 10;

/// Decides for every epoch whether the person was asleep.
pub(crate) fn classify_epochs(activity: &[Option<f64>], events: &[NightEvent]) -> Vec<SleepState> {
    let minutes: Vec<Option<f64>> = activity.chunks(MINUTE_EPOCHS).map(average).collect();
    let mut decisions: Vec<SleepState> = (0..minutes.len())
        .map(|minute| classify_minute(&minutes, minute))
        .collect();
    mark_events(&mut decisions, &minutes, events);

    // A minute may have only one reading. Restore gaps before measuring any continuous run.
    let mut states: Vec<SleepState> = activity
        .iter()
        .enumerate()
        .map(|(index, level)| {
            if level.is_some() {
                decisions[index / MINUTE_EPOCHS]
            } else {
                SleepState::Unknown
            }
        })
        .collect();
    rescore_settling(&mut states);
    rescore_surrounded(&mut states);
    mark_edges(&mut states);
    states
}

fn average(epochs: &[Option<f64>]) -> Option<f64> {
    let known: Vec<f64> = epochs.iter().copied().flatten().collect();
    (!known.is_empty()).then(|| known.iter().sum::<f64>() / known.len() as f64)
}

/// Being awake needs evidence, so an unknown neighbour adds nothing.
fn classify_minute(minutes: &[Option<f64>], minute: usize) -> SleepState {
    if minutes[minute].is_none() {
        return SleepState::Unknown;
    }
    let weighted: f64 = WEIGHTS
        .iter()
        .enumerate()
        .filter_map(|(position, weight)| {
            let neighbour = (minute + position).checked_sub(MINUTES_BEFORE)?;
            Some(weight * (*minutes.get(neighbour)?)?)
        })
        .sum();
    if weighted * ACTIVITY_SCALE < AWAKE_THRESHOLD {
        SleepState::Asleep
    } else {
        SleepState::Awake
    }
}

fn mark_events(states: &mut [SleepState], minutes: &[Option<f64>], events: &[NightEvent]) {
    for event in events {
        let minute = (event.at_ms / (EPOCH_MS * MINUTE_EPOCHS as i64)) as usize;
        let around = minute..(minute + 2).min(states.len());
        let awake = match event.kind {
            // A loose watch loses the skin for a moment while the person sleeps.
            NightEventKind::ScreenOn | NightEventKind::WatchRemoved | NightEventKind::WatchWorn => {
                minutes
                    .get(around.clone())
                    .is_some_and(|near| near.iter().flatten().any(|level| *level >= EVENT_ACTIVITY))
            }
            _ => true,
        };
        if awake && let Some(near) = states.get_mut(around) {
            near.iter_mut()
                .filter(|state| **state != SleepState::Unknown)
                .for_each(|state| *state = SleepState::AwakeByEvent);
        }
    }
}

fn rescore_settling(states: &mut [SleepState]) {
    let original = states.to_vec();
    for (start, end) in find_runs(&original, |state| state.is_awake()) {
        let settling = SETTLING_MINUTES
            .iter()
            .filter(|(awake, _)| end - start >= awake * MINUTE_EPOCHS)
            .map(|(_, settling)| *settling)
            .max()
            .unwrap_or_default();
        states[end..]
            .iter_mut()
            .take(settling * MINUTE_EPOCHS)
            .take_while(|state| **state == SleepState::Asleep)
            .for_each(|state| *state = SleepState::Awake);
    }
}

fn rescore_surrounded(states: &mut [SleepState]) {
    let original = states.to_vec();
    let awake = find_runs(&original, |state| state.is_awake());
    for pair in awake.windows(2) {
        let (before, after) = (pair[0], pair[1]);
        let between = before.1..after.0;
        let shortest = (before.1 - before.0).min(after.1 - after.0);
        let surrounded = SURROUNDED_MINUTES.iter().any(|(asleep, awake)| {
            between.len() <= asleep * MINUTE_EPOCHS && shortest >= awake * MINUTE_EPOCHS
        });
        if surrounded && !original[between.clone()].contains(&SleepState::Unknown) {
            states[between].fill(SleepState::Awake);
        }
    }
}

/// Everything known before falling asleep is awake.
fn mark_edges(states: &mut [SleepState]) {
    let onset = find_runs(states, |state| state == SleepState::Asleep)
        .into_iter()
        .find(|(start, end)| end - start >= ONSET_MINUTES * MINUTE_EPOCHS)
        .map_or(states.len(), |(start, _)| start);
    states[..onset]
        .iter_mut()
        .filter(|state| **state == SleepState::Asleep)
        .for_each(|state| *state = SleepState::Awake);
}

/// Start and end (exclusive) of every run of states that match.
pub(crate) fn find_runs<State: Copy>(
    states: &[State],
    matches: impl Fn(State) -> bool,
) -> Vec<(usize, usize)> {
    let mut runs = Vec::new();
    let mut start = None;
    for (index, state) in states.iter().enumerate() {
        match (matches(*state), start) {
            (true, None) => start = Some(index),
            (false, Some(from)) => {
                runs.push((from, index));
                start = None;
            }
            _ => {}
        }
    }
    runs.extend(start.map(|from| (from, states.len())));
    runs
}
