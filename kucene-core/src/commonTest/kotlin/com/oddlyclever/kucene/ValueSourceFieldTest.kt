package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FilterLeafReader
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ValueSourceFieldTest {

    @Test
    fun constantsAndDocValuesConversionsWork() {
        val idx = InMemoryIndex().apply {
            addDocument(Document.of(StringField("id", "d0", stored = true)))
            addDocument(Document.of(StringField("id", "d1", stored = true)))
        }
        val reader = idx.asReader()
        val leafCtx = reader.leaves().single()
        val searcher = IndexSearcher(reader)
        val context = ValueSource.newContext(searcher)

        val cf = ConstValueSource(3.5f)
        assertEquals("const(3.5)", cf.description())
        assertEquals(3, cf.getInt())
        assertEquals(3L, cf.getLong())
        assertEquals(3.5f, cf.getFloat())
        assertEquals(3.5, cf.getDouble())
        assertEquals(3.5f, cf.getNumber())
        assertTrue(cf.getBool())
        assertEquals(cf, ConstValueSource(3.5f))
        assertNotEquals(cf, ConstValueSource(4.5f))

        val cfVals = cf.getValues(context, leafCtx)
        assertEquals(3.toByte(), cfVals.byteVal(0))
        assertEquals(3.toShort(), cfVals.shortVal(0))
        assertEquals(3, cfVals.intVal(0))
        assertEquals(3L, cfVals.longVal(0))
        assertEquals(3.5f, cfVals.floatVal(0))
        assertEquals(3.5, cfVals.doubleVal(0))
        assertTrue(cfVals.boolVal(0))
        assertEquals("3.5", cfVals.strVal(0))
        assertEquals(3.5f, cfVals.objectVal(0))

        val cd = DoubleConstValueSource(2.25)
        assertEquals("const(2.25)", cd.description())
        assertEquals(2.25, cd.getDouble())
        val cdVals = cd.getValues(context, leafCtx)
        assertEquals(2.25, cdVals.doubleVal(1))
        assertEquals(2.25f, cdVals.floatVal(1))
        assertEquals(2, cdVals.intVal(1))

        val lit = LiteralValueSource("hello")
        assertEquals("literal(hello)", lit.description())
        val litVals = lit.getValues(context, leafCtx)
        assertEquals("hello", litVals.strVal(0))
        assertEquals("hello", litVals.bytesVal(0)?.decodeToString())
        assertEquals("hello", litVals.objectVal(0))
        assertTrue(litVals.boolVal(0))

        val filler = cfVals.getValueFiller()
        filler.fillValue(0)
        assertEquals(3.5f, filler.getValue())
        assertEquals(3.5, cfVals.explain(0).value)

        // BoolDocValues custom implementation
        val boolSource = object : ValueSource() {
            override fun getValues(context: MutableMap<Any, Any>, readerContext: LeafReaderContext): FunctionValues =
                object : BoolDocValues(this) {
                    override fun boolVal(doc: Int): Boolean = doc % 2 == 0
                }

            override fun description(): String = "even"
            override fun equals(other: Any?): Boolean = this === other
            override fun hashCode(): Int = 1
        }
        val bVals = boolSource.getValues(context, leafCtx)
        assertEquals(1, bVals.intVal(0))
        assertEquals(0, bVals.intVal(1))
        assertEquals(1.0, bVals.doubleVal(0))
        assertEquals("even=true", bVals.toString(0))
        assertEquals("even=false", bVals.toString(1))
    }

    @Test
    fun fieldSourcesAndMultiValuedSourcesEvaluateAndSort() {
        val idx = InMemoryIndex().apply {
            addDocument(
                Document.of(
                    StringField("id", "d0", stored = true),
                    NumericDocValuesField("i", 10L),
                    NumericDocValuesField("l", 1000L),
                    FloatDocValuesField("f", 1.5f),
                    DoubleDocValuesField("d", 2.75),
                    BinaryDocValuesField("b", "bin0".encodeToByteArray()),
                    SortedDocValuesField("s", "beta"),
                    NumericDocValuesField("role", 1),
                    SortedSetDocValuesField("tags", "c"),
                    SortedSetDocValuesField("tags", "a"),
                    SortedNumericDocValuesField("mi", 5L),
                    SortedNumericDocValuesField("mi", 15L),
                    SortedNumericDocValuesField("ml", -20L),
                    SortedNumericDocValuesField("ml", 200L),
                    SortedNumericDocValuesField("mf", FloatPoint.sortableFloatInt(-3.5f).toLong()),
                    SortedNumericDocValuesField("mf", FloatPoint.sortableFloatInt(7.25f).toLong()),
                    SortedNumericDocValuesField("md", DoublePoint.sortableDoubleLong(-1.25)),
                    SortedNumericDocValuesField("md", DoublePoint.sortableDoubleLong(9.5)),
                ),
            )
            addDocument(
                Document.of(
                    StringField("id", "d1", stored = true),
                    NumericDocValuesField("i", 20L),
                    NumericDocValuesField("l", 2000L),
                    FloatDocValuesField("f", -4.5f),
                    DoubleDocValuesField("d", -8.25),
                    BinaryDocValuesField("b", "bin1".encodeToByteArray()),
                    SortedDocValuesField("s", "alpha"),
                    NumericDocValuesField("role", 2),
                    SortedSetDocValuesField("tags", "b"),
                    SortedSetDocValuesField("tags", "d"),
                    SortedNumericDocValuesField("mi", 2L),
                    SortedNumericDocValuesField("ml", 50L),
                    SortedNumericDocValuesField("mf", FloatPoint.sortableFloatInt(2.0f).toLong()),
                    SortedNumericDocValuesField("md", DoublePoint.sortableDoubleLong(4.0)),
                ),
            )
            addDocument(Document.of(StringField("id", "d2", stored = true)))
        }
        val reader = idx.asReader()
        val leafCtx = reader.leaves().single()
        val searcher = IndexSearcher(reader)
        val context = ValueSource.newContext(searcher)

        val iSrc = IntFieldSource("i")
        val iVals = iSrc.getValues(context, leafCtx)
        assertTrue(iVals.exists(0))
        assertEquals(10, iVals.intVal(0))
        assertEquals(20, iVals.intVal(1))
        assertFalse(iVals.exists(2))
        assertNull(iVals.objectVal(2))

        val lSrc = LongFieldSource("l")
        val lVals = lSrc.getValues(context, leafCtx)
        assertEquals(1000L, lVals.longVal(0))
        assertEquals(2000L, lVals.longVal(1))
        assertFalse(lVals.exists(2))

        val fSrc = FloatFieldSource("f")
        val fVals = fSrc.getValues(context, leafCtx)
        assertEquals(1.5f, fVals.floatVal(0))
        assertEquals(-4.5f, fVals.floatVal(1))

        val dSrc = DoubleFieldSource("d")
        val dVals = dSrc.getValues(context, leafCtx)
        assertEquals(2.75, dVals.doubleVal(0))
        assertEquals(-8.25, dVals.doubleVal(1))

        val bVals = BytesRefFieldSource("b").getValues(context, leafCtx)
        assertTrue(bVals.exists(0))
        assertEquals("bin0", bVals.bytesVal(0)?.decodeToString())
        assertEquals("bin1", bVals.strVal(1))
        assertFalse(bVals.exists(2))

        val sVals = BytesRefFieldSource("s").getValues(context, leafCtx)
        assertEquals("beta", sVals.strVal(0))
        assertEquals("alpha", sVals.strVal(1))
        assertEquals(2, sVals.numOrd())
        assertEquals(1, sVals.ordVal(0))
        assertEquals(0, sVals.ordVal(1))
        assertEquals(-1, sVals.ordVal(2))

        val enumSrc = EnumFieldSource(
            "role",
            mapOf(1 to "ADMIN", 2 to "USER"),
            mapOf("ADMIN" to 1, "USER" to 2),
        )
        val enumVals = enumSrc.getValues(context, leafCtx)
        assertEquals(1, enumVals.intVal(0))
        assertEquals("ADMIN", enumVals.strVal(0))
        assertEquals("USER", enumVals.strVal(1))
        val enumRange = enumVals.getRangeScorer(leafCtx, "USER", "USER", includeLower = true, includeUpper = true).iterator()
        assertEquals(1, enumRange.nextDoc())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, enumRange.nextDoc())

        val ssMin = SortedSetFieldSource("tags", SortedSetSelector.Min).getValues(context, leafCtx)
        val ssMax = SortedSetFieldSource("tags", SortedSetSelector.Max).getValues(context, leafCtx)
        assertEquals("a", ssMin.strVal(0))
        assertEquals("b", ssMin.strVal(1))
        assertEquals("c", ssMax.strVal(0))
        assertEquals("d", ssMax.strVal(1))

        assertEquals(5, MultiValuedIntFieldSource("mi", SortedNumericSelector.Min).getValues(context, leafCtx).intVal(0))
        assertEquals(15, MultiValuedIntFieldSource("mi", SortedNumericSelector.Max).getValues(context, leafCtx).intVal(0))
        assertEquals(-20L, MultiValuedLongFieldSource("ml", SortedNumericSelector.Min).getValues(context, leafCtx).longVal(0))
        assertEquals(200L, MultiValuedLongFieldSource("ml", SortedNumericSelector.Max).getValues(context, leafCtx).longVal(0))
        assertEquals(-3.5f, MultiValuedFloatFieldSource("mf", SortedNumericSelector.Min).getValues(context, leafCtx).floatVal(0))
        assertEquals(7.25f, MultiValuedFloatFieldSource("mf", SortedNumericSelector.Max).getValues(context, leafCtx).floatVal(0))
        assertEquals(-1.25, MultiValuedDoubleFieldSource("md", SortedNumericSelector.Min).getValues(context, leafCtx).doubleVal(0))
        assertEquals(9.5, MultiValuedDoubleFieldSource("md", SortedNumericSelector.Max).getValues(context, leafCtx).doubleVal(0))

        // Sorting via getSortField + FunctionQuery / FunctionRangeQuery bridges
        val sortedByI = searcher.search(MatchAllDocsQuery, 10, Sort.of(iSrc.getSortField(reverse = true)))
        assertEquals("d1", searcher.storedDocument(sortedByI.scoreDocs[0].docId).get("id"))

        val fnHits = searcher.search(FunctionQuery(iSrc), 10)
        assertEquals(20.0, fnHits.scoreDocs[0].score.toDouble())

        val rangeHits = searcher.search(FunctionRangeQuery(dSrc, lowerVal = 0.0, upperVal = 10.0), 10)
        assertEquals(listOf("d0"), rangeHits.scoreDocs.map { searcher.storedDocument(it.docId).get("id") })
    }

    @Test
    fun combinatorsVectorAndIndexReaderFunctionsWork() {
        val idx = InMemoryIndex().apply {
            addDocument(Document.of(StringField("id", "d0", stored = true), TextField("body", "lucene kucene lucene", stored = true), NumericDocValuesField("x", 2), NumericDocValuesField("y", 5)))
            addDocument(Document.of(StringField("id", "d1", stored = true), TextField("body", "deleted doc", stored = true), NumericDocValuesField("x", 4), NumericDocValuesField("y", 10)))
            addDocument(Document.of(StringField("id", "d2", stored = true), TextField("body", "lucene search", stored = true), NumericDocValuesField("x", 6), NumericDocValuesField("y", 1)))
        }
        val baseLeaf = idx.asReader().leaves().single().reader
        val filteredLeaf = object : FilterLeafReader(baseLeaf) {
            override val numDocs: Int get() = 2
            override val liveDocs: Bits = object : Bits {
                override val length: Int get() = 3
                override fun get(index: Int): Boolean = index != 1
            }
        }
        val reader = object : IndexReader() {
            private val ctx = LeafReaderContext(filteredLeaf, 0, 0)
            override fun leaves(): List<LeafReaderContext> = listOf(ctx)
            override fun doClose() {}
        }
        val leafCtx = reader.leaves().single()
        val searcher = IndexSearcher(reader)
        val context = ValueSource.newContext(searcher)

        val xSrc = IntFieldSource("x")
        val ySrc = IntFieldSource("y")
        val vec = VectorValueSource(listOf(xSrc, ySrc))
        assertEquals(2, vec.dimension())
        assertEquals("vector(int(x),int(y))", vec.description())
        val vecVals = vec.getValues(context, leafCtx)
        val fArr = FloatArray(2)
        val iArr = IntArray(2)
        val dArr = DoubleArray(2)
        vecVals.floatVal(0, fArr)
        vecVals.intVal(0, iArr)
        vecVals.doubleVal(2, dArr)
        assertContentEquals(floatArrayOf(2f, 5f), fArr)
        assertContentEquals(intArrayOf(2, 5), iArr)
        assertContentEquals(doubleArrayOf(6.0, 1.0), dArr)

        val doubled = object : SimpleFloatFunction(xSrc) {
            override fun name(): String = "twice"
            override fun func(doc: Int, vals: FunctionValues): Float = vals.floatVal(doc) * 2f
        }
        val diff = object : DualFloatFunction(ySrc, doubled) {
            override fun name(): String = "sub"
            override fun func(doc: Int, aVals: FunctionValues, bVals: FunctionValues): Float =
                aVals.floatVal(doc) - bVals.floatVal(doc)
        }
        val multiAvg = object : MultiFloatFunction(arrayOf(xSrc, ySrc)) {
            override fun name(): String = "avg2"
            override fun func(doc: Int, valsArr: Array<FunctionValues>): Float =
                (valsArr[0].floatVal(doc) + valsArr[1].floatVal(doc)) / 2f
        }

        assertEquals(4f, doubled.getValues(context, leafCtx).floatVal(0))
        assertEquals(1f, diff.getValues(context, leafCtx).floatVal(0))
        assertEquals(3.5f, multiAvg.getValues(context, leafCtx).floatVal(0))

        // IndexReaderFunctions
        fun evalSingle(src: DoubleValuesSource): Double =
            searcher.search(FunctionQuery(src), 10).scoreDocs.first().score.toDouble()

        assertEquals(2.0, evalSingle(IndexReaderFunctions.docFreq("body", "lucene")))
        assertEquals(3.0, evalSingle(IndexReaderFunctions.maxDoc()))
        assertEquals(2.0, evalSingle(IndexReaderFunctions.numDocs()))
        assertEquals(1.0, evalSingle(IndexReaderFunctions.numDeletedDocs()))
        assertTrue(evalSingle(IndexReaderFunctions.totalTermFreq("body", "lucene")) >= 3.0)
        assertTrue(evalSingle(IndexReaderFunctions.sumDocFreq("body")) > 0.0)
        assertTrue(evalSingle(IndexReaderFunctions.docCount("body")) > 0.0)
        assertTrue(abs(evalSingle(ValueSource.fromDoubleValuesSource(IndexReaderFunctions.numDeletedDocs()).asDoubleValuesSource()) - 1.0) < 1e-6)

        val coveringHits = searcher.search(
            CoveringQuery(
                listOf(TermQuery("body", "lucene"), TermQuery("body", "search")),
                IndexReaderFunctions.sumTotalTermFreq("body"),
            ),
            10,
        )
        assertTrue(coveringHits.scoreDocs.isEmpty())

        // LongValuesSource bridged from ValueSource
        val coveringByVs = searcher.search(
            CoveringQuery(
                listOf(TermQuery("body", "lucene"), TermQuery("body", "search")),
                ConstValueSource(2f).asLongValuesSource(),
            ),
            10,
        )
        assertEquals(listOf("d2"), coveringByVs.scoreDocs.map { searcher.storedDocument(it.docId).get("id") })
    }
}
