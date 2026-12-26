package com.host39.morpheus.wear

import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import com.host39.morpheus.link.Channel
import com.host39.morpheus.link.Message
import com.host39.morpheus.wear.phone.Connection
import com.host39.morpheus.wear.phone.ConnectionListener
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.concurrent.thread

/** Controls the watch around the app. */
object Wrist {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    val app: WearApplication
        get() = instrumentation.targetContext.applicationContext as WearApplication

    fun allow(permissions: List<String>) = permissions.forEach {
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, it)
    }

    fun battery(command: String) {
        instrumentation.uiAutomation.executeShellCommand("cmd battery $command").use {
            val output = FileInputStream(it.fileDescriptor).bufferedReader().readText()
            check(output.isBlank()) { output }
        }
    }

    /** Gradle copies the pictures to the computer, so that a person can look at them. */
    fun takeScreenshot(name: String) {
        val folder =
            InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        // The picture shows the screen, which is a few frames behind the app.
        instrumentation.uiAutomation.waitForIdle(300, 5_000)
        val picture = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(folder).mkdirs()
        File(folder, "$name.png").outputStream().use {
            picture.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}

/** A phone at the other end of a pipe, because the emulator has no Bluetooth to a phone. */
class FakePhone(private val listener: ConnectionListener) : Connection {
    private val received = LinkedBlockingQueue<Message>()

    override fun retry() = Unit

    override fun close() = Unit

    fun connect() {
        val pipe = PipedInputStream(PIPE_BYTES)
        val fromWatch = Channel(pipe, OutputStream.nullOutputStream())
        val nothing = ByteArrayInputStream(ByteArray(0))
        thread(isDaemon = true) {
            try {
                while (true) received.put(fromWatch.receive() ?: break)
            } catch (_: java.io.IOException) {
                // The test is over.
            }
        }
        listener.onConnected(Channel(nothing, PipedOutputStream(pipe)))
    }

    fun disconnect() = listener.onDisconnected()

    fun send(message: Message) = listener.onMessage(message)

    /** Waits for a message that [fits] and forgets the ones before it. */
    fun await(seconds: Long = 10, fits: (Message) -> Boolean): Message {
        val endNs = System.nanoTime() + SECONDS.toNanos(seconds)
        while (true) {
            val leftNs = endNs - System.nanoTime()
            val message =
                received.poll(leftNs, java.util.concurrent.TimeUnit.NANOSECONDS)
                    ?: throw AssertionError("The watch did not say what was expected")
            if (fits(message)) return message
        }
    }

    private companion object {
        const val PIPE_BYTES = 1 shl 20
    }
}
