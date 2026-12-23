package com.host39.morpheus.link

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private val MOMENT = Moment("ring", asks = false, snoozes = 1, checks = 0)

private val MESSAGES =
    listOf(
        Hello(PROTOCOL, "Watch", Signals(true, Access.DENIED, true, false)),
        RecordingState("a", null, nap = true, elapsedMs = 5, epochs = 0),
        WatchStatus(80, 56, worn = true, MOMENT),
        Readings(
            "a",
            3,
            listOf(WatchEpoch(0.5f, 1f, 60f), WatchEpoch()),
            listOf(WatchEvent(9, WatchEventKind.WATCH_REMOVED)),
        ),
        AlarmAction(MOMENT, Answer.SNOOZE),
        PhoneState(
            1_800_000_000_000,
            Session("n", nap = false, paused = true, pauseAgeMs = 7),
            Upcoming(1_800_000_100_000, "Work · Früh", 30, vibrates = true),
            WatchRing(MOMENT, "Work", 9, 1, solveToSnooze = false, solveToDismiss = true),
        ),
        Progress("a", "n", 4, done = true),
    )

class ChannelTest {
    @Test
    fun readsWhatWasSent() {
        val sent = ByteArrayOutputStream()
        val sender = Channel(ByteArrayInputStream(ByteArray(0)), sent)
        MESSAGES.forEach(sender::send)

        val receiver = Channel(ByteArrayInputStream(sent.toByteArray()), sent)
        assertEquals(MESSAGES, MESSAGES.map { receiver.receive() })
        assertNull(receiver.receive())
    }

    @Test
    fun refusesWhatIsNotAMessage() {
        fun receive(vararg bytes: Byte) =
            Channel(ByteArrayInputStream(bytes), ByteArrayOutputStream()).receive()
        assertThrows(IOException::class.java) { receive(127, 0, 0, 0) }
        assertThrows(IOException::class.java) { receive(-1, 0, 0, 0) }
        assertThrows(IOException::class.java) { receive(0, 0, 0, 2, '{'.code.toByte()) }
        assertThrows(IOException::class.java) { receive(0, 0, 0, 2, 123, 125) }
        assertThrows(IOException::class.java) { receive(0, 0, 0, 1, -1) }
    }

    @Test
    fun followsTheLatestPause() {
        val untouched = Pause(paused = false, ageMs = null)
        assertTrue(untouched.yieldsTo(Pause(true, 5_000)))
        assertFalse(Pause(true, 5_000).yieldsTo(untouched))
        assertTrue(Pause(true, 5_000).yieldsTo(Pause(false, 100)))
        assertFalse(Pause(false, 100).yieldsTo(Pause(false, 50)))
    }
}
