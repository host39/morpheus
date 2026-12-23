package com.host39.morpheus.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.host39.morpheus.link.Access
import com.host39.morpheus.link.Signals
import com.host39.morpheus.watch.BluetoothListener
import com.host39.morpheus.watch.LinkState
import com.host39.morpheus.watch.Watch
import com.host39.morpheus.watch.WatchAlarm
import com.host39.morpheus.watch.WatchChoice

/** The settings of the watch, and what it can do. */
@Composable
fun WatchPanel(watch: Watch) {
    val context = LocalContext.current
    val choice by watch.settings.choice.collectAsStateWithLifecycle()
    val state by watch.link.state.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf(false) }
    // Android does not tell when the user has answered.
    var answers by remember { mutableIntStateOf(0) }
    val address = choice.address
    val isCompanion = remember(address, answers) { address?.let(watch.companion::isKnown) }

    val askCompanion =
        rememberLauncherForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult(),
        ) {
            answers++
            watch.retry()
        }
    fun requestCompanion(address: String) =
        watch.companion.request(address) {
            askCompanion.launch(IntentSenderRequest.Builder(it).build())
        }
    val askBluetooth =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            choosing = it
        }

    if (address == null) {
        Panel {
            Text(
                "Install Morpheus on your Wear OS watch too. It measures movement and heart rate " +
                    "on your wrist, starts and stops a night, and vibrates for alarms.",
            )
            PrimaryButton("Choose Your Watch", Modifier.fillMaxWidth()) {
                if (BluetoothListener.isAllowed(context)) choosing = true
                else askBluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
    } else {
        ChosenWatch(choice, state, watch)
        if (isCompanion == false) {
            Panel {
                Text("Android may close the app at night. Allow the watch to reach it anyway.")
                SecondaryButton("Allow", Modifier.fillMaxWidth()) { requestCompanion(address) }
            }
        }
        Hint(explain(choice.alarm))
    }

    if (choosing) {
        PairedDevices(
            watch.listener.listPaired(),
            onChoose = {
                choosing = false
                watch.settings.save(it.copy(alarm = choice.alarm))
                it.address?.let(::requestCompanion)
            },
            onDismiss = { choosing = false },
        )
    }
}

@Composable
private fun ChosenWatch(choice: WatchChoice, state: LinkState, watch: Watch) {
    val line = MaterialTheme.colorScheme.outlineVariant
    Panel {
        SettingRow(choice.name) { SmallButton("Forget", onClick = watch::forget) }
        HorizontalDivider(color = line)
        Fact("Connection", describeLink(state))
        if (state.oldVersion) {
            Text(
                "The apps on the phone and the watch have different versions. Update both.",
                color = MaterialTheme.colorScheme.error,
            )
        }
        state.hello?.signals?.let { signals ->
            describe(signals).forEach { (name, value) ->
                HorizontalDivider(color = line)
                Fact(name, value)
            }
        }
        HorizontalDivider(color = line)
        Choice(
            "Vibrate For Alarms",
            WatchAlarm.entries,
            choice.alarm,
            WatchAlarm::label,
        ) {
            watch.settings.save(choice.copy(alarm = it))
        }
    }
}

@Composable
private fun PairedDevices(
    devices: List<WatchChoice>,
    onChoose: (WatchChoice) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by remember { mutableStateOf(devices.firstOrNull()) }
    BottomSheet(
        "Choose Your Watch",
        "Use This Watch",
        onSave = { selected?.let(onChoose) },
        onDismiss = onDismiss,
        canSave = selected != null,
    ) {
        if (devices.isEmpty()) {
            Text("No device is paired. Set up the watch with its own app first, then come back.")
        } else {
            Choice("Paired With This Phone", devices, selected, { it?.name.orEmpty() }) {
                selected = it
            }
        }
    }
}

fun describeLink(state: LinkState): String =
    if (!state.connected) "Not Connected"
    else listOfNotNull("Connected", state.status?.battery?.let { "$it%" }).joinToString(" · ")

private fun describe(signals: Signals): List<Pair<String, String>> {
    val missing = "Not On This Watch"
    val unused = "Available, Not Recorded"
    return listOf(
        "Movement" to if (signals.motion) "Recorded" else missing,
        "Heart Rate" to
            when (signals.heartRate) {
                Access.AVAILABLE -> "Recorded"
                Access.DENIED -> "Not Allowed On The Watch"
                Access.MISSING -> missing
            },
        "Beat Intervals" to if (signals.beatIntervals) unused else missing,
        "Blood Oxygen" to if (signals.bloodOxygen) unused else missing,
    )
}

private fun explain(alarm: WatchAlarm): String =
    when (alarm) {
        WatchAlarm.OFF -> "Only the phone wakes you."
        WatchAlarm.TOGETHER -> "The watch vibrates while the phone sounds."
        WatchAlarm.FIRST ->
            "The watch vibrates for one minute before the phone sounds. When the watch does not " +
                "answer, the phone sounds at once."
    }
