package com.host39.morpheus.clips

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import com.host39.morpheus.recorder.PhonePlayback
import com.host39.morpheus.recorder.SoundReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Play a single private preview only while its report is visible. */
suspend fun playClip(store: ClipStore, clip: Clip): Boolean =
    withContext(Dispatchers.IO) {
        val bytes = store.read(clip) ?: return@withContext false
        val format =
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setSampleRate(SoundReader.RATE_HZ)
                .build()
        val attributes =
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE)
                    }
                }
                .build()
        try {
            val player =
                AudioTrack.Builder()
                    .setAudioFormat(format)
                    .setAudioAttributes(attributes)
                    .setBufferSizeInBytes(bytes.size)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
            try {
                if (player.write(bytes, 0, bytes.size) != bytes.size) return@withContext false
                ensureActive()
                PhonePlayback.start(player)
                player.play()
                delay(1100L)
                true
            } finally {
                player.release()
                PhonePlayback.stop(player)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalStateException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        } finally {
            bytes.fill(0)
        }
    }
