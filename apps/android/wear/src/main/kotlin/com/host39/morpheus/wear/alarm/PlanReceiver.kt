package com.host39.morpheus.wear.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.host39.morpheus.wear.MainActivity
import com.host39.morpheus.wear.Plan
import com.host39.morpheus.wear.WatchService

/** Runs when an alarm of the phone is due, and after a restart or an update of the watch. */
class PlanReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) =
        WatchService.send(context, WatchService.DUE)
}

/** Has the watch wake up at the time of [plan]. It replaces the last one. */
fun schedule(context: Context, plan: Plan?) {
    val manager = context.getSystemService(AlarmManager::class.java)
    val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    val wakeUp =
        PendingIntent.getBroadcast(context, 0, Intent(context, PlanReceiver::class.java), flags)
    if (plan == null || !plan.alarm.vibrates) {
        manager.cancel(wakeUp)
        return
    }
    val isExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()
    if (isExact) {
        val show =
            PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), flags)
        manager.setAlarmClock(AlarmManager.AlarmClockInfo(plan.atMs, show), wakeUp)
    } else {
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, plan.atMs, wakeUp)
    }
}
