package com.host39.morpheus.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.host39.morpheus.R
import com.host39.morpheus.domain.AwakeEdit
import com.host39.morpheus.domain.Correction
import com.host39.morpheus.domain.Interval
import com.host39.morpheus.domain.Stage
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.report.NightReport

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
    fun TimeRow(
        label: String,
        atMs: Long,
        edited: Boolean,
        estimated: Boolean = false,
        onChange: (Long) -> Unit,
    ) {
        val colors = MaterialTheme.colorScheme
        Row(
            Modifier.padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The mark goes below the name where both do not fit.
            FlowRow(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label)
                if (edited) Mark("Edited", colors.tertiary)
                else if (estimated) Mark("Estimate", colors.onSurfaceVariant)
            }
            Stepper(label, formatTime(night.localTime(atMs))) { onChange(atMs + it * STEP_MS) }
        }
        HorizontalDivider(color = colors.outlineVariant)
    }

    BottomSheet("Review Night", "Save", { onSave(correction, note) }, onDismiss) {
        TimeRow("Into Bed", intoBedMs, correction.intoBedMs != null) {
            if (it <= fellAsleepMs) correction = correction.copy(intoBedMs = it)
        }
        TimeRow("Fell Asleep", fellAsleepMs, correction.fellAsleepMs != null, true) {
            if (it in intoBedMs..<wokeUpMs) correction = correction.copy(fellAsleepMs = it)
        }
        TimeRow("Woke Up", wokeUpMs, correction.wokeUpMs != null, true) {
            if (it in fellAsleepMs + 1..outOfBedMs) correction = correction.copy(wokeUpMs = it)
        }
        TimeRow("Out Of Bed", outOfBedMs, correction.outOfBedMs != null) {
            if (it >= wokeUpMs) correction = correction.copy(outOfBedMs = it)
        }
        GroupTitle("Awake During The Night")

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
                    SmallButton("Remove") { addEdit(interval, awake = false) }
                }
            }
        correction.awakeEdits.forEach { edit ->
            val state = if (edit.awake) "Awake" else "Asleep"
            SettingRow("${describe(edit.interval)}, $state") {
                SmallButton("Undo") {
                    correction = correction.copy(awakeEdits = correction.awakeEdits - edit)
                }
            }
        }
        findGaps(report)
            .filter { it !in edited }
            .forEach { interval ->
                Text("No Readings ${describe(interval)}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton("Mark Awake") { addEdit(interval, awake = true) }
                    SmallButton("Mark Asleep") { addEdit(interval, awake = false) }
                }
            }
        AwakeTimeForm(fellAsleepMs, wokeUpMs, ::describe) { addEdit(it, awake = true) }
        OutlinedTextField(
            note,
            onValueChange = { note = it },
            Modifier.fillMaxWidth(),
            label = { Text("Private Note") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_lock), contentDescription = null) },
        )
        Hint("Original Readings Are Kept. Charts Update After Saving.")
    }
}

@Composable
private fun Mark(text: String, color: Color) {
    Text(text, color = color, style = MaterialTheme.typography.bodySmall)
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
        SmallButton("Add Awake Time") {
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
    SmallButton("Add This Time") {
        onAdd(current)
        interval = null
    }
}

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
