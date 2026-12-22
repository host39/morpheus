package com.host39.morpheus.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.host39.morpheus.MorpheusApplication
import com.host39.morpheus.sync.Sync

private enum class Tab(val label: String) {
    TONIGHT("Tonight"),
    NIGHTS("Nights"),
    TRENDS("Trends"),
    ALARMS("Alarms"),
}

@Composable
fun MorpheusApp() {
    val app = LocalContext.current.applicationContext as MorpheusApplication
    val library by app.libraries.current.collectAsStateWithLifecycle()
    Screens(viewModel(key = library.id) { MorpheusViewModel(app, library) }, app.sync)
}

@Composable
private fun Screens(model: MorpheusViewModel, sync: Sync) {
    val recording by model.recording.collectAsStateWithLifecycle()
    val report by model.report.collectAsStateWithLifecycle()
    val nights by model.nights.collectAsStateWithLifecycle()
    val preferences by model.preferences.collectAsStateWithLifecycle()
    val lullaby by model.lullaby.collectAsStateWithLifecycle()
    val alarms by model.alarms.collectAsStateWithLifecycle()
    val suggestion by model.suggestion.collectAsStateWithLifecycle()
    val canReadUse by model.canReadUse.collectAsStateWithLifecycle()
    LifecycleResumeEffect(model) {
        model.resume()
        onPauseOrDispose {}
    }
    var tab by rememberSaveable { mutableStateOf(Tab.TONIGHT) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }

    recording?.let {
        TrackingScreen(
            it,
            lullaby,
            model::pauseTracking,
            model::resumeTracking,
            model::stopTracking,
            model::stopLullaby,
        )
        return
    }
    val showsTabs = report == null && !settingsOpen
    Scaffold(bottomBar = { if (showsTabs) TabBar(tab) { tab = it } }) { padding ->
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
                settingsOpen ->
                    SettingsScreen(
                        model,
                        sync,
                        onReviewAlarms = {
                            settingsOpen = false
                            tab = Tab.ALARMS
                        },
                        onClose = { settingsOpen = false },
                    )
                tab == Tab.TONIGHT ->
                    TonightScreen(
                        nights?.firstOrNull(),
                        preferences,
                        alarms.next,
                        onStart = model::startTracking,
                        onOpen = { model.openNight(it.night.id) },
                        onPreferences = model::savePreferences,
                        onSettings = { settingsOpen = true },
                    ) {
                        SyncNotice(model) { settingsOpen = true }
                        suggestion?.let {
                            SuggestedNightPanel(
                                it,
                                onAdd = { model.addSuggestion(it) },
                                onDismiss = { model.dismissSuggestion(it) },
                            )
                        }
                        LullabyPanel(
                            preferences.lullaby,
                            lullaby,
                            onSave = { model.savePreferences(preferences.copy(lullaby = it)) },
                            onPlay = model::playLullaby,
                            onStop = model::stopLullaby,
                        )
                        ListeningSetting(preferences.listens) {
                            model.savePreferences(preferences.copy(listens = it))
                        }
                    }
                tab == Tab.TRENDS -> TrendsScreen(nights.orEmpty(), preferences.goalMinutes)
                tab == Tab.ALARMS -> AlarmsScreen(alarms, model::changeAlarms)
                else ->
                    NightsScreen(
                        nights,
                        onOpen = { model.openNight(it.night.id) },
                        onAdd = model::addNight,
                    ) {
                        SuggestedNightSetting(preferences.suggestsNights, canReadUse) {
                            model.savePreferences(preferences.copy(suggestsNights = it))
                        }
                    }
            }
        }
    }
}

@Composable
private fun TabBar(selected: Tab, onSelect: (Tab) -> Unit) {
    Segments(
        Tab.entries,
        selected,
        Tab::label,
        Modifier.navigationBarsPadding().padding(16.dp),
        Role.Tab,
        onSelect,
    )
}
