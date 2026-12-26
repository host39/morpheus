package com.host39.morpheus.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.host39.morpheus.alarm.Outcome
import com.host39.morpheus.alarm.Ring
import com.host39.morpheus.clips.ClipStore
import com.host39.morpheus.domain.ScorePart
import com.host39.morpheus.domain.ScorePartKind
import com.host39.morpheus.domain.ScoreStatus
import com.host39.morpheus.night.Graph
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.night.Review
import com.host39.morpheus.night.Tag
import com.host39.morpheus.report.NightReport
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun NightScreen(
    report: NightReport,
    preferences: Preferences,
    clips: ClipStore,
    onReview: (Review) -> Unit,
    onPreferences: (Preferences) -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    var cursor by rememberSaveable(report.night.id) { mutableStateOf<Int?>(null) }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    var arranging by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val night = report.night

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val title =
            when {
                night.nap -> "Nap"
                night.day == LocalDate.now().minusDays(1) -> "Last Night"
                else -> "Night"
            }
        ScreenTitle(title, "${formatDay(night.day)} · ${describeSource(night)}", onClose)
        Headline(report, preferences.goalMinutes)
        SleepBar(report)
        HighlightTiles(report)
        report.rings.forEach { RingPanel(it) }
        ReviewPanel(night.review, onReview)
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SmallButton("Review And Correct") { reviewing = true }
            Hint("Wellness Estimate, Not Medical Advice")
        }
        ScorePanel(report)
        preferences.graphs
            .filter { it !in preferences.hiddenGraphs }
            // Most people have no watch and do not need to hear that every night.
            .filter { it != Graph.HEART_RATE || report.heartRates.any { rate -> rate != null } }
            .forEach { graph ->
                NightGraph(graph, report, cursor, onCursor = { cursor = it })
            }
        WatchPanel(report)
        SoundPanel(report, clips)
        SecondaryButton("Arrange Graphs", Modifier.fillMaxWidth()) { arranging = true }
        TextButton(onClick = { deleting = true }, Modifier.fillMaxWidth()) {
            Text("Delete", color = MaterialTheme.colorScheme.error)
        }
    }

    if (reviewing) {
        CorrectionSheet(
            report,
            onSave = { correction, note ->
                onReview(night.review.copy(correction = correction, note = note))
            },
            onDismiss = { reviewing = false },
        )
    }
    if (arranging) ArrangeSheet(preferences, onPreferences) { arranging = false }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(if (night.nap) "Delete This Nap?" else "Delete This Night?") },
            text = { Text("Its readings and your corrections are removed from this phone.") },
            confirmButton = { TextButton(onDelete) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Headline(report: NightReport, goalMinutes: Int) {
    val statistics = report.analysis.statistics
    val asleep = statistics.asleepSeconds.toInt()
    val missing = goalMinutes * 60 - asleep
    val goal =
        when {
            report.night.nap -> ""
            missing >= 60 -> " · ${formatDuration(missing)} Under Your Goal"
            else -> " · Goal Reached"
        }
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                formatDuration(asleep),
                Modifier.alignByBaseline(),
                style = MaterialTheme.typography.displayMedium,
            )
            Text(
                "Asleep",
                Modifier.alignByBaseline(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text("Of ${formatDuration(statistics.inBedSeconds.toInt())} In Bed$goal")
        if (statistics.unknownSeconds > 0u) {
            Text(
                "${formatDuration(statistics.unknownSeconds.toInt())} Without Readings",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HighlightTiles(report: NightReport) {
    val statistics = report.analysis.statistics
    val latency = statistics.latencySeconds?.let { formatDuration(it.toInt()) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tile(formatShare(statistics.efficiency), "Efficiency", Modifier.weight(1f))
        Tile(latency ?: "No Data", "To Fall Asleep", Modifier.weight(1f))
        Tile("${statistics.awakenings.size}", "Awakenings", Modifier.weight(1f))
    }
}

/** What woke the user up. */
@Composable
private fun RingPanel(ring: Ring) {
    val snoozes = if (ring.snoozes == 1) "1 Snooze" else "${ring.snoozes} Snoozes"
    val details =
        listOfNotNull(
            "Set For ${formatTime(localTime(ring.scheduledAtMs))}",
            snoozes.takeIf { ring.snoozes > 0 },
            "Awake Check".takeIf { ring.checks > 0 },
            "Not Answered".takeIf { ring.outcome == Outcome.MISSED },
            "Emergency Stop".takeIf { ring.outcome == Outcome.STOPPED },
        )
    Panel {
        Row {
            Text("Alarm At ${formatTime(localTime(ring.startedAtMs))}", Modifier.weight(1f))
            if (ring.early) Text("Smart Window", color = MaterialTheme.colorScheme.tertiary)
        }
        Text(
            details.joinToString(" · "),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private fun describeMovementSource(report: NightReport): String =
    when (report.fromWrist.count { it }) {
        0 -> "Phone"
        report.fromWrist.size -> "Watch"
        else -> "Watch And Phone"
    }

/** Leaves out whatever is unknown. */
@Composable
private fun WatchPanel(report: NightReport) {
    val heart = report.heart
    val battery =
        report.watch.mapNotNull { part ->
            part.batteryStart?.let { start -> part.batteryEnd?.let { start to it } }
        }
    val facts =
        listOfNotNull(
            heart.average?.let { "Average Heart Rate Asleep" to formatHeartRate(it) },
            heart.lowest?.let { "Lowest Heart Rate Asleep" to formatHeartRate(it) },
            "Movement Measured By"
                .takeIf { report.watch.isNotEmpty() || heart.average != null }
                ?.let { it to describeMovementSource(report) },
            battery.singleOrNull()?.let { (start, end) -> "Watch Battery" to "$start% To $end%" },
            report.watch.any { !it.complete }.takeIf { it }?.let { "Watch Data" to "Incomplete" },
        )
    if (facts.isEmpty()) return
    Panel {
        Text(
            "Watch",
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        facts.forEach { (name, value) -> Fact(name, value) }
    }
}

@Composable
private fun ScorePanel(report: NightReport) {
    val score = report.score
    Panel {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Score",
                Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                score.total?.toString() ?: "No Score",
                style =
                    if (score.total != null) MaterialTheme.typography.headlineLarge
                    else MaterialTheme.typography.titleLarge,
            )
        }
        when (score.status) {
            ScoreStatus.SCORED -> score.parts.forEach { ScoreRow(it, report) }
            ScoreStatus.NAP -> Text("Naps are not scored.")
            ScoreStatus.TOO_MANY_GAPS -> Text("Too much of this night has no readings.")
            ScoreStatus.NO_SLEEP -> Text("No sleep was found.")
        }
    }
}

@Composable
private fun ScoreRow(part: ScorePart, report: NightReport) {
    val (label, value, target) = describePart(part, report)
    val points = part.points
    Column(
        Modifier.padding(vertical = 4.dp).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label)
            Text(value, fontWeight = FontWeight.SemiBold)
        }
        if (points != null) {
            LinearProgressIndicator(
                progress = { points.toInt() / 100f },
                Modifier.fillMaxWidth().semantics { contentDescription = "$points of 100 points" },
                color = MorpheusTheme.graphs.movement,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                drawStopIndicator = {},
            )
        }
        Text(
            target,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Label, value, and the target with the difference to it. */
private fun describePart(part: ScorePart, report: NightReport): Triple<String, String, String> {
    val value = part.value
    val difference = value?.minus(part.target)
    return when (part.kind) {
        ScorePartKind.DURATION ->
            Triple(
                "Duration",
                value?.let { formatDuration(it.toInt()) } ?: "No Data",
                "Goal ${formatDuration(part.target.toInt())}" +
                    formatDifference(difference) {
                        if (it < 60) "Less Than 1 Min"
                        else formatDuration((it / 60).roundToInt() * 60)
                    },
            )
        ScorePartKind.EFFICIENCY ->
            Triple(
                "Efficiency",
                formatShare(value),
                "Target ${formatShare(part.target)}" +
                    formatDifference(difference, ::percentagePoints),
            )
        ScorePartKind.AWAKENINGS ->
            Triple(
                "Awakenings",
                value?.roundToInt()?.toString() ?: "No Data",
                "Target ${part.target.roundToInt()} or fewer" +
                    formatDifference(difference) { units(it, "Awakening") },
            )
        ScorePartKind.REGULARITY ->
            Triple(
                "Regularity",
                value?.let { "${it.roundToInt()} of 100" } ?: "Not Yet",
                if (value == null) {
                    "Appears after 5 nights in a row. ${report.regularity.pairs} of 4 pairs so far."
                } else {
                    val shift =
                        report.regularity.midpointShiftSeconds?.toInt()?.let(::formatDuration)
                    "Target ${part.target.roundToInt()}" +
                        formatDifference(difference) { units(it, "Point") } +
                        (shift?.let { " · Middle Of Sleep Moved $it" } ?: "")
                },
            )
        ScorePartKind.DEEP ->
            Triple(
                "Deep Sleep, Estimated",
                formatShare(value),
                "Target ${formatShare(part.target)}" +
                    formatDifference(difference, ::percentagePoints),
            )
        ScorePartKind.SNORING ->
            Triple(
                "Snoring, Estimated",
                if (value != null && value > 0 && value < 1) "<1%" else formatShare(value),
                if (value == null) "Too little microphone coverage."
                else
                    "Target ${formatShare(part.target)} of monitored sleep" +
                        formatDifference(difference, ::percentagePoints),
            )
    }
}

private fun formatDifference(difference: Double?, format: (Double) -> String): String =
    when {
        difference == null -> ""
        difference == 0.0 -> " · At Target"
        difference < 0 -> " · ${format(abs(difference))} Below Target"
        else -> " · ${format(difference)} Above Target"
    }

private fun percentagePoints(value: Double): String = units(value, "Percentage Point")

private fun units(value: Double, unit: String): String {
    val tenths = (value * 10).roundToInt()
    if (tenths == 0) return "Less Than 0.1 $unit"
    val number = if (tenths % 10 == 0) (tenths / 10).toString() else (tenths / 10.0).toString()
    return "$number $unit${if (tenths == 10) "" else "s"}"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewPanel(review: Review, onReview: (Review) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("How Rested Do You Feel?", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (1..5).forEach { rating ->
                val selected = review.rating == rating
                RatingButton(rating, selected, Modifier.weight(1f)) {
                    onReview(review.copy(rating = rating.takeUnless { selected }))
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tag.entries.forEach { tag ->
                val selected = tag in review.tags
                Pill(tag.label, selected, role = Role.Checkbox) {
                    val tags = if (selected) review.tags - tag else review.tags + tag
                    onReview(review.copy(tags = tags))
                }
            }
        }
        if (review.note.isNotBlank()) Text(review.note)
    }
}

@Composable
private fun RatingButton(
    rating: Int,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (selected) colors.primary else colors.surfaceContainer)
            .border(1.dp, if (selected) colors.primary else colors.outlineVariant, shape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = "$rating of 5" },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "$rating",
            color = if (selected) colors.onPrimary else colors.onSurface,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
