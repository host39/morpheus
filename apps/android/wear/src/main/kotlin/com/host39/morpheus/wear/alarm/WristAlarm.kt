package com.host39.morpheus.wear.alarm

import com.host39.morpheus.link.Moment
import com.host39.morpheus.link.PhoneState
import com.host39.morpheus.link.WatchRing
import com.host39.morpheus.wear.Plan

/** An alarm on the wrist. */
data class WristRing(
    val label: String,
    /** What the phone says about it. Null while the phone is out of reach. */
    val ring: WatchRing?,
    /** When the phone sounds, by the clock of the watch. Null when it does already. */
    val soundsAtMs: Long? = null,
)

/**
 * Decides when the watch vibrates. The phone is always in charge: while it can be reached the watch
 * does as it says, and otherwise the watch vibrates at the time that it heard last. Stopping that
 * stops the watch only.
 */
data class WristAlarm(
    val plan: Plan? = null,
    val current: WristRing? = null,
    val connected: Boolean = false,
) {
    /** The ring of the phone for which the watch vibrates now. */
    val moment: Moment?
        get() = current?.ring?.moment

    fun follow(phone: PhoneState, nowMs: Long): WristAlarm {
        val shiftMs = nowMs - phone.nowMs
        return WristAlarm(
            plan = phone.upcoming?.let { Plan(it, it.atMs + shiftMs) },
            current =
                phone.ring?.let { ring ->
                    WristRing(ring.label, ring, ring.soundsAtMs?.plus(shiftMs))
                },
            connected = true,
        )
    }

    /** Goes on vibrating for a ring that the phone had begun. */
    fun disconnect(): WristAlarm = copy(current = current?.copy(ring = null), connected = false)

    /** The time of the plan has come and the phone has not said anything. */
    fun startAlone(nowMs: Long): WristAlarm {
        val due = plan?.takeIf { nowMs >= it.atMs } ?: return this
        val isLate = nowMs - due.atMs > LATEST_MS
        if (current != null || isLate || !due.alarm.vibrates) return copy(plan = null)
        return copy(plan = null, current = WristRing(due.alarm.label, ring = null))
    }

    /** Ends a ring that the phone cannot be asked about. */
    fun stopAlone(): WristAlarm = if (current?.ring == null) copy(current = null) else this

    private companion object {
        /** The phone stays silent then too. */
        const val LATEST_MS = 60 * 60_000L
    }
}
