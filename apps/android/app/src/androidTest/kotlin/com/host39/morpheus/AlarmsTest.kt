package com.host39.morpheus

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.alarm.AlarmScheduler
import com.host39.morpheus.alarm.AlarmStore
import com.host39.morpheus.alarm.Alarms
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val MINUTE_MS = 60_000L
private const val DAY_MS = 24 * 60 * MINUTE_MS

/** Stored alarms with a clock that the test moves. Nothing here makes a sound. */
@RunWith(AndroidJUnit4::class)
class AlarmsTest {
    private val sevenMs = toMs(LocalDateTime.of(2026, 6, 15, 7, 0))
    private var nowMs = sevenMs - 8 * 60 * MINUTE_MS
    private val store = AlarmStore(Phone.app, name = null)
    private val alarms = open()
    private val daily =
        Alarm(
            time = LocalDateTime.of(2026, 6, 15, 7, 0).toLocalTime(),
            days = DayOfWeek.entries.toSet(),
            label = "Work",
            smartMinutes = 30,
        )

    @Test
    fun keepsAnAlarmAsItWasSaved() {
        alarms.save(daily)

        val stored = alarms.state.value.next
        assertEquals(sevenMs, stored?.nextAtMs)
        assertEquals(daily, stored?.alarm?.copy(id = 0))
        assertEquals(alarms.state.value, open().state.value)
    }

    @Test
    fun leavesOutTheNextDay() {
        alarms.save(daily)
        alarms.skipNext(checkNotNull(alarms.state.value.next))

        assertEquals(sevenMs + DAY_MS, alarms.state.value.next?.nextAtMs)
    }

    @Test
    fun doesNotRingTwiceAfterAnEarlyRing() {
        alarms.save(daily)
        assertNull(alarms.findSmartAlarm())
        nowMs = sevenMs - 20 * MINUTE_MS
        alarms.startEarly(checkNotNull(alarms.findSmartAlarm()).alarm.id)

        assertNull(alarms.findSmartAlarm())
        assertEquals(sevenMs + DAY_MS, alarms.state.value.next?.nextAtMs)
        val ring = alarms.state.value.rings.single().ring
        assertTrue(ring.early)
        assertEquals(sevenMs, ring.scheduledAtMs)
        assertEquals(listOf(ring), alarms.listRings(nowMs, nowMs))
    }

    @Test
    fun forgetsAnAlarmThatPassedWhileThePhoneWasOff() {
        alarms.save(daily)
        alarms.save(daily.copy(days = emptySet()))
        nowMs = sevenMs + 90 * MINUTE_MS
        open().wake()

        val state = open().state.value
        assertTrue(state.rings.isEmpty())
        assertFalse(state.alarms.last().alarm.enabled)
        assertEquals(sevenMs + DAY_MS, state.next?.nextAtMs)
    }

    private fun open() = Alarms(Phone.app, store, SilentScheduler(), readClock = { nowMs })

    private fun toMs(time: LocalDateTime): Long =
        time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
}

private class SilentScheduler : AlarmScheduler {
    override fun schedule(atMs: Long?, isRinging: Boolean) = Unit
}
