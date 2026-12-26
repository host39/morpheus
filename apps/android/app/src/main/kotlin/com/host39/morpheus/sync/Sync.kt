package com.host39.morpheus.sync

import android.content.Context
import com.host39.morpheus.client.ClientException
import com.host39.morpheus.client.Conflict
import com.host39.morpheus.client.Encryption
import com.host39.morpheus.client.NewWays
import com.host39.morpheus.client.Phone
import com.host39.morpheus.client.Secret
import com.host39.morpheus.client.Server
import com.host39.morpheus.client.Session
import com.host39.morpheus.client.Status
import com.host39.morpheus.client.Way
import com.host39.morpheus.client.Welcome
import com.host39.morpheus.client.addWay
import com.host39.morpheus.client.allowServer
import com.host39.morpheus.client.findStatus
import com.host39.morpheus.client.greet
import com.host39.morpheus.client.listWays
import com.host39.morpheus.client.lock
import com.host39.morpheus.client.onlyMyDevices
import com.host39.morpheus.client.rememberMovedVault
import com.host39.morpheus.client.removeWay
import com.host39.morpheus.client.repairServerCopy
import com.host39.morpheus.client.replaceKey
import com.host39.morpheus.client.resolve
import com.host39.morpheus.client.signIn
import com.host39.morpheus.client.signOut
import com.host39.morpheus.client.signUp
import com.host39.morpheus.client.synchronize
import com.host39.morpheus.client.unlock
import com.host39.morpheus.client.unlockWithSession
import com.host39.morpheus.storage.Libraries
import com.host39.morpheus.storage.Library
import java.util.concurrent.TimeUnit.MINUTES
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the settings show about the library in use. */
data class SyncState(
    val running: Boolean = false,
    /** Null until the phone was compared for the first time. */
    val status: Status? = null,
    /** Why the last sync failed, in words for the user. */
    val problem: String? = null,
)

/** Creates an account instead of using one that exists. */
data class SignUp(
    /** Only the first account of a server needs it. */
    val setupToken: String?,
)

/**
 * Keeps the library in use and its server the same. Nothing else in the app waits for it. Methods
 * without `suspend` or a flow block, so call them off the main thread.
 */
class Sync(private val context: Context, private val libraries: Libraries) {
    // One thing at a time may work with a library and its server.
    private val turn = ReentrantLock()
    private val devices = DeviceStore(context)
    private val current = MutableStateFlow(SyncState())
    private val started = AtomicBoolean()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val state: StateFlow<SyncState> = current.asStateFlow()

    /** Uploads every change soon after it was made. The phone has to be unlocked. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        if (!started.compareAndSet(false, true)) return
        SyncJob.repeat(context)
        scope.launch {
            libraries.current
                .flatMapLatest { library ->
                    combine(
                        library.nights.changes,
                        library.alarms.state,
                        library.settings.preferences,
                        library.account.state,
                    ) { _, _, _, _ ->
                    }
                }
                .collectLatest {
                    delay(SETTLE_MS)
                    val status = refresh()
                    if (
                        isSignedIn() && status != null && status.waiting > 0u && !status.needsUser
                    ) {
                        SyncJob.request(context)
                    }
                }
        }
    }

    /** The user looks at the app and expects what other devices have changed. */
    fun startIfOld() {
        val lastSyncMs = libraries.current.value.account.state.value?.lastSyncMs ?: 0
        if (isSignedIn() && System.currentTimeMillis() - lastSyncMs > OLD_MS) startNow()
    }

    fun startNow() {
        scope.launch { synchronize() }
    }

    /** Returns false when another try later may work. */
    fun synchronize(): Boolean = turn.withLock {
        val library = libraries.current.value
        val account = library.account.state.value ?: return true
        val token = account.token ?: return true
        current.update { it.copy(running = true) }
        try {
            val status = synchronize(PhoneStorage(library), connect(account.server), token)
            library.account.save(account.copy(lastSyncMs = System.currentTimeMillis()))
            current.value = SyncState(status = status)
            true
        } catch (error: ClientException) {
            if (error is ClientException.SignedOut) {
                endLocalSession(library, account)
            }
            val status = runCatching { findStatus(PhoneStorage(library)) }.getOrNull()
            current.value = SyncState(status = status, problem = error.explain())
            error !is ClientException.Unreachable
        }
    }

    /** Ends a conflict as the user decided. Returns what is in the way, or null. */
    fun decide(conflict: Conflict, keepsHere: Boolean): String? = turn.withLock {
        val phone = PhoneStorage(libraries.current.value)
        val problem = explainFailure {
            if (resolve(phone, conflict.kind, conflict.id, keepsHere)) null
            else "This alarm goes off right now. Try again when it is over."
        }
        refresh()
        startNow()
        problem
    }

    /** Replaces the key, optionally taking away the server's access. */
    fun rotateKey(password: String, ways: NewWays, closeToServer: Boolean): String? =
        withAccount { phone, server, account, token ->
            val username = account.username
            if (closeToServer) onlyMyDevices(phone, server, token, username, password, ways)
            else replaceKey(phone, server, token, username, password, ways)
        }

    fun allowServer(): String? = withAccount { phone, server, _, token ->
        allowServer(phone, server, token)
    }

    fun repairServerCopy(): String? = withAccount { phone, server, _, token ->
        repairServerCopy(phone, server, token)
        synchronize(phone, server, token)
    }

    /** Gives this phone the key and fetches what it lacks. Returns what went wrong, or null. */
    fun unlock(secret: Secret): String? = withAccount { phone, server, _, token ->
        unlock(phone, server, token, secret)
        synchronize(phone, server, token)
    }

