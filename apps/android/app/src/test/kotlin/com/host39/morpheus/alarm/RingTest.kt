package com.host39.morpheus.alarm

import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val MINUTE_MS = 60_000L

class RingTest {
    private val alarm =
        Alarm(
            id = "alarm",
            time = LocalTime.of(7, 0),
            snoozeMinutes = 5,
            snoozeLimit = 2,
            checkAfterMinutes = 3,
            checkAnswerMinutes = 1,
        )
    private val start = Ring(alarmId = "alarm", scheduledAtMs = 0, startedAtMs = 0)

    @Test
    fun allowsTwoSnoozesAndNotAThird() {
        val first = start.advance(alarm, 0)
        assertEquals(Phase.RINGING, first.phase)

        val snoozed = first.snooze(alarm, minutes(1))
        assertEquals(Phase.SILENT to minutes(6), snoozed.phase to snoozed.dueAtMs)
        assertEquals(snoozed, snoozed.advance(alarm, minutes(6) - 1))
        val second = snoozed.advance(alarm, minutes(6))
        val third = second.snooze(alarm, minutes(7)).advance(alarm, minutes(12))

        assertEquals(Phase.RINGING, third.phase)
        assertEquals(0, third.snoozesLeft(alarm))
        assertEquals(third, third.snooze(alarm, minutes(13)))
        assertEquals(2, start.snoozesLeft(alarm))
    }

    @Test
    fun ringsAgainWithoutSnoozesWhenNobodyIsAwake() {
        var ring = start.advance(alarm, 0)
        for (check in 1..Ring.MOST_CHECKS) {
            val dismissedAtMs = ring.dueAtMs - Ring.LONGEST_SOUND_MS + minutes(1)
            ring = ring.dismiss(alarm, dismissedAtMs)
            assertEquals(Phase.RESTING, ring.phase)
            ring = ring.advance(alarm, ring.dueAtMs)
            assertEquals(Phase.ASKING to check, ring.phase to ring.checks)
            ring = ring.advance(alarm, ring.dueAtMs)
            assertEquals(Phase.RINGING, ring.phase)
            assertEquals(0, ring.snoozesLeft(alarm))
        }
        // No third check.
        assertEquals(Outcome.DISMISSED, ring.dismiss(alarm, ring.dueAtMs).outcome)
    }

    @Test
    fun endsOnceTheUserIsAwake() {
        val resting = start.advance(alarm, 0).dismiss(alarm, 0)
        assertEquals(Outcome.DISMISSED, resting.confirmAwake(minutes(1)).outcome)

        val asking = resting.advance(alarm, minutes(3))
        assertEquals(Outcome.DISMISSED, asking.confirmAwake(minutes(3)).outcome)
        assertNull(start.advance(alarm, 0).confirmAwake(0).outcome)
    }

    @Test
    fun givesUpOnAnAlarmThatNobodyHears() {
        val ringing = start.advance(alarm, 0)
        assertEquals(Outcome.MISSED, ringing.advance(alarm, minutes(60)).outcome)

        // The phone was off for hours.
        val snoozed = ringing.snooze(alarm, 0)
        assertEquals(Outcome.MISSED, snoozed.advance(alarm, minutes(200)).outcome)
        assertEquals(Phase.RINGING, snoozed.advance(alarm, minutes(50)).phase)
        val resting = ringing.dismiss(alarm, 0)
        assertEquals(Outcome.DISMISSED, resting.advance(alarm, minutes(200)).outcome)
    }

    @Test
    fun endsASnoozeOnlyByRinging() {
        val snoozed = start.advance(alarm, 0).snooze(alarm, 0)
        assertEquals(snoozed, snoozed.dismiss(alarm, 1))
        assertEquals(Phase.RINGING, snoozed.ringNow(alarm, 1).phase)
    }

    private fun minutes(count: Int): Long = count * MINUTE_MS
}
