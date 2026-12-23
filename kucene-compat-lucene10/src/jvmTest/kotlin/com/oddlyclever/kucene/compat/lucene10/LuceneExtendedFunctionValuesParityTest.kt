package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.ClassicSimilarity
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.FunctionQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.SortedNumericSelector
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleDocValuesField
import org.apache.lucene.document.Field
import org.apache.lucene.document.KnnByteVectorField
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.index.VectorSimilarityFunction as LuceneSimFunc
import org.apache.lucene.queries.function.FunctionValues as LuceneFunctionValues
import org.apache.lucene.queries.function.FunctionQuery as LuceneFunctionQuery
import org.apache.lucene.queries.function.ValueSource
import org.apache.lucene.queries.function.valuesource.ByteKnnVectorFieldSource
import org.apache.lucene.queries.function.valuesource.ByteVectorSimilarityFunction
import org.apache.lucene.queries.function.valuesource.ComparisonBoolFunction
import org.apache.lucene.queries.function.valuesource.ConstKnnByteVectorValueSource
import org.apache.lucene.queries.function.valuesource.ConstKnnFloatValueSource
import org.apache.lucene.queries.function.valuesource.ConstValueSource
import org.apache.lucene.queries.function.valuesource.DefFunction
import org.apache.lucene.queries.function.valuesource.DivFloatFunction
import org.apache.lucene.queries.function.valuesource.DocFreqValueSource
import org.apache.lucene.queries.function.valuesource.DoubleFieldSource
import org.apache.lucene.queries.function.valuesource.FloatKnnVectorFieldSource
import org.apache.lucene.queries.function.valuesource.FloatVectorSimilarityFunction
import org.apache.lucene.queries.function.valuesource.IDFValueSource
import org.apache.lucene.queries.function.valuesource.IfFunction
import org.apache.lucene.queries.function.valuesource.JoinDocFreqValueSource
import org.apache.lucene.queries.function.valuesource.LinearFloatFunction
import org.apache.lucene.queries.function.valuesource.LongFieldSource
import org.apache.lucene.queries.function.valuesource.MaxDocValueSource
import org.apache.lucene.queries.function.valuesource.MaxFloatFunction
import org.apache.lucene.queries.function.valuesource.MinFloatFunction
import org.apache.lucene.queries.function.valuesource.MultiBoolFunction
import org.apache.lucene.queries.function.valuesource.MultiValuedDoubleFieldSource
import org.apache.lucene.queries.function.valuesource.MultiValuedFloatFieldSource
import org.apache.lucene.queries.function.valuesource.MultiValuedIntFieldSource
import org.apache.lucene.queries.function.valuesource.MultiValuedLongFieldSource
import org.apache.lucene.queries.function.valuesource.NormValueSource
import org.apache.lucene.queries.function.valuesource.NumDocsValueSource
import org.apache.lucene.queries.function.valuesource.PowFloatFunction
import org.apache.lucene.queries.function.valuesource.ProductFloatFunction
import org.apache.lucene.queries.function.valuesource.RangeMapFloatFunction
import org.apache.lucene.queries.function.valuesource.ReciprocalFloatFunction
import org.apache.lucene.queries.function.valuesource.ScaleFloatFunction
import org.apache.lucene.queries.function.valuesource.SimpleBoolFunction
import org.apache.lucene.queries.function.valuesource.SumFloatFunction
import org.apache.lucene.queries.function.valuesource.SumTotalTermFreqValueSource
import org.apache.lucene.queries.function.valuesource.TFValueSource
import org.apache.lucene.queries.function.valuesource.TermFreqValueSource
import org.apache.lucene.queries.function.valuesource.TotalTermFreqValueSource
import org.apache.lucene.search.BoostQuery as LuceneBoostQuery
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.SortedNumericSelector as LuceneSortedNumericSelector
import org.apache.lucene.search.similarities.ClassicSimilarity as LuceneClassicSimilarity
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.NumericUtils
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneExtendedFunctionValuesParityTest {
    private fun copyToByteArrayDir(lucene: ByteBuffersDirectory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) {
            lucene.openInput(name, IOContext.DEFAULT).use { input ->
                val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
                dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
            }
        }
        return dir
    }

    @Test
    fun functionQueryAndValueSourcesMatchLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(5)).use { w ->
            fun doc(id: String, body: String, a: Long?, b: Double?, fv: FloatArray?, bv: ByteArray?) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.NO))
                if (a != null) add(NumericDocValuesField("a", a))
                if (b != null) add(DoubleDocValuesField("b", b))
                if (fv != null) add(KnnFloatVectorField("fv", fv, LuceneSimFunc.COSINE))
                if (bv != null) add(KnnByteVectorField("bv", bv, LuceneSimFunc.EUCLIDEAN))
            }
            w.addDocument(doc("0", "red green red", 4L, 2.0, floatArrayOf(1f, 0f, 0f), byteArrayOf(3, 4)))
            w.addDocument(doc("1", "blue green", 9L, null, floatArrayOf(0f, 1f, 0f), byteArrayOf(1, 2)))
            w.addDocument(doc("2", "red blue", -3L, 3.0, floatArrayOf(1f, 1f, 0f), byteArrayOf(6, 8)))
            w.commit()
            w.addDocument(doc("3", "green", 12L, 4.0, null, null))
            w.addDocument(doc("4", "delete_me", 100L, 100.0, null, null))
            w.deleteDocuments(Term("id", "4"))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ks = IndexSearcher(kr)

                fun assertScoresMatch(label: String, lQuery: org.apache.lucene.search.Query, kQuery: com.oddlyclever.kucene.Query) {
                    val lTop = ls.search(lQuery, 20)
                    val kTop = ks.search(kQuery, 20)
                    assertEquals(lTop.totalHits.value().toInt(), kTop.totalHits, "$label totalHits")
                    val lById = lTop.scoreDocs.associate { lr.storedFields().document(it.doc).get("id")!! to it.score.toDouble() }
                    val kById = kTop.scoreDocs.associate { ks.storedDocument(it.docId).fields.first { f -> f.name == "id" }.value to it.score.toDouble() }
                    assertEquals(lById.keys, kById.keys, "$label doc ids")
                    for (id in lById.keys) {
                        val lv = lById.getValue(id)
                        val kv = kById.getValue(id)
                        assertTrue(
                            lv == kv || abs(lv - kv) < 1e-5,
                            "$label score for id=$id: Lucene=$lv Kucene=$kv",
                        )
                    }
                }

                val la = LongFieldSource("a")
                val lb = DoubleFieldSource("b")
                val ka = DoubleValuesSource.fromLongField("a")
                val kb = DoubleValuesSource.fromDoubleField("b")

                val cases: List<Triple<String, org.apache.lucene.search.Query, com.oddlyclever.kucene.Query>> = listOf(
                    Triple("FunctionQuery(a)", LuceneFunctionQuery(la), FunctionQuery(ka)),
                    Triple("Boost(FunctionQuery(a))", LuceneBoostQuery(LuceneFunctionQuery(la), 1.5f), BoostQuery(FunctionQuery(ka), 1.5f)),
                    Triple("Sum", LuceneFunctionQuery(SumFloatFunction(arrayOf(la, lb))), FunctionQuery(DoubleValuesSource.sum(ka, kb))),
                    Triple("Product", LuceneFunctionQuery(ProductFloatFunction(arrayOf(la, lb))), FunctionQuery(DoubleValuesSource.product(ka, kb))),
                    Triple("Div", LuceneFunctionQuery(DivFloatFunction(la, lb)), FunctionQuery(DoubleValuesSource.div(ka, kb))),
                    Triple("Pow", LuceneFunctionQuery(PowFloatFunction(lb, ConstValueSource(2f))), FunctionQuery(DoubleValuesSource.pow(kb, DoubleValuesSource.constant(2.0)))),
                    Triple("Min", LuceneFunctionQuery(MinFloatFunction(arrayOf(la, lb))), FunctionQuery(DoubleValuesSource.min(ka, kb))),
                    Triple("Max", LuceneFunctionQuery(MaxFloatFunction(arrayOf(la, lb))), FunctionQuery(DoubleValuesSource.max(ka, kb))),
                    Triple("Linear", LuceneFunctionQuery(LinearFloatFunction(la, 2.5f, 1.25f)), FunctionQuery(DoubleValuesSource.linear(ka, 2.5f, 1.25f))),
                    Triple("Reciprocal", LuceneFunctionQuery(ReciprocalFloatFunction(lb, 0.5f, 10f, 1f)), FunctionQuery(DoubleValuesSource.reciprocal(kb, 0.5f, 10f, 1f))),
                    Triple(
                        "RangeMap",
                        LuceneFunctionQuery(RangeMapFloatFunction(la, 0f, 10f, ConstValueSource(50f), ConstValueSource(5f))),
                        FunctionQuery(DoubleValuesSource.rangeMap(ka, 0f, 10f, DoubleValuesSource.constant(50.0), DoubleValuesSource.constant(5.0))),
                    ),
                    Triple("Scale", LuceneFunctionQuery(ScaleFloatFunction(la, 1f, 16f)), FunctionQuery(DoubleValuesSource.scale(ka, 1f, 16f))),
                    Triple("Def", LuceneFunctionQuery(DefFunction(listOf<ValueSource>(lb, ConstValueSource(77f)))), FunctionQuery(DoubleValuesSource.def(kb, DoubleValuesSource.constant(77.0)))),
                    Triple("If", LuceneFunctionQuery(IfFunction(lb, ConstValueSource(9f), ConstValueSource(3f))), FunctionQuery(DoubleValuesSource.ifValue(kb, DoubleValuesSource.constant(9.0), DoubleValuesSource.constant(3.0)))),
                    Triple("MaxDoc", LuceneFunctionQuery(MaxDocValueSource()), FunctionQuery(DoubleValuesSource.maxDoc())),
                    Triple("NumDocs", LuceneFunctionQuery(NumDocsValueSource()), FunctionQuery(DoubleValuesSource.numDocs())),
                    Triple("DocFreq", LuceneFunctionQuery(DocFreqValueSource("body", "red", "body", BytesRef("red"))), FunctionQuery(DoubleValuesSource.docFreq("body", "red"))),
                    Triple("TermFreq", LuceneFunctionQuery(TermFreqValueSource("body", "red", "body", BytesRef("red"))), FunctionQuery(DoubleValuesSource.termFreq("body", "red"))),
                    Triple("TotalTermFreq", LuceneFunctionQuery(TotalTermFreqValueSource("body", "red", "body", BytesRef("red"))), FunctionQuery(DoubleValuesSource.totalTermFreq("body", "red"))),
                    Triple("SumTotalTermFreq", LuceneFunctionQuery(SumTotalTermFreqValueSource("body")), FunctionQuery(DoubleValuesSource.sumTotalTermFreq("body"))),
                    Triple(
                        "FloatVecSim",
                        LuceneFunctionQuery(FloatVectorSimilarityFunction(LuceneSimFunc.COSINE, ConstKnnFloatValueSource(floatArrayOf(1f, 0f, 0f)), FloatKnnVectorFieldSource("fv"))),
                        FunctionQuery(DoubleValuesSource.floatVectorSimilarity("fv", floatArrayOf(1f, 0f, 0f), VectorSimilarityKind.COSINE)),
                    ),
                    Triple(
                        "ByteVecSim",
                        LuceneFunctionQuery(ByteVectorSimilarityFunction(LuceneSimFunc.EUCLIDEAN, ConstKnnByteVectorValueSource(byteArrayOf(3, 4)), ByteKnnVectorFieldSource("bv"))),
                        FunctionQuery(DoubleValuesSource.byteVectorSimilarity("bv", byteArrayOf(3, 4), VectorSimilarityKind.EUCLIDEAN)),
                    ),
                )

                for ((name, lq, kq) in cases) {
                    assertScoresMatch(name, lq, kq)
                }
            }
        }
    }

    @Test
    fun booleanMultiValuedSimilarityAndJoinDocFreqMatchLucene10() {
        val lucene = ByteBuffersDirectory()
        val lClassic = LuceneClassicSimilarity()
        IndexWriter(lucene, IndexWriterConfig().setSimilarity(lClassic).setMaxBufferedDocs(5)).use { w ->
            fun doc(id: String, body: String, tag: String?, a: Long, b: Double?, ints: IntArray, floats: FloatArray, doubles: DoubleArray) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.NO))
                if (tag != null) add(SortedDocValuesField("tag", BytesRef(tag)))
                add(NumericDocValuesField("a", a))
                if (b != null) add(DoubleDocValuesField("b", b))
                for (v in ints) add(SortedNumericDocValuesField("mi", v.toLong()))
                for (v in floats) add(SortedNumericDocValuesField("mf", NumericUtils.floatToSortableInt(v).toLong()))
                for (v in doubles) add(SortedNumericDocValuesField("md", NumericUtils.doubleToSortableLong(v)))
            }
            w.addDocument(doc("0", "red green red", "red", 5L, 5.0, intArrayOf(10, 30), floatArrayOf(1.5f, 4.5f), doubleArrayOf(2.25, 8.75)))
            w.addDocument(doc("1", "blue green blue yellow", "blue", 9L, null, intArrayOf(4, 12), floatArrayOf(2.0f, 3.0f), doubleArrayOf(6.0, 9.0)))
            w.commit()
            w.addDocument(doc("2", "red blue", null, 2L, 5.0, intArrayOf(), floatArrayOf(), doubleArrayOf()))
            w.addDocument(doc("3", "green", "red", 5L, 3.0, intArrayOf(7), floatArrayOf(5.5f), doubleArrayOf(3.5)))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr).apply { similarity = lClassic }
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ks = IndexSearcher(kr, similarity = ClassicSimilarity())

                fun assertScoresMatch(label: String, lQuery: org.apache.lucene.search.Query, kQuery: com.oddlyclever.kucene.Query) {
                    val lTop = ls.search(lQuery, 20)
                    val kTop = ks.search(kQuery, 20)
                    assertEquals(lTop.totalHits.value().toInt(), kTop.totalHits, "$label totalHits")
                    val lById = lTop.scoreDocs.associate { lr.storedFields().document(it.doc).get("id")!! to it.score.toDouble() }
                    val kById = kTop.scoreDocs.associate { ks.storedDocument(it.docId).fields.first { f -> f.name == "id" }.value to it.score.toDouble() }
                    assertEquals(lById.keys, kById.keys, "$label doc ids")
                    for (id in lById.keys) {
                        val lv = lById.getValue(id)
                        val kv = kById.getValue(id)
                        assertTrue(lv == kv || abs(lv - kv) < 1e-5, "$label score for id=$id: Lucene=$lv Kucene=$kv")
                    }
                }

                val la = LongFieldSource("a")
                val lb = DoubleFieldSource("b")
                val ka = DoubleValuesSource.fromLongField("a")
                val kb = DoubleValuesSource.fromDoubleField("b")

                val lGt = object : ComparisonBoolFunction(la, lb, "gt") {
                    override fun compare(doc: Int, lhs: LuceneFunctionValues, rhs: LuceneFunctionValues): Boolean =
                        lhs.doubleVal(doc) > rhs.doubleVal(doc)
                }
                val lEq = object : ComparisonBoolFunction(la, lb, "eq") {
                    override fun compare(doc: Int, lhs: LuceneFunctionValues, rhs: LuceneFunctionValues): Boolean =
                        lhs.doubleVal(doc) == rhs.doubleVal(doc)
                }
                val lExistsB = object : SimpleBoolFunction(lb) {
                    override fun name(): String = "exists"
                    override fun func(doc: Int, vals: LuceneFunctionValues): Boolean = vals.exists(doc)
                }
                val lNotB = object : SimpleBoolFunction(lb) {
                    override fun name(): String = "not"
                    override fun func(doc: Int, vals: LuceneFunctionValues): Boolean = !vals.boolVal(doc)
                }
                val lAnd = object : MultiBoolFunction(listOf(lExistsB, lGt)) {
                    override fun name(): String = "and"
                    override fun func(doc: Int, vals: Array<LuceneFunctionValues>): Boolean = vals.all { it.boolVal(doc) }
                }
                val lOr = object : MultiBoolFunction(listOf(lGt, lEq)) {
                    override fun name(): String = "or"
                    override fun func(doc: Int, vals: Array<LuceneFunctionValues>): Boolean = vals.any { it.boolVal(doc) }
                }
                val lXor = object : MultiBoolFunction(listOf(lExistsB, lGt)) {
                    override fun name(): String = "xor"
                    override fun func(doc: Int, vals: Array<LuceneFunctionValues>): Boolean = vals[0].boolVal(doc) xor vals[1].boolVal(doc)
                }

                val kGt = DoubleValuesSource.gt(ka, kb)
                val kEq = DoubleValuesSource.eq(ka, kb)
                val kExistsB = DoubleValuesSource.exists(kb)
                val kNotB = DoubleValuesSource.not(kb)
                val kAnd = DoubleValuesSource.and(kExistsB, kGt)
                val kOr = DoubleValuesSource.or(kGt, kEq)
                val kXor = DoubleValuesSource.xor(kExistsB, kGt)

                val cases = listOf(
                    Triple("MultiValuedInt(MIN)", LuceneFunctionQuery(MultiValuedIntFieldSource("mi", LuceneSortedNumericSelector.Type.MIN)), FunctionQuery(DoubleValuesSource.fromMultiValuedIntField("mi", SortedNumericSelector.Min))),
                    Triple("MultiValuedInt(MAX)", LuceneFunctionQuery(MultiValuedIntFieldSource("mi", LuceneSortedNumericSelector.Type.MAX)), FunctionQuery(DoubleValuesSource.fromMultiValuedIntField("mi", SortedNumericSelector.Max))),
                    Triple("MultiValuedLong(MAX)", LuceneFunctionQuery(MultiValuedLongFieldSource("mi", LuceneSortedNumericSelector.Type.MAX)), FunctionQuery(DoubleValuesSource.fromMultiValuedLongField("mi", SortedNumericSelector.Max))),
                    Triple("MultiValuedFloat(MIN)", LuceneFunctionQuery(MultiValuedFloatFieldSource("mf", LuceneSortedNumericSelector.Type.MIN)), FunctionQuery(DoubleValuesSource.fromMultiValuedFloatField("mf", SortedNumericSelector.Min))),
                    Triple("MultiValuedDouble(MAX)", LuceneFunctionQuery(MultiValuedDoubleFieldSource("md", LuceneSortedNumericSelector.Type.MAX)), FunctionQuery(DoubleValuesSource.fromMultiValuedDoubleField("md", SortedNumericSelector.Max))),
                    Triple("IDF", LuceneFunctionQuery(IDFValueSource("body", "red", "body", BytesRef("red"))), FunctionQuery(DoubleValuesSource.idf("body", "red"))),
                    Triple("TF", LuceneFunctionQuery(TFValueSource("body", "red", "body", BytesRef("red"))), FunctionQuery(DoubleValuesSource.tf("body", "red"))),
                    Triple("Norm", LuceneFunctionQuery(NormValueSource("body")), FunctionQuery(DoubleValuesSource.norm("body"))),
                    Triple("JoinDocFreq", LuceneFunctionQuery(JoinDocFreqValueSource("tag", "body")), FunctionQuery(DoubleValuesSource.joinDocFreq("tag", "body"))),
                    Triple("Compare(gt)", LuceneFunctionQuery(lGt), FunctionQuery(kGt)),
                    Triple("Compare(eq)", LuceneFunctionQuery(lEq), FunctionQuery(kEq)),
                    Triple("SimpleBool(exists)", LuceneFunctionQuery(lExistsB), FunctionQuery(kExistsB)),
                    Triple("SimpleBool(not)", LuceneFunctionQuery(lNotB), FunctionQuery(kNotB)),
                    Triple("MultiBool(and)", LuceneFunctionQuery(lAnd), FunctionQuery(kAnd)),
                    Triple("MultiBool(or)", LuceneFunctionQuery(lOr), FunctionQuery(kOr)),
                    Triple("MultiBool(xor)", LuceneFunctionQuery(lXor), FunctionQuery(kXor)),
                    Triple("If(Or)", LuceneFunctionQuery(IfFunction(lOr, ConstValueSource(12f), ConstValueSource(3f))), FunctionQuery(DoubleValuesSource.ifValue(kOr, DoubleValuesSource.constant(12.0), DoubleValuesSource.constant(3.0)))),
                )

                for ((name, lq, kq) in cases) {
                    assertScoresMatch(name, lq, kq)
                }
            }
        }
    }
}
