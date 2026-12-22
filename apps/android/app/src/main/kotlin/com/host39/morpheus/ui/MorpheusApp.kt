package com.host39.morpheus.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

private enum class Tab(val label: String) {
    TONIGHT("Tonight"),
    NIGHTS("Nights"),
    TRENDS("Trends"),
    ALARMS("Alarms"),
}

@Composable
fun MorpheusApp(model: MorpheusViewModel = viewModel()) {
    val recording by model.recording.collectAsStateWithLifecycle()
    val report by model.report.collectAsStateWithLifecycle()
    val nights by model.nights.collectAsStateWithLifecycle()
    val preferences by model.preferences.collectAsStateWithLifecycle()
    val alarms by model.alarms.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.TONIGHT) }

    recording?.let {
        TrackingScreen(it, model::pauseTracking, model::resumeTracking, model::stopTracking)
        return
    }
    Scaffold(bottomBar = { if (report == null) TabBar(tab) { tab = it } }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val current = report
            when {
                current != null -> {
                    BackHandler { model.openNight(null) }
                    NightScreen(
                        current,
                        preferences,
                        onReview = { model.saveReview(current.night, it) },
                        onPreferences = model::savePreferences,
                        onDelete = { model.deleteNight(current.night) },
                        onClose = { model.openNight(null) },
                    )
                }
                tab == Tab.TONIGHT ->
                    TonightScreen(
                        nights?.firstOrNull(),
                        preferences,
                        onStart = model::startTracking,
                        onOpen = { model.openNight(it.night.id) },
                        onPreferences = model::savePreferences,
                    )
                tab == Tab.TRENDS -> TrendsScreen(nights.orEmpty(), preferences.goalMinutes)
                tab == Tab.ALARMS -> AlarmsScreen(alarms, model::changeAlarms)
                else ->
                    NightsScreen(
                        nights,
                        onOpen = { model.openNight(it.night.id) },
                        onAdd = model::addNight,
                    )
            }
        }
    }
}

@Composable
private fun TabBar(selected: Tab, onSelect: (Tab) -> Unit) {
    Surface(
        Modifier.navigationBarsPadding().padding(16.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(6.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Tab.entries.forEach { tab ->
                val active = tab == selected
                val colors = MaterialTheme.colorScheme
                Surface(
                    Modifier.weight(1f).clip(CircleShape).selectable(active, role = Role.Tab) {
                        onSelect(tab)
                    },
                    color = if (active) colors.secondaryContainer else Color.Transparent,
                    contentColor = if (active) colors.onSecondaryContainer else colors.onSurface,
                ) {
                    Box(Modifier.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text(tab.label)
                    }
                }
            }
        }
    }
}
