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
import com.host39.morpheus.watch.Watch
import java.time.LocalDate
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    model: MorpheusViewModel,
    sync: Sync,
    watch: Watch,
    onReviewAlarms: () -> Unit,
    onClose: () -> Unit,
) {
    val account by model.account.collectAsStateWithLifecycle()
    val state by model.sync.collectAsStateWithLifecycle()
    val alarms by model.alarms.collectAsStateWithLifecycle()
    val preferences by model.preferences.collectAsStateWithLifecycle()
    var signingIn by rememberSaveable { mutableStateOf(false) }
    var encrypting by rememberSaveable { mutableStateOf(false) }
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
        ScreenTitle("Settings", "Works Without A Server Too", onClose)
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

        GroupTitle("Watch")
        WatchPanel(watch)

        GroupTitle("Sleep")
        SleepPreferences(preferences, model::savePreferences)

        GroupTitle("Look")
        LookPanel(preferences, model::savePreferences)

        GroupTitle("Your Data")
        DataPanel(model, hasAccount = current != null)
    }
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
    val line = MaterialTheme.colorScheme.outlineVariant
    Panel {
        Fact("Server", account.server.removePrefix("https://"))
        HorizontalDivider(color = line)
        SettingRow(if (signedIn) "Signed In As" else "Signed Out") {
            Text(
                account.username,
                Modifier.padding(end = 10.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (signedIn) SmallButton("Sign Out", onClick = onSignOut)
        }
        HorizontalDivider(color = line)
        Fact("Last Sync", account.lastSyncMs?.let { formatMoment(localTime(it)) } ?: "Not Yet")
        HorizontalDivider(color = line)
        SettingRow("Waiting To Upload") {
            Text(
                describeWaiting(state),
                Modifier.padding(end = 10.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (signedIn) {
                SmallButton(
                    if (state.running) "Syncing" else "Sync Now",
                    enabled = !state.running,
                    onClick = onSync,
                )
            }
        }
        val unreadable = state.status?.unreadable?.toInt() ?: 0
        if (unreadable > 0) {
            HorizontalDivider(color = line)
            Fact("Cannot Be Read On This Phone", "$unreadable")
        }
        state.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (!signedIn) PrimaryButton("Sign In", Modifier.fillMaxWidth(), onClick = onSignIn)
    }
}

private fun describeWaiting(state: SyncState): String =
    when (val waiting = state.status?.waiting?.toInt()) {
        null -> "Unknown"
        0 -> "Nothing"
        1 -> "1 Change"
        else -> "$waiting Changes"
    }

/** For example "Synced 6:52 AM · Nothing Waiting". */
fun describeSync(account: Account?, state: SyncState): String {
    if (account == null) return "On This Phone"
    if (account.token == null) return "On This Phone · Signed Out"
    val lastSyncMs = account.lastSyncMs ?: return "Not Synced Yet"
    val at = localTime(lastSyncMs)
    val time = if (at.toLocalDate() == LocalDate.now()) formatTime(at) else formatMoment(at)
    return "Synced $time · ${describeWaiting(state)} Waiting"
}

@Composable
private fun ArrivedPanel(count: Int, onReview: () -> Unit, onAccept: () -> Unit) {
    Panel {
        val alarms = if (count == 1) "1 Alarm" else "$count Alarms"
        Text("$alarms Restored, Turned Off So Two Phones Don't Both Ring")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton("Review Alarms", Modifier.weight(1f), onClick = onReview)
            SecondaryButton("Leave Them Off", Modifier.weight(1f), onClick = onAccept)
        }
    }
}

@Composable
fun Fact(name: String, value: String) {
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
    LinkPanel(
        text,
        urgent = true,
        sign = { Dot(MaterialTheme.colorScheme.tertiary) },
        onClick = onOpen,
    )
}
