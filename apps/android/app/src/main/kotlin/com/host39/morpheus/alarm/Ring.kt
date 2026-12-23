package com.host39.morpheus.alarm

import com.host39.morpheus.link.Moment
import java.util.UUID
import java.util.concurrent.TimeUnit.MINUTES

enum class Phase {
    /** Silent until it is due: snoozed, or about to start. */
    SILENT,
    RINGING,
    /** Dismissed. Asks whether the user is awake when it is due. */
    RESTING,
    /** Waits for the answer and rings again when it is due. */
    ASKING,
}

enum class Outcome {
    DISMISSED,
    /** The user stopped it without the challenge. */
    STOPPED,
    MISSED,
}

/**
 * One time that an alarm goes off, from the first sound until the user is up. It is stored after
 * every step, so neither a restart nor leaving the screen gives fresh snoozes.
 *
 * Every step is a pure function. Times are UTC milliseconds.
 */
data class Ring(
    val id: String = UUID.randomUUID().toString(),
    val alarmId: String,
    val scheduledAtMs: Long,
    val startedAtMs: Long,
    val phase: Phase = Phase.SILENT,
    /** When [advance] has something to do. */
    val dueAtMs: Long = startedAtMs,
    val snoozes: Int = 0,
    val checks: Int = 0,
    val endedAtMs: Long? = null,
    val outcome: Outcome? = null,
) {
    /** Rang before the time of the alarm, because the user slept lightly. */
    val early: Boolean
        get() = startedAtMs < scheduledAtMs

    /** Tells this call for the user from every other one, also for the watch. */
    val moment: Moment
        get() = Moment(id, asks = phase == Phase.ASKING, snoozes, checks)

    fun snoozesLeft(alarm: Alarm): Int = if (checks > 0) 0 else alarm.snoozeLimit - snoozes

    fun snooze(alarm: Alarm, nowMs: Long): Ring {
        if (phase != Phase.RINGING || snoozesLeft(alarm) <= 0) return this
        val dueAtMs = nowMs + MINUTES.toMillis(alarm.snoozeMinutes.toLong())
        return copy(phase = Phase.SILENT, dueAtMs = dueAtMs, snoozes = snoozes + 1)
    }

    fun dismiss(alarm: Alarm, nowMs: Long): Ring {
        if (phase != Phase.RINGING) return this
        if (alarm.checkAfterMinutes == 0 || checks >= MOST_CHECKS) {
            return end(nowMs, Outcome.DISMISSED)
        }
        val dueAtMs = nowMs + MINUTES.toMillis(alarm.checkAfterMinutes.toLong())
        return copy(phase = Phase.RESTING, dueAtMs = dueAtMs)
    }

    /** Ends a snooze at once, so that the user can dismiss the alarm. */
    fun ringNow(alarm: Alarm, nowMs: Long): Ring =
        if (phase == Phase.SILENT) copy(dueAtMs = nowMs).advance(alarm, nowMs) else this

    /** The user says that they are awake, which also works before they are asked. */
    fun confirmAwake(nowMs: Long): Ring =
        if (phase == Phase.RESTING || phase == Phase.ASKING) end(nowMs, Outcome.DISMISSED) else this

    fun end(nowMs: Long, outcome: Outcome): Ring = copy(endedAtMs = nowMs, outcome = outcome)

    /** Takes the step that is due, if any. */
    fun advance(alarm: Alarm, nowMs: Long): Ring {
        if (nowMs < dueAtMs) return this
        val late = nowMs - dueAtMs > LATEST_MS
        return when {
            // Nobody reacted, or the phone was off.
            phase == Phase.RINGING -> end(nowMs, Outcome.MISSED)
            late -> end(nowMs, if (phase == Phase.RESTING) Outcome.DISMISSED else Outcome.MISSED)
            phase == Phase.RESTING ->
                copy(
                    phase = Phase.ASKING,
                    dueAtMs = nowMs + MINUTES.toMillis(alarm.checkAnswerMinutes.toLong()),
                    checks = checks + 1,
                )
            else -> copy(phase = Phase.RINGING, dueAtMs = nowMs + LONGEST_SOUND_MS)
        }
    }

    companion object {
        const val MOST_CHECKS = 2

        /** An alarm that is later than this stays silent. */
        val LATEST_MS = MINUTES.toMillis(60)

        /** Stops the noise when nobody is there. */
        val LONGEST_SOUND_MS = MINUTES.toMillis(60)
    }
}
