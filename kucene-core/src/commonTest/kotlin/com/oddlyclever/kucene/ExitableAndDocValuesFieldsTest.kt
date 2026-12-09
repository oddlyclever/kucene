package com.oddlyclever.kucene

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ExitableAndDocValuesFieldsTest {

    @Test
    fun exitableIndexReaderChecksTimeoutOnTermsPostingsAndPoints() {
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(Document.of(StringField("id", "d0"), TextField("body", "kotlin search"), LongPointField("n", 10L)))
        index.addDocument(Document.of(StringField("id", "d1"), TextField("body", "kotlin engine"), LongPointField("n", 20L)))

        index.asReader().use { baseReader ->
            // Not timed out -> full search succeeds identically
            val openReader = ExitableIndexReader.wrap(baseReader, QueryTimeoutImpl(-1L))
            val openSearcher = IndexSearcher(openReader)
            assertEquals(2, openSearcher.count(TermQuery("body", "kotlin")))
            assertEquals(2, openSearcher.count(LongRangeQuery("n", 0L, 30L)))

            // Immediate timeout -> ExitingReaderException thrown on term & point traversal
            val expiredReader = ExitableIndexReader.wrap(baseReader, QueryTimeoutImpl(0L))
            val expiredSearcher = IndexSearcher(expiredReader)
            assertFailsWith<ExitingReaderException> {
                expiredSearcher.search(TermQuery("body", "kotlin"), 10)
            }
            assertFailsWith<ExitingReaderException> {
                expiredReader.leaves().first().reader.longPointRange("n", 0L, 30L)
            }

            // Timeout triggers mid-traversal when counter exceeds budget
            var checks = 0
            val midTimeout = QueryTimeout {
                checks++
                checks > 3
            }
            val midReader = ExitableIndexReader.wrap(baseReader, midTimeout)
            assertFailsWith<ExitingReaderException> {
                IndexSearcher(midReader).search(TermQuery("body", "kotlin"), 10)
            }
        }
    }

    @Test
    fun floatDocValuesFieldAndSortedSetDocValuesFieldEndToEnd() {
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(
            Document.of(
                StringField("id", "d0"),
                TextField("body", "item"),
                FloatDocValuesField("score_dv", 1.5f),
                SortedSetDocValuesField("tags", "beta"),
                SortedSetDocValuesField("tags", "alpha"),
                SortedSetDocValuesField("tags", "beta"), // duplicate should be deduplicated
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d1"),
                TextField("body", "item"),
                FloatDocValuesField("score_dv", 4.25f),
                SortedSetDocValuesField("tags", "gamma"),
                SortedSetDocValuesField("tags", "alpha"),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d2"),
                TextField("body", "item"),
                FloatDocValuesField("score_dv", -2.5f),
                SortedSetDocValuesField("tags", "delta"),
            ),
        )
        index.addDocument(Document.of(StringField("id", "d3"), TextField("body", "item")))

        index.asReader().use { reader ->
            val searcher = IndexSearcher(reader)
            val leaf = reader.leaves().single().reader
            val ssdv = leaf.sortedSetDocValues("tags")!!
            assertTrue(ssdv.advanceExact(0))
            assertEquals(listOf("alpha", "beta"), ssdv.stringValues())

            // FloatDocValuesField works with DoubleValuesSource.fromFloatField FunctionQuery & SortField.Values
            val funcRes = searcher.search(FunctionQuery(DoubleValuesSource.fromFloatField("score_dv")), 4)
            assertEquals(listOf("d1", "d0"), funcRes.scoreDocs.take(2).map { searcher.storedDocument(it.docId).get("id")!! })
            assertTrue(abs(funcRes.scoreDocs[0].score - 4.25) < 1e-6)

            // SortedSetDocValuesField works with SortedDocValuesSetQuery, SortedDocValuesRangeQuery, SortField.SortedSet
            fun ids(q: Query, sort: Sort = Sort.INDEXORDER): List<String> =
                searcher.search(q, 10, sort).scoreDocs.map { searcher.storedDocument(it.docId).get("id")!! }

            assertEquals(listOf("d0", "d1"), ids(SortedDocValuesSetQuery("tags", "alpha", "omega")))
            assertEquals(listOf("d0", "d1", "d2"), ids(SortedDocValuesRangeQuery("tags", "alpha", "gamma", lowerInclusive = true, upperInclusive = false)))
            assertEquals(
                listOf("d0", "d2", "d1", "d3"),
                ids(MatchAllDocsQuery, Sort.of(SortField.SortedSet("tags", selector = SortedSetSelector.Max, missingLast = true))),
            )

            // DocValuesStats.SortedSetDocValuesStats
            val tagStats = DocValuesStatsCollector.collect(searcher, MatchAllDocsQuery, DocValuesStats.SortedSetDocValuesStats("tags"))
            assertEquals(3, tagStats.count)
            assertEquals(1, tagStats.missing)
            assertEquals("alpha", tagStats.min)
            assertEquals("gamma", tagStats.max)
        }
    }
}
