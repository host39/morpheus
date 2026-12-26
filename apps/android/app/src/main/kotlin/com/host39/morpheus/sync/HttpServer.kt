package com.host39.morpheus.sync

import android.security.NetworkSecurityPolicy
import com.host39.morpheus.client.Answer
import com.host39.morpheus.client.Method
import com.host39.morpheus.client.Request
import com.host39.morpheus.client.Server
import com.host39.morpheus.client.Unreachable
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.util.concurrent.TimeUnit.SECONDS

/** The server at [address], which [readAddress] has checked. */
class HttpServer(private val address: String, private val devices: DeviceStore) : Server {
    override fun address(): String = address

    override fun loadDevice(username: String): String? = devices.read(address, username)

    override fun saveDevice(username: String, token: String) =
        devices.write(address, username, token)

    override fun send(request: Request): Answer =
        try {
            val connection = URL(address + request.path).openConnection() as HttpURLConnection
            try {
                connection.exchange(request)
            } finally {
                connection.disconnect()
            }
        } catch (error: IOException) {
            throw Unreachable.Failed(error.message ?: error.javaClass.simpleName)
        }

    private fun HttpURLConnection.exchange(request: Request): Answer {
        requestMethod =
            when (request.method) {
                Method.GET -> "GET"
                Method.POST -> "POST"
                Method.PATCH -> "PATCH"
                Method.PUT -> "PUT"
            }
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        useCaches = false
        // The secrets go to the address that the user typed and nowhere else.
        instanceFollowRedirects = false
        setRequestProperty("Accept", "application/json")
        request.token?.let { setRequestProperty("Authorization", "Bearer $it") }
        if (request.method != Method.GET) {
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setFixedLengthStreamingMode(request.body.size)
            outputStream.use { it.write(request.body) }
        }
        val status = responseCode
        val body = if (status < HttpURLConnection.HTTP_BAD_REQUEST) inputStream else errorStream
        return Answer(status.toUShort(), body?.use { it.readBytes() } ?: ByteArray(0))
    }

    private companion object {
        val CONNECT_TIMEOUT_MS = SECONDS.toMillis(15).toInt()
        val READ_TIMEOUT_MS = SECONDS.toMillis(60).toInt()
    }
}

/**
 * Turns what the user typed into the start of every address of the server. It gives null for text
 * that is no address, and for one without encryption.
 */
fun readAddress(
    text: String,
    allowsCleartext: (host: String) -> Boolean = {
        NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(it)
    },
): String? {
    val typed = text.trim()
    val uri =
        try {
            URI(if ("://" in typed) typed else "https://$typed")
        } catch (_: URISyntaxException) {
            return null
        }
    val host = uri.host ?: return null
    val scheme = uri.scheme.lowercase()
    if (scheme != "https" && !(scheme == "http" && allowsCleartext(host))) return null
    if (uri.userInfo != null || uri.query != null || uri.fragment != null) return null
    val port = if (uri.port >= 0) ":${uri.port}" else ""
    return "$scheme://${host.lowercase()}$port${uri.path.orEmpty().trimEnd('/')}"
}
