package com.host39.morpheus.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.host39.morpheus.alarm.StoredAlarm
import com.host39.morpheus.domain.NightSource
import com.host39.morpheus.domain.Stage
import com.host39.morpheus.report.NightReport
import com.host39.morpheus.report.NightSummary
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val HOUR = 60
private const val DAY = 24 * HOUR

/** The whole night in one bar: asleep, awake, and dashed where readings are missing. */
@Composable
fun SleepBar(report: NightReport) {
    val runs =
        remember(report) {
            findRuns(
                report.analysis.epochs.map {
                    when (it.stage) {
                        Stage.UNKNOWN -> null
                        else -> it.stage != Stage.AWAKE
                    }
                },
            )
        }
    val count = report.analysis.epochs.size
    if (count == 0) return
    val asleep = MorpheusTheme.graphs.asleep
    val awake = MorpheusTheme.graphs.awake
    val missing = MaterialTheme.colorScheme.outline
    val times = listOf(0, count / 2, count).map { formatClock(report, it) }
    Column(
        Modifier.clearAndSetSemantics {
            contentDescription = "In bed from ${times.first()} to ${times.last()}"
        },
    ) {
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            for (run in runs) {
                val left = size.width * run.start / count
                val width = size.width * (run.end - run.start) / count
                when (run.value) {
                    null -> drawGap(left, width, missing)
                    else ->
                        drawRect(
                            if (run.value) asleep else awake,
                            Offset(left, 0f),
                            Size(width, size.height),
                        )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            times.forEach { AxisText(it) }
        }
    }
}

private fun formatClock(report: NightReport, epoch: Int): String =
    formatTime(report.night.localTime(report.startMs(epoch)))

private fun DrawScope.drawGap(left: Float, width: Float, color: Color) {
    val line = 1.dp.toPx()
    drawRect(
        color,
        Offset(left + line / 2, line / 2),
        Size((width - line).coerceAtLeast(line), size.height - line),
        style = dashed(line),
    )
}

private fun DrawScope.dashed(width: Float): Stroke =
    Stroke(width, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))

/** The part of the day that the bars in a list share, in minutes after noon. */
data class DaySpan(val start: Int, val end: Int) {
    val ticks: List<Int>
        get() {
            val step = if (end - start > 8 * HOUR) 4 * HOUR else 2 * HOUR
            return (start..end step step).toList()
        }

    fun share(minutes: Int): Float = (minutes - start).toFloat() / (end - start)
}

/** Covers all nights. Naps count only when there is nothing else, since they would widen it. */
fun findDaySpan(nights: List<NightSummary>): DaySpan? {
    val shown = nights.filterNot { it.night.nap }.ifEmpty { nights }
    if (shown.isEmpty()) return null
    val step = 2 * HOUR
    val start = Math.floorDiv(shown.minOf { bedMinutes(it).first }, step) * step
    val end = -Math.floorDiv(-shown.maxOf { bedMinutes(it).last }, step) * step
    return DaySpan(start, end)
}

/** Time in bed in minutes after noon of the day the night belongs to. */
private fun bedMinutes(summary: NightSummary): IntRange {
    val noon = summary.night.day.atTime(LocalTime.NOON)
    val start = summary.night.localTime(summary.analysis.startMs)
    val minutes = ChronoUnit.MINUTES.between(noon, start).toInt()
    return minutes..minutes + summary.analysis.statistics.inBedSeconds.toInt() / 60
}

@Composable
fun DaySpanAxis(span: DaySpan, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.SpaceBetween) {
        span.ticks.forEach { AxisText(formatHour(it)) }
    }
}

@Composable
private fun AxisText(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelSmall,
    )
}

