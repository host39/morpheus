package com.host39.morpheus.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.host39.morpheus.MorpheusApplication
import com.host39.morpheus.alarm.Alarms
import com.host39.morpheus.domain.Correction
import com.host39.morpheus.lullaby.Lullaby
import com.host39.morpheus.lullaby.LullabyService
import com.host39.morpheus.night.Night
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.night.Review
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.recording.NightService
import com.host39.morpheus.report.NightReport
import com.host39.morpheus.report.NightSummary
import com.host39.morpheus.report.ReportCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MorpheusViewModel(application: Application) : AndroidViewModel(application) {
    private val store = (application as MorpheusApplication).nights
    private val settings = (application as MorpheusApplication).settings
    private val alarmClock = (application as MorpheusApplication).alarms
    private val calculator = ReportCalculator(store, alarmClock)

    val recording = NightService.state
    val preferences = settings.preferences
    val alarms = alarmClock.state
    val lullaby = LullabyService.state

    /** Newest first, or null while loading. */
    val nights: StateFlow<List<NightSummary>?> =
        store.changes
            .map { store.listNights().map(calculator::summarize) }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val openNight = MutableStateFlow<String?>(null)

    /** The night that is open, or null while none is. */
    val report: StateFlow<NightReport?> =
        combine(openNight, nights, preferences) { id, summaries, preferences ->
                val night = summaries?.find { it.night.id == id }?.night
                night?.let { calculator.calculate(it, summaries, preferences.goalMinutes) }
            }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        // Nothing rings after a force-stop until the app has planned its alarms again.
        changeAlarms(Alarms::wake)
        // Continues a night after the system stopped the service.
        viewModelScope.launch(Dispatchers.IO) {
            if (recording.value == null && store.findRunning() != null) {
                NightService.send(application)
            }
        }
    }

    fun openNight(id: String?) {
        openNight.value = id
    }

    fun startTracking(nap: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (store.findRunning() == null) {
                store.startNight(NightClock.startNow(getApplication()), nap)
            }
            NightService.send(getApplication())
            if (!nap && preferences.value.lullaby.playsTonight)
                LullabyService.play(getApplication())
        }
    }

    fun playLullaby(lullaby: Lullaby) {
        savePreferences(preferences.value.copy(lullaby = lullaby))
        LullabyService.play(getApplication())
    }

    fun stopLullaby() = LullabyService.stop(getApplication())

    fun pauseTracking() = NightService.send(getApplication(), NightService.PAUSE)

    fun resumeTracking() = NightService.send(getApplication(), NightService.RESUME)

    /** Stops the running night and opens its report. */
    fun stopTracking() {
        viewModelScope.launch(Dispatchers.IO) {
            val id = store.findRunning()?.id
            NightService.send(getApplication(), NightService.STOP)
            nights.first { summaries -> summaries.orEmpty().any { it.night.id == id } }
            openNight(id)
        }
    }

    fun addNight(startedAtMs: Long, nap: Boolean, correction: Correction) {
        viewModelScope.launch(Dispatchers.IO) { store.addNight(startedAtMs, nap, correction) }
    }

    fun saveReview(night: Night, review: Review) {
        viewModelScope.launch(Dispatchers.IO) { store.saveReview(night.id, review) }
    }

    fun deleteNight(night: Night) {
        openNight(null)
        viewModelScope.launch(Dispatchers.IO) { store.deleteNight(night.id) }
    }

    fun changeAlarms(change: (Alarms) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) { change(alarmClock) }
    }

    fun savePreferences(preferences: Preferences) = settings.save(preferences)
}
