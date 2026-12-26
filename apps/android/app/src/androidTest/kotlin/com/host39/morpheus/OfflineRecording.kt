package com.host39.morpheus

import android.Manifest
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/** Enforces the offline fixture when the dedicated AOSP run selects it. */
internal fun withOfflineRecording(record: (offline: Boolean) -> Unit) {
    val offline = InstrumentationRegistry.getArguments().getString("morpheusOfflineRecording")
    if (offline != "true") {
        record(false)
        return
    }

    val app = Phone.app
    val connectivity = app.getSystemService(ConnectivityManager::class.java)
    val ready = runBlocking {
        withTimeoutOrNull(15_000L) {
            while (connectivity.activeNetwork != null) delay(50)
            true
        }
    }
    assertTrue("The test phone must have no active network", ready == true)
    val networkAppeared = AtomicBoolean(false)
    val monitor =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                networkAppeared.set(true)
            }
        }
    connectivity.registerDefaultNetworkCallback(monitor)
    try {
        assertNull(app.watch.settings.choice.value.address)
        assertFalse(app.watch.link.state.value.connected)
        assertNotEquals(
            PackageManager.PERMISSION_GRANTED,
            app.checkSelfPermission(Manifest.permission.RECORD_AUDIO),
        )
        assertNull(connectivity.activeNetwork)
        record(true)
        assertNull(connectivity.activeNetwork)
        assertFalse("A default network became available during recording", networkAppeared.get())
        assertFalse(app.watch.link.state.value.connected)
    } finally {
        connectivity.unregisterNetworkCallback(monitor)
    }
}
