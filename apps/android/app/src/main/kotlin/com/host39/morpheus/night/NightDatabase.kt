package com.host39.morpheus.night

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class NightDatabase(context: Context, name: String?) :
    SQLiteOpenHelper(context, name, null, VERSION) {

    override fun onConfigure(database: SQLiteDatabase) {
        database.setForeignKeyConstraintsEnabled(true)
        database.enableWriteAheadLogging()
    }

    override fun onCreate(database: SQLiteDatabase) {
        SCHEMA.split(";").filter(String::isNotBlank).forEach(database::execSQL)
    }

    override fun onUpgrade(database: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private companion object {
        const val VERSION = 1

        /**
         * Times are milliseconds since the start of the night, except `started_at_ms`, which is
         * UTC. An empty value is unknown. A recording has the id of its night, and can arrive from
         * the server before it.
         */
        const val SCHEMA =
            """
            CREATE TABLE nights (
                id TEXT PRIMARY KEY,
                nap INTEGER NOT NULL,
                source TEXT NOT NULL,
                started_at_ms INTEGER NOT NULL,
                start_elapsed_ms INTEGER NOT NULL,
                boot_count INTEGER NOT NULL,
                zone TEXT NOT NULL,
                offset_minutes INTEGER NOT NULL,
                ended_at_ms INTEGER,
                into_bed_ms INTEGER,
                fell_asleep_ms INTEGER,
                woke_up_ms INTEGER,
                out_of_bed_ms INTEGER,
                rating INTEGER CHECK (rating BETWEEN 1 AND 5),
                note TEXT NOT NULL DEFAULT ''
            );
            CREATE INDEX nights_started ON nights (started_at_ms);
            CREATE TABLE recordings (
                night_id TEXT PRIMARY KEY,
                movement_version INTEGER NOT NULL,
                sound_version INTEGER
            );
            CREATE TABLE epochs (
                night_id TEXT NOT NULL REFERENCES recordings (night_id) ON DELETE CASCADE,
                position INTEGER NOT NULL,
                movement_mean REAL,
                movement_peak REAL,
                lux REAL,
                noise_mean REAL,
                noise_peak REAL,
                PRIMARY KEY (night_id, position)
            ) WITHOUT ROWID;
            CREATE TABLE watch_epochs (
                night_id TEXT NOT NULL REFERENCES recordings (night_id) ON DELETE CASCADE,
                position INTEGER NOT NULL,
                movement_mean REAL,
                movement_peak REAL,
                heart_rate REAL,
                PRIMARY KEY (night_id, position)
            ) WITHOUT ROWID;
            CREATE TABLE watch_recordings (
                id TEXT PRIMARY KEY,
                night_id TEXT NOT NULL REFERENCES recordings (night_id) ON DELETE CASCADE,
                shift_ms INTEGER NOT NULL,
                epochs INTEGER NOT NULL,
                complete INTEGER NOT NULL,
                battery_start INTEGER,
                battery_end INTEGER
            );
            CREATE INDEX watch_recordings_night ON watch_recordings (night_id);
            CREATE TABLE events (
                night_id TEXT NOT NULL REFERENCES recordings (night_id) ON DELETE CASCADE,
                at_ms INTEGER NOT NULL,
                kind TEXT NOT NULL
            );
            CREATE INDEX events_night ON events (night_id, at_ms);
            CREATE TABLE sounds (
                night_id TEXT NOT NULL REFERENCES recordings (night_id) ON DELETE CASCADE,
                at_ms INTEGER NOT NULL,
                kind TEXT NOT NULL,
                confidence INTEGER NOT NULL
            );
            CREATE INDEX sounds_night ON sounds (night_id, at_ms);
            CREATE TABLE awake_edits (
                night_id TEXT NOT NULL REFERENCES nights (id) ON DELETE CASCADE,
                position INTEGER NOT NULL,
                start_ms INTEGER NOT NULL,
                end_ms INTEGER NOT NULL,
                awake INTEGER NOT NULL,
                PRIMARY KEY (night_id, position)
            ) WITHOUT ROWID;
            CREATE TABLE night_tags (
                night_id TEXT NOT NULL REFERENCES nights (id) ON DELETE CASCADE,
                tag TEXT NOT NULL,
                PRIMARY KEY (night_id, tag)
            ) WITHOUT ROWID
            """
    }
}
