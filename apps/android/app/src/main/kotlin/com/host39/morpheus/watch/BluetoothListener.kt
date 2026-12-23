package com.host39.morpheus.watch

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.host39.morpheus.link.Channel
import com.host39.morpheus.link.SERVICE
import java.io.IOException
import kotlin.concurrent.thread

/**
 * Waits for the watch over classic Bluetooth, without any service in between. Android encrypts the
 * link with the keys of the pairing, and every device but the chosen one is turned away.
 */
class BluetoothListener(private val context: Context, private val link: WatchLink) {
    private val adapter: BluetoothAdapter?
        get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    private var address: String? = null
    private var server: BluetoothServerSocket? = null

    init {
        val whenBluetoothChanges =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = listen(address)
            }
        context.registerReceiver(
            whenBluetoothChanges,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
        )
    }

    /** Devices that are paired with this phone, watches first. */
    @SuppressLint("MissingPermission")
    fun listPaired(): List<WatchChoice> {
        if (!isAllowed(context)) return emptyList()
        return adapter
            ?.bondedDevices
            .orEmpty()
            .sortedWith(compareBy({ !it.isWatch() }, { it.name.orEmpty() }))
            .map { WatchChoice(it.address, it.name ?: it.address) }
    }

    /** Waits for the device with this [address] only. Null turns the listener off. */
    @Synchronized
    fun listen(address: String?) {
        if (address != this.address) link.disconnect()
        this.address = address
        val isOpen = server != null
        if (address != null && adapter?.isEnabled == true && isAllowed(context)) {
            if (!isOpen) open()
        } else {
            server?.close()
            server = null
        }
    }

    @SuppressLint("MissingPermission")
    private fun open() {
        val server =
            try {
                adapter?.listenUsingRfcommWithServiceRecord("Morpheus", SERVICE) ?: return
            } catch (error: IOException) {
                // Bluetooth says when it is back.
                Log.w(TAG, "Bluetooth is not ready", error)
                return
            }
        this.server = server
        thread(name = "watch-listener") {
            try {
                while (true) accept(server.accept())
            } catch (error: IOException) {
                Log.i(TAG, "Stopped listening", error)
            }
            synchronized(this) { if (this.server == server) this.server = null }
        }
    }

    private fun accept(socket: BluetoothSocket) {
        if (socket.remoteDevice.address != synchronized(this) { address }) {
            socket.close()
            return
        }
        // In a thread of its own, so that the watch can come back while a lost link still hangs.
        thread(name = "watch") {
            link.serve(Channel(socket.inputStream, socket.outputStream), socket)
        }
    }

    @SuppressLint("MissingPermission")
    private fun BluetoothDevice.isWatch(): Boolean =
        bluetoothClass?.majorDeviceClass == android.bluetooth.BluetoothClass.Device.Major.WEARABLE

    companion object {
        private const val TAG = "BluetoothListener"

        /** Before Android 12 an app may use paired devices without asking. */
        fun isAllowed(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
                    PackageManager.PERMISSION_GRANTED
    }
}
