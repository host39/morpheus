package com.host39.morpheus.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.host39.morpheus.domain.Correction
import com.host39.morpheus.domain.NightSource
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.recording.RecordingState
import com.host39.morpheus.report.NightSummary
import java.time.LocalDate
import kotlinx.coroutines.delay

@Composable
fun TonightScreen(
    latest: NightSummary?,
    preferences: Preferences,
    onStart: (nap: Boolean) -> Unit,
    onOpen: (NightSummary) -> Unit,
    onPreferences: (Preferences) -> Unit,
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

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle("Tonight", formatDay(LocalDate.now()))
        Panel {
            Text("Where To Put The Phone", style = MaterialTheme.typography.titleLarge)
            Text(
                "On the mattress beside your pillow, screen up, uncovered and plugged in. It feels " +
                    "you move through the mattress.",
            )
        }
        BatteryCheck()
        Panel(Modifier.clickable(role = Role.Button) { editingGoal = true }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Sleep Goal")
                Text(formatDuration(preferences.goalMinutes * 60))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton("Start Sleep", Modifier.weight(1f)) { start(nap = false) }
            SecondaryButton("Nap") { start(nap = true) }
        }
        if (latest != null) {
            Panel(Modifier.clickable(role = Role.Button) { onOpen(latest) }) {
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
    if (editingGoal) GoalSheet(preferences, onPreferences) { editingGoal = false }
}

/** Some phones stop apps at night unless the user lifts the battery limit. */
@SuppressLint("BatteryLife")
@Composable
private fun BatteryCheck() {
    val context = LocalContext.current
    var limited by remember { mutableStateOf(isBatteryLimited(context)) }
    LifecycleResumeEffect(Unit) {
        limited = isBatteryLimited(context)
        onPauseOrDispose {}
    }
    if (!limited) return
    Panel(
        Modifier.border(1.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.medium)
            .clickable(role = Role.Button) {
                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            },
    ) {
        Text("Bedtime Check · Battery Use Is Limited")
        Text(
            "Your phone may stop tracking at night. Allow Morpheus to run without a battery limit.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun isBatteryLimited(context: Context): Boolean =
    !context
        .getSystemService(PowerManager::class.java)
        .isIgnoringBatteryOptimizations(context.packageName)

private val NightText = Color(0xFFD59A5A)
private val NightDetail = Color(0xFFB87A3E)

/** Black with dim amber, so that a look at the phone at night does not wake anyone up. */
@Composable
fun TrackingScreen(
    state: RecordingState,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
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

@Composable
fun NightsScreen(
    nights: List<NightSummary>?,
    onOpen: (NightSummary) -> Unit,
    onAdd: (startedAtMs: Long, nap: Boolean, correction: Correction) -> Unit,
) {
    var adding by rememberSaveable { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            Column(Modifier.padding(top = 20.dp)) {
                ScreenTitle("Nights", "On This Phone") {
                    TextButton(onClick = { adding = true }) { Text("Add By Hand") }
                }
            }
        }
        if (nights != null && nights.isEmpty()) {
            item {
                Text(
                    "Your nights appear here after you track the first one.",
                    Modifier.padding(vertical = 24.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(nights.orEmpty(), key = { it.night.id }) { summary ->
            NightRow(summary) { onOpen(summary) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
    if (adding) ManualNightSheet(onAdd) { adding = false }
}

@Composable
private fun NightRow(summary: NightSummary, onClick: () -> Unit) {
    val night = summary.night
    val statistics = summary.analysis.statistics
    val start = formatTime(night.localTime(summary.analysis.startMs))
    val end =
        formatTime(
            night.localTime(summary.analysis.startMs + statistics.inBedSeconds.toLong() * 1000),
        )
    val kind =
        listOfNotNull(
                "Nap".takeIf { night.nap },
                "By Hand".takeIf { night.source == NightSource.MANUAL },
            )
            .joinToString("") { " · $it" }
    Row(
        Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(formatDay(night.day))
            Text("$start To $end$kind", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            formatDuration(statistics.asleepSeconds.toInt()),
            style = MaterialTheme.typography.titleLarge,
        )
    }
}
