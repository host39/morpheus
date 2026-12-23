package com.host39.morpheus.wear.recording

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import com.host39.morpheus.bindings.MotionSample
import com.host39.morpheus.link.Access
import com.host39.morpheus.link.Signals
import com.host39.morpheus.recorder.NightClock
import com.host39.morpheus.recorder.findMonotonicTime
import com.host39.morpheus.wear.Permissions

/** Receives readings on the thread of the reader's handler, timed since the recording began. */
interface WristListener {
    fun onMotion(sample: MotionSample)

    fun onHeartRate(atMs: Long, beats: Float)

    /** The watch was put on or taken off. */
    fun onWorn(atMs: Long, worn: Boolean)
}

/** The sensors of a watch, and which of them the app may use. */
class WristSensors(private val context: Context) {
    val manager: SensorManager = context.getSystemService(SensorManager::class.java)

    // The kind that wakes the watch lets it sleep between two batches.
    val accelerometer = findBatching(Sensor.TYPE_ACCELEROMETER)
    val heartRate = findBatching(Sensor.TYPE_HEART_RATE)
    val worn: Sensor? =
        manager.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT, true)
            ?: manager.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT)

    fun describe(): Signals =
        Signals(
            motion = accelerometer != null,
            heartRate =
                when {
                    // Android hides the sensor while it is not allowed.
                    !Permissions.hasHeartRate(context) -> Access.DENIED
                    heartRate == null -> Access.MISSING
                    else -> Access.AVAILABLE
                },
            beatIntervals = manager.getDefaultSensor(Sensor.TYPE_HEART_BEAT) != null,
            bloodOxygen =
                manager.getSensorList(Sensor.TYPE_ALL).any { sensor ->
                    // Android has no type for it, so every maker chooses a name.
                    OXYGEN.any { sensor.stringType.orEmpty().contains(it, ignoreCase = true) }
                },
        )

    private fun findBatching(type: Int): Sensor? =
        manager.getDefaultSensor(type, true) ?: manager.getDefaultSensor(type)

    private companion object {
        val OXYGEN = listOf("spo2", "oxygen", "oximet")
    }
}

/** Reads movement, heart rate and whether the watch is worn, in batches of a minute. */
class WristReader(
    private val sensors: WristSensors,
    private val clock: NightClock,
    private val handler: Handler,
    private val listener: WristListener,
) {
    val hasMotion: Boolean
        get() = sensors.accelerometer != null

    /** Without it the caller has to keep the processor awake. */
    val wakesTheWatch: Boolean
        get() = sensors.accelerometer?.isWakeUpSensor == true

    /** Time of the newest accelerometer sample. */
    var lastMotionMs = 0L
        private set

    /** Null while the watch has not said. */
    var worn: Boolean? = null
        private set

    private val readings =
        object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val atMs = clock.elapsedMs(event.findMonotonicTime(BATCH_MS))
                when (event.sensor.type) {
                    Sensor.TYPE_ACCELEROMETER -> {
                        lastMotionMs = maxOf(lastMotionMs, atMs)
                        val (x, y, z) = event.values
                        listener.onMotion(MotionSample(atMs, x, y, z))
                    }
                    Sensor.TYPE_HEART_RATE ->
                        // A loose watch still reports numbers, which mean nothing.
                        if (event.accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_LOW) {
                            listener.onHeartRate(atMs, event.values[0])
                        }
                    Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT -> {
                        val now = event.values[0] != 0f
                        // The first report only says how things are.
                        if (now != (worn ?: true)) listener.onWorn(atMs, now)
                        worn = now
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }

    fun start(withHeartRate: Boolean) {
        register(sensors.accelerometer, INTERVAL_MS, BATCH_MS)
        register(sensors.worn, INTERVAL_MS, batchMs = 0)
        if (withHeartRate) startHeartRate()
    }

    fun startHeartRate() = register(sensors.heartRate, HEART_RATE_INTERVAL_MS, BATCH_MS)

    fun stopHeartRate() {
        sensors.heartRate?.let { sensors.manager.unregisterListener(readings, it) }
    }

    /** Asks for the samples that the sensors still hold. They arrive shortly after. */
    fun flush() {
        sensors.manager.flush(readings)
    }

    fun stop() = sensors.manager.unregisterListener(readings)

    private fun register(sensor: Sensor?, intervalMs: Int, batchMs: Int) {
        sensor ?: return
        sensors.manager.registerListener(
            readings,
            sensor,
            intervalMs * MICROSECONDS,
            batchMs * MICROSECONDS,
            handler,
        )
    }

    companion object {
        const val BATCH_MS = 60_000
        private const val INTERVAL_MS = 100
        private const val HEART_RATE_INTERVAL_MS = 1_000
        private const val MICROSECONDS = 1_000
    }
}
