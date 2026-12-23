package com.host39.morpheus.wear

import com.host39.morpheus.link.PhoneState
import com.host39.morpheus.link.Session
import com.host39.morpheus.wear.phone.Step
import com.host39.morpheus.wear.phone.findStep
import com.host39.morpheus.wear.recording.WristRecording
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val NOW_MS = 3_600_000L

class FollowingTest {
    private val recording =
        WristRecording("a", false, startedAtMs = 0, startElapsedMs = 0, bootCount = 1)

    @Test
    fun startsWithThePhone() {
        val session = Session("n", nap = true)
        assertEquals(Step.Start("n", nap = true), find(session))
        assertNull(find(session, follows = false))
        assertNull(find(null))
    }

    @Test
    fun doesNotStartANightAgainThatEndedHere() {
        // The phone has not yet heard that the wearer stopped.
        assertNull(find(Session("n", nap = false), lastNight = "n"))
        val unsettled = recording.copy(endedMs = NOW_MS)
        assertNull(find(Session("n", nap = false), unsettled))
        // A night after that is another one.
        val settled = unsettled.copy(night = "n")
        val next = Session("m", nap = false)
        assertEquals(Step.Start("m", nap = false), find(next, settled, lastNight = "n"))
    }

    @Test
    fun stopsWithThePhone() {
        // The phone has just come into reach and will begin the night.
        assertNull(find(null, recording))
        assertNull(find(Session("n", nap = false), recording))
        val known = recording.copy(night = "n")
        assertNull(find(Session("n", nap = false), known))
        assertEquals(Step.Stop, find(null, known))
        assertEquals(Step.Stop, find(Session("m", nap = false), known))
    }

    @Test
    fun followsTheLatestPause() {
        val known = recording.copy(night = "n")
        val paused = Session("n", nap = false, paused = true, pauseAgeMs = 5_000)
        assertEquals(Step.SetPaused(true), find(paused, known))
        val pausedHere = known.copy(paused = true, pauseChangedMs = NOW_MS - 60_000)
        val resumed = Session("n", nap = false, paused = false, pauseAgeMs = 5_000)
        assertEquals(Step.SetPaused(false), find(resumed, pausedHere))
        assertNull(find(resumed.copy(pauseAgeMs = 90_000), pausedHere))
    }

    private fun find(
        session: Session?,
        vararg recordings: WristRecording,
        lastNight: String? = null,
        follows: Boolean = true,
    ): Step? = findStep(PhoneState(0, session), recordings.toList(), lastNight, follows) { NOW_MS }
}
