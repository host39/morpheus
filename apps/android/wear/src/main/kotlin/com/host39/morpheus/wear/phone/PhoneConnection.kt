package com.host39.morpheus.wear.phone

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import com.host39.morpheus.link.Channel
import com.host39.morpheus.link.Message
import com.host39.morpheus.link.SERVICE
import com.host39.morpheus.wear.Memory
import com.host39.morpheus.wear.Permissions
import java.io.IOException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit.MILLISECONDS
import kotlin.concurrent.thread

/** Hears from the connection on a thread of its own. */
interface ConnectionListener {
    fun onConnected(channel: Channel)

    fun onMessage(message: Message)

    fun onDisconnected()
}

interface Connection {
    /** Tries again at once instead of after a pause. */
    fun retry()

    fun close()
}

/**
 * Looks for Morpheus on the paired phone and stays connected, over classic Bluetooth and without
 * any service in between.
 */
class PhoneConnection(
    private val context: Context,
    private val listener: ConnectionListener,
    private val memory: Memory,
) : Connection {
    private val adapter: BluetoothAdapter?
        get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    @Volatile private var open = true
    @Volatile private var socket: BluetoothSocket? = null
    private val nudge = Semaphore(0)

    private val whenBluetoothChanges =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = retry()
        }

    init {
        val changes =
            IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                // The phone is back in reach.
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            }
        context.registerReceiver(whenBluetoothChanges, changes)
        thread(name = "phone") { run() }
    }

    override fun retry() = nudge.release()

    override fun close() {
        open = false
        context.unregisterReceiver(whenBluetoothChanges)
        socket?.closeQuietly()
        retry()
    }

    private fun run() {
        var failures = 0
        while (open) {
            val connected = listPhones().any(::talk)
            failures = if (connected) 0 else failures + 1
            if (!open) return
            // Every search costs power, so a phone that stays away is looked for less often.
            val pauseMs = PAUSES_MS[failures.coerceAtMost(PAUSES_MS.lastIndex)]
            nudge.tryAcquire(pauseMs, MILLISECONDS)
            nudge.drainPermits()
        }
    }

    /** Paired devices, the one that answered last first and phones before anything else. */
    @SuppressLint("MissingPermission")
    private fun listPhones(): List<BluetoothDevice> {
        if (!Permissions.hasBluetooth(context) || adapter?.isEnabled != true) return emptyList()
        val last = memory.phone
        return adapter
            ?.bondedDevices
            .orEmpty()
            .sortedWith(
                compareBy(
                    { it.address != last },
                    { it.bluetoothClass?.majorDeviceClass != BluetoothClass.Device.Major.PHONE },
                ),
            )
    }

    /** Returns false when Morpheus does not answer there. */
    @SuppressLint("MissingPermission")
    private fun talk(device: BluetoothDevice): Boolean {
        val socket =
            try {
                device.createRfcommSocketToServiceRecord(SERVICE)
            } catch (error: IOException) {
                Log.i(TAG, "No link to the phone", error)
                return false
            }
        this.socket = socket
        var connected = false
        try {
            if (!open) return false
            socket.connect()
            connected = true
            memory.phone = device.address
            val channel = Channel(socket.inputStream, socket.outputStream)
            listener.onConnected(channel)
            while (true) listener.onMessage(channel.receive() ?: break)
        } catch (error: IOException) {
            Log.i(TAG, "The phone is gone", error)
        } finally {
            socket.closeQuietly()
            if (connected) listener.onDisconnected()
        }
        return connected
    }

    private fun BluetoothSocket.closeQuietly() {
        try {
            close()
        } catch (_: IOException) {
            // It is of no use any more either way.
        }
    }

    private companion object {
        const val TAG = "PhoneConnection"
        val PAUSES_MS = longArrayOf(2_000, 10_000, 30_000, 60_000, 300_000)
    }
}
