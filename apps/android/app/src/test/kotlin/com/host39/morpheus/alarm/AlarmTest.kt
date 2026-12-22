package com.host39.morpheus.alarm

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val BERLIN = ZoneId.of("Europe/Berlin")

class AlarmTest {
    private val alarm = Alarm(time = LocalTime.of(7, 0))
    private val weekly = alarm.copy(days = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY))

    @Test
    fun ringsOnceAtTheNextOccurrence() {
        assertEquals(at("2026-12-22T07:00"), alarm.findNext(at("2026-12-22T06:59")))
        assertEquals(at("2026-12-23T07:00"), alarm.findNext(at("2026-12-22T07:00")))
        assertNull(alarm.copy(enabled = false).findNext(at("2026-12-22T06:59")))
    }

    @Test
    fun ringsOnTheChosenDaysAndSkipsOne() {
        // A Tuesday.
        val now = at("2026-12-22T12:00")
        assertEquals(at("2026-12-23T07:00"), weekly.findNext(now))
        assertEquals(
            at("2026-12-28T07:00"),
            weekly.copy(skippedDay = LocalDate.of(2026, 12, 23)).findNext(now),
        )
        val tuesdays =
            alarm.copy(days = setOf(DayOfWeek.TUESDAY), skippedDay = LocalDate.of(2026, 12, 29))
        assertEquals(at("2027-01-05T07:00"), tuesdays.findNext(now))
    }

    @Test
    fun keepsTheClockTimeWhenTheClocksChange() {
        assertEquals(at("2027-03-28T07:00"), alarm.findNext(at("2027-03-27T07:00")))
        // 2:30 does not exist on this day.
        val inTheGap = alarm.copy(time = LocalTime.of(2, 30)).findNext(at("2027-03-27T12:00"))
        assertEquals(at("2027-03-28T03:30"), inTheGap)
        // 2:30 happens twice on this day.
        val first = alarm.copy(time = LocalTime.of(2, 30)).findNext(at("2027-10-30T12:00"))
        assertEquals("2027-10-31T00:30:00Z", first?.toInstant().toString())
        assertEquals(
            at("2027-11-01T02:30"),
            first?.let { alarm.copy(time = LocalTime.of(2, 30)).findNext(it) },
        )
    }

    @Test
    fun followsTheTimeZoneOfThePhone() {
        val tokyo = at("2026-12-22T12:00").withZoneSameInstant(ZoneId.of("Asia/Tokyo"))
        assertEquals("2026-12-22T22:00:00Z", alarm.findNext(tokyo)?.toInstant().toString())
    }

    @Test
    fun givesTasksThatStayTheSame() {
        for (difficulty in Difficulty.entries) {
            val problems = createProblems(difficulty, seed = 7)
            assertEquals(PROBLEM_COUNT, problems.size)
            assertEquals(problems, createProblems(difficulty, seed = 7))

            val tiles = createSequence(difficulty, seed = 7)
            assertEquals(tiles, createSequence(difficulty, seed = 7))
            assertTrue(tiles.zipWithNext().none { (first, second) -> first == second })
            assertTrue(tiles.all { it in 0..<TILE_COUNT })
        }
    }

    private fun at(time: String): ZonedDateTime = LocalDateTime.parse(time).atZone(BERLIN)
}
