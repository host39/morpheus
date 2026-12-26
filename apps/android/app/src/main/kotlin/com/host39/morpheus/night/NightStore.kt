package com.host39.morpheus.night

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import com.host39.morpheus.bindings.movementVersion
import com.host39.morpheus.bindings.soundVersion
import com.host39.morpheus.clips.ClipStore
import com.host39.morpheus.domain.AwakeEdit
import com.host39.morpheus.domain.Correction
import com.host39.morpheus.domain.Epoch
import com.host39.morpheus.domain.FinishedEpochs
import com.host39.morpheus.domain.HeardSound
import com.host39.morpheus.domain.Interval
import com.host39.morpheus.domain.Movement
import com.host39.morpheus.domain.NightEvent
import com.host39.morpheus.domain.NightEventKind
import com.host39.morpheus.domain.NightSource
import com.host39.morpheus.domain.NoiseLevel
import com.host39.morpheus.domain.Recording
import com.host39.morpheus.domain.SoundKind
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.report.EPOCH_MS
import com.host39.morpheus.storage.floatOrNull
import com.host39.morpheus.storage.int
import com.host39.morpheus.storage.intOrNull
import com.host39.morpheus.storage.long
import com.host39.morpheus.storage.longOrNull
import com.host39.morpheus.storage.map
import com.host39.morpheus.storage.string
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Keeps the nights in the phone's database. Every method blocks, so call them off the main thread.
 */
