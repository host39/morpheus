package com.host39.morpheus.watch

import com.host39.morpheus.link.Moment
import com.host39.morpheus.link.WatchStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AlarmFallbackTest {
    private val moment = Moment("alarm", asks = false, snoozes = 0, checks = 0)
    private val state = MutableStateFlow(LinkState(connected = true))

    @Test
    fun lateReplyDoesNotExtendTheHeadStart() = runTest {
        val fallback = async { state.awaitPhoneFallback(moment, 60_000, 3_000) }
        runCurrent()
        advanceTimeBy(2_900)
        state.value = LinkState(connected = true, status = WatchStatus(vibratesFor = moment))

        advanceTimeBy(57_099)
        assertFalse(fallback.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(fallback.isCompleted)
    }

    @Test
    fun disconnectBeforeReplyEndsTheWait() = runTest {
        val fallback = async { state.awaitPhoneFallback(moment, 60_000, 3_000) }
        runCurrent()
        advanceTimeBy(1_200)
        assertFalse(fallback.isCompleted)
        state.value = LinkState()

        runCurrent()
        assertTrue(fallback.isCompleted)
        assertEquals(1_200L, currentTime)
    }
}
