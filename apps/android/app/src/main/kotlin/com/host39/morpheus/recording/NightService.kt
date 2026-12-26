package com.host39.morpheus.recording

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.host39.morpheus.MainActivity
import com.host39.morpheus.MorpheusApplication
import com.host39.morpheus.R
import com.host39.morpheus.bindings.MotionSample
import com.host39.morpheus.bindings.NightRecorder
import com.host39.morpheus.domain.NightEvent
import com.host39.morpheus.domain.NightEventKind
import com.host39.morpheus.domain.NightSource
import com.host39.morpheus.domain.Place
import com.host39.morpheus.domain.sleepsLightly
import com.host39.morpheus.night.NightStore
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.recorder.SensorListener
import com.host39.morpheus.recorder.SensorReader
import com.host39.morpheus.recorder.SoundReader
import java.util.concurrent.FutureTask
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the tracking screen shows about the running night. */
data class RecordingState(
    val clock: NightClock,
    val nap: Boolean,
    val paused: Boolean,
    val hasMotion: Boolean,
    val hasLight: Boolean,
    val listens: Boolean,
)

/**
 * Records the running night with the screen off.
 *
 * The night lives in the database from the first second. When the system stops the service, the
 * next start continues the same night and leaves a gap.
 */
class NightService : Service(), SensorListener {
    private val thread = HandlerThread("sensors")
    private lateinit var handler: Handler
    private lateinit var store: NightStore
    private lateinit var wakeLock: PowerManager.WakeLock
    private var session: Session? = null
    private val saver = Runnable(::saveRegularly)

