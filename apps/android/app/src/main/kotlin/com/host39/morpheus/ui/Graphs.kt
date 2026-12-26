package com.host39.morpheus.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.host39.morpheus.domain.Basis
import com.host39.morpheus.domain.NightSource
import com.host39.morpheus.domain.Stage
import com.host39.morpheus.night.Graph
import com.host39.morpheus.report.EPOCH_MS
import com.host39.morpheus.report.NightMarker
import com.host39.morpheus.report.NightReport
import com.host39.morpheus.report.findNightMarkers
import java.time.Duration
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.roundToInt

private val GutterWidth = 48.dp
private val PlotHeight = 120.dp
private val AxisHeight = 22.dp
private val MarkerHeight = 18.dp

/** Stages from the top of the hypnogram to the bottom. */
private val LEVELS = listOf(Stage.AWAKE, Stage.REM, Stage.LIGHT, Stage.DEEP)

/** Movement is drawn as the average over this many epochs, which is five minutes. */
private const val SMOOTHING_EPOCHS = 10

/** Epochs in a row with the same value, end exclusive. */
data class Run<Value>(val value: Value, val start: Int, val end: Int)

fun <Value> findRuns(values: List<Value>): List<Run<Value>> = buildList {
    var start = 0
    for (index in 1..values.size) {
        if (index == values.size || values[index] != values[start]) {
            add(Run(values[start], start, index))
            start = index
        }
    }
}

/**
 * One graph of the night. All graphs share the time axis and [cursor], the epoch that the user
 * touched last.
 */
