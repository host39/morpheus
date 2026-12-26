package com.host39.morpheus.ui

import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.host39.morpheus.MorpheusApplication
import com.host39.morpheus.alarm.Alarms
import com.host39.morpheus.client.Conflict
import com.host39.morpheus.client.createRecoveryKey
import com.host39.morpheus.domain.Correction
import com.host39.morpheus.domain.NightSource
import com.host39.morpheus.domain.QuietPeriod
import com.host39.morpheus.lullaby.Lullaby
import com.host39.morpheus.lullaby.LullabyService
import com.host39.morpheus.night.Night
import com.host39.morpheus.night.PhoneUse
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.night.Review
import com.host39.morpheus.night.toCorrection
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.recording.NightService
import com.host39.morpheus.report.NightReport
import com.host39.morpheus.report.NightSummary
import com.host39.morpheus.report.ReportCalculator
import com.host39.morpheus.storage.Library
import com.host39.morpheus.sync.exportLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** State of the screens for one library. */
class MorpheusViewModel(application: MorpheusApplication, private val library: Library) :
    AndroidViewModel(application) {
    private val store = library.nights
    private val settings = library.settings
    private val alarmClock = library.alarms
    private val syncing = application.sync
    private val calculator = ReportCalculator(store, library.watch, alarmClock)

    val clips = library.clips
    val recording = NightService.state
    val preferences = settings.preferences
    val alarms = alarmClock.state
    val lullaby = LullabyService.state
    val account = library.account.state
    val sync = syncing.state

    /** Newest first, or null while loading. */
    val nights: StateFlow<List<NightSummary>?> =
        store.changes
            .map { store.listNights().map(calculator::summarize) }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val phoneUse = PhoneUse(application)
    private val usageAllowed = MutableStateFlow(phoneUse.isAllowed())

    val canReadUse = usageAllowed.asStateFlow()

    private val resumes = MutableStateFlow(0)

    /** A night that the user may have forgotten to track. */
    val suggestion: StateFlow<QuietPeriod?> =
        combine(nights, preferences, resumes) { summaries, preferences, _ ->
                if (!preferences.suggestsNights || summaries == null) return@combine null
                phoneUse
                    .suggestNight(summaries.map(NightSummary::night), System.currentTimeMillis())
                    ?.takeIf { it.period.endMs > preferences.dismissedNightMs }
            }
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

    /** The user may come back from the Android settings, or in the morning. */
    fun resume() {
        usageAllowed.value = phoneUse.isAllowed()
        viewModelScope.launch(Dispatchers.IO) { clips.refresh() }
        viewModelScope.launch(Dispatchers.IO) { syncing.startIfOld() }
        resumes.update { it + 1 }
    }

    /** Adds the suggested night and opens it, so that the user can correct it. */
    fun addSuggestion(suggestion: QuietPeriod) {
        viewModelScope.launch(Dispatchers.IO) {
            val id =
                store.addNight(
                    suggestion.period.startMs,
                    nap = false,
                    suggestion.toCorrection(),
                    NightSource.PHONE_USE,
                )
            openNight(id)
        }
    }

    fun dismissSuggestion(suggestion: QuietPeriod) =
        savePreferences(preferences.value.copy(dismissedNightMs = suggestion.period.endMs))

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

    /** Returns what went wrong, or null. */
    suspend fun export(file: Uri): String? =
        withContext(Dispatchers.IO) { exportLibrary(getApplication(), library, file) }

    /** The next sync deletes it on the server and the other devices too. */
    fun deleteSleepData() {
        viewModelScope.launch(Dispatchers.IO) {
            store.deleteNights()
            alarmClock.deletePastRings()
        }
    }

    fun changeAlarms(change: (Alarms) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) { change(alarmClock) }
    }

    fun listen(on: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            settings.save(preferences.value.copy(listens = on))
        }
    }

    fun saveClips(on: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { clips.enable(on) }
    }

    fun deleteClips() {
        viewModelScope.launch(Dispatchers.IO) { clips.delete() }
    }

    fun savePreferences(preferences: Preferences) = settings.save(preferences)

    fun syncNow() = syncing.startNow()

    /** Returns what is in the way, or null. */
    suspend fun decide(conflict: Conflict, keepsHere: Boolean): String? =
        withContext(Dispatchers.IO) { syncing.decide(conflict, keepsHere) }

    private var draftedKey: String? = null

    /** The recovery key that the user writes down. It stays the same while the screen turns. */
    fun draftRecoveryKey(): String = draftedKey ?: createRecoveryKey().also { draftedKey = it }

    /** The next one is another one. */
    fun forgetRecoveryKey() {
        draftedKey = null
    }

    suspend fun signOut() = withContext(Dispatchers.IO) { syncing.signOut() }
}
