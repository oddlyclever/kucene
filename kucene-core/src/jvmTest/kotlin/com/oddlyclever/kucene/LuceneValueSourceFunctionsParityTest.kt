package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.FilterLeafReader
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.KnnByteVectorField as LuceneKnnByteVectorField
import org.apache.lucene.document.KnnFloatVectorField as LuceneKnnFloatVectorField
import org.apache.lucene.document.NumericDocValuesField as LuceneNumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField as LuceneSortedDocValuesField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.NoMergePolicy
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.index.VectorSimilarityFunction as LuceneVSF
import org.apache.lucene.queries.function.FunctionValues as LuceneFunctionValues
import org.apache.lucene.queries.function.ValueSource as LuceneValueSource
import org.apache.lucene.queries.function.valuesource.ByteKnnVectorFieldSource as LuceneByteKnnVectorFieldSource
import org.apache.lucene.queries.function.valuesource.ByteVectorSimilarityFunction as LuceneByteVectorSimilarityFunction
import org.apache.lucene.queries.function.valuesource.ComparisonBoolFunction as LuceneComparisonBoolFunction
import org.apache.lucene.queries.function.valuesource.ConstKnnByteVectorValueSource as LuceneConstKnnByteVectorValueSource
import org.apache.lucene.queries.function.valuesource.ConstKnnFloatValueSource as LuceneConstKnnFloatValueSource
import org.apache.lucene.queries.function.valuesource.ConstValueSource as LuceneConstValueSource
import org.apache.lucene.queries.function.valuesource.DefFunction as LuceneDefFunction
import org.apache.lucene.queries.function.valuesource.DivFloatFunction as LuceneDivFloatFunction
import org.apache.lucene.queries.function.valuesource.DocFreqValueSource as LuceneDocFreqValueSource
import org.apache.lucene.queries.function.valuesource.FloatKnnVectorFieldSource as LuceneFloatKnnVectorFieldSource
import org.apache.lucene.queries.function.valuesource.FloatVectorSimilarityFunction as LuceneFloatVectorSimilarityFunction
import org.apache.lucene.queries.function.valuesource.IDFValueSource as LuceneIDFValueSource
import org.apache.lucene.queries.function.valuesource.IfFunction as LuceneIfFunction
import org.apache.lucene.queries.function.valuesource.IntFieldSource as LuceneIntFieldSource
import org.apache.lucene.queries.function.valuesource.JoinDocFreqValueSource as LuceneJoinDocFreqValueSource
import org.apache.lucene.queries.function.valuesource.LinearFloatFunction as LuceneLinearFloatFunction
import org.apache.lucene.queries.function.valuesource.MaxDocValueSource as LuceneMaxDocValueSource
import org.apache.lucene.queries.function.valuesource.MaxFloatFunction as LuceneMaxFloatFunction
import org.apache.lucene.queries.function.valuesource.MinFloatFunction as LuceneMinFloatFunction
import org.apache.lucene.queries.function.valuesource.MultiBoolFunction as LuceneMultiBoolFunction
import org.apache.lucene.queries.function.valuesource.NormValueSource as LuceneNormValueSource
import org.apache.lucene.queries.function.valuesource.NumDocsValueSource as LuceneNumDocsValueSource
import org.apache.lucene.queries.function.valuesource.PowFloatFunction as LucenePowFloatFunction
import org.apache.lucene.queries.function.valuesource.ProductFloatFunction as LuceneProductFloatFunction
import org.apache.lucene.queries.function.valuesource.QueryValueSource as LuceneQueryValueSource
import org.apache.lucene.queries.function.valuesource.RangeMapFloatFunction as LuceneRangeMapFloatFunction
import org.apache.lucene.queries.function.valuesource.ReciprocalFloatFunction as LuceneReciprocalFloatFunction
import org.apache.lucene.queries.function.valuesource.ScaleFloatFunction as LuceneScaleFloatFunction
import org.apache.lucene.queries.function.valuesource.SimpleBoolFunction as LuceneSimpleBoolFunction
import org.apache.lucene.queries.function.valuesource.SumFloatFunction as LuceneSumFloatFunction
import org.apache.lucene.queries.function.valuesource.SumTotalTermFreqValueSource as LuceneSumTotalTermFreqValueSource
import org.apache.lucene.queries.function.valuesource.TFValueSource as LuceneTFValueSource
import org.apache.lucene.queries.function.valuesource.TermFreqValueSource as LuceneTermFreqValueSource
import org.apache.lucene.queries.function.valuesource.TotalTermFreqValueSource as LuceneTotalTermFreqValueSource
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.similarities.ClassicSimilarity as LuceneClassicSimilarity
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneValueSourceFunctionsParityTest {

    @Test
    fun allBoolMathStatsQueryAndVectorValueSourcesMatchLucene106() {
        val docs = listOf(
            Triple("d0", "lucene search lucene", 4 to 2),
            Triple("d1", "engine vector", 8 to 4),
            Triple("d2", "lucene engine", 12 to null),
        )
        val joins = listOf("lucene", "engine", "absent")
        val fVecs = listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f), null)
        val bVecs = listOf(null, byteArrayOf(3, 4), null)

        val kIdx = InMemoryIndex()
        val lDir = ByteBuffersDirectory()
        IndexWriter(
            lDir,
            IndexWriterConfig(StandardAnalyzer())
                .setMergePolicy(NoMergePolicy.INSTANCE)
                .setSimilarity(LuceneClassicSimilarity()),
        ).use { lw ->
            for ((i, row) in docs.withIndex()) {
                val (id, body, nums) = row
                val (a, b) = nums
                kIdx.addDocument(
                    Document(
                        buildList {
                            add(StringField("id", id, stored = true))
                            add(TextField("body", body, stored = true))
                            add(NumericDocValuesField("a", a.toLong()))
                            if (b != null) add(NumericDocValuesField("b", b.toLong()))
                            add(SortedDocValuesField("jk", joins[i]))
                        },
                    ),
                )
                lw.addDocument(
                    LuceneDocument().apply {
                        add(LuceneStringField("id", id, LuceneField.Store.YES))
                        add(LuceneTextField("body", body, LuceneField.Store.YES))
                        add(LuceneNumericDocValuesField("a", a.toLong()))
                        if (b != null) add(LuceneNumericDocValuesField("b", b.toLong()))
                        add(LuceneSortedDocValuesField("jk", BytesRef(joins[i])))
                        fVecs[i]?.let { add(LuceneKnnFloatVectorField("fv", it, LuceneVSF.COSINE)) }
                        bVecs[i]?.let { add(LuceneKnnByteVectorField("bv", it, LuceneVSF.EUCLIDEAN)) }
                    },
                )
            }
            lw.commit()
        }

        val baseLeaf = kIdx.asReader().leaves().single().reader
        val kVecLeaf = object : FilterLeafReader(baseLeaf) {
            override fun floatVectorValues(field: String): FloatVectorValues? = if (field == "fv") {
                object : FloatVectorValues() {
                    private val vecs = arrayOf(fVecs[0]!!, fVecs[1]!!)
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
                    private val vecs = arrayOf(bVecs[1]!!)
                    override fun dimension(): Int = 2
                    override fun size(): Int = 1
                    override fun vectorValue(ord: Int): ByteArray = vecs[ord]
                    override fun ordToDoc(ord: Int): Int = 1
                }
            } else {
                null
            }
        }
        val kReader = object : IndexReader() {
            private val ctx = LeafReaderContext(kVecLeaf, 0, 0)
            override fun leaves(): List<LeafReaderContext> = listOf(ctx)
            override fun doClose() {}
        }
        val kLeaf = kReader.leaves().single()
        val kSearcher = IndexSearcher(kReader, similarity = ClassicSimilarity())
        val kCtx = ValueSource.newContext(kSearcher)

        val lReader = DirectoryReader.open(lDir)
        val lLeaf = lReader.leaves().single()
        val lSearcher = LuceneIndexSearcher(lReader).apply {
            similarity = LuceneClassicSimilarity()
        }
        val lCtx = LuceneValueSource.newContext(lSearcher)

        val docIds = listOf(0, 1, 2)
        fun assertParity(kVs: ValueSource, lVs: LuceneValueSource, checkExists: Boolean = true) {
            kVs.createWeight(kCtx, kSearcher)
            lVs.createWeight(lCtx, lSearcher)
            val kVals = kVs.getValues(kCtx, kLeaf)
            val lVals = lVs.getValues(lCtx, lLeaf)
            for (d in docIds) {
                if (checkExists) assertEquals(lVals.exists(d), kVals.exists(d))
                assertEquals(lVals.floatVal(d), kVals.floatVal(d), 1e-5f)
            }
        }

        val kA = IntFieldSource("a")
        val kB = IntFieldSource("b")
        val lA = LuceneIntFieldSource("a")
        val lB = LuceneIntFieldSource("b")

        // Bool functions
        val kGt5 = object : SimpleBoolFunction(kA) {
            override fun name(): String = "gt5"
            override fun func(doc: Int, vals: FunctionValues): Boolean = vals.intVal(doc) > 5
        }
        val lGt5 = object : LuceneSimpleBoolFunction(lA) {
            override fun name(): String = "gt5"
            override fun func(doc: Int, vals: LuceneFunctionValues): Boolean = vals.intVal(doc) > 5
        }
        assertParity(kGt5, lGt5)

        val kAnd = object : MultiBoolFunction(listOf(kA, kB)) {
            override fun name(): String = "both"
            override fun func(doc: Int, vals: Array<FunctionValues>): Boolean = vals.all { it.exists(doc) && it.intVal(doc) > 0 }
        }
        val lAnd = object : LuceneMultiBoolFunction(listOf(lA, lB)) {
            override fun name(): String = "both"
            override fun func(doc: Int, vals: Array<LuceneFunctionValues>): Boolean = vals.all { it.exists(doc) && it.intVal(doc) > 0 }
        }
        assertParity(kAnd, lAnd)

        val kCmp = object : ComparisonBoolFunction(kA, kB, "gt") {
            override fun compare(doc: Int, lhs: FunctionValues, rhs: FunctionValues): Boolean = lhs.floatVal(doc) > rhs.floatVal(doc)
        }
        val lCmp = object : LuceneComparisonBoolFunction(lA, lB, "gt") {
            override fun compare(doc: Int, lhs: LuceneFunctionValues, rhs: LuceneFunctionValues): Boolean = lhs.floatVal(doc) > rhs.floatVal(doc)
        }
        assertParity(kCmp, lCmp)

        // Math & control functions
        assertParity(SumFloatFunction(arrayOf(kA, kB)), LuceneSumFloatFunction(arrayOf(lA, lB)))
        assertParity(ProductFloatFunction(arrayOf(kA, kB)), LuceneProductFloatFunction(arrayOf(lA, lB)))
        assertParity(DivFloatFunction(kA, kB), LuceneDivFloatFunction(lA, lB), checkExists = false)
        assertParity(PowFloatFunction(kA, kB), LucenePowFloatFunction(lA, lB))
        assertParity(MinFloatFunction(arrayOf(kA, kB)), LuceneMinFloatFunction(arrayOf(lA, lB)))
        assertParity(MaxFloatFunction(arrayOf(kA, kB)), LuceneMaxFloatFunction(arrayOf(lA, lB)))
        assertParity(LinearFloatFunction(kA, 2.5f, -1f), LuceneLinearFloatFunction(lA, 2.5f, -1f))
        assertParity(ReciprocalFloatFunction(kA, 2f, 10f, 3f), LuceneReciprocalFloatFunction(lA, 2f, 10f, 3f))
        assertParity(RangeMapFloatFunction(kA, 5f, 10f, 99f, -1f), LuceneRangeMapFloatFunction(lA, 5f, 10f, 99f, -1f))
        assertParity(ScaleFloatFunction(kA, 1f, 10f), LuceneScaleFloatFunction(lA, 1f, 10f))
        assertParity(IfFunction(kGt5, kA, ConstValueSource(1f)), LuceneIfFunction(lGt5, lA, LuceneConstValueSource(1f)))
        assertParity(DefFunction(listOf(kB, kA)), LuceneDefFunction(listOf(lB, lA)))

        // Index / stats / norm / join / query sources
        assertParity(MaxDocValueSource(), LuceneMaxDocValueSource())
        assertParity(NumDocsValueSource(), LuceneNumDocsValueSource())
        assertParity(DocFreqValueSource("body", "lucene", "body", "lucene"), LuceneDocFreqValueSource("body", "lucene", "body", BytesRef("lucene")))
        assertParity(TermFreqValueSource("body", "lucene", "body", "lucene"), LuceneTermFreqValueSource("body", "lucene", "body", BytesRef("lucene")))
        assertParity(TFValueSource("body", "lucene", "body", "lucene"), LuceneTFValueSource("body", "lucene", "body", BytesRef("lucene")))
        assertParity(IDFValueSource("body", "lucene", "body", "lucene"), LuceneIDFValueSource("body", "lucene", "body", BytesRef("lucene")))
        assertParity(TotalTermFreqValueSource("body", "lucene", "body", "lucene"), LuceneTotalTermFreqValueSource("body", "lucene", "body", BytesRef("lucene")))
        assertParity(SumTotalTermFreqValueSource("body"), LuceneSumTotalTermFreqValueSource("body"))
        assertParity(NormValueSource("body"), LuceneNormValueSource("body"))
        assertParity(JoinDocFreqValueSource("jk", "body"), LuceneJoinDocFreqValueSource("jk", "body"))
        assertParity(QueryValueSource(TermQuery("body", "lucene"), -2f), LuceneQueryValueSource(LuceneTermQuery(LuceneTerm("body", "lucene")), -2f))

        // kNN vector sources & similarities
        assertParity(
            FloatVectorSimilarityFunction(
                VectorSimilarityKind.COSINE,
                ConstKnnFloatValueSource(floatArrayOf(1f, 0f)),
                FloatKnnVectorFieldSource("fv"),
            ),
            LuceneFloatVectorSimilarityFunction(
                LuceneVSF.COSINE,
                LuceneConstKnnFloatValueSource(floatArrayOf(1f, 0f)),
                LuceneFloatKnnVectorFieldSource("fv"),
            ),
        )
        assertParity(
            ByteVectorSimilarityFunction(
                VectorSimilarityKind.EUCLIDEAN,
                ConstKnnByteVectorValueSource(byteArrayOf(3, 4)),
                ByteKnnVectorFieldSource("bv"),
            ),
            LuceneByteVectorSimilarityFunction(
                LuceneVSF.EUCLIDEAN,
                LuceneConstKnnByteVectorValueSource(byteArrayOf(3, 4)),
                LuceneByteKnnVectorFieldSource("bv"),
            ),
        )

        lReader.close()
        lDir.close()
    }
}
