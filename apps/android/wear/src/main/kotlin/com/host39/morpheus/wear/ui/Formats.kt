package com.host39.morpheus.wear.ui

import android.content.Context
import android.text.format.DateFormat
import com.host39.morpheus.wear.Plan
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit.MINUTES

/** The time like the watch shows it, without AM and PM, which do not fit. */
fun formatTime(context: Context, atMs: Long): String {
    val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"
    return DateTimeFormatter.ofPattern(pattern)
        .format(Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault()))
}

/** "6:30 To 7:00" for an alarm that may ring earlier, and "7:00" for any other one. */
fun formatPlan(context: Context, plan: Plan): String {
    val latest = formatTime(context, plan.atMs)
    val smartMinutes = plan.alarm.smartMinutes
    if (smartMinutes == 0) return latest
    val earliestMs = plan.atMs - MINUTES.toMillis(smartMinutes.toLong())
    return "${formatTime(context, earliestMs)} To $latest"
}

/** The plan if it belongs to the coming night. Null for one later in the week. */
fun Plan.takeIfSoon(nowMs: Long): Plan? = takeIf {
    atMs > nowMs && atMs - nowMs < MINUTES.toMillis(24 * 60)
}

fun formatElapsed(elapsedMs: Long): String {
    val minutes = elapsedMs.coerceAtLeast(0) / 60_000
    return "${minutes / 60}:${"%02d".format(minutes % 60)}"
}
