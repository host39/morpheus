package com.host39.morpheus.storage

import android.database.Cursor
import androidx.core.database.getFloatOrNull
import androidx.core.database.getIntOrNull
import androidx.core.database.getLongOrNull
import androidx.core.database.getStringOrNull

fun <Value> Cursor.map(read: (Cursor) -> Value): List<Value> =
    buildList(count) { while (moveToNext()) add(read(this@map)) }

fun Cursor.string(column: String): String = getString(getColumnIndexOrThrow(column))

fun Cursor.stringOrNull(column: String): String? = getStringOrNull(getColumnIndexOrThrow(column))

fun Cursor.int(column: String): Int = getInt(getColumnIndexOrThrow(column))

fun Cursor.intOrNull(column: String): Int? = getIntOrNull(getColumnIndexOrThrow(column))

fun Cursor.long(column: String): Long = getLong(getColumnIndexOrThrow(column))

fun Cursor.longOrNull(column: String): Long? = getLongOrNull(getColumnIndexOrThrow(column))

fun Cursor.floatOrNull(column: String): Float? = getFloatOrNull(getColumnIndexOrThrow(column))
