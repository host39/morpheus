package com.host39.morpheus.night

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import com.host39.morpheus.domain.AwakeEdit
import com.host39.morpheus.domain.Correction
import com.host39.morpheus.domain.Interval
import com.host39.morpheus.domain.QuietPeriod
import com.host39.morpheus.domain.findQuietPeriod

private const val SEARCHED_MS = 24 * 3_600_000L

/** Reads when the screen was on. The apps that were used are in the same log and ignored. */
class PhoneUse(private val context: Context) {
    /** The user gives this right in the Android settings. */
    fun isAllowed(): Boolean {
        val operations = context.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION") // The new name needs Android 10.
        val mode =
            operations.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * What may have been last night's sleep, in UTC milliseconds, or null when tracked [nights]
     * already cover that time.
     */
    fun suggestNight(nights: List<Night>, nowMs: Long): QuietPeriod? {
        if (!isAllowed()) return null
        val quiet = findQuietPeriod(readScreenTimes(nowMs - SEARCHED_MS, nowMs)) ?: return null
        val known = nights.any {
            it.startedAtMs < quiet.period.endMs &&
                it.startedAtMs + (it.endedAtMs ?: 0) > quiet.period.startMs
        }
        return quiet.takeUnless { known }
    }

    private fun readScreenTimes(fromMs: Long, toMs: Long): List<Interval> {
        val events =
            context.getSystemService(UsageStatsManager::class.java).queryEvents(fromMs, toMs)
        val event = UsageEvents.Event()
        var onSinceMs: Long? = null
        return buildList {
            while (events.getNextEvent(event)) {
                when (event.eventType) {
                    UsageEvents.Event.SCREEN_INTERACTIVE -> onSinceMs = event.timeStamp
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                        add(Interval(onSinceMs ?: fromMs, event.timeStamp))
                        onSinceMs = null
                    }
                }
            }
            onSinceMs?.let { add(Interval(it, toMs)) }
        }
    }
}

/** The times of a night without readings, counted from its start. */
fun QuietPeriod.toCorrection(): Correction {
    val startMs = period.startMs
    val endMs = period.endMs - startMs
    return Correction(
        intoBedMs = 0,
        fellAsleepMs = 0,
        wokeUpMs = endMs,
        outOfBedMs = endMs,
        awakeEdits =
            uses.map {
                AwakeEdit(Interval(it.startMs - startMs, it.endMs - startMs), awake = true)
            },
    )
}
