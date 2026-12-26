package com.host39.morpheus

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.alarm.AlarmScheduler
import com.host39.morpheus.alarm.AlarmStore
import com.host39.morpheus.alarm.Alarms
import com.host39.morpheus.alarm.Outcome
import com.host39.morpheus.alarm.Phase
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
        assertEquals(daily, stored?.alarm)
        assertEquals(alarms.state.value, open().state.value)
    }

    @Test
    fun leavesOutTheNextDay() {
        alarms.save(daily)
        alarms.skipNext(checkNotNull(alarms.state.value.next))

        assertEquals(sevenMs + DAY_MS, alarms.state.value.next?.nextAtMs)
    }

    @Test
    fun keepsTwoSnoozesUntilTheNextOccurrence() {
        val alarm = daily.copy(snoozeLimit = 2)
        alarms.save(alarm)
        nowMs = sevenMs
        alarms.wake()
        var current = alarms
        for (used in 1..alarm.snoozeLimit) {
            val ringing = checkNotNull(current.state.value.current).ring
            current.snooze(ringing)
            current = open()
            val snoozed = current.state.value.rings.single().ring
            assertEquals(Phase.SILENT, snoozed.phase)
            assertEquals(used, snoozed.snoozes)
            nowMs += alarm.snoozeMinutes * MINUTE_MS
            assertEquals(nowMs, snoozed.dueAtMs)
            current.wake()
        }

        val exhausted = checkNotNull(current.state.value.current).ring
        assertEquals(0, exhausted.snoozesLeft(alarm))
        current.snooze(exhausted)
        assertEquals(exhausted, current.state.value.current?.ring)
        current.dismiss(exhausted)
        assertNull(current.state.value.current)
        assertEquals(Outcome.DISMISSED, current.listRings(sevenMs, nowMs).single().outcome)

        current = open()
        nowMs = sevenMs + DAY_MS
        current.wake()
        val fresh = checkNotNull(current.state.value.current).ring
        assertEquals(nowMs, fresh.scheduledAtMs)
        assertEquals(0, fresh.snoozes)
        assertEquals(2, fresh.snoozesLeft(alarm))
        current.snooze(fresh)
        assertEquals(1, current.state.value.rings.single().ring.snoozes)
    }

    @Test
    fun ignoresActionsFromBeforeTheAlarmSnoozed() {
        alarms.save(daily)
        nowMs = sevenMs
        alarms.wake()
        val firstRing = checkNotNull(alarms.state.value.current).ring
        alarms.snooze(firstRing)
        val snoozed = alarms.state.value.rings.single().ring

        val restored = open()
        nowMs = snoozed.dueAtMs
        restored.wake()
        val currentRing = checkNotNull(restored.state.value.current).ring
        assertEquals(firstRing.id, currentRing.id)
        assertEquals(1, currentRing.snoozes)

        restored.snooze(firstRing)
        assertEquals(currentRing, restored.state.value.current?.ring)
        restored.dismiss(firstRing)
        assertEquals(currentRing, restored.state.value.current?.ring)
        restored.stop(firstRing)
        assertEquals(currentRing, restored.state.value.current?.ring)

        restored.dismiss(currentRing)
        assertNull(restored.state.value.current)
        assertEquals(Outcome.DISMISSED, restored.listRings(sevenMs, nowMs).single().outcome)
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
        alarms.save(daily.copy(id = "once", days = emptySet()))
        nowMs = sevenMs + 90 * MINUTE_MS
        open().wake()

        val state = open().state.value
        assertTrue(state.rings.isEmpty())
        assertFalse(state.alarms.single { it.alarm.id == "once" }.alarm.enabled)
        assertEquals(sevenMs + DAY_MS, state.next?.nextAtMs)
    }

    @Test
    fun keepsAnAlarmFromAnotherPhoneSilent() {
        val arrived = daily.copy(enabled = false)
        assertTrue(alarms.replace(daily.id, { it == null }) { arrived })
        assertTrue(alarms.state.value.alarms.single().arrived)
        assertNull(alarms.state.value.next)

        alarms.save(arrived.copy(enabled = true))
        assertFalse(alarms.state.value.alarms.single().arrived)
        assertEquals(sevenMs, alarms.state.value.next?.nextAtMs)
    }

    @Test
    fun changesNoAlarmThatChangedMeanwhileOrGoesOff() {
        alarms.save(daily)
        val renamed = daily.copy(label = "Gym")
        assertFalse(alarms.replace(daily.id, { it == renamed }) { null })

        nowMs = sevenMs
        alarms.wake()
        assertFalse(alarms.replace(daily.id, { it == daily }) { renamed })
        assertEquals(daily, alarms.state.value.alarms.single().alarm)
    }

    @Test
    fun doesNotRingAgainWhenAnotherPhoneEditsTheLabel() {
        alarms.save(daily)
        nowMs = sevenMs - 20 * MINUTE_MS
        alarms.startEarly(daily.id)
        alarms.stop(alarms.state.value.rings.single().ring)

        assertTrue(alarms.replace(daily.id, { it == daily }) { it?.copy(label = "Gym") })
        assertEquals(sevenMs + DAY_MS, alarms.state.value.next?.nextAtMs)
    }

    private fun open() = Alarms(Phone.app, store, SilentScheduler(), readClock = { nowMs })

    private fun toMs(time: LocalDateTime): Long =
        time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
}

/** For alarms that must not ring for real. */
class SilentScheduler : AlarmScheduler {
    override fun schedule(atMs: Long?, isRinging: Boolean) = Unit
}
