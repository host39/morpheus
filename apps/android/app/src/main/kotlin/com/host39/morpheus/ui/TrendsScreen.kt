package com.host39.morpheus.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.host39.morpheus.domain.Trend
import com.host39.morpheus.domain.TrendReport
import com.host39.morpheus.night.Tag
import com.host39.morpheus.report.NightSummary
import com.host39.morpheus.report.compareNights
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Span(val label: String, val days: Int?) {
    WEEK("Week", 7),
    MONTH("30 Days", 30),
    QUARTER("90 Days", 90),
    CUSTOM("Custom", null),
}

/** What the big number and the chart below it show. */
private enum class Metric(val label: String, val average: String, val chart: TrendChart) {
    ASLEEP("Asleep", "Average Asleep", TrendChart.DURATION),
    BEDTIME("Bedtime", "Average Bedtime", TrendChart.TIMES),
    WAKE_TIME("Wake Time", "Average Wake Time", TrendChart.TIMES),
    EFFICIENCY("Efficiency", "Average Efficiency", TrendChart.EFFICIENCY),
}

/** More days leave no room for a bar on a phone. */
private const val MAX_DAYS = 200

@Composable
fun TrendsScreen(nights: List<NightSummary>, goalMinutes: Int, menu: @Composable () -> Unit) {
    // The night that ends today belongs to yesterday, so the newest period ends there.
    val lastNight = remember { LocalDate.now().minusDays(1) }
    var span by rememberSaveable { mutableStateOf(Span.WEEK) }
    var dayCount by rememberSaveable { mutableIntStateOf(7) }
    var lastDay by rememberSaveable { mutableStateOf(lastNight) }
    var picking by remember { mutableStateOf(false) }
    var metric by rememberSaveable { mutableStateOf(Metric.ASLEEP) }
    var tag by rememberSaveable { mutableStateOf<Tag?>(null) }
    val report =
        remember(nights, lastDay, dayCount, tag, goalMinutes) {
            compareNights(nights, lastDay, dayCount, tag, goalMinutes)
        }

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle(
            "Trends",
            "${formatDate(LocalDate.ofEpochDay(report.firstDay))} To ${formatDate(lastDay)}",
            action = menu,
        )
        Segments(Span.entries, span, Span::label) {
            if (it.days == null) {
                picking = true
            } else {
                span = it
                dayCount = it.days
                lastDay = lastNight
            }
        }
        TagFilter(nights, tag) { tag = it }
        if (report.trend.nights == 0u) {
            Text(
                if (tag == null) "No nights were recorded in these days."
                else "No night in these days has this tag.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Metric.entries.forEach {
                    Pill(it.label, it == metric, description = "Show ${it.label}") { metric = it }
                }
            }
            Average(metric, report, goalMinutes)
            DayChart(metric.chart, report, goalMinutes)
            SummaryTiles(report, filtered = tag != null)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            SmallButton("Earlier") { lastDay = lastDay.minusDays(dayCount.toLong()) }
            SmallButton("Later", enabled = lastDay < lastNight) {
                lastDay = minOf(lastDay.plusDays(dayCount.toLong()), lastNight)
            }
        }
    }
    if (picking) {
        RangeDialog(
            first = LocalDate.ofEpochDay(report.firstDay),
            last = lastDay,
            newest = lastNight,
            onPick = { first, last ->
                span = Span.CUSTOM
                dayCount = countDays(first, last)
                lastDay = last
            },
            onClose = { picking = false },
        )
    }
}

private fun countDays(first: LocalDate, last: LocalDate): Int =
    ChronoUnit.DAYS.between(first, last).toInt() + 1

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangeDialog(
    first: LocalDate,
    last: LocalDate,
    newest: LocalDate,
    onPick: (LocalDate, LocalDate) -> Unit,
    onClose: () -> Unit,
) {
    val state =
        rememberDateRangePickerState(
            initialSelectedStartDateMillis = toPickerMs(first),
            initialSelectedEndDateMillis = toPickerMs(last),
            selectableDates = DaysUntil(newest),
        )
    val from = state.selectedStartDateMillis?.let(::toPickedDay)
    val to = state.selectedEndDateMillis?.let(::toPickedDay)
    val tooLong = from != null && to != null && countDays(from, to) > MAX_DAYS
    DatePickerDialog(
        onDismissRequest = onClose,
        confirmButton = {
            TextButton(
                onClick = {
                    if (from != null && to != null) onPick(from, to)
                    onClose()
                },
                enabled = from != null && to != null && !tooLong,
            ) {
                Text("Show")
            }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    ) {
        DateRangePicker(
            state,
            Modifier.weight(1f),
            title = {
                Text(
                    if (tooLong) "Pick At Most $MAX_DAYS Days" else "Custom Range",
                    Modifier.padding(start = 24.dp, top = 16.dp, end = 12.dp),
                )
            },
        )
    }
}

/** Offers the tags that the user has given to any night. */
@Composable
private fun TagFilter(nights: List<NightSummary>, selected: Tag?, onSelect: (Tag?) -> Unit) {
    val used = remember(nights) { nights.flatMap { it.night.review.tags }.toSortedSet() }
    if (used.isEmpty()) return
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        used.forEach { tag ->
            Pill(tag.label, tag == selected, role = Role.Checkbox) {
                onSelect(tag.takeUnless { it == selected })
            }
        }
    }
}

