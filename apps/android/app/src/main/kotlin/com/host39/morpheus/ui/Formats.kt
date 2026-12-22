package com.host39.morpheus.ui

import com.host39.morpheus.domain.Stage
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs
import kotlin.math.roundToInt

private val timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
private val dayFormat = DateTimeFormatter.ofPattern("EEEE, MMM d")

fun formatTime(time: LocalDateTime): String = time.format(timeFormat)

fun formatDay(day: LocalDate): String = day.format(dayFormat)

/** For example "7h 12m", or "18m" below one hour. */
fun formatDuration(seconds: Int): String {
    val minutes = abs(seconds) / 60
    return if (minutes < 60) "${minutes}m" else "${minutes / 60}h ${"%02d".format(minutes % 60)}m"
}

fun formatShare(share: Double?): String = share?.let { "${it.roundToInt()}%" } ?: "No Data"

val Stage.label: String
    get() =
        when (this) {
            Stage.AWAKE -> "Awake"
            Stage.ASLEEP -> "Asleep"
            Stage.LIGHT -> "Light"
            Stage.DEEP -> "Deep"
            Stage.REM -> "REM"
            Stage.UNKNOWN -> "No Data"
        }
