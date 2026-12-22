package com.host39.morpheus.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.host39.morpheus.MainActivity

/** Has [Alarms.wake] called at the next moment that matters. */
interface AlarmScheduler {
    /**
     * Replaces the last call. While an alarm rings the phone also calls once a minute, which brings
     * the sound back if the system stopped the app.
     */
    fun schedule(atMs: Long?, isRinging: Boolean)
}

/** Android 12 lets the user take the right to exact alarms away. */
fun canScheduleExactly(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

class PhoneScheduler(private val context: Context) : AlarmScheduler {
    private val manager = context.getSystemService(AlarmManager::class.java)

    private val wakeUp: PendingIntent
        get() =
            PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, AlarmReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )

    override fun schedule(atMs: Long?, isRinging: Boolean) {
        val guardAtMs = System.currentTimeMillis() + GUARD_MS
        when {
            isRinging && (atMs == null || atMs > guardAtMs) -> scheduleGuard(guardAtMs)
            atMs == null -> manager.cancel(wakeUp)
            !canScheduleExactly(context) ->
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, wakeUp)
            else -> {
                val open =
                    PendingIntent.getActivity(
                        context,
                        0,
                        Intent(context, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE,
                    )
                // The only kind that also rings on time in every battery saving mode.
                manager.setAlarmClock(AlarmManager.AlarmClockInfo(atMs, open), wakeUp)
            }
        }
    }

    private fun scheduleGuard(atMs: Long) {
        if (canScheduleExactly(context)) {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, wakeUp)
        } else {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, wakeUp)
        }
    }

    private companion object {
        const val GUARD_MS = 60_000L
    }
}
