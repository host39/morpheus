package com.host39.morpheus.wear

import android.Manifest
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.link.Access
import com.host39.morpheus.wear.recording.WristSensors
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HeartRatePermissionTest {
    @Test
    fun deniedHeartRateIsReportedEvenWhenTheSensorIsMissing() {
        val allowedSensors = WristSensors(contextWithHeartRate(PackageManager.PERMISSION_GRANTED))
        val allowed = allowedSensors.describe()
        assertEquals(allowedSensors.accelerometer != null, allowed.motion)
        assertEquals(
            if (allowedSensors.heartRate == null) Access.MISSING else Access.AVAILABLE,
            allowed.heartRate,
        )

        val denied = WristSensors(contextWithHeartRate(PackageManager.PERMISSION_DENIED)).describe()
        assertEquals(allowed.copy(heartRate = Access.DENIED), denied)
    }

    /** Keeps Android's sensor inventory and changes only the heart-rate permission response. */
    private fun contextWithHeartRate(result: Int): ContextWrapper {
        val permissionName =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                "android.permission.health.READ_HEART_RATE"
            } else {
                Manifest.permission.BODY_SENSORS
            }
        return object : ContextWrapper(Wrist.app) {
            override fun checkSelfPermission(permission: String): Int =
                if (permission == permissionName) result else super.checkSelfPermission(permission)
        }
    }
}
