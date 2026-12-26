package com.host39.morpheus.recorder

/**
 * An alarm, a lullaby or a preview can start and stop within a single microphone read. Android's
 * snapshot of active players at the end of the read would miss that.
 */
object PhonePlayback {
    private val players = mutableSetOf<Any>()
    private var generation = 0L

    @Synchronized
    fun start(player: Any) {
        players.add(player)
    }

    @Synchronized
    fun stop(player: Any) {
        if (players.remove(player)) generation++
    }

    @Synchronized fun quietPeriod(): Long? = generation.takeIf { players.isEmpty() }
}

/** Drain even the samples that were waiting in the recorder when playback ended. */
internal class PreviewGate(private val bufferedFrames: Int) {
    private var period = PhonePlayback.quietPeriod()
    private var remaining = 0

    fun accepts(frames: Int): Boolean {
        val current = PhonePlayback.quietPeriod()
        if (current != period || current == null) {
            period = current
            remaining = bufferedFrames
            return false
        }
        if (remaining <= 0) return true
        remaining -= frames
        return false
    }
}
