package com.oddlyclever.kucene.spatial.prefix.tree

/**
 * Resolution levels supported by [DateRangePrefixTree], ordered from coarsest to finest.
 */
public enum class DateLevel(public val treeLevel: Int) {
    /** Whole million-year bucket (level 1). */
    MILLION_YEARS(1),

    /** Thousand-year bucket (level 2). */
    THOUSAND_YEARS(2),

    /** Single calendar year (level 3). */
    YEAR(3),

    /** Month within a year (level 4). */
    MONTH(4),

    /** Day of month (level 5). */
    DAY(5),

    /** Hour of day (level 6). */
    HOUR(6),

    /** Minute of hour (level 7). */
    MINUTE(7),

    /** Second of minute (level 8). */
    SECOND(8),

    /** Millisecond of second (level 9). */
    MILLISECOND(9),
}

/**
 * Pure-Kotlin UTC proleptic-Gregorian timestamp with explicit [precision], used as the domain date
 * type for [DateRangePrefixTree] across all KMP targets.
 */
public data class UtcDateTime(
    public val year: Int,
    public val month: Int = 1,
    public val day: Int = 1,
    public val hour: Int = 0,
    public val minute: Int = 0,
    public val second: Int = 0,
    public val millis: Int = 0,
    public val precision: DateLevel = DateLevel.MILLISECOND,
) : Comparable<UtcDateTime> {
    init {
        require(month in 1..12) { "month $month out of 1..12" }
        val maxDays = DateRangePrefixTree.daysInMonth(year, month)
        require(day in 1..maxDays) { "day $day out of 1..$maxDays for $year-$month" }
        require(hour in 0..23) { "hour $hour out of 0..23" }
        require(minute in 0..59) { "minute $minute out of 0..59" }
        require(second in 0..59) { "second $second out of 0..59" }
        require(millis in 0..999) { "millis $millis out of 0..999" }
    }

    /** Formats this timestamp as an ISO-8601 UTC string truncated at [precision]. */
    public fun toIsoString(): String = buildString {
        if (year < 0) {
            append('-')
            append((-year).toString().padStart(4, '0'))
        } else {
            append(year.toString().padStart(4, '0'))
        }
        if (precision == DateLevel.YEAR) return@buildString
        append('-').append(month.toString().padStart(2, '0'))
        if (precision == DateLevel.MONTH) return@buildString
        append('-').append(day.toString().padStart(2, '0'))
        if (precision == DateLevel.DAY) return@buildString
        append('T').append(hour.toString().padStart(2, '0'))
        append(':').append(minute.toString().padStart(2, '0'))
        if (precision == DateLevel.MINUTE) {
            append('Z')
            return@buildString
        }
        append(':').append(second.toString().padStart(2, '0'))
        if (precision == DateLevel.MILLISECOND && millis != 0) {
            append('.').append(millis.toString().padStart(3, '0'))
        }
        append('Z')
    }

    /** Converts this timestamp to epoch milliseconds in UTC. */
    public fun toEpochMillis(): Long {
        val days = daysSinceEpoch(year, month, day)
        return ((days * 86400L + hour * 3600L + minute * 60L + second) * 1000L) + millis
    }

    override fun compareTo(other: UtcDateTime): Int =
        compareValuesBy(this, other, { it.year }, { it.month }, { it.day }, { it.hour }, { it.minute }, { it.second }, { it.millis })

    public companion object {
        /** Parses an ISO-8601 date/time string such as `2020`, `2020-05`, `2020-05-15T12:30:00Z`. */
        public fun parse(raw: String): UtcDateTime {
            val s = raw.trim().removeSuffix("Z")
            val tIdx = s.indexOf('T')
            val datePart = if (tIdx >= 0) s.substring(0, tIdx) else s
            val negative = datePart.startsWith('-')
            val unsignedDate = if (negative) datePart.substring(1) else datePart
            val dParts = unsignedDate.split('-')
            require(dParts.size in 1..3) { "Invalid ISO date: $raw" }
            val rawYear = dParts[0].toInt()
            val year = if (negative) -rawYear else rawYear
            val month = if (dParts.size >= 2) dParts[1].toInt() else 1
            val day = if (dParts.size >= 3) dParts[2].toInt() else 1

            if (tIdx < 0) {
                val prec = when (dParts.size) {
                    1 -> DateLevel.YEAR
                    2 -> DateLevel.MONTH
                    else -> DateLevel.DAY
                }
                return UtcDateTime(year, month, day, precision = prec)
            }

            val timePart = s.substring(tIdx + 1)
            val dotIdx = timePart.indexOf('.')
            val hmsPart = if (dotIdx >= 0) timePart.substring(0, dotIdx) else timePart
            val msStr = if (dotIdx >= 0) timePart.substring(dotIdx + 1) else null
            val tParts = hmsPart.split(':')
            require(tParts.size in 1..3) { "Invalid ISO time: $raw" }
            val hour = tParts[0].toInt()
            val minute = if (tParts.size >= 2) tParts[1].toInt() else 0
            val second = if (tParts.size >= 3) tParts[2].toInt() else 0
            val millis = msStr?.padEnd(3, '0')?.take(3)?.toInt() ?: 0
            val prec = when {
                msStr != null -> DateLevel.MILLISECOND
                tParts.size == 3 -> DateLevel.SECOND
                tParts.size == 2 -> DateLevel.MINUTE
                else -> DateLevel.HOUR
            }
            return UtcDateTime(year, month, day, hour, minute, second, millis, prec)
        }

        private fun daysSinceEpoch(year: Int, month: Int, day: Int): Long {
            var y = year.toLong()
            val m = month.toLong()
            if (m <= 2L) y -= 1L
            val era = if (y >= 0L) y / 400L else (y - 399L) / 400L
            val yoe = y - era * 400L
            val doy = (153L * (m + (if (m > 2L) -3L else 9L)) + 2L) / 5L + day - 1L
            val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
            return era * 146097L + doe - 719468L
        }
    }
}

