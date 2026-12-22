package com.host39.morpheus.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.host39.morpheus.lullaby.Lullaby
import com.host39.morpheus.lullaby.Sound
import kotlin.math.roundToInt

/** The row on the Tonight screen that opens the lullabies. */
@Composable
fun LullabyPanel(
    saved: Lullaby,
    playing: Lullaby?,
    onSave: (Lullaby) -> Unit,
    onPlay: (Lullaby) -> Unit,
    onStop: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Panel(onClick = { open = true }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Lullaby")
            Text(
                when {
                    playing != null -> "${playing.label} · Playing"
                    saved.playsTonight -> "${saved.label} · ${saved.minutes} Min"
                    else -> "Off"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (open) LullabySheet(saved, playing, onSave, onPlay, onStop) { open = false }
}

@Composable
private fun LullabySheet(
    saved: Lullaby,
    playing: Lullaby?,
    onSave: (Lullaby) -> Unit,
    onPlay: (Lullaby) -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var lullaby by remember { mutableStateOf(saved.copy(playsTonight = true)) }

    /** A new sound is heard at once while another one plays. */
    fun choose(choice: Lullaby) {
        lullaby = choice
        if (playing != null) onPlay(choice)
    }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
            if (file != null) {
                // Without this the file is only readable until the phone restarts.
                context.contentResolver.takePersistableUriPermission(
                    file,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
                choose(lullaby.copy(file = file.toString()))
            }
        }
    BottomSheet(
        "Lullabies",
        "Use Tonight",
        onSave = { onSave(lullaby) },
        onDismiss = onClose,
    ) {
        Choice(
            "Sound",
            Sound.entries + null,
            lullaby.sound.takeIf { lullaby.file == null },
            { it?.label ?: "From This Phone" },
        ) {
            if (it == null) picker.launch(arrayOf("audio/*"))
            else choose(lullaby.copy(sound = it, file = null))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (playing == null) {
                SecondaryButton("Play Now", Modifier.weight(1f)) { onPlay(lullaby) }
            } else {
                SecondaryButton("Stop Playing", Modifier.weight(1f), onStop)
            }
            if (saved.playsTonight) {
                SecondaryButton("Not Tonight", Modifier.weight(1f)) {
                    onSave(lullaby.copy(playsTonight = false))
                    onClose()
                }
            }
        }
        SettingRow("Volume") { Text("${lullaby.volumePercent}%") }
        Slider(
            lullaby.volumePercent / 100f,
            { lullaby = lullaby.copy(volumePercent = (it * 100).roundToInt()) },
            Modifier.semantics { contentDescription = "Volume" },
            onValueChangeFinished = { choose(lullaby) },
        )
        Choice("Timer", listOf(15, 30, 45, 60), lullaby.minutes, { "$it Min" }) {
            lullaby = lullaby.copy(minutes = it)
        }
        Choice("Fade Out Over", listOf(1, 3, 5, 10), lullaby.fadeMinutes, { "$it Min" }) {
            lullaby = lullaby.copy(fadeMinutes = it)
        }
        SettingRow("Stop On Estimated Sleep") {
            Switch(
                lullaby.stopsOnSleep,
                { lullaby = lullaby.copy(stopsOnSleep = it) },
                Modifier.semantics { contentDescription = "Stop On Estimated Sleep" },
            )
        }
        Hint(
            "Needs sleep tracking. It still stops after ${lullaby.minutes} minutes at most. " +
                "Alarms always stop a lullaby and keep their own volume.",
        )
    }
}
