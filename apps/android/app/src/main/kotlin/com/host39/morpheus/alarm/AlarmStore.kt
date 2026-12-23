package com.host39.morpheus.alarm

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.host39.morpheus.storage.int
import com.host39.morpheus.storage.long
import com.host39.morpheus.storage.longOrNull
import com.host39.morpheus.storage.map
import com.host39.morpheus.storage.string
import com.host39.morpheus.storage.stringOrNull
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/** An alarm with the state that only [Alarms] changes. */
data class StoredAlarm(
    val alarm: Alarm,
    val nextAtMs: Long?,
    /** Later than now after an early ring, so that the same morning does not ring twice. */
    val handledUntilMs: Long,
    /** Came from another device, and the user has not decided about it here. */
    val arrived: Boolean = false,
)

/**
 * Keeps alarms where the phone can read them after a restart, before the user unlocks it.
 *
 * @param name null keeps everything in memory
 */
class AlarmStore(context: Context, name: String?) :
    SQLiteOpenHelper(context.createDeviceProtectedStorageContext(), name, null, VERSION) {

    override fun onCreate(database: SQLiteDatabase) {
        SCHEMA.split(";").filter(String::isNotBlank).forEach(database::execSQL)
    }

    override fun onUpgrade(database: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun listAlarms(): List<StoredAlarm> =
        readableDatabase.rawQuery("SELECT * FROM alarms ORDER BY minute_of_day, id", null).use {
            it.map(::readAlarm)
        }

    /** Rings that have not ended, the oldest first. */
    fun listActiveRings(): List<Ring> =
        readableDatabase
            .rawQuery(
                "SELECT * FROM rings WHERE ended_at_ms IS NULL ORDER BY started_at_ms, id",
                null,
            )
            .use { it.map(::readRing) }

    fun listRings(fromMs: Long, toMs: Long): List<Ring> =
        readableDatabase
            .rawQuery(
                "SELECT * FROM rings WHERE started_at_ms BETWEEN ? AND ? ORDER BY started_at_ms",
                arrayOf("$fromMs", "$toMs"),
            )
            .use { it.map(::readRing) }

    fun saveAlarm(stored: StoredAlarm) {
        val alarm = stored.alarm
        val values =
            ContentValues().apply {
                put("id", alarm.id)
                put("minute_of_day", alarm.time.toSecondOfDay() / 60)
                put("days", alarm.days.sorted().joinToString(",") { it.name })
                put("label", alarm.label)
                put("enabled", alarm.enabled)
                put("skipped_day", alarm.skippedDay?.toEpochDay())
                put("smart_minutes", alarm.smartMinutes)
                put("snooze_minutes", alarm.snoozeMinutes)
                put("snooze_limit", alarm.snoozeLimit)
                put("challenge_use", alarm.challengeUse.name)
                put("challenge", alarm.challenge.name)
                put("barcode", alarm.barcode)
                put("difficulty", alarm.difficulty.name)
                put("check_after_minutes", alarm.checkAfterMinutes)
                put("check_answer_minutes", alarm.checkAnswerMinutes)
                put("sound", alarm.sound)
                put("rise_seconds", alarm.riseSeconds)
                put("vibrate", alarm.vibrate)
                put("next_at_ms", stored.nextAtMs)
                put("handled_until_ms", stored.handledUntilMs)
                put("arrived", stored.arrived)
            }
        writableDatabase.replaceOrThrow("alarms", null, values)
    }

    /** Its rings stay, because the nights show them. */
    fun deleteAlarm(id: String) {
        writableDatabase.delete("alarms", "id = ?", arrayOf(id))
    }

    fun findRing(id: String): Ring? =
        readableDatabase
            .rawQuery("SELECT * FROM rings WHERE id = ?", arrayOf(id))
            .use { it.map(::readRing) }
            .singleOrNull()

    fun deleteRing(id: String) {
        writableDatabase.delete("rings", "id = ?", arrayOf(id))
    }

    fun deletePastRings() {
        writableDatabase.delete("rings", "ended_at_ms IS NOT NULL", null)
    }

    fun saveRing(ring: Ring) {
        val values =
            ContentValues().apply {
                put("id", ring.id)
                put("alarm_id", ring.alarmId)
                put("scheduled_at_ms", ring.scheduledAtMs)
                put("started_at_ms", ring.startedAtMs)
                put("phase", ring.phase.name)
                put("due_at_ms", ring.dueAtMs)
                put("snoozes", ring.snoozes)
                put("checks", ring.checks)
                put("ended_at_ms", ring.endedAtMs)
                put("outcome", ring.outcome?.name)
            }
        writableDatabase.replaceOrThrow("rings", null, values)
    }

    private fun readAlarm(row: Cursor): StoredAlarm {
        val alarm =
            Alarm(
                id = row.string("id"),
                time = LocalTime.ofSecondOfDay(row.long("minute_of_day") * 60),
                days =
                    row.string("days")
                        .split(",")
                        .filter(String::isNotEmpty)
                        .map(DayOfWeek::valueOf)
                        .toSet(),
                label = row.string("label"),
                enabled = row.int("enabled") == 1,
                skippedDay = row.longOrNull("skipped_day")?.let(LocalDate::ofEpochDay),
                smartMinutes = row.int("smart_minutes"),
                snoozeMinutes = row.int("snooze_minutes"),
                snoozeLimit = row.int("snooze_limit"),
                challengeUse = ChallengeUse.valueOf(row.string("challenge_use")),
                challenge = ChallengeKind.valueOf(row.string("challenge")),
                barcode = row.stringOrNull("barcode"),
                difficulty = Difficulty.valueOf(row.string("difficulty")),
                checkAfterMinutes = row.int("check_after_minutes"),
                checkAnswerMinutes = row.int("check_answer_minutes"),
                sound = row.stringOrNull("sound"),
                riseSeconds = row.int("rise_seconds"),
                vibrate = row.int("vibrate") == 1,
            )
        return StoredAlarm(
            alarm,
            nextAtMs = row.longOrNull("next_at_ms"),
            handledUntilMs = row.long("handled_until_ms"),
            arrived = row.int("arrived") == 1,
        )
    }

    private fun readRing(row: Cursor): Ring =
        Ring(
            id = row.string("id"),
            alarmId = row.string("alarm_id"),
            scheduledAtMs = row.long("scheduled_at_ms"),
            startedAtMs = row.long("started_at_ms"),
            phase = Phase.valueOf(row.string("phase")),
            dueAtMs = row.long("due_at_ms"),
            snoozes = row.int("snoozes"),
            checks = row.int("checks"),
            endedAtMs = row.longOrNull("ended_at_ms"),
            outcome = row.stringOrNull("outcome")?.let(Outcome::valueOf),
        )

    private companion object {
        const val VERSION = 1

        /** Columns that end in `at_ms` or `until_ms` are UTC. */
        const val SCHEMA =
            """
            CREATE TABLE alarms (
                id TEXT PRIMARY KEY,
                minute_of_day INTEGER NOT NULL,
                days TEXT NOT NULL,
                label TEXT NOT NULL,
                enabled INTEGER NOT NULL,
                skipped_day INTEGER,
                smart_minutes INTEGER NOT NULL,
                snooze_minutes INTEGER NOT NULL,
                snooze_limit INTEGER NOT NULL,
                challenge_use TEXT NOT NULL,
                challenge TEXT NOT NULL,
                barcode TEXT,
                difficulty TEXT NOT NULL,
                check_after_minutes INTEGER NOT NULL,
                check_answer_minutes INTEGER NOT NULL,
                sound TEXT,
                rise_seconds INTEGER NOT NULL,
                vibrate INTEGER NOT NULL,
                next_at_ms INTEGER,
                handled_until_ms INTEGER NOT NULL,
                arrived INTEGER NOT NULL
            );
            CREATE TABLE rings (
                id TEXT PRIMARY KEY,
                alarm_id TEXT NOT NULL,
                scheduled_at_ms INTEGER NOT NULL,
                started_at_ms INTEGER NOT NULL,
                phase TEXT NOT NULL,
                due_at_ms INTEGER NOT NULL,
                snoozes INTEGER NOT NULL,
                checks INTEGER NOT NULL,
                ended_at_ms INTEGER,
                outcome TEXT
            );
            CREATE INDEX rings_started ON rings (started_at_ms)
            """
    }
}
