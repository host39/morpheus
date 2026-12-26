package com.host39.morpheus

import android.media.AudioManager
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.alarm.ChallengeUse
import com.host39.morpheus.alarm.Phase
import com.host39.morpheus.alarm.RingActivity
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val WAIT_MS = 15_000L

@RunWith(AndroidJUnit4::class)
class AlarmChallengeInterruptionTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = Phone.app
    private val alarms = app.alarms

    @Test
    fun keepsTheUsedSnoozeWhenTheChallengeIsInterrupted() {
        Phone.allowNotifications()
        Phone.unlock()
        val audio = app.getSystemService(AudioManager::class.java)
        val originalVolumes =
            listOf(AudioManager.STREAM_ALARM, AudioManager.STREAM_MUSIC)
                .associateWith(audio::getStreamVolume)
        val alarm =
            Alarm(
                time = LocalTime.NOON,
                enabled = false,
                snoozeLimit = 1,
                challengeUse = ChallengeUse.DISMISS,
            )

        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                alarms.save(alarm)
                alarms.test(alarm)
                val ringId = checkNotNull(alarms.state.value.current).ring.id
                waitFor("Snooze 9 Min")
                compose.onNodeWithText("Snooze 9 Min").performClick()
                compose.waitUntil(WAIT_MS) { alarms.state.value.current == null }
                val snoozed = alarms.state.value.rings.single { it.ring.id == ringId }.ring
                assertEquals(Phase.SILENT, snoozed.phase)
                assertEquals(1, snoozed.snoozes)
                // End the silence without waiting another nine minutes.
                alarms.ringNow(snoozed)
                waitFor("No Snoozes Left")
                compose.onNodeWithText("Solve To Dismiss").performClick()
                waitFor("Problem 1 Of 3")

                val oldActivity = checkNotNull(resumedAlarm())
                instrumentation.runOnMainSync { oldActivity.recreate() }
                compose.waitUntil(WAIT_MS) { resumedAlarm()?.let { it !== oldActivity } == true }
                waitFor("Problem 1 Of 3")
                assertStillRinging(ringId)

                for (key in listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN)) {
                    instrumentation.sendKeyDownUpSync(key)
                    waitFor("Problem 1 Of 3")
                    assertStillRinging(ringId)
                }

                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                waitFor("No Snoozes Left")
                compose.onNodeWithText("Snooze 9 Min").assertDoesNotExist()
                assertStillRinging(ringId)
            }
        } finally {
            try {
                alarms.state.value.rings
                    .filter { it.alarm.id == alarm.id }
                    .forEach { alarms.stop(it.ring) }
                alarms.delete(alarm)
            } finally {
                originalVolumes.forEach { (stream, initial) ->
                    if (audio.getStreamVolume(stream) != initial)
                        audio.setStreamVolume(stream, initial, 0)
                }
            }
        }
    }

    private fun assertStillRinging(ringId: String) {
        val ring = checkNotNull(alarms.state.value.current).ring
        assertEquals(ringId, ring.id)
        assertEquals(Phase.RINGING, ring.phase)
        assertEquals(1, ring.snoozes)
        assertNull(ring.outcome)
    }

    private fun resumedAlarm(): RingActivity? {
        var activity: RingActivity? = null
        instrumentation.runOnMainSync {
            activity =
                ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<RingActivity>()
                    .singleOrNull()
        }
        return activity
    }

    private fun waitFor(text: String) {
        compose.waitUntil(WAIT_MS) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
