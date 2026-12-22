package com.host39.morpheus.night

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.host39.morpheus.lullaby.Lullaby
import com.host39.morpheus.lullaby.Sound
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Graphs of the night view, in their default order. */
enum class Graph(val label: String) {
    HYPNOGRAM("Hypnogram"),
    PHASES("Phases"),
    ACTIGRAPH("Actigraph"),
    LIGHT("Light"),
    NOISE("Noise"),
}

data class Preferences(
    val goalMinutes: Int = 8 * 60,
    /** Every graph in the order it is shown. */
    val graphs: List<Graph> = Graph.entries,
    val hiddenGraphs: Set<Graph> = emptySet(),
    val lullaby: Lullaby = Lullaby(),
    /** Looks at phone use for nights that were not tracked. */
    val suggestsNights: Boolean = false,
    /** Listens for snoring while a night is tracked. */
    val listens: Boolean = false,
    /** End of the last suggestion that the user turned down. */
    val dismissedNightMs: Long = 0,
)

/** @param name file of the preferences */
class Settings(context: Context, name: String) {
    private val saved = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val current = MutableStateFlow(load())

    val preferences: StateFlow<Preferences> = current.asStateFlow()

    @Synchronized
    fun save(preferences: Preferences) {
        saved.edit { write(preferences) }
        current.value = preferences
    }

    /** Changes the preferences if [isOld] still holds, and returns once they are on the disk. */
    @Synchronized
    fun replace(isOld: (Preferences) -> Boolean, change: (Preferences) -> Preferences): Boolean {
        if (!isOld(current.value)) return false
        val preferences = change(current.value)
        saved.edit(commit = true) { write(preferences) }
        current.value = preferences
        return true
    }

    private fun SharedPreferences.Editor.write(preferences: Preferences) {
        putInt("goal_minutes", preferences.goalMinutes)
        putString("graphs", preferences.graphs.joinToString(",") { it.name })
        putStringSet("hidden_graphs", preferences.hiddenGraphs.map { it.name }.toSet())
        putBoolean("suggests_nights", preferences.suggestsNights)
        putBoolean("listens", preferences.listens)
        putLong("dismissed_night_ms", preferences.dismissedNightMs)
        with(preferences.lullaby) {
            putString("lullaby_sound", sound.name)
            putString("lullaby_file", file)
            putInt("lullaby_volume_percent", volumePercent)
            putInt("lullaby_minutes", minutes)
            putInt("lullaby_fade_minutes", fadeMinutes)
            putBoolean("lullaby_stops_on_sleep", stopsOnSleep)
            putBoolean("lullaby_plays_tonight", playsTonight)
        }
    }

    private fun load(): Preferences {
        val defaults = Preferences()
        return Preferences(
            goalMinutes = saved.getInt("goal_minutes", defaults.goalMinutes),
            graphs =
                saved.getString("graphs", null)?.split(",")?.map(Graph::valueOf) ?: defaults.graphs,
            hiddenGraphs =
                saved
                    .getStringSet("hidden_graphs", emptySet())
                    .orEmpty()
                    .map(Graph::valueOf)
                    .toSet(),
            lullaby = loadLullaby(defaults.lullaby),
            suggestsNights = saved.getBoolean("suggests_nights", defaults.suggestsNights),
            listens = saved.getBoolean("listens", defaults.listens),
            dismissedNightMs = saved.getLong("dismissed_night_ms", defaults.dismissedNightMs),
        )
    }

    private fun loadLullaby(defaults: Lullaby): Lullaby =
        Lullaby(
            sound = saved.getString("lullaby_sound", null)?.let(Sound::valueOf) ?: defaults.sound,
            file = saved.getString("lullaby_file", null),
            volumePercent = saved.getInt("lullaby_volume_percent", defaults.volumePercent),
            minutes = saved.getInt("lullaby_minutes", defaults.minutes),
            fadeMinutes = saved.getInt("lullaby_fade_minutes", defaults.fadeMinutes),
            stopsOnSleep = saved.getBoolean("lullaby_stops_on_sleep", defaults.stopsOnSleep),
            playsTonight = saved.getBoolean("lullaby_plays_tonight", defaults.playsTonight),
        )
}
