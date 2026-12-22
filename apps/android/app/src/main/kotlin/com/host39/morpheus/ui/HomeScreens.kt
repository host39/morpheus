package com.host39.morpheus.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.host39.morpheus.R
import com.host39.morpheus.alarm.StoredAlarm
import com.host39.morpheus.lullaby.Lullaby
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.recording.RecordingState
import com.host39.morpheus.report.NightSummary
import java.time.LocalDate
import kotlinx.coroutines.delay

const val PHONE_PLACE =
    "On the mattress beside your pillow, screen up, uncovered and plugged in. It feels you move " +
        "through the mattress."

@Composable
fun TonightScreen(
    latest: NightSummary?,
    preferences: Preferences,
    nextAlarm: StoredAlarm?,
    onStart: (nap: Boolean) -> Unit,
    onOpen: (NightSummary) -> Unit,
    onPreferences: (Preferences) -> Unit,
    onSettings: () -> Unit,
    /** What belongs to other parts of the app: the suggested night and the lullaby. */
    panels: @Composable () -> Unit,
) {
    var editingGoal by rememberSaveable { mutableStateOf(false) }
    var startingNap by rememberSaveable { mutableStateOf(false) }
    val askNotifications =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            // Tracking works without the notification too.
            onStart(startingNap)
        }

    fun start(nap: Boolean) {
        startingNap = nap
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onStart(nap)
        }
    }

    Column {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ScreenTitle("Tonight", formatDay(LocalDate.now())) {
                IconButton(onSettings) {
                    Icon(painterResource(R.drawable.ic_settings), contentDescription = "Settings")
                }
            }
            BedtimeClock(nextAlarm, preferences.goalMinutes)
            if (latest == null) {
                Panel {
                    Text("Where To Put The Phone", style = MaterialTheme.typography.titleLarge)
                    Text(PHONE_PLACE)
                }
            }
            BedtimeCheckPanel()
            panels()
            Panel(onClick = { editingGoal = true }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Sleep Goal")
                    Text(formatDuration(preferences.goalMinutes * 60))
                }
            }
            if (latest != null) {
                Panel(onClick = { onOpen(latest) }) {
                    Text(
                        if (latest.night.nap) "Last Nap" else "Last Night",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "${formatDuration(latest.analysis.statistics.asleepSeconds.toInt())} Asleep",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Text(formatDay(latest.night.day))
                }
            }
        }
        // Always in reach, since this is what the screen is for.
        Row(
            Modifier.padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PrimaryButton("Start Sleep", Modifier.weight(1f)) { start(nap = false) }
            SecondaryButton("Nap") { start(nap = true) }
        }
    }
    if (editingGoal) GoalSheet(preferences, onPreferences) { editingGoal = false }
}

private val NightText = Color(0xFFD59A5A)
private val NightDetail = Color(0xFFB87A3E)

/** Black with dim amber, so that a look at the phone at night does not wake anyone up. */
@Composable
fun TrackingScreen(
    state: RecordingState,
    lullaby: Lullaby?,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onStopLullaby: () -> Unit,
) {
    var elapsedMs by remember { mutableLongStateOf(state.clock.elapsedMs()) }
    LaunchedEffect(state) {
        while (true) {
            elapsedMs = state.clock.elapsedMs()
            delay(1_000)
        }
    }
    val minutes = elapsedMs / 60_000
    Column(
        Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(if (state.paused) "Paused" else "Recording", Modifier.fillMaxWidth(), NightDetail)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "${minutes / 60}:${"%02d".format(minutes % 60)}",
                color = NightText,
                style = MaterialTheme.typography.displayLarge,
            )
            Text(if (state.nap) "Since The Nap Began" else "Hours Since Bedtime", color = NightText)
            Column(Modifier.padding(top = 40.dp)) {
                SignalRow("Movement", state.hasMotion, state.paused)
                SignalRow("Light", state.hasLight, state.paused)
                if (state.listens) SignalRow("Sound", available = true, state.paused)
            }
            if (lullaby != null) {
                TextButton(onStopLullaby, Modifier.padding(top = 24.dp)) {
                    Text("Stop ${lullaby.label}", color = NightText)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(40.dp)) {
            if (state.paused) NightButton("Resume", onResume) else NightButton("Pause", onPause)
            NightButton("Stop", onStop)
        }
    }
}

@Composable
private fun SignalRow(name: String, available: Boolean, paused: Boolean) {
    val status =
        when {
            !available -> "Not On This Phone"
            paused -> "Paused"
            else -> "Recording"
        }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(name, color = NightDetail)
        Text(status, color = NightDetail)
    }
}

@Composable
private fun NightButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(84.dp)
            .clip(CircleShape)
            .background(Color(0xFF120B05))
            .border(1.dp, NightDetail, CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = NightText)
    }
}
