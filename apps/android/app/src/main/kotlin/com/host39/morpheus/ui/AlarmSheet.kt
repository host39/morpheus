package com.host39.morpheus.ui

import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import com.host39.morpheus.R
import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.alarm.Alarms
import com.host39.morpheus.alarm.ChallengeKind
import com.host39.morpheus.alarm.ChallengeUse
import com.host39.morpheus.alarm.Difficulty
import com.host39.morpheus.alarm.Ring
import com.host39.morpheus.alarm.StoredAlarm
import java.time.DayOfWeek
import java.time.LocalTime

private const val TIME_STEP_MINUTES = 5L

/** Edits an alarm, or makes a new one when [stored] is null. */
@Composable
fun AlarmSheet(
    stored: StoredAlarm?,
    onSave: (Alarm) -> Unit,
    change: ((Alarms) -> Unit) -> Unit,
    onClose: () -> Unit,
) {
    var alarm by remember { mutableStateOf(stored?.alarm ?: Alarm(time = LocalTime.of(7, 0))) }
    BottomSheet(
        if (stored == null) "New Alarm" else "Edit Alarm",
        "Save",
        // Saving is a decision to use it. A skipped day belongs to the times before.
        onSave = { onSave(alarm.copy(enabled = true, skippedDay = null)) },
        onDismiss = onClose,
    ) {
        TimeRow(alarm.time) { alarm = alarm.copy(time = it) }
        OutlinedTextField(
            alarm.label,
            { alarm = alarm.copy(label = it) },
            Modifier.fillMaxWidth(),
            label = { Text("Label") },
            singleLine = true,
        )
        DayRow(alarm.days) { alarm = alarm.copy(days = it) }
        SmartSection(alarm) { alarm = it }
        SnoozeSection(alarm) { alarm = it }
        ChallengeSection(alarm) { alarm = it }
        AwakeSection(alarm) { alarm = it }
        SoundSection(alarm) { alarm = it }
        if (stored != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                fun run(action: (Alarms) -> Unit) {
                    change(action)
                    onClose()
                }
                if (stored.alarm.days.isNotEmpty() && stored.nextAtMs != null) {
                    SecondaryButton("Skip Next", Modifier.weight(1f)) {
                        run { it.skipNext(stored) }
                    }
                }
                SecondaryButton("Test", Modifier.weight(1f)) { run { it.test(stored.alarm) } }
            }
            TextButton(
                onClick = {
                    change { it.delete(stored.alarm) }
                    onClose()
                },
                Modifier.fillMaxWidth(),
            ) {
                Text("Delete Alarm", color = MaterialTheme.colorScheme.error)
            }
            Text(
                "The test rings now with the rules that were saved last.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun TimeRow(time: LocalTime, onChange: (LocalTime) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    val (clock, period) = splitTime(time)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SquareButton(R.drawable.ic_remove, "Time Earlier") {
            onChange(time.minusMinutes(TIME_STEP_MINUTES))
        }
        Row(
            Modifier.clickable(onClickLabel = "Type The Time", role = Role.Button) { typing = true }
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(clock, Modifier.alignByBaseline(), style = MaterialTheme.typography.displayMedium)
            if (period.isNotEmpty()) {
                Text(
                    period,
                    Modifier.alignByBaseline(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        SquareButton(R.drawable.ic_add, "Time Later") {
            onChange(time.plusMinutes(TIME_STEP_MINUTES))
        }
    }
    if (typing) TimeDialog("Alarm Time", time, onChange) { typing = false }
}

@Composable
private fun DayRow(days: Set<DayOfWeek>, onChange: (Set<DayOfWeek>) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            DayOfWeek.entries.forEach { day ->
                val selected = day in days
                Pill(
                    formatInitial(day),
                    selected,
                    description = formatDayName(day),
                    role = Role.Checkbox,
                    color = MorpheusTheme.graphs.asleep,
                ) {
                    onChange(if (selected) days - day else days + day)
                }
            }
        }
        Text(
            if (days.isEmpty()) "Rings Once" else formatDays(days),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SmartSection(alarm: Alarm, onChange: (Alarm) -> Unit) {
    val on = alarm.smartMinutes > 0
    Section("Smart Wake", on, { onChange(alarm.copy(smartMinutes = if (it) 30 else 0)) }) {
        if (!on) return@Section
        Choice("Window", listOf(15, 30, 45), alarm.smartMinutes, ::formatMinutes) {
            onChange(alarm.copy(smartMinutes = it))
        }
        WindowBar(alarm.smartMinutes)
        val earliest = alarm.time.minusMinutes(alarm.smartMinutes.toLong())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Earliest ${formatTime(earliest)}")
            Text(
                "Latest ${formatTime(alarm.time)}, Always",
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        Hint("While you track sleep, it rings when you move in light sleep. This is an estimate.")
    }
}

/** The window within the hour and a half around the alarm. */
@Composable
private fun WindowBar(minutes: Int) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth()
            .padding(vertical = 6.dp)
            .height(6.dp)
            .clip(CircleShape)
            .background(colors.surfaceContainerHighest)
            .drawBehind {
                val start = size.width * (60 - minutes) / 90
                val length = size.width * minutes / 90
                val corner = CornerRadius(size.height / 2)
                drawRoundRect(
                    colors.tertiary,
                    Offset(start, 0f),
                    Size(length, size.height),
                    corner,
                )
            },
    )
}

@Composable
private fun SnoozeSection(alarm: Alarm, onChange: (Alarm) -> Unit) {
    Section("Snooze") {
        Choice(
            "Allowed",
            (0..3).toList(),
            alarm.snoozeLimit,
            { if (it == 0) "None" else "$it" },
        ) {
            onChange(alarm.copy(snoozeLimit = it))
        }
        if (alarm.snoozeLimit > 0) {
            Choice("Length", listOf(5, 9, 15), alarm.snoozeMinutes, ::formatMinutes) {
                onChange(alarm.copy(snoozeMinutes = it))
            }
        }
    }
}

@Composable
private fun ChallengeSection(alarm: Alarm, onChange: (Alarm) -> Unit) {
    var practicing by remember { mutableStateOf(false) }
    Section("Wake-Up Challenge") {
        Choice("Needed For", ChallengeUse.entries, alarm.challengeUse, ChallengeUse::label) {
            onChange(alarm.copy(challengeUse = it))
        }
        if (alarm.challengeUse == ChallengeUse.NEVER) return@Section
        Choice("Task", ChallengeKind.entries, alarm.challenge, ChallengeKind::label) {
            onChange(alarm.copy(challenge = it))
        }
        if (alarm.challenge == ChallengeKind.BARCODE) {
            BarcodeSetting(alarm.barcode) { onChange(alarm.copy(barcode = it)) }
        }
        Choice("Difficulty", Difficulty.entries, alarm.difficulty, Difficulty::label) {
            onChange(alarm.copy(difficulty = it))
        }
        SmallButton("Practice Now") { practicing = true }
        Hint(
            when (alarm.challenge) {
                ChallengeKind.ARITHMETIC -> "Solve three problems."
                ChallengeKind.MEMORY -> "Repeat the order in which tiles light up."
                ChallengeKind.BARCODE ->
                    "Scan a code away from your bed, such as the one on your toothpaste. " +
                        "Without the code or the camera you solve three problems."
            } + " An emergency stop is always there.",
        )
    }
    if (practicing) {
        FullScreenDialog({ practicing = false }) {
            ChallengeScreen("Practice", alarm, rings = false, onSolved = { practicing = false }) {
                NightLink("End Practice") { practicing = false }
            }
        }
    }
}

@Composable
private fun AwakeSection(alarm: Alarm, onChange: (Alarm) -> Unit) {
    val on = alarm.checkAfterMinutes > 0
    Section("Awake Check", on, { onChange(alarm.copy(checkAfterMinutes = if (it) 5 else 0)) }) {
        if (!on) return@Section
        Choice("Ask After", listOf(3, 5, 10), alarm.checkAfterMinutes, ::formatMinutes) {
            onChange(alarm.copy(checkAfterMinutes = it))
        }
        Choice("Answer In", listOf(1, 2, 5), alarm.checkAnswerMinutes, ::formatMinutes) {
            onChange(alarm.copy(checkAnswerMinutes = it))
        }
        Hint(
            "If you don't answer, the alarm rings again with no snoozes. " +
                "At most ${Ring.MOST_CHECKS} checks.",
        )
    }
}

@Composable
private fun SoundSection(alarm: Alarm, onChange: (Alarm) -> Unit) {
    val context = LocalContext.current
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            val picked =
                it.data?.let { data ->
                    IntentCompat.getParcelableExtra(
                        data,
                        RingtoneManager.EXTRA_RINGTONE_PICKED_URI,
                        Uri::class.java,
                    )
                }
            if (picked != null) onChange(alarm.copy(sound = picked.toString()))
        }
    Section("Sound") {
        SettingRow(remember(alarm.sound) { findSoundName(context, alarm.sound) }) {
            if (alarm.sound != null) {
                TextButton(onClick = { onChange(alarm.copy(sound = null)) }) { Text("Reset") }
            }
            TextButton(onClick = { picker.launch(createSoundPicker(alarm.sound)) }) {
                Text("Change")
            }
        }
        Choice(
            "Rise Gently Over",
            listOf(30, 60, 120),
            alarm.riseSeconds,
            { if (it < 60) "$it Sec" else formatMinutes(it / 60) },
        ) {
            onChange(alarm.copy(riseSeconds = it))
        }
        SettingRow("Vibrate") {
            Switch(alarm.vibrate, { onChange(alarm.copy(vibrate = it)) })
        }
    }
}

private fun createSoundPicker(sound: String?): Intent =
    Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
        .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
        .putExtra(
            RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
            sound?.toUri() ?: Settings.System.DEFAULT_ALARM_ALERT_URI,
        )

private fun findSoundName(context: Context, sound: String?): String {
    if (sound == null) return "Morpheus Chime"
    return RingtoneManager.getRingtone(context, sound.toUri())?.getTitle(context) ?: "Sound"
}

private fun formatMinutes(minutes: Int): String = "$minutes Min"

/** Settings that belong together, with a switch for all of them if there is [onSwitch]. */
@Composable
private fun Section(
    title: String,
    on: Boolean = true,
    onSwitch: ((Boolean) -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                if (onSwitch != null) {
                    Switch(on, onSwitch, Modifier.semantics { contentDescription = title })
                }
            }
            content()
        }
    }
}
