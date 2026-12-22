package com.host39.morpheus.night

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import com.host39.morpheus.bindings.movementVersion
import com.host39.morpheus.bindings.soundVersion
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
import com.host39.morpheus.storage.floatOrNull
import com.host39.morpheus.storage.int
import com.host39.morpheus.storage.intOrNull
import com.host39.morpheus.storage.long
import com.host39.morpheus.storage.longOrNull
import com.host39.morpheus.storage.map
import com.host39.morpheus.storage.string
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Keeps the nights in the phone's database. Every method blocks, so call them off the main thread.
 */
class NightStore(private val helper: NightDatabase) {
    private val database: SQLiteDatabase
        get() = helper.writableDatabase

    private val changeCount = MutableStateFlow(0)

    /** Grows with every change, except the readings of a running night. */
    val changes: StateFlow<Int> = changeCount.asStateFlow()

    fun startNight(clock: NightClock, nap: Boolean): String =
        insertNight(nap, NightSource.RECORDED, clock)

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
                    paused = isPaused(id),
                )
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
        database.transaction {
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
            }
            finished.events.forEach { event ->
                val values =
                    ContentValues().apply {
                        put("night_id", id)
                        put("at_ms", event.atMs)
                        put("kind", event.kind.name)
                    }
                insertOrThrow("events", null, values)
            }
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
    }

    fun finishNight(id: String, endedAtMs: Long) {
        val values = ContentValues().apply { put("ended_at_ms", endedAtMs) }
        database.update("nights", values, "id = ?", arrayOf(id))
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
        val id = database.transaction {
            val id =
                insertNight(
                    nap,
                    source,
                    NightClock(startedAtMs, startElapsedMs = 0, bootCount = 0),
                    endedAtMs,
                )
            writeReview(id, Review(correction))
            id
        }
        notifyChange()
        return id
    }

    fun saveReview(id: String, review: Review) {
        database.transaction { writeReview(id, review) }
        notifyChange()
    }

    fun deleteNight(id: String) {
        database.delete("nights", "id = ?", arrayOf(id))
        notifyChange()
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
                        val mean = row.floatOrNull("movement_mean")
                        val peak = row.floatOrNull("movement_peak")
                        val noiseMean = row.floatOrNull("noise_mean")
                        val noisePeak = row.floatOrNull("noise_peak")
                        Epoch(
                            movement =
                                if (mean != null && peak != null) Movement(mean, peak) else null,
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
        return Recording(source, epochs, events, sounds)
    }

    private fun insertNight(
        nap: Boolean,
        source: NightSource,
        clock: NightClock,
        endedAtMs: Long? = null,
    ): String {
        val id = UUID.randomUUID().toString()
        val values =
            ContentValues().apply {
                put("id", id)
                put("nap", nap)
                put("source", source.name)
                if (source == NightSource.RECORDED) {
                    put("movement_version", movementVersion().toInt())
                    put("sound_version", soundVersion().toInt())
                }
                put("started_at_ms", clock.startedAtMs)
                put("start_elapsed_ms", clock.startElapsedMs)
                put("boot_count", clock.bootCount)
                put("zone", ZoneId.systemDefault().id)
                put("ended_at_ms", endedAtMs)
            }
        database.insertOrThrow("nights", null, values)
        return id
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
            zone = ZoneId.of(row.string("zone")),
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

    private fun isPaused(id: String): Boolean =
        database
            .rawQuery(
                "SELECT kind FROM events WHERE night_id = ? AND kind IN ('PAUSED', 'RESUMED') " +
                    "ORDER BY at_ms DESC LIMIT 1",
                id,
            )
            .use { it.moveToFirst() && it.string("kind") == NightEventKind.PAUSED.name }

    private fun notifyChange() = changeCount.update { it + 1 }
}

/** A night that is still recorded. */
data class RunningNight(
    val id: String,
    val nap: Boolean,
    val clock: NightClock,
    val epochs: Int,
    val paused: Boolean,
)

private fun SQLiteDatabase.rawQuery(sql: String, vararg arguments: String): Cursor =
    rawQuery(sql, arguments)
