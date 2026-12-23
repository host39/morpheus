package com.host39.morpheus.wear.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.requestFocusOnHierarchyActive
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.foundation.rotary.rotaryScrollable
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import com.host39.morpheus.link.Answer
import com.host39.morpheus.wear.R
import com.host39.morpheus.wear.Tracking
import com.host39.morpheus.wear.WatchState
import com.host39.morpheus.wear.alarm.WristRing
import kotlinx.coroutines.delay

/** What the wearer has allowed, and the one setting of the watch. */
data class WristSettings(
    val follows: Boolean,
    val hasHeartRate: Boolean,
    val hasHeartRateInBackground: Boolean,
    val hasBluetooth: Boolean,
)

/** Looks like the tile. The settings are below it. */
@Composable
fun HomeScreen(
    state: WatchState,
    settings: WristSettings,
    onStart: (nap: Boolean) -> Unit,
    onFollow: (Boolean) -> Unit,
    onAllow: () -> Unit,
    onAllowInBackground: () -> Unit,
) {
    val context = LocalContext.current
    val colors = DuskColors
    val nowMs = rememberNow()
    val scroll = rememberScrollState()
    val focus = remember { FocusRequester() }
    ScreenScaffold(scroll) {
        BoxWithConstraints {
            val screen = maxHeight
            Column(
                Modifier.background(colors.background)
                    .requestFocusOnHierarchyActive()
                    .rotaryScrollable(RotaryScrollableDefaults.behavior(scroll), focus)
                    .verticalScroll(scroll),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WristPage(screen) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(
                            painterResource(R.drawable.ic_logo),
                            contentDescription = null,
                            Modifier.size(16.dp),
                        )
                        Line("Morpheus", colors.detail)
                    }
                    val plan = state.alarm.plan?.takeIfSoon(nowMs)
                    Line(if (plan == null) "No Alarm Tonight" else "Alarm", colors.detail)
                    plan?.let { Line(formatPlan(context, it), colors.text, WristText.heading(22)) }
                    WristButton("Start Sleep", colors, filled = true) { onStart(false) }
                    if (state.connected) SignLine("Phone Connected", ConnectedColor)
                    else Line("Phone Not Connected", colors.detail)
                }
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    WristButton("Start Nap", colors) { onStart(true) }
                    SwitchButton(
                        settings.follows,
                        onFollow,
                        Modifier.fillMaxWidth(),
                        secondaryLabel = { Text("Starts With It", style = WristText.small) },
                    ) {
                        Text("Follow The Phone", style = WristText.button)
                    }
                    if (!settings.hasBluetooth) {
                        Line("Without \"Nearby Devices\" the watch works alone.", colors.detail)
                    }
                    if (!settings.hasHeartRate) {
                        Line("The heart rate is not allowed.", colors.detail)
                    }
                    if (!settings.hasBluetooth || !settings.hasHeartRate) {
                        WristButton("Allow", colors, onClick = onAllow)
                    } else if (!settings.hasHeartRateInBackground) {
                        Line(
                            "Nights that begin on the phone have no heart rate until you allow " +
                                "it all the time.",
                            colors.detail,
                        )
                        WristButton("Allow", colors, onClick = onAllowInBackground)
                    }
                    Line(
                        "Readings go to your phone and nowhere else. Wellness estimate, not " +
                            "medical advice.",
                        colors.detail,
                        WristText.small,
                    )
                }
            }
        }
    }
}

@Composable
fun TrackingScreen(
    tracking: Tracking,
    connected: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = AmberColors
    val nowMs = rememberNow()
    val elapsedMs = remember(nowMs, tracking.clock) { tracking.clock.elapsedMs() }
    WristScreen(colors) {
        SignLine(
            if (tracking.paused) "Paused" else "Recording",
            colors.detail,
            colors.text.takeUnless { tracking.paused },
        )
        Line(formatElapsed(elapsedMs), colors.text, WristText.heading(44))
        Line(describeSignals(tracking), colors.detail)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (tracking.paused) WristButton("Resume", colors, onClick = onResume)
            else WristButton("Pause", colors, onClick = onPause)
            WristButton("Stop", colors, onClick = onStop)
        }
        val link = if (connected) "Phone Connected" else "Phone Away"
        Line(link, colors.detail, WristText.small)
    }
}

private fun describeSignals(tracking: Tracking): String {
    if (tracking.worn == false) return "Not On Your Wrist"
    if (tracking.savesPower) return "Low Battery, No Heart Rate"
    val heartRate = tracking.heartRate?.let { "Heart Rate $it" }
    val motion = if (tracking.hasMotion && !tracking.paused) "Motion On" else "Motion Off"
    return listOfNotNull(heartRate, motion).joinToString(" · ")
}

@Composable
fun AlarmScreen(alarm: WristRing, onAnswer: (Answer) -> Unit, onSilence: () -> Unit) {
    val context = LocalContext.current
    val colors = DawnColors
    val nowMs = rememberNow()
    val ring = alarm.ring
    WristScreen(colors) {
        Line(formatTime(context, nowMs), colors.text, WristText.heading(33))
        val name = alarm.label.ifEmpty { "Alarm" }
        when {
            ring == null -> {
                Line("$name · Vibrating", colors.detail)
                WristButton("Stop Vibrating", colors, onClick = onSilence)
                Line("Your phone is out of reach and sounds by itself.", colors.detail)
            }
            ring.moment.asks -> {
                Line("Are You Awake?", colors.text)
                WristButton("I'm Awake", colors, filled = true) { onAnswer(Answer.AWAKE) }
                Line("Without an answer the alarm starts again.", colors.detail, WristText.small)
            }
            else -> {
                Line("$name · Vibrating", colors.detail)
                if (ring.snoozesLeft > 0) {
                    if (ring.solveToSnooze) {
                        Line("Solve The Challenge On Your Phone To Snooze", colors.detail)
                    } else {
                        WristButton("Snooze · ${ring.snoozesLeft} Left", colors) {
                            onAnswer(Answer.SNOOZE)
                        }
                    }
                }
                if (ring.solveToDismiss) {
                    Line("Solve The Challenge On Your Phone To Dismiss", colors.detail)
                } else {
                    WristButton("Dismiss", colors, filled = true) { onAnswer(Answer.DISMISS) }
                }
                val sounds =
                    alarm.soundsAtMs
                        ?.takeIf { it > nowMs }
                        ?.let {
                            "Phone Sounds At ${formatTime(context, it)}"
                        }
                Line(sounds ?: "Phone Sounds Too", colors.detail, WristText.small)
            }
        }
    }
}

/** The time in milliseconds, which follows the clock. */
@Composable
private fun rememberNow(): Long {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            nowMs = System.currentTimeMillis()
        }
    }
    return nowMs
}
