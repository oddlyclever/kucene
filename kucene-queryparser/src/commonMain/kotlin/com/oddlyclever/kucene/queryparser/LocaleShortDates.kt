package com.oddlyclever.kucene.queryparser

import io.github.aughtone.datetime.format.DateTimeStyle
import io.github.aughtone.datetime.format.format
import io.github.aughtone.types.locale.Locale
import io.github.aughtone.types.locale.localeFor
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The locale the parsers read dates in until one is set: the current locale, as in Lucene, or `en-US` where the platform
 * reports none, as it does in a Web Worker and in Node, which have no `window`. `Locale.current` throws there.
 */
internal fun defaultLocale(): Locale = Locale.currentOrNull ?: checkNotNull(localeFor("en-US"))

/**
 * Reads a range bound as a date the way the `DateFormat.getDateInstance(DateFormat.SHORT, locale)` Lucene's query
 * parsers use reads it, leniently, returning the instant of its midnight in the system time zone (the zone that
 * `DateFormat` parses in), or `null` when [text] is not such a date.
 *
 * The locale's short date layout comes from its CLDR pattern. As `java.text.SimpleDateFormat` does, it skips spaces
 * before each number and ignores trailing text, rolls out-of-range months and days over, and reads a year of exactly
 * two digits into the century starting 80 years before now. Two limits remain (ADR-0006): a layout whose short form
 * spells the month in words, or writes digits other than ASCII ones, reads nothing as a date; and dates before 1900
 * can differ, since Java's calendar switches to Julian before 1582 and its zones use other offsets before their first
 * recorded transition.
 */
internal fun parseShortDate(text: String, locale: Locale): Instant? {
    val layout = shortDateLayout(locale) ?: return null
    val m = layout.regex.find(text) ?: return null
    val values = HashMap<Char, String>()
    for ((i, field) in layout.fields.withIndex()) values[field] = m.groupValues[i + 1]
    val zone = TimeZone.currentSystemDefault()
    val month = values.getValue('M').toLong()
    val day = values.getValue('d').toLong()
    val yearText = values.getValue('y')
    var year = yearText.toLong()
    val now = Clock.System.now()
    val centuryStart = now.minus(80, DateTimeUnit.YEAR, zone)
    var ambiguous = false
    if (yearText.length == 2) {
        val startYear = centuryStart.toLocalDateTime(zone).year
        val ambiguousTwoDigit = startYear % 100
        ambiguous = year.toInt() == ambiguousTwoDigit
        year += startYear / 100 * 100 + if (year < ambiguousTwoDigit) 100 else 0
    }
    if (year !in -999_999_999L..999_999_999L) return null
    return try {
        var date = LocalDate(year.toInt(), 1, 1).plus(month - 1, DateTimeUnit.MONTH).plus(day - 1, DateTimeUnit.DAY)
        if (ambiguous && date.atStartOfDayIn(zone) < centuryStart) date = date.plus(100, DateTimeUnit.YEAR)
        date.atStartOfDayIn(zone)
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: ArithmeticException) {
        null
    }
}

/** [instant] moved to 23:59:59.999 of its date in [zone], as Lucene does for an inclusive upper date bound. */
internal fun endOfDay(instant: Instant, zone: TimeZone): Instant =
    LocalDateTime(instant.toLocalDateTime(zone).date, LocalTime(23, 59, 59, 999_000_000)).toInstant(zone)

private class ShortDateLayout(val regex: Regex, val fields: List<Char>)

private val layouts = HashMap<String, ShortDateLayout?>()

/** The locale's short date layout, worked out by formatting a date whose month, day and year all differ. */
private fun shortDateLayout(locale: Locale): ShortDateLayout? = layouts.getOrPut(locale.languageTag) {
    val sample = LocalDate(2033, 11, 22).format(dateStyle = DateTimeStyle.Short, locale = locale)
    val fields = ArrayList<Char>()
    val pattern = StringBuilder("^")
    var i = 0
    while (i < sample.length) {
        val c = sample[i]
        if (c in '0'..'9') {
            var j = i
            while (j < sample.length && sample[j] in '0'..'9') j++
            fields += when (sample.substring(i, j)) {
                "11" -> 'M'
                "22" -> 'd'
                "33", "2033" -> 'y'
                else -> return@getOrPut null
            }
            pattern.append("[ \\t]*(\\d+)")
            i = j
        } else {
            if (c.isWhitespace()) pattern.append("\\s*") else pattern.append(Regex.escape(c.toString()))
            i++
        }
    }
    if (fields.sorted() != listOf('M', 'd', 'y')) null else ShortDateLayout(Regex(pattern.toString()), fields)
}
