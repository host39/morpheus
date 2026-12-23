package com.host39.morpheus.wear.recording

import android.util.AtomicFile
import android.util.Log
import com.host39.morpheus.link.Pause
import com.host39.morpheus.link.Readings
import com.host39.morpheus.link.RecordingState
import com.host39.morpheus.recorder.NightClock
import java.io.File
import java.io.FileOutputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** One recording, without its readings. Times without `At` count from its beginning. */
@Serializable
data class WristRecording(
    val id: String,
    val nap: Boolean,
    val startedAtMs: Long,
    val startElapsedMs: Long,
    val bootCount: Int,
    /** Night of the phone, once the phone has said which one. */
    val night: String? = null,
    val paused: Boolean = false,
    /** Null when the wearer never paused it. */
    val pauseChangedMs: Long? = null,
    val endedMs: Long? = null,
    val epochs: Int = 0,
    val batteryStart: Int? = null,
    val batteryEnd: Int? = null,
) {
    val clock: NightClock
        get() = NightClock(startedAtMs, startElapsedMs, bootCount)

    fun pause(elapsedMs: Long): Pause = Pause(paused, pauseChangedMs?.let { elapsedMs - it })

    fun toState(elapsedMs: Long): RecordingState =
        RecordingState(
            id = id,
            night = night,
            nap = nap,
            elapsedMs = elapsedMs,
            paused = paused,
            pauseAgeMs = pauseChangedMs?.let { elapsedMs - it },
            endedMs = endedMs,
            epochs = epochs,
            batteryStart = batteryStart,
            batteryEnd = batteryEnd,
        )
}

/**
 * Keeps every recording on the watch until the phone has all of it. A recording has two files: how
 * it stands, and its readings with one batch per line.
 */
class RecordingStore(private val folder: File) {
    init {
        folder.mkdirs()
    }

    /** The oldest first. */
    fun list(): List<WristRecording> =
        folder
            .listFiles { file -> file.extension == HEADER }
            .orEmpty()
            .mapNotNull { read(it) }
            .sortedBy { it.startedAtMs }

    fun save(recording: WristRecording) {
        val file = AtomicFile(headerOf(recording.id))
        val stream = file.startWrite()
        try {
            val text = Json.encodeToString(WristRecording.serializer(), recording)
            stream.write(text.encodeToByteArray())
            file.finishWrite(stream)
        } finally {
            // Does nothing after a finished write.
            file.failWrite(stream)
        }
    }

    /** Stores a batch, and then that it is there. A batch that was cut off is never counted. */
    fun append(recording: WristRecording, batch: Readings): WristRecording {
        check(batch.first == recording.epochs) { "A batch is missing" }
        FileOutputStream(readingsOf(recording.id), true).use {
            // Ends the line of a batch that a crash cut off.
            val line = "\n" + Json.encodeToString(Readings.serializer(), batch)
            it.write(line.encodeToByteArray())
            it.fd.sync()
        }
        return recording.copy(epochs = batch.first + batch.epochs.size).also(::save)
    }

    /** The batch that begins at epoch [first], or null when there is none. */
    fun findBatch(recording: WristRecording, first: Int): Readings? {
        if (first >= recording.epochs) return null
        // The last one counts, because one before it may have been stored without being counted.
        return readingsOf(recording.id).useLines { lines ->
            lines
                .filter(String::isNotEmpty)
                .mapNotNull(::readBatch)
                .filter { it.first == first && first + it.epochs.size <= recording.epochs }
                .lastOrNull()
        }
    }

    fun delete(id: String) {
        AtomicFile(headerOf(id)).delete()
        readingsOf(id).delete()
    }

    private fun read(file: File): WristRecording? =
        try {
            val text = AtomicFile(file).readFully().decodeToString()
            Json.decodeFromString(WristRecording.serializer(), text)
        } catch (error: SerializationException) {
            Log.e("RecordingStore", "A recording cannot be read", error)
            null
        }

    private fun readBatch(line: String): Readings? =
        try {
            Json.decodeFromString(Readings.serializer(), line)
        } catch (_: SerializationException) {
            null
        }

    private fun headerOf(id: String) = File(folder, "$id.$HEADER")

    private fun readingsOf(id: String) = File(folder, "$id.jsonl")

    private companion object {
        const val HEADER = "json"
    }
}
