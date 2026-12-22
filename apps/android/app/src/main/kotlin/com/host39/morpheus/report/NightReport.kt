package com.host39.morpheus.report

import com.host39.morpheus.domain.Epoch
import com.host39.morpheus.domain.NightAnalysis
import com.host39.morpheus.domain.Regularity
import com.host39.morpheus.domain.Score
import com.host39.morpheus.domain.SleepPeriod
import com.host39.morpheus.domain.analyzeNight
import com.host39.morpheus.domain.calculateRegularity
import com.host39.morpheus.domain.scoreNight
import com.host39.morpheus.night.Night
import com.host39.morpheus.night.NightStore

const val EPOCH_MS = 30_000L

/** A night with everything the rules say about it. */
data class NightReport(
    val night: Night,
    val analysis: NightAnalysis,
    val regularity: Regularity,
    val score: Score,
    /** Light by epoch of the analysis. */
    val lux: List<Float?>,
) {
    /** Milliseconds since the start of the recording at which an epoch begins. */
    fun startMs(epoch: Int): Long = analysis.startMs + epoch * EPOCH_MS
}

/** A night in the list. */
data class NightSummary(val night: Night, val analysis: NightAnalysis)

/** Calculates reports from the stored readings, so that a changed rule applies to every night. */
class ReportCalculator(private val store: NightStore) {
    fun summarize(night: Night): NightSummary =
        NightSummary(night, analyzeNight(store.readRecording(night), night.review.correction))

    fun calculate(night: Night, summaries: List<NightSummary>, goalMinutes: Int): NightReport {
        val recording = store.readRecording(night)
        val analysis = analyzeNight(recording, night.review.correction)
        val regularity = calculateRegularity(summaries.map(::toPeriod), night.day.toEpochDay())
        return NightReport(
            night = night,
            analysis = analysis,
            regularity = regularity,
            score = scoreNight(analysis, regularity, (goalMinutes * 60).toUInt(), night.nap),
            lux = alignLight(recording.epochs, analysis),
        )
    }

    private fun toPeriod(summary: NightSummary): SleepPeriod =
        SleepPeriod(
            startedAtMs = summary.night.startedAtMs,
            offsetMinutes = summary.night.offsetMinutes(summary.night.endedAtMs ?: 0),
            nap = summary.night.nap,
            analysis = summary.analysis,
        )

    /** A corrected bedtime moves the first epoch of the analysis away from the recording's. */
    private fun alignLight(epochs: List<Epoch>, analysis: NightAnalysis): List<Float?> {
        val first = (analysis.startMs / EPOCH_MS).toInt()
        return analysis.epochs.indices.map { epochs.getOrNull(first + it)?.lux }
    }
}
