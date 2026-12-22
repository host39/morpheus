package com.host39.morpheus.report

import com.host39.morpheus.alarm.Alarms
import com.host39.morpheus.alarm.Ring
import com.host39.morpheus.domain.NightAnalysis
import com.host39.morpheus.domain.Regularity
import com.host39.morpheus.domain.Score
import com.host39.morpheus.domain.SleepPeriod
import com.host39.morpheus.domain.SoundReport
import com.host39.morpheus.domain.Trend
import com.host39.morpheus.domain.TrendPoint
import com.host39.morpheus.domain.analyzeNight
import com.host39.morpheus.domain.buildTrendPoint
import com.host39.morpheus.domain.calculateRegularity
import com.host39.morpheus.domain.scoreNight
import com.host39.morpheus.domain.summarizeSounds
import com.host39.morpheus.domain.summarizeTrend
import com.host39.morpheus.night.Night
import com.host39.morpheus.night.NightStore
import com.host39.morpheus.night.Tag
import java.time.LocalDate

const val EPOCH_MS = 30_000L

/** A night with everything the rules say about it. */
data class NightReport(
    val night: Night,
    val analysis: NightAnalysis,
    val regularity: Regularity,
    val score: Score,
    /** Light by epoch of the analysis. */
    val lux: List<Float?>,
    /** Noise by epoch of the analysis, in dB above the quietest part of the night. */
    val noise: List<Float?>,
    val sounds: SoundReport,
    /** Alarms that went off during the night. */
    val rings: List<Ring>,
) {
    /** Milliseconds since the start of the recording at which an epoch begins. */
    fun startMs(epoch: Int): Long = analysis.startMs + epoch * EPOCH_MS
}

/** A night in the list. */
data class NightSummary(val night: Night, val analysis: NightAnalysis) {
    fun toPeriod(): SleepPeriod =
        SleepPeriod(
            startedAtMs = night.startedAtMs,
            offsetMinutes = night.offsetMinutes(night.endedAtMs ?: 0),
            nap = night.nap,
            analysis = analysis,
        )
}

/** Several days side by side, with the days before them for comparison. */
data class TrendReport(
    val firstDay: LocalDate,
    val dayCount: Int,
    val points: List<TrendPoint>,
    val trend: Trend,
    val before: Trend,
    val regularity: Regularity,
)

/** Compares the [dayCount] days up to [lastDay]. A [tag] leaves out all nights without it. */
fun compareNights(
    summaries: List<NightSummary>,
    lastDay: LocalDate,
    dayCount: Int,
    tag: Tag?,
    goalMinutes: Int,
): TrendReport {
    val firstDay = lastDay.minusDays(dayCount - 1L)
    val points =
        summaries
            .filter { tag == null || tag in it.night.review.tags }
            .map { buildTrendPoint(it.toPeriod()) }
    fun select(from: LocalDate): List<TrendPoint> = points.filter {
        it.day in from.toEpochDay()..<from.toEpochDay() + dayCount
    }
    val goalSeconds = (goalMinutes * 60).toUInt()
    return TrendReport(
        firstDay = firstDay,
        dayCount = dayCount,
        points = select(firstDay),
        trend = summarizeTrend(select(firstDay), goalSeconds),
        before = summarizeTrend(select(firstDay.minusDays(dayCount.toLong())), goalSeconds),
        regularity =
            calculateRegularity(summaries.map(NightSummary::toPeriod), lastDay.toEpochDay()),
    )
}

/** Calculates reports from the stored readings, so that a changed rule applies to every night. */
class ReportCalculator(private val store: NightStore, private val alarms: Alarms) {
    fun summarize(night: Night): NightSummary =
        NightSummary(night, analyzeNight(store.readRecording(night), night.review.correction))

    fun calculate(night: Night, summaries: List<NightSummary>, goalMinutes: Int): NightReport {
        val recording = store.readRecording(night)
        val analysis = analyzeNight(recording, night.review.correction)
        val regularity =
            calculateRegularity(summaries.map(NightSummary::toPeriod), night.day.toEpochDay())
        val sounds = summarizeSounds(recording)
        return NightReport(
            night = night,
            analysis = analysis,
            regularity = regularity,
            score = scoreNight(analysis, regularity, (goalMinutes * 60).toUInt(), night.nap),
            lux = align(recording.epochs.map { it.lux }, analysis),
            noise = align(sounds.levels, analysis),
            sounds = sounds,
            rings = alarms.listRings(night.startedAtMs, night.startedAtMs + (night.endedAtMs ?: 0)),
        )
    }

    /** A corrected bedtime moves the first epoch of the analysis away from the recording's. */
    private fun align(values: List<Float?>, analysis: NightAnalysis): List<Float?> {
        val first = (analysis.startMs / EPOCH_MS).toInt()
        return analysis.epochs.indices.map { values.getOrNull(first + it) }
    }
}
