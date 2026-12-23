package com.host39.morpheus.report

import com.host39.morpheus.alarm.Alarms
import com.host39.morpheus.alarm.Ring
import com.host39.morpheus.domain.HeartReport
import com.host39.morpheus.domain.NightAnalysis
import com.host39.morpheus.domain.Regularity
import com.host39.morpheus.domain.Score
import com.host39.morpheus.domain.SleepPeriod
import com.host39.morpheus.domain.SoundReport
import com.host39.morpheus.domain.TrendReport
import com.host39.morpheus.domain.analyzeNight
import com.host39.morpheus.domain.buildTrendPoint
import com.host39.morpheus.domain.compareDays
import com.host39.morpheus.domain.reportNight
import com.host39.morpheus.night.Night
import com.host39.morpheus.night.NightStore
import com.host39.morpheus.night.Tag
import com.host39.morpheus.night.WatchRecording
import com.host39.morpheus.night.WatchStore
import java.time.LocalDate

const val EPOCH_MS = 30_000L

/** A stored night with everything the rules say about it. */
data class NightReport(
    val night: Night,
    val analysis: NightAnalysis,
    val regularity: Regularity,
    val score: Score,
    /** Beats per minute by epoch of the analysis. */
    val heartRates: List<Float?>,
    val heart: HeartReport,
    /** Light by epoch of the analysis. */
    val lux: List<Float?>,
    /** Noise by epoch of the analysis, in dB above the quietest part of the night. */
    val noise: List<Float?>,
    /** Whether the movement of an epoch comes from the watch and not the phone. */
    val fromWrist: List<Boolean>,
    val sounds: SoundReport,
    /** What the watch recorded. It can have started more than once. */
    val watch: List<WatchRecording>,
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

/** Compares the [dayCount] days up to [lastDay]. A [tag] leaves out all nights without it. */
fun compareNights(
    summaries: List<NightSummary>,
    lastDay: LocalDate,
    dayCount: Int,
    tag: Tag?,
    goalMinutes: Int,
): TrendReport =
    compareDays(
        periods = summaries.map(NightSummary::toPeriod),
        points =
            summaries
                .filter { tag == null || tag in it.night.review.tags }
                .map { buildTrendPoint(it.toPeriod()) },
        lastDay = lastDay.toEpochDay(),
        dayCount = dayCount.toUInt(),
        goalSeconds = (goalMinutes * 60).toUInt(),
    )

/** Calculates reports from the stored readings, so that a changed rule applies to every night. */
class ReportCalculator(
    private val store: NightStore,
    private val watch: WatchStore,
    private val alarms: Alarms,
) {
    fun summarize(night: Night): NightSummary =
        NightSummary(night, analyzeNight(store.readRecording(night), night.review.correction))

    fun calculate(night: Night, summaries: List<NightSummary>, goalMinutes: Int): NightReport {
        val report =
            reportNight(
                recording = store.readRecording(night),
                correction = night.review.correction,
                nap = night.nap,
                periods = summaries.map(NightSummary::toPeriod),
                day = night.day.toEpochDay(),
                goalSeconds = (goalMinutes * 60).toUInt(),
            )
        return NightReport(
            night = night,
            analysis = report.analysis,
            regularity = report.regularity,
            score = report.score,
            heartRates = report.heartRates,
            heart = report.heart,
            lux = report.lux,
            noise = report.noise,
            fromWrist = report.fromWrist,
            sounds = report.sounds,
            watch = watch.list(night.id),
            rings = alarms.listRings(night.startedAtMs, night.startedAtMs + (night.endedAtMs ?: 0)),
        )
    }
}
