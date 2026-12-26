package com.host39.morpheus.alarm

import android.content.Context
import com.host39.morpheus.link.Answer
import com.host39.morpheus.link.Moment
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ActiveRing(val ring: Ring, val alarm: Alarm)

data class AlarmState(val alarms: List<StoredAlarm>, val rings: List<ActiveRing>) {
    /** The ring that needs the user now. Others wait for their turn. */
    val current: ActiveRing?
        get() =
            rings.firstOrNull { it.ring.phase == Phase.RINGING }
                ?: rings.firstOrNull { it.ring.phase == Phase.ASKING }

    /** The earliest alarm that has not started yet. */
    val next: StoredAlarm?
        get() = alarms.filter { it.nextAtMs != null }.minByOrNull { it.nextAtMs ?: Long.MAX_VALUE }

    fun isActive(alarm: Alarm): Boolean = rings.any { it.alarm.id == alarm.id }
}

/**
 * Every change to alarms and rings. After each one the phone knows when to call [wake] next, so
 * calling it too often or too late does no harm.
 */
class Alarms(
    private val context: Context,
    private val store: AlarmStore,
    private val scheduler: AlarmScheduler,
    private val readClock: () -> Long = System::currentTimeMillis,
) {
    private val current = MutableStateFlow(load())

    val state: StateFlow<AlarmState> = current.asStateFlow()

    /** Starts what is due and plans what comes next. */
    @Synchronized
    fun wake() {
        val nowMs = readClock()
        store.listAlarms().forEach { stored ->
            val dueAtMs = stored.nextInCurrentZone()?.takeIf { it <= nowMs } ?: return@forEach
            if (nowMs - dueAtMs <= Ring.LATEST_MS) start(stored, dueAtMs, nowMs)
            else settle(stored, dueAtMs)
        }
        val alarms = store.listAlarms().associate { it.alarm.id to it.alarm }
        store.listActiveRings().forEach { ring ->
            alarms[ring.alarmId]?.let { store.saveRing(ring.advance(it, nowMs)) }
        }
        plan()
    }

    /** An alarm that has started keeps its rules until it is over. */
    @Synchronized
    fun save(alarm: Alarm) {
        if (state.value.isActive(alarm)) return
        // A new time replaces what an early ring had settled.
        store.saveAlarm(StoredAlarm(alarm, nextAtMs = null, handledUntilMs = 0))
        plan()
    }

    @Synchronized
    fun delete(alarm: Alarm) {
        if (state.value.isActive(alarm)) return
        store.deleteAlarm(alarm.id)
        plan()
    }

    /**
     * Stores what [change] makes of an alarm, or deletes it when that is null. Nothing happens when
     * [isOld] does not hold any more, or while the alarm goes off. An alarm that is new here waits
     * for the user, so that two phones do not both ring.
     */
    @Synchronized
    fun replace(id: String, isOld: (Alarm?) -> Boolean, change: (Alarm?) -> Alarm?): Boolean {
        val current = store.listAlarms().find { it.alarm.id == id }
        if (!isOld(current?.alarm) || store.listActiveRings().any { it.alarmId == id }) return false
        val alarm = change(current?.alarm)
        if (alarm == null) {
            store.deleteAlarm(id)
        } else {
            // An early ring this morning counts for as long as the times stay the same.
            val handledUntilMs =
                current
                    ?.takeIf { it.alarm.time == alarm.time && it.alarm.days == alarm.days }
                    ?.handledUntilMs ?: 0
            val arrived = current?.arrived ?: true
            store.saveAlarm(StoredAlarm(alarm, nextAtMs = null, handledUntilMs, arrived))
        }
        plan()
        return true
    }

    /** The user has seen the alarms from another device and leaves them as they are. */
    @Synchronized
    fun acceptArrived() {
        store
            .listAlarms()
            .filter { it.arrived }
            .forEach {
                store.saveAlarm(it.copy(arrived = false))
            }
        plan()
    }

    /** Stores a ring that is over, or deletes it, unless [isOld] does not hold any more. */
    @Synchronized
    fun replaceRing(id: String, isOld: (Ring?) -> Boolean, new: Ring?): Boolean {
        if (!isOld(store.findRing(id))) return false
        if (new == null) store.deleteRing(id) else store.saveRing(new)
        return true
    }

    /** Forgets when alarms went off, except for one that still does. */
    @Synchronized fun deletePastRings() = store.deletePastRings()

    /** Leaves out the next day of a repeating alarm. */
    @Synchronized
    fun skipNext(stored: StoredAlarm) {
        val nextAtMs = stored.nextAtMs ?: return
        save(stored.alarm.copy(skippedDay = toLocal(nextAtMs).toLocalDate()))
    }

    /** Goes through the whole alarm now. Its next time stays as it is. */
    @Synchronized
    fun test(alarm: Alarm) {
        val nowMs = readClock()
        store.saveRing(Ring(alarmId = alarm.id, scheduledAtMs = nowMs, startedAtMs = nowMs))
        wake()
    }

    /** Rings that started within a time, the oldest first. */
    fun listRings(fromMs: Long, toMs: Long): List<Ring> = store.listRings(fromMs, toMs)

    /** The alarm that may ring now if the user sleeps lightly. */
    fun findSmartAlarm(): StoredAlarm? {
        val nowMs = readClock()
        return state.value.alarms.firstOrNull { stored ->
            val nextAtMs = stored.nextInCurrentZone() ?: return@firstOrNull false
            stored.alarm.smartMinutes > 0 &&
                nowMs in nextAtMs - stored.alarm.smartMinutes * MINUTE_MS..<nextAtMs
        }
    }

    /** Rings before the time of the alarm, which then does not ring again that morning. */
    @Synchronized
    fun startEarly(alarmId: String) {
        val stored = store.listAlarms().find { it.alarm.id == alarmId } ?: return
        start(stored, stored.nextInCurrentZone() ?: return, readClock())
        // The phone lets an app make a sound from the background only when an alarm wakes it.
        plan()
    }

    fun snooze(ring: Ring) = change(ring) { current, alarm -> current.snooze(alarm, readClock()) }

    fun ringNow(ring: Ring) = change(ring) { current, alarm -> current.ringNow(alarm, readClock()) }

    fun dismiss(ring: Ring) = change(ring) { current, alarm -> current.dismiss(alarm, readClock()) }

    fun confirmAwake(ring: Ring) = change(ring) { current, _ -> current.confirmAwake(readClock()) }

    fun stop(ring: Ring) = change(ring) { current, _ -> current.end(readClock(), Outcome.STOPPED) }

    /**
     * Does what the user chose on the watch. Nothing happens when the ring is not at that [moment]
     * any more, or when the alarm asks for a task that only the phone can show.
     */
    @Synchronized
    fun answer(moment: Moment, answer: Answer) {
        val (ring, alarm) = load().current?.takeIf { it.ring.moment == moment } ?: return
        when (answer) {
            Answer.SNOOZE -> if (!alarm.solveToSnooze) snooze(ring)
            Answer.DISMISS -> if (!alarm.solveToDismiss) dismiss(ring)
            Answer.AWAKE -> confirmAwake(ring)
        }
    }

    @Synchronized
    private fun change(ring: Ring, step: (Ring, Alarm) -> Ring) {
        // A phone action belongs to the displayed step, even if the same alarm is ringing again.
        val active = load().rings.find { it.ring == ring } ?: return
        store.saveRing(step(active.ring, active.alarm))
        plan()
    }

    private fun start(stored: StoredAlarm, scheduledAtMs: Long, nowMs: Long) {
        val ring =
            Ring(alarmId = stored.alarm.id, scheduledAtMs = scheduledAtMs, startedAtMs = nowMs)
        store.saveRing(ring)
        settle(stored, scheduledAtMs)
    }

    /** An alarm that rings once is done now. */
    private fun settle(stored: StoredAlarm, scheduledAtMs: Long) {
        val alarm = stored.alarm
        store.saveAlarm(
            StoredAlarm(
                alarm.copy(enabled = alarm.enabled && alarm.days.isNotEmpty()),
                nextAtMs = null,
                handledUntilMs = scheduledAtMs,
            ),
        )
    }

    /** Finds the next times again, because the clock or the time zone may have changed. */
    private fun plan() {
        val nowMs = readClock()
        store.listAlarms().forEach { stored ->
            val after = maxOf(nowMs, stored.handledUntilMs)
            val nextAtMs = stored.alarm.nextAfter(after)
            if (nextAtMs != stored.nextAtMs) store.saveAlarm(stored.copy(nextAtMs = nextAtMs))
        }
        val state = load()
        val times = state.alarms.mapNotNull { it.nextAtMs } + state.rings.map { it.ring.dueAtMs }
        scheduler.schedule(times.minOrNull(), isRinging = state.current != null)
        current.value = state
        if (state.current != null) RingService.start(context)
    }

    private fun load(): AlarmState {
        val alarms = store.listAlarms()
        val byId = alarms.associate { it.alarm.id to it.alarm }
        return AlarmState(
            alarms,
            store.listActiveRings().mapNotNull { ring ->
                byId[ring.alarmId]?.let { ActiveRing(ring, it) }
            },
        )
    }

    /** A callback can arrive from the old schedule before the time-zone broadcast. */
    private fun StoredAlarm.nextInCurrentZone(): Long? = nextAtMs?.takeIf {
        alarm.nextAfter(it - 1) == it
    }

    private fun Alarm.nextAfter(atMs: Long): Long? =
        findNext(toLocal(atMs))?.toInstant()?.toEpochMilli()

    private fun toLocal(atMs: Long) = Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault())

    private companion object {
        const val MINUTE_MS = 60_000L
    }
}
