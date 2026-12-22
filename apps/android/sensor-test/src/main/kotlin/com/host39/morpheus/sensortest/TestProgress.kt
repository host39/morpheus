package com.host39.morpheus.sensortest

import android.content.Context
import android.os.BatteryManager
import androidx.core.content.edit
import com.host39.morpheus.recorder.NightClock

enum class Placement(val label: String) {
    BESIDE_PILLOW("Beside The Pillow"),
    UNDER_SHEET("Under The Sheet"),
    NIGHTSTAND("Nightstand"),
}

/** What a test measures. Kept on disk, because the system may kill the app during the night. */
data class TestProgress(
    val clock: NightClock,
    val placement: Placement,
    val keepAwake: Boolean,
    val running: Boolean = true,
    val elapsedMs: Long = 0,
    val samples: Long = 0,
    val lastSampleMs: Long = 0,
    val longestGapMs: Long = 0,
    val gaps: Int = 0,
    val restarts: Int = 0,
    val batteryStart: Int = 0,
    val batteryNow: Int = 0,
    val charged: Boolean = false,
) {
    fun addSample(atMs: Long): TestProgress {
        val gapMs = atMs - lastSampleMs
        return copy(
            samples = samples + 1,
            lastSampleMs = maxOf(lastSampleMs, atMs),
            longestGapMs = maxOf(longestGapMs, gapMs),
            gaps = if (gapMs >= GAP_MS) gaps + 1 else gaps,
        )
    }

    fun save(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit(commit = true) {
            putLong("startedAtMs", clock.startedAtMs)
            putLong("startElapsedMs", clock.startElapsedMs)
            putInt("bootCount", clock.bootCount)
            putString("placement", placement.name)
            putBoolean("keepAwake", keepAwake)
            putBoolean("running", running)
            putLong("elapsedMs", elapsedMs)
            putLong("samples", samples)
            putLong("lastSampleMs", lastSampleMs)
            putLong("longestGapMs", longestGapMs)
            putInt("gaps", gaps)
            putInt("restarts", restarts)
            putInt("batteryStart", batteryStart)
            putInt("batteryNow", batteryNow)
            putBoolean("charged", charged)
        }
    }

    companion object {
        private const val FILE = "progress"
        /** Longer pauses between samples count as a gap. */
        const val GAP_MS = 5_000L

        fun load(context: Context): TestProgress? {
            val saved = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            val placement = saved.getString("placement", null) ?: return null
            return TestProgress(
                clock =
                    NightClock(
                        startedAtMs = saved.getLong("startedAtMs", 0),
                        startElapsedMs = saved.getLong("startElapsedMs", 0),
                        bootCount = saved.getInt("bootCount", 0),
                    ),
                placement = Placement.valueOf(placement),
                keepAwake = saved.getBoolean("keepAwake", true),
                running = saved.getBoolean("running", false),
                elapsedMs = saved.getLong("elapsedMs", 0),
                samples = saved.getLong("samples", 0),
                lastSampleMs = saved.getLong("lastSampleMs", 0),
                longestGapMs = saved.getLong("longestGapMs", 0),
                gaps = saved.getInt("gaps", 0),
                restarts = saved.getInt("restarts", 0),
                batteryStart = saved.getInt("batteryStart", 0),
                batteryNow = saved.getInt("batteryNow", 0),
                charged = saved.getBoolean("charged", false),
            )
        }
    }
}

fun readBattery(context: Context): Int =
    context
        .getSystemService(BatteryManager::class.java)
        .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

fun isCharging(context: Context): Boolean =
    context.getSystemService(BatteryManager::class.java).isCharging
