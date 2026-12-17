package com.universalmt5.app.domain

import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/** Display formatting for prices, money and percentages. Pure functions — unit tested. */
object Formatters {
    fun price(value: Double, digits: Int): String = String.format(Locale.US, "%,.${digits.coerceIn(0, 8)}f", value)

    fun price(value: Double): String = when {
        value == 0.0 -> "—"
        value >= 1000 -> String.format(Locale.US, "%,.2f", value)
        value >= 100 -> String.format(Locale.US, "%,.3f", value)
        else -> String.format(Locale.US, "%,.5f", value)
    }

    fun money(amount: Double, currency: String = "USD", signed: Boolean = false): String {
        val body = String.format(Locale.US, "%,.2f", kotlin.math.abs(amount))
        val sign = when {
            signed && amount > 0 -> "+"
            amount < 0 -> "−"
            else -> ""
        }
        return "$sign$body ${currency.uppercase()}"
    }

    fun compactMoney(amount: Double, currency: String = "USD"): String {
        val abs = kotlin.math.abs(amount)
        val sign = if (amount < 0) "−" else ""
        val body = when {
            abs >= 1_000_000 -> String.format(Locale.US, "%.2fM", abs / 1_000_000)
            abs >= 10_000 -> String.format(Locale.US, "%.1fk", abs / 1_000)
            else -> String.format(Locale.US, "%,.2f", abs)
        }
        return "$sign$body ${currency.uppercase()}"
    }

    fun percent(value: Double, digits: Int = 2, signed: Boolean = false): String {
        val sign = if (signed && value > 0) "+" else ""
        return "$sign${String.format(Locale.US, "%.${digits}f", value)}%"
    }

    fun lots(value: Double): String = String.format(Locale.US, "%.2f", value)

    fun points(value: Double): String = String.format(Locale.US, "%,.0f", value)

    fun signed(value: Double, digits: Int): String {
        val sign = if (value > 0) "+" else if (value < 0) "−" else ""
        return sign + String.format(Locale.US, "%,.${digits}f", kotlin.math.abs(value))
    }

    private val outgoingZeros = Regex("\\.0+$")

    fun cleanDouble(value: Double): String {
        if (value == value.toLong().toDouble()) return value.toLong().toString()
        return value.toString().replace(outgoingZeros, "")
    }
}

/** ISO-8601 helpers for backend timestamps (e.g. 2026-12-17T08:15:30.123456Z or +00:00). */
object TimeFormat {
    private val timeOfDay: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val dateTime: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM HH:mm")

    fun parse(raw: String?): Instant? {
        if (raw.isNullOrBlank()) return null
        return try {
            Instant.parse(raw)
        } catch (_: DateTimeParseException) {
            try {
                java.time.OffsetDateTime.parse(raw).toInstant()
            } catch (_: DateTimeParseException) {
                null
            }
        }
    }

    fun relative(raw: String?, now: Instant = Instant.now()): String {
        val instant = parse(raw) ?: return "—"
        val d = Duration.between(instant, now)
        return when {
            d.isNegative -> "just now"
            d.seconds < 60 -> "${d.seconds}s ago"
            d.toMinutes() < 60 -> "${d.toMinutes()}m ago"
            d.toHours() < 24 -> "${d.toHours()}h ago"
            else -> "${d.toDays()}d ago"
        }
    }

    fun clock(raw: String?, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
        parse(raw)?.atZone(zone)?.format(timeOfDay) ?: "—"

    fun dateTime(raw: String?, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
        parse(raw)?.atZone(zone)?.format(dateTime) ?: "—"
}
