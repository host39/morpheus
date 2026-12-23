package com.host39.morpheus.ui

import android.Manifest
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.host39.morpheus.R
import com.host39.morpheus.alarm.StoredAlarm
import com.host39.morpheus.lullaby.Playback
import com.host39.morpheus.night.Preferences
import com.host39.morpheus.night.TonightPart
import com.host39.morpheus.recording.RecordingState
import com.host39.morpheus.report.NightSummary
import com.host39.morpheus.watch.LinkState
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay

@Composable
fun TonightScreen(
    latest: NightSummary?,
    preferences: Preferences,
    nextAlarm: StoredAlarm?,
    onStart: (nap: Boolean) -> Unit,
    onOpen: (NightSummary) -> Unit,
    menu: @Composable () -> Unit,
    /** What belongs to other parts of the app, such as the bedtime check and the lullaby. */
    panels: @Composable () -> Unit,
) {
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
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ScreenTitle("Tonight", formatDay(LocalDate.now()), action = menu)
            BedtimeClock(nextAlarm, preferences.goalMinutes)
            if (latest == null) {
                Panel {
                    Text("Where To Put The Phone", style = MaterialTheme.typography.titleLarge)
                    Text(PHONE_PLACE)
                }
            }
            panels()
            if (latest != null && TonightPart.LAST_NIGHT !in preferences.hiddenTonight) {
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
}

/** @property button fills the round buttons */
private data class NightColors(val text: Color, val detail: Color, val button: Color)

/** Amber keeps the eyes used to the dark. */
private val Amber = NightColors(Color(0xFFD59A5A), Color(0xFFB87A3E), Color(0xFF120B05))
private val Gray = NightColors(Color(0xFFC3C6DC), Color(0xFF8E93B0), Color(0xFF0F1220))

/** Dim on black, so that a look at the phone at night does not wake anyone up. */
@Composable
fun TrackingScreen(
    state: RecordingState,
    nextAlarm: StoredAlarm?,
    playback: Playback?,
    /** Null when the user has no watch. */
    watch: LinkState?,
    amber: Boolean,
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
    val colors = if (amber) Amber else Gray
    var showsPlace by rememberSaveable { mutableStateOf(false) }
    val minutes = elapsedMs / 60_000
    Column(
        Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(if (state.paused) Color.Transparent else colors.text)
            Text(
                if (state.paused) "Paused" else "Recording",
                Modifier.weight(1f).padding(start = 10.dp),
                color = colors.detail,
            )
            // An alarm later in the week is not the one of this night.
            val untilMs = state.clock.startedAtMs + TimeUnit.DAYS.toMillis(1)
            nextAlarm
                ?.nextAtMs
                ?.takeIf { it < untilMs }
                ?.let {
                    val time = formatRingTime(nextAlarm.alarm.smartMinutes, localTime(it))
                    Text("Alarm $time", color = colors.detail)
                }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "${minutes / 60}:${"%02d".format(minutes % 60)}",
                Modifier.padding(top = 96.dp),
                color = colors.text,
                style = MaterialTheme.typography.displayLarge,
            )
            val start = formatTime(localTime(state.clock.startedAtMs))
            Text(
                if (state.nap) "Since The Nap Began At $start" else "Hours Since Bedtime At $start",
                color = colors.detail,
            )
            Column(
                Modifier.padding(top = 48.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val line = colors.detail.copy(alpha = 0.4f)
                HorizontalDivider(color = line)
                SignalRow("Movement", state.hasMotion, state.paused, colors.detail)
                SignalRow("Light", state.hasLight, state.paused, colors.detail)
                if (state.listens) {
                    SignalRow("Sound", available = true, state.paused, colors.detail)
                }
                watch?.let { WatchRow(it, colors.detail) }
                playback?.let { LullabyRow(it, elapsedMs, colors.detail) }
                HorizontalDivider(color = line)
            }
            if (playback != null) {
                TrackingLink("Stop ${playback.lullaby.label}", colors.text, onStopLullaby)
            }
            TrackingLink("Where To Put The Phone", colors.text) { showsPlace = !showsPlace }
            if (showsPlace) Text(PHONE_PLACE, color = colors.detail, textAlign = TextAlign.Center)
        }
        Row(
            Modifier.padding(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(40.dp),
        ) {
            if (state.paused) NightButton("Resume", R.drawable.ic_play, colors, onResume)
            else NightButton("Pause", R.drawable.ic_pause, colors, onPause)
            NightButton("Stop", R.drawable.ic_stop, colors, onStop)
        }
    }
}

@Composable
private fun SignalRow(name: String, available: Boolean, paused: Boolean, color: Color) {
    val status =
        when {
            !available -> "Not On This Phone"
            paused -> "Paused"
            else -> "Recording"
        }
    FactRow(name, status, color)
}

@Composable
private fun WatchRow(watch: LinkState, color: Color) {
    val status = watch.status
    val value =
        when {
            status == null -> "Not Connected"
            status.worn == false -> "Not On The Wrist"
            else ->
                listOfNotNull("Connected", status.heartRate?.let { "$it bpm" }).joinToString(" · ")
        }
    FactRow("Watch", value, color)
}

@Composable
private fun LullabyRow(playback: Playback, elapsedMs: Long, color: Color) {
    val left = remember(playback, elapsedMs) { playback.endMs - SystemClock.elapsedRealtime() }
    val minutes = (left.coerceAtLeast(0) + 59_999) / 60_000
    FactRow(playback.lullaby.label, "Fades Out In $minutes Min", color)
}

@Composable
private fun FactRow(name: String, value: String, color: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(name, color = color)
        Text(value, color = color)
    }
}

@Composable
private fun TrackingLink(label: String, color: Color, onClick: () -> Unit) {
    TextButton(onClick, Modifier.padding(top = 8.dp)) {
        Text(label, color = color, textDecoration = TextDecoration.Underline)
    }
}

@Composable
private fun NightButton(
    label: String,
    @DrawableRes icon: Int,
    colors: NightColors,
    onClick: () -> Unit,
) {
    Column(
        Modifier.size(92.dp)
            .clip(CircleShape)
            .background(colors.button)
            .border(1.dp, colors.detail, CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = colors.text)
        Text(label, color = colors.text)
    }
}
