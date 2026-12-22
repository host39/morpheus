package com.host39.morpheus.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.host39.morpheus.domain.TrendPoint
import com.host39.morpheus.report.TrendReport
import kotlin.math.ceil

private val GutterWidth = 60.dp
private val PlotHeight = 130.dp
private val AxisHeight = 22.dp

enum class TrendChart(val label: String) {
    DURATION("Sleep Per Day"),
    TIMES("In Bed"),
    EFFICIENCY("Efficiency"),
}

/** Part of a day's bar, in the unit of its chart. */
private data class Bar(val from: Float, val to: Float, val nap: Boolean = false)

/** Range of the vertical axis. An [inverted] axis grows downwards, like a timetable. */
private data class Scale(
    val lowest: Float,
    val highest: Float,
    val label: (Float) -> String,
    val inverted: Boolean = false,
)

/** One bar for each day. Touching a day shows its value. */
@Composable
fun DayChart(chart: TrendChart, report: TrendReport, goalMinutes: Int) {
    val days = remember(chart, report) { collectBars(chart, report) }
    var selected by remember(report) { mutableStateOf<Int?>(null) }
    var asText by rememberSaveable(chart) { mutableStateOf(false) }
    fun describe(day: Int) =
        "${formatDate(report.firstDay.plusDays(day.toLong()))} · ${describeBars(chart, days[day])}"
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                chart.label,
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                selected?.let(::describe) ?: "",
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.End,
            )
        }
        BarCanvas(
            chart,
            report,
            days,
            goalHours = (goalMinutes / 60f).takeIf { chart == TrendChart.DURATION },
            selected,
        ) {
            selected = it
        }
        describeLegend(chart, report)?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        TextButton(onClick = { asText = !asText }) {
            Text(if (asText) "Hide Text" else "Show As Text")
        }
        if (asText) days.indices.filter { days[it].isNotEmpty() }.forEach { Text(describe(it)) }
    }
}

private fun describeLegend(chart: TrendChart, report: TrendReport): String? =
    when {
        chart != TrendChart.DURATION -> null
        report.points.any { it.nap } -> "The dashed line is your goal. Pale parts are naps."
        else -> "The dashed line is your goal."
    }

private fun collectBars(chart: TrendChart, report: TrendReport): List<List<Bar>> =
    List(report.dayCount) { index ->
        val day = report.firstDay.toEpochDay() + index
        val points = report.points.filter { it.day == day }.sortedBy { it.nap }
        when (chart) {
            TrendChart.DURATION -> stackHours(points)
            TrendChart.TIMES ->
                points
                    .filter { !it.nap }
                    .mapNotNull { point ->
                        point.wokeUpMinutes?.let {
                            Bar(point.intoBedMinutes.toFloat(), it.toFloat())
                        }
                    }
            TrendChart.EFFICIENCY ->
                points
                    .firstOrNull { !it.nap }
                    ?.efficiency
                    ?.let { listOf(Bar(0f, it.toFloat())) }
                    .orEmpty()
        }
    }

private fun stackHours(points: List<TrendPoint>): List<Bar> {
    var hours = 0f
    return points.map { point ->
        val from = hours
        hours += point.asleepSeconds.toInt() / 3600f
        Bar(from, hours, point.nap)
    }
}

private fun describeBars(chart: TrendChart, bars: List<Bar>): String =
    when {
        bars.isEmpty() -> "No Data"
        chart == TrendChart.DURATION -> formatDuration((bars.last().to * 3600).toInt())
        chart == TrendChart.EFFICIENCY -> formatShare(bars.first().to.toDouble())
        else ->
            "${formatMinutesAfterNoon(bars.first().from.toInt())} To " +
                formatMinutesAfterNoon(bars.last().to.toInt())
    }

