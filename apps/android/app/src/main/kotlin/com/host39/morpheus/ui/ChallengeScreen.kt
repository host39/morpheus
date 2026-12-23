package com.host39.morpheus.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.host39.morpheus.R
import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.alarm.ChallengeKind
import com.host39.morpheus.alarm.Difficulty
import com.host39.morpheus.alarm.PROBLEM_COUNT
import com.host39.morpheus.alarm.TILE_COUNT
import com.host39.morpheus.alarm.createProblems
import com.host39.morpheus.alarm.createSequence
import kotlin.random.Random
import kotlinx.coroutines.delay

/** The task of [alarm]. Turning the phone keeps it as it is. */
@Composable
fun ChallengeScreen(
    title: String,
    alarm: Alarm,
    /** The alarm sounds meanwhile, which a practice does not do. */
    rings: Boolean,
    onSolved: () -> Unit,
    links: @Composable RowScope.() -> Unit,
) {
    var solvesProblems by rememberSaveable { mutableStateOf(false) }
    val barcode = alarm.barcode
    when (alarm.challenge) {
        ChallengeKind.ARITHMETIC ->
            ArithmeticScreen(title, alarm.difficulty, rings, onSolved, links)
        ChallengeKind.MEMORY -> MemoryScreen(title, alarm.difficulty, onSolved, links)
        ChallengeKind.BARCODE ->
            // A lost code or a broken camera must not keep the alarm ringing.
            if (barcode == null || solvesProblems) {
                ArithmeticScreen(title, alarm.difficulty, rings, onSolved, links)
            } else {
                BarcodeScreen(
                    title,
                    barcode,
                    onSolved,
                    onProblems = { solvesProblems = true },
                    links,
                )
            }
    }
}

/** Problems to solve one after the other. */
@Composable
private fun ArithmeticScreen(
    title: String,
    difficulty: Difficulty,
    rings: Boolean,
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
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (rings) {
                Dot(SkyColors.Dawn)
                Text("Alarm Still Ringing", Modifier.padding(start = 10.dp), SkyColors.Haze)
            }
            Text(
                "Problem ${position + 1} Of $PROBLEM_COUNT",
                Modifier.weight(1f),
                color = SkyColors.Haze,
                textAlign = TextAlign.End,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(PROBLEM_COUNT) {
                val color = if (it <= position) SkyColors.Dawn else SkyColors.Edge
                Box(Modifier.weight(1f).height(4.dp).background(color, CircleShape))
            }
        }
        Text(title, Modifier.padding(top = 24.dp), color = SkyColors.Haze)
        Text(
            problems[position].text,
            color = SkyColors.Cream,
            style = MaterialTheme.typography.displayMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            entry.ifEmpty { "?" },
            Modifier.semantics { contentDescription = "Answer $entry" },
            color = if (entry.isEmpty()) SkyColors.Edge else SkyColors.Cream,
            style = MaterialTheme.typography.headlineLarge,
        )
        Box(Modifier.size(180.dp, 2.dp).background(SkyColors.Dawn))
        Text(
            if (wrong) "Not Quite, Try Again" else "",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = SkyColors.Dawn,
        )
        Box(Modifier.weight(1f))
        for (row in listOf("123", "456", "789")) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { digit -> Key("$digit") { entry = (entry + digit).take(4) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Key("", description = "Delete Digit", icon = R.drawable.ic_backspace) {
                entry = entry.dropLast(1)
            }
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

/** Tiles light up one after the other, and the user taps them in the same order. */
@Composable
private fun MemoryScreen(
    title: String,
    difficulty: Difficulty,
    onSolved: () -> Unit,
    links: @Composable RowScope.() -> Unit,
) {
    val seed = rememberSaveable { Random.nextInt() }
    val sequence = remember(seed, difficulty) { createSequence(difficulty, seed) }
    // Every mistake shows the same order again.
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    var found by rememberSaveable(attempt) { mutableIntStateOf(0) }
    var showing by remember(attempt) { mutableStateOf(true) }
    var lit by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(attempt) {
        found = 0
        delay(PAUSE_MS * 4)
        for (tile in sequence) {
            lit = tile
            delay(LIT_MS)
            lit = null
            delay(PAUSE_MS)
        }
        showing = false
    }

    fun tap(tile: Int) {
        when {
            showing -> Unit
            tile != sequence[found] -> attempt++
            found == sequence.lastIndex -> onSolved()
            else -> found++
        }
    }

    SkyScreen {
        Text(title, Modifier.padding(top = 24.dp), color = SkyColors.Haze)
        Text(
            if (showing) "Watch" else "Repeat",
            color = SkyColors.Cream,
            style = MaterialTheme.typography.displayMedium,
        )
        Text(
            when {
                showing && attempt > 0 -> "Not Quite, Watch Again"
                showing -> "${sequence.size} Tiles"
                else -> "$found Of ${sequence.size}"
            },
            color = SkyColors.Dawn,
        )
        Text(
            lit?.let { "Tile ${it + 1}" }.orEmpty(),
            Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            color = SkyColors.Haze,
        )
        Box(Modifier.weight(1f))
        for (row in (0..<TILE_COUNT).chunked(3)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { tile ->
                    Key("${tile + 1}", description = "Tile ${tile + 1}", filled = tile == lit) {
                        tap(tile)
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            content = links,
        )
    }
}

private const val LIT_MS = 600L
private const val PAUSE_MS = 200L

@Composable
private fun RowScope.Key(
    label: String,
    description: String = label,
    filled: Boolean = false,
    @DrawableRes icon: Int? = null,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.weight(1f)
            .heightIn(min = 60.dp)
            .clip(shape)
            .background(if (filled) SkyColors.Dawn else SkyColors.Cloud)
            .border(1.dp, if (filled) SkyColors.Dawn else SkyColors.Edge, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, tint = SkyColors.Cream)
        }
        Text(
            label,
            color = if (filled) SkyColors.Ink else SkyColors.Cream,
            style = MaterialTheme.typography.titleLarge,
        )
    }
}
