package com.host39.morpheus.recording

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.host39.morpheus.MorpheusApplication
import kotlin.concurrent.thread

/** Continues the sync, and a night that a restart of the phone interrupted. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        thread {
            val app = context.applicationContext as MorpheusApplication
            app.startUnlocked()
            val store = app.nights
            if (store.findRunning() != null) NightService.send(context)
            pending.finish()
        }
    }
}
