package com.host39.morpheus.night

import com.host39.morpheus.domain.Correction
import com.host39.morpheus.domain.NightSource
import com.host39.morpheus.domain.nightDay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * One night or nap without its sensor readings.
 *
 * @property zone time zone of the bedroom at the start
 * @property endedAtMs milliseconds since the start, or null while the night is still recorded
 */
data class Night(
    val id: String,
    val nap: Boolean,
    val source: NightSource,
    val startedAtMs: Long,
    val zone: ZoneId,
    val endedAtMs: Long?,
    val review: Review = Review(),
) {
    /** The evening a night belongs to, or the day of a nap. */
    val day: LocalDate
        get() = LocalDate.ofEpochDay(nightDay(startedAtMs, offsetMinutes(0), nap))

    /** Local time of a moment counted from the start. */
    fun localTime(atMs: Long): LocalDateTime =
        Instant.ofEpochMilli(startedAtMs + atMs).atZone(zone).toLocalDateTime()

    /** Offset from UTC at a moment counted from the start. It changes when the clocks change. */
    fun offsetMinutes(atMs: Long): Int =
        zone.rules.getOffset(Instant.ofEpochMilli(startedAtMs + atMs)).totalSeconds / 60
}

/** What the user added to a night. */
data class Review(
    val correction: Correction = NO_CORRECTION,
    /** From 1 to 5. */
    val rating: Int? = null,
    val tags: Set<Tag> = emptySet(),
    val note: String = "",
)

val NO_CORRECTION = Correction(null, null, null, null, emptyList())

enum class Tag(val label: String) {
    WORKOUT("Workout"),
    LATE_MEAL("Late Meal"),
    ALCOHOL("Alcohol"),
    CAFFEINE("Caffeine"),
    STRESS("Stress"),
    LATE_SCREEN("Late Screen"),
    TRAVEL("Travel"),
    ILLNESS("Illness"),
}