/**
 * Hierarchical calendar prefix tree organizing timestamps across million-year, millennium, year,
 * month, day, hour, minute, second, and millisecond levels, matching Apache Lucene's
 * `org.apache.lucene.spatial.prefix.tree.DateRangePrefixTree`.
 */
public open class DateRangePrefixTree : NumberRangePrefixTree(
    intArrayOf(
        NUM_MYEARS,
        1000,
        1000,
        12,
        31,
        24,
        60,
        60,
        1000,
    ),
) {
    override fun getNumSubCells(lv: UnitNRShape): Int {
        if (lv.getLevel() == DateLevel.MONTH.treeLevel) {
            val yearAdj = lv.getValAtLevel(1) * 1_000_000 + lv.getValAtLevel(2) * 1_000 + lv.getValAtLevel(3)
            val year = yearAdj - YEAR_BASE
            val month = lv.getValAtLevel(4) + 1
            return daysInMonth(year, month)
        }
        return super.getNumSubCells(lv)
    }

    /** Converts a [UtcDateTime] (or ISO-8601 [String]) into a [UnitNRShape]. */
    override fun toUnitShape(value: Any): UnitNRShape {
        val dt = when (value) {
            is UtcDateTime -> value
            is String -> UtcDateTime.parse(value)
            else -> throw IllegalArgumentException("Expected UtcDateTime or ISO String, got ${value::class}")
        }
        val vals = IntArray(maxLevels + 1)
        val yearAdj = dt.year + YEAR_BASE
        require(yearAdj in 0 until NUM_MYEARS * 1_000_000) { "Year out of range: ${dt.year}" }
        vals[1] = yearAdj / 1_000_000
        vals[2] = (yearAdj / 1_000) % 1_000
        vals[3] = yearAdj % 1_000
        vals[4] = dt.month - 1
        vals[5] = dt.day - 1
        vals[6] = dt.hour
        vals[7] = dt.minute
        vals[8] = dt.second
        vals[9] = dt.millis
        return toShape(vals, dt.precision.treeLevel)
    }

    /** Convenience method building an inclusive range `[start TO end]` between two timestamps. */
    public fun toRangeShape(start: UtcDateTime, end: UtcDateTime): NRShape =
        toRangeShape(toUnitShape(start), toUnitShape(end))

    override fun toObject(shape: UnitNRShape): UtcDateTime {
        val lvl = shape.getLevel()
        val my = if (lvl >= 1) shape.getValAtLevel(1) else 0
        val ky = if (lvl >= 2) shape.getValAtLevel(2) else 0
        val y = if (lvl >= 3) shape.getValAtLevel(3) else 0
        val year = (my * 1_000_000 + ky * 1_000 + y) - YEAR_BASE
        val month = if (lvl >= 4) shape.getValAtLevel(4) + 1 else 1
        val day = if (lvl >= 5) shape.getValAtLevel(5) + 1 else 1
        val hour = if (lvl >= 6) shape.getValAtLevel(6) else 0
        val minute = if (lvl >= 7) shape.getValAtLevel(7) else 0
        val second = if (lvl >= 8) shape.getValAtLevel(8) else 0
        val millis = if (lvl >= 9) shape.getValAtLevel(9) else 0
        val prec = DateLevel.entries.firstOrNull { it.treeLevel == lvl } ?: DateLevel.YEAR
        return UtcDateTime(year, month, day, hour, minute, second, millis, prec)
    }

    override fun toString(lv: UnitNRShape): String =
        if (lv.getLevel() == 0) "*" else toObject(lv).toIsoString()

    override fun parseUnitShape(str: String): UnitNRShape {
        val trimmed = str.trim()
        if (trimmed == "*") return toShape(IntArray(maxLevels + 1), 0)
        return toUnitShape(UtcDateTime.parse(trimmed))
    }

    public companion object {
        private const val NUM_MYEARS: Int = 586
        private const val YEAR_BASE: Int = 293_000_000

        /** Shared proleptic-Gregorian UTC singleton instance matching Lucene's `DEFAULT_CAL`. */
        public val INSTANCE: DateRangePrefixTree = DateRangePrefixTree()

        /** Returns the number of days in proleptic Gregorian [month] (`1..12`) of [year]. */
        public fun daysInMonth(year: Int, month: Int): Int = when (month) {
            4, 6, 9, 11 -> 30
            2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
            else -> 31
        }
    }
}
