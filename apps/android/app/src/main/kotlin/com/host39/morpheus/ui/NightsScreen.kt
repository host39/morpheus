package com.host39.morpheus.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.host39.morpheus.domain.Correction
import com.host39.morpheus.domain.NightSource
import com.host39.morpheus.night.Tag
import com.host39.morpheus.report.NightSummary

private val DayWidth = 92.dp
private val DurationWidth = 68.dp

@Composable
fun NightsScreen(
    nights: List<NightSummary>?,
    onOpen: (NightSummary) -> Unit,
    onAdd: (startedAtMs: Long, nap: Boolean, correction: Correction) -> Unit,
    setting: @Composable () -> Unit,
) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var naps by rememberSaveable { mutableStateOf(false) }
    var tag by rememberSaveable { mutableStateOf<Tag?>(null) }
    val shown =
        remember(nights, naps, tag) {
            nights.orEmpty().filter {
                (!naps || it.night.nap) && (tag == null || tag in it.night.review.tags)
            }
        }
    val span = remember(shown) { findDaySpan(shown) }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 20.dp),
    ) {
        item {
            Column(Modifier.padding(top = 20.dp)) {
                ScreenTitle("Nights", "On This Phone")
                if (!nights.isNullOrEmpty()) {
                    NightFilter(nights, naps, tag) { onlyNaps, onlyTag ->
                        naps = onlyNaps
                        tag = onlyTag
                    }
                }
                if (span != null) {
                    DaySpanAxis(
                        span,
                        Modifier.fillMaxWidth().padding(start = DayWidth, end = DurationWidth),
                    )
                }
            }
        }
        if (nights != null && shown.isEmpty()) {
            item {
                Text(
                    if (nights.isEmpty()) "Your nights appear here after you track the first one."
                    else "No night matches this filter.",
                    Modifier.padding(vertical = 24.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (span != null) {
            items(shown, key = { it.night.id }) { summary ->
                NightRow(summary, span) { onOpen(summary) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        item {
            SecondaryButton("Add Night By Hand", Modifier.padding(vertical = 16.dp)) {
                adding = true
            }
            setting()
        }
    }
    if (adding) ManualNightSheet(onAdd) { adding = false }
}

@Composable
private fun NightFilter(
    nights: List<NightSummary>,
    naps: Boolean,
    tag: Tag?,
    onChange: (naps: Boolean, tag: Tag?) -> Unit,
) {
    val used = remember(nights) { nights.flatMap { it.night.review.tags }.toSortedSet() }
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Pill("All", !naps && tag == null) { onChange(false, null) }
        if (nights.any { it.night.nap }) Pill("Naps", naps) { onChange(true, null) }
        used.forEach { Pill(it.label, tag == it) { onChange(false, it) } }
    }
}

@Composable
private fun NightRow(summary: NightSummary, span: DaySpan, onClick: () -> Unit) {
    val night = summary.night
    val statistics = summary.analysis.statistics
    val startMs = summary.analysis.startMs
    val start = formatTime(night.localTime(startMs))
    val end = formatTime(night.localTime(startMs + statistics.inBedSeconds.toLong() * 1000))
    val kind =
        when {
            night.source == NightSource.MANUAL && night.nap -> "Nap By Hand"
            night.source == NightSource.MANUAL -> "By Hand"
            night.source == NightSource.PHONE_USE -> "From Phone Use"
            night.nap -> "Nap"
            else -> "Phone Only"
        }
    Row(
        Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(DayWidth)) {
            Text("${formatWeekday(night.day)}, ${formatDate(night.day)}")
            Text(
                kind,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        BedBar(
            summary,
            span,
            Modifier.weight(1f).semantics { contentDescription = "In bed from $start to $end" },
        )
        Text(
            formatDuration(statistics.asleepSeconds.toInt()),
            Modifier.width(DurationWidth),
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
        )
    }
}
