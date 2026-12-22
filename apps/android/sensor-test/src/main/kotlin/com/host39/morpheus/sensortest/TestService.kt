package com.host39.morpheus.sensortest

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
import androidx.core.app.ServiceCompat
import com.host39.morpheus.bindings.MotionSample
import com.host39.morpheus.domain.NightEvent
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.recorder.SensorListener
import com.host39.morpheus.recorder.SensorReader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Records raw samples through the night and measures gaps, battery use and restarts. */
class TestService : Service(), SensorListener {
    private val thread = HandlerThread("sensors")
    private lateinit var handler: Handler
    private lateinit var log: TestLog
    private var test: RunningTest? = null

    private class RunningTest(
        val reader: SensorReader,
        val wakeLock: PowerManager.WakeLock?,
        var progress: TestProgress,
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        thread.start()
        handler = Handler(thread.looper)
        log = TestLog(TestLog.find(this))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(this, NOTIFICATION, buildNotification(), serviceType())
        handler.post { if (intent?.action == STOP) stopTest() else beginTest() }
        return START_STICKY
    }

    private fun beginTest() {
        if (test != null) return
        val saved = TestProgress.load(this)
        if (saved == null || !saved.running) {
            stopSelf()
            return
        }
        val clock = saved.clock.continueAfterRestart(this)
        val isRestart = saved.elapsedMs > 0
        val progress =
            saved.copy(clock = clock, restarts = saved.restarts + if (isRestart) 1 else 0)
        val reader = SensorReader(this, clock, handler, this, intervalMs = SAMPLE_MS)
        val wakeLock =
            getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "morpheus:sensor-test")
                .takeIf { progress.keepAwake }
        wakeLock?.acquire(LONGEST_TEST_MS)
        test = RunningTest(reader, wakeLock, progress)
        if (isRestart) {
            log.addNote("restarted at ${clock.elapsedMs()} ms")
        } else {
            log.addNote(
                "phone ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
            )
            log.addNote("placement ${progress.placement.name}, keep awake ${progress.keepAwake}")
        }
        reader.start()
        handler.postDelayed(::saveRegularly, SAVE_MS)
    }

    private fun saveRegularly() {
        if (test == null) return
        save(running = true)
        handler.postDelayed(::saveRegularly, SAVE_MS)
    }

    private fun save(running: Boolean) {
        val test = test ?: return
        test.progress =
            test.progress.copy(
                running = running,
                elapsedMs = test.progress.clock.elapsedMs(),
                batteryNow = readBattery(this),
                charged = test.progress.charged || isCharging(this),
            )
        log.flush()
        test.progress.save(this)
        current.value = test.progress
    }

    private fun stopTest() {
        val running = test
        if (running == null) {
            // The system stopped the service earlier. The saved numbers are what is left.
            TestProgress.load(this)?.copy(running = false)?.let {
                it.save(this)
                current.value = it
            }
            stopSelf()
            return
        }
        running.reader.flush()
        handler.postDelayed(
            {
                running.reader.stop()
                log.addEnd(running.progress.clock.elapsedMs())
                save(running = false)
                test = null
                running.wakeLock?.release()
                stopSelf()
            },
            FLUSH_MS,
        )
    }

    override fun onDestroy() {
        thread.quitSafely()
        super.onDestroy()
    }

    override fun onMotion(sample: MotionSample) {
        log.addMotion(sample)
        test?.let { it.progress = it.progress.addSample(sample.atMs) }
    }

    override fun onLight(atMs: Long, lux: Float?) = log.addLight(atMs, lux)

    override fun onEvent(event: NightEvent) = log.addEvent(event)

    private fun buildNotification(): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(
                NotificationChannel(CHANNEL, "Running Test", NotificationManager.IMPORTANCE_LOW),
            )
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, TestActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Sensor Test Is Running")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun serviceType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
        } else {
            0
        }

    companion object {
        private const val CHANNEL = "test"
        private const val NOTIFICATION = 1
        private const val STOP = "stop"
        private const val SAMPLE_MS = 50
        private const val SAVE_MS = 30_000L
        private const val FLUSH_MS = 1_000L
        private const val LONGEST_TEST_MS = 16 * 3_600_000L

        private val current = MutableStateFlow<TestProgress?>(null)

        /** The latest numbers, or null when nothing ran since the app started. */
        val progress: StateFlow<TestProgress?> = current

        fun start(context: Context, placement: Placement, keepAwake: Boolean) {
            TestLog.find(context).delete()
            val battery = readBattery(context)
            val progress =
                TestProgress(
                    clock = NightClock.startNow(context),
                    placement = placement,
                    keepAwake = keepAwake,
                    batteryStart = battery,
                    batteryNow = battery,
                )
            progress.save(context)
            current.value = progress
            context.startForegroundService(Intent(context, TestService::class.java))
        }

        fun stop(context: Context) {
            context.startForegroundService(Intent(context, TestService::class.java).setAction(STOP))
        }
    }
}