    /** Ways to unlock the account. Throws a [ClientException]. */
    fun listWays(): List<Way> = changeWays { _, server, token -> listWays(server, token) }

    /** Returns the ways that there are from now on. Throws a [ClientException]. */
    fun addWay(secret: Secret): List<Way> = changeWays { phone, server, token ->
        addWay(phone, server, token, secret)
    }

    /** Returns the ways that are left. Throws a [ClientException]. */
    fun removeWay(way: Way): List<Way> = changeWays { phone, server, token ->
        removeWay(phone, server, token, way.id)
    }

    private fun changeWays(change: (Phone, Server, token: String) -> List<Way>): List<Way> =
        turn.withLock {
            val library = libraries.current.value
            val account = library.account.state.value
            val token = account?.token ?: throw ClientException.SignedOut()
            try {
                change(PhoneStorage(library), connect(account.server), token)
            } catch (error: ClientException.SignedOut) {
                endLocalSession(library, account)
                throw error
            }
        }

    private fun withAccount(action: (Phone, Server, Account, token: String) -> Status): String? =
        turn.withLock {
            val library = libraries.current.value
            val account = library.account.state.value
            val problem = explainFailure {
                val token = account?.token ?: throw ClientException.SignedOut()
                try {
                    action(PhoneStorage(library), connect(account.server), account, token)
                } catch (error: ClientException.SignedOut) {
                    endLocalSession(library, account)
                    throw error
                }
                library.account.save(account.copy(lastSyncMs = System.currentTimeMillis()))
                current.value = SyncState()
                null
            }
            refresh()
            problem
        }

    fun greet(server: String): Welcome = greet(connect(server))

    /**
     * Signs in, or creates an account with [signUp]. The data on the phone joins the first account.
     * Another account gets a library of its own. Returns what went wrong, or null.
     */
    fun signIn(server: String, username: String, password: String, signUp: SignUp?): String? =
        turn.withLock {
            explainFailure {
                val connection = connect(server)
                val session =
                    if (signUp == null) signIn(connection, username, password)
                    else signUp(connection, username, password, signUp.setupToken)
                val library = findLibrary(server, username.trim(), session)
                if (library != libraries.current.value && isBusy(libraries.current.value)) {
                    signOut(connection, session.token)
                    return@explainFailure "Finish the night or the alarm that is running first."
                }
                val known = library.account.state.value
                if (known != null && known.server != server) {
                    rememberMovedVault(PhoneStorage(library), known.server, server, username.trim())
                }
                library.account.save(
                    Account(
                        server,
                        session.userId,
                        username.trim(),
                        session.token,
                        known?.lastSyncMs,
                    ),
                )
                if (library != libraries.current.value) libraries.select(library)
                // Otherwise the settings ask for another way to unlock.
                explainFailure {
                    unlockWithSession(PhoneStorage(library), connection, session)
                    null
                }
                current.value = SyncState()
                startNow()
                null
            }
        }

    /** The nights and alarms stay on the phone, but not the key of an encrypted account. */
    fun signOut() {
        turn.withLock {
            val library = libraries.current.value
            val store = library.account
            val account = store.state.value ?: return
            val token = account.token ?: return
            endLocalSession(library, account)
            current.update { it.copy(problem = null) }
            // Without the server the session ends on its own later.
            explainFailure {
                signOut(connect(account.server), token)
                null
            }
        }
    }

    private fun endLocalSession(library: Library, account: Account) {
        library.account.save(account.copy(token = null))
        explainFailure {
            lock(PhoneStorage(library))
            null
        }
    }

    private fun connect(server: String) = HttpServer(server, devices)

    private fun findLibrary(server: String, username: String, session: Session): Library {
        val library = libraries.current.value
        // The name first, because the server chooses the id. One that was set up again, or that
        // lies, gives the same person another id.
        return libraries.find {
            it.server == server && it.username.equals(username, ignoreCase = true)
        }
            // A moved server still has the same account name and id.
            ?: libraries.find {
                it.userId == session.userId && it.username.equals(username, ignoreCase = true)
            }
            ?: library.takeIf { it.account.state.value == null }
            ?: libraries.create()
    }

    private fun isBusy(library: Library): Boolean =
        library.nights.findRunning() != null || library.alarms.state.value.rings.isNotEmpty()

    private fun isSignedIn(): Boolean = libraries.current.value.account.state.value?.token != null

    private fun refresh(): Status? = turn.withLock {
        try {
            val status = findStatus(PhoneStorage(libraries.current.value))
            current.update { it.copy(status = status) }
            status
        } catch (error: ClientException) {
            current.update { it.copy(status = null, problem = error.explain()) }
            null
        }
    }

    private companion object {
        /** Several changes in a row go into one upload. */
        const val SETTLE_MS = 2_000L
        val OLD_MS = MINUTES.toMillis(15)
    }
}

/** Nothing is sent until the user unlocks an account that the server cannot open. */
private val Status.needsUser: Boolean
    get() = encryption == Encryption.LOCKED

private fun explainFailure(action: () -> String?): String? =
    try {
        action()
    } catch (error: ClientException) {
        error.explain()
    }

fun ClientException.explain(): String =
    when (this) {
        is ClientException.Unreachable -> "The server cannot be reached: $reason"
        is ClientException.SignedOut -> "The session has ended. Sign in again."
        is ClientException.Refused -> reason
        is ClientException.NotUnderstood ->
            "What answers there is not a Morpheus server that this app knows."
        is ClientException.Untrusted -> reason
        is ClientException.Changing ->
            "Another device is changing the encryption of this account. Try again later."
        is ClientException.Phone -> "The phone could not read or store its records: $reason"
    }