@Composable
private fun Average(metric: Metric, report: TrendReport, goalMinutes: Int) {
    val trend = report.trend
    val before = report.before
    fun seconds(minutes: Int?) = minutes?.let { it * 60 }
    val value =
        when (metric) {
            Metric.ASLEEP -> trend.asleepSeconds?.let { formatDuration(it.toInt()) }
            Metric.BEDTIME -> trend.intoBedMinutes?.let(::formatMinutesAfterNoon)
            Metric.WAKE_TIME -> trend.wokeUpMinutes?.let(::formatMinutesAfterNoon)
            Metric.EFFICIENCY -> trend.efficiency?.let(::formatShare)
        }
    val change =
        when (metric) {
            Metric.ASLEEP -> compare(trend, before, { it.asleepSeconds?.toInt() }, "More", "Less")
            Metric.BEDTIME -> compare(trend, before, { seconds(it.intoBedMinutes) })
            Metric.WAKE_TIME -> compare(trend, before, { seconds(it.wokeUpMinutes) })
            Metric.EFFICIENCY -> describeShareChange(report)
        }
    val goal =
        trend.asleepSeconds
            ?.takeIf { metric == Metric.ASLEEP }
            ?.let { goalMinutes * 60 - it.toInt() }
            ?.let { if (it >= 60) "${formatDuration(it)} Under Goal" else "Goal Reached" }
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                value ?: "No Data",
                Modifier.alignByBaseline(),
                style = MaterialTheme.typography.displayMedium,
            )
            Text(
                metric.average,
                Modifier.alignByBaseline(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val facts = listOfNotNull(change, goal)
        if (facts.isNotEmpty()) {
            Text(facts.joinToString(" · "), color = MaterialTheme.colorScheme.tertiary)
        }
        Hint("Averages of ${trend.nights} ${if (trend.nights == 1u) "Night" else "Nights"}")
    }
}

/** What stays the same whichever number is chosen. */
@Composable
private fun SummaryTiles(report: TrendReport, filtered: Boolean) {
    val trend = report.trend
    // The seconds of each nap.
    val naps = report.points.filter { it.nap }.map { it.asleepSeconds.toInt() }
    // Both look at days in a row, which a filter tears apart.
    if (!filtered) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile(formatDuration(trend.debtSeconds.toInt()), "Sleep Debt", Modifier.weight(1f))
            Tile(
                report.regularity.index?.let { "${it.roundToInt()} Of 100" } ?: "Not Yet",
                if (report.regularity.index == null) "Regularity Needs 5 Nights In A Row"
                else "Regularity, Last 14 Days",
                Modifier.weight(1f),
            )
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Tile(
            trend.intoBedMinutes?.let(::formatMinutesAfterNoon) ?: "No Data",
            "Average Bedtime",
            Modifier.weight(1f),
        )
        Tile(
            if (naps.isEmpty()) "None" else "${naps.size} · ${formatDuration(naps.sum())}",
            "Naps, Counted Apart",
            Modifier.weight(1f),
        )
    }
}

/** The change in seconds against the period before, or null when one of them has no data. */
private fun compare(
    now: Trend,
    before: Trend,
    read: (Trend) -> Int?,
    more: String = "Later",
    less: String = "Earlier",
): String? {
    val difference = (read(now) ?: return null) - (read(before) ?: return null)
    if (abs(difference) < 60) return "Same As Before"
    return "${formatDuration(difference)} ${if (difference > 0) more else less} Than Before"
}

private fun describeShareChange(report: TrendReport): String? {
    val now = report.trend.efficiency ?: return null
    val before = report.before.efficiency ?: return null
    val difference = now.roundToInt() - before.roundToInt()
    return when {
        difference == 0 -> "Same As Before"
        difference > 0 -> "$difference Points More Than Before"
        else -> "${-difference} Points Less Than Before"
    }
}
