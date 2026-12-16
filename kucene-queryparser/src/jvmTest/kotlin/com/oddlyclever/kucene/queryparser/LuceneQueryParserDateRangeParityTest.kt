package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.DateTools
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TermRangeQuery
import io.github.aughtone.types.locale.localeFor
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.DateTools as LuceneDateTools
import org.apache.lucene.queryparser.classic.QueryParser as LuceneQueryParser
import org.apache.lucene.queryparser.flexible.standard.StandardQueryParser as LuceneStandardQueryParser
import org.apache.lucene.search.TermRangeQuery as LuceneTermRangeQuery
import java.util.Locale
import java.util.TimeZone
import kotlinx.datetime.TimeZone as KTimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Range bounds that read as dates in the parser's locale convert at the date resolution exactly as Lucene 10.6's
 * classic and flexible standard parsers convert them.
 */
class LuceneQueryParserDateRangeParityTest {
    private val locales = listOf("en-US", "en-GB", "en-CA", "de-DE", "fr-FR", "nl-NL", "sv-SE", "pt-BR", "ja-JP", "ko-KR")
    private val bounds = listOf(
        "1/2/2002", "2/28/2002", "1/2/02", "12/31/99", "13/1/2002", "2/30/2002", "2.1.2002", "28.02.02", "2002-01-02",
        "02/01/2002", "2002/1/2", "2002. 1. 2.", "02. 1. 2.", "1/2/2002x", "foo", "20020101",
    )

    @Test
    fun dateRangesMatchLucene() {
        val savedZone = TimeZone.getDefault()
        try {
            for (systemZone in listOf("UTC", "America/Toronto", "Asia/Kolkata")) {
                TimeZone.setDefault(TimeZone.getTimeZone(systemZone))
                for (tag in locales) {
                    val jLocale = Locale.forLanguageTag(tag)
                    val kLocale = localeFor(tag)!!
                    val zone = "Pacific/Auckland"
                    for (res in listOf(DateTools.Resolution.DAY, DateTools.Resolution.MILLISECOND, DateTools.Resolution.YEAR)) {
                        val lRes = LuceneDateTools.Resolution.valueOf(res.name)
                        val k = QueryParser("d", StandardAnalyzer).apply {
                            setDateResolution("d", res)
                            locale = kLocale
                            timeZone = KTimeZone.of(zone)
                        }
                        val l = LuceneQueryParser("d", LuceneStandardAnalyzer()).apply {
                            setDateResolution("d", lRes)
                            locale = jLocale
                            timeZone = TimeZone.getTimeZone(zone)
                        }
                        val ks = StandardQueryParser(StandardAnalyzer).apply {
                            dateResolutionMap = mapOf("d" to res)
                            locale = kLocale
                            timeZone = KTimeZone.of(zone)
                        }
                        val ls = LuceneStandardQueryParser(LuceneStandardAnalyzer()).apply {
                            setDateResolutionMap(mapOf<CharSequence, LuceneDateTools.Resolution>("d" to lRes))
                            locale = jLocale
                            timeZone = TimeZone.getTimeZone(zone)
                        }
                        for (a in bounds) for ((b, inclusive) in listOf(bounds[1] to true, a to false, "*" to true)) {
                            val q = if (inclusive) "d:[\"$a\" TO \"$b\"]" else "d:{\"$a\" TO \"$b\"}"
                            val ctx = "$systemZone $tag $res $q"
                            val lq = l.parse(q) as LuceneTermRangeQuery
                            // Before 1900 Java's legacy calendar and zones (Julian dates, pre-standard offsets) part ways
                            // with java.time; that range is documented as out of scope.
                            if (listOf(lq.lowerTerm, lq.upperTerm).any { t -> t?.utf8ToString()?.let(::isEarlyDate) == true }) continue
                            val kq = k.parse(q) as TermRangeQuery
                            assertEquals(lq.lowerTerm?.utf8ToString() to lq.upperTerm?.utf8ToString(), kq.lowerTerm to kq.upperTerm, "classic $ctx")
                            val lsq = ls.parse(q, "d") as LuceneTermRangeQuery
                            val ksq = ks.parse(q, "d") as TermRangeQuery
                            assertEquals(lsq.lowerTerm?.utf8ToString() to lsq.upperTerm?.utf8ToString(), ksq.lowerTerm to ksq.upperTerm, "standard $ctx")
                        }
                    }
                }
            }
        } finally {
            TimeZone.setDefault(savedZone)
        }
    }

    private fun isEarlyDate(term: String): Boolean = term.length >= 4 && term.all { it in '0'..'9' } && term.take(4).toInt() < 1900
}
