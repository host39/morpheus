package com.host39.morpheus.report

import com.host39.morpheus.alarm.Ring
import org.junit.Assert.assertEquals
import org.junit.Test

class NightMarkersTest {
    private val recordingStart = 1_800_000_000_000L

    @Test
    fun ordersCorrectedSleepTimesAndTheActualAlarmTime() {
        val markers =
            findNightMarkers(
                axis = -60_000L..300_000L,
                recordingStartedAtMs = recordingStart,
                fellAsleepMs = 0,
                wokeUpMs = 290_000,
                awakeningStartsMs = listOf(160_000, 30_000),
                rings = listOf(ring(startedMs = 91_500, scheduledMs = 150_000)),
            )

        assertEquals(
            listOf(
                NightMarker(-60_000, NightMarkerKind.BEDTIME),
                NightMarker(0, NightMarkerKind.SLEEP_START),
                NightMarker(30_000, NightMarkerKind.AWAKENING),
                NightMarker(91_500, NightMarkerKind.ALARM),
                NightMarker(160_000, NightMarkerKind.AWAKENING),
                NightMarker(290_000, NightMarkerKind.FINAL_WAKE),
            ),
            markers,
        )
    }

    @Test
    fun keepsAxisEdgesAndLeavesOutEventsOutsideTheCorrectedNight() {
        val markers =
            findNightMarkers(
                axis = 60_000L..120_000L,
                recordingStartedAtMs = recordingStart,
                fellAsleepMs = 59_999,
                wokeUpMs = 120_000,
                awakeningStartsMs = listOf(59_999, 60_000, 120_001),
                rings =
                    listOf(
                        ring(120_001, 90_000),
                        ring(120_000, 150_000),
                        ring(59_999, 90_000),
                    ),
            )

        assertEquals(
            listOf(
                NightMarker(60_000, NightMarkerKind.BEDTIME),
                NightMarker(60_000, NightMarkerKind.AWAKENING),
                NightMarker(120_000, NightMarkerKind.ALARM),
                NightMarker(120_000, NightMarkerKind.FINAL_WAKE),
            ),
            markers,
        )
    }

    @Test
    fun skipsMarkersWhenThereIsNoAxis() {
        assertEquals(
            emptyList<NightMarker>(),
            findNightMarkers(0L..0L, recordingStart, 0, 0, listOf(0), listOf(ring(0, 0))),
        )
    }

    private fun ring(startedMs: Long, scheduledMs: Long) =
        Ring(
            alarmId = "alarm",
            scheduledAtMs = recordingStart + scheduledMs,
            startedAtMs = recordingStart + startedMs,
        )
}
