package com.host39.morpheus.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import com.host39.morpheus.bindings.MotionSample
import com.host39.morpheus.bindings.NightRecorder
import com.host39.morpheus.domain.NightEvent
import com.host39.morpheus.domain.NightEventKind
import com.host39.morpheus.domain.Place
import com.host39.morpheus.link.AlarmAction
import com.host39.morpheus.link.Answer
import com.host39.morpheus.link.Channel
import com.host39.morpheus.link.Hello
import com.host39.morpheus.link.Message
import com.host39.morpheus.link.PROTOCOL
import com.host39.morpheus.link.PhoneState
import com.host39.morpheus.link.Progress
import com.host39.morpheus.link.Readings
import com.host39.morpheus.link.WatchEpoch
import com.host39.morpheus.link.WatchEvent
import com.host39.morpheus.link.WatchEventKind
import com.host39.morpheus.link.WatchStatus
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.wear.alarm.Vibration
import com.host39.morpheus.wear.alarm.WristAlarm
import com.host39.morpheus.wear.alarm.schedule
import com.host39.morpheus.wear.phone.Connection
import com.host39.morpheus.wear.phone.ConnectionListener
import com.host39.morpheus.wear.phone.Step
import com.host39.morpheus.wear.phone.findStep
import com.host39.morpheus.wear.recording.RecordingStore
import com.host39.morpheus.wear.recording.WristListener
import com.host39.morpheus.wear.recording.WristReader
import com.host39.morpheus.wear.recording.WristRecording
import com.host39.morpheus.wear.recording.WristSensors
import com.host39.morpheus.wear.tile.SleepTile
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The recording that runs, as the screen shows it. */
data class Tracking(
    val clock: NightClock,
    val nap: Boolean,
    val paused: Boolean,
    val hasMotion: Boolean,
    val heartRate: Int?,
    val worn: Boolean?,
    /** The battery is too low to measure it. */
    val savesPower: Boolean,
)

data class WatchState(
    val connected: Boolean = false,
    val tracking: Tracking? = null,
    val alarm: WristAlarm = WristAlarm(),
)

/**
 * Keeps the link to the phone, records on the wrist and vibrates for alarms.
 *
 * Everything runs on one thread. A recording is on the disk from the first second, so when the
 * system stops the service, the next start continues it and leaves a gap.
 */
class WatchService : Service(), WristListener, ConnectionListener {
    private val thread = HandlerThread("watch")
    private lateinit var handler: Handler
    private lateinit var wakeLock: PowerManager.WakeLock
    private val app by lazy { application as WearApplication }
    private val store: RecordingStore by lazy { app.recordings }
    private val memory: Memory by lazy { app.memory }
    private val sensors by lazy { WristSensors(this) }
    private val vibration by lazy { Vibration(this) }
    private var connection: Connection? = null

    // Only touched on the thread.
    private var channel: Channel? = null
    private var session: Session? = null
    private var alarm = WristAlarm()
    /** How many epochs of each recording the phone has. */
    private val received = mutableMapOf<String, Int>()
    private var lastStatus: WatchStatus? = null

    private class Session(
        var recording: WristRecording,
        val recorder: NightRecorder,
        val reader: WristReader,
    ) {
        var savedAtMs = 0L
        var heartRate: Int? = null
        var savesPower = false
        /** Events that wait for the next batch. */
        val events = mutableListOf<NightEvent>()
    }

