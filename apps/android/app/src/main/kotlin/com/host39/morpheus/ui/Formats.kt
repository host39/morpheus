package com.host39.morpheus.ui

import com.host39.morpheus.domain.Stage
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs
import kotlin.math.roundToInt

private val timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
private val dayFormat = DateTimeFormatter.ofPattern("EEEE, MMM d")
private val dateFormat = DateTimeFormatter.ofPattern("MMM d")
private val weekdayFormat = DateTimeFormatter.ofPattern("EEE")

fun formatTime(time: LocalDateTime): String = time.format(timeFormat)

fun formatDay(day: LocalDate): String = day.format(dayFormat)

fun formatDate(day: LocalDate): String = day.format(dateFormat)

fun formatWeekday(day: LocalDate): String = day.format(weekdayFormat)

/** Clock time of a [TrendPoint][com.host39.morpheus.domain.TrendPoint]. */
fun formatMinutesAfterNoon(minutes: Int): String =
    LocalTime.NOON.plusMinutes(minutes.toLong()).format(timeFormat)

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
