package com.host39.morpheus.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.host39.morpheus.alarm.BedtimeCheck
import com.host39.morpheus.alarm.runBedtimeChecks

/** Says whether the phone is ready for the night, and opens the list of what it depends on. */
@Composable
fun BedtimeCheckPanel() {
    val context = LocalContext.current
    var checks by remember { mutableStateOf(runBedtimeChecks(context)) }
    var open by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        checks = runBedtimeChecks(context)
        onPauseOrDispose {}
    }
    val failed = checks.filterNot(BedtimeCheck::passed)
    val frame =
        if (failed.isEmpty()) Modifier
        else Modifier.border(1.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.medium)
    Panel(frame, onClick = { open = true }) {
        Text("Bedtime Check")
        Text(
            if (failed.isEmpty()) "Ready For The Night"
            else failed.joinToString(prefix = "To Fix: ") { it.title },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (open) BedtimeCheckSheet(checks) { open = false }
}

@Composable
private fun BedtimeCheckSheet(checks: List<BedtimeCheck>, onClose: () -> Unit) {
    val context = LocalContext.current
    BottomSheet("Bedtime Check", "Done", onSave = {}, onDismiss = onClose, cancel = null) {
        Text("Put the phone here: ${PHONE_PLACE.replaceFirstChar(Char::lowercase)}")
        checks.sortedBy(BedtimeCheck::passed).forEach { check ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (check.passed) "✓" else "!",
                    Modifier.padding(end = 14.dp),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleLarge,
                )
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text(check.title)
                    Text(check.detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!check.passed) {
                    TextButton(onClick = { openSettings(context, check.fix) }) { Text("Fix") }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        Text(
            "If you force-stop Morpheus in the Android settings, no alarm rings until you open " +
                "it again. An alarm also needs a phone that is on and charged.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Not every phone has every page of the Android settings. */
private fun openSettings(context: Context, fix: Intent) {
    try {
        context.startActivity(fix)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}
