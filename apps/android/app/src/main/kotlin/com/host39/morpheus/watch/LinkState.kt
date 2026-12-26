package com.host39.morpheus.watch

import com.host39.morpheus.link.Hello
import com.host39.morpheus.link.Moment
import com.host39.morpheus.link.WatchStatus
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** What the phone knows about the watch. */
data class LinkState(
    val connected: Boolean = false,
    /** Stays after the watch is gone. */
    val hello: Hello? = null,
    /** Null while the watch is not connected. */
    val status: WatchStatus? = null,
    val oldVersion: Boolean = false,
)

/** Waits up to [headStartMs] in total, so a late reply cannot extend the head start. */
internal suspend fun StateFlow<LinkState>.awaitPhoneFallback(
    moment: Moment,
    headStartMs: Long,
    answerMs: Long,
) {
    withTimeoutOrNull(headStartMs) {
        val reply =
            withTimeoutOrNull(answerMs) {
                first { !it.connected || it.status?.vibratesFor == moment }
            }
        if (reply?.connected == true) {
            first { !it.connected || it.status?.vibratesFor != moment }
        }
    }
}
