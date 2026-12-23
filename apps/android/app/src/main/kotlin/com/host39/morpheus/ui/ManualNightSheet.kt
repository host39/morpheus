package com.host39.morpheus.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.host39.morpheus.domain.Correction
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private const val DAY_MINUTES = 24 * 60L
private val LABELS = listOf("Into Bed", "Fell Asleep", "Woke Up", "Out Of Bed")
private val NIGHT_TIMES =
    listOf(LocalTime.of(23, 0), LocalTime.of(23, 20), LocalTime.of(7, 0), LocalTime.of(7, 10))
private val NAP_TIMES =
    listOf(LocalTime.of(14, 0), LocalTime.of(14, 5), LocalTime.of(14, 30), LocalTime.of(14, 35))

/** Adds a night that was not recorded. */
@Composable
fun ManualNightSheet(
    onSave: (startedAtMs: Long, nap: Boolean, correction: Correction) -> Unit,
    onDismiss: () -> Unit,
) {
    val today = remember { LocalDate.now() }
    var nap by remember { mutableStateOf(false) }
    var day by remember { mutableStateOf(findLastDay(NIGHT_TIMES, today.minusDays(1))) }
    var times by remember { mutableStateOf(NIGHT_TIMES) }
    var picking by remember { mutableStateOf(false) }
    // Position of the time that is being typed.
    var typing by remember { mutableStateOf<Int?>(null) }
    val newest = if (nap) today else today.minusDays(1)
    val minutes = placeTimes(times, nap)
    val moments = minutes.map {
        day.atStartOfDay().plusMinutes(it).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    val (intoBed, fellAsleep, wokeUp, outOfBed) = moments
    val problem =
        when {
            minutes.last() - minutes.first() >= DAY_MINUTES || fellAsleep == wokeUp ->
                "These times do not follow each other."
            outOfBed > System.currentTimeMillis() -> "This is not over yet."
            else -> null
        }

    fun save() {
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

    BottomSheet(
        "Add Night By Hand",
        if (nap) "Add Nap" else "Add Night",
        ::save,
        onDismiss,
        canSave = problem == null,
    ) {
        Segments(listOf(false, true), nap, { if (it) "Nap" else "Night" }) {
            nap = it
            times = if (it) NAP_TIMES else NIGHT_TIMES
            day = findLastDay(times, if (it) today else today.minusDays(1))
        }
        FlowRow(
            Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val offered = listOf(newest, newest.minusDays(1))
            offered.forEach { Pill(formatShortDay(it), it == day) { day = it } }
            Pill(if (day in offered) "Pick Date" else formatShortDay(day), day !in offered) {
                picking = true
            }
        }
        LABELS.indices.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { index ->
                    TimeTile(LABELS[index], times[index], Modifier.weight(1f)) { typing = index }
                }
            }
        }
        if (problem != null) {
            Text(problem, color = MaterialTheme.colorScheme.error)
        } else {
            Hint(
                "${formatDuration(((wokeUp - fellAsleep) / 1000).toInt())} Asleep · " +
                    "No Sensor Data · Shown As Entered By Hand",
            )
        }
    }
    if (picking) DateDialog(day, newest, { day = it }) { picking = false }
    typing?.let { index ->
        TimeDialog(
            LABELS[index],
            times[index],
            { time -> times = times.toMutableList().also { it[index] = time } },
        ) {
            typing = null
        }
    }
}

/** The [newest] day, or the one before while the usual times are not over yet. */
private fun findLastDay(times: List<LocalTime>, newest: LocalDate): LocalDate =
    if (LocalTime.now() > times.last()) newest else newest.minusDays(1)

/**
 * Minutes since the start of the chosen day. Whoever goes to bed for the night before noon does so
 * after midnight, and every other time is the next one that the clock shows.
 */
private fun placeTimes(times: List<LocalTime>, nap: Boolean): List<Long> {
    val first = times.first().toSecondOfDay() / 60L
    val start = if (!nap && first < DAY_MINUTES / 2) first + DAY_MINUTES else first
    return times.drop(1).runningFold(start) { before, time ->
        before + Math.floorMod(time.toSecondOfDay() / 60L - before, DAY_MINUTES)
    }
}

@Composable
private fun TimeTile(label: String, time: LocalTime, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick,
        modifier,
        shape = MaterialTheme.shapes.medium,
        color = colors.background,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                label,
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                formatTime(time),
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}
