package com.host39.morpheus.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.host39.morpheus.R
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
    val shown = playing ?: saved.takeIf { it.playsTonight }
    LinkPanel(
        if (shown == null) "Lullaby" else "Lullaby · ${shown.label}",
        when {
            playing != null -> "Playing"
            shown != null -> "${shown.minutes} Min"
            else -> "Off"
        },
        sign = {
            Icon(
                painterResource(R.drawable.ic_waves),
                contentDescription = null,
                tint = MorpheusTheme.graphs.asleep,
            )
        },
    ) {
        open = true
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
    var lullaby by remember { mutableStateOf(saved.copy(playsTonight = true)) }

    /** A new sound is heard at once while another one plays. */
    fun choose(choice: Lullaby) {
        lullaby = choice
        if (playing != null) onPlay(choice)
    }

    fun play(choice: Lullaby) {
        lullaby = choice
        onPlay(choice)
    }
    BottomSheet(
        "Lullabies",
        "Use Tonight",
        onSave = { onSave(lullaby) },
        onDismiss = onClose,
        other =
            if (playing == null) SheetAction("Play Now") { onPlay(lullaby) }
            else SheetAction("Stop Playing", onStop),
    ) {
        SoundTiles(lullaby, playing, ::choose, ::play, onStop)
        if (saved.playsTonight) {
            SettingRow("Plays When Tracking Starts") {
                SmallButton("Not Tonight") {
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
            colors =
                SliderDefaults.colors(
                    inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                ),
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
                "Alarms always stop a lullaby and keep their own volume. The sounds were made " +
                "for Morpheus.",
        )
    }
}

/** The sounds of the app and one of the user. */
@Composable
private fun SoundTiles(
    lullaby: Lullaby,
    playing: Lullaby?,
    onChoose: (Lullaby) -> Unit,
    onPlay: (Lullaby) -> Unit,
    onStop: () -> Unit,
) {
    val context = LocalContext.current
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
            if (file != null) {
                // Without this the file is only readable until the phone restarts.
                context.contentResolver.takePersistableUriPermission(
                    file,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
                onChoose(lullaby.copy(file = file.toString()))
            }
        }
    fun pick() = picker.launch(arrayOf("audio/*"))

    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        (Sound.entries + null).chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { sound ->
                    val choice =
                        if (sound == null) lullaby else lullaby.copy(sound = sound, file = null)
                    val isPicker = sound == null && lullaby.file == null
                    val plays = playing != null && playing.label == choice.label && !isPicker
                    val label = if (isPicker) "Add From Phone" else choice.label
                    SoundTile(
                        label,
                        selected = !isPicker && choice.label == lullaby.label,
                        Modifier.weight(1f),
                        // A file that was picked before can be replaced by another tap.
                        onClick = { if (sound == null) pick() else onChoose(choice) },
                    ) {
                        when {
                            isPicker -> RoundButton(R.drawable.ic_add, "Pick A File", false, ::pick)
                            plays -> RoundButton(R.drawable.ic_pause, "Stop $label", true, onStop)
                            else ->
                                RoundButton(R.drawable.ic_play, "Play $label", false) {
                                    onPlay(choice)
                                }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SoundTile(
    label: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    button: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier
            .clip(MaterialTheme.shapes.large)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = "Sound $label" },
        shape = MaterialTheme.shapes.large,
        color = colors.background,
        contentColor = colors.onSurface,
        border =
            if (selected) BorderStroke(2.dp, colors.primary)
            else BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label)
            button()
        }
    }
}

@Composable
private fun RoundButton(
    @DrawableRes icon: Int,
    description: String,
    filled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick,
        Modifier.size(36.dp).semantics { contentDescription = description },
        shape = CircleShape,
        color = if (filled) colors.primary else Color.Transparent,
        contentColor = if (filled) colors.onPrimary else colors.onSurface,
        border = if (filled) null else BorderStroke(1.dp, colors.outline),
    ) {
        Icon(painterResource(icon), contentDescription = null, Modifier.padding(8.dp))
    }
}
