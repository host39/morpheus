package com.host39.morpheus.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressTest {
    @Test
    fun acceptsWhatPeopleType() {
        val expected = "https://sleep.example.com"
        assertEquals(expected, read("sleep.example.com"))
        assertEquals(expected, read(" https://Sleep.Example.com/ "))
        assertEquals("$expected:8443/morpheus", read("sleep.example.com:8443/morpheus/"))
    }

    @Test
    fun refusesAnAddressWithoutEncryption() {
        assertNull(read("http://sleep.example.com"))
        assertEquals("http://localhost:3000", read("http://localhost:3000"))
    }

    @Test
    fun refusesWhatIsNoAddress() {
        for (text in listOf("", "my server", "ftp://sleep.example.com", "https://", "a.com?b=c")) {
            assertNull(text, read(text))
        }
        assertNull(read("https://sleep.example.com@evil.example.com"))
    }

    private fun read(text: String): String? = readAddress(text) { host -> host == "localhost" }
}
