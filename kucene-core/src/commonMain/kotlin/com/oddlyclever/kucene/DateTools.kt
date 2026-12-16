package com.oddlyclever.kucene

/**
 * Pure-Kotlin UTC timestamp conversion and truncation utilities for lexicographic indexing and
 * range/prefix search, matching Apache Lucene's `org.apache.lucene.document.DateTools`.
 *
 * JVM-only `java.util.Date` wrappers (`dateToString`, `stringToDate`) are intentionally omitted
 * in pure Kotlin Multiplatform code in favor of epoch-millisecond [timeToString] and [stringToTime].
 */
public object DateTools {
    private const val MILLIS_PER_SECOND: Long = 1_000L
    private const val MILLIS_PER_MINUTE: Long = 60_000L
    private const val MILLIS_PER_HOUR: Long = 3_600_000L
    private const val MILLIS_PER_DAY: Long = 86_400_000L

    /** Time granularity used when encoding or rounding timestamps. */
    public enum class Resolution(
        /** Character length of formatted UTC date strings at this granularity. */
        public val formatLength: Int,
    ) {
        /** Year granularity (`yyyy`). */
        YEAR(4),

        /** Month granularity (`yyyyMM`). */
        MONTH(6),

        /** Day granularity (`yyyyMMdd`). */
        DAY(8),

        /** Hour granularity (`yyyyMMddHH`). */
        HOUR(10),

        /** Minute granularity (`yyyyMMddHHmm`). */
        MINUTE(12),

        /** Second granularity (`yyyyMMddHHmmss`). */
        SECOND(14),

        /** Millisecond granularity (`yyyyMMddHHmmssSSS`). */
        MILLISECOND(17),
        ;

        override fun toString(): String = name.lowercase()
    }

    /**
     * Rounds [timeMillis] (milliseconds since `1970-01-01T00:00:00Z`) down to [resolution] in UTC,
     * matching Lucene's `DateTools.round(long, Resolution)`.
     */
    public fun round(timeMillis: Long, resolution: Resolution): Long {
        if (resolution == Resolution.MILLISECOND) return timeMillis
        val days = floorDiv(timeMillis, MILLIS_PER_DAY)
        return when (resolution) {
            Resolution.SECOND -> floorDiv(timeMillis, MILLIS_PER_SECOND) * MILLIS_PER_SECOND
            Resolution.MINUTE -> floorDiv(timeMillis, MILLIS_PER_MINUTE) * MILLIS_PER_MINUTE
            Resolution.HOUR -> floorDiv(timeMillis, MILLIS_PER_HOUR) * MILLIS_PER_HOUR
            Resolution.DAY -> days * MILLIS_PER_DAY
            Resolution.MONTH -> {
                val (year, month, _) = civilFromDays(days)
                daysFromCivil(year, month, 1) * MILLIS_PER_DAY
            }
            Resolution.YEAR -> {
                val (year, _, _) = civilFromDays(days)
                daysFromCivil(year, 1, 1) * MILLIS_PER_DAY
            }
            Resolution.MILLISECOND -> timeMillis
        }
    }

    /**
     * Converts [timeMillis] to a UTC string truncated to [resolution] (`yyyyMMddHHmmssSSS` prefix)
     * that sorts identically in lexicographical and chronological order, matching Lucene's
     * `DateTools.timeToString`.
     */
    public fun timeToString(timeMillis: Long, resolution: Resolution): String {
        val rounded = round(timeMillis, resolution)
        val days = floorDiv(rounded, MILLIS_PER_DAY)
        val remDay = (rounded - days * MILLIS_PER_DAY).toInt()
        val (year, month, day) = civilFromDays(days)
        require(year in 0..9999) { "Year out of 4-digit range: $year" }
        val hour = remDay / MILLIS_PER_HOUR.toInt()
        val remHour = remDay % MILLIS_PER_HOUR.toInt()
        val minute = remHour / MILLIS_PER_MINUTE.toInt()
        val remMin = remHour % MILLIS_PER_MINUTE.toInt()
        val second = remMin / MILLIS_PER_SECOND.toInt()
        val millis = remMin % MILLIS_PER_SECOND.toInt()
        val full = buildString(17) {
            append(year.toString().padStart(4, '0'))
            append(month.toString().padStart(2, '0'))
            append(day.toString().padStart(2, '0'))
            append(hour.toString().padStart(2, '0'))
            append(minute.toString().padStart(2, '0'))
            append(second.toString().padStart(2, '0'))
            append(millis.toString().padStart(3, '0'))
        }
        return full.substring(0, resolution.formatLength)
    }

    /**
     * Parses a UTC date string produced by [timeToString] back to epoch milliseconds, throwing
     * [IllegalArgumentException] if [dateString] does not match any [Resolution] format.
     */
    public fun stringToTime(dateString: String): Long {
        val len = dateString.length
        val validLength = Resolution.entries.any { it.formatLength == len }
        require(validLength && dateString.all { it in '0'..'9' }) {
            "Input is not a valid date string: $dateString"
        }
        val year = dateString.substring(0, 4).toInt()
        val month = if (len >= 6) dateString.substring(4, 6).toInt() else 1
        val day = if (len >= 8) dateString.substring(6, 8).toInt() else 1
        val hour = if (len >= 10) dateString.substring(8, 10).toInt() else 0
        val minute = if (len >= 12) dateString.substring(10, 12).toInt() else 0
        val second = if (len >= 14) dateString.substring(12, 14).toInt() else 0
        val millis = if (len >= 17) dateString.substring(14, 17).toInt() else 0

        require(month in 1..12) { "Input is not a valid date string: $dateString" }
        require(day in 1..daysInMonth(year, month)) { "Input is not a valid date string: $dateString" }
        require(hour in 0..23 && minute in 0..59 && second in 0..59 && millis in 0..999) {
            "Input is not a valid date string: $dateString"
        }

        val days = daysFromCivil(year, month, day)
        return days * MILLIS_PER_DAY +
            hour * MILLIS_PER_HOUR +
            minute * MILLIS_PER_MINUTE +
            second * MILLIS_PER_SECOND +
            millis
    }

    private fun floorDiv(a: Long, b: Long): Long {
        var q = a / b
        if ((a xor b) < 0L && q * b != a) q--
        return q
    }

    private fun isLeapYear(year: Int): Boolean =
        (year % 4 == 0) && (year % 100 != 0 || year % 400 == 0)

    private fun daysInMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if (isLeapYear(year)) 29 else 28
        else -> 0
    }

    private fun civilFromDays(daysSinceEpoch: Long): Triple<Int, Int, Int> {
        val z = daysSinceEpoch + 719_468L
        val era = (if (z >= 0L) z else z - 146_096L) / 146_097L
        val doe = z - era * 146_097L
        val yoe = (doe - doe / 1_460L + doe / 36_524L - doe / 146_096L) / 365L
        val y = yoe + era * 400L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val d = doy - (153L * mp + 2L) / 5L + 1L
        val m = mp + if (mp < 10L) 3L else -9L
        val year = (y + if (m <= 2L) 1L else 0L).toInt()
        return Triple(year, m.toInt(), d.toInt())
    }

    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        var y = year.toLong()
        if (month <= 2) y -= 1L
        val era = (if (y >= 0L) y else y - 399L) / 400L
        val yoe = y - era * 400L
        val doy = (153L * (month.toLong() + if (month > 2) -3L else 9L) + 2L) / 5L + day.toLong() - 1L
        val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
        return era * 146_097L + doe - 719_468L
    }
}
