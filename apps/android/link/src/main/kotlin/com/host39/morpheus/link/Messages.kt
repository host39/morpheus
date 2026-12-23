package com.host39.morpheus.link

import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Both sides close the link when the other one speaks another version. */
const val PROTOCOL = 1

/** The Bluetooth service that the phone offers and the watch looks for. */
val SERVICE: UUID = UUID.fromString("6d6f7270-6865-7573-8000-77617463686c")

/**
 * What the phone and the watch tell each other. Except for [Readings] and [AlarmAction], a message
 * says how things are and not what changed, so a lost or repeated one does no harm.
 *
 * The clocks of the two can differ. Times are therefore given as time that has passed, or beside
 * the clock of the sender.
 */
@Serializable sealed interface Message

/** The first message of the watch. */
@Serializable
@SerialName("hello")
data class Hello(val protocol: Int, val model: String, val signals: Signals) : Message

/** What the sensors of a watch can tell. */
@Serializable
data class Signals(
    val motion: Boolean,
    val heartRate: Access,
    /** The watch could report the time between two beats. Morpheus does not record it yet. */
    val beatIntervals: Boolean,
    /** The watch has a sensor for oxygen in the blood. Morpheus does not record it yet. */
    val bloodOxygen: Boolean,
)

@Serializable
enum class Access {
    AVAILABLE,
    /** The wearer has not allowed it. */
    DENIED,
    MISSING,
}

/** One recording that the watch still holds. */
@Serializable
@SerialName("recording")
data class RecordingState(
    val id: String,
    /** Night of the phone that this recording belongs to, once the watch knows it. */
    val night: String?,
    val nap: Boolean,
    /** Time since the recording began. */
    val elapsedMs: Long,
    val paused: Boolean = false,
    /** Time since it was paused or resumed. Null when it never was. */
    val pauseAgeMs: Long? = null,
    /** Time from its beginning to its end, or null while it goes on. */
    val endedMs: Long? = null,
    /** How many epochs the watch has stored. */
    val epochs: Int,
    val batteryStart: Int? = null,
    val batteryEnd: Int? = null,
) : Message

/** How the watch is doing now. */
@Serializable
@SerialName("status")
data class WatchStatus(
    val battery: Int? = null,
    val heartRate: Int? = null,
    /** Null when the watch cannot tell. */
    val worn: Boolean? = null,
    /** The ring for which the watch vibrates now. */
    val vibratesFor: Moment? = null,
) : Message

/** Epochs of a recording, beginning with number [first]. */
@Serializable
@SerialName("readings")
data class Readings(
    val recording: String,
    val first: Int,
    val epochs: List<WatchEpoch>,
    val events: List<WatchEvent>,
) : Message

/** Missing values are unknown. */
@Serializable
data class WatchEpoch(
    val mean: Float? = null,
    val peak: Float? = null,
    val heartRate: Float? = null,
)

@Serializable data class WatchEvent(val atMs: Long, val kind: WatchEventKind)

@Serializable
enum class WatchEventKind {
    PAUSED,
    RESUMED,
    WATCH_REMOVED,
    WATCH_WORN,
}

/** The wearer pressed a button of an alarm. */
@Serializable
@SerialName("alarm")
data class AlarmAction(val moment: Moment, val answer: Answer) : Message

@Serializable
enum class Answer {
    SNOOZE,
    DISMISS,
    AWAKE,
}

/**
 * One time that an alarm calls for the user. It is another one after each snooze and each check, so
 * an answer that arrives late or twice cannot end a later one.
 */
@Serializable
data class Moment(val ring: String, val asks: Boolean, val snoozes: Int, val checks: Int)

/** Everything the watch has to know. The phone sends it after every change. */
@Serializable
@SerialName("phone")
data class PhoneState(
    /** Clock of the phone. */
    val nowMs: Long,
    val session: Session? = null,
    val upcoming: Upcoming? = null,
    val ring: WatchRing? = null,
) : Message

/** The night that the phone records. */
@Serializable
data class Session(
    val night: String,
    val nap: Boolean,
    val paused: Boolean = false,
    /** Time since it was paused or resumed. Null when it never was. */
    val pauseAgeMs: Long? = null,
)

/** When an alarm calls next, by the clock of the phone. */
@Serializable
data class Upcoming(
    val atMs: Long,
    val label: String,
    /** How long before that time light sleep may start the alarm. */
    val smartMinutes: Int = 0,
    /** The watch vibrates by itself when it cannot reach the phone then. */
    val vibrates: Boolean,
)

/** An alarm that calls now. */
@Serializable
data class WatchRing(
    val moment: Moment,
    val label: String,
    val snoozeMinutes: Int,
    val snoozesLeft: Int,
    /** The phone asks for a task first, which the watch cannot show. */
    val solveToSnooze: Boolean,
    val solveToDismiss: Boolean,
    /** When the phone begins to sound, by its clock. Null when it sounds already. */
    val soundsAtMs: Long? = null,
)

/** What the phone has of a recording. */
@Serializable
@SerialName("progress")
data class Progress(
    val recording: String,
    /** Null when the phone does not want the recording, because its night was deleted. */
    val night: String?,
    val epochs: Int,
    /** The watch may delete the recording. */
    val done: Boolean = false,
) : Message
