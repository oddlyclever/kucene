package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HistogramAndFuzzyLikeThisTest {

    @Test
    fun histogramCollectorManagerComputesSingleMultiAndNegativeBuckets() {
        val index = InMemoryIndex().apply {
            addDocument(Document.of(TextField("tag", "k"), NumericDocValuesField("price", -5L), SortedNumericDocValuesField("prices", -5L), SortedNumericDocValuesField("prices", -1L), StringField("label", "x")))
            addDocument(Document.of(TextField("tag", "k"), NumericDocValuesField("price", 0L), SortedNumericDocValuesField("prices", 0L), SortedNumericDocValuesField("prices", 9L)))
            addDocument(Document.of(TextField("tag", "k"), NumericDocValuesField("price", 15L), SortedNumericDocValuesField("prices", 15L), SortedNumericDocValuesField("prices", 25L)))
            addDocument(Document.of(TextField("tag", "other"), NumericDocValuesField("price", 20L), SortedNumericDocValuesField("prices", 20L)))
        }
        val searcher = IndexSearcher(index.asReader())

        assertFailsWith<IllegalArgumentException> { HistogramCollectorManager("price", bucketWidth = 1L) }
        assertFailsWith<IllegalArgumentException> { HistogramCollectorManager("price", bucketWidth = 10L, maxBuckets = 0) }

        // Single-valued across all docs: buckets -1 (-5), 0 (0), 1 (15), 2 (20)
        val allPrice = searcher.search(MatchAllDocsQuery, HistogramCollectorManager("price", 10L))
        assertEquals(mapOf(-1L to 1, 0L to 1, 1L to 1, 2L to 1), allPrice)

        // Multi-valued filtered by tag=k:
        // doc 0 -> [-5, -1] both in bucket -1 (deduplicated to count 1)
        // doc 1 -> [0, 9] both in bucket 0 (deduplicated to count 1)
        // doc 2 -> [15, 25] -> buckets 1 and 2
        val filteredMulti = searcher.search(TermQuery("tag", "k"), HistogramCollectorManager("prices", 10L))
        assertEquals(mapOf(-1L to 1, 0L to 1, 1L to 1, 2L to 1), filteredMulti)

        // Missing field yields empty map
        assertEquals(emptyMap(), searcher.search(MatchAllDocsQuery, HistogramCollectorManager("absent", 10L)))

        // Non-numeric field throws IllegalStateException
        assertFailsWith<IllegalStateException> {
            searcher.search(MatchAllDocsQuery, HistogramCollectorManager("label", 10L))
        }

        // maxBuckets exceeded throws IllegalStateException
        assertFailsWith<IllegalStateException> {
            searcher.search(MatchAllDocsQuery, HistogramCollectorManager("price", 10L, maxBuckets = 2))
        }
    }

    @Test
    fun fuzzyLikeThisQueryRewritesExpandsAndExplains() {
        val index = InMemoryIndex().apply {
            addDocument(Document.of(StringField("id", "0"), TextField("body", "search engine lucene"), TextField("title", "guide")))
            addDocument(Document.of(StringField("id", "1"), TextField("body", "saerch engne kucene"), TextField("title", "notes")))
            addDocument(Document.of(StringField("id", "2"), TextField("body", "unrelated banana"), TextField("title", "other")))
        }
        val searcher = IndexSearcher(index.asReader())

        assertFailsWith<IllegalArgumentException> {
            FuzzyLikeThisQuery(10).addTerms("hello", "body", minSimilarity = 1.5f)
        }
        assertFailsWith<IllegalArgumentException> {
            FuzzyLikeThisQuery(10).addTerms("hello", "body", minSimilarity = 3f)
        }

        val flt = FuzzyLikeThisQuery(maxNumTerms = 10).apply {
            ignoreTF = true
            addTerms("search engine", "body", minSimilarity = 2f, prefixLength = 1)
        }
        val top = searcher.search(flt, 10)
        assertEquals(setOf(0, 1), top.scoreDocs.map { it.docId }.toSet())
        assertTrue(top.scoreDocs[0].docId == 0)
        assertTrue(searcher.explain(flt, 0).isMatch)
        assertTrue(searcher.explain(flt, 1).isMatch)
        assertTrue(!searcher.explain(flt, 2).isMatch)

        val rewritten = flt.rewrite(searcher)
        assertTrue(rewritten is BooleanQuery)
        assertEquals(searcher.matchingScores(flt), searcher.matchingScores(rewritten))
    }
}
