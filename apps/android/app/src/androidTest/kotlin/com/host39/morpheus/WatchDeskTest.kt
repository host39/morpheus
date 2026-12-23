package com.host39.morpheus

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.alarm.AlarmScheduler
import com.host39.morpheus.alarm.AlarmStore
import com.host39.morpheus.alarm.Alarms
import com.host39.morpheus.alarm.ChallengeUse
import com.host39.morpheus.alarm.Phase
import com.host39.morpheus.domain.Epoch
import com.host39.morpheus.domain.FinishedEpochs
import com.host39.morpheus.domain.Movement
import com.host39.morpheus.domain.NightEvent
import com.host39.morpheus.domain.NightEventKind
import com.host39.morpheus.domain.NightSource
import com.host39.morpheus.link.AlarmAction
import com.host39.morpheus.link.Answer
import com.host39.morpheus.link.PhoneState
import com.host39.morpheus.link.Progress
import com.host39.morpheus.link.Readings
import com.host39.morpheus.link.RecordingState
import com.host39.morpheus.link.WatchEpoch
import com.host39.morpheus.link.WatchEvent
import com.host39.morpheus.link.WatchEventKind
import com.host39.morpheus.night.NightDatabase
import com.host39.morpheus.night.NightStore
import com.host39.morpheus.night.RunningNight
import com.host39.morpheus.night.WatchStore
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.watch.NightControl
import com.host39.morpheus.watch.WatchAlarm
import com.host39.morpheus.watch.WatchDesk
import java.time.LocalTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val EPOCH_MS = 30_000L
private const val MINUTE_MS = 60_000L

/** A watch talks to the phone, without Bluetooth and with a clock that the test moves. */
@RunWith(AndroidJUnit4::class)
class WatchDeskTest {
    private var nowMs = 1_800_000_000_000
    private val database = NightDatabase(Phone.app, name = null)
    private val nights = NightStore(database)
    private val watch = WatchStore(database, nights)
    private val silent =
        object : AlarmScheduler {
            override fun schedule(atMs: Long?, isRinging: Boolean) = Unit
        }
    private val alarms = Alarms(Phone.app, AlarmStore(Phone.app, name = null), silent) { nowMs }
    private val control =
        object : NightControl {
            override fun start(nap: Boolean, elapsedMs: Long): String = startNight(elapsedMs, nap)

            override fun elapsedMs(night: RunningNight): Long = nowMs - night.clock.startedAtMs

            override fun setPaused(paused: Boolean) {
                val night = checkNotNull(nights.findRunning())
                val kind = if (paused) NightEventKind.PAUSED else NightEventKind.RESUMED
                val events = listOf(NightEvent(elapsedMs(night), kind))
                nights.appendEpochs(
                    night.id,
                    night.epochs,
                    FinishedEpochs(emptyList(), events, emptyList()),
                )
            }

            override fun stop(night: RunningNight, endedMs: Long) =
                nights.finishNight(night.id, endedMs)

            override fun extendStart(night: RunningNight, epochs: Int) =
                nights.extendStart(night.id, epochs)
        }
    private val desk = WatchDesk(nights, watch, alarms, control) { nowMs }

    @After
    fun stopAlarms() {
        alarms.state.value.rings.forEach { alarms.stop(it.ring) }
    }

    @Test
    fun startsANightThatBeganOnTheWatch() {
        val progress = desk.receive(state(elapsedMs = 10 * MINUTE_MS, epochs = 20))

        val night = checkNotNull(nights.findRunning())
        assertEquals(Progress("watch", night.id, epochs = 0), progress)
        assertEquals(nowMs - 10 * MINUTE_MS, night.clock.startedAtMs)
        assertEquals(night.id, describe().session?.night)
        // The same message once more changes nothing.
        assertEquals(progress, desk.receive(state(elapsedMs = 10 * MINUTE_MS, epochs = 20)))
    }

    @Test
    fun keepsEveryBatchOnce() {
        desk.receive(state(elapsedMs = 2 * MINUTE_MS, epochs = 4))
        val night = checkNotNull(nights.findRunning()).id
        assertEquals(2, send(first = 0, 0.1f, 0.2f)?.epochs)
        // The answer got lost, and the watch sends the batch again.
        assertEquals(2, send(first = 0, 0.1f, 0.2f)?.epochs)
        // A batch is missing in between.
        assertEquals(2, send(first = 4, 0.9f)?.epochs)
        assertEquals(4, send(first = 2, 0.3f, 0.4f)?.epochs)

        assertEquals(listOf(0.1f, 0.2f, 0.3f, 0.4f), readWrist(night))
        val events = nights.readRecording(nights.finish(4 * EPOCH_MS)).events
        assertEquals(2, events.size)
    }

