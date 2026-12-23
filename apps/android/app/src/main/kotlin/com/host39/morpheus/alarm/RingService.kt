package com.host39.morpheus.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.host39.morpheus.MorpheusApplication
import com.host39.morpheus.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Sounds while an alarm rings or asks whether the user is awake, and shows its screen. */
class RingService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val watch by lazy { (application as MorpheusApplication).watch.link }
    private val alarms by lazy { (application as MorpheusApplication).alarms }
    private lateinit var wakeLock: PowerManager.WakeLock
    private var sound: AlarmSound? = null
    /** Lets the watch vibrate first, if the user wants that. */
    private var soundDelay: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wakeLock =
            getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "morpheus:alarm")
        wakeLock.acquire(Ring.LONGEST_SOUND_MS)
        show(alarms.state.value.current)
        scope.launch {
            alarms.state
                .map { it.current }
                .distinctUntilChangedBy { it?.ring?.id to it?.ring?.phase }
                .collect { follow(it) }
        }
        scope.launch {
            while (true) {
                delay(GUARD_MS)
                alarms.wake()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android wants this after every start.
        show(alarms.state.value.current)
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        sound?.stop()
        if (wakeLock.isHeld) wakeLock.release()
        super.onDestroy()
    }

    private fun follow(active: ActiveRing?) {
        soundDelay?.cancel()
        sound?.stop()
        sound = null
        if (active == null) {
            stopSelf()
            return
        }
        show(active)
        if (active.ring.phase == Phase.RINGING) {
            soundDelay = scope.launch {
                watch.awaitSound(active)
                sound = AlarmSound(this@RingService, active.alarm).also(AlarmSound::start)
            }
        }
        // Android ignores this unless the app is open. The notification covers the other cases.
        startActivity(RingActivity.createIntent(this))
    }

    private fun show(active: ActiveRing?) {
        val type =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
            } else {
                0
            }
        ServiceCompat.startForeground(this, NOTIFICATION, buildNotification(active), type)
    }

    private fun buildNotification(active: ActiveRing?): Notification {
        val channel =
            NotificationChannel(CHANNEL, "Alarms", NotificationManager.IMPORTANCE_HIGH).apply {
                // The service makes the sound, which rises and cannot be muted by accident.
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val open =
            PendingIntent.getActivity(
                this,
                0,
                RingActivity.createIntent(this),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val asking = active?.ring?.phase == Phase.ASKING
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (asking) "Are You Awake?" else "Alarm")
            .setContentText(active?.alarm?.label?.ifEmpty { null })
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val CHANNEL = "alarms"
        private const val NOTIFICATION = 2
        private const val GUARD_MS = 30_000L

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, RingService::class.java))
            } catch (error: IllegalStateException) {
                // Not allowed from the background. The next guard alarm is, within a minute.
                Log.w("RingService", "The alarm cannot sound yet", error)
            }
        }
    }
}