/** Time in bed on the shared axis: outlined from the phone alone, dashed without readings. */
@Composable
fun BedBar(summary: NightSummary, span: DaySpan, modifier: Modifier) {
    val color = MorpheusTheme.graphs.asleep
    val minutes = bedMinutes(summary)
    val measured = summary.night.source == NightSource.RECORDED
    Canvas(modifier.height(16.dp)) {
        val line = 1.5.dp.toPx()
        val left = size.width * span.share(minutes.first).coerceIn(0f, 1f) + line / 2
        val right = size.width * span.share(minutes.last).coerceIn(0f, 1f) - line / 2
        if (right <= left) return@Canvas
        drawRoundRect(
            color,
            Offset(left, line / 2),
            Size(right - left, size.height - line),
            CornerRadius(4.dp.toPx()),
            style = if (measured) Stroke(line) else dashed(line),
        )
    }
}

/** A clock of 24 hours with midnight at the top, and the sleep that the next alarm allows. */
@Composable
fun BedtimeClock(next: StoredAlarm?, goalMinutes: Int) {
    val wake = next?.nextAtMs?.let(::localTime)
    val bed = wake?.minusMinutes(goalMinutes.toLong())
    val colors = MaterialTheme.colorScheme
    val asleep = MorpheusTheme.graphs.asleep
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.widthIn(max = 280.dp).fillMaxWidth().aspectRatio(1f).padding(14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val line = 18.dp.toPx()
                val inset = Offset(line / 2, line / 2)
                val ring = Size(size.width - line, size.height - line)
                drawArc(
                    colors.surfaceContainerHighest,
                    0f,
                    360f,
                    false,
                    inset,
                    ring,
                    style = Stroke(line),
                )
                if (wake == null || bed == null) return@Canvas
                drawArc(
                    asleep,
                    findAngle(bed.toLocalTime()),
                    360f * goalMinutes / DAY,
                    false,
                    inset,
                    ring,
                    style = Stroke(line, cap = StrokeCap.Round),
                )
                val window = next?.alarm?.smartMinutes ?: 0
                drawArc(
                    colors.tertiary,
                    findAngle(wake.toLocalTime()) - 360f * window / DAY,
                    360f * window / DAY,
                    false,
                    inset,
                    ring,
                    style = Stroke(line, cap = StrokeCap.Round),
                )
                drawHandle(bed.toLocalTime(), line, asleep, colors.background)
                drawHandle(wake.toLocalTime(), line, colors.tertiary, colors.background)
            }
            Box(Modifier.fillMaxSize().padding(26.dp)) {
                for ((minutes, place) in HOURS) {
                    Box(Modifier.align(place)) { AxisText(formatHour(minutes)) }
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (wake == null || bed == null) {
                    Text("No Alarm Set", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "An alarm shows\nwhen to go to bed.",
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    Text("Bed By", color = colors.onSurfaceVariant)
                    Text(
                        formatTime(bed.toLocalTime()),
                        style = MaterialTheme.typography.headlineLarge,
                    )
                    HorizontalDivider(
                        Modifier.width(44.dp).padding(vertical = 6.dp),
                        color = colors.outlineVariant,
                    )
                    Text("Wake", color = colors.onSurfaceVariant)
                    Text(
                        formatRingTime(next?.alarm?.smartMinutes ?: 0, wake),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/** The hours on the clock, in minutes after noon. */
private val HOURS =
    listOf(
        0 to Alignment.BottomCenter,
        6 * HOUR to Alignment.CenterStart,
        12 * HOUR to Alignment.TopCenter,
        18 * HOUR to Alignment.CenterEnd,
    )

/** Degrees from the right end of the clock, as arcs are drawn. */
private fun findAngle(time: LocalTime): Float = 360f * time.toSecondOfDay() / (DAY * 60) - 90f

private fun DrawScope.drawHandle(time: LocalTime, line: Float, color: Color, hole: Color) {
    val angle = findAngle(time) * PI / 180
    val radius = (size.width - line) / 2
    val place = center + Offset((cos(angle) * radius).toFloat(), (sin(angle) * radius).toFloat())
    drawCircle(color, line * 0.78f, place)
    drawCircle(hole, line * 0.62f, place)
}
