package com.host39.morpheus.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.net.toUri
import com.host39.morpheus.R
import com.host39.morpheus.recorder.PhonePlayback
import java.io.IOException

/** Plays the sound of one alarm, which rises slowly, and vibrates. */
class AlarmSound(private val context: Context, private val alarm: Alarm) {
    private val handler = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val vibrator = context.getSystemService(Vibrator::class.java)
    private val attributes =
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    private val focus =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes)
            .build()
    private var player: MediaPlayer? = null
    private var step = 0

    fun start() {
        // Music stops where the player supports it. The alarm sounds either way.
        audio.requestAudioFocus(focus)
        player = alarm.sound?.let { open(it.toUri()) } ?: open(null)
        rise()
        PhonePlayback.start(this)
        player?.start()
        if (alarm.vibrate) {
            vibrate(VibrationEffect.createWaveform(VIBRATION, 0))
        }
    }

    private fun vibrate(effect: VibrationEffect) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val usage = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM)
            vibrator.vibrate(effect, usage)
        } else {
            @Suppress("DEPRECATION") vibrator.vibrate(effect, attributes)
        }
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        vibrator.cancel()
        player?.release()
        player = null
        PhonePlayback.stop(this)
        audio.abandonAudioFocusRequest(focus)
    }

    /** Opens the sound of the app without [address]. Sounds on the phone can be gone or locked. */
    private fun open(address: Uri?): MediaPlayer? {
        val player = MediaPlayer()
        return try {
            player.setAudioAttributes(attributes)
            if (address != null) {
                player.setDataSource(context, address)
            } else {
                context.resources.openRawResourceFd(R.raw.chime).use(player::setDataSource)
            }
            player.isLooping = true
            player.prepare()
            player
        } catch (error: IOException) {
            abandon(player, error)
        } catch (error: SecurityException) {
            abandon(player, error)
        } catch (error: IllegalArgumentException) {
            abandon(player, error)
        }
    }

    private fun abandon(player: MediaPlayer, error: Exception): MediaPlayer? {
        Log.w("AlarmSound", "The sound cannot be played", error)
        player.release()
        return null
    }

    private fun rise() {
        val steps = alarm.riseSeconds * 1000 / STEP_MS
        val share = if (steps == 0) 1f else (step.toFloat() / steps).coerceAtMost(1f)
        // Loudness is heard on a curve, so an even rise needs a square.
        val volume = QUIETEST + (1 - QUIETEST) * share * share
        player?.setVolume(volume, volume)
        step++
        if (share < 1) handler.postDelayed(::rise, STEP_MS.toLong())
    }

    private companion object {
        const val STEP_MS = 500
        const val QUIETEST = 0.03f
        val VIBRATION = longArrayOf(1_000, 500, 1_500)
    }
}
