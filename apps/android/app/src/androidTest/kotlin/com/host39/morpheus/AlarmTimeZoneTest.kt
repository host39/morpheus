package com.host39.morpheus

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.alarm.AlarmScheduler
import com.host39.morpheus.alarm.AlarmStore
import com.host39.morpheus.alarm.Alarms
import java.time.Instant
import java.time.LocalTime
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AlarmTimeZoneTest {
    @Test
    fun cancelsTheStaleCallbackAndKeepsTheAlarmAtItsLocalTime() {
        val previousZone = TimeZone.getDefault()
        val store = AlarmStore(Phone.app, name = null)
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            var nowMs = Instant.parse("2026-06-15T10:00:00Z").toEpochMilli()
            val oldDueMs = Instant.parse("2026-06-15T11:00:00Z").toEpochMilli()
            val newDueMs = Instant.parse("2026-06-15T14:00:00Z").toEpochMilli()
            var scheduledAtMs: Long? = null
            val scheduler =
                object : AlarmScheduler {
                    override fun schedule(atMs: Long?, isRinging: Boolean) {
                        assertFalse(isRinging)
                        scheduledAtMs = atMs
                    }
                }
            val alarms = Alarms(Phone.app, store, scheduler, readClock = { nowMs })
            val alarm = Alarm(time = LocalTime.of(7, 0), smartMinutes = 30)
            alarms.save(alarm)
            assertEquals(oldDueMs, scheduledAtMs)

            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            nowMs = oldDueMs - 60_000
            assertNull(alarms.findSmartAlarm())
            alarms.startEarly(alarm.id)
            assertNull(alarms.state.value.current)

            nowMs = oldDueMs
            // A callback already queued for New York can arrive before Android's zone broadcast.
            alarms.wake()
            alarms.wake()

            assertEquals(newDueMs, scheduledAtMs)
            assertEquals(alarm, alarms.state.value.next?.alarm)
            assertNull(alarms.state.value.current)
            assertTrue(alarms.listRings(oldDueMs, newDueMs).isEmpty())
        } finally {
            TimeZone.setDefault(previousZone)
            store.close()
        }
    }
}
