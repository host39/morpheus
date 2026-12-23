package com.host39.morpheus

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.link.PhoneState
import com.host39.morpheus.link.Progress
import com.host39.morpheus.link.Readings
import com.host39.morpheus.link.RecordingState
import com.host39.morpheus.link.WatchEpoch
import com.host39.morpheus.link.WatchRing
import com.host39.morpheus.link.WatchStatus
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.recording.NightService
import com.host39.morpheus.watch.WatchAlarm
import com.host39.morpheus.watch.WatchChoice
import java.time.LocalTime
import java.util.concurrent.TimeUnit.SECONDS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The link of the running app, with a watch at the other end of two pipes. */
@RunWith(AndroidJUnit4::class)
class WatchLinkTest {
    private val app = Phone.app
    private val link = app.watch.link
    private val alarms = app.alarms
    private val scope = CoroutineScope(Dispatchers.Default)

    @Before
    fun startClean() {
        Phone.allowNotifications()
        app.watch.settings.save(WatchChoice())
        // A night of another test would take the readings.
        app.nights.listNights().forEach { app.nights.deleteNight(it.id) }
        stopAlarms()
    }

    @After
    fun stop() {
        scope.cancel()
        stopAlarms()
        app.watch.settings.save(WatchChoice())
        if (NightService.state.value != null) NightService.send(app, NightService.STOP)
        waitFor { app.nights.findRunning() == null }
    }

    private fun stopAlarms() {
        alarms.state.value.rings.forEach { alarms.stop(it.ring) }
        alarms.state.value.alarms.forEach { alarms.delete(it.alarm) }
    }

    @Test
    fun recordsANightThatTheWatchBegan() = connect { watch ->
        val recording =
            RecordingState("w${System.nanoTime()}", null, false, elapsedMs = 90_000, epochs = 2)
        watch.send(recording)
        val night = checkNotNull(watch.await<Progress>().night)
        assertEquals(night, watch.await<PhoneState> { it.session != null }.session?.night)
        waitFor { NightService.state.value != null }

        watch.send(Readings(recording.id, 0, List(2) { WatchEpoch(0.1f, 0.2f, 55f) }, emptyList()))
        assertEquals(2, watch.await<Progress> { it.epochs == 2 }.epochs)
        watch.send(recording.copy(night = night, paused = true, pauseAgeMs = 0))
        watch.await<PhoneState> { it.session?.paused == true }

        watch.send(recording.copy(night = night, elapsedMs = 120_000, endedMs = 90_000))
        assertTrue(watch.await<Progress> { it.done }.done)
        waitFor { app.nights.findRunning() == null }
        val ended = app.nights.listNights().single { it.id == night }
        assertEquals(90_000L, ended.endedAtMs)
        val epochs = app.nights.readRecording(ended).epochs
        assertEquals(55f, epochs[1].heartRate)
        assertEquals(3, epochs.size)
    }

    @Test
    fun movesTheStartOfARunningNight() = connect { watch ->
        val clock = NightClock.startNow(app)
        val night = app.nights.startNight(clock, nap = false)
        NightService.send(app)
        waitFor { NightService.state.value != null }
        val recording =
            RecordingState("w${System.nanoTime()}", null, false, elapsedMs = 600_000, epochs = 20)
        watch.send(recording)
        assertEquals(night, watch.await<Progress>().night)

        val startedAtMs = checkNotNull(NightService.state.value).clock.startedAtMs
        assertTrue(clock.startedAtMs - startedAtMs in 580_000..620_000)
        assertEquals(startedAtMs, app.nights.findRunning()?.clock?.startedAtMs)
    }

    @Test
    fun waitsWhileTheWatchVibrates() = connect { watch ->
        choose(WatchAlarm.FIRST)
        val sound = ringOnTheSide()
        val ring = checkNotNull(watch.await<PhoneState> { it.ring?.soundsAtMs != null }.ring)
        watch.send(WatchStatus(vibratesFor = ring.moment))
        Thread.sleep(5_000)
        assertFalse(sound.isCompleted)

        // The watch dies, and the phone takes over at once.
        watch.close()
        runBlocking { withTimeout(2_000) { sound.await() } }
    }

    @Test
    fun soundsWhenTheWatchDoesNotAnswer() = connect { watch ->
        choose(WatchAlarm.FIRST)
        val sound = ringOnTheSide()
        assertNotNull(watch.await<PhoneState> { it.ring?.soundsAtMs != null })
        runBlocking { withTimeout(6_000) { sound.await() } }
        // The watch hears that the phone sounds now.
        assertNull(watch.await<PhoneState> { it.ring?.soundsAtMs == null }.ring?.soundsAtMs)
    }

    @Test
    fun soundsTogetherByDefault() = connect { watch ->
        choose(WatchAlarm.TOGETHER)
        val sound = ringOnTheSide()
        runBlocking { withTimeout(2_000) { sound.await() } }
        val ring: WatchRing? = watch.await<PhoneState> { it.ring != null }.ring
        assertNull(ring?.soundsAtMs)
    }

    /** Rings and returns the moment at which the phone would sound. */
    private fun ringOnTheSide(): Deferred<Unit> {
        val alarm = Alarm(time = LocalTime.NOON, enabled = false)
        alarms.save(alarm)
        alarms.test(alarm)
        val active = checkNotNull(alarms.state.value.current)
        return scope.async { link.awaitSound(active) }
    }

    private fun choose(alarm: WatchAlarm) = app.watch.settings.save(WatchChoice(alarm = alarm))

    private fun connect(test: (FakeWatch) -> Unit) =
        FakeWatch(link).use { watch ->
            watch.greet()
            test(watch)
        }

    private fun waitFor(holds: () -> Boolean) {
        val endNs = System.nanoTime() + SECONDS.toNanos(15)
        while (!holds()) {
            check(System.nanoTime() < endNs) { "It did not happen in time" }
            Thread.sleep(50)
        }
    }
}
