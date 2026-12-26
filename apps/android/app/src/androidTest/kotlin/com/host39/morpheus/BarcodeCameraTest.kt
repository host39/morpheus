package com.host39.morpheus

import android.Manifest
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.alarm.ChallengeKind
import com.host39.morpheus.alarm.ChallengeUse
import com.host39.morpheus.alarm.Outcome
import com.host39.morpheus.alarm.Phase
import com.host39.morpheus.alarm.Ring
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val CAMERA_CODE = "morpheus-wake-test"
private const val WAIT_MS = 30_000L

/** Uses the QR in fixtures/barcode-dismissal.png, inset to fit the emulator's camera crop. */
@RunWith(AndroidJUnit4::class)
class BarcodeCameraTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val alarms = Phone.app.alarms

    @Test
    fun rejectsADifferentCodeAndDismissesWithTheConfiguredCode() {
        Phone.allowNotifications()
        Phone.unlock()
        InstrumentationRegistry.getInstrumentation()
            .uiAutomation
            .grantRuntimePermission(Phone.app.packageName, Manifest.permission.CAMERA)
        val alarm =
            Alarm(
                time = LocalTime.NOON,
                enabled = false,
                challengeUse = ChallengeUse.DISMISS,
                challenge = ChallengeKind.BARCODE,
                barcode = "different-wake-code",
            )

        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                val wrong = scanToDismiss(alarm)
                try {
                    waitFor("Scan Your Code")
                    waitFor("That Is Another Code")
                } catch (timeout: ComposeTimeoutException) {
                    Phone.takeScreenshot("barcode-camera-reject-timeout")
                    throw timeout
                }
                assertEquals(wrong.id, alarms.state.value.current?.ring?.id)
                assertEquals(Phase.RINGING, alarms.state.value.current?.ring?.phase)
                alarms.stop(wrong)
                compose.waitUntil(WAIT_MS) {
                    compose.onAllNodesWithText("Scan Your Code").fetchSemanticsNodes().isEmpty()
                }

                val correct = scanToDismiss(alarm.copy(barcode = CAMERA_CODE))
                try {
                    compose.waitUntil(WAIT_MS) { alarms.state.value.current == null }
                } catch (timeout: ComposeTimeoutException) {
                    Phone.takeScreenshot("barcode-camera-dismiss-timeout")
                    throw timeout
                }
                val dismissed =
                    alarms.listRings(correct.startedAtMs, Long.MAX_VALUE).single {
                        it.id == correct.id
                    }
                assertEquals(Outcome.DISMISSED, dismissed.outcome)
            }
        } finally {
            alarms.state.value.rings
                .filter { it.alarm.id == alarm.id }
                .forEach { alarms.stop(it.ring) }
            alarms.delete(alarm)
        }
    }

    private fun scanToDismiss(alarm: Alarm): Ring {
        alarms.save(alarm)
        alarms.test(alarm)
        val ring = checkNotNull(alarms.state.value.current).ring
        waitFor("Solve To Dismiss")
        compose.onNodeWithText("Solve To Dismiss").performClick()
        return ring
    }

    private fun waitFor(text: String) {
        compose.waitUntil(WAIT_MS) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
