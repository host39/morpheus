package com.host39.morpheus.wear

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.protolayout.ActionBuilders.LaunchAction
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.Column
import com.host39.morpheus.link.AlarmAction
import com.host39.morpheus.link.Answer
import com.host39.morpheus.link.Hello
import com.host39.morpheus.link.Moment
import com.host39.morpheus.link.PhoneState
import com.host39.morpheus.link.Progress
import com.host39.morpheus.link.Readings
import com.host39.morpheus.link.RecordingState
import com.host39.morpheus.link.Session
import com.host39.morpheus.link.Upcoming
import com.host39.morpheus.link.WatchEpoch
import com.host39.morpheus.link.WatchEvent
import com.host39.morpheus.link.WatchEventKind
import com.host39.morpheus.link.WatchRing
import com.host39.morpheus.link.WatchStatus
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.wear.recording.WristRecording
import com.host39.morpheus.wear.tile.SleepTile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val WAIT_MS = 15_000L
/** The watch stores a batch every minute. */
private const val BATCH_SECONDS = 100L

/** The whole watch app with a phone that the test plays. */
@RunWith(AndroidJUnit4::class)
class WatchTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app = Wrist.app
    private lateinit var phone: FakePhone

    @Before
    fun startClean() {
        Wrist.allow(Permissions.first)
        app.connect = { listener -> FakePhone(listener).also { phone = it } }
        app.memory.hasAsked = true
        app.memory.follows = true
        app.memory.lastNight = null
        app.memory.plan = null
        app.recordings.list().forEach { app.recordings.delete(it.id) }
    }

    @After
    fun stop() {
        app.stopService(android.content.Intent(app, WatchService::class.java))
        waitFor { WatchService.state.value.tracking == null || !::phone.isInitialized }
    }

    @Test
    fun tileOpensTheAppAndRecordingWaitsForATap() {
        val layout = SleepTile.buildLayout(app, WatchState()) as Box
        val column = layout.contents.single() as Column
        val launch =
            column.contents
                .filterIsInstance<Box>()
                .mapNotNull { it.modifiers?.clickable?.onClick as? LaunchAction }
                .single()
        val action = checkNotNull(launch.androidActivity)
        assertTrue(action.keyToExtraMapping.isEmpty())

        ActivityScenario.launch<MainActivity>(
                Intent().setClassName(action.packageName, action.className),
            )
            .use {
                waitFor { ::phone.isInitialized }
                waitForText("Start Sleep")
                assertNull(WatchService.state.value.tracking)
                assertTrue(app.recordings.list().isEmpty())

                press("Start Sleep")
                waitForText("Pause")
                assertNotNull(WatchService.state.value.tracking)

                press("Stop")
                waitForText("Start Sleep")
            }
    }

    @Test
    fun recordsANightWithThePhone() = launch {
        phone.connect()
        val hello = phone.await { it is Hello } as Hello
        assertTrue(hello.signals.motion)
        val nowMs = System.currentTimeMillis()
        phone.send(PhoneState(nowMs, upcoming = Upcoming(nowMs + 3_600_000, "Work", 30, true)))
        waitForText("Phone Connected")
        Wrist.takeScreenshot("home")

        press("Start Sleep")
        waitForText("Pause")
        val started = phone.await { it is RecordingState } as RecordingState
        assertNull(started.endedMs)
        phone.send(PhoneState(nowMs, Session("n", nap = false)))
        phone.send(Progress(started.id, "n", epochs = 0))
        val batch = phone.await(BATCH_SECONDS) { it is Readings } as Readings
        assertEquals(0, batch.first)
        assertNotNull(batch.epochs.first().mean)
        Wrist.takeScreenshot("tracking")

        press("Pause")
        waitForText("Resume")
        phone.await { it is RecordingState && it.paused }
        // The phone resumes it.
        phone.send(PhoneState(nowMs, Session("n", nap = false, paused = false, pauseAgeMs = 0)))
        waitForText("Pause")

        press("Stop")
        val ended = phone.await { it is RecordingState && it.endedMs != null } as RecordingState
        assertEquals("n", ended.night)
        waitForText("Start Sleep")
        // It stays on the watch until the phone has all of it.
        assertEquals(1, app.recordings.list().size)
        phone.send(PhoneState(nowMs, Session("n", nap = false)))
        phone.send(Progress(ended.id, "n", ended.epochs, done = true))
        waitFor { app.recordings.list().isEmpty() }
        assertNull(WatchService.state.value.tracking)
    }

    @Test
    fun followsANightOfThePhone() = launch {
        phone.connect()
        phone.send(PhoneState(System.currentTimeMillis(), Session("n", nap = true)))
        waitForText("Recording")
        assertEquals("n", app.recordings.list().single().night)

        phone.disconnect()
        waitForText("Phone Away")
        // The phone ended the night in the meantime.
        phone.connect()
        phone.send(PhoneState(System.currentTimeMillis()))
        waitForText("Start Sleep")
        assertNotNull(app.recordings.list().single().endedMs)
    }

    @Test
    fun keepsRecordingMotionAtLowBattery() {
        try {
            Wrist.battery("unplug")
            Wrist.battery("set level 5")
            waitFor {
                val battery =
                    app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) == 5 &&
                    battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) == 0
            }
            launch {
                phone.connect()
                phone.send(PhoneState(System.currentTimeMillis(), Session("n", nap = false)))
                waitForText("Low Battery, No Heart Rate")
                val started = phone.await { it is RecordingState } as RecordingState
                phone.send(Progress(started.id, "n", epochs = 0))
                val batch = phone.await(BATCH_SECONDS) { it is Readings } as Readings
                assertTrue(batch.epochs.any { it.mean != null })
                assertTrue(batch.epochs.all { it.heartRate == null })

                press("Stop")
                val ended = phone.await { it is RecordingState && it.endedMs != null }
                assertEquals(started.id, (ended as RecordingState).id)
                val recording = app.recordings.list().single()
                assertEquals(5, recording.batteryStart)
                assertEquals(5, recording.batteryEnd)
            }
        } finally {
            Wrist.battery("reset")
        }
    }

    @Test
    fun replaysBufferedReadingsAfterReconnecting() {
        val clock = NightClock.startNow(app, elapsedMs = 90_000)
        val recording =
            WristRecording(
                id = "offline-recording",
                nap = false,
                startedAtMs = clock.startedAtMs,
                startElapsedMs = clock.startElapsedMs,
                bootCount = clock.bootCount,
                night = "night",
                endedMs = 90_000,
            )
        val first = Readings(recording.id, 0, listOf(WatchEpoch(0.1f, 0.2f, 60f)), emptyList())
        val second =
            Readings(
                recording.id,
                1,
                listOf(WatchEpoch(), WatchEpoch(0.3f, 0.4f, 63f)),
                listOf(
                    WatchEvent(30_000, WatchEventKind.WATCH_REMOVED),
                    WatchEvent(60_000, WatchEventKind.WATCH_WORN),
                ),
            )
        app.recordings.save(recording)
        val buffered = app.recordings.append(app.recordings.append(recording, first), second)
        val progress = Progress(recording.id, recording.night, epochs = 0)
        val firstReceived = progress.copy(epochs = first.epochs.size)

        launch {
            phone.connect()
            phone.send(PhoneState(System.currentTimeMillis()))
            waitForText("Phone Connected")
            val announced = phone.await { it is RecordingState } as RecordingState
            assertEquals(recording.id, announced.id)
            assertEquals(recording.night, announced.night)
            assertEquals(recording.endedMs, announced.endedMs)
            assertEquals(3, announced.epochs)

            phone.send(progress)
            assertEquals(first, phone.await { it is Readings })
            phone.send(firstReceived)
            assertEquals(second, phone.await { it is Readings })

            // The connection drops before the phone acknowledges the second batch.
            phone.disconnect()
            waitForText("Phone Not Connected")
            assertEquals(buffered, app.recordings.list().single())
            phone.connect()
            phone.send(PhoneState(System.currentTimeMillis()))
            waitForText("Phone Connected")
            val reannounced = phone.await { it is RecordingState } as RecordingState
            assertEquals(announced.copy(elapsedMs = reannounced.elapsedMs), reannounced)
            phone.send(firstReceived)
            assertEquals(second, phone.await { it is Readings })

            // Reporting receipt of all epochs does not delete the recording until completion.
            val allReceived = progress.copy(epochs = buffered.epochs)
            phone.send(allReceived)
            val complete = phone.await { it is RecordingState } as RecordingState
            assertEquals(announced.copy(elapsedMs = complete.elapsedMs), complete)
            assertEquals(buffered, app.recordings.list().single())
            phone.send(allReceived.copy(done = true))
            waitFor { app.recordings.list().isEmpty() }
        }
    }

    @Test
    fun vibratesAndAsksThePhone() = launch {
        phone.connect()
        val nowMs = System.currentTimeMillis()
        val ring =
            WatchRing(
                Moment("r", asks = false, snoozes = 1, checks = 0),
                "Work",
                snoozeMinutes = 9,
                snoozesLeft = 1,
                solveToSnooze = false,
                solveToDismiss = true,
                soundsAtMs = nowMs + 60_000,
            )
        phone.send(PhoneState(nowMs, ring = ring))
        waitForText("Snooze · 1 Left")
        compose.onNodeWithText("Solve The Challenge On Your Phone To Dismiss").assertIsDisplayed()
        compose.onNodeWithText("Phone Sounds At", substring = true).assertIsDisplayed()
        Wrist.takeScreenshot("alarm")
        press("Snooze · 1 Left")
        val action = phone.await { it is AlarmAction } as AlarmAction
        assertEquals(AlarmAction(ring.moment, Answer.SNOOZE), action)
        // Only the phone ends it.
        assertNotNull(WatchService.state.value.alarm.current)

        phone.disconnect()
        waitForText("Stop Vibrating")
        Wrist.takeScreenshot("alarm-alone")
        press("Stop Vibrating")
        waitForText("Start Sleep")
    }

    @Test
    fun vibratesAloneAtTheTimeOfTheAlarm() = launch {
        phone.connect()
        val nowMs = System.currentTimeMillis()
        phone.send(PhoneState(nowMs, upcoming = Upcoming(nowMs + 5_000, "Work", vibrates = true)))
        waitFor { app.memory.plan != null }
        phone.disconnect()
        waitForText("Stop Vibrating")
        phone.connect()
        // The phone has been stopped already.
        phone.send(PhoneState(System.currentTimeMillis()))
        waitForText("Start Sleep")
        val status = phone.await { it is WatchStatus } as WatchStatus
        assertNull(status.vibratesFor)
    }

    @Test
    fun showsItsSettings() = launch {
        compose.onNodeWithText("Follow The Phone").performScrollTo()
        Wrist.takeScreenshot("settings")
        compose.onNodeWithText("Follow The Phone").performClick()
        waitFor { !app.memory.follows }
    }

    private fun launch(test: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor { ::phone.isInitialized }
            test()
        }
    }

    private fun press(text: String) = compose.onNode(hasText(text)).performClick()

    private fun waitForText(text: String) =
        compose.waitUntil(WAIT_MS) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }

    private fun waitFor(holds: () -> Boolean) = compose.waitUntil(WAIT_MS, holds)
}
