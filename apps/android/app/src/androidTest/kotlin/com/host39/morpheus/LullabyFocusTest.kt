package com.host39.morpheus

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.lullaby.Lullaby
import com.host39.morpheus.lullaby.LullabyService
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val WAIT_MS = 15_000L

@RunWith(AndroidJUnit4::class)
class LullabyFocusTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun pausesAndResumesWithoutRestartingTheTimerAfterTransientAudioFocusLoss() {
        Phone.allowNotifications()
        Phone.unlock()
        val app = Phone.app
        val audio = app.getSystemService(AudioManager::class.java)
        val preferences = app.settings.preferences.value
        app.settings.save(preferences.copy(lullaby = Lullaby()))
        val interruption =
            AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setOnAudioFocusChangeListener {}
                .build()
        fun playsMedia() =
            audio.activePlaybackConfigurations.any {
                it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA
            }

        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { LullabyService.play(it) }
                compose.waitUntil(WAIT_MS) { LullabyService.state.value != null && playsMedia() }
                val deadline = checkNotNull(LullabyService.state.value).endMs

                try {
                    assertEquals(
                        AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
                        audio.requestAudioFocus(interruption),
                    )
                    compose.waitUntil(WAIT_MS) { !playsMedia() }
                    assertEquals(deadline, LullabyService.state.value?.endMs)
                } finally {
                    audio.abandonAudioFocusRequest(interruption)
                }

                compose.waitUntil(WAIT_MS) { playsMedia() }
                assertEquals(deadline, LullabyService.state.value?.endMs)
            }
        } finally {
            LullabyService.stop(app)
            app.settings.save(preferences)
            compose.waitUntil(WAIT_MS) { LullabyService.state.value == null }
        }
    }
}
