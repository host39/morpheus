package com.host39.morpheus.wear

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** What the wearer may allow. The names change between versions of Android. */
object Permissions {
    private const val HEART_RATE = "android.permission.health.READ_HEART_RATE"
    private const val HEALTH_IN_BACKGROUND =
        "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"

    private val heartRate =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) HEART_RATE
        else Manifest.permission.BODY_SENSORS

    /**
     * Lets the heart rate be measured in a night that the phone started. Null where the first
     * permission is enough.
     */
    val heartRateInBackground: String? =
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA -> HEALTH_IN_BACKGROUND
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                Manifest.permission.BODY_SENSORS_BACKGROUND
            else -> null
        }

    /** Everything that is asked for at the first start. */
    val first: List<String> = buildList {
        add(heartRate)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun hasHeartRate(context: Context): Boolean = context.has(heartRate)

    fun hasHeartRateInBackground(context: Context): Boolean =
        heartRateInBackground?.let { context.has(it) } ?: true

    /** Before Android 12 an app may use paired devices without asking. */
    fun hasBluetooth(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.has(Manifest.permission.BLUETOOTH_CONNECT)

    fun hasAll(context: Context): Boolean = first.all { context.has(it) }

    private fun Context.has(permission: String): Boolean =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
