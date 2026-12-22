package com.host39.morpheus.sensortest

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

/** How much louder the microphone hears [frequencyHz] while the speaker plays it, in decibels. */
data class ToneResult(val frequencyHz: Int, val gainDb: Double) {
    val heard: Boolean
        get() = gainDb >= HEARD_DB

    private companion object {
        const val HEARD_DB = 15.0
    }
}

/** What the phone claims to support, next to what the test measured. */
data class ToneReport(
    val claimsMicrophone: Boolean,
    val claimsSpeaker: Boolean,
    val tones: List<ToneResult>,
)

/**
 * Plays quiet near-ultrasound tones and listens for them. Sonar needs a phone that can do both.
 *
 * The recording stays in memory and is dropped after each tone.
 */
class ToneTest(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)

    /** Blocks for a few seconds. The caller holds the microphone permission. */
    fun run(): ToneReport {
        val recorder = createRecorder()
        val tones =
            try {
                recorder.startRecording()
                read(recorder)
                FREQUENCIES_HZ.map { frequency -> measure(recorder, frequency) }
            } finally {
                recorder.release()
            }
        return ToneReport(
            claimsMicrophone = claims(AudioManager.PROPERTY_SUPPORT_MIC_NEAR_ULTRASOUND),
            claimsSpeaker = claims(AudioManager.PROPERTY_SUPPORT_SPEAKER_NEAR_ULTRASOUND),
            tones = tones,
        )
    }

    private fun claims(property: String): Boolean = audio.getProperty(property) == "true"

    private fun measure(recorder: AudioRecord, frequencyHz: Int): ToneResult {
        val silence = measurePower(read(recorder), frequencyHz)
        val player = createPlayer(frequencyHz)
        val tone =
            try {
                player.play()
                // The first block still holds the time before the tone reached the microphone.
                read(recorder)
                measurePower(read(recorder), frequencyHz)
            } finally {
                player.release()
            }
        // Lets the tone leave the buffers before the next silence is measured.
        read(recorder)
        return ToneResult(frequencyHz, 10 * log10(tone / silence))
    }

    @SuppressLint("MissingPermission")
    private fun createRecorder(): AudioRecord {
        val unprocessed =
            audio.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val source =
            if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED
            else MediaRecorder.AudioSource.VOICE_RECOGNITION
        val smallest =
            AudioRecord.getMinBufferSize(
                RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
        return AudioRecord(
            source,
            RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            max(smallest, BLOCK * Short.SIZE_BYTES),
        )
    }

    private fun read(recorder: AudioRecord): ShortArray {
        val block = ShortArray(BLOCK)
        val count = recorder.read(block, 0, BLOCK)
        check(count == BLOCK) { "The microphone is in use or not available" }
        return block
    }

    private fun createPlayer(frequencyHz: Int): AudioTrack {
        // A block holds whole periods of every tone, so the loop has no audible click.
        val samples =
            ShortArray(BLOCK) { index ->
                (sin(2 * PI * frequencyHz * index / RATE_HZ) * AMPLITUDE).toInt().toShort()
            }
        val player =
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(RATE_HZ)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(BLOCK * Short.SIZE_BYTES)
                .build()
        player.write(samples, 0, BLOCK)
        player.setLoopPoints(0, BLOCK, -1)
        return player
    }

    /** Power at one frequency (Goertzel), at least one so that silence stays comparable. */
    private fun measurePower(samples: ShortArray, frequencyHz: Int): Double {
        val factor = 2 * cos(2 * PI * frequencyHz / RATE_HZ)
        var previous = 0.0
        var beforePrevious = 0.0
        for (sample in samples) {
            val next = sample + factor * previous - beforePrevious
            beforePrevious = previous
            previous = next
        }
        val power =
            previous * previous + beforePrevious * beforePrevious -
                factor * previous * beforePrevious
        return max(power, 1.0)
    }

    private companion object {
        const val RATE_HZ = 48_000
        /** Half a second. */
        const val BLOCK = RATE_HZ / 2
        /** A quarter of the full scale. */
        const val AMPLITUDE = Short.MAX_VALUE / 4
        val FREQUENCIES_HZ = listOf(18_000, 18_500, 19_000, 19_500, 20_000, 20_500, 21_000)
    }
}
