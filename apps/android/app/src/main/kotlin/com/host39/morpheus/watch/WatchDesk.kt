package com.host39.morpheus.watch

import com.host39.morpheus.alarm.ActiveRing
import com.host39.morpheus.alarm.AlarmState
import com.host39.morpheus.alarm.Alarms
import com.host39.morpheus.alarm.Phase
import com.host39.morpheus.domain.Epoch
import com.host39.morpheus.domain.Movement
import com.host39.morpheus.domain.NightEvent
import com.host39.morpheus.domain.NightEventKind
import com.host39.morpheus.domain.NightSource
import com.host39.morpheus.link.AlarmAction
import com.host39.morpheus.link.Pause
import com.host39.morpheus.link.PhoneState
import com.host39.morpheus.link.Progress
import com.host39.morpheus.link.Readings
import com.host39.morpheus.link.RecordingState
import com.host39.morpheus.link.Session
import com.host39.morpheus.link.Upcoming
import com.host39.morpheus.link.WatchRing
import com.host39.morpheus.night.NightStore
import com.host39.morpheus.night.RunningNight
import com.host39.morpheus.night.WatchRecording
import com.host39.morpheus.night.WatchStore
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.report.EPOCH_MS

/** The night that the phone records. The watch changes it like the buttons of the app do. */
interface NightControl {
    /** Begins a night [elapsedMs] ago and returns its id. */
    fun start(nap: Boolean, elapsedMs: Long): String

    fun elapsedMs(night: RunningNight): Long

    fun setPaused(paused: Boolean)

    /** Ends the night [endedMs] after its start. */
    fun stop(night: RunningNight, endedMs: Long)

    /** Moves the start of the night back. */
    fun extendStart(night: RunningNight, epochs: Int)
}

/**
 * What the phone makes of the messages of the watch, and what it tells the watch. It knows nothing
 * about Bluetooth. Every method blocks, and one caller at a time may use it.
 */
