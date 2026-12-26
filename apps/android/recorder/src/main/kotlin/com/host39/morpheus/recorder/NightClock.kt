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
     * A restart resets the monotonic clock, so elapsed time is estimated from the wall clock.
     * [minimumElapsedMs] prevents a wall clock rollback from moving before saved observations.
     */
    fun continueAfterRestart(
        context: Context,
        minimumElapsedMs: Long = Long.MIN_VALUE,
    ): NightClock =
        continueAfterRestart(
            readBootCount(context),
            System.currentTimeMillis(),
            SystemClock.elapsedRealtime(),
            minimumElapsedMs,
        )

    internal fun continueAfterRestart(
        boot: Int,
        wallMs: Long,
        monotonicMs: Long,
        minimumElapsedMs: Long,
    ): NightClock {
        if (boot == bootCount) return this
        val elapsedMs = (wallMs - startedAtMs).coerceAtLeast(minimumElapsedMs)
        return copy(startElapsedMs = monotonicMs - elapsedMs, bootCount = boot)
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
