package com.host39.morpheus.wear

import android.content.Context
import androidx.core.content.edit
import com.host39.morpheus.link.Upcoming
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** An alarm that the watch knows of, by the clock of the watch. */
@Serializable data class Plan(val alarm: Upcoming, val atMs: Long)

/** What the watch remembers between two starts. */
class Memory(context: Context) {
    private val saved = context.getSharedPreferences("memory", Context.MODE_PRIVATE)

    /** Whether a night that the phone starts also starts here. */
    var follows: Boolean
        get() = saved.getBoolean("follows", true)
        set(value) = saved.edit { putBoolean("follows", value) }

    /** The wearer has answered what the app may do. */
    var hasAsked: Boolean
        get() = saved.getBoolean("has_asked", false)
        set(value) = saved.edit { putBoolean("has_asked", value) }

    /** Address of the phone that answered last. */
    var phone: String?
        get() = saved.getString("phone", null)
        set(value) = saved.edit { putString("phone", value) }

    /** Night of the last recording that ended here. */
    var lastNight: String?
        get() = saved.getString("last_night", null)
        set(value) = saved.edit { putString("last_night", value) }

    /** The next alarm, for which the watch vibrates even if the phone is out of reach. */
    var plan: Plan?
        get() = saved.getString("plan", null)?.let { Json.decodeFromString(Plan.serializer(), it) }
        set(value) = saved.edit {
            putString("plan", value?.let { Json.encodeToString(Plan.serializer(), it) })
        }
}
