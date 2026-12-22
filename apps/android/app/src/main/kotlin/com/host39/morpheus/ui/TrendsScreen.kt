package com.host39.morpheus.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.host39.morpheus.domain.Trend
import com.host39.morpheus.night.Tag
import com.host39.morpheus.report.NightSummary
import com.host39.morpheus.report.TrendReport
import com.host39.morpheus.report.compareNights
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Span(val label: String, val days: Int) {
    WEEK("Week", 7),
    MONTH("30 Days", 30),
    QUARTER("90 Days", 90),
}

@Composable
fun TrendsScreen(nights: List<NightSummary>, goalMinutes: Int) {
    var span by rememberSaveable { mutableStateOf(Span.WEEK) }
    var stepsBack by rememberSaveable { mutableIntStateOf(0) }
    var tag by rememberSaveable { mutableStateOf<Tag?>(null) }
    // The night that ends today belongs to yesterday, so the newest period ends there.
    val lastNight = remember { LocalDate.now().minusDays(1) }
    val lastDay = lastNight.minusDays(stepsBack.toLong() * span.days)
    val report =
        remember(nights, lastDay, span, tag, goalMinutes) {
            compareNights(nights, lastDay, span.days, tag, goalMinutes)
        }

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle("Trends", "${formatDate(report.firstDay)} To ${formatDate(lastDay)}")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Span.entries.forEach { option ->
                FilterChip(
                    option == span,
                    onClick = {
                        span = option
                        stepsBack = 0
                    },
                    label = { Text(option.label) },
                )
            }
        }
        TagFilter(nights, tag) { tag = it }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { stepsBack++ }) { Text("Earlier") }
            TextButton(onClick = { stepsBack-- }, enabled = stepsBack > 0) { Text("Later") }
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
            FilterChip(
                tag == selected,
                onClick = { onSelect(tag.takeUnless { it == selected }) },
                label = { Text(tag.label) },
            )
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
