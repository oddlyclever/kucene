package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.MultiReader
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ExtendedFunctionValuesTest {

    @Test
    fun functionQueryAndArithmeticConditionalValueSourcesWork() {
        val index = InMemoryIndex().apply {
            addDocument(
                Document(
                    listOf(
                        StringField("id", "d0", stored = true),
                        TextField("body", "apple banana apple"),
                        NumericDocValuesField("a", 4L),
                        DoubleDocValuesField("b", 2.0),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("id", "d1", stored = true),
                        TextField("body", "banana cherry"),
                        NumericDocValuesField("a", 8L),
                        // b missing on d1
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("id", "d2", stored = true),
                        TextField("body", "apple"),
                        NumericDocValuesField("a", -5L),
                        DoubleDocValuesField("b", 5.0),
                    ),
                ),
            )
        }
        val searcher = IndexSearcher(index.asReader())

        // FunctionQuery clamps negative/missing values at 0.0 and applies boost
        val fq = searcher.search(FunctionQuery(DoubleValuesSource.fromLongField("a")), 10)
        assertEquals(3, fq.totalHits)
        val byDoc = fq.scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(4.0, byDoc[0])
        assertEquals(8.0, byDoc[1])
        assertEquals(0.0, byDoc[2])

        val boosted = searcher.search(BoostQuery(FunctionQuery(DoubleValuesSource.fromLongField("a")), 2.5f), 10)
        assertEquals(20.0, boosted.scoreDocs.first { it.docId == 1 }.score.toDouble())

        // Sum, Product, Div, Pow, Min, Max
        val srcA = DoubleValuesSource.fromLongField("a")
        val srcB = DoubleValuesSource.fromDoubleField("b")
        val sum = searcher.search(FunctionQuery(DoubleValuesSource.sum(srcA, srcB)), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(6.0, sum[0])
        assertEquals(8.0, sum[1]) // missing b defaults to 0f in SumFloatFunction/FunctionQuery

        val product = searcher.search(FunctionQuery(DoubleValuesSource.product(srcA, srcB)), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(8.0, product[0])
        assertEquals(0.0, product[1])

        val div = searcher.search(FunctionQuery(DoubleValuesSource.div(srcA, srcB)), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(2.0, div[0])

        val pow = searcher.search(FunctionQuery(DoubleValuesSource.pow(srcB, DoubleValuesSource.constant(3.0))), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(8.0, pow[0])
        assertEquals(125.0, pow[2])

        val minRes = searcher.search(FunctionQuery(DoubleValuesSource.min(srcA, srcB)), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(2.0, minRes[0])
        assertEquals(8.0, minRes[1]) // Min ignores missing b!

        val maxRes = searcher.search(FunctionQuery(DoubleValuesSource.max(srcA, srcB)), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(4.0, maxRes[0])
        assertEquals(8.0, maxRes[1])
        assertEquals(5.0, maxRes[2])

        // Linear & Reciprocal
        val linear = searcher.search(FunctionQuery(DoubleValuesSource.linear(srcA, 2.0f, 1.0f)), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(9.0, linear[0])
        val recip = searcher.search(FunctionQuery(DoubleValuesSource.reciprocal(srcB, 1.0f, 10.0f, 2.0f)), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(2.5, recip[0]) // 10 / (2 + 2)

        // RangeMap, Scale, Def, If
        val rangeMap = searcher.search(
            FunctionQuery(
                DoubleValuesSource.rangeMap(srcA, 0.0f, 5.0f, DoubleValuesSource.constant(100.0), DoubleValuesSource.constant(1.0)),
            ),
            10,
        ).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(100.0, rangeMap[0])
        assertEquals(1.0, rangeMap[1])
        assertEquals(1.0, rangeMap[2])

        val scaled = searcher.search(FunctionQuery(DoubleValuesSource.scale(srcA, 0.0f, 13.0f)), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        // min = -5, max = 8 -> range = 13 -> scaled = a + 5
        assertEquals(9.0, scaled[0])
        assertEquals(13.0, scaled[1])
        assertEquals(0.0, scaled[2])

        val defRes = searcher.search(FunctionQuery(DoubleValuesSource.def(srcB, DoubleValuesSource.constant(42.0))), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(2.0, defRes[0])
        assertEquals(42.0, defRes[1])

        val ifRes = searcher.search(
            FunctionQuery(DoubleValuesSource.ifValue(srcB, DoubleValuesSource.constant(10.0), DoubleValuesSource.constant(99.0))),
            10,
        ).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(10.0, ifRes[0])
        assertEquals(99.0, ifRes[1]) // missing cond -> false branch

        // Term / corpus stats
        val maxDoc = searcher.search(FunctionQuery(DoubleValuesSource.maxDoc()), 10).scoreDocs.first().score.toDouble()
        val numDocs = searcher.search(FunctionQuery(DoubleValuesSource.numDocs()), 10).scoreDocs.first().score.toDouble()
        assertEquals(3.0, maxDoc)
        assertEquals(3.0, numDocs)

        val df = searcher.search(FunctionQuery(DoubleValuesSource.docFreq("body", "apple")), 10).scoreDocs.first().score.toDouble()
        val ttf = searcher.search(FunctionQuery(DoubleValuesSource.totalTermFreq("body", "apple")), 10).scoreDocs.first().score.toDouble()
        val sumTtf = searcher.search(FunctionQuery(DoubleValuesSource.sumTotalTermFreq("body")), 10).scoreDocs.first().score.toDouble()
        assertEquals(2.0, df)
        assertEquals(3.0, ttf)
        assertEquals(6.0, sumTtf)

        val tf = searcher.search(FunctionQuery(DoubleValuesSource.termFreq("body", "apple")), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(2.0, tf[0])
        assertEquals(0.0, tf[1])
        assertEquals(1.0, tf[2])

        assertTrue(searcher.explain(FunctionQuery(srcA), 0).isMatch)
    }

    @Test
    fun vectorSimilarityValueSourcesWork() {
        val leaf = object : LeafReader() {
            override val maxDoc: Int = 2
            override val numDocs: Int = 2
            override val liveDocs = null
            override val fieldInfos = com.oddlyclever.kucene.store.index.FieldInfos(emptyList())
            override fun terms(field: String): Terms? = null
            override fun norms(field: String): NumericDocValues? = null
            override fun storedFields(): StoredFields = object : StoredFields {
                override fun document(docId: Int): StoredDocument = StoredDocument(emptyList())
            }
            override fun close() {}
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
                    private val vecs = arrayOf(byteArrayOf(3, 4), byteArrayOf(-3, -4))
                    override fun dimension(): Int = 2
                    override fun size(): Int = 1 // only doc 1 has a byte vector
                    override fun vectorValue(ord: Int): ByteArray = vecs[ord]
                    override fun ordToDoc(ord: Int): Int = 1
                }
            } else {
                null
            }
        }
        val searcher = IndexSearcher(MultiReader(listOf(object : IndexReader() {
            private val ctx = listOf(LeafReaderContext(leaf, 0, 0))
            override fun leaves(): List<LeafReaderContext> = ctx
            override fun doClose() {}
        })))

        val fHits = searcher.search(
            FunctionQuery(DoubleValuesSource.floatVectorSimilarity("fv", floatArrayOf(1f, 0f), VectorSimilarityKind.COSINE)),
            10,
        ).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertTrue(abs(1.0 - fHits.getValue(0)) < 1e-6)
        assertTrue(abs(0.5 - fHits.getValue(1)) < 1e-6)

        val bHits = searcher.search(
            FunctionQuery(DoubleValuesSource.byteVectorSimilarity("bv", byteArrayOf(3, 4), VectorSimilarityKind.EUCLIDEAN)),
            10,
        ).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(0.0, bHits[0]) // missing vector -> 0.0
        assertEquals(1.0, bHits[1]) // identical -> 1 / (1 + 0) = 1.0
    }

    private fun floatToSortableInt(value: Float): Long {
        val bits = value.toRawBits()
        return (bits xor ((bits shr 31) and 0x7fffffff)).toLong()
    }

    private fun doubleToSortableLong(value: Double): Long {
        val bits = value.toRawBits()
        return bits xor ((bits shr 63) and 0x7fffffffffffffffL)
    }

    @Test
    fun booleanMultiValuedSimilarityAndJoinDocFreqValueSourcesWork() {
        val index = InMemoryIndex().apply {
            addDocument(
                Document(
                    listOf(
                        StringField("id", "d0", stored = true),
                        TextField("body", "alpha beta alpha"),
                        SortedDocValuesField("tag", "alpha"),
                        NumericDocValuesField("a", 5L),
                        DoubleDocValuesField("b", 5.0),
                        SortedNumericDocValuesField("mi", 10L),
                        SortedNumericDocValuesField("mi", 30L),
                        SortedNumericDocValuesField("ml", 100L),
                        SortedNumericDocValuesField("ml", 200L),
                        SortedNumericDocValuesField("mf", floatToSortableInt(-1.5f)),
                        SortedNumericDocValuesField("mf", floatToSortableInt(3.5f)),
                        SortedNumericDocValuesField("md", doubleToSortableLong(2.25)),
                        SortedNumericDocValuesField("md", doubleToSortableLong(8.75)),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("id", "d1", stored = true),
                        TextField("body", "gamma"),
                        SortedDocValuesField("tag", "gamma"),
                        NumericDocValuesField("a", 8L),
                        // b missing, multi-valued fields missing
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("id", "d2", stored = true),
                        TextField("body", "alpha delta epsilon zeta"),
                        // tag missing
                        NumericDocValuesField("a", 2L),
                        DoubleDocValuesField("b", 5.0),
                        SortedNumericDocValuesField("mi", 7L),
                    ),
                ),
            )
        }
        val defaultSearcher = IndexSearcher(index.asReader())

        // MultiValuedField selectors & decoding
        val miMin = defaultSearcher.search(FunctionQuery(DoubleValuesSource.fromMultiValuedIntField("mi", SortedNumericSelector.Min)), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        val miMax = defaultSearcher.search(FunctionQuery(DoubleValuesSource.fromMultiValuedIntField("mi", SortedNumericSelector.Max)), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(10.0, miMin[0])
        assertEquals(0.0, miMin[1])
        assertEquals(7.0, miMin[2])
        assertEquals(30.0, miMax[0])

        val mlMax = defaultSearcher.search(FunctionQuery(DoubleValuesSource.fromMultiValuedLongField("ml", SortedNumericSelector.Max)), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(200.0, mlMax[0])

        val mfMin = defaultSearcher.search(FunctionQuery(DoubleValuesSource.fromMultiValuedFloatField("mf", SortedNumericSelector.Min)), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        val mfMax = defaultSearcher.search(FunctionQuery(DoubleValuesSource.fromMultiValuedFloatField("mf", SortedNumericSelector.Max)), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(0.0, mfMin[0]) // negative -1.5 clamped at 0.0 by FunctionQuery
        assertEquals(3.5, mfMax[0])

        val mdMin = defaultSearcher.search(FunctionQuery(DoubleValuesSource.fromMultiValuedDoubleField("md", SortedNumericSelector.Min)), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        val mdMax = defaultSearcher.search(FunctionQuery(DoubleValuesSource.fromMultiValuedDoubleField("md", SortedNumericSelector.Max)), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(2.25, mdMin[0])
        assertEquals(8.75, mdMax[0])

        // Existence-aware Def over missing multi-valued field vs present doc
        val defMi = defaultSearcher.search(FunctionQuery(DoubleValuesSource.def(DoubleValuesSource.fromMultiValuedIntField("mi"), DoubleValuesSource.constant(99.0))), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(10.0, defMi[0])
        assertEquals(99.0, defMi[1])

        // Compare / Not / Exists / And / Or / Xor
        val srcA = DoubleValuesSource.fromLongField("a")
        val srcB = DoubleValuesSource.fromDoubleField("b")
        fun evalBool(src: DoubleValuesSource): Map<Int, Double> =
            defaultSearcher.search(FunctionQuery(src), 10).scoreDocs.associate { it.docId to it.score.toDouble() }

        assertEquals(mapOf(0 to 1.0, 1 to 0.0, 2 to 0.0), evalBool(DoubleValuesSource.eq(srcA, srcB)))
        assertEquals(mapOf(0 to 0.0, 1 to 1.0, 2 to 1.0), evalBool(DoubleValuesSource.ne(srcA, srcB)))
        assertEquals(mapOf(0 to 0.0, 1 to 0.0, 2 to 1.0), evalBool(DoubleValuesSource.lt(srcA, srcB)))
        assertEquals(mapOf(0 to 1.0, 1 to 0.0, 2 to 1.0), evalBool(DoubleValuesSource.lte(srcA, srcB)))
        assertEquals(mapOf(0 to 0.0, 1 to 1.0, 2 to 0.0), evalBool(DoubleValuesSource.gt(srcA, srcB)))
        assertEquals(mapOf(0 to 1.0, 1 to 1.0, 2 to 0.0), evalBool(DoubleValuesSource.gte(srcA, srcB)))

        assertEquals(mapOf(0 to 1.0, 1 to 0.0, 2 to 1.0), evalBool(DoubleValuesSource.exists(srcB)))
        assertEquals(mapOf(0 to 0.0, 1 to 1.0, 2 to 0.0), evalBool(DoubleValuesSource.not(srcB)))
        assertEquals(
            mapOf(0 to 1.0, 1 to 0.0, 2 to 0.0),
            evalBool(DoubleValuesSource.and(DoubleValuesSource.exists(srcB), DoubleValuesSource.gte(srcA, DoubleValuesSource.constant(5.0)))),
        )
        assertEquals(
            mapOf(0 to 1.0, 1 to 1.0, 2 to 0.0),
            evalBool(DoubleValuesSource.or(DoubleValuesSource.gt(srcA, srcB), DoubleValuesSource.eq(srcA, srcB))),
        )
        assertEquals(
            mapOf(0 to 0.0, 1 to 1.0, 2 to 1.0),
            evalBool(DoubleValuesSource.xor(DoubleValuesSource.exists(srcB), DoubleValuesSource.gt(srcA, DoubleValuesSource.constant(3.0)))),
        )

        // Compare inside FunctionMatchQuery excludes docs with missing operands
        val eqMatch = defaultSearcher.search(FunctionMatchQuery(DoubleValuesSource.lte(srcA, srcB)) { it > 0.0 }, 10).scoreDocs.map { it.docId }.sorted()
        assertEquals(listOf(0, 2), eqMatch)

        // JoinDocFreq
        val jdf = evalBool(DoubleValuesSource.joinDocFreq("tag", "body"))
        assertEquals(2.0, jdf[0]) // "alpha" appears in d0 and d2
        assertEquals(1.0, jdf[1]) // "gamma" appears in d1
        assertEquals(0.0, jdf[2]) // missing tag -> 0.0

        // Similarity-backed Idf, Tf, Norm require ClassicSimilarity or SweetSpotSimilarity
        assertFailsWith<UnsupportedOperationException> {
            defaultSearcher.search(FunctionQuery(DoubleValuesSource.idf("body", "alpha")), 10)
        }
        assertFailsWith<UnsupportedOperationException> {
            defaultSearcher.search(FunctionQuery(DoubleValuesSource.tf("body", "alpha")), 10)
        }
        assertFailsWith<UnsupportedOperationException> {
            defaultSearcher.search(FunctionQuery(DoubleValuesSource.norm("body")), 10)
        }

        val classicSearcher = IndexSearcher(index.asReader(), similarity = ClassicSimilarity())
        val idfScore = classicSearcher.search(FunctionQuery(DoubleValuesSource.idf("body", "alpha")), 10).scoreDocs.first().score.toDouble()
        val expectedIdf = Float.fromBits((kotlin.math.ln((3 + 1) / (2 + 1).toDouble()) + 1.0).toFloat().toRawBits()).toDouble()
        assertEquals(expectedIdf, idfScore)

        val tfClassic = classicSearcher.search(FunctionQuery(DoubleValuesSource.tf("body", "alpha")), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(Float.fromBits(kotlin.math.sqrt(2.0).toFloat().toRawBits()).toDouble(), tfClassic[0])
        assertEquals(0.0, tfClassic[1])
        assertEquals(1.0, tfClassic[2])

        val normClassic = classicSearcher.search(FunctionQuery(DoubleValuesSource.norm("body")), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertTrue(normClassic.getValue(0) > normClassic.getValue(2)) // d0 shorter than d2 -> larger norm

        val sweet = SweetSpotSimilarity().apply {
            setBaselineTfFactors(2.0f, 1.5f)
            setLengthNormFactors(1, 2, 0.5f)
        }
        val sweetSearcher = IndexSearcher(index.asReader(), similarity = sweet)
        val tfSweet = sweetSearcher.search(FunctionQuery(DoubleValuesSource.tf("body", "alpha")), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(sweet.tf(2.0f).toDouble(), tfSweet[0])
        val normSweet = sweetSearcher.search(FunctionQuery(DoubleValuesSource.norm("body")), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertTrue(normSweet.getValue(1) >= normSweet.getValue(0))
    }
}