class NightStore(
    private val helper: NightDatabase,
    private val clips: ClipStore? = null,
) {
    private val database: SQLiteDatabase
        get() = helper.writableDatabase

    private val changeCount = MutableStateFlow(0)

    /** Grows with every change, except the readings of a running night. */
    val changes: StateFlow<Int> = changeCount.asStateFlow()

    fun startNight(clock: NightClock, nap: Boolean): String = database.transaction {
        val id = UUID.randomUUID().toString()
        insertNight(createNight(id, nap, NightSource.RECORDED, clock.startedAtMs), clock)
        insertRecording(id, RecordingVersions(movementVersion(), soundVersion()))
        id
    }

    /** The night that is being recorded, also when the app was stopped in between. */
    fun findRunning(): RunningNight? =
        database
            .rawQuery(
                "SELECT * FROM nights WHERE ended_at_ms IS NULL ORDER BY started_at_ms DESC LIMIT 1",
            )
            .use { row ->
                if (!row.moveToFirst()) return null
                val id = row.string("id")
                RunningNight(
                    id = id,
                    nap = row.int("nap") == 1,
                    clock =
                        NightClock(
                            startedAtMs = row.long("started_at_ms"),
                            startElapsedMs = row.long("start_elapsed_ms"),
                            bootCount = row.int("boot_count"),
                        ),
                    epochs = countEpochs(id),
                    lastPause = findLastPause(id),
                )
            }

    fun exists(id: String): Boolean =
        database.rawQuery("SELECT id FROM nights WHERE id = ?", id).use { it.moveToFirst() }

    /** When a finished night ended, since its start. Null while it runs. */
    internal fun findEnd(id: String): Long? =
        database.rawQuery("SELECT ended_at_ms FROM nights WHERE id = ?", id).use {
            if (it.moveToFirst()) it.longOrNull("ended_at_ms") else null
        }

    /** Remembers the clock of this boot, so that a second restart starts from it. */
    fun updateClock(id: String, clock: NightClock) {
        val values =
            ContentValues().apply {
                put("start_elapsed_ms", clock.startElapsedMs)
                put("boot_count", clock.bootCount)
            }
        database.update("nights", values, "id = ?", arrayOf(id))
    }

    fun appendEpochs(id: String, firstPosition: Int, finished: FinishedEpochs) {
        database.transaction { writeEpochs(id, firstPosition, finished) }
    }

    private fun SQLiteDatabase.writeEpochs(
        id: String,
        firstPosition: Int,
        finished: FinishedEpochs,
    ) {
        finished.epochs.forEachIndexed { index, epoch ->
            val values =
                ContentValues().apply {
                    put("night_id", id)
                    put("position", firstPosition + index)
                    put("movement_mean", epoch.movement?.mean)
                    put("movement_peak", epoch.movement?.peak)
                    put("lux", epoch.lux)
                    put("noise_mean", epoch.noise?.mean)
                    put("noise_peak", epoch.noise?.peak)
                }
            insertOrThrow("epochs", null, values)
            // Only a recording from another device brings these. Those of the own watch arrive
            // later, through WatchStore.
            if (epoch.wrist != null || epoch.heartRate != null) {
                insertWatchEpoch(id, firstPosition + index, epoch)
            }
        }
        finished.events.forEach { insertEvent(id, it) }
        finished.sounds.forEach { sound ->
            val values =
                ContentValues().apply {
                    put("night_id", id)
                    put("at_ms", sound.atMs)
                    put("kind", sound.kind.name)
                    put("confidence", sound.confidence.toInt())
                }
            insertOrThrow("sounds", null, values)
        }
    }

    /** Moves the start of a running night back, because the watch has recorded for longer. */
    fun extendStart(id: String, epochs: Int) {
        val shiftMs = epochs * EPOCH_MS
        val arguments = arrayOf<Any>(shiftMs, id)
        database.transaction {
            execSQL(
                "UPDATE nights SET started_at_ms = started_at_ms - ?1, " +
                    "start_elapsed_ms = start_elapsed_ms - ?1 WHERE id = ?2",
                arguments,
            )
            execSQL("UPDATE events SET at_ms = at_ms + ?1 WHERE night_id = ?2", arguments)
            execSQL("UPDATE sounds SET at_ms = at_ms + ?1 WHERE night_id = ?2", arguments)
            execSQL(
                "UPDATE watch_recordings SET shift_ms = shift_ms + ?1 WHERE night_id = ?2",
                arguments,
            )
            listOf("epochs", "watch_epochs").forEach { table ->
                // Two steps, because a position may not exist twice in between.
                execSQL(
                    "UPDATE $table SET position = -1 - position - ?1 WHERE night_id = ?2",
                    arrayOf<Any>(epochs, id),
                )
                execSQL(
                    "UPDATE $table SET position = -1 - position WHERE night_id = ?1",
                    arrayOf<Any>(id),
                )
            }
            // The recorder continues after the last position, so the new ones have to exist.
            repeat(epochs) { position ->
                val values =
                    ContentValues().apply {
                        put("night_id", id)
                        put("position", position)
                    }
                insertOrThrow("epochs", null, values)
            }
        }
    }

    fun finishNight(id: String, endedAtMs: Long) {
        val values = ContentValues().apply { put("ended_at_ms", endedAtMs) }
        database.transaction {
            update("nights", values, "id = ?", arrayOf(id))
            // The user may have stopped it on the watch a while ago.
            deleteAfter(id, endedAtMs)
            // Discard overlapping previews before the finished night can be opened.
            if (clips != null) {
                val started =
                    rawQuery("SELECT started_at_ms FROM nights WHERE id = ?", id).use {
                        if (it.moveToFirst()) it.long("started_at_ms") else null
                    }
                if (started == null) clips.delete(id) else clips.finish(id, started, endedAtMs)
            }
        }
        notifyChange()
    }

    /** Adds a night without readings. The correction holds its times. */
    fun addNight(
        startedAtMs: Long,
        nap: Boolean,
        correction: Correction,
        source: NightSource = NightSource.MANUAL,
    ): String {
        val endedAtMs =
            requireNotNull(correction.outOfBedMs) { "A night without readings needs an end" }
        val night =
            createNight(UUID.randomUUID().toString(), nap, source, startedAtMs)
                .copy(endedAtMs = endedAtMs, review = Review(correction))
        database.transaction { insertNight(night) }
        notifyChange()
        return night.id
    }

    fun saveReview(id: String, review: Review) {
        database.transaction { writeReview(id, review) }
        notifyChange()
    }

    fun deleteNight(id: String) {
        database.transaction { delete(id) }
        clips?.delete(id)
        notifyChange()
    }

    /** Deletes every night and nap that is over. */
    fun deleteNights() {
        database.transaction {
            delete("recordings", "night_id IN (SELECT id FROM nights WHERE $IS_OVER)", null)
            delete("nights", IS_OVER, null)
        }
        clips?.delete()
        notifyChange()
    }

    /**
     * Stores [new], or deletes the night without one, but only while the phone still holds [old].
     * The readings of a night that is only edited stay.
     */
    fun replaceNight(id: String, old: Night?, new: Night?): Boolean {
        val replaced = database.transaction {
            val current =
                rawQuery("SELECT * FROM nights WHERE id = ? AND ended_at_ms IS NOT NULL", id)
                    .use { rows -> rows.map(::readNight) }
                    .singleOrNull()
            if (current != old) return@transaction false
            if (new == null) {
                delete(id)
            } else {
                delete("nights", "id = ?", arrayOf(id))
                insertNight(new)
            }
            true
        }
        if (replaced && new == null) clips?.delete(id)
        if (replaced) notifyChange()
        return replaced
    }

    /**
     * Ids of the finished nights that have readings. A night waits up to a day for the rest from
     * the watch, because the server never replaces readings.
     */
    fun listRecordings(nowMs: Long = System.currentTimeMillis()): List<String> =
        database
            .rawQuery(
                "SELECT night_id FROM recordings WHERE night_id NOT IN " +
                    "(SELECT id FROM nights WHERE ended_at_ms IS NULL) AND night_id NOT IN " +
                    "(SELECT night_id FROM watch_recordings JOIN nights ON nights.id = night_id " +
                    "WHERE NOT complete AND " +
                    "started_at_ms + ended_at_ms > CAST(? AS INTEGER))",
                "${nowMs - LONGEST_WAIT_MS}",
            )
            .use { rows -> rows.map { it.string("night_id") } }

    fun findVersions(nightId: String): RecordingVersions? =
        database
            .rawQuery("SELECT * FROM recordings WHERE night_id = ?", nightId)
            .use { rows ->
                rows.map {
                    RecordingVersions(
                        movement = it.int("movement_version").toUInt(),
                        sound = it.intOrNull("sound_version")?.toUInt(),
                    )
                }
            }
            .singleOrNull()

    /** Adds readings from another device. Returns false when there are some already. */
    fun addRecording(nightId: String, versions: RecordingVersions, recording: Recording): Boolean {
        val added = database.transaction {
            if (findVersions(nightId) != null) return@transaction false
            insertRecording(nightId, versions)
            writeEpochs(
                nightId,
                firstPosition = 0,
                FinishedEpochs(
                    epochs = recording.epochs,
                    events = recording.events,
                    sounds = recording.sounds,
                ),
            )
            true
        }
        if (added) notifyChange()
        return added
    }

    /** Finished nights and naps, newest first. */
    fun listNights(): List<Night> =
        database
            .rawQuery(
                "SELECT * FROM nights WHERE ended_at_ms IS NOT NULL ORDER BY started_at_ms DESC",
            )
            .use { rows -> rows.map { readNight(it) } }

    /** The original readings, untouched by corrections. */
    fun readRecording(night: Night): Recording = readRecording(night.id, night.source)

    fun readRecording(id: String, source: NightSource): Recording {
        val epochs =
            database
                .rawQuery("SELECT * FROM epochs WHERE night_id = ? ORDER BY position", id)
                .use { rows ->
                    rows.map { row ->
                        val noiseMean = row.floatOrNull("noise_mean")
                        val noisePeak = row.floatOrNull("noise_peak")
                        Epoch(
                            movement = row.movementOrNull(),
                            wrist = null,
                            heartRate = null,
                            lux = row.floatOrNull("lux"),
                            noise =
                                if (noiseMean != null && noisePeak != null) {
                                    NoiseLevel(noiseMean, noisePeak)
                                } else {
                                    null
                                },
                        )
                    }
                }
        val events =
            database.rawQuery("SELECT * FROM events WHERE night_id = ? ORDER BY at_ms", id).use {
                rows ->
                rows.map {
                    NightEvent(it.long("at_ms"), NightEventKind.valueOf(it.string("kind")))
                }
            }
        val sounds =
            database.rawQuery("SELECT * FROM sounds WHERE night_id = ? ORDER BY at_ms", id).use {
                rows ->
                rows.map {
                    HeardSound(
                        it.long("at_ms"),
                        SoundKind.valueOf(it.string("kind")),
                        it.int("confidence").toUByte(),
                    )
                }
            }
        return Recording(source, addWatch(id, epochs), events, sounds)
    }

    /** Adds what the watch measured, which can go on where the phone was off. */
    private fun addWatch(id: String, epochs: List<Epoch>): List<Epoch> {
        val worn =
            database
                .rawQuery("SELECT * FROM watch_epochs WHERE night_id = ?", id)
                .use { rows ->
                    rows.map {
                        it.int("position") to (it.movementOrNull() to it.floatOrNull("heart_rate"))
                    }
                }
                .toMap()
        val count = maxOf(epochs.size, (worn.keys.maxOrNull() ?: -1) + 1)
        return List(count) { position ->
            val epoch = epochs.getOrNull(position) ?: Epoch(null, null, null, null, null)
            val (wrist, heartRate) = worn[position] ?: return@List epoch
            epoch.copy(wrist = wrist, heartRate = heartRate)
        }
    }

    /** A night that starts where the phone is now. */
    private fun createNight(
        id: String,
        nap: Boolean,
        source: NightSource,
        startedAtMs: Long,
    ): Night {
        val zone = ZoneId.systemDefault()
        val offset = zone.rules.getOffset(Instant.ofEpochMilli(startedAtMs))
        return Night(id, nap, source, startedAtMs, zone.id, offset.totalSeconds / 60, null)
    }

    /** Only a running night needs its [clock]. */
    private fun SQLiteDatabase.insertNight(night: Night, clock: NightClock? = null) {
        val values =
            ContentValues().apply {
                put("id", night.id)
                put("nap", night.nap)
                put("source", night.source.name)
                put("started_at_ms", night.startedAtMs)
                put("start_elapsed_ms", clock?.startElapsedMs ?: 0)
                put("boot_count", clock?.bootCount ?: 0)
                put("zone", night.zoneName)
                put("offset_minutes", night.startOffsetMinutes)
                put("ended_at_ms", night.endedAtMs)
            }
        insertOrThrow("nights", null, values)
        writeReview(night.id, night.review)
    }

    private fun SQLiteDatabase.insertRecording(nightId: String, versions: RecordingVersions) {
        val values =
            ContentValues().apply {
                put("night_id", nightId)
                put("movement_version", versions.movement.toInt())
                put("sound_version", versions.sound?.toInt())
            }
        insertOrThrow("recordings", null, values)
    }

    private fun SQLiteDatabase.delete(id: String) {
        delete("nights", "id = ?", arrayOf(id))
        delete("recordings", "night_id = ?", arrayOf(id))
    }

    private fun SQLiteDatabase.writeReview(id: String, review: Review) {
        val correction = review.correction
        val values =
            ContentValues().apply {
                put("into_bed_ms", correction.intoBedMs)
                put("fell_asleep_ms", correction.fellAsleepMs)
                put("woke_up_ms", correction.wokeUpMs)
                put("out_of_bed_ms", correction.outOfBedMs)
                put("rating", review.rating)
                put("note", review.note)
            }
        update("nights", values, "id = ?", arrayOf(id))
        delete("awake_edits", "night_id = ?", arrayOf(id))
        correction.awakeEdits.forEachIndexed { position, edit ->
            val row =
                ContentValues().apply {
                    put("night_id", id)
                    put("position", position)
                    put("start_ms", edit.interval.startMs)
                    put("end_ms", edit.interval.endMs)
                    put("awake", edit.awake)
                }
            insertOrThrow("awake_edits", null, row)
        }
        delete("night_tags", "night_id = ?", arrayOf(id))
        review.tags.forEach { tag ->
            val row =
                ContentValues().apply {
                    put("night_id", id)
                    put("tag", tag.name)
                }
            insertOrThrow("night_tags", null, row)
        }
    }

    private fun readNight(row: Cursor): Night {
        val id = row.string("id")
        val edits =
            database
                .rawQuery("SELECT * FROM awake_edits WHERE night_id = ? ORDER BY position", id)
                .use { rows ->
                    rows.map {
                        AwakeEdit(
                            Interval(it.long("start_ms"), it.long("end_ms")),
                            awake = it.int("awake") == 1,
                        )
                    }
                }
        val tags =
            database.rawQuery("SELECT tag FROM night_tags WHERE night_id = ?", id).use { rows ->
                rows.map { Tag.valueOf(it.string("tag")) }.toSet()
            }
        return Night(
            id = id,
            nap = row.int("nap") == 1,
            source = NightSource.valueOf(row.string("source")),
            startedAtMs = row.long("started_at_ms"),
            zoneName = row.string("zone"),
            startOffsetMinutes = row.int("offset_minutes"),
            endedAtMs = row.longOrNull("ended_at_ms"),
            review =
                Review(
                    correction =
                        Correction(
                            intoBedMs = row.longOrNull("into_bed_ms"),
                            fellAsleepMs = row.longOrNull("fell_asleep_ms"),
                            wokeUpMs = row.longOrNull("woke_up_ms"),
                            outOfBedMs = row.longOrNull("out_of_bed_ms"),
                            awakeEdits = edits,
                        ),
                    rating = row.intOrNull("rating"),
                    tags = tags,
                    note = row.string("note"),
                ),
        )
    }

    private fun countEpochs(id: String): Int =
        database.rawQuery("SELECT count(*) AS total FROM epochs WHERE night_id = ?", id).use {
            it.moveToFirst()
            it.int("total")
        }

    private fun findLastPause(id: String): NightEvent? =
        database
            .rawQuery(
                "SELECT * FROM events WHERE night_id = ? AND kind IN ('PAUSED', 'RESUMED') " +
                    "ORDER BY at_ms DESC LIMIT 1",
                id,
            )
            .use { rows ->
                rows.map {
                    NightEvent(it.long("at_ms"), NightEventKind.valueOf(it.string("kind")))
                }
            }
            .singleOrNull()

    internal fun notifyChange() = changeCount.update { it + 1 }

    private companion object {
        const val IS_OVER = "ended_at_ms IS NOT NULL"
        const val LONGEST_WAIT_MS = 24 * 3_600_000L
    }
}

