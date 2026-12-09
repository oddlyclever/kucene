package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.PostingsEnum
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MemoryIndexTest {
    @Test
    fun scoresTermPhraseBooleanSpanAndNonMatchingQueries() {
        val index = MemoryIndex()
        index.addField("title", "Quick brown fox")
        index.addField("body", "The quick brown fox jumps over the lazy brown dog")

        assertTrue(index.search(TermQuery("body", "brown")) > 0.0f)
        assertTrue(index.search(PhraseQuery("body", listOf("quick", "brown", "fox"))) > 0.0f)
        assertEquals(0.0f, index.search(PhraseQuery("body", listOf("fox", "quick"))))
        assertEquals(0.0f, index.search(TermQuery("body", "absent")))

        val boolMatch = BooleanQuery(
            listOf(
                BooleanClause(TermQuery("title", "fox"), Occur.Must),
                BooleanClause(TermQuery("body", "dog"), Occur.Should),
                BooleanClause(TermQuery("body", "cat"), Occur.MustNot),
            ),
        )
        assertTrue(index.search(boolMatch) > 0.0f)

        val boolExcluded = BooleanQuery(
            listOf(
                BooleanClause(TermQuery("title", "fox"), Occur.Must),
                BooleanClause(TermQuery("body", "lazy"), Occur.MustNot),
            ),
        )
        assertEquals(0.0f, index.search(boolExcluded))

        val spanMatch = SpanNearQuery(
            listOf(SpanTermQuery("body", "fox"), SpanTermQuery("body", "dog")),
            slop = 5,
            inOrder = true,
        )
        assertTrue(index.search(spanMatch) > 0.0f)

        val spanTooTight = SpanNearQuery(
            listOf(SpanTermQuery("body", "fox"), SpanTermQuery("body", "dog")),
            slop = 1,
            inOrder = true,
        )
        assertEquals(0.0f, index.search(spanTooTight))
    }

    @Test
    fun multiValuePositionGapOffsetTrackingAndKeywordTokensWork() {
        val index = MemoryIndex(storeOffsets = true)
        index.addField("body", "alpha beta", positionIncrementGap = 10, offsetGap = 2)
        index.addField("body", "gamma delta", positionIncrementGap = 10, offsetGap = 2)
        index.addField("tags", MemoryIndex.keywordTokens(listOf("KMP", "Search Engine")))

        // Across the gap of 10, a slop-0 or slop-5 phrase cannot span "beta" -> "gamma",
        // whereas slop 10 bridges the gap.
        assertEquals(0.0f, index.search(PhraseQuery("body", listOf("beta", "gamma"), slop = 5)))
        assertTrue(index.search(PhraseQuery("body", listOf("beta", "gamma"), slop = 10)) > 0.0f)

        assertTrue(index.search(TermQuery("tags", "Search Engine")) > 0.0f)
        assertTrue(index.search(TermQuery("tags", "KMP")) > 0.0f)

        index.asReader().use { reader ->
            val leaf = reader.leaves().single().reader
            val terms = assertNotNull(leaf.terms("body"))
            val te = terms.iterator()
            assertTrue(te.seekExact("gamma"))
            val pe = te.postings(PostingsEnum.OFFSETS)
            assertEquals(0, pe.nextDoc())
            assertEquals(1, pe.freq())
            assertEquals(12, pe.nextPosition())
            // "alpha beta" ends at 10; offsetGap = 2 -> "gamma" starts at 12..17
            assertEquals(12, pe.startOffset())
            assertEquals(17, pe.endOffset())
            assertEquals(DocIdSetIterator.NO_MORE_DOCS, pe.nextDoc())
        }
    }

    @Test
    fun freezeResetSimilarityAndFromDocumentWithRichFieldsWork() {
        val doc = Document.of(
            StringField("id", "DOC-1", stored = true),
            TextField("body", "fast memory index", stored = true),
            StoredField("note", "custom metadata"),
            LongPointField("year", 2026L),
            DoublePointField("score", 9.5),
            NumericDocValuesField("rank", 7L),
            SortedDocValuesField("category", "books"),
        )
        val index = MemoryIndex.fromDocument(doc, storeOffsets = false)
        assertFalse(index.isFrozen)
        index.freeze()
        assertTrue(index.isFrozen)

        assertFailsWith<IllegalArgumentException> { index.addField("body", "more") }
        assertFailsWith<IllegalArgumentException> { index.setSimilarity(ClassicSimilarity()) }

        assertTrue(index.search(TermQuery("id", "DOC-1")) > 0.0f)
        assertTrue(index.search(LongRangeQuery("year", 2020L, 2030L)) > 0.0f)
        assertEquals(0.0f, index.search(LongRangeQuery("year", 2000L, 2010L)))
        assertTrue(index.search(DoubleRangeQuery("score", 9.0, 10.0)) > 0.0f)

        val searcher = index.createSearcher()
        val hits = searcher.search(MatchAllDocsQuery, sort = Sort(listOf(SortField.Numeric("rank"))))
        assertEquals(1, hits.totalHits)
        assertEquals("DOC-1", searcher.storedDocument(0).get("id"))
        assertEquals("custom metadata", searcher.storedDocument(0).get("note"))
        assertNull(index.asReader().leaves().single().reader.norms("id"))

        index.reset()
        assertFalse(index.isFrozen)
        assertEquals(BM25Similarity(), index.getSimilarity())
        assertEquals(0.0f, index.search(TermQuery("body", "memory")))

        index.setSimilarity(ClassicSimilarity())
        index.addField("body", "fresh document")
        assertTrue(index.search(TermQuery("body", "fresh")) > 0.0f)
    }
}
