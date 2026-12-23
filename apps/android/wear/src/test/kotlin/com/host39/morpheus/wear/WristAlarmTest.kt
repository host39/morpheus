package com.host39.morpheus.wear

import com.host39.morpheus.link.Moment
import com.host39.morpheus.link.PhoneState
import com.host39.morpheus.link.Upcoming
import com.host39.morpheus.link.WatchRing
import com.host39.morpheus.wear.alarm.WristAlarm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

private const val PHONE_MS = 1_800_000_000_000
/** The clock of the watch is two minutes ahead. */
private const val AHEAD_MS = 120_000L
private const val WATCH_MS = PHONE_MS + AHEAD_MS

private val RING =
    WatchRing(Moment("r", false, 0, 0), "Work", 9, 2, solveToSnooze = false, solveToDismiss = false)

class WristAlarmTest {
    private val planned =
        WristAlarm()
            .follow(
                PhoneState(
                    PHONE_MS,
                    upcoming = Upcoming(PHONE_MS + 60_000, "Work", vibrates = true),
                ),
                WATCH_MS,
            )

    @Test
    fun followsThePhone() {
        assertEquals(WATCH_MS + 60_000, planned.plan?.atMs)
        val ringing =
            planned.follow(
                PhoneState(PHONE_MS, ring = RING.copy(soundsAtMs = PHONE_MS + 60_000)),
                WATCH_MS,
            )
        assertEquals(RING.moment, ringing.moment)
        assertEquals(WATCH_MS + 60_000, ringing.current?.soundsAtMs)
        // While the phone can be reached, only the phone ends it.
        assertEquals(ringing, ringing.stopAlone())
        assertNull(ringing.follow(PhoneState(PHONE_MS), WATCH_MS).current)
    }

    @Test
    fun vibratesWithoutThePhone() {
        val alone = planned.disconnect()
        assertEquals(alone, alone.startAlone(WATCH_MS + 59_000))
        val ringing = alone.startAlone(WATCH_MS + 60_000)
        assertEquals("Work", ringing.current?.label)
        // The phone is not told, because it cannot be asked.
        assertNull(ringing.moment)
        assertNull(ringing.stopAlone().current)
        // The same alarm does not start twice.
        assertNull(ringing.stopAlone().startAlone(WATCH_MS + 61_000).current)
        // The phone still rings when it is back, and the watch does too.
        val back = ringing.stopAlone().follow(PhoneState(PHONE_MS, ring = RING), WATCH_MS)
        assertEquals(RING.moment, back.moment)
    }

    @Test
    fun goesOnWhenThePhoneIsLost() {
        val lost = planned.follow(PhoneState(PHONE_MS, ring = RING), WATCH_MS).disconnect()
        assertNotNull(lost.current)
        assertNull(lost.moment)
        assertNull(lost.stopAlone().current)
    }

    @Test
    fun staysSilentWhenItIsTooLateOrNotWanted() {
        assertNull(planned.disconnect().startAlone(WATCH_MS + 2 * 3_600_000).current)
        val unwanted = Upcoming(PHONE_MS, "Work", vibrates = false)
        val silent = WristAlarm().follow(PhoneState(PHONE_MS, upcoming = unwanted), WATCH_MS)
        assertNull(silent.startAlone(WATCH_MS + 1_000).current)
    }
}
