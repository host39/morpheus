package com.host39.morpheus.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.host39.morpheus.alarm.ActiveRing
import com.host39.morpheus.alarm.ChallengeUse
import com.host39.morpheus.alarm.Difficulty
import com.host39.morpheus.alarm.PROBLEM_COUNT
import com.host39.morpheus.alarm.Phase
import com.host39.morpheus.alarm.Ring
import com.host39.morpheus.alarm.createProblems
import kotlin.random.Random
import kotlinx.coroutines.delay

// The same in both themes: a dawn sky that does not blind anyone.
private val Sky = Color(0xFF1B2145)
private val Cloud = Color(0xFF252C56)
private val Edge = Color(0xFF4A548C)
private val Cream = Color(0xFFF7ECD8)
private val Haze = Color(0xFFC3C6DC)
private val Dawn = Color(0xFFF29E8E)
private val Ink = Color(0xFF0F1220)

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
                AwakeCheckScreen(active, onAwake)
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
                alarm.difficulty,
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
        Clock()
        val reason =
            when {
                ring.checks > 0 -> "No Answer To The Awake Check"
                ring.early -> "Woken In Your Smart Window"
                else -> null
            }
        Text(
            listOfNotNull(alarm.label.ifEmpty { "Alarm" }, reason).joinToString(" · "),
            color = Haze,
        )
        if (alarm.snoozeLimit > 0) {
            Text(
                when (left) {
                    0 -> "No Snoozes Left"
                    1 -> "1 Snooze Left"
                    else -> "$left Snoozes Left"
                },
                color = Haze,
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
private fun AwakeCheckScreen(active: ActiveRing, onAwake: () -> Unit) {
    val (ring, alarm) = active
    val nowMs = rememberNow()
    val leftMs = (ring.dueAtMs - nowMs).coerceAtLeast(0)
    SkyScreen {
        Clock()
        Column(
            Modifier.fillMaxWidth()
                .background(Cloud, RoundedCornerShape(24.dp))
                .border(1.dp, Edge, RoundedCornerShape(24.dp))
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    { leftMs / (alarm.checkAnswerMinutes * 60_000f) },
                    Modifier.size(112.dp),
                    color = Dawn,
                    trackColor = Edge,
                )
                val seconds = leftMs / 1000
                Text(
                    "${seconds / 60}:${"%02d".format(seconds % 60)}",
                    color = Cream,
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
            Text(
                "Are You Awake?",
                color = Cream,
                style = MaterialTheme.typography.headlineLarge,
            )
            val name = if (alarm.label.isEmpty()) "the alarm" else "the ${alarm.label} alarm"
            Text(
                "If you don't answer, $name rings again with no snoozes. " +
                    "This is check ${ring.checks} of ${Ring.MOST_CHECKS}.",
                color = Haze,
                textAlign = TextAlign.Center,
            )
            SkyButton("I'm Awake", filled = true, onClick = onAwake)
        }
    }
}

/** Problems to solve one after the other. Leaving and turning the phone keep the same ones. */
@Composable
fun ChallengeScreen(
    title: String,
    difficulty: Difficulty,
    onSolved: () -> Unit,
    links: @Composable RowScope.() -> Unit,
) {
    val seed = rememberSaveable { Random.nextInt() }
    val problems = remember(seed, difficulty) { createProblems(difficulty, seed) }
    var position by rememberSaveable { mutableIntStateOf(0) }
    var entry by rememberSaveable { mutableStateOf("") }
    var wrong by rememberSaveable { mutableStateOf(false) }

    fun check() {
        wrong = entry.toIntOrNull() != problems[position].answer
        entry = ""
        if (wrong) return
        if (position == PROBLEM_COUNT - 1) onSolved() else position++
    }

    SkyScreen {
        Text("Problem ${position + 1} Of $PROBLEM_COUNT", color = Haze)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(PROBLEM_COUNT) {
                val color = if (it <= position) Dawn else Edge
                Box(Modifier.weight(1f).height(4.dp).background(color, CircleShape))
            }
        }
        Text(title, Modifier.padding(top = 24.dp), color = Haze)
        Text(
            problems[position].text,
            color = Cream,
            style = MaterialTheme.typography.displayMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            entry.ifEmpty { "?" },
            Modifier.semantics { contentDescription = "Answer $entry" },
            color = if (entry.isEmpty()) Edge else Cream,
            style = MaterialTheme.typography.headlineLarge,
        )
        Text(
            if (wrong) "Not Quite, Try Again" else "",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = Dawn,
        )
        Box(Modifier.weight(1f))
        for (row in listOf("123", "456", "789")) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { digit -> Key("$digit") { entry = (entry + digit).take(4) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key("⌫", description = "Delete Digit") { entry = entry.dropLast(1) }
            Key("0") { entry = (entry + "0").take(4) }
            Key("Check", filled = true, onClick = ::check)
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            content = links,
        )
    }
}

@Composable
private fun RowScope.Key(
    label: String,
    description: String = label,
    filled: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.weight(1f)
            .heightIn(min = 60.dp)
            .clip(shape)
            .background(if (filled) Dawn else Cloud)
            .border(1.dp, if (filled) Dawn else Edge, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (filled) Ink else Cream,
            style = MaterialTheme.typography.titleLarge,
        )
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

@Composable
fun NightLink(label: String, onClick: () -> Unit) {
    TextButton(onClick) { Text(label, color = Haze, textDecoration = TextDecoration.Underline) }
}

@Composable
private fun SkyButton(label: String, filled: Boolean, onClick: () -> Unit) {
    Button(
        onClick,
        Modifier.fillMaxWidth()
            .heightIn(min = 60.dp)
            .border(1.dp, if (filled) Dawn else Edge, MaterialTheme.shapes.large),
        shape = MaterialTheme.shapes.large,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = if (filled) Dawn else Color.Transparent,
                contentColor = if (filled) Ink else Cream,
            ),
    ) {
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SkyScreen(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Sky).safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
private fun Clock() {
    val now = localTime(rememberNow())
    Text(formatDay(now.toLocalDate()), color = Haze)
    Text(
        splitTime(now.toLocalTime()).first,
        Modifier.padding(top = 40.dp),
        color = Cream,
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
