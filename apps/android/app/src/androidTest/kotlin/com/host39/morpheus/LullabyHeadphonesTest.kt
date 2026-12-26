package com.host39.morpheus

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.host39.morpheus.lullaby.LullabyService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The emulator console is controlled by scripts/test-lullaby-headphones.sh. */
@RunWith(AndroidJUnit4::class)
class LullabyHeadphonesTest {
    @Test
    fun unpluggingHeadphonesStopsTheLullaby() = runBlocking {
        check(InstrumentationRegistry.getArguments().getString("headphoneSwitch") == "true") {
            "Run this test with scripts/test-lullaby-headphones.sh"
        }
        val app = Phone.app
        val audio = app.getSystemService(AudioManager::class.java)
        fun hasHeadphones() =
            audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
            }
        fun playsMedia() =
            audio.activePlaybackConfigurations.any {
                it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA
            }

        Phone.unlock()
        check(!hasHeadphones() && !playsMedia())
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { LullabyService.play(it) }
                waitUntil { LullabyService.state.value != null && playsMedia() }
                requestSwitch("insert")
                waitUntil { hasHeadphones() && playsMedia() }

                val noisy = CountDownLatch(1)
                val receiver =
                    object : BroadcastReceiver() {
                        override fun onReceive(context: Context, intent: Intent) = noisy.countDown()
                    }
                ContextCompat.registerReceiver(
                    app,
                    receiver,
                    IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                try {
                    // The host checks that this output carries the app's media before unplugging.
                    requestSwitch("remove")
                    assertTrue(
                        "No AUDIO_BECOMING_NOISY broadcast",
                        noisy.await(15, TimeUnit.SECONDS),
                    )
                    waitUntil {
                        !hasHeadphones() && LullabyService.state.value == null && !playsMedia()
                    }
                } finally {
                    app.unregisterReceiver(receiver)
                }
            }
        } finally {
            LullabyService.stop(app)
        }
    }

    private fun requestSwitch(action: String) {
        val status = Bundle().apply { putString("headphones", action) }
        InstrumentationRegistry.getInstrumentation().sendStatus(2, status)
    }

    private suspend fun waitUntil(holds: () -> Boolean) {
        withTimeout(15_000L) {
            while (!holds()) delay(100)
        }
    }
}
