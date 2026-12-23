package com.host39.morpheus.link

/** Whether a recording is paused, and for how long that has been so. */
data class Pause(
    val paused: Boolean,
    /** Null when it was never changed. */
    val ageMs: Long?,
) {
    /**
     * Whether this side has to do as the [other] one. Whoever changed it last wins, which also
     * holds when the two could not reach each other in between.
     */
    fun yieldsTo(other: Pause): Boolean =
        paused != other.paused && (other.ageMs ?: Long.MAX_VALUE) < (ageMs ?: Long.MAX_VALUE)
}
