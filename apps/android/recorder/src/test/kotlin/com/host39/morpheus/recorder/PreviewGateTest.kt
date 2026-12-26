package com.host39.morpheus.recorder

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewGateTest {
    @Test
    fun skipsBriefPlaybackAndTheEntireMicrophoneBacklog() {
        val gate = PreviewGate(8)
        assertTrue(gate.accepts(4))
        PhonePlayback.start(this)
        PhonePlayback.stop(this)
        assertFalse(gate.accepts(4))
        assertFalse(gate.accepts(4))
        assertFalse(gate.accepts(4))
        assertTrue(gate.accepts(4))
    }

    @Test
    fun waitsForEveryPlayerToStop() {
        val gate = PreviewGate(2)
        val alarm = Any()
        PhonePlayback.start(this)
        PhonePlayback.start(alarm)
        PhonePlayback.stop(this)
        try {
            repeat(3) { assertFalse(gate.accepts(2)) }
        } finally {
            PhonePlayback.stop(alarm)
        }
        assertFalse(gate.accepts(2))
        assertFalse(gate.accepts(2))
        assertTrue(gate.accepts(2))
    }
}
