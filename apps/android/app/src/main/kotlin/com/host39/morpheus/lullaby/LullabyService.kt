package com.host39.morpheus.lullaby

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.host39.morpheus.MainActivity
import com.host39.morpheus.MorpheusApplication
import com.host39.morpheus.R
import com.host39.morpheus.domain.NightSource
import com.host39.morpheus.domain.analyzeNight
import com.host39.morpheus.night.NO_CORRECTION
import com.host39.morpheus.recorder.PhonePlayback
import java.io.IOException
import java.util.concurrent.TimeUnit.MINUTES
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Plays the chosen lullaby until its timer ends, also with the screen off. */
class LullabyService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val app by lazy { application as MorpheusApplication }
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private var player: MediaPlayer? = null
    private lateinit var lullaby: Lullaby
    private var endMs = 0L

    private val attributes =
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

    private val focus =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_GAIN -> player?.start()
                    AudioManager.AUDIOFOCUS_LOSS -> stopSelf()
                    // A call. The timer keeps running.
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> player?.pause()
                }
            }
            .build()

    /** Nobody wants the rest of the lullaby from the speaker. */
    private val headphonesGone =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = stopSelf()
        }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        PhonePlayback.start(this)
        show()
        ContextCompat.registerReceiver(
            this,
            headphonesGone,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        scope.launch {
            app.alarms.state.first { it.current != null }
            stopSelf()
        }
        scope.launch {
            while (true) {
                delay(STEP_MS)
                fade()
            }
        }
        scope.launch {
            while (true) {
                delay(SLEEP_CHECK_MS)
                if (lullaby.stopsOnSleep && isAsleep()) {
                    endMs = minOf(endMs, SystemClock.elapsedRealtime() + fadeMs())
                    if (playing.value != null) playing.value = Playback(lullaby, endMs)
                }
            }
        }
    }

    /** Also changes the lullaby while one plays. */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        show()
        endMs = SystemClock.elapsedRealtime() + MINUTES.toMillis(lullaby.minutes.toLong())
        player?.release()
        player = open(lullaby.file) ?: open(null)
        fade()
        if (audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            player?.start()
            playing.value = Playback(lullaby, endMs)
        } else {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        unregisterReceiver(headphonesGone)
        player?.release()
        player = null
        PhonePlayback.stop(this)
        audio.abandonAudioFocusRequest(focus)
        playing.value = null
        super.onDestroy()
    }

    /** Opens the chosen sound of the app without [file], which may be deleted by now. */
    private fun open(file: String?): MediaPlayer? {
        val player = MediaPlayer()
        return try {
            player.setAudioAttributes(attributes)
            player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
            if (file != null) {
                player.setDataSource(this, file.toUri())
            } else {
                resources.openRawResourceFd(lullaby.sound.resource).use(player::setDataSource)
            }
            player.isLooping = true
            player.prepare()
            player
        } catch (error: IOException) {
            abandon(player, error)
        } catch (error: SecurityException) {
            abandon(player, error)
        }
    }

    private fun abandon(player: MediaPlayer, error: Exception): MediaPlayer? {
        Log.w("LullabyService", "The sound cannot be played", error)
        player.release()
        return null
    }

    private fun fade() {
        val share = findFade(SystemClock.elapsedRealtime(), endMs, fadeMs())
        val volume = lullaby.volumePercent / 100f * share
        player?.setVolume(volume, volume)
        if (share == 0f) stopSelf()
    }

    private fun fadeMs(): Long = MINUTES.toMillis(lullaby.fadeMinutes.toLong())

    private suspend fun isAsleep(): Boolean =
        withContext(Dispatchers.Default) {
            val night = app.nights.findRunning() ?: return@withContext false
            val recording = app.nights.readRecording(night.id, NightSource.RECORDED)
            analyzeNight(recording, NO_CORRECTION).statistics.fellAsleepMs != null
        }

    private fun show() {
        lullaby = app.settings.preferences.value.lullaby
        ServiceCompat.startForeground(
            this,
            NOTIFICATION,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
    }

    private fun buildNotification(): Notification {
        val channel = NotificationChannel(CHANNEL, "Lullabies", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val stop =
            PendingIntent.getBroadcast(
                this,
                0,
                Intent(this, LullabyStopReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(lullaby.label)
            .setContentText("Fades Out Within ${lullaby.minutes} Min")
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop", stop)
            .build()
    }

    companion object {
        private const val CHANNEL = "lullabies"
        private const val NOTIFICATION = 3
        private const val STEP_MS = 1_000L
        private const val SLEEP_CHECK_MS = 60_000L

        private val playing = MutableStateFlow<Playback?>(null)

        /** The lullaby that plays now, or null. */
        val state: StateFlow<Playback?> = playing.asStateFlow()

        /** Plays the lullaby of the settings from the start of its timer. */
        fun play(context: Context) {
            context.startForegroundService(Intent(context, LullabyService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LullabyService::class.java))
        }
    }
}

/** The stop button of the notification. */
class LullabyStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = LullabyService.stop(context)
}
