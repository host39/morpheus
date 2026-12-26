package com.host39.morpheus

import android.os.Build.VERSION_CODES
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.host39.morpheus.alarm.checkExactAlarms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BedtimeCheckTest {
    @Test
    fun showsTheInexactAlarmRiskAndRecoveryOnAndroid12And12L() {
        for (sdk in listOf(VERSION_CODES.S, VERSION_CODES.S_V2)) {
            val denied = checkNotNull(checkExactAlarms(Phone.app, sdk) { false })
            assertFalse(denied.passed)
            assertTrue(denied.detail.contains("be missed"))
            assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, denied.fix.action)
            assertEquals("package:${Phone.app.packageName}", denied.fix.dataString)

            val allowed = checkNotNull(checkExactAlarms(Phone.app, sdk) { true })
            assertTrue(allowed.passed)
            assertEquals("Allowed", allowed.detail)
        }
    }

    @Test
    fun onlyChecksVersionsWithTheExactAlarmSwitch() {
        for (sdk in
            listOf(VERSION_CODES.R, VERSION_CODES.TIRAMISU, VERSION_CODES.UPSIDE_DOWN_CAKE)) {
            assertNull(checkExactAlarms(Phone.app, sdk) { error("No exact alarm switch") })
        }
    }
}
