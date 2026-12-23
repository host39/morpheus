package com.host39.morpheus.night

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import com.host39.morpheus.domain.Epoch
import com.host39.morpheus.domain.NightEvent
import com.host39.morpheus.report.EPOCH_MS
import com.host39.morpheus.storage.int
import com.host39.morpheus.storage.intOrNull
import com.host39.morpheus.storage.long
import com.host39.morpheus.storage.map
import com.host39.morpheus.storage.string
import kotlin.math.roundToInt

/** What a watch recorded of one night. */
data class WatchRecording(
    val id: String,
    val nightId: String,
    /** When the watch began, in time since the start of the night. */
    val shiftMs: Long,
    /** How many epochs the phone has. */
    val epochs: Int,
    /** Everything has arrived. */
    val complete: Boolean = false,
    val batteryStart: Int? = null,
    val batteryEnd: Int? = null,
)

/**
 * Adds the readings of the watch to the nights of the phone. Every method blocks, so call them off
 * the main thread.
 */
class WatchStore(private val helper: NightDatabase, private val nights: NightStore) {
    private val database: SQLiteDatabase
        get() = helper.writableDatabase

    fun find(id: String): WatchRecording? = select("id", id).singleOrNull()

    fun list(nightId: String): List<WatchRecording> = select("night_id", nightId)

    fun save(recording: WatchRecording) {
        val values =
            ContentValues().apply {
                put("id", recording.id)
                put("night_id", recording.nightId)
                put("shift_ms", recording.shiftMs)
                put("epochs", recording.epochs)
                put("complete", recording.complete)
                put("battery_start", recording.batteryStart)
                put("battery_end", recording.batteryEnd)
            }
        database.replaceOrThrow("watch_recordings", null, values)
        if (recording.complete) nights.notifyChange()
    }

    /**
     * Adds a batch that starts at epoch [first] of the watch, once. Returns how many epochs the
     * phone has then. Whatever lies outside the night is left out.
     */
    fun addReadings(id: String, first: Int, epochs: List<Epoch>, events: List<NightEvent>): Int {
        return database.transaction {
            val recording = find(id) ?: return@transaction 0
            // A repeated batch, or one after a batch that got lost.
            if (first != recording.epochs) return@transaction recording.epochs
            val endedAtMs = nights.findEnd(recording.nightId) ?: Long.MAX_VALUE
            val offset = (recording.shiftMs.toDouble() / EPOCH_MS).roundToInt() + first
            epochs.forEachIndexed { index, epoch ->
                val position = offset + index
                if (position >= 0 && position * EPOCH_MS < endedAtMs) {
                    insertWatchEpoch(recording.nightId, position, epoch)
                }
            }
            events
                .map { it.copy(atMs = it.atMs + recording.shiftMs) }
                .filter { it.atMs in 0..endedAtMs }
                .forEach { insertEvent(recording.nightId, it) }
            val total = first + epochs.size
            val values = ContentValues().apply { put("epochs", total) }
            update("watch_recordings", values, "id = ?", arrayOf(id))
            total
        }
    }

    private fun select(column: String, value: String): List<WatchRecording> =
        database
            .rawQuery("SELECT * FROM watch_recordings WHERE $column = ? ORDER BY shift_ms", value)
            .use { rows ->
                rows.map {
                    WatchRecording(
                        id = it.string("id"),
                        nightId = it.string("night_id"),
                        shiftMs = it.long("shift_ms"),
                        epochs = it.int("epochs"),
                        complete = it.int("complete") == 1,
                        batteryStart = it.intOrNull("battery_start"),
                        batteryEnd = it.intOrNull("battery_end"),
                    )
                }
            }
}
