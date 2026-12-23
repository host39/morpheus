package com.host39.morpheus.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.host39.morpheus.night.Accent
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.night.Theme
import com.host39.morpheus.night.TonightPart
import java.time.LocalDate
import kotlinx.coroutines.launch

/** The sleep goal and what the Tonight screen shows. */
@Composable
fun SleepPreferences(preferences: Preferences, onSave: (Preferences) -> Unit) {
    var editingGoal by rememberSaveable { mutableStateOf(false) }
    var editingTonight by rememberSaveable { mutableStateOf(false) }
    val shown = TonightPart.entries - preferences.hiddenTonight
    LinkPanel("Sleep Goal", "${formatDuration(preferences.goalMinutes * 60)} Asleep") {
        editingGoal = true
    }
    LinkPanel(
        "Tonight Screen Shows",
        when (shown.size) {
            TonightPart.entries.size -> "Everything"
            0 -> "Only The Clock"
            else -> "${shown.size} Of ${TonightPart.entries.size} Parts"
        },
    ) {
        editingTonight = true
    }
    if (editingGoal) GoalSheet(preferences, onSave) { editingGoal = false }
    if (editingTonight) TonightSheet(preferences, onSave) { editingTonight = false }
}

@Composable
private fun TonightSheet(
    preferences: Preferences,
    onSave: (Preferences) -> Unit,
    onDismiss: () -> Unit,
) {
    var hidden by remember { mutableStateOf(preferences.hiddenTonight) }
    BottomSheet(
        "Tonight Screen Shows",
        "Save",
        { onSave(preferences.copy(hiddenTonight = hidden)) },
        onDismiss,
    ) {
        TonightPart.entries.forEach { part ->
            SettingRow(part.label) {
                Switch(
                    part !in hidden,
                    { shown -> hidden = if (shown) hidden - part else hidden + part },
                    Modifier.semantics { contentDescription = "Show ${part.label}" },
                )
            }
        }
        Hint("The bedtime check always shows while something needs you.")
    }
}

@Composable
fun LookPanel(preferences: Preferences, onSave: (Preferences) -> Unit) {
    val dark = preferences.theme.isDark()
    Panel {
        Choice("Theme", Theme.entries, preferences.theme, Theme::label) {
            onSave(preferences.copy(theme = it))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SettingRow("Accent Color") {
            Row(
                Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Accent.entries.forEach { accent ->
                    ColorChoice(
                        accent.toColor(dark),
                        "Accent Color ${accent.label}",
                        accent == preferences.accent,
                    ) {
                        onSave(preferences.copy(accent = accent))
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SettingRow("Dim Amber Screen While Tracking") {
            Switch(
                preferences.dimsTracking,
                { onSave(preferences.copy(dimsTracking = it)) },
                Modifier.semantics { contentDescription = "Dim Amber Screen While Tracking" },
            )
        }
    }
}

@Composable
private fun ColorChoice(
    color: Color,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val ring = if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent
    Box(
        Modifier.size(48.dp)
            .clip(CircleShape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(8.dp)
            .border(2.dp, ring, CircleShape)
            .padding(4.dp)
            .background(color, CircleShape),
    )
}

/** Takes everything out of the app, or deletes it. */
@Composable
fun DataPanel(model: MorpheusViewModel, hasAccount: Boolean) {
    val scope = rememberCoroutineScope()
    var deleting by rememberSaveable { mutableStateOf(false) }
    var result by rememberSaveable { mutableStateOf<String?>(null) }
    val export =
        rememberLauncherForActivityResult(CreateDocument("application/x-ndjson")) { file ->
            if (file == null) return@rememberLauncherForActivityResult
            scope.launch {
                result = "Exporting"
                result = model.export(file) ?: "Exported. The file is not encrypted."
            }
        }
    val colors = MaterialTheme.colorScheme
    Panel {
        SettingRow("Export All Nights") {
            SmallButton("Export") { export.launch("morpheus-${LocalDate.now()}.ndjson") }
        }
        Hint("Every night with its readings and notes, your alarms and settings.")
        result?.let { Text(it) }
        HorizontalDivider(color = colors.outlineVariant)
        SettingRow("Delete All Sleep Data") {
            TextButton(onClick = { deleting = true }) { Text("Delete", color = colors.error) }
        }
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete All Sleep Data?") },
            text = {
                val places =
                    if (hasAccount) {
                        "this phone, and with the next sync from your server and your other devices"
                    } else {
                        "this phone"
                    }
                Text(
                    "Every night, nap, reading and past alarm is deleted from $places. Your " +
                        "alarms and settings stay. This cannot be undone.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        model.deleteSleepData()
                        deleting = false
                    },
                ) {
                    Text("Delete Everything", color = colors.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}
