package com.host39.morpheus.recorder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.SystemClock
import com.host39.morpheus.bindings.MotionSample
import com.host39.morpheus.domain.NightEvent
import com.host39.morpheus.domain.NightEventKind
import kotlin.math.abs

/** Receives readings on the thread of the reader's handler, timed since the night began. */
interface SensorListener {
    fun onMotion(sample: MotionSample)

    /** [lux] is null while the sensor is covered. */
    fun onLight(atMs: Long, lux: Float?)

    fun onEvent(event: NightEvent)
}

/**
 * Reads the accelerometer, the light sensor and the signs of phone use.
 *
 * Works with the screen off only while the caller keeps the processor awake or accepts batches.
 *
 * @param intervalMs time between two accelerometer samples
 * @param batchMs how long the sensor may collect samples before it reports them
 */
class SensorReader(
    private val context: Context,
    private val clock: NightClock,
    private val handler: Handler,
    private val listener: SensorListener,
    private val intervalMs: Int = 100,
    private val batchMs: Int = 10_000,
) {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val light = sensors.getDefaultSensor(Sensor.TYPE_LIGHT)
    private val proximity = sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY)

    private var covered = false
    private var lastLux: Float? = null

    val hasMotion: Boolean
        get() = accelerometer != null

    val hasLight: Boolean
        get() = light != null

    /** Time of the newest accelerometer sample. */
    var lastMotionMs = 0L
        private set

    private val readings =
        object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val atMs = clock.elapsedMs(event.findMonotonicTime(batchMs))
                when (event.sensor.type) {
                    Sensor.TYPE_ACCELEROMETER -> {
                        lastMotionMs = maxOf(lastMotionMs, atMs)
                        val (x, y, z) = event.values
                        listener.onMotion(MotionSample(atMs, x, y, z))
                    }
                    Sensor.TYPE_LIGHT -> {
                        lastLux = event.values[0]
                        if (!covered) listener.onLight(atMs, lastLux)
                    }
                    Sensor.TYPE_PROXIMITY -> {
                        covered = event.values[0] < minOf(event.sensor.maximumRange, NEAR_CM)
                        listener.onLight(atMs, lastLux.takeUnless { covered })
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }

    private val phoneUse =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val kind = EVENTS[intent.action] ?: return
                listener.onEvent(NightEvent(clock.elapsedMs(), kind))
            }
        }

    fun start() {
        sensors.registerListener(
            readings,
            accelerometer,
            intervalMs * MICROSECONDS,
            batchMs * MICROSECONDS,
            handler,
        )
        sensors.registerListener(readings, light, SensorManager.SENSOR_DELAY_NORMAL, handler)
        sensors.registerListener(readings, proximity, SensorManager.SENSOR_DELAY_NORMAL, handler)
        val filter = IntentFilter().apply { EVENTS.keys.forEach(::addAction) }
        context.registerReceiver(phoneUse, filter, null, handler)
    }

    /** Asks for the samples that the sensor still holds. They arrive shortly after. */
    fun flush() {
        sensors.flush(readings)
    }

    fun stop() {
        sensors.unregisterListener(readings)
        context.unregisterReceiver(phoneUse)
    }

    private companion object {
        const val MICROSECONDS = 1000
        const val NEAR_CM = 5f

        val EVENTS =
            mapOf(
                Intent.ACTION_SCREEN_ON to NightEventKind.SCREEN_ON,
                Intent.ACTION_USER_PRESENT to NightEventKind.UNLOCKED,
                Intent.ACTION_POWER_CONNECTED to NightEventKind.CHARGER_CONNECTED,
                Intent.ACTION_POWER_DISCONNECTED to NightEventKind.CHARGER_DISCONNECTED,
            )
    }
}

/**
 * When a sample was taken, on the clock that counts since the start of the device. Some devices
 * stamp samples with another clock. The arrival time is then the best guess.
 *
 * @param batchMs how long the sensor may hold samples back
 */
fun SensorEvent.findMonotonicTime(batchMs: Int): Long {
    val stampedMs = timestamp / NANOSECONDS
    val nowMs = SystemClock.elapsedRealtime()
    return if (abs(nowMs - stampedMs) <= batchMs + LARGEST_DELAY_MS) stampedMs else nowMs
}

private const val NANOSECONDS = 1_000_000
private const val LARGEST_DELAY_MS = 60_000
