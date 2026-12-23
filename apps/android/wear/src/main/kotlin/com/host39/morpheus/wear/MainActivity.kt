package com.host39.morpheus.wear

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.host39.morpheus.link.Answer
import com.host39.morpheus.wear.ui.AlarmScreen
import com.host39.morpheus.wear.ui.HomeScreen
import com.host39.morpheus.wear.ui.MorpheusTheme
import com.host39.morpheus.wear.ui.TrackingScreen
import com.host39.morpheus.wear.ui.WristSettings

/** Shows the alarm, the recording or the start, whichever matters most now. */
class MainActivity : ComponentActivity() {
    private val memory by lazy { (application as WearApplication).memory }
    private var settings by mutableStateOf<WristSettings?>(null)
    /** What to do once the wearer has answered the questions of Android. */
    private var afterAnswer: (() -> Unit)? = null

    private val askFirst =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            memory.hasAsked = true
            afterAnswer?.invoke()
            afterAnswer = null
        }
    private val askInBackground =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { readSettings() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) startIfAsked(intent)
        setContent {
            val state by WatchService.state.collectAsStateWithLifecycle()
            MorpheusTheme {
                val ring = state.alarm.current
                val tracking = state.tracking
                val settings = settings
                when {
                    ring != null ->
                        AlarmScreen(
                            ring,
                            onAnswer = { send(ACTIONS.getValue(it)) },
                            onSilence = { send(WatchService.SILENCE) },
                        )
                    tracking != null ->
                        TrackingScreen(
                            tracking,
                            state.connected,
                            onPause = { send(WatchService.PAUSE) },
                            onResume = { send(WatchService.RESUME) },
                            onStop = { send(WatchService.STOP) },
                        )
                    settings != null ->
                        HomeScreen(
                            state,
                            settings,
                            onStart = ::start,
                            onFollow = ::follow,
                            onAllow = {
                                afterAnswer = { send() }
                                askFirst.launch(Permissions.first.toTypedArray())
                            },
                            onAllowInBackground = {
                                Permissions.heartRateInBackground?.let(askInBackground::launch)
                            },
                        )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        startIfAsked(intent)
    }

    override fun onResume() {
        super.onResume()
        readSettings()
        // Looks for the phone, and continues a night after the system stopped the service.
        if (Permissions.hasBluetooth(this) || memory.hasAsked) send()
    }

    /** The button of the tile. */
    private fun startIfAsked(intent: Intent) {
        if (intent.getBooleanExtra(START, false)) start(nap = false)
    }

    /** Asks once. Whatever the wearer answers, the night starts with what is allowed. */
    private fun start(nap: Boolean) {
        if (memory.hasAsked || Permissions.hasAll(this)) {
            send(WatchService.START, nap)
        } else {
            afterAnswer = { send(WatchService.START, nap) }
            askFirst.launch(Permissions.first.toTypedArray())
        }
    }

    private fun follow(follows: Boolean) {
        memory.follows = follows
        readSettings()
        send()
    }

    private fun send(action: String? = null, nap: Boolean = false) =
        WatchService.send(this, action, nap)

    private fun readSettings() {
        settings =
            WristSettings(
                follows = memory.follows,
                hasHeartRate = Permissions.hasHeartRate(this),
                hasHeartRateInBackground = Permissions.hasHeartRateInBackground(this),
                hasBluetooth = Permissions.hasBluetooth(this),
            )
    }

    companion object {
        /** Extra that starts a night at once. */
        const val START = "start"

        private val ACTIONS =
            mapOf(
                Answer.SNOOZE to WatchService.SNOOZE,
                Answer.DISMISS to WatchService.DISMISS,
                Answer.AWAKE to WatchService.AWAKE,
            )
    }
}