@Composable
fun NightGraph(graph: Graph, report: NightReport, cursor: Int?, onCursor: (Int) -> Unit) {
    val missing = findMissingReason(graph, report)
    var asText by rememberSaveable(graph) { mutableStateOf(false) }
    var explained by rememberSaveable(graph) { mutableStateOf(false) }
    val estimated = graph == Graph.HYPNOGRAM || graph == Graph.PHASES
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                graph.label,
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                if (estimated) "Estimate" else "Measured",
                Modifier.clickable(onClickLabel = "Explain") { explained = !explained }
                    .padding(horizontal = 10.dp, vertical = 12.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
            Text(
                cursor?.takeIf { missing == null }?.let { describeEpoch(graph, report, it) } ?: "",
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.End,
            )
        }
        if (explained) Text(explain(graph), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (missing != null) {
            Text(missing, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Panel
        }
        val markers =
            remember(report) {
                val statistics = report.analysis.statistics
                findNightMarkers(
                    axis = report.analysis.startMs..report.startMs(report.analysis.epochs.size),
                    recordingStartedAtMs = report.night.startedAtMs,
                    fellAsleepMs = statistics.fellAsleepMs,
                    wokeUpMs = statistics.wokeUpMs,
                    awakeningStartsMs = statistics.awakenings.map { it.startMs },
                    rings = report.rings,
                )
            }
        GraphCanvas(graph, report, markers, cursor, onCursor)
        if (graph == Graph.PHASES) PhaseShares(report)
        TextButton(onClick = { asText = !asText }) {
            Text(if (asText) "Hide Text" else "Show As Text")
        }
        if (asText) GraphText(graph, report, markers)
    }
}

/** Why a graph has nothing to show, or null when it has. */
private fun findMissingReason(graph: Graph, report: NightReport): String? {
    val epochs = report.analysis.epochs
    val unmeasured =
        when (report.night.source) {
            NightSource.RECORDED -> null
            NightSource.MANUAL -> "This night was entered by hand"
            NightSource.PHONE_USE -> "This night comes from phone use"
        }
    return when (graph) {
        Graph.HYPNOGRAM,
        Graph.PHASES ->
            when {
                unmeasured != null -> "$unmeasured, so its stages are unknown."
                epochs.all { it.stage == Stage.UNKNOWN } -> "The phone reported no movement."
                else -> null
            }
        Graph.ACTIGRAPH ->
            when {
                unmeasured != null -> "$unmeasured, so there are no readings."
                epochs.all { it.activity == null } -> "The phone reported no movement."
                else -> null
            }
        // Only shown when there is one.
        Graph.HEART_RATE -> null
        Graph.LIGHT ->
            when {
                unmeasured != null -> "$unmeasured, so there are no readings."
                report.lux.all { it == null } ->
                    "The light sensor was covered, or this phone has none."
                else -> null
            }
        Graph.NOISE ->
            when {
                unmeasured != null -> "$unmeasured, so there are no readings."
                report.noise.all { it == null } -> "The microphone was off."
                else -> null
            }
    }
}

private fun explain(graph: Graph): String =
    when (graph) {
        Graph.HYPNOGRAM ->
            "Estimated from movement only. Deep means lying very still for long, which is not the " +
                "same as deep sleep in a sleep lab. REM is a guess from the usual order of stages."
        Graph.PHASES ->
            "Light, Deep and REM are shares of the time asleep. Awake is a share of the time in " +
                "bed with readings. All of them are estimates from movement."
        Graph.ACTIGRAPH ->
            "Movement compared with the rest of the same night. The watch measures it while it is " +
                "worn, and the phone otherwise. A gap means that there were no readings."
        Graph.HEART_RATE ->
            "Beats per minute that the watch measured. A gap means that it was off, loose, or " +
                "not on the wrist."
        Graph.LIGHT ->
            "Brightness in lux from the light sensor. A gap means that the sensor was covered, " +
                "not that it was dark."
        Graph.NOISE ->
            "How much louder the room was than in its quietest half minute. Microphones differ, " +
                "so the values compare within one night only. A gap means that the microphone " +
                "was off, or that the phone itself was playing."
    }

private fun describeEpoch(graph: Graph, report: NightReport, epoch: Int): String {
    val staged = report.analysis.epochs.getOrNull(epoch) ?: return ""
    val time = formatTime(report.night.localTime(report.startMs(epoch)))
    val value =
        when (graph) {
            Graph.HYPNOGRAM,
            Graph.PHASES ->
                staged.stage.label +
                    when (staged.basis) {
                        Basis.NOTHING -> ""
                        Basis.CORRECTION -> ", Edited"
                        else -> ", ${staged.confidence}% Sure"
                    }
            Graph.ACTIGRAPH -> {
                val source = if (report.fromWrist[epoch]) "Watch" else "Phone"
                staged.activity?.let { "${formatActivity(it)}, $source" } ?: "No Data"
            }
            Graph.HEART_RATE -> report.heartRates[epoch]?.let(::formatHeartRate) ?: "No Data"
            Graph.LIGHT -> report.lux[epoch]?.let(::formatLux) ?: "No Data"
            Graph.NOISE -> report.noise[epoch]?.let(::formatNoise) ?: "No Data"
        }
    return "$time · $value"
}

private fun formatActivity(activity: Float): String = "${(activity * 100).roundToInt()}% Movement"

fun formatHeartRate(rate: Float): String = "${rate.roundToInt()} bpm"

private fun formatLux(lux: Float): String =
    if (lux < 10) "%.1f lux".format(lux) else "${lux.roundToInt()} lux"

private fun formatNoise(level: Float): String = "+${level.roundToInt()} dB"

@Composable
private fun GraphCanvas(
    graph: Graph,
    report: NightReport,
    markers: List<NightMarker>,
    cursor: Int?,
    onCursor: (Int) -> Unit,
) {
    val epochs = report.analysis.epochs.size
    val measurer = rememberTextMeasurer()
    val colors = MorpheusTheme.graphs
    val labelStyle =
        MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val cursorColor = MaterialTheme.colorScheme.onSurface
    val markerStyle = MaterialTheme.typography.labelSmall.copy(color = cursorColor)
    val markerHeight = if (markers.isEmpty()) 0.dp else MarkerHeight
    val movement = remember(report) { smooth(report.analysis.epochs.map { it.activity }) }
    val ticks = remember(report) { findHours(report) }
    val description =
        remember(report, graph, markers) {
            summarize(graph, report) +
                if (markers.isEmpty()) "" else " Show As Text lists the night events."
        }

    Canvas(
        Modifier.fillMaxWidth()
            .height(PlotHeight + markerHeight + AxisHeight)
            .semantics { contentDescription = description }
            .pointerInput(epochs) {
                detectTapGestures {
                    onCursor(findEpoch(it.x, GutterWidth.toPx(), size.width, epochs))
                }
            }
            .pointerInput(epochs) {
                detectHorizontalDragGestures { change, _ ->
                    onCursor(findEpoch(change.position.x, GutterWidth.toPx(), size.width, epochs))
                }
            },
    ) {
        val plot =
            Plot(
                left = GutterWidth.toPx(),
                width = size.width - GutterWidth.toPx(),
                height = PlotHeight.toPx(),
                epochs = epochs,
            )
        drawHours(plot, ticks, measurer, labelStyle, lineColor, markerHeight.toPx())
        when (graph) {
            Graph.HYPNOGRAM -> {
                drawLevelLabels(plot, measurer, labelStyle)
                drawHypnogram(plot, report, colors)
            }
            Graph.PHASES -> {
                drawLevelLabels(plot, measurer, labelStyle)
                drawPhases(plot, report, colors)
            }
            Graph.ACTIGRAPH -> {
                drawLabel(measurer, "High", labelStyle, 0f)
                drawLabel(
                    measurer,
                    "Still",
                    labelStyle,
                    plot.height - labelStyle.fontSize.toPx() * 1.4f,
                )
                drawSeries(plot, movement, highest = 1f, colors.movement)
            }
            Graph.HEART_RATE -> {
                val rates = report.heartRates.filterNotNull()
                val lowest = (rates.min() - HEART_RATE_MARGIN).coerceAtLeast(0f)
                val range = max(rates.max() - lowest, LOWEST_HEART_RATE_RANGE)
                drawLabel(measurer, "${(lowest + range).roundToInt()} bpm", labelStyle, 0f)
                drawLabel(
                    measurer,
                    "${lowest.roundToInt()}",
                    labelStyle,
                    plot.height - labelStyle.fontSize.toPx() * 1.4f,
                )
                val heights = report.heartRates.map { it?.minus(lowest) }
                drawSeries(plot, heights, range, colors.heart)
            }
            Graph.LIGHT -> {
                val highest = max(report.lux.filterNotNull().max(), LOWEST_LUX_RANGE)
                drawLabel(measurer, "${highest.roundToInt()} lux", labelStyle, 0f)
                drawLabel(
                    measurer,
                    "0",
                    labelStyle,
                    plot.height - labelStyle.fontSize.toPx() * 1.4f,
                )
                drawSeries(plot, report.lux, highest, colors.lux)
            }
            Graph.NOISE -> {
                val highest = max(report.noise.filterNotNull().max(), LOWEST_NOISE_RANGE)
                drawLabel(measurer, formatNoise(highest), labelStyle, 0f)
                drawLabel(
                    measurer,
                    "Quiet",
                    labelStyle,
                    plot.height - labelStyle.fontSize.toPx() * 1.4f,
                )
                drawSeries(plot, report.noise, highest, colors.noise)
            }
        }
        drawNightMarkers(plot, report.analysis.startMs, markers, measurer, markerStyle)
        cursor?.let {
            val x = plot.x(it + 0.5f)
            drawLine(cursorColor, Offset(x, 0f), Offset(x, plot.height), 1.5.dp.toPx())
        }
    }
}

/** Keeps a dark night from filling the graph with noise. */
private const val LOWEST_LUX_RANGE = 10f
private const val LOWEST_NOISE_RANGE = 20f
private const val LOWEST_HEART_RATE_RANGE = 30f
/** Keeps the lowest heart rate off the time axis. */
private const val HEART_RATE_MARGIN = 5f

private data class Plot(val left: Float, val width: Float, val height: Float, val epochs: Int) {
    fun x(epoch: Float): Float = left + width * epoch / epochs
}

private data class HourMark(val epoch: Float, val label: String)

private fun findEpoch(x: Float, left: Float, width: Int, epochs: Int): Int =
    ((x - left) / (width - left) * epochs).toInt().coerceIn(0, epochs - 1)

/** Full hours that leave room for their labels. */
private fun findHours(report: NightReport): List<HourMark> {
    val start = report.night.localTime(report.analysis.startMs)
    val end = report.night.localTime(report.startMs(report.analysis.epochs.size))
    val hours = Duration.between(start, end).toHours()
    val step = (hours / 4 + 1).coerceAtLeast(1)
    val first = start.truncatedTo(ChronoUnit.HOURS).plusHours(1)
    return generateSequence(first) { it.plusHours(step) }
        .takeWhile { it.isBefore(end) }
        .map {
            HourMark(Duration.between(start, it).toMillis().toFloat() / EPOCH_MS, formatTime(it))
        }
        .toList()
}

private fun DrawScope.drawHours(
    plot: Plot,
    hours: List<HourMark>,
    measurer: TextMeasurer,
    style: TextStyle,
    color: Color,
    markerHeight: Float,
) {
    drawLine(color, Offset(plot.left, plot.height), Offset(size.width, plot.height), 1.dp.toPx())
    hours.forEach { hour ->
        val x = plot.x(hour.epoch)
        drawLine(color, Offset(x, 0f), Offset(x, plot.height), 1.dp.toPx())
        val label = measurer.measure(hour.label, style)
        val left = (x - label.size.width / 2).coerceIn(0f, size.width - label.size.width)
        drawText(label, topLeft = Offset(left, plot.height + markerHeight + 4.dp.toPx()))
    }
}

private fun DrawScope.drawLabel(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    top: Float,
) {
    drawText(measurer.measure(text, style), topLeft = Offset(0f, top))
}

private fun DrawScope.drawLevelLabels(plot: Plot, measurer: TextMeasurer, style: TextStyle) {
    val row = plot.height / LEVELS.size
    LEVELS.forEachIndexed { level, stage ->
        val label = measurer.measure(stage.label, style)
        drawText(label, topLeft = Offset(0f, row * level + (row - label.size.height) / 2))
    }
}

/** Sleep without a known depth is drawn on the row of light sleep in its own color. */
private fun findLevel(stage: Stage): Int =
    LEVELS.indexOf(if (stage == Stage.ASLEEP) Stage.LIGHT else stage)

private fun GraphColors.of(stage: Stage): Color =
    when (stage) {
        Stage.AWAKE -> awake
        Stage.REM -> rem
        Stage.LIGHT -> light
        Stage.DEEP -> deep
        Stage.ASLEEP -> asleep
        Stage.UNKNOWN -> Color.Transparent
    }

private fun DrawScope.drawHypnogram(plot: Plot, report: NightReport, colors: GraphColors) {
    val row = plot.height / LEVELS.size
    findRuns(report.analysis.epochs.map { it.stage })
        .filter { it.value != Stage.UNKNOWN }
        .forEach { run ->
            val top = row * findLevel(run.value) + row / 4
            val left = plot.x(run.start.toFloat())
            drawRect(
                colors.of(run.value),
                Offset(left, top),
                Size(plot.x(run.end.toFloat()) - left, plot.height - top),
            )
        }
}

private fun DrawScope.drawPhases(plot: Plot, report: NightReport, colors: GraphColors) {
    val row = plot.height / LEVELS.size
    val gap = 2.dp.toPx()
    findRuns(report.analysis.epochs.map { it.stage })
        .filter { it.value != Stage.UNKNOWN }
        .forEach { run ->
            val left = plot.x(run.start.toFloat())
            drawRoundRect(
                colors.of(run.value),
                Offset(left, row * findLevel(run.value) + gap),
                Size(plot.x(run.end.toFloat()) - left, row - 2 * gap),
                CornerRadius(4.dp.toPx()),
            )
        }
}

/** A line with a gap wherever a value is unknown. */
private fun DrawScope.drawSeries(plot: Plot, values: List<Float?>, highest: Float, color: Color) {
    val path = Path()
    var drawing = false
    values.forEachIndexed { epoch, value ->
        if (value != null) {
            val x = plot.x(epoch + 0.5f)
            val y = plot.height * (1 - (value / highest).coerceIn(0f, 1f) * SERIES_HEIGHT)
            // A single known epoch is still visible as a dot, because the caps are round.
            if (drawing) path.lineTo(x, y) else path.moveTo(x, y).also { path.lineTo(x, y) }
        }
        drawing = value != null
    }
    drawPath(
        path,
        color,
        style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

/** Leaves room for the line's own width at the top. */
private const val SERIES_HEIGHT = 0.96f

private fun DrawScope.drawNightMarkers(
    plot: Plot,
    startMs: Long,
    markers: List<NightMarker>,
    measurer: TextMeasurer,
    style: TextStyle,
) {
    val dashes = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
    markers
        .groupBy { it.atMs }
        .forEach { (atMs, moments) ->
            val x = plot.x((atMs - startMs).toFloat() / EPOCH_MS)
            drawLine(
                style.color.copy(alpha = 0.65f),
                Offset(x, 0f),
                Offset(x, plot.height),
                1.dp.toPx(),
                pathEffect = dashes,
            )
            val symbols = moments.map { it.kind.symbol }.distinct().joinToString("")
            val label = measurer.measure(symbols, style)
            val left =
                (x - label.size.width / 2f).coerceIn(
                    0f,
                    (size.width - label.size.width).coerceAtLeast(0f),
                )
            drawText(label, topLeft = Offset(left, plot.height + 2.dp.toPx()))
        }
}

private fun smooth(values: List<Float?>): List<Float?> = values.mapIndexed { index, value ->
    if (value == null) return@mapIndexed null
    val from = (index - SMOOTHING_EPOCHS / 2).coerceAtLeast(0)
    val until = (index + SMOOTHING_EPOCHS / 2 + 1).coerceAtMost(values.size)
    values.subList(from, until).filterNotNull().average().toFloat()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhaseShares(report: NightReport) {
    val statistics = report.analysis.statistics
    val colors = MorpheusTheme.graphs
    val shares =
        listOf(
            Triple(Stage.AWAKE, statistics.awakeSeconds, statistics.awakeShare),
            Triple(Stage.REM, statistics.remSeconds, statistics.remShare),
            Triple(Stage.LIGHT, statistics.lightSeconds, statistics.lightShare),
            Triple(Stage.DEEP, statistics.deepSeconds, statistics.deepShare),
        )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        shares.forEach { (stage, seconds, share) ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(Modifier.size(10.dp), shape = CircleShape, color = colors.of(stage)) {}
                Text("${stage.label} ${formatShare(share)} · ${formatDuration(seconds.toInt())}")
            }
        }
    }
}

@Composable
private fun GraphText(graph: Graph, report: NightReport, markers: List<NightMarker>) {
    Column {
        if (markers.isNotEmpty()) {
            Text(
                "Night Events",
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleSmall,
            )
            for (marker in markers) {
                val time = formatTime(report.night.localTime(marker.atMs))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(marker.kind.symbol, Modifier.clearAndSetSemantics {})
                    Text("$time · ${marker.kind.label}")
                }
            }
        }
        listRows(graph, report).forEach { (time, value) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(time, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value)
            }
        }
    }
}