class WatchDesk(
    private val nights: NightStore,
    private val watch: WatchStore,
    private val alarms: Alarms,
    private val control: NightControl,
    private val readClock: () -> Long = System::currentTimeMillis,
) {
    /**
     * @param use what the watch does for alarms
     * @param findSoundTime when the phone sounds for a ring. Null when it does already.
     */
    fun describe(use: WatchAlarm, findSoundTime: (ActiveRing) -> Long?): PhoneState {
        val state = alarms.state.value
        val vibrates = use != WatchAlarm.OFF
        return PhoneState(
            nowMs = readClock(),
            session =
                nights.findRunning()?.let { night ->
                    val pause = findPause(night)
                    Session(night.id, night.nap, pause.paused, pause.ageMs)
                },
            upcoming = findUpcoming(state, vibrates),
            ring = state.current?.takeIf { vibrates }?.let { describe(it, findSoundTime(it)) },
        )
    }

    /** Fits a recording of the watch into the night that it belongs to. */
    fun receive(state: RecordingState): Progress {
        val known = watch.find(state.id)
        val nightOfWatch = state.night
        if (known == null && nightOfWatch != null && !nights.exists(nightOfWatch)) {
            return Progress(state.id, night = null, state.epochs, done = true)
        }
        val recording = known ?: attach(state)
        followWatch(recording, state)
        return finishIfComplete(recording, state)
    }

    /** Null for readings of a recording that the watch never announced. */
    fun receive(readings: Readings): Progress? {
        val recording = watch.find(readings.recording) ?: return null
        val epochs =
            watch.addReadings(
                readings.recording,
                readings.first,
                readings.epochs.map { epoch ->
                    val mean = epoch.mean
                    val peak = epoch.peak
                    Epoch(
                        movement = null,
                        wrist = if (mean != null && peak != null) Movement(mean, peak) else null,
                        heartRate = epoch.heartRate,
                        lux = null,
                        noise = null,
                    )
                },
                readings.events.map { NightEvent(it.atMs, NightEventKind.valueOf(it.kind.name)) },
            )
        return Progress(recording.id, recording.nightId, epochs)
    }

    fun receive(action: AlarmAction) = alarms.answer(action.moment, action.answer)

    /** Finds the night of a recording that is new here, or begins one. */
    private fun attach(state: RecordingState): WatchRecording {
        val running = nights.findRunning()
        val startedAtMs = readClock() - state.elapsedMs
        val endedAtMs = startedAtMs + (state.endedMs ?: state.elapsedMs)
        val recording =
            if (running != null && (state.night == running.id || endedAtMs > running.startedAt())) {
                attachToRunning(state, running)
            } else {
                val night =
                    nights.listNights().find {
                        it.id == state.night ||
                            it.source == NightSource.RECORDED &&
                                overlaps(
                                    it.startedAtMs,
                                    it.startedAtMs + (it.endedAtMs ?: 0),
                                    startedAtMs,
                                    endedAtMs,
                                )
                    }
                val shiftMs = if (night != null) startedAtMs - night.startedAtMs else 0
                val id =
                    night?.id
                        ?: state.endedMs?.let { addNight(state.nap, startedAtMs, it) }
                        ?: control.start(state.nap, state.elapsedMs)
                WatchRecording(state.id, id, shiftMs, epochs = 0)
            }
        return recording.copy(batteryStart = state.batteryStart).also(watch::save)
    }

    /** Adds a night that only the watch recorded, and that is over. */
    private fun addNight(nap: Boolean, startedAtMs: Long, endedMs: Long): String {
        val clock = NightClock(startedAtMs, startElapsedMs = 0, bootCount = 0)
        return nights.startNight(clock, nap).also { nights.finishNight(it, endedMs) }
    }

    /** Both were started before they could reach each other. The earlier start counts. */
    private fun attachToRunning(state: RecordingState, night: RunningNight): WatchRecording {
        val shiftMs = control.elapsedMs(night) - state.elapsedMs
        // Two starts within half an epoch are the same one.
        val missing =
            if (shiftMs >= -EPOCH_MS / 2) 0 else ((-shiftMs + EPOCH_MS - 1) / EPOCH_MS).toInt()
        if (missing > 0) control.extendStart(night, missing)
        return WatchRecording(state.id, night.id, shiftMs + missing * EPOCH_MS, epochs = 0)
    }

    /** Pauses or ends the night if the wearer did so. */
    private fun followWatch(recording: WatchRecording, state: RecordingState) {
        val night = nights.findRunning()?.takeIf { it.id == recording.nightId } ?: return
        val endedMs = state.endedMs
        if (endedMs != null) {
            control.stop(night, (recording.shiftMs + endedMs).coerceAtLeast(0))
        } else if (findPause(night).yieldsTo(Pause(state.paused, state.pauseAgeMs))) {
            control.setPaused(state.paused)
        }
    }

    private fun finishIfComplete(recording: WatchRecording, state: RecordingState): Progress {
        val done = state.endedMs != null && recording.epochs >= state.epochs
        if (done && !recording.complete) {
            watch.save(recording.copy(complete = true, batteryEnd = state.batteryEnd))
        }
        return Progress(recording.id, recording.nightId, recording.epochs, done)
    }

    private fun findPause(night: RunningNight): Pause {
        val changedMs = night.lastPause?.atMs
        return Pause(night.paused, changedMs?.let { control.elapsedMs(night) - it })
    }

    private fun RunningNight.startedAt(): Long = readClock() - control.elapsedMs(this)

    /** The next time that the user has to wake up, which can be the end of a snooze. */
    private fun findUpcoming(state: AlarmState, vibrates: Boolean): Upcoming? {
        val next =
            state.next?.let { stored ->
                stored.nextAtMs?.let {
                    Upcoming(it, stored.alarm.label, stored.alarm.smartMinutes, vibrates)
                }
            }
        val snoozed =
            state.rings
                .filter { it.ring.phase == Phase.SILENT }
                .map { Upcoming(it.ring.dueAtMs, it.alarm.label, vibrates = vibrates) }
        return (snoozed + listOfNotNull(next)).minByOrNull { it.atMs }
    }

    private fun describe(active: ActiveRing, soundsAtMs: Long?): WatchRing {
        val (ring, alarm) = active
        return WatchRing(
            moment = ring.moment,
            label = alarm.label,
            snoozeMinutes = alarm.snoozeMinutes,
            snoozesLeft = ring.snoozesLeft(alarm),
            solveToSnooze = alarm.solveToSnooze,
            solveToDismiss = alarm.solveToDismiss,
            soundsAtMs = soundsAtMs,
        )
    }

    private companion object {
        /** Whether two recordings share at least half of the shorter one. */
        fun overlaps(fromMs: Long, toMs: Long, otherFromMs: Long, otherToMs: Long): Boolean {
            val sharedMs = minOf(toMs, otherToMs) - maxOf(fromMs, otherFromMs)
            return sharedMs > 0 && sharedMs * 2 >= minOf(toMs - fromMs, otherToMs - otherFromMs)
        }
    }
}
