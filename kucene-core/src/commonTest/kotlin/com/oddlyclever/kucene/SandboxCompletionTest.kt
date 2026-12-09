package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.PostingsEnum
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SandboxCompletionTest {

    private class TestLongMultiRangeQuery(
        field: String,
        clauses: List<RangeClause>,
    ) : MultiRangeQuery(field, numDims = 1, bytesPerDim = Long.SIZE_BYTES, clauses = clauses) {
        class LongBuilder(field: String) : Builder(field, bytesPerDim = Long.SIZE_BYTES, numDims = 1) {
            fun addRange(min: Long, max: Long): LongBuilder {
                add(LongPoint.pack(min), LongPoint.pack(max))
                return this
            }

            override fun build(): Query =
                if (clauses.isEmpty()) MatchNoDocsQuery else TestLongMultiRangeQuery(field, clauses)
        }
    }

    @Test
    fun multiRangeQueryAndDocValuesMultiRangeQueriesWork() {
        val q = TestLongMultiRangeQuery.LongBuilder("p")
            .addRange(10L, 20L)
            .addRange(50L, 60L)
            .build()

        val sortedNumQ = SortedNumericDocValuesMultiRangeQuery(
            "num",
            listOf(
                LongPointRange(10L, 15L),
                LongPointRange(14L, 20L),
                LongPointRange(20L, 20L),
                LongPointRange(55L, 55L),
            ),
        )
        assertEquals(listOf(LongPointRange(10L, 20L), LongPointRange(55L, 55L)), sortedNumQ.sortedClauses)

        val sortedSetQ = SortedSetDocValuesMultiRangeQuery(
            "tag",
            listOf("z" to "a", "m" to "p", "b" to "d"),
        )
        assertEquals(listOf("b" to "d", "m" to "p"), sortedSetQ.rangeClauses)

        // Wire check across IndexSearcher, explain, and QueryVisitor
        val idx = InMemoryIndex().apply {
            addDocument(
                Document(
                    listOf(
                        StringField("id", "d0", stored = true),
                        SortedNumericDocValuesField("num", 12L),
                        SortedSetDocValuesField("tag", "car"),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("id", "d1", stored = true),
                        SortedNumericDocValuesField("num", 55L),
                        SortedSetDocValuesField("tag", "no"),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("id", "d2", stored = true),
                        SortedNumericDocValuesField("num", 30L),
                        SortedSetDocValuesField("tag", "delta"),
                    ),
                ),
            )
        }
        val searcher = IndexSearcher(idx.asReader())
        assertEquals(setOf(0, 1), searcher.search(sortedNumQ, 10).scoreDocs.map { it.docId }.toSet())
        assertEquals(setOf(0, 1), searcher.search(sortedSetQ, 10).scoreDocs.map { it.docId }.toSet())
        assertTrue(searcher.explain(sortedNumQ, 1).isMatch)
        assertFalse(searcher.explain(sortedNumQ, 2).isMatch)

        val multiRange = q as MultiRangeQuery
        assertTrue(multiRange.matches(LongPoint.pack(15L)))
        assertTrue(multiRange.matches(LongPoint.pack(50L)))
        assertFalse(multiRange.matches(LongPoint.pack(30L)))
        assertEquals(1, multiRange.numDims)
        assertEquals(Long.SIZE_BYTES, multiRange.bytesPerDim)

        val visitedFields = HashSet<String>()
        val visitor = object : QueryVisitor() {
            override fun acceptField(field: String): Boolean {
                visitedFields.add(field)
                return true
            }
        }
        q.visit(visitor)
        sortedNumQ.visit(visitor)
        sortedSetQ.visit(visitor)
        assertEquals(setOf("p", "num", "tag"), visitedFields)
    }

    @Test
    fun queryLeafProfilerBreakdownAndPayloadSpanCollectorWork() {
        var now = 1_000L
        val breakdown = QueryLeafProfilerBreakdown { now }
        assertFailsWith<IllegalArgumentException> {
            breakdown.getTimer(QueryProfilerTimingType.CREATE_WEIGHT)
        }
        val buildTimer = breakdown.getTimer(QueryProfilerTimingType.BUILD_SCORER)
        val nextDocTimer = breakdown.getTimer(QueryProfilerTimingType.NEXT_DOC)

        now = 1_100L
        buildTimer.start()
        now = 1_350L
        buildTimer.stop()

        now = 1_400L
        nextDocTimer.start()
        now = 1_700L
        nextDocTimer.stop()

        assertEquals(250L, buildTimer.getApproximateTiming())
        assertEquals(1L, buildTimer.getCount())
        assertEquals(1_100L, buildTimer.getEarliestTimerStartTime())
        assertEquals(550L, breakdown.toTotalTime())

        val map = breakdown.toBreakdownMap()
        assertEquals(250L, map["build_scorer"])
        assertEquals(1L, map["build_scorer_count"])
        assertEquals(300L, map["next_doc"])
        assertEquals(1L, map["next_doc_count"])

        val agg = breakdown.getLeafProfilerResult()
        assertEquals(1_100L, agg.startTime)
        assertEquals(600L, agg.totalTime)

        // PayloadSpanCollector direct + reset
        val collector = PayloadSpanCollector()
        val pBytes = byteArrayOf(0x0A, 0x0B)
        val pe = object : PostingsEnum() {
            override fun docID(): Int = 0
            override fun nextDoc(): Int = DocIdSetIterator.NO_MORE_DOCS
            override fun advance(target: Int): Int = DocIdSetIterator.NO_MORE_DOCS
            override fun cost(): Long = 1L
            override fun freq(): Int = 1
            override fun nextPosition(): Int = 0
            override fun startOffset(): Int = -1
            override fun endOffset(): Int = -1
            override fun payload(): ByteArray = pBytes
        }
        collector.collectLeaf(pe, 0, "body", "tok")
        assertEquals(1, collector.getPayloads().size)
        assertContentEquals(pBytes, collector.getPayloads()[0])
        collector.reset()
        assertTrue(collector.getPayloads().isEmpty())
    }
}