    private val saver = Runnable(::saveRegularly)
    private val longestVibration = Runnable { change(alarm.stopAlone()) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        thread.start()
        handler = Handler(thread.looper)
        wakeLock =
            getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "morpheus:watch")
                .apply { setReferenceCounted(false) }
        handler.post {
            change(WristAlarm(plan = memory.plan))
            store.list().find { it.endedMs == null }?.let(::continueRecording)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        showInForeground(current.value.tracking)
        stayAwake()
        val action = intent?.action
        val nap = intent?.getBooleanExtra(NAP, false) ?: false
        handler.post {
            when (action) {
                START -> start(nap, night = null)
                PAUSE -> setPaused(true)
                RESUME -> setPaused(false)
                STOP -> finishAfterFlush()
                DUE -> handler.postDelayed(::startAlarmAlone, if (alarm.connected) ANSWER_MS else 0)
                SNOOZE -> answer(Answer.SNOOZE)
                DISMISS -> answer(Answer.DISMISS)
                AWAKE -> answer(Answer.AWAKE)
                SILENCE -> change(alarm.stopAlone())
            }
            connect()
            stopIfIdle()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        connection?.close()
        vibration.stop()
        thread.quitSafely()
        if (wakeLock.isHeld) wakeLock.release()
        super.onDestroy()
    }

    // Recording

    private fun start(nap: Boolean, night: String?) {
        if (session != null) return
        val clock = NightClock.startNow(this)
        // Joins a night that the phone records already.
        val running = lastPhone?.session?.takeIf { channel != null && it.night != memory.lastNight }
        val recording =
            WristRecording(
                id = UUID.randomUUID().toString(),
                nap = running?.nap ?: nap,
                startedAtMs = clock.startedAtMs,
                startElapsedMs = clock.startElapsedMs,
                bootCount = clock.bootCount,
                night = night ?: running?.night,
                batteryStart = readBattery().percent,
            )
        store.save(recording)
        continueRecording(recording)
        announce()
    }

    private fun continueRecording(stored: WristRecording) {
        val clock = stored.clock.continueAfterRestart(this)
        val recording =
            stored.copy(startElapsedMs = clock.startElapsedMs, bootCount = clock.bootCount)
        store.save(recording)
        val reader = WristReader(sensors, clock, handler, this)
        val recorder = NightRecorder(Place.WRIST, recording.epochs.toUInt())
        val session = Session(recording, recorder, reader)
        this.session = session
        session.savesPower = readBattery().isLow
        showInForeground(describe(session))
        if (!recording.paused) startReading(session)
        publish()
        handler.postDelayed(saver, SAVE_MS)
    }

    private fun startReading(session: Session) {
        session.reader.start(withHeartRate = !session.savesPower)
        // The accelerometer of most watches wakes them for each batch. Others may not sleep.
        if (!session.reader.wakesTheWatch) wakeLock.acquire(LONGEST_NIGHT_MS)
    }

    private fun setPaused(paused: Boolean) {
        val session = session?.takeIf { it.recording.paused != paused } ?: return
        val atMs = session.recording.clock.elapsedMs()
        val kind = if (paused) NightEventKind.PAUSED else NightEventKind.RESUMED
        session.recorder.addEvent(NightEvent(atMs, kind))
        if (paused) {
            session.reader.stop()
            session.heartRate = null
        } else {
            startReading(session)
        }
        session.recording = session.recording.copy(paused = paused, pauseChangedMs = atMs)
        store.save(session.recording)
        save(session)
        announce()
        publish()
    }

    private fun finishAfterFlush() {
        val session = session ?: return
        val endedMs = session.recording.clock.elapsedMs()
        session.reader.flush()
        handler.postDelayed({ finish(session, endedMs) }, FLUSH_MS)
    }

    private fun finish(session: Session, endedMs: Long) {
        if (this.session != session) return
        this.session = null
        handler.removeCallbacks(saver)
        session.reader.stop()
        store(session, endedMs)
        session.recorder.close()
        val recording =
            session.recording.copy(endedMs = endedMs, batteryEnd = readBattery().percent)
        store.save(recording)
        recording.night?.let { memory.lastNight = it }
        send(recording.toState(recording.clock.elapsedMs()))
        publish()
        showInForeground(null)
        stopIfIdle()
    }

    private fun saveRegularly() {
        val session = session ?: return
        handler.removeCallbacks(saver)
        savePower(session)
        save(session)
        sendStatus()
        publish()
        // Nobody sleeps this long. The wearer forgot to stop.
        if (session.recording.clock.elapsedMs() >= LONGEST_NIGHT_MS) {
            finish(session, LONGEST_NIGHT_MS)
        } else {
            // Only counts while the watch is awake. A batch of the sensor saves too.
            handler.postDelayed(saver, SAVE_MS)
        }
    }

    /** Gives up the heart rate, which costs the most, before the watch runs out of power. */
    private fun savePower(session: Session) {
        val isLow = readBattery().isLow
        if (isLow == session.savesPower) return
        session.savesPower = isLow
        if (session.recording.paused) return
        if (isLow) session.reader.stopHeartRate() else session.reader.startHeartRate()
    }

    private fun save(session: Session) {
        val nowMs = session.recording.clock.elapsedMs()
        session.savedAtMs = SystemClock.elapsedRealtime()
        val untilMs =
            if (session.recording.paused) nowMs
            else maxOf(session.reader.lastMotionMs, nowMs - LATEST_SAMPLE_MS)
        store(session, untilMs)
    }

    private fun store(session: Session, untilMs: Long) {
        val finished = session.recorder.finish(untilMs)
        session.events += finished.events
        if (finished.epochs.isEmpty()) return
        val batch =
            Readings(
                session.recording.id,
                first = session.recording.epochs,
                finished.epochs.map {
                    WatchEpoch(it.wrist?.mean, it.wrist?.peak, it.heartRate)
                },
                session.events.map { WatchEvent(it.atMs, WatchEventKind.valueOf(it.kind.name)) },
            )
        session.events.clear()
        session.recording = store.append(session.recording, batch)
        // Otherwise the phone still works on an earlier batch, and asks for the next one.
        if (received[batch.recording] == batch.first) send(batch)
    }

    override fun onMotion(sample: MotionSample) {
        val session = session ?: return
        session.recorder.addMotion(listOf(sample))
        if (SystemClock.elapsedRealtime() - session.savedAtMs >= SAVE_MS) {
            session.savedAtMs = SystemClock.elapsedRealtime()
            stayAwake()
            // Behind the samples of the same batch.
            handler.post(saver)
        }
    }

    override fun onHeartRate(atMs: Long, beats: Float) {
        val session = session ?: return
        session.recorder.addHeartRate(atMs, beats)
        if (beats > 0) session.heartRate = beats.toInt()
    }

    override fun onWorn(atMs: Long, worn: Boolean) {
        val session = session ?: return
        val kind = if (worn) NightEventKind.WATCH_WORN else NightEventKind.WATCH_REMOVED
        session.recorder.addEvent(NightEvent(atMs, kind))
        if (!worn) session.heartRate = null
        stayAwake()
        handler.post {
            sendStatus()
            publish()
        }
    }

    // The phone

    private var lastPhone: PhoneState? = null

    private fun connect() {
        val wanted = memory.follows || session != null || store.list().isNotEmpty()
        val connection = connection
        if (connection != null) connection.retry()
        else if (wanted) this.connection = app.connect(this)
    }

    override fun onConnected(channel: Channel) {
        handler.post {
            this.channel = channel
            received.clear()
            lastStatus = null
            send(Hello(PROTOCOL, Build.MODEL, sensors.describe()))
            sendStatus()
            announce()
            publish()
        }
    }

    override fun onDisconnected() {
        handler.post {
            channel = null
            lastPhone = null
            change(alarm.disconnect())
            stopIfIdle()
        }
    }

    override fun onMessage(message: Message) {
        stayAwake()
        handler.post {
            when (message) {
                is PhoneState -> follow(message)
                is Progress -> follow(message)
                else -> Unit
            }
        }
    }

    private fun follow(phone: PhoneState) {
        lastPhone = phone
        change(alarm.follow(phone, System.currentTimeMillis()))
        val step =
            findStep(phone, store.list(), memory.lastNight, memory.follows) {
                it.clock.continueAfterRestart(this).elapsedMs()
            }
        when (step) {
            is Step.Start -> start(step.nap, step.night)
            is Step.SetPaused -> setPaused(step.paused)
            Step.Stop -> finishAfterFlush()
            null -> Unit
        }
    }

    /** Sends what the phone still misses of a recording, one batch after the other. */
    private fun follow(progress: Progress) {
        val session = session?.takeIf { it.recording.id == progress.recording }
        val recording =
            session?.recording ?: store.list().find { it.id == progress.recording } ?: return
        val night = progress.night
        val updated = if (night != null) recording.copy(night = night) else recording
        if (updated != recording) {
            session?.recording = updated
            store.save(updated)
        }
        received[updated.id] = progress.epochs
        val batch = store.findBatch(updated, progress.epochs)
        when {
            session == null && progress.done -> {
                updated.night?.let { memory.lastNight = it }
                store.delete(updated.id)
                stopIfIdle()
            }
            batch != null -> send(batch)
            // The phone has everything and can close the night.
            session == null -> send(updated.toState(updated.clock.elapsedMs()))
        }
    }

    /** Tells the phone about every recording that is still here. */
    private fun announce() {
        store.list().forEach { send(it.toState(it.clock.elapsedMs())) }
    }

    private fun sendStatus() {
        val session = session
        val status =
            WatchStatus(
                battery = readBattery().percent,
                heartRate = session?.heartRate,
                worn = session?.reader?.worn,
                vibratesFor = alarm.moment?.takeIf { vibration.isPossible },
            )
        if (status == lastStatus) return
        lastStatus = status
        send(status)
    }

    private fun send(message: Message) {
        try {
            channel?.send(message)
        } catch (error: IOException) {
            // The connection notices it too, and everything is sent again after it is back.
            Log.i(TAG, "The phone is gone", error)
            channel = null
        }
    }

    // Alarms

    private fun startAlarmAlone() = change(alarm.startAlone(System.currentTimeMillis()))

    private fun answer(answer: Answer) {
        val moment = alarm.moment ?: return
        // The phone decides, and its answer ends the vibration.
        send(AlarmAction(moment, answer))
    }

    private fun change(new: WristAlarm) {
        val old = alarm
        alarm = new
        if (new.plan != memory.plan) {
            memory.plan = new.plan
            SleepTile.refresh(this)
        }
        schedule(this, new.plan)
        if (new.current != null && old.current == null) {
            wakeLock.acquire(LONGEST_VIBRATION_MS)
            vibration.start()
            handler.postDelayed(longestVibration, LONGEST_VIBRATION_MS)
            showAlarm()
        } else if (new.current == null && old.current != null) {
            vibration.stop()
            handler.removeCallbacks(longestVibration)
            getSystemService(NotificationManager::class.java).cancel(ALARM_NOTIFICATION)
        }
        sendStatus()
        publish()
    }

    // The watch

    /** Long enough for one batch. Without it the watch may fall asleep halfway. */
    private fun stayAwake() {
        // A longer lock is held already.
        val holdsLonger = alarm.current != null || session?.reader?.wakesTheWatch == false
        if (!holdsLonger) wakeLock.acquire(SHORT_WORK_MS)
    }

    private fun stopIfIdle() {
        val isDue = alarm.plan?.let { it.atMs <= System.currentTimeMillis() } ?: false
        val waits = memory.follows || store.list().isNotEmpty() || alarm.current != null || isDue
        if (session == null && !waits) stopSelf()
    }

    private data class Battery(val percent: Int?, val isLow: Boolean)

    private fun readBattery(): Battery {
        val state =
            registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?: return Battery(null, isLow = false)
        val level = state.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = state.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return Battery(null, isLow = false)
        val percent = level * 100 / scale
        val charging = state.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return Battery(percent, isLow = percent <= LOW_PERCENT && !charging)
    }

    private fun describe(session: Session): Tracking =
        Tracking(
            clock = session.recording.clock,
            nap = session.recording.nap,
            paused = session.recording.paused,
            hasMotion = session.reader.hasMotion,
            heartRate = session.heartRate,
            worn = session.reader.worn,
            savesPower = session.savesPower,
        )

    private fun publish() {
        val before = current.value
        current.value = WatchState(channel != null, session?.let(::describe), alarm)
        val changed =
            before.connected != current.value.connected ||
                (before.tracking == null) != (current.value.tracking == null)
        if (changed) SleepTile.refresh(this)
    }

    /**
     * Android wants the kinds of work that a service does. A kind that the wearer has not allowed
     * is left out, and the rest still works.
     */
    private fun showInForeground(tracking: Tracking?) {
        val health =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
            } else {
                0
            }
        val link =
            if (Permissions.hasBluetooth(this)) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            else 0
        val type = if (tracking != null || link == 0) health or link else link
        ServiceCompat.startForeground(this, NOTIFICATION, buildNotification(tracking), type)
    }

