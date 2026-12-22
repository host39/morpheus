package com.host39.morpheus.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.host39.morpheus.MorpheusApplication

/** Runs when an alarm is due, and after a restart, an update, or a change of clock or time zone. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as MorpheusApplication).alarms.wake()
    }
}
