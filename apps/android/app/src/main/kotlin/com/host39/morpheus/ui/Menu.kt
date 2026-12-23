package com.host39.morpheus.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.host39.morpheus.R
import com.host39.morpheus.sync.Account

const val PHONE_PLACE =
    "On the mattress beside your pillow, screen up, uncovered and plugged in. It feels you move " +
        "through the mattress."

/** The account and the menu at the top of every tab. */
@Composable
fun AppMenu(account: Account?, onSync: () -> Unit, onSettings: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var showsPlace by rememberSaveable { mutableStateOf(false) }

    @Composable
    fun Entry(label: String, onClick: () -> Unit) {
        DropdownMenuItem(
            { Text(label) },
            onClick = {
                open = false
                onClick()
            },
        )
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (account != null) Avatar(account.username, onSettings)
        Box {
            SquareButton(R.drawable.ic_more, "Menu") { open = true }
            DropdownMenu(
                open,
                onDismissRequest = { open = false },
                shape = MaterialTheme.shapes.medium,
            ) {
                Entry("Settings", onSettings)
                if (account?.token != null) Entry("Sync Now", onSync)
                Entry("Where To Put The Phone") { showsPlace = true }
            }
        }
    }
    if (showsPlace) {
        BottomSheet(
            "Where To Put The Phone",
            "Done",
            onSave = {},
            onDismiss = { showsPlace = false },
            other = null,
        ) {
            Text(PHONE_PLACE)
        }
    }
}

@Composable
private fun Avatar(username: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick,
        Modifier.size(40.dp).semantics { contentDescription = "Account $username" },
        shape = CircleShape,
        color = colors.surfaceContainerHighest,
        contentColor = colors.onSurface,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                findInitials(username),
                Modifier.clearAndSetSemantics {},
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/** For example "JD" for "jane.doe", and "JA" for "jane". */
private fun findInitials(username: String): String {
    val names = username.split('.', '-', '_', ' ', '@').filter(String::isNotEmpty)
    val initials =
        if (names.size > 1) names.take(2).joinToString("") { it.take(1) } else username.take(2)
    return initials.uppercase()
}
