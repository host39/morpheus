package com.host39.morpheus

import android.media.AudioAttributes
import android.media.AudioManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.alarm.ChallengeKind
import com.host39.morpheus.alarm.ChallengeUse
import com.host39.morpheus.alarm.Outcome
import com.host39.morpheus.alarm.PROBLEM_COUNT
import com.host39.morpheus.alarm.Phase
import com.host39.morpheus.alarm.Ring
import com.host39.morpheus.lullaby.LullabyService
import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val WAIT_MS = 15_000L
/** Alarms ring on the full minute. */
private const val RING_MS = 80_000L

/** Rings the real alarm of the app. */
@RunWith(AndroidJUnit4::class)
class RingTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val alarms = Phone.app.alarms
    private val startedAtMs = System.currentTimeMillis()

    @Before
    @After
    fun startClean() {
        Phone.setDarkTheme(true)
        Phone.allowNotifications()
        Phone.unlock()
        alarms.state.value.rings.forEach { alarms.stop(it.ring) }
        alarms.state.value.alarms.forEach { alarms.delete(it.alarm) }
    }

    @Test
    fun makesAnAlarm() {
        alarms.save(
            Alarm(
                time = LocalTime.of(5, 15),
                label = "Airport",
                snoozeLimit = 0,
                challengeUse = ChallengeUse.BOTH,
                checkAfterMinutes = 5,
            ),
        )
        ActivityScenario.launch(MainActivity::class.java).use {
            press("Alarms")
            press("New Alarm")
            waitFor("Rings Once")
            compose.onNodeWithContentDescription("Time Earlier").performClick()
            for (day in listOf("Monday", "Tuesday", "Wednesday")) {
                compose.onNodeWithContentDescription(day).performClick()
            }
            compose.onNodeWithContentDescription("Smart Wake").performScrollTo().performClick()
            takeScreenshot("alarm-edit")
            compose
                .onNodeWithContentDescription("Needed For Dismiss")
                .performScrollTo()
                .performClick()
            compose
                .onNodeWithContentDescription("Difficulty Medium")
                .performScrollTo()
                .performClick()
            takeScreenshot("alarm-edit-challenge")
            compose.onNodeWithText("Practice Now").performScrollTo().performClick()
            waitFor("Problem 1 Of 3")
            takeScreenshot("challenge-practice")
            press("End Practice")
            compose.onNodeWithContentDescription("Task Memory").performScrollTo().performClick()
            compose.onNodeWithText("Practice Now").performScrollTo().performClick()
            waitFor("Watch")
            waitFor("Repeat")
            takeScreenshot("challenge-memory")
            press("End Practice")
            compose.onNodeWithText("Vibrate").performScrollTo()
            takeScreenshot("alarm-edit-sound")
            press("Save")
            waitFor("Mon To Wed")
            takeScreenshot("alarms")
            press("Tonight")
            waitFor("Bed By")
            takeScreenshot("tonight-alarm")
            compose
                .onNodeWithText("Bedtime Check", substring = true)
                .performScrollTo()
                .performClick()
            waitFor("Do Not Disturb")
            takeScreenshot("bedtime-check")
        }
        val alarm = alarms.state.value.alarms.last().alarm
        assertEquals(LocalTime.of(6, 55), alarm.time)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY), alarm.days)
        assertEquals(30, alarm.smartMinutes)
        assertEquals(ChallengeUse.DISMISS, alarm.challengeUse)
        assertEquals(ChallengeKind.MEMORY, alarm.challenge)
    }

    @Test
    fun ringsUntilTheChallengeIsSolved() {
        val next = LocalTime.now().plusSeconds(75)
        alarms.save(
            Alarm(
                time = LocalTime.of(next.hour, next.minute),
                label = "Work",
                snoozeLimit = 2,
                challengeUse = ChallengeUse.DISMISS,
                checkAfterMinutes = 3,
            ),
        )
        Phone.turnScreenOff()
        waitFor("Solve To Dismiss", RING_MS)
        takeScreenshot("ringing")
        repeat(2) {
            waitFor("Snooze 9 Min")
            press("Snooze 9 Min")
            compose.waitUntil(WAIT_MS) { currentPhase() == Phase.SILENT }
            // End the snooze now instead of waiting nine minutes.
            alarms.ringNow(alarms.state.value.rings.single().ring)
        }
        waitFor("No Snoozes Left")
        compose.onNodeWithText("Snooze 9 Min").assertDoesNotExist()
        takeScreenshot("ringing-no-snooze")
        press("Solve To Dismiss")
        waitFor("Problem 1 Of 3")
        press("Check")
        waitFor("Not Quite, Try Again")
        takeScreenshot("challenge")
        repeat(PROBLEM_COUNT) { solve(it + 1) }
        compose.waitUntil(WAIT_MS) { currentPhase() == Phase.RESTING }
        Phone.unlock()

        ActivityScenario.launch(MainActivity::class.java).use {
            press("Alarms")
            waitFor("I'm Awake")
            takeScreenshot("alarms-check")
            press("I'm Awake")
            compose.waitUntil(WAIT_MS) { currentPhase() == null }
        }
        val ring = lastRing()
        assertEquals(Outcome.DISMISSED, ring.outcome)
        assertEquals(2, ring.snoozes)
        assertTrue(ring.startedAtMs - ring.scheduledAtMs in 0..5_000)
    }

    @Test
    fun offersProblemsWithoutTheCamera() {
        alarms.save(
            Alarm(
                time = LocalTime.of(3, 0),
                enabled = false,
                challengeUse = ChallengeUse.DISMISS,
                challenge = ChallengeKind.BARCODE,
                barcode = "4006381333931",
            ),
        )
        alarms.test(alarms.state.value.alarms.single().alarm)
        press("Solve To Dismiss")
        waitFor("Scan Your Code")
        takeScreenshot("challenge-barcode")
        press("Solve Problems Instead")
        repeat(PROBLEM_COUNT) { solve(it + 1) }
        compose.waitUntil(WAIT_MS) { currentPhase() == null }

        assertEquals(Outcome.DISMISSED, lastRing().outcome)
    }

    @Test
    fun anAlarmStopsTheLullabyAndKeepsItsOwnVolume() {
        val audio = Phone.app.getSystemService(AudioManager::class.java)
        val alarmVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        val alarm = Alarm(time = LocalTime.of(3, 0), enabled = false, riseSeconds = 0)
        fun plays(usage: Int) =
            audio.activePlaybackConfigurations.any {
                it.audioAttributes.usage == usage
            }
        alarms.save(alarm)

        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { LullabyService.play(it) }
                compose.waitUntil(WAIT_MS) {
                    LullabyService.state.value != null && plays(AudioAttributes.USAGE_MEDIA)
                }

                alarms.test(alarm)
                compose.waitUntil(WAIT_MS) {
                    currentPhase() == Phase.RINGING && LullabyService.state.value == null
                }
                compose.waitUntil(WAIT_MS) { plays(AudioAttributes.USAGE_ALARM) }
                assertEquals(alarmVolume, audio.getStreamVolume(AudioManager.STREAM_ALARM))
            }
        } finally {
            LullabyService.stop(Phone.app)
        }
    }

    @Test
    fun stopsInAnEmergency() {
        alarms.save(
            Alarm(time = LocalTime.of(3, 0), enabled = false, challengeUse = ChallengeUse.BOTH),
        )
        alarms.test(alarms.state.value.alarms.single().alarm)
        press("Emergency Stop")
        waitFor("Stops In", substring = true)
        compose.waitUntil(WAIT_MS) { currentPhase() == null }

        assertEquals(Outcome.STOPPED, lastRing().outcome)
    }

    private fun lastRing(): Ring = alarms.listRings(startedAtMs, Long.MAX_VALUE).single()

    private fun currentPhase(): Phase? = alarms.state.value.rings.singleOrNull()?.ring?.phase

    private fun solve(problem: Int) {
        waitFor("Problem $problem Of 3")
        val text =
            compose
                .onNode(hasText(" + ", substring = true))
                .fetchSemanticsNode()
                .config[SemanticsProperties.Text]
                .single()
                .text
        val answer = text.split(" + ").sumOf(String::toInt)
        "$answer".forEach { compose.onNodeWithContentDescription("$it").performClick() }
        press("Check")
    }

    private fun takeScreenshot(name: String) {
        compose.waitForIdle()
        Phone.takeScreenshot(name)
    }

    private fun press(text: String) {
        waitFor(text)
        compose.onNodeWithText(text).performClick()
    }

    private fun waitFor(text: String, timeoutMs: Long = WAIT_MS, substring: Boolean = false) {
        compose.waitUntil(timeoutMs) {
            compose
                .onAllNodes(hasText(text, substring))
                .fetchSemanticsNodes(atLeastOneRootRequired = false)
                .isNotEmpty()
        }
    }
}
