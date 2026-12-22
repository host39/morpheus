package com.host39.morpheus.sensortest

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.FileInputStream
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val WAIT_MS = 10_000L
/** Longer than the time between two saves. */
private const val TEST_MS = 35_000L

@RunWith(AndroidJUnit4::class)
class SensorTestTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun recordsRawReadings() {
        instrumentation.uiAutomation
            .executeShellCommand(
                "pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS",
            )
            .use { FileInputStream(it.fileDescriptor).readBytes() }
        ActivityScenario.launch(TestActivity::class.java).use {
            click("Start Test")
            waitFor("Stop")
            Thread.sleep(TEST_MS)
            click("Stop")
            waitFor("Save The Readings")
        }

        val progress = checkNotNull(TestProgress.load(context))
        assertEquals(0, progress.restarts)
        assertTrue("${progress.samples} samples", progress.samples > 100)
        val lines =
            GZIPInputStream(TestLog.find(context).inputStream()).bufferedReader().readLines()
        assertTrue(lines.count { it.startsWith("motion,") } > 100)
        assertEquals(1, lines.count { it.startsWith("end,") })
    }

    private fun click(text: String) {
        waitFor(text)
        compose.onNodeWithText(text).performScrollTo().performClick()
    }

    private fun waitFor(text: String) {
        compose.waitUntil(WAIT_MS) {
            compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
