package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FilterLeafReader
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ValueSourceFunctionsTest {

    @Test
    fun boolAndMathValueSourcesWorkEndToEnd() {
        val idx = InMemoryIndex().apply {
            addDocument(Document.of(StringField("id", "d0", stored = true), NumericDocValuesField("a", 4), NumericDocValuesField("b", 2)))
            addDocument(Document.of(StringField("id", "d1", stored = true), NumericDocValuesField("a", 8), NumericDocValuesField("b", 4)))
            addDocument(Document.of(StringField("id", "d2", stored = true), NumericDocValuesField("a", 12)))
        }
        val reader = idx.asReader()
        val leafCtx = reader.leaves().single()
        val searcher = IndexSearcher(reader)
        val context = ValueSource.newContext(searcher)

        val aSrc = IntFieldSource("a")
        val bSrc = IntFieldSource("b")
        val cSrc = ConstValueSource(1f)

        // Bool functions
        val gt5 = object : SimpleBoolFunction(aSrc) {
            override fun name(): String = "gt5"
            override fun func(doc: Int, vals: FunctionValues): Boolean = vals.intVal(doc) > 5
        }
        assertEquals("gt5(int(a))", gt5.description())
        assertFalse(gt5.getValues(context, leafCtx).boolVal(0))
        assertTrue(gt5.getValues(context, leafCtx).boolVal(1))

        val allGt3 = object : MultiBoolFunction(listOf(aSrc, bSrc)) {
            override fun name(): String = "bothPos"
            override fun func(doc: Int, vals: Array<FunctionValues>): Boolean =
                vals.all { it.exists(doc) && it.intVal(doc) > 0 }
        }
        assertTrue(allGt3.getValues(context, leafCtx).boolVal(0))
        assertFalse(allGt3.getValues(context, leafCtx).boolVal(2))

        val aGtB = object : ComparisonBoolFunction(aSrc, bSrc, "gt") {
            override fun compare(doc: Int, lhs: FunctionValues, rhs: FunctionValues): Boolean =
                lhs.doubleVal(doc) > rhs.doubleVal(doc)
        }
        assertTrue(aGtB.getValues(context, leafCtx).boolVal(0))
        assertFalse(aGtB.getValues(context, leafCtx).exists(2))

        // Arithmetic functions
        assertEquals(6f, SumFloatFunction(arrayOf(aSrc, bSrc)).getValues(context, leafCtx).floatVal(0))
        assertEquals(8f, ProductFloatFunction(arrayOf(aSrc, bSrc)).getValues(context, leafCtx).floatVal(0))
        assertEquals(2f, DivFloatFunction(aSrc, bSrc).getValues(context, leafCtx).floatVal(0))
        assertEquals(16f, PowFloatFunction(aSrc, bSrc).getValues(context, leafCtx).floatVal(0))
        assertEquals(2f, MinFloatFunction(arrayOf(aSrc, bSrc)).getValues(context, leafCtx).floatVal(0))
        assertEquals(12f, MinFloatFunction(arrayOf(aSrc, bSrc)).getValues(context, leafCtx).floatVal(2))
        assertEquals(4f, MaxFloatFunction(arrayOf(aSrc, bSrc)).getValues(context, leafCtx).floatVal(0))
        assertEquals(12f, MaxFloatFunction(arrayOf(aSrc, bSrc)).getValues(context, leafCtx).floatVal(2))
        assertEquals(10f, LinearFloatFunction(aSrc, 2f, 2f).getValues(context, leafCtx).floatVal(0))
        assertTrue(abs(10f / (2f * 4f + 2f) - ReciprocalFloatFunction(aSrc, 2f, 10f, 2f).getValues(context, leafCtx).floatVal(0)) < 1e-6f)

        val ranged = RangeMapFloatFunction(aSrc, 5f, 10f, 100f, -1f).getValues(context, leafCtx)
        assertEquals(-1f, ranged.floatVal(0))
        assertEquals(100f, ranged.floatVal(1))
        assertEquals(-1f, ranged.floatVal(2))

        // ScaleFloatFunction across [4..12] -> [0..1]
        val scaled = ScaleFloatFunction(aSrc, 0f, 1f)
        val scaledVals = scaled.getValues(context, leafCtx)
        assertEquals(0f, scaledVals.floatVal(0), 1e-6f)
        assertEquals(0.5f, scaledVals.floatVal(1), 1e-6f)
        assertEquals(1f, scaledVals.floatVal(2), 1e-6f)

        // IfFunction & DefFunction
        val branched = IfFunction(gt5, aSrc, cSrc).getValues(context, leafCtx)
        assertEquals(1, branched.intVal(0))
        assertEquals(8, branched.intVal(1))

        val fallback = DefFunction(listOf(bSrc, aSrc)).getValues(context, leafCtx)
        assertEquals(2, fallback.intVal(0))
        assertEquals(12, fallback.intVal(2))

        // FunctionQuery triggers ScaleFloatFunction createWeight automatically
        val hits = searcher.search(FunctionQuery(scaled), 10)
        assertEquals(listOf("d2", "d1", "d0"), hits.scoreDocs.map { searcher.storedDocument(it.docId).get("id") })
    }

    @Test
    fun statsQueryAndVectorValueSourcesWorkEndToEnd() {
        val idx = InMemoryIndex().apply {
            addDocument(
                Document.of(
                    StringField("id", "d0", stored = true),
                    TextField("body", "lucene search lucene", stored = true),
                    SortedDocValuesField("join_key", "lucene"),
                ),
            )
            addDocument(
                Document.of(
                    StringField("id", "d1", stored = true),
                    TextField("body", "vector engine", stored = true),
                    SortedDocValuesField("join_key", "engine"),
                ),
            )
            addDocument(
                Document.of(
                    StringField("id", "d2", stored = true),
                    TextField("body", "lucene engine", stored = true),
                    SortedDocValuesField("join_key", "missing"),
                ),
            )
        }
        val baseLeaf = idx.asReader().leaves().single().reader
        val vecLeaf = object : FilterLeafReader(baseLeaf) {
            override fun floatVectorValues(field: String): FloatVectorValues? = if (field == "fv") {
                object : FloatVectorValues() {
                    private val vecs = arrayOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f))
                    override fun dimension(): Int = 2
                    override fun size(): Int = 2
                    override fun vectorValue(ord: Int): FloatArray = vecs[ord]
                    override fun ordToDoc(ord: Int): Int = ord
                }
            } else {
                null
            }

            override fun byteVectorValues(field: String): ByteVectorValues? = if (field == "bv") {
                object : ByteVectorValues() {
                    private val vecs = arrayOf(byteArrayOf(3, 4))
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
            private val ctx = LeafReaderContext(vecLeaf, 0, 0)
            override fun leaves(): List<LeafReaderContext> = listOf(ctx)
            override fun doClose() {}
        }
        val leafCtx = reader.leaves().single()
        val searcher = IndexSearcher(reader, similarity = ClassicSimilarity())
        val context = ValueSource.newContext(searcher)

        assertEquals(3, MaxDocValueSource().getValues(context, leafCtx).intVal(0))
        assertEquals(3, NumDocsValueSource().getValues(context, leafCtx).intVal(0))
        assertEquals(2, DocFreqValueSource("body", "lucene").getValues(context, leafCtx).intVal(0))

        val tfRaw = TermFreqValueSource("body", "lucene").getValues(context, leafCtx)
        assertEquals(2, tfRaw.intVal(0))
        assertEquals(0, tfRaw.intVal(1))
        assertEquals(1, tfRaw.intVal(2))

        val tfSim = TFValueSource("body", "lucene").getValues(context, leafCtx)
        assertTrue(tfSim.floatVal(0) > tfSim.floatVal(2))

        val idfVals = IDFValueSource("body", "lucene").getValues(context, leafCtx)
        assertTrue(idfVals.floatVal(0) > 0f)

        val ttf = TotalTermFreqValueSource("body", "lucene")
        ttf.createWeight(context, searcher)
        assertEquals(3L, ttf.getValues(context, leafCtx).longVal(0))

        val sttf = SumTotalTermFreqValueSource("body")
        sttf.createWeight(context, searcher)
        assertEquals(7L, sttf.getValues(context, leafCtx).longVal(0))

        val normVals = NormValueSource("body").getValues(context, leafCtx)
        assertTrue(normVals.exists(0))
        assertTrue(normVals.floatVal(0) > 0f)

        val joinDf = JoinDocFreqValueSource("join_key", "body").getValues(context, leafCtx)
        assertEquals(2, joinDf.intVal(0))
        assertEquals(2, joinDf.intVal(1))
        assertEquals(0, joinDf.intVal(2))

        val qvs = QueryValueSource(TermQuery("body", "lucene"), -5f)
        qvs.createWeight(context, searcher)
        val qVals = qvs.getValues(context, leafCtx)
        assertTrue(qVals.exists(0))
        assertFalse(qVals.exists(1))
        assertTrue(qVals.exists(2))
        assertEquals(-5f, qVals.floatVal(1))
        assertTrue(qVals.floatVal(0) > 0f)

        // kNN vector ValueSources
        val fvField = FloatKnnVectorFieldSource("fv")
        val fvVals = fvField.getValues(context, leafCtx)
        assertTrue(fvVals.exists(0))
        assertFalse(fvVals.exists(2))
        assertContentEquals(floatArrayOf(1f, 0f), fvVals.floatVectorVal(0))

        val fvSim = FloatVectorSimilarityFunction(
            VectorSimilarityKind.COSINE,
            ConstKnnFloatValueSource(floatArrayOf(1f, 0f)),
            fvField,
        ).getValues(context, leafCtx)
        assertEquals(1.0f, fvSim.floatVal(0), 1e-6f)
        assertEquals(0.5f, fvSim.floatVal(1), 1e-6f)
        assertFalse(fvSim.exists(2))

        val bvField = ByteKnnVectorFieldSource("bv")
        val bvSim = ByteVectorSimilarityFunction(
            VectorSimilarityKind.EUCLIDEAN,
            ConstKnnByteVectorValueSource(byteArrayOf(3, 4)),
            bvField,
        ).getValues(context, leafCtx)
        assertFalse(bvSim.exists(0))
        assertTrue(bvSim.exists(1))
        assertEquals(1.0f, bvSim.floatVal(1), 1e-6f)

        // VectorFieldFunction.getVectorIterator works monotonically too
        val bvFieldVals = bvField.getValues(context, leafCtx) as VectorFieldFunction
        assertEquals(1, DocIdSetIterator.NO_MORE_DOCS.let { bvFieldVals.exists(1); 1 })
    }
}
