package com.host39.morpheus.alarm

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.UUID

data class Alarm(
    val id: String = UUID.randomUUID().toString(),
    val time: LocalTime,
    /** Empty for an alarm that rings once. */
    val days: Set<DayOfWeek> = emptySet(),
    val label: String = "",
    val enabled: Boolean = true,
    /** The one day on which a repeating alarm stays silent. */
    val skippedDay: LocalDate? = null,
    /** How long before the time light sleep may start the alarm. Zero turns that off. */
    val smartMinutes: Int = 0,
    val snoozeMinutes: Int = 9,
    val snoozeLimit: Int = 2,
    val challengeUse: ChallengeUse = ChallengeUse.NEVER,
    val challenge: ChallengeKind = ChallengeKind.ARITHMETIC,
    /** Text of the code to scan, or null while none is chosen. */
    val barcode: String? = null,
    val difficulty: Difficulty = Difficulty.EASY,
    /** Asks this long after the alarm was dismissed whether the user is awake. Zero is never. */
    val checkAfterMinutes: Int = 0,
    val checkAnswerMinutes: Int = 2,
    /** Address of a sound on the phone, or null for the sound of the app. */
    val sound: String? = null,
    val riseSeconds: Int = 60,
    val vibrate: Boolean = true,
) {
    val solveToSnooze: Boolean
        get() = challengeUse == ChallengeUse.SNOOZE || challengeUse == ChallengeUse.BOTH

    val solveToDismiss: Boolean
        get() = challengeUse == ChallengeUse.DISMISS || challengeUse == ChallengeUse.BOTH

    /**
     * The first moment after [after] at which the alarm rings. A time that the clocks jump over
     * rings right after the jump, and one that happens twice rings the first time.
     */
    fun findNext(after: ZonedDateTime): ZonedDateTime? {
        if (!enabled) return null
        // Long enough for a weekly alarm whose next day is skipped.
        return (0L..14L)
            .asSequence()
            .map { after.toLocalDate().plusDays(it) }
            .filter { days.isEmpty() || it.dayOfWeek in days }
            .filter { it != skippedDay }
            .map { it.atTime(time).atZone(after.zone).withEarlierOffsetAtOverlap() }
            .firstOrNull { it > after }
    }
}

enum class ChallengeUse(val label: String) {
    NEVER("Never"),
    SNOOZE("Snooze"),
    DISMISS("Dismiss"),
    BOTH("Both"),
}

enum class Difficulty(val label: String) {
    EASY("Easy"),
    MEDIUM("Medium"),
    HARD("Hard"),
}
