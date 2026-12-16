package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TotalHitsRelation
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
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.BoostQuery as LuceneBoostQuery
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.TopScoreDocCollectorManager
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneBlockMaxWandTest {
    private class CountingStats {
        var freqCalls = 0
        var shallowCalls = 0
        fun reset() {
            freqCalls = 0
            shallowCalls = 0
        }
    }

    private fun wrapReader(delegate: IndexReader, stats: CountingStats): IndexReader {
        val wrapped = delegate.leaves().map { ctx ->
            LeafReaderContext(object : LeafReader() {
                override val maxDoc: Int get() = ctx.reader.maxDoc
                override val numDocs: Int get() = ctx.reader.numDocs
                override val liveDocs: Bits? get() = ctx.reader.liveDocs
                override val fieldInfos: FieldInfos get() = ctx.reader.fieldInfos
                override fun norms(field: String): NumericDocValues? = ctx.reader.norms(field)
                override fun storedFields(): StoredFields = ctx.reader.storedFields()
                override fun numericDocValues(field: String): NumericDocValues? = ctx.reader.numericDocValues(field)
                override fun sortedDocValues(field: String): SortedDocValues? = ctx.reader.sortedDocValues(field)
                override fun terms(field: String): Terms? {
                    val inner = ctx.reader.terms(field) ?: return null
                    return object : Terms() {
                        override fun size(): Long = inner.size()
                        override fun docCount(): Int = inner.docCount()
                        override fun sumTotalTermFreq(): Long = inner.sumTotalTermFreq()
                        override fun iterator(): TermsEnum = object : TermsEnum() {
                            private val te = inner.iterator()
                            override fun next(): String? = te.next()
                            override fun seekExact(term: String): Boolean = te.seekExact(term)
                            override fun seekCeil(term: String): SeekStatus = te.seekCeil(term)
                            override fun term(): String = te.term()
                            override fun termBytes(): ByteArray = te.termBytes()
                            override fun docFreq(): Int = te.docFreq()
                            override fun totalTermFreq(): Long = te.totalTermFreq()
                            override fun postings(flags: Int): PostingsEnum = te.postings(flags)
                            override fun impacts(flags: Int): ImpactsEnum {
                                val imp = te.impacts(flags)
                                return object : ImpactsEnum() {
                                    override fun docID(): Int = imp.docID()
                                    override fun nextDoc(): Int = imp.nextDoc()
                                    override fun advance(target: Int): Int = imp.advance(target)
                                    override fun cost(): Long = imp.cost()
                                    override fun freq(): Int {
                                        stats.freqCalls++
                                        return imp.freq()
                                    }
                                    override fun nextPosition(): Int = imp.nextPosition()
                                    override fun startOffset(): Int = imp.startOffset()
                                    override fun endOffset(): Int = imp.endOffset()
                                    override fun advanceShallow(target: Int): Int {
                                        stats.shallowCalls++
                                        return imp.advanceShallow(target)
                                    }
                                    override fun blockImpacts(): List<Impact> = imp.blockImpacts()
                                }
                            }
                        }
                    }
                }
                override fun close() = ctx.reader.close()
            }, ctx.ord, ctx.docBase)
        }
        return object : IndexReader() {
            override fun leaves(): List<LeafReaderContext> = wrapped
            override fun doClose() = delegate.close()
        }
    }

    private fun docIdOf(searcher: IndexSearcher, docId: Int): String =
        (searcher.storedDocument(docId).fields.first { it.name == "id" } as StoredField).value

    @Test
    fun lucene10OnDiskImpactsAndBlockMaxWandMatchLucene106AcrossMultiSegmentIndexWithDeletions() {
        val luceneDir = ByteBuffersDirectory()
        val totalDocs = 3_500
        // High-TF short needles in segment 0 (early) and super-needles in segment 2 (late), leaving
        // most 256-doc blocks across segments 0, 1, and 2 non-competitive.
        val earlyNeedles = (10..120 step 10).toSet()
        val lateSuperNeedles = setOf(2_600, 3_000)
        val needleDocs = earlyNeedles + lateSuperNeedles

        IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { w ->
            for (i in 0 until totalDocs) {
                // Multi-segment commits so asStoreReader spans multiple segments with 256-doc blocks
                if (i == 1_200 || i == 2_400) w.commit()

                val body = when (i) {
                    in lateSuperNeedles -> buildString {
                        repeat(10) { append("alpha ") }
                        repeat(9) { append("beta ") }
                        repeat(8) { append("gamma ") }
                    }.trim()
                    in earlyNeedles -> buildString {
                        repeat(6) { append("alpha ") }
                        repeat(5) { append("beta ") }
                        repeat(4) { append("gamma ") }
                    }.trim()
                    else -> buildString {
                        append("alpha ")
                        if (i % 2 == 0) append("beta ") else append("noise ")
                        if (i % 3 == 0) append("gamma ") else append("other ")
                        repeat(24 + (i % 8)) { append("filler$it ") }
                    }.trim()
                }
                w.addDocument(
                    Document().apply {
                        add(StringField("id", "d-$i", Field.Store.YES))
                        add(TextField("body", body, Field.Store.NO))
                    },
                )
            }
            // Delete every 13th doc (including some needle docs) to exercise liveDocs handling
            for (i in 0 until totalDocs step 13) {
                w.deleteDocuments(LuceneTerm("id", "d-$i"))
            }
            w.commit()
        }

        val kDir = luceneDir.toKucene()
        DirectoryReader.open(luceneDir).use { lReader ->
            val lSearcher = LuceneIndexSearcher(lReader)
            val lStored = lReader.storedFields()

            Lucene10IndexReader.open(kDir).use { kRaw ->
                assertTrue(kRaw.segments.size >= 2, "Expected multi-segment Lucene 10 index")

                // Verify Lucene104PostingsReader decoded real multi-block impacts (> 256 docs in segment)
                val firstSegAlpha = kRaw.segments[0].terms?.lookup(kRaw.segments[0].fieldInfos["body"]!!, "alpha".encodeToByteArray())
                assertTrue((firstSegAlpha?.postings?.blockImpacts?.size ?: 0) >= 2, "Expected >= 2 block impacts for 'alpha'")

                val stats = CountingStats()
                wrapReader(kRaw.asStoreReader(), stats).use { storeReader ->
                    val kSearcher = IndexSearcher(storeReader)

                    val pairs: List<Triple<String, Query, LuceneQuery>> = listOf(
                        Triple(
                            "single-term",
                            TermQuery("body", "alpha"),
                            LuceneTermQuery(LuceneTerm("body", "alpha")),
                        ),
                        Triple(
                            "boosted-term",
                            BoostQuery(TermQuery("body", "alpha"), 2.25f),
                            LuceneBoostQuery(LuceneTermQuery(LuceneTerm("body", "alpha")), 2.25f),
                        ),
                        Triple(
                            "disjunction-3",
                            BooleanQuery.of(
                                BooleanClause(TermQuery("body", "alpha"), Occur.Should),
                                BooleanClause(TermQuery("body", "beta"), Occur.Should),
                                BooleanClause(TermQuery("body", "gamma"), Occur.Should),
                            ),
                            LuceneBooleanQuery.Builder()
                                .add(LuceneTermQuery(LuceneTerm("body", "alpha")), LuceneBooleanClause.Occur.SHOULD)
                                .add(LuceneTermQuery(LuceneTerm("body", "beta")), LuceneBooleanClause.Occur.SHOULD)
                                .add(LuceneTermQuery(LuceneTerm("body", "gamma")), LuceneBooleanClause.Occur.SHOULD)
                                .build(),
                        ),
                    )

                    for ((name, kq, lq) in pairs) {
                        val exhaustive = kSearcher.search(kq, topN = 10, totalHitsThreshold = Int.MAX_VALUE)

                        stats.reset()
                        val wand = kSearcher.search(kq, topN = 10, totalHitsThreshold = 10)
                        val lTop = lSearcher.search(lq, TopScoreDocCollectorManager(10, 10))

                        // 1. Exact bit-for-bit parity with exhaustive search
                        assertEquals(exhaustive.scoreDocs, wand.scoreDocs, "$name: WAND vs exhaustive scoreDocs")
                        assertEquals(TotalHitsRelation.GreaterThanOrEqualTo, wand.totalHitsRelation, "$name: expected pruning")
                        assertTrue(stats.shallowCalls > 0, "$name: expected advanceShallow calls")
                        assertTrue(
                            stats.freqCalls < exhaustive.totalHits / 2,
                            "$name: expected <50% scored calls (${stats.freqCalls}/${exhaustive.totalHits})",
                        )

                        // 2. Exact parity with Apache Lucene 10.6 top-10 IDs and BM25 scores
                        val lIds = lTop.scoreDocs.map { lStored.document(it.doc).get("id")!! }
                        val kIds = wand.scoreDocs.map { docIdOf(kSearcher, it.docId) }
                        assertEquals(lIds, kIds, "$name: WAND vs Lucene 10.6 top-10 IDs")
                        for ((lHit, kHit) in lTop.scoreDocs.zip(wand.scoreDocs)) {
                            assertTrue(
                                abs(lHit.score - kHit.score) < 1e-4,
                                "$name: score mismatch ${lHit.score} vs ${kHit.score}",
                            )
                        }
                    }
                }
            }
        }
    }
}
