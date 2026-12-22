package com.host39.morpheus.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.host39.morpheus.alarm.Alarms
import com.host39.morpheus.client.Encryption
import com.host39.morpheus.sync.Account
import com.host39.morpheus.sync.Sync
import com.host39.morpheus.sync.SyncState
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    model: MorpheusViewModel,
    sync: Sync,
    onReviewAlarms: () -> Unit,
    onClose: () -> Unit,
) {
    val account by model.account.collectAsStateWithLifecycle()
    val state by model.sync.collectAsStateWithLifecycle()
    val alarms by model.alarms.collectAsStateWithLifecycle()
    val preferences by model.preferences.collectAsStateWithLifecycle()
    var signingIn by rememberSaveable { mutableStateOf(false) }
    var encrypting by rememberSaveable { mutableStateOf(false) }
    var editingGoal by rememberSaveable { mutableStateOf(false) }
    // Why the last decision did not work.
    var obstacle by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    if (signingIn) {
        SignInScreen(account, sync) { signingIn = false }
        return
    }
    if (encrypting) {
        EncryptionScreen(model, sync) { encrypting = false }
        return
    }
    BackHandler(onBack = onClose)
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle("Settings", "Works Without A Server Too") {
            TextButton(onClose) { Text("Close") }
        }
        state.status?.conflicts.orEmpty().forEach { conflict ->
            ConflictPanel(conflict) { keepsHere ->
                scope.launch { obstacle = model.decide(conflict, keepsHere) }
            }
        }
        obstacle?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        GroupTitle("Sync And Server")
        val current = account
        if (current == null) {
            Panel {
                Text("Keep a copy of your nights on your own server, and see them on a new phone.")
                PrimaryButton("Connect To A Server", Modifier.fillMaxWidth()) { signingIn = true }
            }
        } else {
            AccountPanel(
                current,
                state,
                onSync = model::syncNow,
                onSignIn = { signingIn = true },
                onSignOut = { scope.launch { model.signOut() } },
            )
        }
        val encryption = state.status?.encryption
        if (current?.token != null && encryption != null) {
            Panel(onClick = { encrypting = true }) {
                Fact("End-To-End Encryption", encryption.label)
            }
        }
        Hint("Nights and alarms keep working without the server. Changes upload when it is back.")

        val arrived = alarms.alarms.count { it.arrived }
        if (arrived > 0) {
            GroupTitle("Restored From Another Phone")
            ArrivedPanel(arrived, onReviewAlarms) { model.changeAlarms(Alarms::acceptArrived) }
        }

        GroupTitle("Sleep")
        Panel(onClick = { editingGoal = true }) {
            Fact("Sleep Goal", "${formatDuration(preferences.goalMinutes * 60)} Asleep")
        }
    }
    if (editingGoal) GoalSheet(preferences, model::savePreferences) { editingGoal = false }
}

@Composable
private fun AccountPanel(
    account: Account,
    state: SyncState,
    onSync: () -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
) {
    val signedIn = account.token != null
    Panel {
        Fact("Server", account.server.removePrefix("https://"))
        HorizontalDivider()
        Fact(if (signedIn) "Signed In As" else "Signed Out", account.username)
        HorizontalDivider()
        Fact("Last Sync", account.lastSyncMs?.let { formatMoment(localTime(it)) } ?: "Not Yet")
        HorizontalDivider()
        val waiting = state.status?.waiting?.toInt()
        Fact(
            "Waiting To Upload",
            when (waiting) {
                null -> "Unknown"
                0 -> "Nothing"
                1 -> "1 Change"
                else -> "$waiting Changes"
            },
        )
        val unreadable = state.status?.unreadable?.toInt() ?: 0
        if (unreadable > 0) {
            HorizontalDivider()
            Fact("Cannot Be Read On This Phone", "$unreadable")
        }
        state.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (signedIn) {
                PrimaryButton(
                    if (state.running) "Syncing" else "Sync Now",
                    Modifier.weight(1f),
                    enabled = !state.running,
                    onClick = onSync,
                )
                SecondaryButton("Sign Out", Modifier.weight(1f), onSignOut)
            } else {
                PrimaryButton("Sign In", Modifier.weight(1f), onClick = onSignIn)
            }
        }
    }
}

@Composable
private fun ArrivedPanel(count: Int, onReview: () -> Unit, onAccept: () -> Unit) {
    Panel {
        val alarms = if (count == 1) "1 Alarm" else "$count Alarms"
        Text("$alarms Restored, Turned Off So Two Phones Don't Both Ring")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton("Review Alarms", Modifier.weight(1f), onClick = onReview)
            SecondaryButton("Leave Them Off", Modifier.weight(1f), onAccept)
        }
    }
}

@Composable
private fun Fact(name: String, value: String) {
    SettingRow(name) { Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

/** Leads to the settings while something there waits for the user. */
@Composable
fun SyncNotice(model: MorpheusViewModel, onOpen: () -> Unit) {
    val account by model.account.collectAsStateWithLifecycle()
    val state by model.sync.collectAsStateWithLifecycle()
    val alarms by model.alarms.collectAsStateWithLifecycle()
    val conflicts = state.status?.conflicts.orEmpty().size
    val encryption = state.status?.encryption
    val arrived = alarms.alarms.count { it.arrived }
    val text =
        when {
            conflicts > 0 -> "Changed In Two Places"
            account?.token != null && encryption == Encryption.LOCKED -> "Unlock To Sync"
            account?.token != null && encryption == Encryption.DOUBTFUL -> "Encryption Seems Off"
            arrived > 0 -> "Alarms Restored, Still Off"
            account != null && account?.token == null && state.problem != null ->
                "Sign In Again To Sync"
            else -> return
        }
    Panel(onClick = onOpen) {
        SettingRow(text) { Text("Review", color = MaterialTheme.colorScheme.primary) }
    }
}
