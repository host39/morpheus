package com.host39.morpheus.sensortest

import android.content.Context
import com.host39.morpheus.bindings.MotionSample
import com.host39.morpheus.domain.NightEvent
import java.io.File
import java.io.FileOutputStream
import java.util.zip.GZIPOutputStream

/**
 * Raw readings of one test in the format that `morpheus-replay` reads.
 *
 * Every flush writes a complete gzip member, so a test that the system kills can still be read.
 */
class TestLog(private val file: File) {
    private val lines = StringBuilder()

    fun addNote(text: String) {
        lines.append("# ").append(text).append('\n')
    }

    fun addMotion(sample: MotionSample) {
        lines.append("motion,${sample.atMs},${sample.x},${sample.y},${sample.z}\n")
    }

    fun addLight(atMs: Long, lux: Float?) {
        lines.append("light,$atMs,${lux ?: ""}\n")
    }

    fun addEvent(event: NightEvent) {
        lines.append("event,${event.atMs},${event.kind.name.lowercase()}\n")
    }

    fun addEnd(atMs: Long) {
        lines.append("end,$atMs\n")
    }

    fun flush() {
        if (lines.isEmpty()) return
        GZIPOutputStream(FileOutputStream(file, true)).bufferedWriter().use { it.append(lines) }
        lines.clear()
    }

    companion object {
        /** Only the latest test is kept. */
        fun find(context: Context): File = File(context.filesDir, "sensor-test.csv.gz")
    }
}
