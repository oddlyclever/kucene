package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ScorableSortAndVectorValuesTest {

    @Test
    fun filterScorableAndScoreCachingWrappingScorerWork() {
        var scoreCalls = 0
        var curRawScore = 1.5f
        val inner = object : Scorable() {
            override fun score(): Float {
                scoreCalls++
                return curRawScore
            }

            override fun smoothingScore(docId: Int): Float = docId * 0.25f
        }

        val filtered = FilterScorable(inner)
        assertSame(inner, filtered.getDelegate())
        assertEquals(1.5f, filtered.score())
        assertEquals(1.0f, filtered.smoothingScore(4))
        filtered.minCompetitiveScore = 3.0f
        assertEquals(0f, inner.minCompetitiveScore)

        scoreCalls = 0
        val recordedScores = ArrayList<Float>()
        var observedMinCompetitive = 0f
        val baseLeaf = object : LeafCollector {
            private lateinit var s: Scorable
            override fun setScorer(scorer: Scorable) {
                s = scorer
            }

            override fun collect(doc: Int) {
                // Request score three times for the same document; delegate should only be invoked once.
                val a = s.score()
                val b = s.score()
                val c = s.score()
                assertEquals(a, b)
                assertEquals(b, c)
                recordedScores.add(a)
                s.minCompetitiveScore = doc * 0.5f
                observedMinCompetitive = s.minCompetitiveScore
            }
        }

        val wrapped = ScoreCachingWrappingScorer.wrap(baseLeaf)
        assertSame(wrapped, ScoreCachingWrappingScorer.wrap(wrapped))
        wrapped.setScorer(inner)
        wrapped.collect(0)
        curRawScore = 4.25f
        wrapped.collect(2)

        assertEquals(listOf(1.5f, 4.25f), recordedScores)
        assertEquals(2, scoreCalls)
        assertEquals(1.0f, inner.minCompetitiveScore)
        assertEquals(1.0f, observedMinCompetitive)
    }

    @Test
    fun nonPruningSortFieldWrapsAndSortsIdentically() {
        val base = SortField.Numeric("rank", reverse = true, missingValue = -1L)
        val noPrune = SortField.withoutPruning(base)
        assertTrue(noPrune is NonPruningSortField)
        assertSame(noPrune, SortField.withoutPruning(noPrune))
        assertSame(base, (noPrune as NonPruningSortField).delegate)
        assertTrue(noPrune.reverse)
        assertEquals(noPrune, SortField.withoutPruning(SortField.Numeric("rank", reverse = true, missingValue = -1L)))
        assertEquals(
            noPrune.hashCode(),
            SortField.withoutPruning(SortField.Numeric("rank", reverse = true, missingValue = -1L)).hashCode(),
        )
        assertNotEquals<SortField>(base, noPrune)
        assertTrue(noPrune.toString().contains("(no pruning)"))

        val index = InMemoryIndex().apply {
            addDocument(Document.of(StringField("id", "d0", true), NumericDocValuesField("rank", 10L)))
            addDocument(Document.of(StringField("id", "d1", true), NumericDocValuesField("rank", 50L)))
            addDocument(Document.of(StringField("id", "d2", true)))
        }
        val searcher = IndexSearcher(index.asReader())
        val plainHits = searcher.search(MatchAllDocsQuery, 10, Sort.of(base))
        val noPruneHits = searcher.search(MatchAllDocsQuery, 10, Sort.of(noPrune))
        assertEquals(plainHits.scoreDocs.map { it.docId }, noPruneHits.scoreDocs.map { it.docId })
        assertEquals(listOf(1, 0, 2), noPruneHits.scoreDocs.map { it.docId })

        val tfc = searcher.search(MatchAllDocsQuery, TopFieldCollectorManager(Sort.of(noPrune), 10))
        assertEquals(listOf(1, 0, 2), tfc.fieldDocs.map { it.docId })
    }

    @Test
    fun vectorSimilarityValuesSourcesAndDoubleValuesWork() {
        assertFalse(DoubleValues.EMPTY.advanceExact(0))
        assertFailsWith<UnsupportedOperationException> { DoubleValues.EMPTY.doubleValue() }

        val leaf = object : LeafReader() {
            override val maxDoc: Int = 3
            override val numDocs: Int = 3
            override val liveDocs = null
            override val fieldInfos = FieldInfos(
                listOf(
                    FieldInfo(
                        name = "fv",
                        number = 0,
                        vectorDimension = 2,
                        vectorEncoding = VectorEncoding.FLOAT32,
                        vectorSimilarity = VectorSimilarityKind.COSINE,
                    ),
                    FieldInfo(
                        name = "bv",
                        number = 1,
                        vectorDimension = 2,
                        vectorEncoding = VectorEncoding.BYTE,
                        vectorSimilarity = VectorSimilarityKind.DOT_PRODUCT,
                    ),
                ),
            )

            override fun terms(field: String): Terms? = null
            override fun norms(field: String): NumericDocValues? = null
            override fun storedFields(): StoredFields = object : StoredFields {
                override fun document(docId: Int): StoredDocument = StoredDocument(emptyList())
            }

            override fun close() {}

            override fun floatVectorValues(field: String): FloatVectorValues? = if (field == "fv") {
                object : FloatVectorValues() {
                    private val vecs = arrayOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f))
                    private val docs = intArrayOf(0, 2)
                    override fun dimension(): Int = 2
                    override fun size(): Int = 2
                    override fun vectorValue(ord: Int): FloatArray = vecs[ord]
                    override fun ordToDoc(ord: Int): Int = docs[ord]
                }
            } else {
                null
            }

            override fun byteVectorValues(field: String): ByteVectorValues? = if (field == "bv") {
                object : ByteVectorValues() {
                    private val vecs = arrayOf(byteArrayOf(2, 1))
                    override fun dimension(): Int = 2
                    override fun size(): Int = 1
                    override fun vectorValue(ord: Int): ByteArray = vecs[ord]
                    override fun ordToDoc(ord: Int): Int = 1
                }
            } else {
                null
            }
        }
        val reader = object : IndexReader() {
            private val leavesList = listOf(LeafReaderContext(leaf, 0, 0))
            override fun leaves(): List<LeafReaderContext> = leavesList
            override fun doClose() {}
        }
        val ctx = reader.leaves().single()

        val fSrc = FloatVectorSimilarityValuesSource(floatArrayOf(1f, 0f), "fv")
        assertEquals(fSrc, DoubleValuesSource.similarityToQueryVector(floatArrayOf(1f, 0f), "fv"))
        assertEquals(fSrc.hashCode(), DoubleValuesSource.similarityToQueryVector(floatArrayOf(1f, 0f), "fv").hashCode())
        assertTrue(fSrc.toString().contains("FloatVectorSimilarityValuesSource"))

        val fDv = DoubleValuesSource.similarityToQueryVector(ctx, floatArrayOf(1f, 0f), "fv")
        assertTrue(fDv.advanceExact(0))
        assertTrue(abs(1.0 - fDv.doubleValue()) < 1e-6)
        assertFalse(fDv.advanceExact(1))
        assertTrue(fDv.advanceExact(2))
        assertTrue(abs(0.5 - fDv.doubleValue()) < 1e-6)

        val bDv = DoubleValuesSource.similarityToQueryVector(ctx, byteArrayOf(3, 4), "bv")
        assertFalse(bDv.advanceExact(0))
        assertTrue(bDv.advanceExact(1))
        assertTrue(bDv.doubleValue() > 0.5)
        assertFalse(DoubleValuesSource.similarityToQueryVector(ctx, byteArrayOf(1, 1), "missing").advanceExact(0))

        val searcher = IndexSearcher(reader)
        val fqHits = searcher.search(FunctionQuery(fSrc), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertTrue(abs(1.0 - fqHits.getValue(0)) < 1e-6)
        assertEquals(0.0, fqHits[1])
        assertTrue(abs(0.5 - fqHits.getValue(2)) < 1e-6)

        val bHits = searcher.search(
            FunctionQuery(DoubleValuesSource.similarityToQueryVector(byteArrayOf(3, 4), "bv")),
            10,
        ).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(0.0, bHits[0])
        assertTrue(bHits.getValue(1) > 0.5)
    }
}
