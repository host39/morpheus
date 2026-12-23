package com.host39.morpheus.wear.phone

import com.host39.morpheus.link.Pause
import com.host39.morpheus.link.PhoneState
import com.host39.morpheus.wear.recording.WristRecording

/** What the watch has to do with its recording to agree with the phone. */
sealed interface Step {
    data class Start(val night: String, val nap: Boolean) : Step

    data class SetPaused(val paused: Boolean) : Step

    data object Stop : Step
}

/**
 * Compares the phone with the recordings that the watch holds.
 *
 * @param lastNight the night of the last recording that ended here
 * @param follows whether a night of the phone starts the watch too
 * @return null when there is nothing to do
 */
fun findStep(
    phone: PhoneState,
    recordings: List<WristRecording>,
    lastNight: String?,
    follows: Boolean,
    elapsedMs: (WristRecording) -> Long,
): Step? {
    val session = phone.session
    val running = recordings.find { it.endedMs == null }
    if (running == null) {
        // The phone has not yet heard that the wearer stopped the night.
        val unsettled = recordings.any { it.night == null }
        val isOver = session == null || session.night == lastNight
        return if (isOver || unsettled || !follows) null else Step.Start(session.night, session.nap)
    }
    return when {
        // The phone will say which night this is.
        running.night == null -> null
        session?.night != running.night -> Step.Stop
        running.pause(elapsedMs(running)).yieldsTo(Pause(session.paused, session.pauseAgeMs)) ->
            Step.SetPaused(session.paused)
        else -> null
    }
}
