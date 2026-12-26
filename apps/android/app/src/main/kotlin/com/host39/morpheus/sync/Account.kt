package com.host39.morpheus.sync

/** The account on a server that a library belongs to. */
data class Account(
    /** Without a path, for example `https://sleep.example.com`. */
    val server: String,
    val userId: String,
    val username: String,
    /** Secret, or null once the user has signed out or the session has ended. */
    val token: String?,
    /** UTC, or null before the first sync. */
    val lastSyncMs: Long? = null,
) {
    /** A moved server still has the same typed username and account id. */
    internal fun matchesMovedServer(typedUsername: String, signedInUserId: String): Boolean =
        userId == signedInUserId && username.equals(typedUsername.trim(), ignoreCase = true)
}
