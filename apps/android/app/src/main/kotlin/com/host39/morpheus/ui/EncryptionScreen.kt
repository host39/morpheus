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
            Encryption.OFF -> "Off"
            Encryption.ON -> "On"
            Encryption.LOCKED -> "Locked"
            Encryption.ENDING -> "Turning Off"
            Encryption.DOUBTFUL -> "Seems Off"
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

/** Encrypts what the server keeps, so that only the user's own devices can read it. */
@Composable
fun EncryptionScreen(model: MorpheusViewModel, sync: Sync, onClose: () -> Unit) {
    val account by model.account.collectAsStateWithLifecycle()
    val state by model.sync.collectAsStateWithLifecycle()
    var settingUp by rememberSaveable { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val username = account?.username.orEmpty()
    val encryption = state.status?.encryption ?: Encryption.OFF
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
        ScreenTitle("End-To-End Encryption", encryption.label, onBack = ::goBack)
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        when {
            settingUp -> {
                val replacesKey = encryption == Encryption.ON
                SetupForm(model.draftRecoveryKey(), replacesKey, work.running) { password, ways ->
                    work.run {
                        val result = sync.encrypt(password, ways, replacesKey)
                        if (result == null) {
                            model.forgetRecoveryKey()
                            withContext(Dispatchers.Main) { settingUp = false }
                        }
                        result
                    }
                }
            }
            encryption == Encryption.OFF -> {
                Text(
                    "Your phone can encrypt nights, alarms and settings before it sends them. " +
                        "The server then keeps a copy that it cannot read.",
                )
                Consequences()
                PrimaryButton("Set Up Encryption", Modifier.fillMaxWidth()) { settingUp = true }
            }
            encryption == Encryption.ON -> {
                Ways(username, sync, work)
                GroupTitle("Key")
                Hint(
                    "Replace the key when someone else may know it or a way to unlock. " +
                        "Every other device then has to be unlocked again.",
                )
                SecondaryButton("Replace The Key", Modifier.fillMaxWidth()) { settingUp = true }
                TurnOff(work.running) { work.run(sync::decrypt) }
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
            encryption == Encryption.ENDING -> {
                Text(
                    "Turning encryption off was interrupted. Continue here to finish, or sync " +
                        "normally to check whether encryption is still on.",
                )
                PrimaryButton(
                    if (work.running) "One Moment" else "Continue",
                    Modifier.fillMaxWidth(),
                    enabled = !work.running,
                ) {
                    work.run(sync::decrypt)
                }
            }
            else -> {
                Text(
                    "The server says that encryption was turned off, and this phone cannot check " +
                        "it. Did you turn it off on another device? If not, do not continue: the " +
                        "server could read whatever this phone sends.",
                )
                PrimaryButton(
                    "I Turned It Off, Sync Again",
                    Modifier.fillMaxWidth(),
                    enabled = !work.running,
                ) {
                    work.run(sync::acceptUnencrypted)
                }
            }
        }
    }
}

@Composable
private fun TurnOff(working: Boolean, onConfirm: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    val label = if (working) "One Moment" else "Turn Off Encryption"
    SecondaryButton(label, Modifier.fillMaxWidth()) { asking = !working }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Turn Off Encryption?") },
        text = { Text("This phone sends every record again so that the server can read it.") },
        confirmButton = {
            TextButton({
                asking = false
                onConfirm()
            }) {
                Text("Turn Off")
            }
        },
        dismissButton = { TextButton({ asking = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Consequences() {
    Panel {
        Text("Before You Turn It On", style = MaterialTheme.typography.titleLarge)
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
    replacesKey: Boolean,
    working: Boolean,
    onSubmit: (password: String, NewWays) -> Unit,
) {
    var stored by remember { mutableStateOf(false) }
    var withPassword by rememberSaveable { mutableStateOf(true) }
    var passphrase by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    if (replacesKey) {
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
            replacesKey -> "Replace The Key"
            else -> "Turn On Encryption"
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
