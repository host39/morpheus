use serde::{Deserialize, Serialize};

use crate::{
    analysis::{NightAnalysis, analyze_night},
    correction::Correction,
    heart::{HeartReport, summarize_heart},
    recording::{EPOCH_MS, Epoch, Recording},
    regularity::{Regularity, SleepPeriod, calculate_regularity},
    score::{Score, score_night},
    sound::{SoundReport, summarize_sounds},
    stages::{Basis, Stage},
    statistics::Interval,
    trends::{Trend, TrendPoint, summarize_trend},
};

/// A night with everything the rules say about it.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
pub struct NightReport {
    pub analysis: NightAnalysis,
    pub regularity: Regularity,
    pub score: Score,
    /// Light in lux by epoch of the analysis.
    pub lux: Vec<Option<f32>>,
    /// Noise by epoch of the analysis, in dB above the quietest part of the night.
    pub noise: Vec<Option<f32>>,
    pub sounds: SoundReport,
    /// Beats per minute by epoch of the analysis.
    pub heart_rates: Vec<Option<f32>>,
    pub heart: HeartReport,
    /// Whether the movement of an epoch of the analysis comes from the watch and not the phone.
    pub from_wrist: Vec<bool>,
}

/// Reports on a night or nap of `day`. `periods` are the nights around it, for the regularity.
#[cfg_attr(feature = "uniffi", uniffi::export)]
pub fn report_night(
    recording: &Recording,
    correction: &Correction,
    nap: bool,
    periods: &[SleepPeriod],
    day: i64,
    goal_seconds: u32,
) -> NightReport {
    let analysis = analyze_night(recording, correction);
    let regularity = calculate_regularity(periods, day);
    let sounds = summarize_sounds(recording);
    let read = |value: fn(&Epoch) -> Option<f32>| -> Vec<Option<f32>> {
        let values: Vec<Option<f32>> = recording.epochs.iter().map(value).collect();
        align(&values, &analysis)
    };
    let heart_rates = read(|epoch| epoch.heart_rate);
    let wrist = read(|epoch| Some(epoch.wrist?.mean));
    NightReport {
        score: score_night(&analysis, &regularity, &sounds, goal_seconds, nap),
        lux: read(|epoch| epoch.lux),
        noise: align(&sounds.levels, &analysis),
        heart: summarize_heart(&analysis, &heart_rates),
        heart_rates,
        from_wrist: wrist.iter().map(Option::is_some).collect(),
        analysis,
        regularity,
        sounds,
    }
}

/// A corrected bedtime moves the first epoch of the analysis away from that of the recording.
fn align(values: &[Option<f32>], analysis: &NightAnalysis) -> Vec<Option<f32>> {
    let first = analysis.start_ms.div_euclid(EPOCH_MS);
    (first..first + analysis.epochs.len() as i64)
        .map(|epoch| {
            let epoch = usize::try_from(epoch).ok()?;
            *values.get(epoch)?
        })
        .collect()
}

/// Neighboring epochs with the same stage that was decided from the same basis.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct StageSpan {
    pub stage: Stage,
    pub basis: Basis,
    /// Lowest confidence of its epochs, from 0 to 100.
    pub confidence: u8,
    pub interval: Interval,
}

/// The whole night as spans without a hole between them.
#[cfg_attr(feature = "uniffi", uniffi::export)]
pub fn list_spans(analysis: &NightAnalysis) -> Vec<StageSpan> {
    let mut start_ms = analysis.start_ms;
    analysis
        .epochs
        .chunk_by(|first, second| (first.stage, first.basis) == (second.stage, second.basis))
        .map(|epochs| {
            let end_ms = start_ms + epochs.len() as i64 * EPOCH_MS;
            let span = StageSpan {
                stage: epochs[0].stage,
                basis: epochs[0].basis,
                confidence: epochs
                    .iter()
                    .map(|epoch| epoch.confidence)
                    .min()
                    .unwrap_or(0),
                interval: Interval { start_ms, end_ms },
            };
            start_ms = end_ms;
            span
        })
        .collect()
}

/// How a day stands within its period.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct TrendDay {
    pub day: i64,
    /// Sleep missing since the first day of the period. `None` for a day without a recording.
    pub debt_seconds: Option<u32>,
    /// Sleep Regularity Index of the days up to this one.
    pub regularity: Option<f64>,
}

/// Seven days of a period, or fewer at its start.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct TrendWeek {
    pub first_day: i64,
    pub trend: Trend,
    pub regularity: Regularity,
}

/// Several days side by side, with as many days before them for comparison.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[cfg_attr(feature = "uniffi", derive(uniffi::Record))]
#[cfg_attr(feature = "typescript", derive(ts_rs::TS))]
pub struct TrendReport {
    pub first_day: i64,
    pub last_day: i64,
    pub points: Vec<TrendPoint>,
    pub days: Vec<TrendDay>,
    /// The latest week first.
    pub weeks: Vec<TrendWeek>,
    pub trend: Trend,
    pub before: Trend,
    pub regularity: Regularity,
    pub regularity_before: Regularity,
}

