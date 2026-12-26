package com.host39.morpheus.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.host39.morpheus.client.ClientException
import com.host39.morpheus.client.Encryption
import com.host39.morpheus.client.NewWays
import com.host39.morpheus.client.Secret
import com.host39.morpheus.client.Way
import com.host39.morpheus.client.WayKind
import com.host39.morpheus.sync.Sync
import com.host39.morpheus.sync.explain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val Encryption.label: String
    get() =
        when (this) {
            Encryption.PENDING -> "Checking"
            Encryption.SERVER -> "The Server Can Open My Data"
            Encryption.ONLY_MY_DEVICES -> "Only My Devices"
            Encryption.LOCKED -> "Locked"
        }

private val WayKind.label: String
    get() =
        when (this) {
            WayKind.PASSWORD -> "Sign-In Password"
            WayKind.PASSPHRASE -> "Passphrase"
            WayKind.RECOVERY_KEY -> "Recovery Key"
            WayKind.SECURITY_KEY -> "Security Key"
            WayKind.OTHER -> "Unknown"
        }

/** Ways that a phone can unlock with. A security key does it in the web viewer. */
private val TYPED = listOf(WayKind.PASSWORD, WayKind.PASSPHRASE, WayKind.RECOVERY_KEY)

/** One thing at a time that talks to the server. */
private class Work(val running: Boolean, val run: (action: suspend () -> String?) -> Unit)

/** Changes who can open the account and manages its ways to unlock. */
@Composable
fun EncryptionScreen(model: MorpheusViewModel, sync: Sync, onClose: () -> Unit) {
    val account by model.account.collectAsStateWithLifecycle()
    val state by model.sync.collectAsStateWithLifecycle()
    var settingUp by rememberSaveable { mutableStateOf(false) }
    var closeToServer by rememberSaveable { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val username = account?.username.orEmpty()
    val encryption = state.status?.encryption ?: Encryption.PENDING
    val work =
        Work(running) { action ->
            running = true
            scope.launch {
                problem = withContext(Dispatchers.IO) { action() }
                running = false
            }
        }

    fun goBack() = if (settingUp) settingUp = false else onClose()
    BackHandler(onBack = ::goBack)
    Column(
        Modifier.imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle("Who Can Open My Data", encryption.label, onBack = ::goBack)
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.status?.reencrypting == true) {
            Hint("Some records still use the previous key. Sync to finish re-encrypting them.")
        }
        when {
            settingUp -> {
                SetupForm(model.draftRecoveryKey(), closeToServer, work.running) { password, ways ->
                    work.run {
                        val result = sync.rotateKey(password, ways, closeToServer)
                        if (result == null) {
                            model.forgetRecoveryKey()
                            withContext(Dispatchers.Main) { settingUp = false }
                        }
                        result
                    }
                }
            }
            encryption == Encryption.SERVER || encryption == Encryption.ONLY_MY_DEVICES -> {
                if (encryption == Encryption.SERVER) {
                    Text("Your phone encrypts every record. The server has a copy of the key.")
                    Consequences()
                    PrimaryButton("Only My Devices", Modifier.fillMaxWidth()) {
                        closeToServer = true
                        settingUp = true
                    }
                    SecondaryButton("Repair The Server's Copy", Modifier.fillMaxWidth()) {
                        work.run(sync::repairServerCopy)
                    }
                } else {
                    Text(
                        "Only your devices hold the key. Hosted assistants cannot read your nights.",
                    )
                    AllowServer(work.running) { work.run(sync::allowServer) }
                }
                Ways(username, sync, work)
                GroupTitle("Key")
                Hint("Replace the key when someone else may know it or a way to unlock.")
                SecondaryButton("Replace The Key", Modifier.fillMaxWidth()) {
                    closeToServer = false
                    settingUp = true
                }
            }
            encryption == Encryption.LOCKED -> {
                Text(
                    "This account is encrypted. Until you unlock it, this phone sends and " +
                        "receives nothing. Your nights and alarms here keep working.",
                )
                SecretForm(username, "Unlock", TYPED, work.running) { secret ->
                    work.run { sync.unlock(secret) }
                }
            }
            else ->
                Text(state.problem ?: "Connect to the server to check who can open this account.")
        }
    }
}

