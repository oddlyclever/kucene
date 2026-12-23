package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.MultiReader
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RegexpAndSpanQueryTest {
    @Test
    fun regexpQueryCoversSyntaxAndAnchoredMatching() {
        val index = InMemoryIndex()
        index.addDocument(Document.of(StringField("id", "d0"), TextField("body", "color colour col")))
        index.addDocument(Document.of(StringField("id", "d1"), TextField("body", "auth123 authentication")))
        index.addDocument(Document.of(StringField("id", "d2"), TextField("body", "httpxv2 socket timeout")))
        index.addDocument(Document.of(StringField("id", "d3"), TextField("body", "AlphaBeta")))

        // Alternation and quantifier
        assertEquals(listOf(0), index.search(RegexpQuery("body", "colou?r")).scoreDocs.map { it.docId })
        // Partial match must NOT match (full-term anchored)
        assertEquals(0, index.search(RegexpQuery("body", "time")).totalHits)
        // Character class and + / {m,n}
        assertEquals(listOf(1), index.search(RegexpQuery("body", "auth[0-9]{2,4}")).scoreDocs.map { it.docId })
        // Dot + group alternation
        assertEquals(listOf(2), index.search(RegexpQuery("body", "http.v(1|2)")).scoreDocs.map { it.docId })
        // Constant score = 1.0
        assertEquals(1.0, index.search(RegexpQuery("body", "sock.*")).scoreDocs.single().score.toDouble())

        // Case-insensitive option
        val ciIndex = InMemoryIndex(analyzer = Analyzer { _, s -> listOf(Token(s, 0, 0, s.length)) })
        ciIndex.addDocument(Document.of(TextField("tag", "AlphaBeta")))
        assertEquals(0, ciIndex.search(RegexpQuery("tag", "alpha.*")).totalHits)
        assertEquals(listOf(0), ciIndex.search(RegexpQuery("tag", "alpha.*", caseInsensitive = true)).scoreDocs.map { it.docId })

        val q = RegexpQuery("body", "ab[c-e]+")
        assertTrue(q.matches("abcde"))
        assertFalse(q.matches("xabc"))

        assertFailsWith<IllegalArgumentException> { RegexpQuery("body", "[unclosed") }
    }

    @Test
    fun spanQueriesCoverNearOrderedUnorderedOrNotFirstPositionRangeAndMultiTerm() {
        val index = InMemoryIndex()
        // doc 0: quick brown fox jumps over lazy dog
        index.addDocument(Document.of(StringField("id", "0"), TextField("body", "quick brown fox jumps over lazy dog")))
        // doc 1: dog jumps quick fox
        index.addDocument(Document.of(StringField("id", "1"), TextField("body", "dog jumps quick fox")))
        // doc 2: quick fox brown fox
        index.addDocument(Document.of(StringField("id", "2"), TextField("body", "quick fox brown fox")))
        // doc 3: late arrival quick fox
        index.addDocument(Document.of(StringField("id", "3"), TextField("body", "pad one arrival quick fox")))

        // SpanNear ordered slop=0 matches doc 2 (quick at 0, fox at 1), NOT doc 0 (gap 1)
        val ordered0 = SpanNearQuery(
            listOf(SpanTermQuery("body", "quick"), SpanTermQuery("body", "fox")),
            slop = 0,
            inOrder = true,
        )
        assertEquals(setOf(1, 2, 3), index.search(ordered0).scoreDocs.map { it.docId }.toSet())

        // With slop=1 ordered, doc 0 also matches ("quick [brown] fox", gap=1 <= 1)
        val ordered1 = SpanNearQuery(
            listOf(SpanTermQuery("body", "quick"), SpanTermQuery("body", "fox")),
            slop = 1,
            inOrder = true,
        )
        assertEquals(setOf(0, 1, 2, 3), index.search(ordered1).scoreDocs.map { it.docId }.toSet())

        // Reverse ordered ("fox" before "quick") only matches doc 2 ("fox" at 1, "brown" at 2, "quick"? No: doc 2 has quick(0) fox(1) brown(2) fox(3))
        val revOrdered = SpanNearQuery(
            listOf(SpanTermQuery("body", "fox"), SpanTermQuery("body", "brown")),
            slop = 0,
            inOrder = true,
        )
        assertEquals(listOf(2), index.search(revOrdered).scoreDocs.map { it.docId })

        // Unordered slop=0 matches "fox" and "brown" adjacent in either order (doc 0: brown fox; doc 2: fox brown / brown fox)
        val unordered0 = SpanNearQuery(
            listOf(SpanTermQuery("body", "fox"), SpanTermQuery("body", "brown")),
            slop = 0,
            inOrder = false,
        )
        assertEquals(setOf(0, 2), index.search(unordered0).scoreDocs.map { it.docId }.toSet())

        // SpanNotQuery: quick..fox [slop=1] NOT containing "brown" inside
        val notBrown = SpanNotQuery(
            include = ordered1,
            exclude = SpanTermQuery("body", "brown"),
        )
        // doc 0 has [0,3) containing "brown" at [1,2) -> excluded; doc 1,2,3 have [quick, fox] without brown
        assertEquals(setOf(1, 2, 3), index.search(notBrown).scoreDocs.map { it.docId }.toSet())

        // SpanNotQuery negative pre/post allowing edge overlap: doc 0 "quick brown fox" has brown at [1,2) inside [0,3)
        // With pre=-1, post=-1: ex.end (2) <= 0 - (-1) = 1? false; ex.start(1) - (-1) = 2 >= 3? false -> still excludes interior!
        // On doc 2 ("quick fox brown fox"): span [0,2) and exclude [2,3):
        // With post=1 (exclude 1 token before): ex.start(2) - 1 = 1 < cand.end(2) -> doc 2's [0,2) IS excluded!
        val notBrownPost1 = SpanNotQuery(
            include = ordered0,
            exclude = SpanTermQuery("body", "brown"),
            pre = 0,
            post = 1,
        )
        assertEquals(setOf(1, 3), index.search(notBrownPost1).scoreDocs.map { it.docId }.toSet())

        // SpanFirstQuery: "quick" within first 2 positions (end <= 2 -> pos 0 or 1)
        val firstQuick = SpanFirstQuery(SpanTermQuery("body", "quick"), end = 2)
        assertEquals(setOf(0, 2), index.search(firstQuick).scoreDocs.map { it.docId }.toSet())

        // SpanPositionRangeQuery: "quick" at [2, 5)
        val posRange = SpanPositionRangeQuery(SpanTermQuery("body", "quick"), start = 2, end = 5)
        assertEquals(setOf(1, 3), index.search(posRange).scoreDocs.map { it.docId }.toSet())

        // SpanOrQuery
        val orQ = SpanOrQuery(listOf(SpanTermQuery("body", "lazy"), SpanTermQuery("body", "arrival")))
        assertEquals(setOf(0, 3), index.search(orQ).scoreDocs.map { it.docId }.toSet())

        // SpanMultiTermQueryWrapper: PrefixQuery + RegexpQuery inside SpanNearQuery
        val multiNear = SpanNearQuery(
            listOf(
                SpanMultiTermQueryWrapper(PrefixQuery("body", "qu")),
                SpanMultiTermQueryWrapper(RegexpQuery("body", "f.x")),
            ),
            slop = 0,
            inOrder = true,
        )
        assertEquals(setOf(1, 2, 3), index.search(multiNear).scoreDocs.map { it.docId }.toSet())

        // MultiReader + IndexSearcher parity with InMemoryIndex scores
        val partA = InMemoryIndex().apply {
            addDocument(Document.of(TextField("body", "quick brown fox jumps over lazy dog")))
            addDocument(Document.of(TextField("body", "dog jumps quick fox")))
        }
        val partB = InMemoryIndex().apply {
            addDocument(Document.of(TextField("body", "quick fox brown fox")))
            addDocument(Document.of(TextField("body", "pad one arrival quick fox")))
        }
        MultiReader(listOf(partA.asReader(), partB.asReader())).use { multi ->
            val searcher = IndexSearcher(multi)
            val memHits = index.search(multiNear, 10).scoreDocs
            val readerHits = searcher.search(multiNear, 10).scoreDocs
            assertEquals(memHits.map { it.docId }, readerHits.map { it.docId })
            for (i in memHits.indices) {
                assertTrue(abs(memHits[i].score - readerHits[i].score) < 1e-6)
            }
        }
    }
}
