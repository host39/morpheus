package com.host39.morpheus

import android.media.AudioAttributes
import android.media.AudioManager
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.host39.morpheus.alarm.Alarm
import com.host39.morpheus.alarm.canScheduleExactly
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IdleAlarmTest {
    @Test
    fun deliversAnExactAlarmScheduledDuringForcedIdleWithTheScreenOff() = runBlocking {
        val app = Phone.app
        val power = app.getSystemService(PowerManager::class.java)
        val audio = app.getSystemService(AudioManager::class.java)
        val alarms = app.alarms
        assertTrue("The emulator must permit exact alarms", canScheduleExactly(app))
        Phone.allowNotifications()
        Phone.unlock()
        var savedAlarm: Alarm? = null

        try {
            runShell("dumpsys battery unplug")
            Phone.turnScreenOff()
            waitUntil { !power.isInteractive }

            // Android refuses deep idle if a nearby alarm clock is already scheduled.
            val forcedIdle = runShell("dumpsys deviceidle force-idle deep")
            assertEquals(forcedIdle, "IDLE", runShell("dumpsys deviceidle get deep"))
            waitUntil { power.isDeviceIdleMode }
            assertFalse(power.isInteractive)

            val scheduled = ZonedDateTime.now().plusSeconds(75).truncatedTo(ChronoUnit.MINUTES)
            val alarm = Alarm(time = scheduled.toLocalTime(), label = "Idle Test", riseSeconds = 0)
            savedAlarm = alarm
            alarms.save(alarm)

            // Android can leave idle before a nearby alarm clock fires.
            val ring =
                withTimeout(120_000L) {
                    checkNotNull(
                            alarms.state.first { it.current?.ring?.alarmId == alarm.id }.current,
                        )
                        .ring
                }
            assertEquals(scheduled.toInstant().toEpochMilli(), ring.scheduledAtMs)
            val lateMs = ring.startedAtMs - ring.scheduledAtMs
            assertTrue("The alarm started $lateMs ms after its scheduled time", lateMs in 0..5_000L)
            waitUntil {
                audio.activePlaybackConfigurations.any {
                    it.audioAttributes.usage == AudioAttributes.USAGE_ALARM
                }
            }
        } finally {
            try {
                savedAlarm?.let { alarm ->
                    alarms.state.value.rings
                        .filter { it.alarm.id == alarm.id }
                        .forEach { alarms.stop(it.ring) }
                    alarms.delete(alarm)
                }
            } finally {
                runShell("dumpsys deviceidle unforce")
                runShell("dumpsys battery reset")
                Phone.unlock()
            }
        }
    }

    private suspend fun waitUntil(holds: () -> Boolean) {
        withTimeout(15_000L) {
            while (!holds()) delay(50)
        }
    }

    private fun runShell(command: String): String {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val output = automation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use {
            it.readText().trim()
        }
    }
}
