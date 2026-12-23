package com.host39.morpheus.watch

import android.content.Context
import android.util.Log
import com.host39.morpheus.lullaby.LullabyService
import com.host39.morpheus.night.NightStore
import com.host39.morpheus.night.RunningNight
import com.host39.morpheus.night.Settings
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.recording.NightService

/** Controls the recording of this phone. */
class PhoneControl(
    private val context: Context,
    private val nights: NightStore,
    private val settings: Settings,
) : NightControl {
    override fun start(nap: Boolean, elapsedMs: Long): String {
        val id = nights.startNight(NightClock.startNow(context, elapsedMs), nap)
        startService { NightService.send(context) }
        val justStarted = elapsedMs < JUST_STARTED_MS
        if (justStarted && !nap && settings.preferences.value.lullaby.playsTonight) {
            startService { LullabyService.play(context) }
        }
        return id
    }

    override fun elapsedMs(night: RunningNight): Long =
        night.clock.continueAfterRestart(context).elapsedMs()

    override fun setPaused(paused: Boolean) {
        startService {
            NightService.send(context, if (paused) NightService.PAUSE else NightService.RESUME)
        }
    }

    override fun stop(night: RunningNight, endedMs: Long) {
        // Without the service there is nothing left to save.
        if (NightService.state.value == null) nights.finishNight(night.id, endedMs)
        else startService { NightService.stop(context, endedMs) }
    }

    override fun extendStart(night: RunningNight, epochs: Int) =
        NightService.extendStart(nights, night.id, epochs)

    /**
     * Android lets the app start a service from the background while the watch is connected as a
     * companion. Without that the night has the readings of the watch only, until the user opens
     * the app.
     */
    private fun startService(start: () -> Unit) {
        try {
            start()
        } catch (error: IllegalStateException) {
            Log.w("PhoneControl", "The phone cannot record in the background", error)
        }
    }

    private companion object {
        const val JUST_STARTED_MS = 60_000L
    }
}
