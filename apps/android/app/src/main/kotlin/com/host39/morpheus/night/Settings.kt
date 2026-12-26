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
    HEART_RATE("Heart Rate"),
    LIGHT("Light"),
    NOISE("Noise"),
}

/** Parts of the Tonight screen that the user can leave out. */
enum class TonightPart(val label: String) {
    CHECK("Bedtime Check"),
    LULLABY("Lullaby"),
    LISTENING("Snoring"),
    LAST_NIGHT("Last Night"),
}

enum class Theme(val label: String) {
    AUTOMATIC("Like The Phone"),
    DARK("Dark"),
    LIGHT("Light"),
}

enum class Accent(val label: String) {
    DAWN("Dawn"),
    DUSK("Dusk"),
    MEADOW("Meadow"),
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
    // How the app looks belongs to this phone and is never synced.
    val hiddenTonight: Set<TonightPart> = emptySet(),
    val theme: Theme = Theme.AUTOMATIC,
    val accent: Accent = Accent.DAWN,
    /** Shows a running night in dim amber on black. */
    val dimsTracking: Boolean = true,
)

/** @param name file of the preferences */
class Settings(context: Context, name: String, private val stopListening: () -> Unit = {}) {
    private val saved = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val current = MutableStateFlow(load())

    val preferences: StateFlow<Preferences> = current.asStateFlow()

    @Synchronized
    fun save(preferences: Preferences) {
        saved.edit { write(preferences) }
        if (current.value.listens && !preferences.listens) stopListening()
        current.value = preferences
    }

    /** Changes the preferences if [isOld] still holds, and returns once they are on the disk. */
    @Synchronized
    fun replace(isOld: (Preferences) -> Boolean, change: (Preferences) -> Preferences): Boolean {
        if (!isOld(current.value)) return false
        val preferences = change(current.value)
        saved.edit(commit = true) { write(preferences) }
        if (current.value.listens && !preferences.listens) stopListening()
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
        putStringSet("hidden_tonight", preferences.hiddenTonight.map { it.name }.toSet())
        putString("theme", preferences.theme.name)
        putString("accent", preferences.accent.name)
        putBoolean("dims_tracking", preferences.dimsTracking)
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
            hiddenTonight =
                saved
                    .getStringSet("hidden_tonight", emptySet())
                    .orEmpty()
                    .map(TonightPart::valueOf)
                    .toSet(),
            theme = saved.getString("theme", null)?.let(Theme::valueOf) ?: defaults.theme,
            accent = saved.getString("accent", null)?.let(Accent::valueOf) ?: defaults.accent,
            dimsTracking = saved.getBoolean("dims_tracking", defaults.dimsTracking),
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
