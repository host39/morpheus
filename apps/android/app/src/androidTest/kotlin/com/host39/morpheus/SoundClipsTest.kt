package com.host39.morpheus

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.client.ExportFile
import com.host39.morpheus.client.exportRecords
import com.host39.morpheus.domain.Epoch
import com.host39.morpheus.domain.FinishedEpochs
import com.host39.morpheus.domain.HeardSound
import com.host39.morpheus.domain.SoundKind
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.recorder.PhonePlayback
import com.host39.morpheus.recorder.SoundReader
import com.host39.morpheus.sync.PhoneStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SoundClipsTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun keepsPreviewsSeparateFromListeningAndExport() {
        Phone.allowNotifications()
        Phone.allowMicrophone()
        Phone.unlock()
        val libraries = Phone.app.libraries
        val previous = libraries.current.value
        val library = libraries.create()
        val clips = library.clips
        val phone = PhoneStorage(library)
        try {
            libraries.select(library)
            library.settings.save(Preferences(listens = true))
            clips.refresh()
            assertFalse(clips.state.value.enabled)
            launch {
                openSettings()
                compose
                    .onNodeWithContentDescription("Save Sound Clips")
                    .performScrollTo()
                    .performClick()
                compose.waitUntil(10_000) { clips.state.value.enabled }
                Phone.takeScreenshot("sound-clip-settings")
            }
            val clock = NightClock.startNow(Phone.app, elapsedMs = 120_000L)
            val id = library.nights.startNight(clock, nap = false)
            val ticket = requireNotNull(clips.begin(id))
            val samples = FloatArray(SoundReader.SAMPLES)
            samples[0] = 0.001f
            val cough = HeardSound(1_000L, SoundKind.COUGHING, 55u)
            val sounds = listOf(cough, cough.copy(atMs = 59_500L), cough.copy(atMs = 65_000L))
            library.nights.appendEpochs(
                id,
                0,
                FinishedEpochs(
                    epochs = List(3) { Epoch(null, null, null, null, null) },
                    events = emptyList(),
                    sounds = sounds,
                ),
            )
            for (sound in sounds) {
                clips.save(ticket, clock.startedAtMs + sound.atMs, sound.kind, samples)
            }
            // The watch stopped a minute ago. Drop both the overlapping and the later window.
            assertEquals(3, clips.state.value.clips.size)
            library.nights.finishNight(id, 60_000L)
            assertEquals(clock.startedAtMs + cough.atMs, clips.state.value.clips.single().sampleMs)
            val withPreview = export(phone)
            launch {
                press("Last Night")
                waitFor("Too little microphone coverage to estimate a snoring share.")
                val quiet = requireNotNull(PhonePlayback.quietPeriod())
                press("Play Clip")
                compose.waitUntil(10_000) { PhonePlayback.quietPeriod() != quiet }
                Phone.takeScreenshot("sound-clip-report")
            }
            launch {
                openSettings()
                press("Delete All Clips")
                compose.waitUntil(10_000) { clips.state.value.clips.isEmpty() }
                assertTrue(clips.state.value.enabled)
            }
            assertEquals(withPreview, export(phone))
            clips.save(
                requireNotNull(clips.begin(id)),
                clock.startedAtMs + cough.atMs,
                cough.kind,
                samples,
            )
            library.nights.deleteNight(id)
            assertTrue(clips.state.value.clips.isEmpty())
            library.settings.save(Preferences(listens = false))
            assertNull(clips.begin(id))
        } finally {
            clips.enable(false)
            libraries.select(previous)
        }
    }

    private fun export(phone: PhoneStorage): List<String> {
        val lines = mutableListOf<String>()
        exportRecords(
            phone,
            object : ExportFile {
                override fun writeLine(line: String) {
                    lines.add(line)
                }
            },
        )
        return lines
    }

    private fun launch(check: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("Start Sleep")
            check()
        }
    }

    private fun openSettings() {
        compose.onNodeWithContentDescription("Menu").performClick()
        waitFor("Settings")
        compose.onNodeWithText("Settings").performClick()
        waitFor("Save Sound Clips")
    }

    private fun press(label: String) {
        waitFor(label)
        compose.onNodeWithText(label).performScrollTo().performClick()
    }

    private fun waitFor(label: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText(label)).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
