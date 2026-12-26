package com.host39.morpheus

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.domain.AwakeEdit
import com.host39.morpheus.domain.Correction
import com.host39.morpheus.domain.Epoch
import com.host39.morpheus.domain.FinishedEpochs
import com.host39.morpheus.domain.Interval
import com.host39.morpheus.domain.Movement
import com.host39.morpheus.domain.NightEvent
import com.host39.morpheus.domain.NightEventKind
import com.host39.morpheus.domain.NightSource
import com.host39.morpheus.domain.QuietPeriod
import com.host39.morpheus.domain.ScoreStatus
import com.host39.morpheus.domain.Stage
import com.host39.morpheus.night.NightDatabase
import com.host39.morpheus.night.NightStore
import com.host39.morpheus.night.PhoneUse
import com.host39.morpheus.night.Review
import com.host39.morpheus.night.Tag
import com.host39.morpheus.night.WatchStore
import com.host39.morpheus.night.toCorrection
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.report.EPOCH_MS
import com.host39.morpheus.report.ReportCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val MINUTE_MS = 60_000L

@RunWith(AndroidJUnit4::class)
class NightStoreTest {
    private val database = NightDatabase(Phone.app, name = null)
    private val store = NightStore(database)
    private val watch = WatchStore(database, store)
    private val calculator = ReportCalculator(store, watch, Phone.app.alarms)

    @Test
    fun reportsARecordedNight() {
        store.addSampleNight(daysAgo = 1)
        val summary = calculator.summarize(store.listNights().single())
        val report = calculator.calculate(summary.night, listOf(summary), goalMinutes = 480)

        val statistics = report.analysis.statistics
        assertEquals(25 * 60, statistics.unknownSeconds.toInt())
        assertTrue(statistics.asleepSeconds.toInt() in 5 * 3600..7 * 3600)
        assertEquals(ScoreStatus.SCORED, report.score.status)
        assertEquals(report.analysis.epochs.size, report.lux.size)
        assertNull(report.regularity.index)
    }

    @Test
    fun keepsACorrectionBesideTheReadings() {
        val id = store.addSampleNight(daysAgo = 1)
        val before = store.readRecording(store.listNights().single())
        val gap = Interval(310 * MINUTE_MS, 335 * MINUTE_MS)
        val review =
            Review(
                correction =
                    Correction(-10 * MINUTE_MS, null, null, null, listOf(AwakeEdit(gap, true))),
                rating = 4,
                tags = setOf(Tag.WORKOUT, Tag.CAFFEINE),
                note = "Window open",
            )
        store.saveReview(id, review)

        val night = store.listNights().single()
        assertEquals(review, night.review)
        assertEquals(before, store.readRecording(night))
        val analysis = calculator.summarize(night).analysis
        assertEquals(-10 * MINUTE_MS, analysis.startMs)
        assertEquals(gap, analysis.statistics.awakenings.last { it == gap })
    }

    @Test
    fun addsANightByHandWithoutStages() {
        val correction =
            Correction(0, 15 * MINUTE_MS, 465 * MINUTE_MS, 480 * MINUTE_MS, emptyList())
        store.addNight(startedAtMs = 1_800_000_000_000, nap = false, correction)

        val summary = calculator.summarize(store.listNights().single())
        assertEquals(NightSource.MANUAL, summary.night.source)
        assertEquals(450 * 60, summary.analysis.statistics.asleepSeconds.toInt())
        assertFalse(summary.analysis.epochs.any { it.stage == Stage.DEEP })
    }

    @Test
    fun continuesANightThatTheSystemStopped() {
        val id = store.startNight(NightClock(1_800_000_000_000, 5_000, bootCount = 3), nap = true)
        assertEquals(emptyList<Any>(), store.listNights())
        assertEquals(id, store.findRunning()?.id)

        store.finishNight(id, 20 * MINUTE_MS)
        assertNull(store.findRunning())
        store.deleteNight(id)
        assertEquals(emptyList<Any>(), store.listNights())
    }

    @Test
    fun keepsSavedEpochsAndThePauseAfterClockRollback() {
        val now = NightClock.startNow(Phone.app)
        val previousBoot =
            now.copy(
                startedAtMs = now.startedAtMs + 24 * 60 * MINUTE_MS,
                bootCount = now.bootCount - 1,
            )
        val epochs = List(2) { Epoch(Movement(0.1f, 0.2f), null, null, null, null) }
        val pause = NightEvent(2 * EPOCH_MS + 5_000, NightEventKind.PAUSED)
        for (events in listOf(emptyList(), listOf(pause))) {
            val id = store.startNight(previousBoot, nap = false)
            store.appendEpochs(id, 0, FinishedEpochs(epochs, events, emptyList()))
            val running = checkNotNull(store.findRunning())
            val resumed = running.resumeClock(Phone.app)
            assertEquals(now.bootCount, resumed.bootCount)
            store.updateClock(id, resumed)
            assertEquals(resumed, store.findRunning()?.clock)

            store.finishNight(id, resumed.elapsedMs())
            val recording = store.readRecording(id, NightSource.RECORDED)
            assertEquals(epochs, recording.epochs)
            assertEquals(events, recording.events)
        }
    }

    @Test
    fun keepsASuggestedNightWithoutStages() {
        val quiet =
            QuietPeriod(
                Interval(0, 8 * 60 * MINUTE_MS),
                listOf(Interval(180 * MINUTE_MS, 182 * MINUTE_MS)),
            )
        store.addNight(0, nap = false, quiet.toCorrection(), NightSource.PHONE_USE)

        val statistics = calculator.summarize(store.listNights().single()).analysis.statistics
        assertEquals(478 * 60, statistics.asleepSeconds.toInt())
        assertEquals(1, statistics.awakenings.size)
        assertEquals(0, statistics.lightSeconds.toInt())
    }

    @Test
    fun replacesOnlyTheNightThatItKnows() {
        val id = store.addSampleNight(daysAgo = 1)
        val night = store.listNights().single()
        val edited = night.copy(review = Review(rating = 2, tags = setOf(Tag.TRAVEL)))
        assertFalse(store.replaceNight(id, old = edited, new = null))
        assertTrue(store.replaceNight(id, old = night, new = edited))

        assertEquals(edited, store.listNights().single())
        assertEquals(listOf(id), store.listRecordings())
        assertTrue(store.readRecording(edited).epochs.isNotEmpty())
        assertTrue(store.replaceNight(id, old = edited, new = null))
        assertEquals(emptyList<String>(), store.listRecordings())
    }

    @Test
    fun takesReadingsBeforeTheirNight() {
        store.addSampleNight(daysAgo = 1)
        val night = store.listNights().single()
        val recording = store.readRecording(night)
        val versions = checkNotNull(store.findVersions(night.id))

        val other = NightStore(NightDatabase(Phone.app, name = null))
        assertTrue(other.addRecording(night.id, versions, recording))
        assertFalse(other.addRecording(night.id, versions, recording))
        val away = night.copy(zoneName = "Mars/Olympus_Mons", startOffsetMinutes = 90)
        assertTrue(other.replaceNight(night.id, old = null, new = away))
        assertEquals(away, other.listNights().single())
        assertEquals(recording, other.readRecording(away))
        assertEquals(90, away.offsetMinutes(0))
    }

    @Test
    fun readsPhoneUseOnceAllowed() {
        Phone.allowUsageAccess()
        val phoneUse = PhoneUse(Phone.app)

        assertTrue(phoneUse.isAllowed())
        // The emulator has not slept.
        assertNull(phoneUse.suggestNight(emptyList(), System.currentTimeMillis()))
    }
}
