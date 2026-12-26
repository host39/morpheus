package com.host39.morpheus.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountTest {
    private val saved = Account("https://sleep.example.com", "4321", "sleeper", token = null)

    @Test
    fun anAccountAtANewAddressStillMatchesByNameAndId() {
        assertTrue(saved.matchesMovedServer(" Sleeper ", "4321"))
    }

    @Test
    fun aDifferentNameWithTheSameIdLeavesTheStoredLibraryAlone() {
        assertFalse(saved.matchesMovedServer("another-user", "4321"))
        assertFalse(saved.matchesMovedServer("sleeper", "1234"))
    }
}
