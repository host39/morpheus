package com.host39.morpheus

import com.host39.morpheus.domain.Epoch
import com.host39.morpheus.domain.FinishedEpochs
import com.host39.morpheus.domain.HeardSound
import com.host39.morpheus.domain.Movement
import com.host39.morpheus.domain.NightEvent
import com.host39.morpheus.domain.NightEventKind
import com.host39.morpheus.domain.NoiseLevel
import com.host39.morpheus.domain.SoundKind
import com.host39.morpheus.night.NightStore
import com.host39.morpheus.recorder.NightClock
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

private const val EPOCHS_PER_MINUTE = 2
private const val MINUTE_MS = 60_000L

/** Part of a night in which the sleeper turns every [turning] minutes, or null without readings. */
private data class Phase(val minutes: Int, val turning: Int?)

private val NIGHT =
    listOf(
        Phase(20, 1),
        Phase(40, 8),
        Phase(50, 60),
        Phase(45, 7),
        Phase(40, 50),
        Phase(60, 6),
        Phase(10, 1),
        Phase(45, 9),
        Phase(25, null),
        Phase(120, 7),
        Phase(8, 1),
    )

/** Stores a made up night of about 7h 45m and returns its id. */
fun NightStore.addSampleNight(daysAgo: Long, startMinute: Int = 10): String {
    val random = Random(daysAgo)
    val startedAtMs =
        LocalDate.now()
            .minusDays(daysAgo)
            .atTime(23, startMinute)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
    val id = startNight(NightClock(startedAtMs, startElapsedMs = 0, bootCount = 0), nap = false)
    val epochs = NIGHT.flatMap { phase ->
        List(phase.minutes * EPOCHS_PER_MINUTE) { index ->
            phase.turning?.let { turning ->
                val turns = index % (turning * EPOCHS_PER_MINUTE) == 0 || turning == 1
                val mean = if (turns) 0.2f + random.nextFloat() * 0.3f else 0.01f
                Movement(mean, peak = mean * 2)
            }
        }
    }
    val dawn = epochs.size * 3 / 4
    val finished =
        FinishedEpochs(
            epochs =
                epochs.mapIndexed { index, movement ->
                    val lux =
                        when {
                            movement == null -> null
                            index < 12 -> 35f
                            index < dawn -> 0.3f
                            else -> (index - dawn) * 0.6f
                        }
                    // The snoring that is listed below, and a room that is never quite silent.
                    val snoring = index in 200..250
                    val level = -68f + random.nextFloat() * 3 + if (snoring) 22f else 0f
                    Epoch(
                        movement,
                        wrist = null,
                        heartRate = null,
                        lux,
                        movement?.let { NoiseLevel(level, level + 6) },
                    )
                },
            sounds =
                List(300) {
                    HeardSound(100 * MINUTE_MS + it * 5_000L, SoundKind.SNORING, 82u)
                } +
                    HeardSound(200 * MINUTE_MS, SoundKind.COUGHING, 55u) +
                    HeardSound(300 * MINUTE_MS, SoundKind.NOISE, 0u),
            events = listOf(NightEvent(5 * MINUTE_MS, NightEventKind.UNLOCKED)),
        )
    appendEpochs(id, 0, finished)
    finishNight(id, epochs.size * MINUTE_MS / EPOCHS_PER_MINUTE)
    return id
}
