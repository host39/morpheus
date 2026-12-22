package com.host39.morpheus.sync

import android.content.Context
import com.host39.morpheus.client.ClientException
import com.host39.morpheus.client.Conflict
import com.host39.morpheus.client.Session
import com.host39.morpheus.client.Status
import com.host39.morpheus.client.Welcome
import com.host39.morpheus.client.findStatus
import com.host39.morpheus.client.greet
import com.host39.morpheus.client.resolve
import com.host39.morpheus.client.signIn
import com.host39.morpheus.client.signOut
import com.host39.morpheus.client.signUp
import com.host39.morpheus.client.synchronize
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
                    if (isSignedIn() && status.waiting > 0u) SyncJob.request(context)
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
            val status = synchronize(PhoneStorage(library), HttpServer(account.server), token)
            library.account.save(account.copy(lastSyncMs = System.currentTimeMillis()))
            current.value = SyncState(status = status)
            true
        } catch (error: ClientException) {
            if (error is ClientException.SignedOut) library.account.save(account.copy(token = null))
            current.update { it.copy(running = false, problem = error.explain()) }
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

    fun greet(server: String): Welcome = greet(HttpServer(server))

    /**
     * Signs in, or creates an account with [signUp]. The data on the phone joins the first account.
     * Another account gets a library of its own. Returns what went wrong, or null.
     */
    fun signIn(server: String, username: String, password: String, signUp: SignUp?): String? =
        turn.withLock {
            explainFailure {
                val connection = HttpServer(server)
                val session =
                    if (signUp == null) signIn(connection, username, password)
                    else signUp(connection, username, password, signUp.setupToken)
                val library = findLibrary(server, session)
                if (library != libraries.current.value && isBusy(libraries.current.value)) {
                    signOut(connection, session.token)
                    return@explainFailure "Finish the night or the alarm that is running first."
                }
                val known = library.account.state.value
                // Without the notes about another server every record is compared again.
                library.account.save(
                    Account(
                        server,
                        session.userId,
                        session.username,
                        session.token,
                        known?.lastSyncMs,
                    ),
                )
                if (library != libraries.current.value) libraries.select(library)
                current.value = SyncState()
                startNow()
                null
            }
        }

    /** The nights and alarms stay on the phone. */
    fun signOut() {
        turn.withLock {
            val store = libraries.current.value.account
            val account = store.state.value ?: return
            val token = account.token ?: return
            store.save(account.copy(token = null))
            current.update { it.copy(problem = null) }
            // Without the server the session ends on its own later.
            explainFailure {
                signOut(HttpServer(account.server), token)
                null
            }
        }
    }

    private fun findLibrary(server: String, session: Session): Library {
        val library = libraries.current.value
        return libraries.find { it.userId == session.userId }
            // A server that was set up again gives the same person another id.
            ?: libraries.find { it.server == server && it.username == session.username }
            ?: library.takeIf { it.account.state.value == null }
            ?: libraries.create()
    }

    private fun isBusy(library: Library): Boolean =
        library.nights.findRunning() != null || library.alarms.state.value.rings.isNotEmpty()

    private fun isSignedIn(): Boolean = libraries.current.value.account.state.value?.token != null

    private fun refresh(): Status = turn.withLock {
        val status = findStatus(PhoneStorage(libraries.current.value))
        current.update { it.copy(status = status) }
        status
    }

    private companion object {
        /** Several changes in a row go into one upload. */
        const val SETTLE_MS = 2_000L
        val OLD_MS = MINUTES.toMillis(15)
    }
}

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
        is ClientException.Phone -> "The phone could not read or store its records: $reason"
    }