    @Test
    fun joinsTwoStartsAtTheEarlierOne() {
        val night = startNight(elapsedMs = 5 * MINUTE_MS)
        addPhoneEpochs(night, 4)
        // The watch began five minutes and ten seconds earlier, while it was out of reach.
        desk.receive(state(elapsedMs = 10 * MINUTE_MS + 10_000, epochs = 20))

        val running = checkNotNull(nights.findRunning())
        assertEquals(night, running.id)
        assertEquals(nowMs - 10 * MINUTE_MS - EPOCH_MS, running.clock.startedAtMs)
        assertEquals(4 + 11, running.epochs)
        assertEquals(20_000L, watch.find("watch")?.shiftMs)

        val epochs = nights.readRecording(nights.finish(running.epochs * EPOCH_MS)).epochs
        assertNull(epochs[10].movement)
        assertNotNull(epochs[11].movement)
    }

    @Test
    fun addsTheWatchToANightOfThePhone() {
        val night = startNight(elapsedMs = 10 * MINUTE_MS)
        addPhoneEpochs(night, 20)
        // Another clock on the watch does not matter, because it only tells how long ago.
        desk.receive(state(night = night, elapsedMs = MINUTE_MS, epochs = 2))
        send(first = 0, 0.5f, 0.6f)

        val epochs = nights.readRecording(nights.finish(10 * MINUTE_MS)).epochs
        assertEquals(20, epochs.size)
        assertEquals(0.5f, epochs[18].wrist?.mean)
        assertEquals(60f, epochs[19].heartRate)
        assertNotNull(epochs[19].movement)
        assertNull(epochs[17].wrist)
    }

    @Test
    fun followsTheButtonsOfTheWatch() {
        val night = startNight(elapsedMs = 60 * MINUTE_MS)
        addPhoneEpochs(night, 118)
        val playing = state(night = night, elapsedMs = 60 * MINUTE_MS, epochs = 0)
        desk.receive(playing.copy(paused = true, pauseAgeMs = 1_000))
        assertTrue(checkNotNull(describe().session).paused)

        // The phone resumed later than the watch had paused.
        nowMs += MINUTE_MS
        control.setPaused(false)
        nowMs += MINUTE_MS
        desk.receive(playing.copy(paused = true, pauseAgeMs = 2 * MINUTE_MS + 1_000))
        assertFalse(checkNotNull(describe().session).paused)

        // Stopped on the wrist five minutes ago, out of reach of the phone.
        nowMs += 10 * MINUTE_MS
        val stopped = playing.copy(elapsedMs = 72 * MINUTE_MS, endedMs = 58 * MINUTE_MS)
        assertTrue(desk.receive(stopped).done)
        assertNull(describe().session)
        val ended = nights.listNights().single()
        assertEquals(58 * MINUTE_MS, ended.endedAtMs)
        assertEquals(116, nights.readRecording(ended).epochs.size)
    }

    @Test
    fun takesAWholeNightLater() {
        val ended =
            state(elapsedMs = 9 * 60 * MINUTE_MS, epochs = 2)
                .copy(endedMs = 8 * 60 * MINUTE_MS, batteryStart = 90, batteryEnd = 71)
        assertFalse(desk.receive(ended).done)
        val night = nights.listNights().single()
        assertEquals(nowMs - 9 * 60 * MINUTE_MS, night.startedAtMs)
        // The server takes readings once, so the night waits for all of them.
        assertEquals(emptyList<String>(), nights.listRecordings(nowMs))
        assertEquals(listOf(night.id), nights.listRecordings(nowMs + 24 * 60 * MINUTE_MS))

        send(first = 0, 0.1f, 0.2f)
        assertTrue(desk.receive(ended).done)
        assertEquals(listOf(night.id), nights.listRecordings(nowMs))
        assertEquals(71, watch.list(night.id).single().batteryEnd)

        // A deleted night does not come back.
        nights.deleteNight(night.id)
        val again = desk.receive(ended.copy(night = night.id))
        assertEquals(Progress("watch", null, 2, done = true), again)
        assertEquals(0, nights.listNights().size)
    }

    @Test
    fun keepsTheWatchOutOfAnotherNight() {
        // Last night on the watch, and a nap on the phone that runs now.
        val nap = startNight(elapsedMs = 10 * MINUTE_MS, nap = true)
        desk.receive(
            state(elapsedMs = 15 * 60 * MINUTE_MS, epochs = 0).copy(endedMs = 480 * MINUTE_MS),
        )
        assertEquals(nap, nights.findRunning()?.id)
        assertEquals(1, nights.listNights().size)
    }

