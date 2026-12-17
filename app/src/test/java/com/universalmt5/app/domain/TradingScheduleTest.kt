package com.universalmt5.app.domain

import com.universalmt5.app.data.model.ScheduleWindow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class TradingScheduleTest {

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int): ZonedDateTime =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, ZoneId.of("UTC"))

    @Test
    fun emptyScheduleAllowsTrading() {
        assertTrue(TradingSchedule.isWithin(emptyList(), "UTC", at(2026, 3, 2, 12, 0)))
    }

    @Test
    fun weekdayWindowMatches() {
        // 2026-03-02 is a Monday (ISO day 1)
        val window = listOf(ScheduleWindow(days = listOf(1, 2, 3, 4, 5), start = "08:00", end = "17:00"))
        assertTrue(TradingSchedule.isWithin(window, "UTC", at(2026, 3, 2, 12, 0)))
        assertFalse(TradingSchedule.isWithin(window, "UTC", at(2026, 3, 2, 18, 0)))
        assertFalse(TradingSchedule.isWithin(window, "UTC", at(2026, 3, 1, 12, 0))) // Sunday
    }

    @Test
    fun midnightCrossingWindowIncludesNextMorning() {
        val window = listOf(ScheduleWindow(days = listOf(1), start = "22:00", end = "06:00"))
        assertTrue(TradingSchedule.isWithin(window, "UTC", at(2026, 3, 2, 23, 0))) // Monday 23:00
        assertTrue(TradingSchedule.isWithin(window, "UTC", at(2026, 3, 3, 3, 0)))  // Tuesday 03:00 (continues from Monday)
        assertFalse(TradingSchedule.isWithin(window, "UTC", at(2026, 3, 3, 12, 0)))
    }

    @Test
    fun timezoneShiftsEvaluation() {
        // Sunday 06:30 UTC == Sunday 15:30 in Tokyo (UTC+9)
        val window = listOf(ScheduleWindow(days = listOf(7), start = "15:00", end = "16:00"))
        assertTrue(TradingSchedule.isWithin(window, "Asia/Tokyo", at(2026, 3, 1, 6, 30)))
        assertFalse(TradingSchedule.isWithin(window, "UTC", at(2026, 3, 1, 6, 30)))
    }

    @Test
    fun invalidZoneFallsBackToUtc() {
        val window = listOf(ScheduleWindow(days = listOf(1), start = "11:00", end = "13:00"))
        assertTrue(TradingSchedule.isWithin(window, "Not/AZone", at(2026, 3, 2, 12, 0)))
    }

    @Test
    fun dayLabels() {
        assertEquals("Mon Tue Fri", TradingSchedule.dayLabels(listOf(5, 1, 2)))
    }

    private fun assertEquals(expected: String, actual: String) = org.junit.Assert.assertEquals(expected, actual)
}
