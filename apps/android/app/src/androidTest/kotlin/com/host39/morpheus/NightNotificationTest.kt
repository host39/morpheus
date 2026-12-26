package com.host39.morpheus

import android.app.NotificationManager
import android.app.PendingIntent
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.domain.NightEventKind
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.recording.NightService
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val WAIT_MS = 10_000L

@RunWith(AndroidJUnit4::class)
class NightNotificationTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app = Phone.app
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)

    @Test
    fun recordsMotionAndUsesNotificationActionsWithTheScreenOff() {
        val preferences = app.settings.preferences.value
        var id: String? = null
        Phone.allowNotifications()
        Phone.unlock()
        app.settings.save(Preferences())
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                compose.waitUntil(WAIT_MS) {
                    compose.onAllNodesWithText("Start Sleep").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Start Sleep").performClick()
                compose.waitUntil(WAIT_MS) { NightService.state.value != null }
                id = checkNotNull(app.nights.findRunning()).id
                assertFalse(checkNotNull(NightService.state.value).listens)

                try {
                    Phone.turnScreenOff()
                    compose.waitUntil(WAIT_MS) { !power.isInteractive }
                    // This leaves a complete 30-second epoch plus time for display shutdown.
                    SystemClock.sleep(40_000)
                    assertFalse(power.isInteractive)

                    action("Pause").send()
                    compose.waitUntil(WAIT_MS) { NightService.state.value?.paused == true }
                    action("Resume").send()
                    compose.waitUntil(WAIT_MS) { NightService.state.value?.paused == false }
                    action("Stop").send()
                    compose.waitUntil(WAIT_MS) {
                        NightService.state.value == null && app.nights.findRunning() == null
                    }
                    val night = app.nights.listNights().single { it.id == id }
                    val recording = app.nights.readRecording(night)
                    assertTrue(recording.epochs.any { it.movement != null })
                    assertEquals(
                        listOf(NightEventKind.PAUSED, NightEventKind.RESUMED),
                        recording.events
                            .map { it.kind }
                            .filter {
                                it == NightEventKind.PAUSED || it == NightEventKind.RESUMED
                            },
                    )
                } finally {
                    Phone.unlock()
                    if (app.nights.findRunning()?.id == id && id != null) {
                        scenario.onActivity { NightService.send(it, NightService.STOP) }
                        compose.waitUntil(WAIT_MS) { app.nights.findRunning() == null }
                    }
                }
            }
        } finally {
            id?.let { app.nights.deleteNight(it) }
            app.settings.save(preferences)
        }
    }

    @Test
    fun keepsTheEveningDateWhenAScreenOffRecordingCrossesMidnight() = withOfflineRecording {
        val previous = app.settings.preferences.value
        val midnight = LocalDate.of(2026, 1, 16).atStartOfDay(ZoneId.systemDefault())
        val started = midnight.minusSeconds(20)
        Phone.allowNotifications()
        Phone.unlock()
        app.settings.save(Preferences())
        // Move only the night’s saved start time. Real sensor samples still use the boot clock.
        val clock = NightClock.startNow(app).copy(startedAtMs = started.toInstant().toEpochMilli())
        val id = app.nights.startNight(clock, nap = false)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                try {
                    scenario.onActivity { NightService.send(it) }
                    compose.waitUntil(WAIT_MS) { NightService.state.value?.clock == clock }
                    assertFalse(checkNotNull(NightService.state.value).listens)
                    Phone.turnScreenOff()
                    compose.waitUntil(WAIT_MS) { !power.isInteractive }
                    SystemClock.sleep(40_000)
                    assertFalse(power.isInteractive)

                    action("Stop").send()
                    compose.waitUntil(WAIT_MS) {
                        NightService.state.value == null && app.nights.findRunning() == null
                    }
                    val night = app.nights.listNights().single { it.id == id }
                    val duration = checkNotNull(night.endedAtMs)
                    assertEquals(clock.startedAtMs, night.startedAtMs)
                    assertEquals(started.toLocalDate(), night.day)
                    assertEquals(midnight.toLocalDate(), night.localTime(duration).toLocalDate())
                    assertTrue(duration in 40_000L..120_000L)
                    assertNotNull(app.nights.readRecording(night).epochs.first().movement)
                } finally {
                    Phone.unlock()
                    if (app.nights.findRunning()?.id == id) {
                        scenario.onActivity { NightService.send(it, NightService.STOP) }
                        compose.waitUntil(WAIT_MS) { app.nights.findRunning() == null }
                    }
                }
            }
        } finally {
            app.nights.deleteNight(id)
            app.settings.save(previous)
        }
    }

    private fun action(title: String): PendingIntent {
        var selected: PendingIntent? = null
        compose.waitUntil(WAIT_MS) {
            selected =
                notifications.activeNotifications
                    .singleOrNull { it.notification.channelId == "tracking" }
                    ?.notification
                    ?.actions
                    ?.singleOrNull { it.title.toString() == title }
                    ?.actionIntent
            selected != null
        }
        return checkNotNull(selected)
    }
}
