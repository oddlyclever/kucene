package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.DateTools
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TermRangeQuery
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.DateTools as LuceneDateTools
import org.apache.lucene.queryparser.classic.QueryParser as LuceneQueryParser
import org.apache.lucene.queryparser.flexible.standard.StandardQueryParser as LuceneStandardQueryParser
import org.apache.lucene.search.TermRangeQuery as LuceneTermRangeQuery
import java.util.Locale
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

/** Range endpoints that read as dates convert at the date resolution exactly as Lucene 10.6's classic parser converts them. */
class LuceneQueryParserDateRangeParityTest {
    @Test
    fun dateRangesMatchLucene() {
        val savedZone = TimeZone.getDefault()
        val savedLocale = Locale.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        Locale.setDefault(Locale.US)
        try {
            val queries = listOf(
                "d:[1/2/2002 TO 2/28/2002]", "d:{1/2/2002 TO 2/28/2002}", "d:[1/2/02 TO 12/31/99]", "d:[13/1/2002 TO 2/30/2002]",
                "d:[1/2/2002 TO *]", "d:[foo TO 1/2/2002]", "d:[20020101 TO 20021231]", "other:[1/2/2002 TO 2/3/2002]",
                "d:[1/2/2002x TO 3/4/2005 ]",
            )
            for (res in DateTools.Resolution.entries) {
                val lRes = LuceneDateTools.Resolution.valueOf(res.name)
                val k = QueryParser("d", StandardAnalyzer).apply { setDateResolution("d", res) }
                val l = LuceneQueryParser("d", LuceneStandardAnalyzer()).apply {
                    setDateResolution("d", lRes)
                    locale = Locale.US
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                for (q in queries) {
                    val lq = l.parse(q) as LuceneTermRangeQuery
                    val kq = k.parse(q) as TermRangeQuery
                    assertEquals(lq.lowerTerm?.utf8ToString(), kq.lowerTerm, "$res $q lower")
                    assertEquals(lq.upperTerm?.utf8ToString(), kq.upperTerm, "$res $q upper")
                }
            }
            // Lucene's flexible StandardQueryParser converts only when both bounds are dates.
            for (res in DateTools.Resolution.entries) {
                val k = StandardQueryParser(StandardAnalyzer).apply { dateResolutionMap = mapOf("d" to res) }
                val l = LuceneStandardQueryParser(LuceneStandardAnalyzer()).apply {
                    setDateResolutionMap(mapOf<CharSequence, LuceneDateTools.Resolution>("d" to LuceneDateTools.Resolution.valueOf(res.name)))
                    locale = Locale.US
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                for (q in queries) {
                    val lq = l.parse(q, "d") as LuceneTermRangeQuery
                    val kq = k.parse(q, "d") as TermRangeQuery
                    assertEquals(lq.lowerTerm?.utf8ToString(), kq.lowerTerm, "flexible $res $q lower")
                    assertEquals(lq.upperTerm?.utf8ToString(), kq.upperTerm, "flexible $res $q upper")
                }
            }
            // No resolution: endpoints stay as typed, in both.
            val lq = LuceneQueryParser("d", LuceneStandardAnalyzer()).parse("d:[1/2/2002 TO 2/3/2002]") as LuceneTermRangeQuery
            val kq = QueryParser("d", StandardAnalyzer).parse("d:[1/2/2002 TO 2/3/2002]") as TermRangeQuery
            assertEquals(lq.lowerTerm.utf8ToString(), kq.lowerTerm)
            assertEquals(lq.upperTerm.utf8ToString(), kq.upperTerm)
        } finally {
            TimeZone.setDefault(savedZone)
            Locale.setDefault(savedLocale)
        }
    }
}