    /** Only touched on the sensor thread. */
    private class Session(
        val id: String,
        val nap: Boolean,
        val clock: NightClock,
        val recorder: NightRecorder,
        val reader: SensorReader,
        /** Null when listening is off, or Android does not allow it now. */
        val listener: SoundReader?,
        var epochs: Int,
        var paused: Boolean,
    ) {
        fun startReading() {
            reader.start()
            listener?.start()
        }

        fun stopReading() {
            reader.stop()
            listener?.stop()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        thread.start()
        handler = Handler(thread.looper)
        store = (application as MorpheusApplication).nights
        wakeLock =
            getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "morpheus:night")
                .apply { setReferenceCounted(false) }
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val state = current.value
        val mayListen = startInForeground(buildNotification(state?.clock, state?.paused == true))
        handler.post {
            continueNight(mayListen)
            when (intent?.action) {
                PAUSE -> pause()
                RESUME -> resume()
                STOP -> finishAfterFlush(intent.getLongExtra(ENDED_MS, Long.MAX_VALUE))
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        instance = null
        thread.quitSafely()
        if (wakeLock.isHeld) wakeLock.release()
        super.onDestroy()
    }

    override fun onMotion(sample: MotionSample) {
        session?.recorder?.addMotion(listOf(sample))
    }

    override fun onLight(atMs: Long, lux: Float?) {
        session?.recorder?.addLight(atMs, lux)
    }

    override fun onEvent(event: NightEvent) {
        session?.recorder?.addEvent(event)
    }

    private fun continueNight(mayListen: Boolean) {
        if (session != null) return
        val running = store.findRunning()
        if (running == null) {
            stopSelf()
            return
        }
        val clock = running.resumeClock(this)
        store.updateClock(running.id, clock)
        val reader = SensorReader(this, clock, handler, this)
        val recorder = NightRecorder(Place.BED, running.epochs.toUInt())
        val session =
            Session(
                id = running.id,
                nap = running.nap,
                clock = clock,
                recorder = recorder,
                reader = reader,
                listener = if (mayListen) createListener(running.id, clock, recorder) else null,
                epochs = running.epochs,
                paused = running.paused,
            )
        this.session = session
        wakeLock.acquire(LONGEST_NIGHT_MS)
        if (!session.paused) session.startReading()
        publish(session)
        saveRegularly()
    }

    /** Continues the night with an earlier start. */
    private fun extendStart(id: String, epochs: Int) {
        val session = session?.takeIf { it.id == id }
        if (session == null) {
            store.extendStart(id, epochs)
            return
        }
        handler.removeCallbacks(saver)
        save(session)
        if (!session.paused) session.stopReading()
        session.recorder.close()
        this.session = null
        store.extendStart(id, epochs)
        continueNight(mayListen = session.listener != null)
    }

    private fun pause() {
        val session = session?.takeUnless { it.paused } ?: return
        session.recorder.addEvent(NightEvent(session.clock.elapsedMs(), NightEventKind.PAUSED))
        session.stopReading()
        session.paused = true
        save(session)
        publish(session)
    }

    private fun resume() {
        val session = session?.takeIf { it.paused } ?: return
        session.recorder.addEvent(NightEvent(session.clock.elapsedMs(), NightEventKind.RESUMED))
        session.startReading()
        session.paused = false
        save(session)
        publish(session)
    }

    private fun saveRegularly() {
        val session = session ?: return
        // The watch may have ended the night while this service was starting.
        if (store.findRunning()?.id != session.id) {
            this.session = null
            if (!session.paused) session.stopReading()
            current.value = null
            stopSelf()
            return
        }
        save(session)
        ringInLightSleep(session)
        // Nobody sleeps this long. The user forgot to stop.
        if (session.clock.elapsedMs() >= LONGEST_NIGHT_MS) {
            finish(session, LONGEST_NIGHT_MS)
        } else {
            handler.postDelayed(saver, SAVE_MS)
        }
    }

    /** Wakes the user before the time of an alarm that allows it. */
    private fun ringInLightSleep(session: Session) {
        val alarms = (application as MorpheusApplication).alarms
        val alarm = alarms.findSmartAlarm() ?: return
        val recording = store.readRecording(session.id, NightSource.RECORDED)
        if (sleepsLightly(recording, session.clock.elapsedMs())) alarms.startEarly(alarm.alarm.id)
    }

    private fun save(session: Session) {
        val nowMs = session.clock.elapsedMs()
        val untilMs =
            if (session.paused) nowMs
            else maxOf(session.reader.lastMotionMs, nowMs - LATEST_SAMPLE_MS)
        store(session, untilMs)
    }

    private fun store(session: Session, untilMs: Long) {
        val finished = session.recorder.finish(untilMs)
        store.appendEpochs(session.id, session.epochs, finished)
        session.epochs += finished.epochs.size
    }

    private fun finishAfterFlush(endedMs: Long) {
        val session = session ?: return
        val endedAtMs = minOf(endedMs, session.clock.elapsedMs())
        session.listener?.requestStop()
        session.reader.flush()
        handler.postDelayed({ finish(session, endedAtMs) }, FLUSH_MS)
    }

    private fun finish(session: Session, endedAtMs: Long) {
        if (this.session != session) return
        this.session = null
        handler.removeCallbacks(saver)
        if (!session.paused) session.stopReading()
        store(session, endedAtMs)
        store.finishNight(session.id, endedAtMs)
        session.recorder.close()
        current.value = null
        stopSelf()
    }

    private fun publish(session: Session) {
        current.value =
            RecordingState(
                clock = session.clock,
                nap = session.nap,
                paused = session.paused,
                hasMotion = session.reader.hasMotion,
                hasLight = session.reader.hasLight,
                listens = session.listener != null,
            )
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION, buildNotification(session.clock, session.paused))
    }

    private fun buildNotification(clock: NightClock?, paused: Boolean): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(
                NotificationChannel(CHANNEL, "Sleep Tracking", NotificationManager.IMPORTANCE_LOW),
            )
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (paused) "Tracking Is Paused" else "Tracking Your Sleep")
            .setContentIntent(open)
            .setOngoing(true)
            .setWhen(clock?.startedAtMs ?: System.currentTimeMillis())
            .setUsesChronometer(!paused)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(
                0,
                if (paused) "Resume" else "Pause",
                buildAction(if (paused) RESUME else PAUSE),
            )
            .addAction(0, "Stop", buildAction(STOP))
            .build()
    }

    private fun buildAction(action: String): PendingIntent =
        PendingIntent.getForegroundService(
            this,
            0,
            Intent(this, NightService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE,
        )

    private fun createListener(
        id: String,
        clock: NightClock,
        recorder: NightRecorder,
    ): SoundReader {
        val app = application as MorpheusApplication
        val model = app.soundModel
        val library = app.libraries.current.value
        val ticket =
            if (library.nights === store) {
                // A watch may have finished the night while the service was starting.
                library.clips.begin(id)?.takeIf { store.findRunning()?.id == id }
            } else null
        return SoundReader(this, clock) { atMs, level, samples, clear ->
            val scores = if (recorder.isAudible(level)) model.judge(samples) else null
            val kind = recorder.addSound(atMs, level, scores)
            if (
                kind != null &&
                    clear &&
                    ticket != null &&
                    library === app.libraries.current.value &&
                    !Thread.currentThread().isInterrupted
            ) {
                library.clips.save(ticket, clock.startedAtMs + atMs, kind, samples)
            }
        }
    }

    /** Returns whether the microphone may be used too. */
    private fun startInForeground(notification: Notification): Boolean {
        val health =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
            } else {
                0
            }
        val microphone =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
        val settings = (application as MorpheusApplication).settings
        if (settings.preferences.value.listens && canListen(this)) {
            try {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION,
                    notification,
                    health or microphone,
                )
                return true
            } catch (_: SecurityException) {
                // Android gives the microphone only to a service that the user started from the
                // app. After a restart of the phone the night goes on without it.
            }
        }
        ServiceCompat.startForeground(this, NOTIFICATION, notification, health)
        return false
    }

    companion object {
        const val PAUSE = "pause"
        const val RESUME = "resume"
        const val STOP = "stop"

        /** When the user stopped, in time since the start. Now without it. */
        private const val ENDED_MS = "ended_ms"
        private const val CHANNEL = "tracking"
        private const val NOTIFICATION = 1
        private const val SAVE_MS = 30_000L
        /** An epoch waits this long for samples before it is stored with a gap. */
        private const val LATEST_SAMPLE_MS = 90_000L
        private const val FLUSH_MS = 1_000L
        private const val LONGEST_NIGHT_MS = 16 * 3_600_000L

        private val current = MutableStateFlow<RecordingState?>(null)

        /** The running night, or null when the service is not running. */
        val state: StateFlow<RecordingState?> = current.asStateFlow()

        @Volatile private var instance: NightService? = null

        /** Moves the start of the running night of [store] back, and returns once that is done. */
        fun extendStart(store: NightStore, id: String, epochs: Int) {
            val service = instance
            val task = FutureTask { service?.extendStart(id, epochs) }
            if (service != null && service.handler.post(task)) task.get()
            else store.extendStart(id, epochs)
        }

        /** Ends the running night [endedMs] after its start. */
        fun stop(context: Context, endedMs: Long) {
            context.startForegroundService(
                Intent(context, NightService::class.java)
                    .setAction(STOP)
                    .putExtra(ENDED_MS, endedMs),
            )
        }

        /** Continues the running night of the store, or sends [action] to it. */
        fun send(context: Context, action: String? = null) {
            context.startForegroundService(
                Intent(context, NightService::class.java).setAction(action),
            )
        }
    }
}
