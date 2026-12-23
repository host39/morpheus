package com.host39.morpheus.ui

import com.host39.morpheus.domain.Stage
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
private val dayFormat = DateTimeFormatter.ofPattern("EEEE, MMM d")
private val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy")
private val dateFormat = DateTimeFormatter.ofPattern("MMM d")
private val weekdayFormat = DateTimeFormatter.ofPattern("EEE")

fun formatTime(time: LocalDateTime): String = time.format(timeFormat)

fun formatTime(time: LocalTime): String = time.format(timeFormat)

/** The digits and the part of the day, which is empty where the clock has 24 hours. */
fun splitTime(time: LocalTime): Pair<String, String> {
    val (digits, period) =
        formatTime(time).split(' ', '\u00a0', '\u202f').partition { part ->
            part.any(Char::isDigit)
        }
    return digits.joinToString(" ") to period.joinToString(" ")
}

/** Moves a UTC time to the time zone of the phone. */
fun localTime(atMs: Long): LocalDateTime =
    LocalDateTime.ofInstant(Instant.ofEpochMilli(atMs), ZoneId.systemDefault())

fun formatDay(day: LocalDate): String = day.format(dayFormat)

/** For example "November 2025". */
fun formatMonth(month: YearMonth): String = month.format(monthFormat)

fun formatDate(day: LocalDate): String = day.format(dateFormat)

/** For example "Today, 6:52 AM". */
fun formatMoment(at: LocalDateTime): String {
    val day = at.toLocalDate()
    val name = if (day == LocalDate.now()) "Today" else formatDate(day)
    return "$name, ${formatTime(at)}"
}

/** For example "Wed, Dec 17". */
fun formatShortDay(day: LocalDate): String = "${formatWeekday(day)}, ${formatDate(day)}"

fun formatWeekday(day: LocalDate): String = day.format(weekdayFormat)

/** Clock time of a [TrendPoint][com.host39.morpheus.domain.TrendPoint]. */
fun formatMinutesAfterNoon(minutes: Int): String =
    LocalTime.NOON.plusMinutes(minutes.toLong()).format(timeFormat)

/** A full hour, for example "10 PM" or "22:00". */
fun formatHour(minutesAfterNoon: Int): String {
    val (digits, period) = splitTime(LocalTime.NOON.plusMinutes(minutesAfterNoon.toLong()))
    return if (period.isEmpty()) digits else "${digits.removeSuffix(":00")} $period"
}

/** When an alarm rings, which is a range with a smart window. */
fun formatRingTime(smartMinutes: Int, at: LocalDateTime): String =
    if (smartMinutes == 0) formatTime(at)
    else
        "${splitTime(at.toLocalTime().minusMinutes(smartMinutes.toLong())).first} To ${formatTime(at)}"

/** For example "7h 12m", or "18m" below one hour. */
fun formatDuration(seconds: Int): String {
    val minutes = abs(seconds) / 60
    return if (minutes < 60) "${minutes}m" else "${minutes / 60}h ${"%02d".format(minutes % 60)}m"
}

/** Rounded up to the next minute, for example "2d 7h" or "7h 15m". */
fun formatWait(ms: Long): String {
    val minutes = (ms.coerceAtLeast(0) + 59_999) / 60_000
    val hours = minutes / 60
    return if (hours >= 24) "${hours / 24}d ${hours % 24}h"
    else formatDuration(minutes.toInt() * 60)
}

fun formatInitial(day: DayOfWeek): String =
    day.getDisplayName(TextStyle.NARROW, Locale.getDefault())

fun formatDayName(day: DayOfWeek): String = day.getDisplayName(TextStyle.FULL, Locale.getDefault())

/** For example "Mon To Sat", or "Mon, Wed" for days that do not follow each other. */
fun formatDays(days: Set<DayOfWeek>): String {
    val sorted = days.sorted()
    fun name(day: DayOfWeek) = day.getDisplayName(TextStyle.SHORT, Locale.getDefault())
    val inARow = sorted.last().value - sorted.first().value == sorted.size - 1
    return when {
        sorted.size == 7 -> "Every Day"
        sorted.size > 2 && inARow -> "${name(sorted.first())} To ${name(sorted.last())}"
        else -> sorted.joinToString(transform = ::name)
    }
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
