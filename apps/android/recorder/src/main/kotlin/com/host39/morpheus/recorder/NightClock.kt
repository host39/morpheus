package com.host39.morpheus.recorder

import android.content.Context
import android.os.SystemClock
import android.provider.Settings

/**
 * Elapsed time since a night began. It follows the clock that never jumps, so changing the time or
 * the time zone during the night has no effect.
 *
 * @property startedAtMs when the night began, in UTC
 * @property startElapsedMs the same moment on the monotonic clock of boot [bootCount]
 */
data class NightClock(val startedAtMs: Long, val startElapsedMs: Long, val bootCount: Int) {
    fun elapsedMs(): Long = elapsedMs(SystemClock.elapsedRealtime())

    fun elapsedMs(monotonicMs: Long): Long = monotonicMs - startElapsedMs

    /**
     * The clock to use now. A restart resets the monotonic clock, and only the wall clock then
     * tells how long the phone was off.
     */
    fun continueAfterRestart(context: Context): NightClock {
        val boot = readBootCount(context)
        if (boot == bootCount) return this
        val elapsedMs = System.currentTimeMillis() - startedAtMs
        return copy(startElapsedMs = SystemClock.elapsedRealtime() - elapsedMs, bootCount = boot)
    }

    companion object {
        /** @param elapsedMs how long ago the night began */
        fun startNow(context: Context, elapsedMs: Long = 0): NightClock =
            NightClock(
                startedAtMs = System.currentTimeMillis() - elapsedMs,
                startElapsedMs = SystemClock.elapsedRealtime() - elapsedMs,
                bootCount = readBootCount(context),
            )

        private fun readBootCount(context: Context): Int =
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
    }
}
