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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.host39.morpheus.clips.ClipStore
import com.host39.morpheus.clips.playClip
import com.host39.morpheus.domain.SoundEvent
import com.host39.morpheus.domain.SoundKind
import com.host39.morpheus.recording.canListen
import com.host39.morpheus.report.NightReport
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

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
            "Sounds are judged on this phone. Audio is never sent. Saving short clips is off by default and needs a separate choice in Settings.",
        )
        if (refused) Hint("Allow the microphone for Morpheus in the Android settings first.")
    }
}

@Composable
fun ClipSetting(model: MorpheusViewModel, listens: Boolean) {
    val state by model.clips.state.collectAsStateWithLifecycle()
    val available = listens && canListen(LocalContext.current)
    Panel {
        SettingRow("Save Sound Clips") {
            Switch(
                checked = state.enabled,
                onCheckedChange = model::saveClips,
                enabled = !state.failed && (available || state.enabled),
                modifier = Modifier.semantics { contentDescription = "Save Sound Clips" },
            )
        }
        Hint(
            "A one-second clip can include other people’s voices. Clips stay on this phone for up to 7 days, with at most 20 per night and 100 on the phone.",
        )
        Hint("Turning off clips or listening deletes saved clips.")
        if (!available) Hint("Turn on Listen For Snoring on Tonight first.")
        if (state.failed)
            Hint(
                "Clip storage failed. Files may still be on this phone. Use Delete All Clips to retry.",
            )
        if (state.clips.isNotEmpty() || state.failed) {
            TextButton(onClick = model::deleteClips) { Text("Delete All Clips") }
        }
    }
}

/** What was heard, or nothing when the microphone was off. */
@Composable
fun SoundPanel(report: NightReport, clips: ClipStore) {
    val sounds = report.sounds
    if (sounds.listenedSeconds == 0u && sounds.events.isEmpty()) return
    var showsAll by rememberSaveable(report.night.id) { mutableStateOf(false) }
    val snoring = sounds.snoringSeconds.toInt()
    val state by clips.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var playing by remember { mutableStateOf<Job?>(null) }
    var failed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(report.night.id, clips, state.clips) {
        onPauseOrDispose { playing?.cancel() }
    }
    Panel {
        Text(
            "Sounds",
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        if (sounds.listenedSeconds > 0u) {
            SettingRow("Snoring") {
                Text(
                    if (snoring == 0) "None Heard"
                    else {
                        val share = snoring * 100.0 / sounds.listenedSeconds.toInt()
                        "${formatDuration(snoring)} · ${formatShare(share)}"
                    },
                )
            }
        } else {
            Hint("Too little microphone coverage to estimate a snoring share.")
        }
        val longest =
            sounds.events
                .sortedByDescending { it.interval.endMs - it.interval.startMs }
                .take(FEW_EVENTS)
        val shown = if (showsAll) sounds.events else longest.sortedBy { it.interval.startMs }
        shown.forEach { event ->
            SoundRow(event, report)
            val clip =
                state.clips.firstOrNull {
                    it.night == report.night.id &&
                        it.kind == event.kind &&
                        it.sampleMs - report.night.startedAtMs in
                            event.interval.startMs until event.interval.endMs
                }
            if (clip != null) {
                val time = formatTime(report.night.localTime(event.interval.startMs))
                TextButton(
                    onClick = {
                        playing?.cancel()
                        playing = scope.launch { failed = !playClip(clips, clip) }
                    },
                    modifier =
                        Modifier.semantics {
                            contentDescription = "Play ${event.kind.label} Clip At $time"
                        },
                ) {
                    Text("Play Clip")
                }
            }
        }
        if (failed) Hint("This clip could not be played.")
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
