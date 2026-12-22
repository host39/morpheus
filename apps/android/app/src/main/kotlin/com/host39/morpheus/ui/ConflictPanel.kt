package com.host39.morpheus.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.alarm.ChallengeUse
import com.host39.morpheus.alarm.Ring
import com.host39.morpheus.client.Conflict
import com.host39.morpheus.night.Night
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.records.Body
import com.host39.morpheus.sync.toAlarm
import com.host39.morpheus.sync.toNight
import com.host39.morpheus.sync.toPreferences
import com.host39.morpheus.sync.toRing

/** A record that was changed here and on another device. The user keeps one of both. */
@Composable
fun ConflictPanel(conflict: Conflict, onDecide: (keepsHere: Boolean) -> Unit) {
    val (here, there) = compare(conflict)
    val colors = MaterialTheme.colorScheme
    Panel(Modifier.border(1.dp, colors.primary, MaterialTheme.shapes.medium)) {
        Text(
            "${describe(conflict)} Changed In Two Places",
            style = MaterialTheme.typography.titleLarge,
        )
        Text("This Phone: $here", color = colors.onSurfaceVariant)
        Text("Server: $there", color = colors.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton("Keep This Phone's", Modifier.weight(1f)) { onDecide(true) }
            SecondaryButton("Keep Server's", Modifier.weight(1f)) { onDecide(false) }
        }
    }
}

private fun describe(conflict: Conflict): String =
    when (val body = conflict.here ?: conflict.there) {
        is Body.Night -> {
            val night = body.v1.toNight(conflict.id)
            "${formatWeekday(night.day)}, ${formatDate(night.day)} Was"
        }
        is Body.Alarm ->
            "The ${formatTime(body.v1.toAlarm(conflict.id, here = null).time)} Alarm Was"
        is Body.Ring -> "A Past Alarm Was"
        is Body.Settings -> "Your Settings Were"
        is Body.Recording,
        null -> "A Recording Was"
    }

/** What differs, on this phone and on the server. */
private fun compare(conflict: Conflict): Pair<String, String> {
    val here = conflict.here?.let { listFacts(it, conflict.id) }
    val there = conflict.there?.let { listFacts(it, conflict.id) }
    if (here == null || there == null) {
        fun describe(facts: List<String>?) = if (facts == null) "Deleted" else "Kept"
        return describe(here) to describe(there)
    }
    val (mine, theirs) = here.zip(there).filter { (mine, theirs) -> mine != theirs }.unzip()
    return mine.joinToString(" · ") to theirs.joinToString(" · ")
}

/** Always the same facts in the same order for one kind of record. */
private fun listFacts(body: Body, id: String): List<String> =
    when (body) {
        is Body.Night -> listFacts(body.v1.toNight(id))
        is Body.Alarm -> listFacts(body.v1.toAlarm(id, here = null))
        is Body.Settings -> listFacts(body.v1.toPreferences(Preferences()))
        is Body.Ring -> listFacts(body.v1.toRing(id))
        is Body.Recording -> listOf("Other Readings")
    }

private fun listFacts(night: Night): List<String> {
    val review = night.review
    val correction = review.correction
    fun time(name: String, atMs: Long?) =
        "$name ${atMs?.let { formatTime(night.localTime(it)) } ?: "As Estimated"}"
    val edits =
        correction.awakeEdits.joinToString { (interval, awake) ->
            val from = formatTime(night.localTime(interval.startMs))
            val to = formatTime(night.localTime(interval.endMs))
            "$from To $to ${if (awake) "Awake" else "Asleep"}"
        }
    return listOf(
        if (night.nap) "Nap" else "Night",
        time("Start", 0),
        time("End", night.endedAtMs),
        time("Into Bed", correction.intoBedMs),
        time("Fell Asleep", correction.fellAsleepMs),
        time("Woke", correction.wokeUpMs),
        time("Out Of Bed", correction.outOfBedMs),
        edits.ifEmpty { "No Edited Times" },
        review.rating?.let { "Rated $it Of 5" } ?: "Not Rated",
        review.tags.sorted().joinToString { it.label }.ifEmpty { "No Tags" },
        if (review.note.isEmpty()) "No Note" else "Note “${review.note}”",
        "${night.zoneName}, ${night.startOffsetMinutes} Minutes From UTC",
    )
}

private fun listFacts(alarm: Alarm): List<String> =
    listOf(
        formatTime(alarm.time),
        if (alarm.days.isEmpty()) "Once" else formatDays(alarm.days),
        if (alarm.label.isEmpty()) "No Label" else "Label “${alarm.label}”",
        "Smart Wake ${alarm.smartMinutes} Min",
        "Snooze ${alarm.snoozeMinutes} Min",
        "${alarm.snoozeLimit} Snoozes",
        if (alarm.challengeUse == ChallengeUse.NEVER) "No Task"
        else "Task For ${alarm.challengeUse.label}",
        alarm.challenge.label,
        alarm.difficulty.label,
        alarm.barcode?.let { "Code $it" } ?: "No Code",
        "Awake Check After ${alarm.checkAfterMinutes} Min",
        "${alarm.checkAnswerMinutes} Min To Answer",
        "Rises Over ${alarm.riseSeconds} s",
        if (alarm.vibrate) "Vibrates" else "No Vibration",
    )

private fun listFacts(preferences: Preferences): List<String> {
    val lullaby = preferences.lullaby
    return listOf(
        "Goal ${formatDuration(preferences.goalMinutes * 60)}",
        "Graphs ${preferences.graphs.joinToString { it.label }}",
        "Hides ${preferences.hiddenGraphs.sorted().joinToString { it.label }.ifEmpty { "None" }}",
        lullaby.sound.label,
        "Lullaby Volume ${lullaby.volumePercent}%",
        "Lullaby ${lullaby.minutes} Min",
        "Lullaby Fades ${lullaby.fadeMinutes} Min",
        if (lullaby.stopsOnSleep) "Lullaby Stops On Sleep" else "Lullaby Plays To The End",
        if (lullaby.playsTonight) "Lullaby With Tracking" else "Lullaby By Hand",
        if (preferences.suggestsNights) "Suggests Nights" else "Suggests No Nights",
        if (preferences.listens) "Listens For Snoring" else "Does Not Listen",
    )
}

private fun listFacts(ring: Ring): List<String> =
    listOf(
        "Rang ${formatMoment(localTime(ring.startedAtMs))}",
        "${ring.snoozes} Snoozes",
        "${ring.checks} Awake Checks",
        ring.outcome?.name.orEmpty().lowercase().replaceFirstChar(Char::uppercase),
        "Over ${formatMoment(localTime(ring.endedAtMs ?: 0))}",
    )
