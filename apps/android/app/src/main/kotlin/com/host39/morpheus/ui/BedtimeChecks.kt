package com.host39.morpheus.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.host39.morpheus.R
import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.alarm.BedtimeCheck
import com.host39.morpheus.alarm.StoredAlarm
import com.host39.morpheus.alarm.runBedtimeChecks

/** Says whether the phone is ready for the night, and opens the list of what it depends on. */
@Composable
fun BedtimeCheckPanel(
    nextAlarm: StoredAlarm?,
    onTest: (Alarm) -> Unit,
    /** Leaves the panel out while nothing is wrong. */
    onlyProblems: Boolean = false,
) {
    val context = LocalContext.current
    var checks by remember { mutableStateOf(runBedtimeChecks(context)) }
    var open by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        checks = runBedtimeChecks(context)
        onPauseOrDispose {}
    }
    val failed = checks.count { !it.passed }
    if (open) BedtimeCheckSheet(checks, nextAlarm, onTest) { open = false }
    if (onlyProblems && failed == 0) return
    val state =
        when (failed) {
            0 -> "Ready"
            1 -> "1 Item Needs You"
            else -> "$failed Items Need You"
        }
    val colors = MaterialTheme.colorScheme
    LinkPanel(
        "Bedtime Check · $state",
        urgent = failed > 0,
        sign = { Dot(if (failed > 0) colors.tertiary else colors.secondary) },
    ) {
        open = true
    }
}

@Composable
private fun BedtimeCheckSheet(
    checks: List<BedtimeCheck>,
    nextAlarm: StoredAlarm?,
    onTest: (Alarm) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    BottomSheet(
        "Bedtime Check",
        "Done",
        onSave = {},
        onDismiss = onClose,
        other =
            nextAlarm?.let {
                SheetAction("Test Alarm") {
                    onTest(it.alarm)
                    onClose()
                }
            },
    ) {
        val time = nextAlarm?.nextAtMs?.let { formatTime(localTime(it)) }
        Text(
            if (time == null) "No alarm is on. Alarms ring even offline."
            else "The $time alarm rings even offline.",
            color = colors.onSurfaceVariant,
        )
        val (passed, failed) = checks.partition(BedtimeCheck::passed)
        failed.forEach { check -> FailedCheck(check) { openSettings(context, check.fix) } }
        passed.forEach { check ->
            CheckRow(check) {
                CheckSign(
                    R.drawable.ic_check,
                    colors.secondary.copy(alpha = 0.16f),
                    colors.secondary,
                )
            }
            HorizontalDivider(color = colors.outlineVariant)
        }
        Hint(
            "If you force-stop Morpheus in the Android settings, no alarm rings until you open " +
                "it again. An alarm also needs a phone that is on and charged.",
        )
    }
}

@Composable
private fun FailedCheck(check: BedtimeCheck, onFix: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Panel(urgent = true) {
        CheckRow(
            check,
            action = { SmallButton("Open Android Settings", filled = true, onClick = onFix) },
        ) {
            CheckSign(R.drawable.ic_warning, colors.tertiary, colors.onTertiary)
        }
    }
}

@Composable
private fun CheckRow(
    check: BedtimeCheck,
    action: @Composable () -> Unit = {},
    sign: @Composable () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        sign()
        Column(Modifier.weight(1f)) {
            Text(check.title, fontWeight = if (check.passed) null else FontWeight.SemiBold)
            Text(
                check.detail,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            action()
        }
    }
}

@Composable
private fun CheckSign(@DrawableRes icon: Int, color: Color, content: Color) {
    Icon(
        painterResource(icon),
        contentDescription = null,
        Modifier.size(26.dp).background(color, CircleShape).padding(5.dp),
        tint = content,
    )
}

/** Not every phone has every page of the Android settings. */
private fun openSettings(context: Context, fix: Intent) {
    try {
        context.startActivity(fix)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}
