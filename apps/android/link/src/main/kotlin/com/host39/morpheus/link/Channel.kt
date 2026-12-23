package com.host39.morpheus.link

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Messages over a pair of streams. Each one is JSON in UTF-8 behind its length as four bytes.
 *
 * Sending is safe from several threads. Everything here blocks and fails with an [IOException],
 * after which the link has to be made again.
 */
class Channel(input: InputStream, private val output: OutputStream) {
    private val input = DataInputStream(input)

    @Synchronized
    fun send(message: Message) {
        val text = JSON.encodeToString(Message.serializer(), message).encodeToByteArray()
        check(text.size <= LARGEST_BYTES) { "A message is too long: ${text.size} bytes" }
        // In one piece, so that Bluetooth does not send two packets.
        output.write(
            ByteBuffer.allocate(Int.SIZE_BYTES + text.size).putInt(text.size).put(text).array(),
        )
        output.flush()
    }

    /** Waits for the next message. Returns null when the other side has closed the link. */
    fun receive(): Message? {
        val size =
            try {
                input.readInt()
            } catch (_: EOFException) {
                return null
            }
        if (size !in 0..LARGEST_BYTES) throw IOException("A message has a wrong length: $size")
        val text = ByteArray(size)
        input.readFully(text)
        return try {
            JSON.decodeFromString(Message.serializer(), text.decodeToString())
        } catch (error: SerializationException) {
            throw IOException("A message cannot be read", error)
        } catch (error: IllegalArgumentException) {
            throw IOException("A message cannot be read", error)
        }
    }

    private companion object {
        /** Far more than a batch needs. It keeps a broken sender from filling the memory. */
        const val LARGEST_BYTES = 256 * 1024

        val JSON = Json { encodeDefaults = false }
    }
}
