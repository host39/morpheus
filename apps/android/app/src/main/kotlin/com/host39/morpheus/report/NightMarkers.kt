package com.host39.morpheus.report

import com.host39.morpheus.alarm.Ring

internal enum class NightMarkerKind(val label: String, val symbol: String) {
    BEDTIME("Bedtime", "■"),
    SLEEP_START("Sleep Start", "▲"),
    AWAKENING("Awakening", "●"),
    ALARM("Alarm Rang", "◆"),
    FINAL_WAKE("Final Wake", "▼"),
}

/** A moment in milliseconds since the recording started. */
internal data class NightMarker(val atMs: Long, val kind: NightMarkerKind)

internal fun findNightMarkers(
    axis: LongRange,
    recordingStartedAtMs: Long,
    fellAsleepMs: Long?,
    wokeUpMs: Long?,
    awakeningStartsMs: List<Long>,
    rings: List<Ring>,
): List<NightMarker> {
    if (axis.first >= axis.last) return emptyList()
    return buildList {
            add(NightMarker(axis.first, NightMarkerKind.BEDTIME))
            fellAsleepMs?.let { add(NightMarker(it, NightMarkerKind.SLEEP_START)) }
            awakeningStartsMs.forEach { add(NightMarker(it, NightMarkerKind.AWAKENING)) }
            rings.forEach {
                add(NightMarker(it.startedAtMs - recordingStartedAtMs, NightMarkerKind.ALARM))
            }
            wokeUpMs?.let { add(NightMarker(it, NightMarkerKind.FINAL_WAKE)) }
        }
        // A final wake can be exactly on the axis's end. Events outside the graph have no marker.
        .filter { it.atMs in axis }
        .sortedWith(compareBy(NightMarker::atMs, NightMarker::kind))
}
