package com.host39.morpheus.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.host39.morpheus.alarm.ActiveRing
import com.host39.morpheus.alarm.ChallengeUse
import com.host39.morpheus.alarm.Phase
import com.host39.morpheus.alarm.Ring
import kotlinx.coroutines.delay

private const val STOP_SECONDS = 10

private enum class Goal(val title: String) {
    SNOOZE("Solve To Snooze"),
    DISMISS("Solve To Dismiss"),
}

/** The alarm that rings, its challenge, and the question whether the user is awake. */
@Composable
fun RingScreen(
    active: ActiveRing,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit,
    onAwake: () -> Unit,
    onStop: () -> Unit,
) {
    val (ring, alarm) = active
    // Starts again when the alarm rings again.
    var goal by
        rememberSaveable(ring.id, ring.phase, ring.snoozes, ring.checks) {
            mutableStateOf<Goal?>(null)
        }
    // Leaves the challenge, never the alarm.
    BackHandler { goal = null }
    when (goal) {
        null ->
            if (ring.phase == Phase.ASKING) {
                AwakeCheckScreen(active, onAwake, onStop)
            } else {
                val use = alarm.challengeUse
                RingingScreen(
                    active,
                    solveToSnooze = use == ChallengeUse.SNOOZE || use == ChallengeUse.BOTH,
                    solveToDismiss = use == ChallengeUse.DISMISS || use == ChallengeUse.BOTH,
                    onGoal = { goal = it },
                    onSnooze = onSnooze,
                    onDismiss = onDismiss,
                    onStop = onStop,
                )
            }
        else ->
            ChallengeScreen(
                goal?.title.orEmpty(),
                alarm,
                rings = true,
                onSolved = { if (goal == Goal.SNOOZE) onSnooze() else onDismiss() },
            ) {
                NightLink("Back") { goal = null }
                EmergencyStop(onStop)
            }
    }
}

@Composable
private fun RingingScreen(
    active: ActiveRing,
    solveToSnooze: Boolean,
    solveToDismiss: Boolean,
    onGoal: (Goal) -> Unit,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit,
    onStop: () -> Unit,
) {
    val (ring, alarm) = active
    val left = ring.snoozesLeft(alarm)
    SkyScreen {
        Clock { Sunrise(Modifier.padding(top = 40.dp)) }
        val reason =
            when {
                ring.checks > 0 -> "No Answer To The Awake Check"
                ring.early -> "Woken In Your Smart Window"
                else -> null
            }
        Text(
            listOfNotNull(alarm.label.ifEmpty { "Alarm" }, reason).joinToString(" · "),
            color = SkyColors.Haze,
        )
        if (alarm.snoozeLimit > 0) {
            SnoozePips(used = alarm.snoozeLimit - left, alarm.snoozeLimit)
            Text(
                when (left) {
                    0 -> "No Snoozes Left"
                    1 -> "1 Snooze Left"
                    else -> "$left Snoozes Left"
                },
                color = SkyColors.Haze,
            )
        }
        Box(Modifier.weight(1f))
        if (left > 0) {
            val length = "Snooze ${alarm.snoozeMinutes} Min"
            SkyButton(if (solveToSnooze) "Solve To $length" else length, filled = false) {
                if (solveToSnooze) onGoal(Goal.SNOOZE) else onSnooze()
            }
        }
        SkyButton(if (solveToDismiss) "Solve To Dismiss" else "Dismiss", filled = true) {
            if (solveToDismiss) onGoal(Goal.DISMISS) else onDismiss()
        }
        if (solveToDismiss) EmergencyStop(onStop)
    }
}

@Composable
private fun AwakeCheckScreen(active: ActiveRing, onAwake: () -> Unit, onStop: () -> Unit) {
    val (ring, alarm) = active
    val nowMs = rememberNow()
    val leftMs = (ring.dueAtMs - nowMs).coerceAtLeast(0)
    SkyScreen {
        Clock()
        Column(
            Modifier.fillMaxWidth()
                .background(SkyColors.Cloud, RoundedCornerShape(24.dp))
                .border(1.dp, SkyColors.Edge, RoundedCornerShape(24.dp))
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    { leftMs / (alarm.checkAnswerMinutes * 60_000f) },
                    Modifier.size(112.dp),
                    color = SkyColors.Dawn,
                    trackColor = SkyColors.Edge,
                )
                val seconds = leftMs / 1000
                Text(
                    "${seconds / 60}:${"%02d".format(seconds % 60)}",
                    color = SkyColors.Cream,
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
            Text(
                "Are You Awake?",
                color = SkyColors.Cream,
                style = MaterialTheme.typography.headlineLarge,
            )
            val name = if (alarm.label.isEmpty()) "the alarm" else "the ${alarm.label} alarm"
            Text(
                "If you don't answer, $name rings again with no snoozes. " +
                    "This is check ${ring.checks} of ${Ring.MOST_CHECKS}.",
                color = SkyColors.Haze,
                textAlign = TextAlign.Center,
            )
            SkyButton("I'm Awake", filled = true, onClick = onAwake)
        }
        Box(Modifier.weight(1f))
        EmergencyStop(onStop)
    }
}

/** Works without the challenge, but takes long enough that nobody uses it half asleep. */
@Composable
private fun EmergencyStop(onStop: () -> Unit) {
    var secondsLeft by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(secondsLeft) {
        val seconds = secondsLeft ?: return@LaunchedEffect
        delay(1_000)
        if (seconds <= 1) onStop() else secondsLeft = seconds - 1
    }
    NightLink(secondsLeft?.let { "Stops In $it s · Cancel" } ?: "Emergency Stop") {
        secondsLeft = if (secondsLeft == null) STOP_SECONDS else null
    }
}

/** One for each snooze that the alarm allows. */
@Composable
private fun SnoozePips(used: Int, allowed: Int) {
    Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(allowed) {
            val color = if (it < used) SkyColors.Dawn else SkyColors.Edge
            Box(Modifier.size(28.dp, 7.dp).background(color, CircleShape))
        }
    }
}

@Composable
private fun Clock(picture: @Composable () -> Unit = {}) {
    val now = localTime(rememberNow())
    Text(formatDay(now.toLocalDate()), color = SkyColors.Haze)
    picture()
    Text(
        splitTime(now.toLocalTime()).first,
        Modifier.padding(top = 16.dp),
        color = SkyColors.Cream,
        style = MaterialTheme.typography.displayLarge,
    )
}

/** The time in milliseconds, which follows the clock. */
@Composable
private fun rememberNow(): Long {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(250)
            nowMs = System.currentTimeMillis()
        }
    }
    return nowMs
}
