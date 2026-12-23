package com.host39.morpheus.watch

import android.annotation.SuppressLint
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi

/**
 * Android keeps the app running while this service is bound, which is as long as the watch is near.
 * The link itself is started by the application.
 */
@RequiresApi(Build.VERSION_CODES.S)
class WatchCompanionService : CompanionDeviceService() {
    @Deprecated("Android 13 has another one, which calls this one")
    override fun onDeviceAppeared(address: String) = Unit

    @Deprecated("Android 13 has another one, which calls this one")
    override fun onDeviceDisappeared(address: String) = Unit
}

/** Asks Android to treat the watch as a companion, so that it reaches a closed app. */
class WatchCompanion(private val context: Context) {
    private val manager: CompanionDeviceManager?
        get() =
            context.getSystemService(CompanionDeviceManager::class.java).takeIf {
                context.packageManager.hasSystemFeature(
                    PackageManager.FEATURE_COMPANION_DEVICE_SETUP,
                )
            }

    @Suppress("DEPRECATION")
    fun isKnown(address: String): Boolean =
        manager?.associations.orEmpty().any { it.equals(address, ignoreCase = true) }

    /** Lets the user confirm the watch. Without it the watch works while the app is open. */
    fun request(address: String, onAsk: (IntentSender) -> Unit) {
        val request =
            AssociationRequest.Builder()
                .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(address).build())
                .setSingleDevice(true)
                .build()
        val callback =
            object : CompanionDeviceManager.Callback() {
                @Deprecated("Android 13 calls another one, which calls this one")
                override fun onDeviceFound(sender: IntentSender) = onAsk(sender)

                override fun onFailure(error: CharSequence?) {
                    Log.w("WatchCompanion", "The watch is not a companion: $error")
                }
            }
        @Suppress("DEPRECATION") manager?.associate(request, callback, null)
    }

    /** Has Android start the app whenever the watch is near. */
    @SuppressLint("MissingPermission")
    fun observe(address: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !isKnown(address)) return
        try {
            @Suppress("DEPRECATION") manager?.startObservingDevicePresence(address)
        } catch (error: RuntimeException) {
            // Some phones have the service and still refuse it.
            Log.w("WatchCompanion", "Android does not watch for the device", error)
        }
    }

    fun forget(address: String) {
        if (isKnown(address)) @Suppress("DEPRECATION") manager?.disassociate(address)
    }
}
