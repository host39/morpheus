package com.host39.morpheus.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.host39.morpheus.domain.SoundEvent
import com.host39.morpheus.domain.SoundKind
import com.host39.morpheus.recording.canListen
import com.host39.morpheus.report.NightReport

private const val FEW_EVENTS = 5

/** Turns listening on, which is off until the user has read what it does. */
@Composable
fun ListeningSetting(on: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    var refused by rememberSaveable { mutableStateOf(false) }
    val askMicrophone =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            refused = !granted
            onChange(granted)
        }
    Panel {
        SettingRow("Listen For Snoring") {
            Switch(
                on && canListen(context),
                {
                    if (it && !canListen(context)) {
                        askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        onChange(it)
                    }
                },
                Modifier.semantics { contentDescription = "Listen For Snoring" },
            )
        }
        Hint(
            "Shows the noise in the room, and when there was snoring, coughing or talking. The " +
                "sound is judged on this phone second by second and never saved or sent.",
        )
        if (refused) Hint("Allow the microphone for Morpheus in the Android settings first.")
    }
}

/** What was heard, or nothing when the microphone was off. */
@Composable
fun SoundPanel(report: NightReport) {
    val sounds = report.sounds
    if (sounds.listenedSeconds == 0u) return
    var showsAll by rememberSaveable(report.night.id) { mutableStateOf(false) }
    val snoring = sounds.snoringSeconds.toInt()
    Panel {
        Text(
            "Sounds",
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        SettingRow("Snoring") {
            Text(
                if (snoring == 0) "None Heard"
                else {
                    val share = snoring * 100.0 / sounds.listenedSeconds.toInt()
                    "${formatDuration(snoring)} · ${formatShare(share)}"
                },
            )
        }
        val longest =
            sounds.events
                .sortedByDescending { it.interval.endMs - it.interval.startMs }
                .take(FEW_EVENTS)
        val shown = if (showsAll) sounds.events else longest.sortedBy { it.interval.startMs }
        shown.forEach { SoundRow(it, report) }
        if (sounds.events.size > FEW_EVENTS) {
            TextButton(onClick = { showsAll = !showsAll }) {
                Text(if (showsAll) "Show The Longest" else "Show All ${sounds.events.size}")
            }
        }
        Hint("Estimated on this phone. A partner, a pet or a television can sound the same.")
    }
}

@Composable
private fun SoundRow(event: SoundEvent, report: NightReport) {
    val start = formatTime(report.night.localTime(event.interval.startMs))
    val seconds = ((event.interval.endMs - event.interval.startMs) / 1000).toInt()
    val length = if (seconds < 60) "${seconds.coerceAtLeast(1)}s" else formatDuration(seconds)
    val match = if (event.kind == SoundKind.NOISE) "" else ", ${event.confidence}% Match"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("$start · ${event.kind.label}")
        Text("$length$match", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val SoundKind.label: String
    get() =
        when (this) {
            SoundKind.SNORING -> "Snoring"
            SoundKind.COUGHING -> "Coughing"
            SoundKind.TALKING -> "Talking"
            SoundKind.NOISE -> "Loud Noise"
        }
