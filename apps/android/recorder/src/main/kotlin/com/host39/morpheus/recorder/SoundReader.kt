package com.host39.morpheus.recorder

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.concurrent.thread
import kotlin.math.log10

/**
 * Listens to the room and hands over one second after the other. Nothing is written to disk, and
 * every second replaces the one before it.
 *
 * Seconds in which the phone itself plays something, or in which another app holds the microphone,
 * are left out. The caller needs the right to record.
 *
 * @param onSound called on the reader's own thread with the time since the night began, the level
 *   in dB below the loudest possible sound, the reused samples and whether app playback is clear.
 */
class SoundReader(
    context: Context,
    private val clock: NightClock,
    private val onSound: (atMs: Long, level: Float, samples: FloatArray, clear: Boolean) -> Unit,
) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var listener: Thread? = null

    fun start() {
        listener =
            thread(name = "sound") {
                while (!Thread.currentThread().isInterrupted) {
                    try {
                        listen()
                    } catch (_: SecurityException) {
                        // Microphone access was revoked. Motion tracking can continue.
                        return@thread
                    }
                    // The microphone failed or is taken. Another try costs little.
                    try {
                        Thread.sleep(RETRY_MS)
                    } catch (_: InterruptedException) {
                        return@thread
                    }
                }
            }
    }

    /** Stop taking windows immediately, without blocking the motion sensor's flush. */
    fun requestStop() {
        listener?.interrupt()
    }

    /** Waits for any microphone read already in progress. */
    fun stop() {
        requestStop()
        listener?.join()
        listener = null
    }

    private fun listen() {
        val recorder = createRecorder()
        try {
            if (recorder.state != AudioRecord.STATE_INITIALIZED) return
            val gate = PreviewGate(recorder.bufferSizeInFrames)
            recorder.startRecording()
            val block = ShortArray(SAMPLES)
            val samples = FloatArray(SAMPLES)
            while (!Thread.currentThread().isInterrupted) {
                if (recorder.read(block, 0, SAMPLES) != SAMPLES) return
                if (Thread.currentThread().isInterrupted) return
                val clear = gate.accepts(SAMPLES)
                val atMs = clock.elapsedMs() - WINDOW_MS
                if (atMs < 0 || audio.activePlaybackConfigurations.isNotEmpty()) continue
                val level = measureLevel(block, samples) ?: continue
                onSound(atMs, level, samples, clear)
            }
        } finally {
            recorder.release()
        }
    }

    /**
     * Fills [samples] and returns their level. Android delivers only zeros while another app has
     * the microphone, which is no silence but nothing at all.
     */
    private fun measureLevel(block: ShortArray, samples: FloatArray): Float? {
        if (block.all { it == 0.toShort() }) return null
        val offset = block.average().toFloat()
        var power = 0.0
        for (index in block.indices) {
            val sample = (block[index] - offset) / FULL_SCALE
            samples[index] = sample
            power += sample * sample
        }
        return (10 * log10(power / SAMPLES + SMALLEST_POWER)).toFloat()
    }

    @SuppressLint("MissingPermission")
    private fun createRecorder(): AudioRecord {
        val unprocessed =
            audio.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        return AudioRecord(
            if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED
            else MediaRecorder.AudioSource.VOICE_RECOGNITION,
            RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            // Leaves time to judge one second while the next ones arrive.
            4 * SAMPLES * Short.SIZE_BYTES,
        )
    }

    companion object {
        /** What the sound model takes at once. */
        const val SAMPLES = 15_600
        const val RATE_HZ = 16_000
        const val WINDOW_MS = SAMPLES * 1000L / RATE_HZ
        private const val FULL_SCALE = 32_768f
        private const val SMALLEST_POWER = 1e-10
        private const val RETRY_MS = 30_000L
    }
}
