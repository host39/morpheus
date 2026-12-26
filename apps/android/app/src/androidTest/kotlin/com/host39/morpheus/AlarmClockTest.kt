package com.host39.morpheus

import android.app.AlarmManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.host39.morpheus.alarm.Alarm
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AlarmClockTest {
    @Test
    fun schedulesTheNextAlarmClock() {
        val app = Phone.app
        Phone.allowNotifications()
        val manager = app.getSystemService(AlarmManager::class.java)
        val rebootAtMs = InstrumentationRegistry.getArguments().getString("bootAlarmAtMs")
        val scheduled =
            rebootAtMs?.let { Instant.ofEpochMilli(it.toLong()) }
                ?: Instant.now().plusSeconds(180).truncatedTo(ChronoUnit.MINUTES)
        val time = scheduled.atZone(ZoneId.systemDefault()).toLocalTime()
        val alarm = Alarm(time = time, label = "Morning", riseSeconds = 0)
        try {
            app.alarms.save(alarm)
            val next = checkNotNull(manager.nextAlarmClock)
            assertEquals(app.packageName, next.showIntent?.creatorPackage)
            assertEquals(scheduled.toEpochMilli(), next.triggerTime)
        } finally {
            // The reboot check needs the alarm to outlive the instrumentation process.
            if (rebootAtMs == null) app.alarms.delete(alarm)
        }
    }
}
