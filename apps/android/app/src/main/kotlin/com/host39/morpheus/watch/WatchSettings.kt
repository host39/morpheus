package com.host39.morpheus.watch

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the watch does when an alarm goes off. The phone sounds in every case. */
enum class WatchAlarm(val label: String) {
    OFF("Off"),
    TOGETHER("With The Phone"),
    /** The phone waits a minute, but only while it knows that the watch vibrates. */
    FIRST("Before The Phone"),
}

/** The one watch that may connect. It belongs to this phone and is never synced. */
data class WatchChoice(
    /** Bluetooth address, or null without a watch. */
    val address: String? = null,
    val name: String = "",
    val alarm: WatchAlarm = WatchAlarm.TOGETHER,
)

/** Can be read before the user unlocks the phone, because alarms ask for it. */
class WatchSettings(context: Context) {
    private val saved =
        context
            .createDeviceProtectedStorageContext()
            .getSharedPreferences("watch", Context.MODE_PRIVATE)
    private val current = MutableStateFlow(load())

    val choice: StateFlow<WatchChoice> = current.asStateFlow()

    fun save(choice: WatchChoice) {
        saved.edit {
            putString("address", choice.address)
            putString("name", choice.name)
            putString("alarm", choice.alarm.name)
        }
        current.value = choice
    }

    private fun load(): WatchChoice {
        val defaults = WatchChoice()
        return WatchChoice(
            address = saved.getString("address", null),
            name = saved.getString("name", null) ?: defaults.name,
            alarm = saved.getString("alarm", null)?.let(WatchAlarm::valueOf) ?: defaults.alarm,
        )
    }
}