/** The graph as a table of times and values. */
private fun listRows(graph: Graph, report: NightReport): List<Pair<String, String>> {
    fun time(epoch: Int) = formatTime(report.night.localTime(report.startMs(epoch)))
    if (graph == Graph.HYPNOGRAM || graph == Graph.PHASES) {
        return findRuns(report.analysis.epochs.map { it.stage }).map { run ->
            val seconds = (run.end - run.start) * EPOCH_MS / 1000
            time(run.start) to "${run.value.label}, ${formatDuration(seconds.toInt())}"
        }
    }
    val (values, format) =
        when (graph) {
            Graph.HEART_RATE -> report.heartRates to ::formatHeartRate
            Graph.LIGHT -> report.lux to ::formatLux
            Graph.NOISE -> report.noise to ::formatNoise
            else -> report.analysis.epochs.map { it.activity } to ::formatActivity
        }
    val halfHour = 60
    return values.chunked(halfHour).mapIndexed { index, chunk ->
        val average = chunk.filterNotNull().takeIf { it.isNotEmpty() }?.average()?.toFloat()
        val text = average?.let(format)
        time(index * halfHour) to (text ?: "No Data")
    }
}

private fun summarize(graph: Graph, report: NightReport): String {
    val statistics = report.analysis.statistics
    return when (graph) {
        Graph.HYPNOGRAM,
        Graph.PHASES ->
            "${graph.label}. Awake ${formatShare(statistics.awakeShare)}, " +
                "light ${formatShare(statistics.lightShare)}, " +
                "deep ${formatShare(statistics.deepShare)}, " +
                "REM ${formatShare(statistics.remShare)}. All estimates."
        Graph.ACTIGRAPH -> "Movement through the night. Show As Text has the values."
        Graph.HEART_RATE -> "Heart rate through the night. Show As Text has the values."
        Graph.LIGHT -> "Light through the night. Show As Text has the values."
        Graph.NOISE -> "Noise through the night. Show As Text has the values."
    }
}
