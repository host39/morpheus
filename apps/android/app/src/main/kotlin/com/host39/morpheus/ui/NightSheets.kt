package com.host39.morpheus.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.host39.morpheus.domain.AwakeEdit
import com.host39.morpheus.domain.Correction
import com.host39.morpheus.domain.Interval
import com.host39.morpheus.domain.Stage
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.report.NightReport
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private const val MINUTE_MS = 60_000L
private const val STEP_MS = 5 * MINUTE_MS

/** Lets the user move the times of a night and its awake periods. The readings stay as they are. */
@Composable
fun CorrectionSheet(
    report: NightReport,
    onSave: (Correction, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val night = report.night
    val statistics = report.analysis.statistics
    val endMs = report.startMs(report.analysis.epochs.size)
    var correction by remember { mutableStateOf(night.review.correction) }
    var note by remember { mutableStateOf(night.review.note) }

    // The estimate fills every time that has no correction yet.
    val intoBedMs = correction.intoBedMs ?: report.analysis.startMs
    val outOfBedMs = correction.outOfBedMs ?: endMs
    val fellAsleepMs = correction.fellAsleepMs ?: statistics.fellAsleepMs ?: intoBedMs
    val wokeUpMs = correction.wokeUpMs ?: statistics.wokeUpMs ?: outOfBedMs

    @Composable
    fun TimeRow(label: String, atMs: Long, edited: Boolean, onChange: (Long) -> Unit) {
        val time = formatTime(night.localTime(atMs))
        SettingRow(if (edited) "$label (Edited)" else label) {
            Stepper(label, time) { onChange(atMs + it * STEP_MS) }
        }
    }

    BottomSheet("Review Night", "Save", { onSave(correction, note) }, onDismiss) {
        TimeRow("Into Bed", intoBedMs, correction.intoBedMs != null) {
            if (it <= fellAsleepMs) correction = correction.copy(intoBedMs = it)
        }
        TimeRow("Fell Asleep", fellAsleepMs, correction.fellAsleepMs != null) {
            if (it in intoBedMs..<wokeUpMs) correction = correction.copy(fellAsleepMs = it)
        }
        TimeRow("Woke Up", wokeUpMs, correction.wokeUpMs != null) {
            if (it in fellAsleepMs + 1..outOfBedMs) correction = correction.copy(wokeUpMs = it)
        }
        TimeRow("Out Of Bed", outOfBedMs, correction.outOfBedMs != null) {
            if (it >= wokeUpMs) correction = correction.copy(outOfBedMs = it)
        }
        HorizontalDivider()
        Text(
            "Awake During The Night",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        fun addEdit(interval: Interval, awake: Boolean) {
            val others = correction.awakeEdits.filter { it.interval != interval }
            correction = correction.copy(awakeEdits = others + AwakeEdit(interval, awake))
        }
        fun describe(interval: Interval) =
            formatTime(night.localTime(interval.startMs)) +
                " To " +
                formatTime(night.localTime(interval.endMs))

        val edited = correction.awakeEdits.associate { it.interval to it.awake }
        statistics.awakenings
            .filter { it !in edited }
            .forEach { interval ->
                SettingRow(describe(interval)) {
                    TextButton(onClick = { addEdit(interval, awake = false) }) { Text("Remove") }
                }
            }
        correction.awakeEdits.forEach { edit ->
            val state = if (edit.awake) "Awake" else "Asleep"
            SettingRow("${describe(edit.interval)}, $state") {
                TextButton(
                    onClick = {
                        correction = correction.copy(awakeEdits = correction.awakeEdits - edit)
                    },
                ) {
                    Text("Undo")
                }
            }
        }
        findGaps(report)
            .filter { it !in edited }
            .forEach { interval ->
                SettingRow("No Readings ${describe(interval)}") {
                    TextButton(onClick = { addEdit(interval, awake = true) }) { Text("Mark Awake") }
                    TextButton(onClick = { addEdit(interval, awake = false) }) { Text("Asleep") }
                }
            }
        AwakeTimeForm(fellAsleepMs, wokeUpMs, ::describe) { addEdit(it, awake = true) }
        OutlinedTextField(
            note,
            onValueChange = { note = it },
            Modifier.fillMaxWidth(),
            label = { Text("Private Note") },
        )
        Text(
            "Original Readings Are Kept",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun findGaps(report: NightReport): List<Interval> =
    findRuns(report.analysis.epochs.map { it.stage })
        .filter { it.value == Stage.UNKNOWN }
        .map { Interval(report.startMs(it.start), report.startMs(it.end)) }

@Composable
private fun AwakeTimeForm(
    fellAsleepMs: Long,
    wokeUpMs: Long,
    describe: (Interval) -> String,
    onAdd: (Interval) -> Unit,
) {
    var interval by remember { mutableStateOf<Interval?>(null) }
    val current = interval
    if (current == null) {
        SecondaryButton("Add Awake Time") {
            val middle = (fellAsleepMs + wokeUpMs) / 2 / STEP_MS * STEP_MS
            interval = Interval(middle, middle + 2 * STEP_MS)
        }
        return
    }
    val times = describe(current).split(" To ")
    SettingRow("From") {
        Stepper("Awake From", times.first()) {
            val start = current.startMs + it * STEP_MS
            if (start in fellAsleepMs..<current.endMs) interval = current.copy(startMs = start)
        }
    }
    SettingRow("To") {
        Stepper("Awake To", times.last()) {
            val end = current.endMs + it * STEP_MS
            if (end in current.startMs + 1..wokeUpMs) interval = current.copy(endMs = end)
        }
    }
    SecondaryButton("Add This Time") {
        onAdd(current)
        interval = null
    }
}

/** Adds a night that was not recorded. */
@Composable
fun ManualNightSheet(
    onSave: (startedAtMs: Long, nap: Boolean, correction: Correction) -> Unit,
    onDismiss: () -> Unit,
) {
    val today = remember { LocalDate.now() }
    var nap by remember { mutableStateOf(false) }
    var daysAgo by remember { mutableStateOf(1L) }
    // Minutes since midnight of the chosen day.
    var times by remember { mutableStateOf(NIGHT_TIMES) }
    val day = today.minusDays(daysAgo)

    fun toMs(minutes: Long): Long =
        day.atTime(LocalTime.MIDNIGHT)
            .plusMinutes(minutes)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

    fun save() {
        val (intoBed, fellAsleep, wokeUp, outOfBed) = times.map(::toMs)
        val correction =
            Correction(
                intoBedMs = 0,
                fellAsleepMs = fellAsleep - intoBed,
                wokeUpMs = wokeUp - intoBed,
                outOfBedMs = outOfBed - intoBed,
                awakeEdits = emptyList(),
            )
        onSave(intoBed, nap, correction)
    }

    BottomSheet("Add Night By Hand", if (nap) "Add Nap" else "Add Night", ::save, onDismiss) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                !nap,
                onClick = {
                    nap = false
                    times = NIGHT_TIMES
                    daysAgo = maxOf(daysAgo, 1)
                },
                label = { Text("Night") },
            )
            FilterChip(
                nap,
                onClick = {
                    nap = true
                    times = NAP_TIMES
                },
                label = { Text("Nap") },
            )
        }
        SettingRow(if (nap) "Day" else "Evening") {
            Stepper("Day", formatDay(day)) {
                daysAgo = (daysAgo - it).coerceAtLeast(if (nap) 0 else 1)
            }
        }
        TIME_LABELS.forEachIndexed { index, label ->
            SettingRow(label) {
                val time = day.atTime(LocalTime.MIDNIGHT).plusMinutes(times[index])
                Stepper(label, formatTime(time)) { step ->
                    val changed = times.toMutableList().also { it[index] += step * 5L }
                    val inOrder = changed.zipWithNext().all { (before, after) -> before <= after }
                    if (
                        inOrder &&
                            changed[1] < changed[2] &&
                            toMs(changed[3]) <= System.currentTimeMillis()
                    ) {
                        times = changed
                    }
                }
            }
        }
        Text(
            "No Sensor Data · Shown As Entered By Hand",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val TIME_LABELS = listOf("Into Bed", "Fell Asleep", "Woke Up", "Out Of Bed")
private val NIGHT_TIMES = listOf(23 * 60L, 23 * 60L + 20, 31 * 60L, 31 * 60L + 10)
private val NAP_TIMES = listOf(14 * 60L, 14 * 60L + 5, 14 * 60L + 30, 14 * 60L + 35)

@Composable
fun ArrangeSheet(preferences: Preferences, onSave: (Preferences) -> Unit, onDismiss: () -> Unit) {
    var draft by remember { mutableStateOf(preferences) }
    BottomSheet("Arrange Graphs", "Save", { onSave(draft) }, onDismiss) {
        draft.graphs.forEachIndexed { index, graph ->
            SettingRow(graph.label) {
                if (index > 0) {
                    TextButton(
                        onClick = {
                            val graphs = draft.graphs.toMutableList()
                            graphs.add(index - 1, graphs.removeAt(index))
                            draft = draft.copy(graphs = graphs)
                        },
                    ) {
                        Text("Move Up")
                    }
                }
                Switch(
                    checked = graph !in draft.hiddenGraphs,
                    onCheckedChange = { shown ->
                        val hidden =
                            if (shown) draft.hiddenGraphs - graph else draft.hiddenGraphs + graph
                        draft = draft.copy(hiddenGraphs = hidden)
                    },
                    Modifier.semantics { contentDescription = "Show ${graph.label}" },
                )
            }
        }
    }
}

@Composable
fun GoalSheet(preferences: Preferences, onSave: (Preferences) -> Unit, onDismiss: () -> Unit) {
    var minutes by remember { mutableStateOf(preferences.goalMinutes) }
    BottomSheet(
        "Sleep Goal",
        "Save",
        { onSave(preferences.copy(goalMinutes = minutes)) },
        onDismiss,
    ) {
        SettingRow("Sleep Per Night") {
            Stepper("Goal", formatDuration(minutes * 60)) {
                minutes = (minutes + it * 15).coerceIn(4 * 60, 12 * 60)
            }
        }
    }
}
