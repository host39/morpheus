package com.host39.morpheus.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.host39.morpheus.alarm.ActiveRing
import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.alarm.AlarmState
import com.host39.morpheus.alarm.Alarms
import com.host39.morpheus.alarm.ChallengeUse
import com.host39.morpheus.alarm.Phase
import com.host39.morpheus.alarm.StoredAlarm
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.delay

/** [change] runs a change to the alarms in the background. */
@Composable
fun AlarmsScreen(
    state: AlarmState,
    menu: @Composable () -> Unit,
    change: ((Alarms) -> Unit) -> Unit,
) {
    // Empty for a new alarm.
    var editedId by rememberSaveable { mutableStateOf<String?>(null) }
    val askNotifications =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            // The bedtime check tells what is missing without them.
        }

    fun save(alarm: Alarm) {
        change { it.save(alarm) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle("Alarms", "Ring On This Phone, Even Offline", action = menu)
        state.rings
            .filter { it.ring.phase == Phase.SILENT || it.ring.phase == Phase.RESTING }
            .forEach { RingPanel(it, change) }
        state.next?.let { NextRingPanel(it) }
        BedtimeCheckPanel(
            state.next,
            onTest = { alarm -> change { it.test(alarm) } },
            onlyProblems = true,
        )
        state.alarms.forEach { stored ->
            AlarmCard(
                stored,
                active = state.isActive(stored.alarm),
                onEnable = { enabled ->
                    change { it.save(stored.alarm.copy(enabled = enabled, skippedDay = null)) }
                },
                onOpen = { editedId = stored.alarm.id },
            )
        }
        PrimaryButton("New Alarm", Modifier.fillMaxWidth()) { editedId = "" }
    }

    val id = editedId ?: return
    val stored = state.alarms.find { it.alarm.id == id }
    AlarmSheet(stored, ::save, change) { editedId = null }
}

@Composable
private fun NextRingPanel(stored: StoredAlarm) {
    val nextAtMs = stored.nextAtMs ?: return
    val next = localTime(nextAtMs)
    val smart = stored.alarm.smartMinutes
    val times = formatRingTime(smart, next)
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(10_000)
            nowMs = System.currentTimeMillis()
        }
    }
    val colors = MaterialTheme.colorScheme
    Panel(urgent = true) {
        Text("Next Ring", color = colors.tertiary)
        Text(
            "${formatWeekday(next.toLocalDate())}, $times · In ${formatWait(nextAtMs - nowMs)}",
            style = MaterialTheme.typography.titleLarge,
        )
        if (smart > 0) {
            Text(
                "Rings early only while sleep tracking runs. The later time always rings.",
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/** A ring that waits: it is snoozed, or will ask whether the user is awake. */
@Composable
private fun RingPanel(active: ActiveRing, change: ((Alarms) -> Unit) -> Unit) {
    val snoozed = active.ring.phase == Phase.SILENT
    val due = formatTime(localTime(active.ring.dueAtMs))
    Panel {
        Text(
            if (snoozed) "Snoozed Until $due" else "Awake Check At $due",
            style = MaterialTheme.typography.titleLarge,
        )
        if (snoozed) {
            SecondaryButton("Ring Now To Dismiss") { change { it.ringNow(active.ring) } }
        } else {
            SecondaryButton("I'm Awake") { change { it.confirmAwake(active.ring) } }
        }
    }
}

@Composable
private fun AlarmCard(
    stored: StoredAlarm,
    active: Boolean,
    onEnable: (Boolean) -> Unit,
    onOpen: () -> Unit,
) {
    val alarm = stored.alarm
    val colors = MaterialTheme.colorScheme
    Panel(
        Modifier.alpha(if (alarm.enabled || active) 1f else 0.6f),
        onClick = if (active) null else onOpen,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AlarmTime(alarm.time, alarm.label)
                Text(describeDays(stored), color = colors.onSurfaceVariant)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    describeRules(stored).forEach { Tag(it) }
                }
            }
            Switch(
                alarm.enabled,
                onEnable,
                Modifier.semantics { contentDescription = "${formatTime(alarm.time)} Alarm" },
                enabled = !active,
            )
        }
    }
}

@Composable
private fun AlarmTime(time: LocalTime, label: String) {
    val (clock, period) = splitTime(time)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(clock, Modifier.alignByBaseline(), style = MaterialTheme.typography.headlineLarge)
        Text(
            listOf(period, label).filter(String::isNotEmpty).joinToString(" · "),
            Modifier.alignByBaseline(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Tag(text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Text(
            text,
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

private fun describeDays(stored: StoredAlarm): String {
    val alarm = stored.alarm
    val skipped = alarm.skippedDay?.takeIf { it >= LocalDate.now() }
    return when {
        alarm.days.isNotEmpty() ->
            formatDays(alarm.days) + skipped?.let { " · Skipping ${formatDate(it)}" }.orEmpty()
        stored.nextAtMs != null ->
            "Once, ${formatShortDay(localTime(stored.nextAtMs).toLocalDate())}"
        else -> "Once"
    }
}

private fun describeRules(stored: StoredAlarm): List<String> {
    val alarm = stored.alarm
    return listOfNotNull(
        "From Another Phone".takeIf { stored.arrived },
        alarm.smartMinutes
            .takeIf { it > 0 }
            ?.let { "Smart From ${splitTime(alarm.time.minusMinutes(it.toLong())).first}" },
        when (alarm.snoozeLimit) {
            0 -> "No Snooze"
            1 -> "1 Snooze"
            else -> "${alarm.snoozeLimit} Snoozes"
        },
        alarm.challenge.label.takeIf { alarm.challengeUse != ChallengeUse.NEVER },
        "Awake Check".takeIf { alarm.checkAfterMinutes > 0 },
    )
}
