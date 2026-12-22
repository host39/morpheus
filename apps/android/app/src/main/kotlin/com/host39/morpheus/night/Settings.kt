package com.host39.morpheus.night

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Graphs of the night view, in their default order. */
enum class Graph(val label: String) {
    HYPNOGRAM("Hypnogram"),
    PHASES("Phases"),
    ACTIGRAPH("Actigraph"),
    LIGHT("Light"),
}

data class Preferences(
    val goalMinutes: Int = 8 * 60,
    /** Every graph in the order it is shown. */
    val graphs: List<Graph> = Graph.entries,
    val hiddenGraphs: Set<Graph> = emptySet(),
)

class Settings(context: Context) {
    private val saved = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val current = MutableStateFlow(load())

    val preferences: StateFlow<Preferences> = current.asStateFlow()

    fun save(preferences: Preferences) {
        saved.edit {
            putInt("goal_minutes", preferences.goalMinutes)
            putString("graphs", preferences.graphs.joinToString(",") { it.name })
            putStringSet("hidden_graphs", preferences.hiddenGraphs.map { it.name }.toSet())
        }
        current.value = preferences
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
        )
    }
}
