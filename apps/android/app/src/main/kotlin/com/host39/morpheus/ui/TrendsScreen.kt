package com.host39.morpheus.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.host39.morpheus.domain.Trend
import com.host39.morpheus.domain.TrendReport
import com.host39.morpheus.night.Tag
import com.host39.morpheus.report.NightSummary
import com.host39.morpheus.report.compareNights
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Span(val label: String, val days: Int?) {
    WEEK("Week", 7),
    MONTH("30 Days", 30),
    QUARTER("90 Days", 90),
    CUSTOM("Custom", null),
}

/** More days leave no room for a bar on a phone. */
private const val MAX_DAYS = 200

@Composable
fun TrendsScreen(nights: List<NightSummary>, goalMinutes: Int) {
    // The night that ends today belongs to yesterday, so the newest period ends there.
    val lastNight = remember { LocalDate.now().minusDays(1) }
    var span by rememberSaveable { mutableStateOf(Span.WEEK) }
    var dayCount by rememberSaveable { mutableIntStateOf(7) }
    var lastDay by rememberSaveable { mutableStateOf(lastNight) }
    var picking by remember { mutableStateOf(false) }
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
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { lastDay = lastDay.minusDays(dayCount.toLong()) }) {
                Text("Earlier")
            }
            TextButton(
                onClick = { lastDay = minOf(lastDay.plusDays(dayCount.toLong()), lastNight) },
                enabled = lastDay < lastNight,
            ) {
                Text("Later")
            }
        }
        if (report.trend.nights == 0u) {
            Text(
                if (tag == null) "No nights were recorded in these days."
                else "No night in these days has this tag.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            AveragePanel(report, filtered = tag != null)
            TrendChart.entries.forEach { DayChart(it, report, goalMinutes) }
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
            selectableDates =
                remember(newest) {
                    object : SelectableDates {
                        override fun isSelectableDate(utcTimeMillis: Long) =
                            utcTimeMillis <= toPickerMs(newest)

                        override fun isSelectableYear(year: Int) = year <= newest.year
                    }
                },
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

/** The picker counts a day as the milliseconds of its start in UTC. */
private fun toPickerMs(day: LocalDate): Long = TimeUnit.DAYS.toMillis(day.toEpochDay())

private fun toPickedDay(ms: Long): LocalDate =
    LocalDate.ofEpochDay(TimeUnit.MILLISECONDS.toDays(ms))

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
private fun AveragePanel(report: TrendReport, filtered: Boolean) {
    val trend = report.trend
    val before = report.before
    Panel {
        AverageRow(
            "Average Sleep",
            trend.asleepSeconds?.let { formatDuration(it.toInt()) },
            compare(trend, before, { it.asleepSeconds?.toInt() }, "More", "Less"),
        )
        AverageRow(
            "Into Bed",
            trend.intoBedMinutes?.let(::formatMinutesAfterNoon),
            compare(trend, before, { trend -> trend.intoBedMinutes?.let { it * 60 } }),
        )
        AverageRow(
            "Woke Up",
            trend.wokeUpMinutes?.let(::formatMinutesAfterNoon),
            compare(trend, before, { trend -> trend.wokeUpMinutes?.let { it * 60 } }),
        )
        AverageRow("Efficiency", trend.efficiency?.let(::formatShare), describeShareChange(report))
        // Both look at days in a row, which a filter tears apart.
        if (!filtered) {
            AverageRow(
                "Sleep Debt",
                formatDuration(trend.debtSeconds.toInt()),
                "Naps pay it back",
            )
            AverageRow(
                "Regularity",
                report.regularity.index?.let { "${it.roundToInt()} of 100" } ?: "Not Yet",
                if (report.regularity.index == null) "Needs 5 nights in a row" else "Last 14 days",
            )
        }
        Text(
            "Averages of ${trend.nights} ${if (trend.nights == 1u) "Night" else "Nights"}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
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
    if (abs(difference) < 60) return "Same as before"
    return "${formatDuration(difference)} ${if (difference > 0) more else less}"
}

private fun describeShareChange(report: TrendReport): String? {
    val now = report.trend.efficiency ?: return null
    val before = report.before.efficiency ?: return null
    val difference = now.roundToInt() - before.roundToInt()
    return when {
        difference == 0 -> "Same as before"
        difference > 0 -> "$difference Points More"
        else -> "${-difference} Points Less"
    }
}

@Composable
private fun AverageRow(name: String, value: String?, detail: String?) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name)
            if (detail != null) {
                Text(
                    detail,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Text(value ?: "No Data", fontWeight = FontWeight.SemiBold)
    }
}
