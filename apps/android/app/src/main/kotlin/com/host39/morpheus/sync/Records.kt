package com.host39.morpheus.sync

import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.alarm.Ring
import com.host39.morpheus.lullaby.Lullaby
import com.host39.morpheus.night.Night
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.night.Review
import com.host39.morpheus.records.Alarm as AlarmRecord
import com.host39.morpheus.records.Lullaby as LullabyRecord
import com.host39.morpheus.records.Night as NightRecord
import com.host39.morpheus.records.Ring as RingRecord
import com.host39.morpheus.records.Settings as SettingsRecord
import java.time.LocalTime

// Between what the app works with and what the server stores. Both sides name their choices alike.
// Nothing may get lost on the way there and back, or the phone would send it again and again.

fun Night.toRecord(): NightRecord =
    NightRecord(
        nap = nap,
        source = source,
        startedAtMs = startedAtMs,
        endedAtMs = startedAtMs + requireNotNull(endedAtMs) { "The night still runs" },
        zone = zoneName,
        offsetMinutes = startOffsetMinutes,
        correction = review.correction,
        rating = review.rating?.toUByte(),
        tags = review.tags.sorted().map { translate(it) },
        note = review.note,
    )

fun NightRecord.toNight(id: String): Night =
    Night(
        id = id,
        nap = nap,
        source = source,
        startedAtMs = startedAtMs,
        zoneName = zone,
        startOffsetMinutes = offsetMinutes,
        endedAtMs = endedAtMs - startedAtMs,
        review =
            Review(
                correction = correction,
                rating = rating?.toInt(),
                tags = tags.map { translate<com.host39.morpheus.night.Tag>(it) }.toSet(),
                note = note,
            ),
    )

fun Alarm.toRecord(): AlarmRecord =
    AlarmRecord(
        minuteOfDay = (time.toSecondOfDay() / 60).toUShort(),
        days = days.sorted().map { translate(it) },
        label = label,
        smartMinutes = smartMinutes.toUShort(),
        snoozeMinutes = snoozeMinutes.toUShort(),
        snoozeLimit = snoozeLimit.toUShort(),
        challengeUse = translate(challengeUse),
        challenge = translate(challenge),
        barcode = barcode,
        difficulty = translate(difficulty),
        checkAfterMinutes = checkAfterMinutes.toUShort(),
        checkAnswerMinutes = checkAnswerMinutes.toUShort(),
        riseSeconds = riseSeconds.toUShort(),
        vibrate = vibrate,
    )

/** Keeps what belongs to this phone from [here]. An alarm that is new here is off. */
fun AlarmRecord.toAlarm(id: String, here: Alarm?): Alarm =
    Alarm(
        id = id,
        time = LocalTime.ofSecondOfDay(minuteOfDay.toLong() * 60),
        days = days.map { translate<java.time.DayOfWeek>(it) }.toSet(),
        label = label,
        enabled = here?.enabled ?: false,
        skippedDay = here?.skippedDay,
        smartMinutes = smartMinutes.toInt(),
        snoozeMinutes = snoozeMinutes.toInt(),
        snoozeLimit = snoozeLimit.toInt(),
        challengeUse = translate(challengeUse),
        challenge = translate(challenge),
        barcode = barcode,
        difficulty = translate(difficulty),
        checkAfterMinutes = checkAfterMinutes.toInt(),
        checkAnswerMinutes = checkAnswerMinutes.toInt(),
        sound = here?.sound,
        riseSeconds = riseSeconds.toInt(),
        vibrate = vibrate,
    )

/** Null while the alarm still goes off. */
fun Ring.toRecord(): RingRecord? {
    return RingRecord(
        alarmId = alarmId,
        scheduledAtMs = scheduledAtMs,
        startedAtMs = startedAtMs,
        endedAtMs = endedAtMs ?: return null,
        snoozes = snoozes.toUShort(),
        checks = checks.toUShort(),
        outcome = translate(outcome ?: return null),
    )
}

fun RingRecord.toRing(id: String): Ring =
    Ring(
        id = id,
        alarmId = alarmId,
        scheduledAtMs = scheduledAtMs,
        startedAtMs = startedAtMs,
        snoozes = snoozes.toInt(),
        checks = checks.toInt(),
        endedAtMs = endedAtMs,
        outcome = translate<com.host39.morpheus.alarm.Outcome>(outcome),
    )

fun Preferences.toRecord(): SettingsRecord =
    SettingsRecord(
        goalMinutes = goalMinutes.toUShort(),
        graphs = graphs.map { translate(it) },
        hiddenGraphs = hiddenGraphs.sorted().map { translate(it) },
        lullaby =
            LullabyRecord(
                sound = translate(lullaby.sound),
                volumePercent = lullaby.volumePercent.toUByte(),
                minutes = lullaby.minutes.toUShort(),
                fadeMinutes = lullaby.fadeMinutes.toUShort(),
                stopsOnSleep = lullaby.stopsOnSleep,
                playsTonight = lullaby.playsTonight,
            ),
        suggestsNights = suggestsNights,
        listens = listens,
    )

/** Keeps what belongs to this phone from [here]. */
fun SettingsRecord.toPreferences(here: Preferences): Preferences =
    Preferences(
        goalMinutes = goalMinutes.toInt(),
        graphs = graphs.map { translate(it) },
        hiddenGraphs = hiddenGraphs.map { translate<com.host39.morpheus.night.Graph>(it) }.toSet(),
        lullaby =
            Lullaby(
                sound = translate(lullaby.sound),
                file = here.lullaby.file,
                volumePercent = lullaby.volumePercent.toInt(),
                minutes = lullaby.minutes.toInt(),
                fadeMinutes = lullaby.fadeMinutes.toInt(),
                stopsOnSleep = lullaby.stopsOnSleep,
                playsTonight = lullaby.playsTonight,
            ),
        suggestsNights = suggestsNights,
        listens = listens,
        dismissedNightMs = here.dismissedNightMs,
    )

private inline fun <reified Choice : Enum<Choice>> translate(choice: Enum<*>): Choice =
    enumValueOf<Choice>(choice.name)
