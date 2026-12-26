package com.host39.morpheus.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NightClockTest {
    private val clock = NightClock(1_800_000_000_000, startElapsedMs = 5_000, bootCount = 3)

    @Test
    fun staysOnTheMonotonicClockWithoutAReboot() {
        val continued = clock.continueAfterRestart(3, clock.startedAtMs - 90_000, 55_000, 60_000)
        assertSame(clock, continued)
        assertEquals(50_000L, continued.elapsedMs(55_000))
    }

    @Test
    fun preservesTheWallClockGapWhenItAgreesWithTheSavedElapsedTime() {
        val continued = clock.continueAfterRestart(4, clock.startedAtMs + 110_000, 10_000, 60_000)
        assertEquals(4, continued.bootCount)
        assertEquals(110_000L, continued.elapsedMs(10_000))
    }

    @Test
    fun continuesAtTheSavedElapsedTimeWhenTheWallClockWentBack() {
        val continued = clock.continueAfterRestart(4, clock.startedAtMs - 10_000, 10_000, 60_000)
        assertEquals(4, continued.bootCount)
        assertEquals(60_000L, continued.elapsedMs(10_000))
        assertEquals(61_000L, continued.elapsedMs(11_000))
    }
}
