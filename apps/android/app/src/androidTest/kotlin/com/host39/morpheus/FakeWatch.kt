package com.host39.morpheus

import com.host39.morpheus.link.Access
import com.host39.morpheus.link.Channel
import com.host39.morpheus.link.Hello
import com.host39.morpheus.link.Message
import com.host39.morpheus.link.PROTOCOL
import com.host39.morpheus.link.PhoneState
import com.host39.morpheus.link.Signals
import com.host39.morpheus.watch.WatchLink
import java.io.Closeable
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.concurrent.thread

private const val PIPE_BYTES = 1 shl 20

/** A watch at the other end of two pipes, because the emulator has no Bluetooth to one. */
class FakeWatch(link: WatchLink) : Closeable {
    private val toPhone = PipedOutputStream()
    private val fromPhone = PipedInputStream(PIPE_BYTES)
    private val phoneInput = PipedInputStream(toPhone, PIPE_BYTES)
    private val phoneOutput = PipedOutputStream(fromPhone)
    private val channel = Channel(fromPhone, toPhone)
    private val received = LinkedBlockingQueue<Message>()
    private val server =
        thread(isDaemon = true) {
            link.serve(Channel(phoneInput, phoneOutput)) {
                phoneInput.close()
                toPhone.close()
            }
        }

    init {
        thread(isDaemon = true) {
            try {
                while (true) received.put(channel.receive() ?: break)
            } catch (_: IOException) {
                // The test is over.
            }
        }
    }

    /** Says hello as a watch with every sensor that Morpheus records. */
    fun greet() {
        val signals = Signals(true, Access.AVAILABLE, beatIntervals = false, bloodOxygen = true)
        send(Hello(PROTOCOL, "Watch", signals))
        await<PhoneState>()
    }

    fun send(message: Message) = channel.send(message)

    inline fun <reified Kind : Message> await(fits: (Kind) -> Boolean = { true }): Kind {
        while (true) {
            val message = checkNotNull(poll()) { "The phone did not say what was expected" }
            if (message is Kind && fits(message)) return message
        }
    }

    fun poll(): Message? = received.poll(10, SECONDS)

    override fun close() {
        toPhone.close()
        server.join(5_000)
    }
}
