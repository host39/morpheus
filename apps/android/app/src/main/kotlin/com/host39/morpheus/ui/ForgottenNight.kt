package com.host39.morpheus.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.host39.morpheus.domain.QuietPeriod

/** Offers a night that was not tracked. Nothing is saved until the user adds it. */
@Composable
fun SuggestedNightPanel(suggestion: QuietPeriod, onAdd: () -> Unit, onDismiss: () -> Unit) {
    val period = suggestion.period
    Panel {
        Text("Did You Sleep Then?", style = MaterialTheme.typography.titleLarge)
        Text(
            "You did not use your phone from ${formatTime(localTime(period.startMs))} to " +
                "${formatTime(localTime(period.endMs))}, and no night was tracked.",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("No", onClick = onDismiss)
            PrimaryButton("Add And Review", onClick = onAdd)
        }
    }
}

/** Turns the suggestions on, which needs a right that only the Android settings give. */
@Composable
fun SuggestedNightSetting(on: Boolean, allowed: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    Panel {
        SettingRow("Suggest Forgotten Nights") {
            Switch(
                on && allowed,
                { turnedOn ->
                    onChange(turnedOn)
                    if (turnedOn && !allowed) {
                        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    }
                },
                Modifier.semantics { contentDescription = "Suggest Forgotten Nights" },
            )
        }
        Hint(
            "If you forget to start tracking, Morpheus looks at when the screen was on and " +
                "suggests when you slept. It never looks at which apps you used. Android asks " +
                "you to allow usage access for this.",
        )
    }
}