/// Compares the `day_count` days up to `last_day`. The averages cover `points`, which can leave out
/// nights without a tag. Regularity needs days in a row and so always covers all `periods`.
#[cfg_attr(feature = "uniffi", uniffi::export)]
pub fn compare_days(
    periods: &[SleepPeriod],
    points: &[TrendPoint],
    last_day: i64,
    day_count: u32,
    goal_seconds: u32,
) -> TrendReport {
    let day_count = i64::from(day_count);
    let first_day = last_day - day_count + 1;
    let select = |first: i64, last: i64| -> Vec<TrendPoint> {
        points
            .iter()
            .filter(|point| (first..=last).contains(&point.day))
            .copied()
            .collect()
    };
    let summarize = |first, last| summarize_trend(&select(first, last), goal_seconds);
    let shown = select(first_day, last_day);
    let days = (first_day..=last_day)
        .map(|day| {
            let recorded = shown.iter().any(|point| point.day == day);
            TrendDay {
                day,
                debt_seconds: recorded.then(|| summarize(first_day, day).debt_seconds),
                regularity: calculate_regularity(periods, day)
                    .index
                    .filter(|_| recorded),
            }
        })
        .collect();
    let weeks = (0..(day_count + 6) / 7)
        .map(|week| {
            let last = last_day - week * 7;
            let first = (last - 6).max(first_day);
            TrendWeek {
                first_day: first,
                trend: summarize(first, last),
                regularity: calculate_regularity(periods, last),
            }
        })
        .collect();
    TrendReport {
        first_day,
        last_day,
        days,
        weeks,
        trend: summarize_trend(&shown, goal_seconds),
        before: summarize(first_day - day_count, first_day - 1),
        regularity: calculate_regularity(periods, last_day),
        regularity_before: calculate_regularity(periods, first_day - 1),
        points: shown,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{
        recording::{Movement, NightSource},
        trends::{DAY_MS, build_trend_point},
    };

    const GOAL: u32 = 8 * 3600;

    fn still_night(epochs: usize) -> Recording {
        Recording {
            source: NightSource::Recorded,
            epochs: (0..epochs)
                .map(|position| Epoch {
                    movement: (!(200..260).contains(&position)).then_some(Movement {
                        mean: 0.004,
                        peak: 0.01,
                    }),
                    lux: Some(position as f32),
                    ..Epoch::default()
                })
                .collect(),
            events: Vec::new(),
            sounds: Vec::new(),
        }
    }

    /// Eight hours from ten in the evening of `day`.
    fn period(day: i64, epochs: usize) -> SleepPeriod {
        SleepPeriod {
            started_at_ms: day * DAY_MS + 22 * 3_600_000,
            offset_minutes: 0,
            nap: false,
            analysis: analyze_night(&still_night(epochs), &Correction::default()),
        }
    }

    #[test]
    fn readings_stay_with_their_epoch_after_a_corrected_bedtime() {
        let report = |into_bed_ms| {
            let correction = Correction {
                into_bed_ms: Some(into_bed_ms),
                ..Correction::default()
            };
            report_night(&still_night(960), &correction, false, &[], 0, GOAL)
        };
        let earlier = report(-60_000);
        assert_eq!(
            earlier.lux[..4],
            [None, None, Some(0.0), Some(1.0)],
            "two epochs before the first reading"
        );
        assert_eq!(earlier.lux.len(), earlier.analysis.epochs.len());
        assert_eq!(report(60_000).lux[0], Some(2.0));
    }

    #[test]
    fn spans_cover_the_night_without_a_hole() {
        let analysis = period(0, 960).analysis;
        let spans = list_spans(&analysis);
        assert_eq!(spans[0].interval.start_ms, 0);
        assert_eq!(
            spans.last().map(|span| span.interval.end_ms),
            Some(960 * EPOCH_MS)
        );
        for pair in spans.windows(2) {
            assert_eq!(pair[0].interval.end_ms, pair[1].interval.start_ms);
            assert_ne!(
                (pair[0].stage, pair[0].basis),
                (pair[1].stage, pair[1].basis)
            );
        }
        assert!(
            spans.iter().any(|span| span.stage == Stage::Unknown),
            "a gap stays a gap"
        );
        assert_eq!(list_spans(&period(0, 0).analysis), []);
    }

    #[test]
    fn a_period_is_compared_with_the_days_before_it() {
        let periods: Vec<SleepPeriod> = (0..20)
            .filter(|day| *day != 15)
            .map(|day| period(day, if day < 10 { 960 } else { 840 }))
            .collect();
        let points: Vec<TrendPoint> = periods.iter().map(build_trend_point).collect();
        let report = compare_days(&periods, &points, 19, 10, GOAL);

        assert_eq!((report.first_day, report.last_day), (10, 19));
        assert_eq!((report.trend.nights, report.before.nights), (9, 10));
        assert!(report.trend.asleep_seconds < report.before.asleep_seconds);
        let debts: Vec<Option<u32>> = report.days.iter().map(|day| day.debt_seconds).collect();
        assert_eq!(debts.len(), 10);
        assert_eq!(debts[5], None, "nothing was recorded");
        assert_eq!(debts[9], Some(report.trend.debt_seconds));
        assert!(debts.iter().flatten().is_sorted());
        assert_eq!(report.days[9].regularity, report.regularity.index);
        let weeks: Vec<(i64, u32)> = report
            .weeks
            .iter()
            .map(|week| (week.first_day, week.trend.nights))
            .collect();
        assert_eq!(weeks, [(13, 6), (10, 3)]);
    }

    #[test]
    fn a_tag_changes_the_averages_and_not_the_regularity() {
        let periods: Vec<SleepPeriod> = (0..10).map(|day| period(day, 960)).collect();
        let tagged = [build_trend_point(&periods[9])];
        let report = compare_days(&periods, &tagged, 9, 7, GOAL);
        assert_eq!(report.trend.nights, 1);
        assert_eq!(report.regularity, calculate_regularity(&periods, 9));
        assert!(report.regularity.index.is_some());
    }
}
