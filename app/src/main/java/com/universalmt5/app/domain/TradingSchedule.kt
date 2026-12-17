package com.universalmt5.app.domain

import com.universalmt5.app.data.model.ScheduleWindow
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Mirrors the backend's schedule evaluation so the UI can warn before an order is rejected. */
object TradingSchedule {
    fun isWithin(windows: List<ScheduleWindow>, zoneName: String, now: ZonedDateTime = ZonedDateTime.now(ZoneId.of("UTC"))): Boolean {
        if (windows.isEmpty()) return true
        val zone = runCatching { ZoneId.of(zoneName) }.getOrDefault(ZoneId.of("UTC"))
        val local: LocalDateTime = now.withZoneSameInstant(zone).toLocalDateTime()
        val minutes = local.hour * 60 + local.minute
        val iso = local.dayOfWeek.value // 1 = Monday .. 7 = Sunday
        val previous = if (iso == 1) 7 else iso - 1
        for (w in windows) {
            val start = minutesOf(w.start)
            val end = minutesOf(w.end)
            if (start <= end) {
                if (iso in w.days && minutes >= start && minutes < end) return true
            } else {
                if (iso in w.days && minutes >= start) return true
                if (previous in w.days && minutes < end) return true
            }
        }
        return false
    }

    fun nextWindowLabel(windows: List<ScheduleWindow>): String = windows.joinToString { "${it.start}–${it.end}" }

    private fun minutesOf(hhmm: String): Int {
        val parts = hhmm.split(":")
        return (parts.getOrNull(0)?.toIntOrNull() ?: 0) * 60 + (parts.getOrNull(1)?.toIntOrNull() ?: 0)
    }

    fun dayLabels(days: List<Int>): String = days.sorted().joinToString(" ") { d ->
        when (d) {
            1 -> "Mon"; 2 -> "Tue"; 3 -> "Wed"; 4 -> "Thu"; 5 -> "Fri"; 6 -> "Sat"; else -> "Sun"
        }
    }

    fun toIsoDay(day: DayOfWeek): Int = day.value
}