/** Formulas that turned the raw samples into the readings. */
data class RecordingVersions(val movement: UInt, val sound: UInt?)

/** A night that is still recorded. */
data class RunningNight(
    val id: String,
    val nap: Boolean,
    val clock: NightClock,
    val epochs: Int,
    /** When the user paused or resumed it last. */
    val lastPause: NightEvent?,
) {
    val paused: Boolean
        get() = lastPause?.kind == NightEventKind.PAUSED

    fun resumeClock(context: Context): NightClock =
        clock.continueAfterRestart(context, maxOf(epochs * EPOCH_MS, lastPause?.atMs ?: 0L))
}

private fun Cursor.movementOrNull(): Movement? {
    val mean = floatOrNull("movement_mean") ?: return null
    return Movement(mean, floatOrNull("movement_peak") ?: return null)
}

/** Leaves an epoch alone that is there already. */
internal fun SQLiteDatabase.insertWatchEpoch(nightId: String, position: Int, epoch: Epoch) {
    val values =
        ContentValues().apply {
            put("night_id", nightId)
            put("position", position)
            put("movement_mean", epoch.wrist?.mean)
            put("movement_peak", epoch.wrist?.peak)
            put("heart_rate", epoch.heartRate)
        }
    insertWithOnConflict("watch_epochs", null, values, SQLiteDatabase.CONFLICT_IGNORE)
}

internal fun SQLiteDatabase.insertEvent(nightId: String, event: NightEvent) {
    val values =
        ContentValues().apply {
            put("night_id", nightId)
            put("at_ms", event.atMs)
            put("kind", event.kind.name)
        }
    insertOrThrow("events", null, values)
}

/** Deletes what was measured after the end of a night. */
private fun SQLiteDatabase.deleteAfter(nightId: String, endedAtMs: Long) {
    val epochs = (endedAtMs + EPOCH_MS - 1) / EPOCH_MS
    listOf("epochs", "watch_epochs").forEach { table ->
        delete(table, "night_id = ? AND position >= $epochs", arrayOf(nightId))
    }
    listOf("events", "sounds").forEach { table ->
        delete(table, "night_id = ? AND at_ms > $endedAtMs", arrayOf(nightId))
    }
}

internal fun SQLiteDatabase.rawQuery(sql: String, vararg arguments: String): Cursor =
    rawQuery(sql, arguments)
