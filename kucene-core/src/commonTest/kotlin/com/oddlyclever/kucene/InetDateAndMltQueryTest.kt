package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class InetDateAndMltQueryTest {

    @Test
    fun inetAddressPointAndRangeWorkForIpv4AndIpv6() {
        // Parsing, IPv4-mapped normalization, encoding, decoding, and nextUp/nextDown
        val v4 = InetAddressPoint.parse("192.0.2.10")
        val v4Mapped = InetAddressPoint.parse("::ffff:192.0.2.10")
        assertEquals(4, v4.size)
        assertEquals(4, v4Mapped.size)
        assertTrue(v4.contentEquals(v4Mapped))
        assertEquals("192.0.2.10", InetAddressPoint.decode(InetAddressPoint.encode("192.0.2.10")))
        assertEquals("192.0.2.11", InetAddressPoint.nextUp("192.0.2.10"))
        assertEquals("192.0.2.9", InetAddressPoint.nextDown("192.0.2.10"))
        assertEquals("2001:db8:0:0:0:0:0:1", InetAddressPoint.decode(InetAddressPoint.encode("[2001:db8::1]")))
        assertFailsWith<ArithmeticException> { InetAddressPoint.nextDown(InetAddressPoint.MIN_VALUE) }
        assertFailsWith<ArithmeticException> { InetAddressPoint.nextUp(InetAddressPoint.MAX_VALUE) }
        assertFailsWith<IllegalArgumentException> { InetAddressPoint.parse("999.0.0.1") }
        assertFailsWith<IllegalArgumentException> { InetAddressRange.encode("198.51.100.1", "192.0.2.1") }

        val idx = InMemoryIndex()
        idx.addDocument(Document(listOf(StringField("id", "0"), InetAddressPoint.field("ip", "192.0.2.5"), InetAddressRange.field("cidr", "192.0.2.0", "192.0.2.255"))))
        idx.addDocument(Document(listOf(StringField("id", "1"), InetAddressPoint.field("ip", "198.51.100.20"), InetAddressRange.field("cidr", "198.51.100.0", "198.51.100.127"))))
        idx.addDocument(Document(listOf(StringField("id", "2"), InetAddressPoint.field("ip", "2001:db8::42"), InetAddressRange.field("cidr", "2001:db8::0", "2001:db8::ff"))))

        val searcher = IndexSearcher(idx.asReader())
        assertEquals(listOf(0), idx.search(InetAddressPoint.newExactQuery("ip", "192.0.2.5"), 10).scoreDocs.map { it.docId })
        assertEquals(listOf(0), searcher.search(InetAddressPoint.newPrefixQuery("ip", "192.0.2.0", 24), 10).scoreDocs.map { it.docId })
        assertEquals(listOf(2), searcher.search(InetAddressPoint.newPrefixQuery("ip", "2001:db8::", 64), 10).scoreDocs.map { it.docId })
        assertEquals(listOf(0, 1), searcher.search(InetAddressPoint.newRangeQuery("ip", "192.0.2.0", "203.0.113.0"), 10).scoreDocs.map { it.docId }.sorted())
        assertEquals(listOf(0, 2), idx.search(InetAddressPoint.newSetQuery("ip", "192.0.2.5", "2001:db8::42"), 10).scoreDocs.map { it.docId }.sorted())

        assertEquals(listOf(0), idx.search(InetAddressRange.newIntersectsQuery("cidr", "192.0.2.100", "192.0.2.200"), 10).scoreDocs.map { it.docId })
        assertEquals(listOf(1), idx.search(InetAddressRange.newWithinQuery("cidr", "198.51.100.0", "198.51.100.200"), 10).scoreDocs.map { it.docId })
        assertEquals(listOf(2), idx.search(InetAddressRange.newContainsQuery("cidr", "2001:db8::10", "2001:db8::20"), 10).scoreDocs.map { it.docId })
        assertEquals(listOf(1), idx.search(InetAddressRange.newCrossesQuery("cidr", "198.51.100.64", "198.51.100.250"), 10).scoreDocs.map { it.docId })
    }

    @Test
    fun dateToolsConvertsRoundsAndValidatesUtc() {
        // 2004-09-21T13:50:11.456Z = 1095774611456L
        val sample = 1_095_774_611_456L
        assertEquals("2004", DateTools.timeToString(sample, DateTools.Resolution.YEAR))
        assertEquals("200409", DateTools.timeToString(sample, DateTools.Resolution.MONTH))
        assertEquals("20040921", DateTools.timeToString(sample, DateTools.Resolution.DAY))
        assertEquals("2004092113", DateTools.timeToString(sample, DateTools.Resolution.HOUR))
        assertEquals("200409211350", DateTools.timeToString(sample, DateTools.Resolution.MINUTE))
        assertEquals("20040921135011", DateTools.timeToString(sample, DateTools.Resolution.SECOND))
        assertEquals("20040921135011456", DateTools.timeToString(sample, DateTools.Resolution.MILLISECOND))

        assertEquals(sample, DateTools.stringToTime("20040921135011456"))
        assertEquals(DateTools.round(sample, DateTools.Resolution.DAY), DateTools.stringToTime("20040921"))
        assertEquals(0L, DateTools.stringToTime("19700101000000000"))

        // Pre-1970 negative timestamp (1969-12-31T23:59:59.500Z = -500ms)
        assertEquals("19691231235959500", DateTools.timeToString(-500L, DateTools.Resolution.MILLISECOND))
        assertEquals(-500L, DateTools.stringToTime("19691231235959500"))
        assertEquals("19691231", DateTools.timeToString(-500L, DateTools.Resolution.DAY))

        // Leap years: 2000 valid, 1900 invalid
        assertEquals("20000229", DateTools.timeToString(DateTools.stringToTime("20000229"), DateTools.Resolution.DAY))
        assertFailsWith<IllegalArgumentException> { DateTools.stringToTime("19000229") }
        assertFailsWith<IllegalArgumentException> { DateTools.stringToTime("20241301") }
        assertFailsWith<IllegalArgumentException> { DateTools.stringToTime("bad") }
        assertEquals("millisecond", DateTools.Resolution.MILLISECOND.toString())
    }

    @Test
    fun moreLikeThisQueryRewritesSearchesAndExplains() {
        val idx = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("id", "0"), TextField("body", "lucene search engine full text indexing"))))
            addDocument(Document(listOf(StringField("id", "1"), TextField("body", "search engine relevance ranking lucene"))))
            addDocument(Document(listOf(StringField("id", "2"), TextField("body", "relational database sql transactions"))))
        }
        val mltQuery = MoreLikeThisQuery(
            likeText = "lucene search engine ranking",
            moreLikeFields = listOf("body"),
            fieldName = "body",
            percentTermsToMatch = 0.5f,
            minTermFrequency = 1,
            minDocFreq = 1,
            maxQueryTerms = 4,
            stopWords = setOf("the"),
        )
        assertEquals("like:lucene search engine ranking", mltQuery.toString())
        val searcher = IndexSearcher(idx.asReader())
        val rewritten = mltQuery.rewrite(searcher)
        assertTrue(rewritten.clauses.isNotEmpty())
        assertTrue(rewritten.minimumNumberShouldMatch >= 1)

        val hits = searcher.search(mltQuery, 10)
        assertEquals(setOf(0, 1), hits.scoreDocs.map { it.docId }.toSet())
        assertEquals(setOf(0, 1), idx.search(mltQuery, 10).scoreDocs.map { it.docId }.toSet())
        assertTrue(searcher.explain(mltQuery, 1).isMatch)
    }
}
