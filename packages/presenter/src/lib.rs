//! Reports in the form in which the web app reads them. The server answers with it, and so does the
//! browser itself for an account that only its devices can read (`docs/adr/003-web-viewer.md`).

pub mod assistant;

use morpheus_contracts::{
    AccountDetails, ListResponse, NightDetails, NightEstimate, NightOverview, NightReport,
    Readings, RingDetails, TrendDetails, Versions,
};
use morpheus_domain::list_spans;

pub fn to_account(account: morpheus_core::Account) -> AccountDetails {
    AccountDetails {
        goal_minutes: account.goal_minutes,
        synced_at_ms: account.synced_at_ms,
    }
}

pub fn to_trends(trends: morpheus_core::Trends) -> TrendDetails {
    TrendDetails {
        goal_minutes: trends.goal_minutes,
        incomplete_nights: trends.incomplete_nights,
        report: trends.report,
    }
}

pub fn to_list(nights: Vec<morpheus_core::NightOverview>) -> ListResponse<NightOverview> {
    ListResponse {
        total: nights.len() as u64,
        items: nights
            .into_iter()
            .map(|overview| NightOverview {
                id: overview.entry.id,
                day: overview.entry.day().to_string(),
                night: overview.entry.night,
                estimate: overview.analysis.map(|analysis| NightEstimate {
                    spans: list_spans(&analysis),
                    statistics: analysis.statistics,
                }),
                rings: overview.rings,
            })
            .collect(),
    }
}

pub fn to_details(detail: morpheus_core::NightDetail) -> NightDetails {
    NightDetails {
        id: detail.entry.id,
        day: detail.entry.day().to_string(),
        night: detail.entry.night,
        report: detail.measured.map(to_report),
        rings: detail
            .rings
            .into_iter()
            .map(|(ring, alarm)| RingDetails { ring, alarm })
            .collect(),
        goal_minutes: detail.goal_minutes,
        previous: detail.previous,
        next: detail.next,
    }
}

fn to_report(measured: morpheus_core::MeasuredNight) -> NightReport {
    let morpheus_domain::NightReport {
        analysis,
        regularity,
        score,
        lux,
        noise,
        sounds,
        heart_rates,
        heart,
        from_wrist,
    } = measured.report;
    NightReport {
        readings: Readings {
            activity: analysis.epochs.iter().map(|epoch| epoch.activity).collect(),
            lux,
            noise,
            heart_rates,
            from_wrist,
        },
        versions: Versions {
            analysis: analysis.version,
            score: score.version,
            movement: measured.movement_version,
            sound: measured.sound_version,
        },
        estimate: NightEstimate {
            spans: list_spans(&analysis),
            statistics: analysis.statistics,
        },
        score,
        regularity,
        events: measured.events,
        heart,
        sounds: sounds.events,
        listened_seconds: sounds.listened_seconds,
        snoring_seconds: sounds.snoring_seconds,
    }
}
