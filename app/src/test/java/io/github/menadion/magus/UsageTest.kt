package io.github.menadion.magus

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

// The quiet count of location updates per day (see Usage).
class UsageTest {
    private fun at(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun aDayTurnsOverAtMidnightPacificNotAtUtcOrLocalMidnight() {
        // Winter: Pacific is 8 hours behind UTC.
        assertEquals("20261230", Usage.dayOf(at("2026-12-31T07:59:59Z")))
        assertEquals("20261231", Usage.dayOf(at("2026-12-31T08:00:00Z")))
        // Summer: 7 hours behind.
        assertEquals("20260630", Usage.dayOf(at("2026-07-01T06:59:59Z")))
        assertEquals("20260701", Usage.dayOf(at("2026-07-01T07:00:00Z")))
    }

    @Test
    fun everyUpdateCountsAndTheMapsOwnAreCountedApartToo() {
        val now = at("2026-12-31T12:00:00Z")
        var days = emptyList<UsageDay>()
        days = Usage.add(days, now, fromMap = false)
        days = Usage.add(days, now, fromMap = true)
        days = Usage.add(days, now, fromMap = false)
        assertEquals(listOf(UsageDay("20261231", sent = 3, fromMap = 1)), days)
    }

    @Test
    fun aNewDayStartsFromOneAndKeepsTheDayBefore() {
        val before = Usage.add(emptyList(), at("2026-12-31T07:59:00Z"), fromMap = true)
        val after = Usage.add(before, at("2026-12-31T08:01:00Z"), fromMap = false)
        assertEquals(
            listOf(UsageDay("20261230", sent = 1, fromMap = 1), UsageDay("20261231", sent = 1, fromMap = 0)),
            after,
        )
    }

    @Test
    fun onlyTheNewestFourteenDaysAreKept() {
        var days = emptyList<UsageDay>()
        for (d in 1..20) days = Usage.add(days, at("2026-12-%02dT12:00:00Z".format(d)), fromMap = false)
        assertEquals(14, days.size)
        assertEquals("20261207", days.first().day)
        assertEquals("20261220", days.last().day)
    }

    @Test
    fun aClockSetBackAddsToItsOwnDayAndKeepsTheOrder() {
        var days = Usage.add(emptyList(), at("2026-12-30T12:00:00Z"), fromMap = false)
        days = Usage.add(days, at("2026-12-31T12:00:00Z"), fromMap = false)
        days = Usage.add(days, at("2026-12-30T13:00:00Z"), fromMap = false)
        assertEquals(
            listOf(UsageDay("20261230", sent = 2, fromMap = 0), UsageDay("20261231", sent = 1, fromMap = 0)),
            days,
        )
    }

    @Test
    fun whatIsSentReadsBackTheSame() {
        val days = listOf(UsageDay("20261230", 288, 0), UsageDay("20261231", 640, 410))
        assertEquals("v1:20261230,288,0;20261231,640,410", Usage.encode(days))
        assertEquals(days, Usage.decode(Usage.encode(days)))
    }

    @Test
    fun nothingSavedOrSomethingUnreadableStartsTheCountOver() {
        assertEquals(emptyList<UsageDay>(), Usage.decode(null))
        assertEquals(emptyList<UsageDay>(), Usage.decode(""))
        assertEquals(emptyList<UsageDay>(), Usage.decode("v2:20261231,1,1"))
        assertEquals(emptyList<UsageDay>(), Usage.decode("v1:20261231,one,1"))
        assertEquals(emptyList<UsageDay>(), Usage.decode("v1:20261231,1"))
    }
}
