package com.host39.morpheus.alarm

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.host39.morpheus.MorpheusApplication
import com.host39.morpheus.ui.MorpheusTheme
import com.host39.morpheus.ui.RingScreen

/** Shows the alarm that rings over the lock screen, and closes once none does. */
class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val alarms = (application as MorpheusApplication).alarms
        setContent {
            val state by alarms.state.collectAsStateWithLifecycle()
            val active = state.current
            LaunchedEffect(active == null) { if (active == null) finish() }
            if (active != null) {
                MorpheusTheme {
                    RingScreen(
                        active,
                        onSnooze = { alarms.snooze(active.ring) },
                        onDismiss = { alarms.dismiss(active.ring) },
                        onAwake = { alarms.confirmAwake(active.ring) },
                        onStop = { alarms.stop(active.ring) },
                    )
                }
            }
        }
    }

    /** The volume buttons are the first thing a sleepy hand finds. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean =
        keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
            super.onKeyDown(keyCode, event)

    companion object {
        fun createIntent(context: Context): Intent =
            Intent(context, RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
