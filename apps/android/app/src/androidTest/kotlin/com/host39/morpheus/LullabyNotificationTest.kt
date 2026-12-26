package com.host39.morpheus

import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.PowerManager
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.lullaby.Lullaby
import com.host39.morpheus.lullaby.LullabyService
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val WAIT_MS = 15_000L

@RunWith(AndroidJUnit4::class)
class LullabyNotificationTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app = Phone.app
    private val audio = app.getSystemService(AudioManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)
    private val notifications = app.getSystemService(NotificationManager::class.java)

    @Test
    fun stopsPlaybackFromItsNotificationWithTheScreenOff() {
        val settings = app.settings
        val previous = settings.preferences.value
        Phone.allowNotifications()
        Phone.unlock()
        settings.save(previous.copy(lullaby = Lullaby()))
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { LullabyService.play(it) }
                compose.waitUntil(WAIT_MS) {
                    LullabyService.state.value != null &&
                        playsMedia() &&
                        lullabyNotification() != null
                }

                Phone.turnScreenOff()
                compose.waitUntil(WAIT_MS) { !power.isInteractive }
                assertTrue(playsMedia())

                val stop =
                    checkNotNull(lullabyNotification()).actions.single {
                        it.title.toString() == "Stop"
                    }
                stop.actionIntent.send()
                compose.waitUntil(WAIT_MS) {
                    LullabyService.state.value == null &&
                        !playsMedia() &&
                        lullabyNotification() == null
                }
                assertFalse(power.isInteractive)
            }
        } finally {
            Phone.unlock()
            LullabyService.stop(app)
            settings.save(previous)
        }
    }

    private fun playsMedia(): Boolean =
        audio.activePlaybackConfigurations.any {
            it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA
        }

    private fun lullabyNotification() =
        notifications.activeNotifications
            .singleOrNull { it.notification.channelId == "lullabies" }
            ?.notification
}
