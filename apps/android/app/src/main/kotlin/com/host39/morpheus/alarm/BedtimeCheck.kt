package com.host39.morpheus.alarm

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.net.toUri

/** One setting of the phone that alarms or tracking depend on. */
data class BedtimeCheck(
    val title: String,
    val passed: Boolean,
    val detail: String,
    /** Opens the place in the Android settings that fixes it. */
    val fix: Intent,
)

fun runBedtimeChecks(context: Context): List<BedtimeCheck> {
    val notifications = context.getSystemService(NotificationManager::class.java)
    return listOfNotNull(
        checkExactAlarms(context),
        checkNotifications(context, notifications),
        checkFullScreen(context, notifications),
        checkVolume(context),
        checkDoNotDisturb(notifications),
        checkBattery(context),
    )
}

internal fun checkExactAlarms(
    context: Context,
    sdk: Int = Build.VERSION.SDK_INT,
    hasExactAccess: () -> Boolean = { canScheduleExactly(context) },
): BedtimeCheck? {
    // Only Android 12 and 12L have this switch for Morpheus.
    if (sdk !in Build.VERSION_CODES.S..Build.VERSION_CODES.S_V2) return null
    val passed = hasExactAccess()
    return BedtimeCheck(
        "Exact Alarm Access",
        passed,
        if (passed) "Allowed" else "Alarms may ring late or be missed while Morpheus is closed.",
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, context.packageAddress()),
    )
}

private fun checkNotifications(context: Context, manager: NotificationManager): BedtimeCheck {
    val passed = manager.areNotificationsEnabled()
    return BedtimeCheck(
        "Notifications",
        passed,
        if (passed) "Allowed" else "The alarm sounds, but its screen cannot open by itself.",
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
    )
}

private fun checkFullScreen(context: Context, manager: NotificationManager): BedtimeCheck? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
    val passed = manager.canUseFullScreenIntent()
    return BedtimeCheck(
        "Full-Screen Alarm",
        passed,
        if (passed) "Allowed"
        else "The alarm may only show as a notification while the phone is locked.",
        Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, context.packageAddress()),
    )
}

private fun checkVolume(context: Context): BedtimeCheck {
    val audio = context.getSystemService(AudioManager::class.java)
    val percent =
        audio.getStreamVolume(AudioManager.STREAM_ALARM) * 100 /
            audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
    val passed = percent >= QUIET_PERCENT
    return BedtimeCheck(
        "Alarm Volume",
        passed,
        if (passed) "$percent%" else "$percent% may be too quiet to wake you.",
        Intent(Settings.ACTION_SOUND_SETTINGS),
    )
}

private fun checkDoNotDisturb(manager: NotificationManager): BedtimeCheck {
    val filter = manager.currentInterruptionFilter
    val alarmsAreMuted =
        filter == NotificationManager.INTERRUPTION_FILTER_NONE ||
            filter == NotificationManager.INTERRUPTION_FILTER_PRIORITY &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                manager.consolidatedNotificationPolicy.priorityCategories and
                    NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS == 0
    return BedtimeCheck(
        "Do Not Disturb",
        !alarmsAreMuted,
        when {
            alarmsAreMuted -> "It is on and mutes alarms."
            filter == NotificationManager.INTERRUPTION_FILTER_ALL -> "Off"
            else -> "On · Alarms Allowed"
        },
        Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS),
    )
}

/** Some phones stop apps at night unless the user lifts the battery limit. */
private fun checkBattery(context: Context): BedtimeCheck {
    val passed =
        context
            .getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(context.packageName)
    return BedtimeCheck(
        "Battery",
        passed,
        if (passed) "Unrestricted" else "The phone may stop tracking at night. Alarms still ring.",
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
    )
}

private fun Context.packageAddress() = "package:$packageName".toUri()

private const val QUIET_PERCENT = 30
