package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Impact
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BlockMaxWandTest {
    private class CountingImpactsStats {
        var freqCalls = 0
        var shallowCalls = 0
        var blockSkips = 0

        fun reset() {
            freqCalls = 0
            shallowCalls = 0
            blockSkips = 0
        }
    }

    private fun wrapWithCounting(delegateReader: IndexReader, stats: CountingImpactsStats): IndexReader {
        val wrappedLeaves = delegateReader.leaves().map { ctx ->
            LeafReaderContext(CountingLeafReader(ctx.reader, stats), ctx.ord, ctx.docBase)
        }
        return object : IndexReader() {
            override fun leaves(): List<LeafReaderContext> = wrappedLeaves
            override fun doClose() = delegateReader.close()
        }
    }

    private class CountingLeafReader(
        private val delegate: LeafReader,
        private val stats: CountingImpactsStats,
    ) : LeafReader() {
        override val maxDoc: Int get() = delegate.maxDoc
        override val numDocs: Int get() = delegate.numDocs
        override val liveDocs: Bits? get() = delegate.liveDocs
        override val fieldInfos: FieldInfos get() = delegate.fieldInfos
        override fun norms(field: String): NumericDocValues? = delegate.norms(field)
        override fun storedFields(): StoredFields = delegate.storedFields()
        override fun numericDocValues(field: String): NumericDocValues? = delegate.numericDocValues(field)
        override fun sortedDocValues(field: String): SortedDocValues? = delegate.sortedDocValues(field)
        override fun longPointRange(field: String, minValue: Long, maxValue: Long): DocIdSetIterator? =
            delegate.longPointRange(field, minValue, maxValue)
        override fun doublePointRange(field: String, minValue: Double, maxValue: Double): DocIdSetIterator? =
            delegate.doublePointRange(field, minValue, maxValue)

        override fun terms(field: String): Terms? {
            val inner = delegate.terms(field) ?: return null
            return object : Terms() {
                override fun size(): Long = inner.size()
                override fun docCount(): Int = inner.docCount()
                override fun sumTotalTermFreq(): Long = inner.sumTotalTermFreq()
                override fun iterator(): TermsEnum = CountingTermsEnum(inner.iterator(), stats)
            }
        }

        override fun close() = delegate.close()
    }

    private class CountingTermsEnum(
        private val delegate: TermsEnum,
        private val stats: CountingImpactsStats,
    ) : TermsEnum() {
        override fun next(): String? = delegate.next()
        override fun seekExact(term: String): Boolean = delegate.seekExact(term)
        override fun seekCeil(term: String): SeekStatus = delegate.seekCeil(term)
        override fun term(): String = delegate.term()
        override fun termBytes(): ByteArray = delegate.termBytes()
        override fun docFreq(): Int = delegate.docFreq()
        override fun totalTermFreq(): Long = delegate.totalTermFreq()
        override fun postings(flags: Int): PostingsEnum = delegate.postings(flags)
        override fun impacts(flags: Int): ImpactsEnum = CountingImpactsEnum(delegate.impacts(flags), stats)
    }

    private class CountingImpactsEnum(
        private val delegate: ImpactsEnum,
        private val stats: CountingImpactsStats,
    ) : ImpactsEnum() {
        override fun docID(): Int = delegate.docID()
        override fun nextDoc(): Int = delegate.nextDoc()
        override fun advance(target: Int): Int {
            stats.blockSkips++
            return delegate.advance(target)
        }
        override fun cost(): Long = delegate.cost()
        override fun freq(): Int {
            stats.freqCalls++
            return delegate.freq()
        }
        override fun nextPosition(): Int = delegate.nextPosition()
        override fun startOffset(): Int = delegate.startOffset()
        override fun endOffset(): Int = delegate.endOffset()
        override fun advanceShallow(target: Int): Int {
            stats.shallowCalls++
            return delegate.advanceShallow(target)
        }
        override fun blockImpacts(): List<Impact> = delegate.blockImpacts()
    }

    @Test
    fun blockMaxWandMatchesExhaustiveScoresAndSkipsNonCompetitiveBlocks() {
        val index = InMemoryIndex()
        val totalDocs = 2_500
        // High-TF short needles concentrated early (0..120) plus a few super-needles late (1800..1900)
        // so intermediate 128-doc blocks are skipped while later higher-scoring needles are still found.
        val earlyNeedles = (10 until 120 step 10).toSet()
        val lateSuperNeedles = setOf(1_850, 2_100)
        val needleDocs = earlyNeedles + lateSuperNeedles
        for (i in 0 until totalDocs) {
            val isEarly = i in earlyNeedles
            val isLate = i in lateSuperNeedles
            val body = when {
                isLate -> buildString {
                    repeat(9) { append("alpha ") }
                    repeat(8) { append("beta ") }
                    repeat(7) { append("gamma ") }
                }.trim()
                isEarly -> buildString {
                    repeat(6) { append("alpha ") }
                    repeat(5) { append("beta ") }
                    repeat(4) { append("gamma ") }
                }.trim()
                else -> buildString {
                    if (i % 2 == 0) append("alpha ") else append("filler ")
                    if (i % 3 == 0) append("beta ") else append("noise ")
                    if (i % 5 == 0) append("gamma ")
                    repeat(30) { append("pad$it ") }
                }.trim()
            }
            index.addDocument(
                Document(
                    listOf(
                        StringField("id", "d-$i", stored = true),
                        TextField("body", body, stored = false),
                    ),
                ),
            )
        }

        val stats = CountingImpactsStats()
        wrapWithCounting(index.asReader(), stats).use { reader ->
            val searcher = IndexSearcher(reader)
            val queries = listOf(
                TermQuery("body", "alpha"),
                BoostQuery(TermQuery("body", "alpha"), 2.5f),
                BooleanQuery.of(
                    BooleanClause(TermQuery("body", "alpha"), Occur.Should),
                    BooleanClause(TermQuery("body", "beta"), Occur.Should),
                    BooleanClause(TermQuery("body", "gamma"), Occur.Should),
                ),
                BooleanQuery.of(
                    BooleanClause(BoostQuery(TermQuery("body", "alpha"), 1.5f), Occur.Should),
                    BooleanClause(BoostQuery(TermQuery("body", "beta"), 2.0f), Occur.Should),
                ),
            )

            for (q in queries) {
                val exhaustive = searcher.search(q, topN = 10, totalHitsThreshold = Int.MAX_VALUE)
                assertEquals(TotalHitsRelation.EqualTo, exhaustive.totalHitsRelation)

                stats.reset()
                val wand = searcher.search(q, topN = 10, totalHitsThreshold = 10)
                assertEquals(exhaustive.scoreDocs, wand.scoreDocs, "Exact top-10 mismatch for $q")
                assertEquals(TotalHitsRelation.GreaterThanOrEqualTo, wand.totalHitsRelation, "Expected pruning for $q")
                assertTrue(wand.totalHits < exhaustive.totalHits, "Expected fewer totalHits for $q (${wand.totalHits} vs ${exhaustive.totalHits})")
                assertTrue(stats.shallowCalls > 0, "Expected advanceShallow calls for $q")
                assertTrue(stats.freqCalls < exhaustive.totalHits * 4 / 10, "Expected <40% scored calls for $q, got ${stats.freqCalls}/${exhaustive.totalHits}")
            }
        }
    }

    @Test
    fun blockMaxWandEdgeCasesMatchExhaustive() {
        val index = InMemoryIndex()
        // Docs with equal text to force BM25 ties, plus varying term combinations
        for (i in 0 until 30) {
            val text = when {
                i < 15 -> "alpha beta"
                i < 22 -> "alpha alpha gamma"
                else -> "delta"
            }
            index.addDocument(Document(listOf(TextField("body", text, stored = false))))
        }

        index.asReader().use { reader ->
            val searcher = IndexSearcher(reader)
            val dupQuery = BooleanQuery.of(
                BooleanClause(TermQuery("body", "alpha"), Occur.Should),
                BooleanClause(TermQuery("body", "alpha"), Occur.Should),
                BooleanClause(BoostQuery(TermQuery("body", "gamma"), 0.0f), Occur.Should),
            )
            val tiedQuery = TermQuery("body", "alpha")

            // topN = 0
            assertEquals(searcher.search(tiedQuery, 0, Int.MAX_VALUE), searcher.search(tiedQuery, 0, 0))

            // totalHitsThreshold = 0
            val wand0 = searcher.search(dupQuery, topN = 5, totalHitsThreshold = 0)
            val ex0 = searcher.search(dupQuery, topN = 5, totalHitsThreshold = Int.MAX_VALUE)
            assertEquals(ex0.scoreDocs, wand0.scoreDocs)

            // Tied BM25 scores must break ties by ascending docId
            val wandTie = searcher.search(tiedQuery, topN = 5, totalHitsThreshold = 5)
            val exTie = searcher.search(tiedQuery, topN = 5, totalHitsThreshold = Int.MAX_VALUE)
            assertEquals(exTie.scoreDocs, wandTie.scoreDocs)

            // Zero-boost standalone TermQuery
            val zeroBoost = BoostQuery(TermQuery("body", "alpha"), 0.0f)
            val wandZero = searcher.search(zeroBoost, topN = 5, totalHitsThreshold = 5)
            val exZero = searcher.search(zeroBoost, topN = 5, totalHitsThreshold = Int.MAX_VALUE)
            assertEquals(exZero.scoreDocs, wandZero.scoreDocs)
            assertEquals(exZero.totalHits, wandZero.totalHits)

            // Non-existent term returns empty EqualTo
            val missing = searcher.search(TermQuery("body", "nonexistent"), topN = 5, totalHitsThreshold = 5)
            assertEquals(0, missing.totalHits)
            assertEquals(TotalHitsRelation.EqualTo, missing.totalHitsRelation)
            assertEquals(emptyList(), missing.scoreDocs)

            // topN > matchingDocs stays exact
            val smallMatch = searcher.search(TermQuery("body", "delta"), topN = 50, totalHitsThreshold = 5)
            assertEquals(8, smallMatch.totalHits)
            assertEquals(8, smallMatch.scoreDocs.size)
            assertEquals(TotalHitsRelation.EqualTo, smallMatch.totalHitsRelation)
        }
    }
}
