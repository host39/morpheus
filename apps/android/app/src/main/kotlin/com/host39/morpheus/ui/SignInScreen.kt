package com.host39.morpheus.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.host39.morpheus.client.ClientException
import com.host39.morpheus.client.SignUps
import com.host39.morpheus.client.Welcome
import com.host39.morpheus.sync.Account
import com.host39.morpheus.sync.SignUp
import com.host39.morpheus.sync.Sync
import com.host39.morpheus.sync.explain
import com.host39.morpheus.sync.readAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A server that has answered. */
private data class Found(val address: String, val welcome: Welcome)

/** Finds the server first, because it decides who can sign in and how. */
@Composable
fun SignInScreen(account: Account?, sync: Sync, onClose: () -> Unit) {
    var typed by rememberSaveable { mutableStateOf(account?.server.orEmpty()) }
    var found by remember { mutableStateOf<Found?>(null) }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    /** [action] returns what went wrong, or null. */
    fun run(action: suspend () -> String?) {
        working = true
        scope.launch {
            problem = withContext(Dispatchers.IO) { action() }
            working = false
        }
    }

    BackHandler(onBack = onClose)
    Column(
        Modifier.imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenTitle("Your Server", "Nobody Else Gets Your Nights") {
            TextButton(onClose) { Text("Close") }
        }
        val server = found
        if (server == null) {
            Field("Server Address", typed, KeyboardType.Uri) { typed = it }
            Hint("For example sleep.example.com. The connection has to be encrypted (HTTPS).")
            PrimaryButton("Continue", Modifier.fillMaxWidth(), enabled = !working) {
                val address = readAddress(typed)
                if (address == null) {
                    problem = "This is not an address with HTTPS."
                } else {
                    run {
                        try {
                            val welcome = sync.greet(address)
                            found = Found(address, welcome)
                            null
                        } catch (error: ClientException) {
                            error.explain()
                        }
                    }
                }
            }
        } else {
            SettingRow(server.address.removePrefix("https://")) {
                TextButton({
                    found = null
                    problem = null
                }) {
                    Text("Change")
                }
            }
            AccountForm(server.welcome, account, working) { username, password, signUp ->
                run {
                    val result = sync.signIn(server.address, username, password, signUp)
                    if (result == null) withContext(Dispatchers.Main) { onClose() }
                    result
                }
            }
        }
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun AccountForm(
    welcome: Welcome,
    account: Account?,
    working: Boolean,
    onSubmit: (username: String, password: String, SignUp?) -> Unit,
) {
    if ("password" !in welcome.methods) {
        Text("This server has no sign-in with a password, and this app knows no other.")
        return
    }
    val canSignUp = welcome.needsSetup || welcome.registration != SignUps.OFF
    var signsUp by rememberSaveable { mutableStateOf(welcome.needsSetup) }
    var username by rememberSaveable { mutableStateOf(account?.username.orEmpty()) }
    // Never saved, not even while the screen turns.
    var password by remember { mutableStateOf("") }
    var setupToken by remember { mutableStateOf("") }

    if (welcome.needsSetup) {
        Text("This server is new. Create its first account, which also manages the server.")
    } else if (canSignUp) {
        Segments(
            listOf(false, true),
            signsUp,
            { if (it) "Create Account" else "Sign In" },
        ) {
            signsUp = it
        }
    }
    Field("Username", username, KeyboardType.Text, ContentType.Username) { username = it }
    val kind = if (signsUp) ContentType.NewPassword else ContentType.Password
    Field("Password", password, KeyboardType.Password, kind) { password = it }
    if (welcome.needsSetup) {
        Field("Setup Token", setupToken, KeyboardType.Password) { setupToken = it }
        Hint("It is in the settings of the server, as AUTH_SETUP_TOKEN.")
    }
    if (signsUp && welcome.registration == SignUps.PENDING && !welcome.needsSetup) {
        Hint("The administrator has to approve a new account before it syncs.")
    }
    PrimaryButton(
        when {
            working -> "One Moment"
            signsUp -> "Create And Sign In"
            else -> "Sign In And Sync"
        },
        Modifier.fillMaxWidth(),
        enabled = !working && username.isNotBlank() && password.isNotEmpty(),
    ) {
        val signUp = SignUp(setupToken.trim().takeIf { welcome.needsSetup }).takeIf { signsUp }
        onSubmit(username.trim(), password, signUp)
    }
    Hint(
        if (account == null) "The nights and alarms on this phone become part of the account."
        else
            "Someone other than ${account.username} starts with their own nights and alarms. " +
                "Until ${account.username} signs in again, the alarms of ${account.username} " +
                "do not ring.",
    )
}

/** A line of text without help from the keyboard. */
@Composable
fun Field(
    label: String,
    value: String,
    keyboard: KeyboardType,
    content: ContentType? = null,
    onChange: (String) -> Unit,
) {
    val hidden = keyboard == KeyboardType.Password
    OutlinedTextField(
        value,
        onChange,
        Modifier.fillMaxWidth().semantics { content?.let { contentType = it } },
        label = { Text(label) },
        singleLine = true,
        visualTransformation =
            if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions =
            KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = keyboard,
            ),
    )
}
