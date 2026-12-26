package com.host39.morpheus.lullaby

import org.junit.Assert.assertEquals
import org.junit.Test

class LullabyTest {
    @Test
    fun fadesToSilenceByTheDeadline() {
        assertEquals(1f, findFade(nowMs = 500, endMs = 3_000, fadeMs = 2_000), 0f)
        assertEquals(1f, findFade(nowMs = 1_000, endMs = 3_000, fadeMs = 2_000), 0f)
        assertEquals(0.5f, findFade(nowMs = 2_000, endMs = 3_000, fadeMs = 2_000), 0f)
        assertEquals(0f, findFade(nowMs = 3_000, endMs = 3_000, fadeMs = 2_000), 0f)
        assertEquals(0f, findFade(nowMs = 3_500, endMs = 3_000, fadeMs = 2_000), 0f)
    }

    @Test
    fun stopsExactlyAtTheDeadlineWithoutAFade() {
        assertEquals(1f, findFade(nowMs = 2_999, endMs = 3_000, fadeMs = 0), 0f)
        assertEquals(0f, findFade(nowMs = 3_000, endMs = 3_000, fadeMs = 0), 0f)
        assertEquals(0f, findFade(nowMs = 3_001, endMs = 3_000, fadeMs = 0), 0f)
    }
}
