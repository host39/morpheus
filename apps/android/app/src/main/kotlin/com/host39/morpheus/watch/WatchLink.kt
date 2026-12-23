package com.host39.morpheus.watch

import android.util.Log
import com.host39.morpheus.alarm.ActiveRing
import com.host39.morpheus.link.AlarmAction
import com.host39.morpheus.link.Channel
import com.host39.morpheus.link.Hello
import com.host39.morpheus.link.Message
import com.host39.morpheus.link.Moment
import com.host39.morpheus.link.PROTOCOL
import com.host39.morpheus.link.Readings
import com.host39.morpheus.link.RecordingState
import com.host39.morpheus.link.WatchStatus
import com.host39.morpheus.recording.NightService
import com.host39.morpheus.storage.Libraries
import com.host39.morpheus.storage.Library
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.TimeUnit.MINUTES
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What the phone knows about the watch. */
data class LinkState(
    val connected: Boolean = false,
    /** Stays after the watch is gone. */
    val hello: Hello? = null,
    /** Null while the watch is not connected. */
    val status: WatchStatus? = null,
    val oldVersion: Boolean = false,
)

/** Talks to the watch over whatever [serve] gets, which is Bluetooth outside of tests. */
class WatchLink(
    private val libraries: Libraries,
    private val settings: WatchSettings,
    private val createControl: (Library) -> NightControl,
    private val scope: CoroutineScope,
) {
    private class Connection(val channel: Channel, val socket: Closeable)

    private data class Delay(val moment: Moment, val soundsAtMs: Long)

    private val current = MutableStateFlow(LinkState())
    private val soundDelay = MutableStateFlow<Delay?>(null)
    @Volatile private var connection: Connection? = null

    val state: StateFlow<LinkState> = current.asStateFlow()

    /** Tells the watch about every change from now on. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        scope.launch {
            libraries.current
                .flatMapLatest { library ->
                    combine(
                        library.alarms.state,
                        library.nights.changes,
                        NightService.state,
                        settings.choice,
                        soundDelay,
                    ) { _, _, _, _, _ ->
                    }
                }
                .conflate()
                .collect { connection?.let(::sendState) }
        }
    }

    /** Works with one watch until it is gone. A newer connection ends an older one. */
    fun serve(channel: Channel, socket: Closeable) {
        val connection = Connection(channel, socket)
        synchronized(this) {
            this.connection?.socket?.closeQuietly()
            this.connection = connection
        }
        try {
            val hello = channel.receive() as? Hello ?: return
            val fits = hello.protocol == PROTOCOL
            update(connection) { LinkState(connected = fits, hello, oldVersion = !fits) }
            if (!fits) return
            sendState(connection)
            while (true) handle(connection, channel.receive() ?: break)
        } catch (error: IOException) {
            Log.i(TAG, "The watch is gone", error)
        } finally {
            socket.closeQuietly()
            update(connection) { it.copy(connected = false, status = null) }
            synchronized(this) { if (this.connection == connection) this.connection = null }
        }
    }

    fun disconnect() {
        connection?.socket?.closeQuietly()
    }

    /**
     * Returns when the phone has to sound for a ring. That is now, unless the user wants the watch
     * to go first and the watch says that it vibrates.
     */
    suspend fun awaitSound(active: ActiveRing) {
        if (settings.choice.value.alarm != WatchAlarm.FIRST || !state.value.connected) return
        val moment = active.ring.moment
        val delay = Delay(moment, System.currentTimeMillis() + HEAD_START_MS)
        soundDelay.value = delay
        try {
            withTimeoutOrNull(LONGEST_ANSWER_MS) {
                state.first { it.status?.vibratesFor == moment }
            } ?: return
            withTimeoutOrNull(HEAD_START_MS) {
                state.first { it.status?.vibratesFor != moment }
            }
        } finally {
            // The next ring may have begun to wait already.
            soundDelay.compareAndSet(delay, null)
        }
    }

    private fun handle(connection: Connection, message: Message) {
        val answer =
            when (message) {
                is WatchStatus -> {
                    update(connection) { it.copy(status = message) }
                    null
                }
                is RecordingState -> withDesk { it.receive(message) }
                is Readings -> withDesk { it.receive(message) }
                is AlarmAction -> {
                    withDesk { it.receive(message) }
                    null
                }
                else -> null
            }
        answer?.let(connection.channel::send)
        // The night is written before its service runs, and the watch has to hear of it at once.
        if (message is RecordingState) sendState(connection)
    }

    /** One at a time, so that an older state never arrives after a newer one. */
    private fun sendState(connection: Connection) {
        synchronized(connection) {
            if (!current.value.connected) return
            val message = withDesk { desk ->
                desk.describe(settings.choice.value.alarm) { active ->
                    soundDelay.value?.takeIf { it.moment == active.ring.moment }?.soundsAtMs
                }
            }
            try {
                connection.channel.send(message)
            } catch (_: IOException) {
                // The thread that receives notices it too.
                connection.socket.closeQuietly()
            }
        }
    }

    @Synchronized
    private fun <Result> withDesk(action: (WatchDesk) -> Result): Result {
        val library = libraries.current.value
        val control = createControl(library)
        return action(WatchDesk(library.nights, library.watch, library.alarms, control))
    }

    @Synchronized
    private fun update(connection: Connection, change: (LinkState) -> LinkState) {
        if (this.connection == connection) current.update(change)
    }

    private fun Closeable.closeQuietly() {
        try {
            close()
        } catch (_: IOException) {
            // It is of no use any more either way.
        }
    }

    companion object {
        private const val TAG = "WatchLink"

        /** How long the watch vibrates before the phone sounds. */
        val HEAD_START_MS = MINUTES.toMillis(1)

        /** A watch that does not say within this time that it vibrates may be dead. */
        private const val LONGEST_ANSWER_MS = 3_000L
    }
}
