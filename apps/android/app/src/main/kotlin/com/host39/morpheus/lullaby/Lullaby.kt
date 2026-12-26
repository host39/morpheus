package com.host39.morpheus.lullaby

import androidx.annotation.RawRes
import com.host39.morpheus.R

/** Sounds of the app, all made by `scripts/make-sounds.py`. */
enum class Sound(val label: String, @param:RawRes val resource: Int) {
    RAIN_ON_LEAVES("Rain On Leaves", R.raw.rain_on_leaves),
    NIGHT_SEA("Night Sea", R.raw.night_sea),
    CRICKETS("Crickets", R.raw.crickets),
    DISTANT_THUNDER("Distant Thunder", R.raw.distant_thunder),
    BROWN_NOISE("Brown Noise", R.raw.brown_noise),
}

/** What plays at bedtime and for how long. */
data class Lullaby(
    val sound: Sound = Sound.RAIN_ON_LEAVES,
    /** Address of a file on the phone, which plays instead of [sound]. */
    val file: String? = null,
    val volumePercent: Int = 40,
    val minutes: Int = 30,
    val fadeMinutes: Int = 3,
    /** Fades out early once tracking finds that the user sleeps. */
    val stopsOnSleep: Boolean = false,
    /** Starts together with tracking. */
    val playsTonight: Boolean = false,
) {
    val label: String
        get() = if (file == null) sound.label else "From This Phone"
}

/** @property endMs when it is silent, in milliseconds since the phone started */
data class Playback(val lullaby: Lullaby, val endMs: Long)

/** From 1 to 0 while a sound fades out until [endMs]. */
fun findFade(nowMs: Long, endMs: Long, fadeMs: Long): Float =
    when {
        nowMs >= endMs -> 0f
        fadeMs <= 0L -> 1f
        else -> ((endMs - nowMs).toFloat() / fadeMs).coerceAtMost(1f)
    }
