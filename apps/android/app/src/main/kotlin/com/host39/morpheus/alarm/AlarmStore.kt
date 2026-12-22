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
)

/**
 * Keeps alarms where the phone can read them after a restart, before the user unlocks it.
 *
 * @param name null keeps everything in memory
 */
class AlarmStore(context: Context, name: String? = "alarms.db") :
    SQLiteOpenHelper(context.createDeviceProtectedStorageContext(), name, null, VERSION) {

    override fun onConfigure(database: SQLiteDatabase) {
        database.setForeignKeyConstraintsEnabled(true)
    }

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

    fun saveAlarm(stored: StoredAlarm): Long {
        val alarm = stored.alarm
        val values =
            ContentValues().apply {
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
            }
        if (alarm.id == 0L) return writableDatabase.insertOrThrow("alarms", null, values)
        writableDatabase.update("alarms", values, "id = ?", arrayOf("${alarm.id}"))
        return alarm.id
    }

    /** Also deletes what is known about its rings. */
    fun deleteAlarm(id: Long) {
        writableDatabase.delete("alarms", "id = ?", arrayOf("$id"))
    }

    fun saveRing(ring: Ring): Long {
        val values =
            ContentValues().apply {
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
        if (ring.id == 0L) return writableDatabase.insertOrThrow("rings", null, values)
        writableDatabase.update("rings", values, "id = ?", arrayOf("${ring.id}"))
        return ring.id
    }

    private fun readAlarm(row: Cursor): StoredAlarm {
        val alarm =
            Alarm(
                id = row.long("id"),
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
        return StoredAlarm(alarm, row.longOrNull("next_at_ms"), row.long("handled_until_ms"))
    }

    private fun readRing(row: Cursor): Ring =
        Ring(
            id = row.long("id"),
            alarmId = row.long("alarm_id"),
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
                id INTEGER PRIMARY KEY,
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
                handled_until_ms INTEGER NOT NULL
            );
            CREATE TABLE rings (
                id INTEGER PRIMARY KEY,
                alarm_id INTEGER NOT NULL REFERENCES alarms (id) ON DELETE CASCADE,
                scheduled_at_ms INTEGER NOT NULL,
                started_at_ms INTEGER NOT NULL,
                phase TEXT NOT NULL,
                due_at_ms INTEGER NOT NULL,
                snoozes INTEGER NOT NULL,
                checks INTEGER NOT NULL,
                ended_at_ms INTEGER,
                outcome TEXT
            );
            CREATE INDEX rings_alarm ON rings (alarm_id)
            """
    }
}
