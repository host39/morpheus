package com.host39.morpheus.wear.alarm

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator

/** Vibrates like an alarm, which also works in the bedtime mode of the watch. */
class Vibration(context: Context) {
    private val vibrator = context.getSystemService(Vibrator::class.java)

    val isPossible: Boolean
        get() = vibrator.hasVibrator()

    fun start() {
        val effect = VibrationEffect.createWaveform(PATTERN, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val usage = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM)
            vibrator.vibrate(effect, usage)
        } else {
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            @Suppress("DEPRECATION") vibrator.vibrate(effect, attributes)
        }
    }

    fun stop() = vibrator.cancel()

    private companion object {
        val PATTERN = longArrayOf(500, 700, 300, 700)
    }
}