    private fun buildNotification(tracking: Tracking?): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Sleep Tracking", NotificationManager.IMPORTANCE_LOW),
        )
        val title = if (tracking == null) "Ready For The Night" else "Tracking Your Sleep"
        val builder =
            NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentIntent(openApp())
                .setOngoing(true)
        if (tracking != null) {
            // Shows the recording on the watch face, one tap away.
            val status =
                Status.Builder()
                    .addPart("time", Status.StopwatchPart(tracking.clock.startElapsedMs))
                    .build()
            OngoingActivity.Builder(this, NOTIFICATION, builder)
                .setStaticIcon(R.drawable.ic_notification)
                .setTouchIntent(openApp())
                .setStatus(status)
                .build()
                .apply(this)
        }
        return builder.build()
    }

    /** Opens the screen of the alarm, also when the watch is locked. */
    private fun showAlarm() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(ALARM_CHANNEL, "Alarms", NotificationManager.IMPORTANCE_HIGH)
                .apply {
                    // The service vibrates, for as long as the alarm rings.
                    enableVibration(false)
                    setSound(null, null)
                },
        )
        val notification =
            NotificationCompat.Builder(this, ALARM_CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Alarm")
                .setContentText(alarm.current?.label?.ifEmpty { null })
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setOngoing(true)
                .setContentIntent(openApp())
                .setFullScreenIntent(openApp(), true)
                .build()
        manager.notify(ALARM_NOTIFICATION, notification)
    }

    private fun openApp(): PendingIntent =
        PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        const val START = "start"
        const val PAUSE = "pause"
        const val RESUME = "resume"
        const val STOP = "stop"
        /** An alarm of the phone is due. */
        const val DUE = "due"
        const val SNOOZE = "snooze"
        const val DISMISS = "dismiss"
        const val AWAKE = "awake"
        /** Stops a vibration that the phone does not know of. */
        const val SILENCE = "silence"

        private const val NAP = "nap"
        private const val TAG = "WatchService"
        private const val CHANNEL = "tracking"
        private const val ALARM_CHANNEL = "alarms"
        private const val NOTIFICATION = 1
        private const val ALARM_NOTIFICATION = 2
        private const val SAVE_MS = 60_000L
        /** An epoch waits this long for samples before it is stored with a gap. */
        private const val LATEST_SAMPLE_MS = 2 * WristReader.BATCH_MS + 30_000L
        private const val FLUSH_MS = 1_000L
        private const val SHORT_WORK_MS = 10_000L
        private const val LONGEST_NIGHT_MS = 16 * 3_600_000L
        private const val LONGEST_VIBRATION_MS = 10 * 60_000L
        /** How long the phone may take to ring before the watch begins alone. */
        private const val ANSWER_MS = 5_000L
        private const val LOW_PERCENT = 10

        private val current = MutableStateFlow(WatchState())

        val state: StateFlow<WatchState> = current.asStateFlow()

        /** Shows the last known alarm until the service runs. */
        fun show(plan: Plan?) = current.update { it.copy(alarm = it.alarm.copy(plan = plan)) }

        fun send(context: Context, action: String? = null, nap: Boolean = false) {
            context.startForegroundService(
                Intent(context, WatchService::class.java).setAction(action).putExtra(NAP, nap),
            )
        }
    }
}
