package com.host39.morpheus

import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.core.net.toUri
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.domain.NightSource
import com.host39.morpheus.link.WatchStatus
import com.host39.morpheus.lullaby.LullabyService
import com.host39.morpheus.night.Accent
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.night.Review
import com.host39.morpheus.night.Tag
import com.host39.morpheus.night.Theme
import com.host39.morpheus.recording.NightService
import com.host39.morpheus.sync.exportLibrary
import com.host39.morpheus.watch.WatchChoice
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val WAIT_MS = 10_000L
/** Longer than one epoch. */
private const val RECORDING_MS = 40_000L
/** How the date picker names a day to a screen reader. */
private val PICKER_DAY = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.US)

@RunWith(AndroidJUnit4::class)
class AppTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val store = Phone.app.nights

    @Before
    @After
    fun startClean() {
        Phone.setDarkTheme(true)
        Phone.allowNotifications()
        store.listNights().forEach { store.deleteNight(it.id) }
        Phone.app.settings.save(Preferences())
        Phone.app.watch.settings.save(WatchChoice())
    }

    @Test
    fun recordsANightFromStartToReport() {
        launch {
            takeScreenshot("tonight-empty")
            press("Start Sleep")
            waitFor("Pause")
            takeScreenshot("tracking")
            Thread.sleep(RECORDING_MS)
            press("Pause")
            waitFor("Resume")
            press("Resume")
            waitFor("Pause")
            press("Stop")
            waitFor("Review And Correct")

            assertEquals(null, NightService.state.value)
            val recording = store.readRecording(store.listNights().single())
            assertNotNull(recording.epochs.first().movement)
        }
    }

    @Test
    fun recordsANapFromThePhone() = withOfflineRecording { offline ->
        launch {
            press("Nap")
            waitFor("Pause")
            assertEquals(true, NightService.state.value?.nap)
            if (offline) {
                assertFalse(checkNotNull(NightService.state.value).listens)
                val power = Phone.app.getSystemService(PowerManager::class.java)
                try {
                    Phone.turnScreenOff()
                    compose.waitUntil(WAIT_MS) { !power.isInteractive }
                    SystemClock.sleep(RECORDING_MS)
                    assertFalse(power.isInteractive)
                } finally {
                    Phone.unlock()
                }
            }

            press("Stop")
            waitFor("Review And Correct")

            val nap = store.listNights().single()
            assertTrue(nap.nap)
            assertEquals(NightSource.RECORDED, nap.source)
            assertEquals(nap.localTime(0).toLocalDate(), nap.day)
            assertNotNull(nap.endedAtMs)
            assertNull(NightService.state.value)
            if (offline) assertTrue(store.readRecording(nap).epochs.any { it.movement != null })
        }
    }

    @Test
    fun listensWhileTracking() {
        Phone.allowMicrophone()
        launch {
            compose
                .onNodeWithContentDescription("Listen For Snoring")
                .performScrollTo()
                .performClick()
            takeScreenshot("tonight-listening")
            press("Start Sleep")
            waitFor("Sound")
            Thread.sleep(RECORDING_MS)
            press("Stop")
            waitFor("Review And Correct")

            // The microphone of the emulator may deliver nothing, which has to stay unknown.
            val recording = store.readRecording(store.listNights().single())
            assertNotNull(recording.epochs.first().movement)
        }
    }

    @Test
    fun playsALullabyWhileTracking() {
        launch {
            scrollAndPress("Lullaby")
            waitFor("Fade Out Over")
            compose.onNodeWithContentDescription("Sound Night Sea").performClick()
            takeScreenshot("lullabies")
            press("Play Now")
            waitFor("Stop Playing")
            press("Stop Playing")
            waitFor("Play Now")
            press("Use Tonight")
            waitFor("Lullaby · Night Sea")
            press("Start Sleep")
            waitFor("Stop Night Sea")
            takeScreenshot("tracking-lullaby")
            press("Stop Night Sea")
            compose.waitUntil(WAIT_MS) { LullabyService.state.value == null }
            press("Stop")
            waitFor("Efficiency")
        }
    }

    @Test
    fun showsAndCorrectsANight() {
        for (day in 1L..7L) store.addSampleNight(day, startMinute = 5 + (day * 7 % 20).toInt())
        launch {
            waitFor("Last Night")
            takeScreenshot("tonight")
            press("Nights")
            takeScreenshot("nights")
            press("Tonight")
            scrollAndPress("Last Night")
            waitFor("Regularity")
            takeScreenshot("night-score")

            val hypnogram = compose.onNodeWithContentDescription("Hypnogram", substring = true)
            hypnogram.performScrollTo().performTouchInput { click() }
            // Every graph names the moment that was touched in one of them.
            assertEquals(
                2,
                compose.onAllNodesWithText("% Sure", substring = true).fetchSemanticsNodes().size,
            )
            assertEquals(
                1,
                compose
                    .onAllNodesWithText("% Movement", substring = true)
                    .fetchSemanticsNodes()
                    .size,
            )
            compose.onNodeWithText("Phases").performScrollTo()
            takeScreenshot("night-stages")
            compose
                .onNodeWithContentDescription("Light through the night", substring = true)
                .performScrollTo()
            takeScreenshot("night-measured")
            compose
                .onNodeWithContentDescription("Noise through the night", substring = true)
                .performScrollTo()
            waitFor("Coughing", substring = true)
            compose.onNodeWithText("Snoring").performScrollTo()
            takeScreenshot("night-sounds")

            compose.onNodeWithText("Workout").performScrollTo()
            press("Workout")
            compose.onNodeWithText("Review And Correct").performScrollTo()
            takeScreenshot("night-review")
            press("Review And Correct")
            waitFor("Into Bed")
            takeScreenshot("correction")
            compose.onNodeWithContentDescription("Into Bed Earlier Or Less").performClick()
            waitFor("Edited")
            press("Save")
            compose.waitUntil(WAIT_MS) {
                store.listNights().first().review.correction.intoBedMs == -300_000L
            }
            assertEquals(
                setOf("Workout"),
                store.listNights().first().review.tags.map { it.label }.toSet(),
            )
        }
    }

    @Test
    fun showsTheLightTheme() {
        Phone.setDarkTheme(false)
        for (day in 1L..6L) store.addSampleNight(day)
        launch {
            waitFor("Last Night")
            takeScreenshot("light-tonight")
            scrollAndPress("Last Night")
            waitFor("Regularity")
            takeScreenshot("light-night-score")
            compose
                .onNodeWithContentDescription("Movement through the night", substring = true)
                .performScrollTo()
            takeScreenshot("light-night-graphs")
        }
    }

    @Test
    fun comparesNights() {
        val ids =
            (1L..12L)
                .filter { it != 4L }
                .associateWith { store.addSampleNight(it, startMinute = (it * 17 % 45).toInt()) }
        val shown = ids.getValue(7)
        val tagged = store.listNights()[2]
        store.saveReview(tagged.id, Review(tags = setOf(Tag.ALCOHOL)))
        launch {
            press("Trends")
            waitFor("Averages of 6 Nights")
            takeScreenshot("trends")
            compose
                .onNodeWithContentDescription("Sleep Per Day for 6 of 7 days", substring = true)
                .performScrollTo()
                .performTouchInput { click() }
            compose.onNodeWithText("Bedtime").performScrollTo().performClick()
            waitFor("In Bed")
            compose.onNodeWithText("Efficiency").performScrollTo().performClick()
            compose
                .onNodeWithContentDescription("Efficiency for", substring = true)
                .performScrollTo()
            takeScreenshot("trends-charts")
            // The tags scroll sideways themselves, so this goes to the row above them.
            compose.onNodeWithText("Week").performScrollTo()
            press("Alcohol")
            waitFor("Averages of 1 Night")
            press("Alcohol")
            press("30 Days")
            waitFor("Averages of 11 Nights")
            compose
                .onNodeWithContentDescription("Efficiency for", substring = true)
                .performScrollTo()
            takeScreenshot("trends-month")

            compose.onNodeWithText("Week").performScrollTo()
            press("Week")
            press("Custom")
            waitFor("Custom Range")
            takeScreenshot("trends-range")
            // Picked as the first and the last day.
            val weekAgo = LocalDate.now().minusDays(7).format(PICKER_DAY)
            repeat(2) {
                compose
                    .onNode(hasText(weekAgo, substring = true) and hasClickAction())
                    .performClick()
            }
            press("Show")
            waitFor("Averages of 1 Night")

            // This night began at 23:29, and a correction changes what is shown.
            waitFor(":29", substring = true)
            val picked = store.listNights().first { it.id == shown }
            val earlier = picked.review.correction.copy(intoBedMs = -9 * 60_000L)
            store.saveReview(shown, picked.review.copy(correction = earlier))
            waitFor(":20", substring = true)
        }
    }

    @Test
    fun addsANightByHand() {
        launch {
            press("Nights")
            press("Add Night By Hand")
            waitFor("Pick Date")
            takeScreenshot("by-hand")
            compose.onNodeWithText("Add Night").performClick()
            waitFor("By Hand", substring = true)
            press("7h 40m")
            waitFor("Hypnogram")
            compose
                .onAllNodesWithText("entered by hand", substring = true)
                .onFirst()
                .performScrollTo()
                .assertIsDisplayed()
        }
    }

    @Test
    fun changesTheLookAndTakesTheDataOut() {
        store.addSampleNight(1)
        store.addSampleNight(2)
        val file = File(Phone.app.cacheDir, "export.ndjson")
        assertNull(exportLibrary(Phone.app, Phone.app.libraries.current.value, file.toUri()))
        val kinds = file.readLines().map { JSONObject(it).getString("kind") }
        assertEquals(2, kinds.count { it == "night" })
        assertEquals(2, kinds.count { it == "recording" })
        assertEquals(1, kinds.count { it == "settings" })
        file.delete()

        launch {
            compose.onNodeWithContentDescription("Menu").performClick()
            press("Settings")
            compose.onNodeWithContentDescription("Theme Light").performScrollTo().performClick()
            compose
                .onNodeWithContentDescription("Accent Color Meadow")
                .performScrollTo()
                .performClick()
            takeScreenshot("settings-look")
            assertEquals(Theme.LIGHT, Phone.app.settings.preferences.value.theme)
            assertEquals(Accent.MEADOW, Phone.app.settings.preferences.value.accent)
            scrollAndPress("Delete")
            waitFor("Delete All Sleep Data?")
            takeScreenshot("settings-delete")
            press("Delete Everything")
            compose.waitUntil(WAIT_MS) { store.listNights().isEmpty() }
        }
    }

    @Test
    fun showsTheWatch() {
        val app = Phone.app
        app.watch.settings.save(WatchChoice(address = "00:11:22:33:44:55", name = "Pixel Watch"))
        app.libraries.current.value.watch.addSampleReadings(store.addSampleNight(1))
        FakeWatch(app.watch.link).use { watch ->
            watch.greet()
            watch.send(WatchStatus(battery = 72, heartRate = 56, worn = true))
            launch {
                compose.onNodeWithContentDescription("Menu").performClick()
                press("Settings")
                waitFor("Connected · 72%")
                compose.onNodeWithText("Vibrate For Alarms").performScrollTo()
                takeScreenshot("settings-watch")
            }
            launch {
                scrollAndPress("Last Night")
                waitFor("Watch Battery")
                compose.onNodeWithText("84% To 61%").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Watch And Phone").assertIsDisplayed()
                takeScreenshot("night-watch")
                compose
                    .onNodeWithContentDescription("Heart rate through the night", substring = true)
                    .performScrollTo()
                takeScreenshot("night-heart-rate")
            }
        }
    }

    private fun launch(check: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("Start Sleep")
            check()
        }
    }

    private fun takeScreenshot(name: String) {
        compose.waitForIdle()
        Phone.takeScreenshot(name)
    }

    private fun press(text: String) {
        waitFor(text)
        compose.onNodeWithText(text).performClick()
    }

    private fun scrollAndPress(text: String) {
        waitFor(text)
        compose.onNodeWithText(text).performScrollTo().performClick()
    }

    private fun waitFor(text: String, substring: Boolean = false) {
        compose.waitUntil(WAIT_MS) {
            compose.onAllNodes(hasText(text, substring)).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