@Composable
private fun AllowServer(working: Boolean, onConfirm: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    val label = if (working) "One Moment" else "Allow The Server"
    SecondaryButton(label, Modifier.fillMaxWidth()) { asking = !working }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Allow The Server To Open Your Data?") },
        text = {
            Text(
                "This gives the server a copy of your key. Your records stay encrypted in storage.",
            )
        },
        confirmButton = {
            TextButton({
                asking = false
                onConfirm()
            }) {
                Text("Allow Server")
            }
        },
        dismissButton = { TextButton({ asking = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Consequences() {
    Panel {
        Text("Before You Choose Only My Devices", style = MaterialTheme.typography.titleLarge)
        Text(
            "If you lose every way to unlock, nobody can open the copy on the server again. " +
                "What is on this phone stays.",
        )
        HorizontalDivider()
        Text("Assistants can no longer read your nights.")
        HorizontalDivider()
        Text("The web viewer asks you to unlock, and then calculates in the browser.")
        HorizontalDivider()
        Text(
            "The server still sees how many records there are, their kind and size, and when " +
                "your phone sends them. The time of an upload can hint at when you woke up.",
        )
    }
}

/** Chooses the ways to unlock for a new key. */
@Composable
private fun SetupForm(
    recoveryKey: String,
    closeToServer: Boolean,
    working: Boolean,
    onSubmit: (password: String, NewWays) -> Unit,
) {
    var stored by remember { mutableStateOf(false) }
    var withPassword by rememberSaveable { mutableStateOf(true) }
    var passphrase by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    if (closeToServer) {
        Text(
            "New records use a key that the server does not have. The phone re-encrypts existing " +
                "records when it syncs. The server may retain a copy of what it could already read.",
        )
    } else {
        Text(
            "The new key gets new ways to unlock. The old ones stop working, and so do security " +
                "keys until you add them again in the web viewer.",
        )
    }
    Panel {
        Text("Recovery Key", style = MaterialTheme.typography.titleLarge)
        Text("Write it down or store it in a password manager. It is not shown again.")
        SelectionContainer {
            Text(
                recoveryKey,
                Modifier.semantics { contentDescription = "Recovery Key $recoveryKey" },
                fontFamily = FontFamily.Monospace,
            )
        }
        Toggle("I Stored The Recovery Key", stored) { stored = it }
    }
    Panel {
        Toggle("Unlock When I Sign In", withPassword) { withPassword = it }
        Hint(
            "Someone who takes over the server can then try to guess your password. Turn this " +
                "off if the password is not a strong one.",
        )
        Field("Passphrase (Optional)", passphrase, KeyboardType.Password) { passphrase = it }
        Hint("Another way to unlock, with 12 characters or more.")
    }
    Field("Your Password", password, KeyboardType.Password, ContentType.Password) { password = it }
    PrimaryButton(
        when {
            working -> "One Moment"
            closeToServer -> "Use Only My Devices"
            else -> "Replace The Key"
        },
        Modifier.fillMaxWidth(),
        enabled = !working && stored && password.isNotEmpty(),
    ) {
        onSubmit(password, NewWays(recoveryKey, passphrase.ifEmpty { null }, withPassword))
    }
}

/** The ways to unlock that the account has. */
@Composable
private fun Ways(username: String, sync: Sync, work: Work) {
    var ways by remember { mutableStateOf<List<Way>?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }

    fun load(action: () -> List<Way>) = work.run {
        try {
            ways = action()
            adding = false
            null
        } catch (error: ClientException) {
            error.explain()
        }
    }
    LaunchedEffect(Unit) { load(sync::listWays) }

    GroupTitle("Ways To Unlock")
    val current = ways ?: return
    Panel {
        current.forEachIndexed { position, way ->
            if (position > 0) HorizontalDivider()
            val name = way.kind.label
            SettingRow(if (way.outdated) "$name, Out Of Date" else name) {
                val recoveryKeys = current.count { it.kind == WayKind.RECOVERY_KEY }
                if (way.kind != WayKind.RECOVERY_KEY || recoveryKeys > 1) {
                    TextButton(
                        { load { sync.removeWay(way) } },
                        Modifier.semantics { contentDescription = "Remove $name" },
                        enabled = !work.running,
                    ) {
                        Text("Remove")
                    }
                }
            }
        }
    }
    if (adding) {
        // Another recovery key comes with a new key.
        val kinds = listOf(WayKind.PASSWORD, WayKind.PASSPHRASE)
        SecretForm(username, "Add", kinds, work.running) { secret -> load { sync.addWay(secret) } }
    } else {
        SecondaryButton("Add A Way To Unlock", Modifier.fillMaxWidth()) { adding = true }
    }
    Hint("Add security keys in the web viewer, under Settings.")
}

@Composable
private fun SecretForm(
    username: String,
    action: String,
    kinds: List<WayKind>,
    working: Boolean,
    onSubmit: (Secret) -> Unit,
) {
    var kind by rememberSaveable { mutableStateOf(kinds.first()) }
    var typed by remember { mutableStateOf("") }
    Choice("With", kinds, kind, WayKind::label) {
        kind = it
        typed = ""
    }
    Field(kind.label, typed, KeyboardType.Password) { typed = it }
    if (kind == WayKind.PASSPHRASE) Hint("At least 12 characters.")
    PrimaryButton(
        if (working) "One Moment" else action,
        Modifier.fillMaxWidth(),
        enabled = !working && typed.isNotBlank(),
    ) {
        onSubmit(
            when (kind) {
                WayKind.PASSPHRASE -> Secret.Passphrase(typed)
                WayKind.RECOVERY_KEY -> Secret.RecoveryKey(typed)
                else -> Secret.Password(username, typed)
            },
        )
    }
}

@Composable
private fun Toggle(name: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingRow(name) {
        Switch(checked, onChange, Modifier.semantics { contentDescription = name })
    }
}