private fun findScale(chart: TrendChart, days: List<List<Bar>>, goalHours: Float?): Scale {
    val bars = days.flatten()
    return when (chart) {
        TrendChart.DURATION -> {
            val highest = maxOf(bars.maxOf { it.to }, goalHours ?: 0f)
            Scale(0f, ceil(highest / 2) * 2, { "${it.toInt()}h" })
        }
        TrendChart.TIMES -> {
            val step = 120
            val lowest = Math.floorDiv(bars.minOf { it.from }.toInt(), step) * step
            val highest = ceil(bars.maxOf { it.to } / step) * step
            Scale(
                lowest.toFloat(),
                highest,
                { formatMinutesAfterNoon(it.toInt()) },
                inverted = true,
            )
        }
        TrendChart.EFFICIENCY -> Scale(0f, 100f, { "${it.toInt()}%" })
    }
}

@Composable
private fun BarCanvas(
    chart: TrendChart,
    report: TrendReport,
    days: List<List<Bar>>,
    goalHours: Float?,
    selected: Int?,
    onSelect: (Int) -> Unit,
) {
    if (days.all { it.isEmpty() }) {
        Text("No sleep was found in these days.")
        return
    }
    val measurer = rememberTextMeasurer()
    val labelStyle =
        MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val color = MorpheusTheme.graphs.movement
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val markColor = MaterialTheme.colorScheme.onSurface
    val scale = remember(chart, days, goalHours) { findScale(chart, days, goalHours) }
    val recorded = days.count { it.isNotEmpty() }

    Canvas(
        Modifier.fillMaxWidth()
            .height(PlotHeight + AxisHeight)
            .semantics {
                contentDescription =
                    "${chart.label} for $recorded of ${days.size} days. Show As Text has the values."
            }
            .pointerInput(days) {
                detectTapGestures {
                    val left = GutterWidth.toPx()
                    val day = (it.x - left) / (size.width - left) * days.size
                    onSelect(day.toInt().coerceIn(days.indices))
                }
            },
    ) {
        val left = GutterWidth.toPx()
        // Leaves room for half a label above the highest line.
        val top = 8.dp.toPx()
        val height = PlotHeight.toPx() - top
        val dayWidth = (size.width - left) / days.size
        fun y(value: Float): Float {
            val share = (value - scale.lowest) / (scale.highest - scale.lowest)
            return top + height * if (scale.inverted) share else 1 - share
        }

        for (line in 0..2) {
            val value = scale.lowest + (scale.highest - scale.lowest) * line / 2
            drawLine(gridColor, Offset(left, y(value)), Offset(size.width, y(value)), 1.dp.toPx())
            val label = measurer.measure(scale.label(value), labelStyle)
            drawText(label, topLeft = Offset(0f, y(value) - label.size.height / 2))
        }
        val barWidth = (dayWidth - 2.dp.toPx()).coerceIn(1.dp.toPx(), 24.dp.toPx())
        days.forEachIndexed { index, bars ->
            val center = left + dayWidth * (index + 0.5f)
            bars.forEach { bar ->
                val start = minOf(y(bar.from), y(bar.to))
                val length = maxOf(y(bar.from), y(bar.to)) - start
                drawRoundRect(
                    color,
                    Offset(center - barWidth / 2, start),
                    Size(barWidth, length),
                    CornerRadius(minOf(4.dp.toPx(), barWidth / 2)),
                    alpha = if (bar.nap) 0.5f else 1f,
                )
            }
            if (index == selected) {
                val size = Size(barWidth + 4.dp.toPx(), height)
                drawRoundRect(
                    markColor,
                    Offset(center - size.width / 2, top),
                    size,
                    CornerRadius(4.dp.toPx()),
                    alpha = 0.15f,
                )
            }
        }
        if (goalHours != null) {
            drawLine(
                markColor,
                Offset(left, y(goalHours)),
                Offset(size.width, y(goalHours)),
                1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
            )
        }
        val labelEvery = if (days.size <= 7) 1 else days.size / 3
        for (index in days.indices step labelEvery) {
            val day = report.firstDay.plusDays(index.toLong())
            val text = if (labelEvery == 1) formatWeekday(day) else formatDate(day)
            val label = measurer.measure(text, labelStyle)
            val x = left + dayWidth * (index + 0.5f) - label.size.width / 2
            drawText(
                label,
                topLeft =
                    Offset(
                        x.coerceIn(left, size.width - label.size.width),
                        PlotHeight.toPx() + 4.dp.toPx(),
                    ),
            )
        }
    }
}
