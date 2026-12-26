package com.host39.morpheus.sync

import android.content.Context
import android.util.AtomicFile
import androidx.core.content.edit
import java.io.FileNotFoundException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The account on a server that a library belongs to. */
data class Account(
    /** Without a path, for example `https://sleep.example.com`. */
    val server: String,
    val userId: String,
    val username: String,
    /** Secret, or null once the user has signed out or the session has ended. */
    val token: String?,
    /** UTC, or null before the first sync. */
    val lastSyncMs: Long? = null,
)

class AccountStore(context: Context, name: String) {
    private val saved = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val current = MutableStateFlow(load())

    /** Null until the first sign-in. */
    val state: StateFlow<Account?> = current.asStateFlow()

    @Synchronized
    fun save(account: Account) {
        saved.edit(commit = true) {
            putString("server", account.server)
            putString("user_id", account.userId)
            putString("username", account.username)
            putString("token", account.token)
            putLong("last_sync_ms", account.lastSyncMs ?: 0)
        }
        current.value = account
    }

    private fun load(): Account? {
        return Account(
            server = saved.getString("server", null) ?: return null,
            userId = saved.getString("user_id", null) ?: return null,
            username = saved.getString("username", null) ?: return null,
            token = saved.getString("token", null),
            lastSyncMs = saved.getLong("last_sync_ms", 0).takeIf { it > 0 },
        )
    }
}

/** The tokens that name this phone at a sign-in. They open nothing, and signing out keeps them. */
class DeviceStore(context: Context) {
    private val saved = context.getSharedPreferences("devices", Context.MODE_PRIVATE)

    fun read(server: String, username: String): String? = saved.getString("$server $username", null)

    fun write(server: String, username: String, token: String) =
        saved.edit(commit = true) { putString("$server $username", token) }
}

/** Verified vault metadata per server and typed username, separate from account sign-out. */
class VaultMemoryStore(context: Context, name: String = "vault-memory") {
    private val saved = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    fun read(place: String): String? = saved.getString(place, null)

    fun write(place: String, memory: String) {
        check(saved.edit().putString(place, memory).commit()) {
            "The vault memory could not be stored"
        }
    }
}

/** Notes of the sync rules between two syncs, written completely or not at all. */
class SyncStateFile(context: Context, name: String) {
    private val file = AtomicFile(context.filesDir.resolve(name))

    fun read(): String? =
        try {
            file.readFully().decodeToString()
        } catch (_: FileNotFoundException) {
            null
        }

    fun write(text: String) {
        val stream = file.startWrite()
        try {
            stream.write(text.encodeToByteArray())
            file.finishWrite(stream)
        } finally {
            // Does nothing after a finished write.
            file.failWrite(stream)
        }
    }
}