    @Test
    fun answersOnlyTheRingThatTheWatchShows() {
        val ring = ring(Alarm(time = LocalTime.NOON, label = "Work", snoozeLimit = 2))
        assertEquals("Work", ring.label)
        desk.receive(AlarmAction(ring.moment, Answer.SNOOZE))
        assertEquals(1, alarms.state.value.rings.single().ring.snoozes)
        val upcoming = checkNotNull(describe().upcoming)
        assertEquals(nowMs + 9 * MINUTE_MS, upcoming.atMs)

        nowMs = upcoming.atMs
        alarms.wake()
        // The same press again, and a dismissal that hung in the link since before the snooze.
        desk.receive(AlarmAction(ring.moment, Answer.SNOOZE))
        desk.receive(AlarmAction(ring.moment, Answer.DISMISS))
        val second = checkNotNull(describe().ring)
        assertEquals(1, second.snoozesLeft)

        desk.receive(AlarmAction(second.moment, Answer.DISMISS))
        assertNull(describe().ring)
        assertEquals(0, alarms.state.value.rings.size)
    }

    @Test
    fun keepsTheRulesOfTheAlarm() {
        val alarm =
            Alarm(
                time = LocalTime.NOON,
                snoozeLimit = 1,
                challengeUse = ChallengeUse.DISMISS,
                checkAfterMinutes = 5,
            )
        val ring = ring(alarm)
        assertTrue(ring.solveToDismiss)
        desk.receive(AlarmAction(ring.moment, Answer.DISMISS))
        desk.receive(AlarmAction(ring.moment, Answer.AWAKE))
        assertEquals(ring, describe().ring)

        desk.receive(AlarmAction(ring.moment, Answer.SNOOZE))
        nowMs += 9 * MINUTE_MS
        alarms.wake()
        val second = checkNotNull(describe().ring)
        assertEquals(0, second.snoozesLeft)
        desk.receive(AlarmAction(second.moment, Answer.SNOOZE))
        assertEquals(second, describe().ring)

        // Solved on the phone. Only the question afterwards can be answered on the wrist.
        alarms.dismiss(checkNotNull(alarms.state.value.current).ring)
        nowMs += 5 * MINUTE_MS
        alarms.wake()
        val question = checkNotNull(describe().ring)
        assertTrue(question.moment.asks)
        assertEquals(Phase.ASKING, alarms.state.value.current?.ring?.phase)
        desk.receive(AlarmAction(question.moment, Answer.AWAKE))
        assertNull(describe().ring)
    }

    @Test
    fun saysNothingOfRingsWhenTheWatchIsNotToVibrate() {
        ring(Alarm(time = LocalTime.NOON))
        alarms.save(Alarm(time = LocalTime.NOON, smartMinutes = 30))
        val state = desk.describe(WatchAlarm.OFF) { null }
        assertNull(state.ring)
        assertEquals(false, state.upcoming?.vibrates)
        assertEquals(30, state.upcoming?.smartMinutes)
        desk
            .describe(WatchAlarm.FIRST) { nowMs + MINUTE_MS }
            .let {
                assertEquals(nowMs + MINUTE_MS, it.ring?.soundsAtMs)
            }
    }

    private fun describe(): PhoneState = desk.describe(WatchAlarm.TOGETHER) { null }

    private fun ring(alarm: Alarm) =
        alarms
            .run {
                save(alarm.copy(enabled = false))
                test(alarm)
            }
            .let { checkNotNull(describe().ring) }

    private fun state(night: String? = null, elapsedMs: Long, epochs: Int) =
        RecordingState("watch", night, nap = false, elapsedMs = elapsedMs, epochs = epochs)

    private fun send(first: Int, vararg means: Float): Progress? =
        desk.receive(
            Readings(
                "watch",
                first,
                means.map { WatchEpoch(it, it * 2, 60f) },
                listOf(WatchEvent(first * EPOCH_MS, WatchEventKind.WATCH_WORN)),
            ),
        )

    private fun startNight(elapsedMs: Long, nap: Boolean = false): String =
        nights.startNight(NightClock(nowMs - elapsedMs, 0, bootCount = 0), nap)

    private fun addPhoneEpochs(night: String, count: Int) {
        val epoch = Epoch(Movement(0.1f, 0.2f), null, null, null, null)
        nights.appendEpochs(
            night,
            0,
            FinishedEpochs(List(count) { epoch }, emptyList(), emptyList()),
        )
    }

    private fun readWrist(night: String): List<Float?> =
        nights.readRecording(night, NightSource.RECORDED).epochs.map {
            it.wrist?.mean
        }

    private fun NightStore.finish(endedMs: Long) =
        checkNotNull(findRunning()).let { running ->
            finishNight(running.id, endedMs)
            listNights().single { it.id == running.id }
        }
}
