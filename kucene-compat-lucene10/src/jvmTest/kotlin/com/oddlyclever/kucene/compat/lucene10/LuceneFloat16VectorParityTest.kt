package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.DiversifyingChildrenFloat16KnnVectorQuery
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.Float16VectorSimilarityQuery
import com.oddlyclever.kucene.Float16VectorSimilarityValuesSource
import com.oddlyclever.kucene.FullPrecisionFloat16VectorSimilarityValuesSource
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.KnnFloat16VectorQuery
import com.oddlyclever.kucene.TermInSetQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.compat.lucene.IndexSortField
import com.oddlyclever.kucene.compat.lucene.SortType
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction as KuceneVectorSimilarity
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.Float16
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.index.VectorSimilarityFunction
import org.apache.lucene.search.FloatVectorSimilarityQuery as LFloatSimQuery
import org.apache.lucene.search.FullPrecisionFloatVectorSimilarityValuesSource as LFullPrecFloatSource
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.KnnFloatVectorQuery as LKnnFloat
import org.apache.lucene.search.TermInSetQuery as LTermInSet
import org.apache.lucene.search.TermQuery as LTerm
import org.apache.lucene.search.join.DiversifyingChildrenFloatKnnVectorQuery as LDivFloat
import org.apache.lucene.search.join.QueryBitSetProducer
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneFloat16VectorParityTest {

    private fun unitFloat16Vector(random: Random, dim: Int): ShortArray {
        val raw = FloatArray(dim) { (random.nextFloat() * 2f - 1f) }
        var normSq = 0.0
        for (v in raw) normSq += v * v
        val inv = (1.0 / sqrt(normSq)).toFloat()
        return ShortArray(dim) { java.lang.Float.floatToFloat16(raw[it] * inv) }
    }

    @Test
    fun allBinary16ValuesAndEdgeCasesMatchJdk() {
        for (bits in Short.MIN_VALUE..Short.MAX_VALUE) {
            val s = bits.toShort()
            val expected = java.lang.Float.float16ToFloat(s)
            val actual = Float16.float16ToFloat(s)
            if (expected.isNaN()) {
                assertTrue(actual.isNaN(), "expected NaN for bits=$bits")
            } else {
                assertEquals(expected.toRawBits(), actual.toRawBits(), "float16ToFloat mismatch for bits=$bits")
            }
            if ((bits and 0x7C00) != 0x7C00) {
                assertEquals(
                    java.lang.Float.floatToFloat16(expected),
                    Float16.floatToFloat16(expected),
                    "round-trip floatToFloat16 mismatch for bits=$bits",
                )
            }
        }

        val edgeFloats = floatArrayOf(
            0f, -0f, 1f, -1f, 0.5f, 1.5f, 2.5f,
            65504f, -65504f, 65519f, 65520f, -65520f, 70000f,
            Float.MIN_VALUE, 1e-8f, 1e-5f, 6.1035156e-5f, 5.9604645e-8f, 2.9802322e-8f,
            Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NaN,
        )
        for (f in edgeFloats) {
            val expected = java.lang.Float.floatToFloat16(f)
            val actual = Float16.floatToFloat16(f)
            if (f.isNaN()) {
                assertTrue(java.lang.Float.isNaN(Float16.float16ToFloat(actual)))
            } else {
                assertEquals(expected, actual, "floatToFloat16 mismatch for $f")
            }
        }
    }

    @Test
    fun float16IndexMergeAndSearchMatchLucene106DecodedFloat32() {
        val dim = 8
        val random = Random(106)
        val unitVecs = List(160) { unitFloat16Vector(random, dim) }
        val sims = listOf(
            "e" to VectorSimilarityFunction.EUCLIDEAN,
            "d" to VectorSimilarityFunction.DOT_PRODUCT,
            "c" to VectorSimilarityFunction.COSINE,
            "m" to VectorSimilarityFunction.MAXIMUM_INNER_PRODUCT,
        )
        val oursSims = mapOf(
            VectorSimilarityFunction.EUCLIDEAN to KuceneVectorSimilarity.Euclidean,
            VectorSimilarityFunction.DOT_PRODUCT to KuceneVectorSimilarity.DotProduct,
            VectorSimilarityFunction.COSINE to KuceneVectorSimilarity.Cosine,
            VectorSimilarityFunction.MAXIMUM_INNER_PRODUCT to KuceneVectorSimilarity.MaximumInnerProduct,
        )

        val kDir = ByteArrayDirectory()
        val luceneDir = ByteBuffersDirectory()

        Lucene10IndexWriter(kDir, Lucene10IndexWriterConfig(maxBufferedDocs = 30, mergePolicy = TieredMergePolicy().setSegmentsPerTier(2.toDouble()))).use { kw ->
            IndexWriter(luceneDir, IndexWriterConfig().setMaxBufferedDocs(50)).use { lw ->
                var idx = 0
                for (p in 0 until 40) {
                    val kBlock = ArrayList<Lucene10Document>()
                    val lBlock = ArrayList<Document>()
                    repeat(4) {
                        val v16 = unitVecs[idx % unitVecs.size]
                        val v32 = FloatArray(dim) { java.lang.Float.float16ToFloat(v16[it]) }
                        val cat = if (idx % 5 == 0) "hit" else "other"
                        kBlock += Lucene10Document(
                            listOf(
                                IndexableField.Indexed.keyword("id", "$idx"),
                                IndexableField.Stored("id", StoredValue.Text("$idx")),
                                IndexableField.Indexed.keyword("cat", cat),
                            ) + sims.map { (name, sim) ->
                                IndexableField.Float16Vector(name, v16, oursSims.getValue(sim))
                            },
                        )
                        lBlock += Document().apply {
                            add(StringField("id", "$idx", Field.Store.YES))
                            add(StringField("cat", cat, Field.Store.NO))
                            for ((name, sim) in sims) add(KnnFloatVectorField(name, v32, sim))
                        }
                        idx++
                    }
                    kBlock += Lucene10Document(listOf(IndexableField.Indexed.keyword("type", "parent")))
                    lBlock += Document().apply { add(StringField("type", "parent", Field.Store.NO)) }
                    kw.addDocuments(kBlock)
                    lw.addDocuments(lBlock)
                }
                kw.commit()
                lw.commit()
            }
        }

        val qVec16 = unitFloat16Vector(random, dim)
        val qVec32 = FloatArray(dim) { java.lang.Float.float16ToFloat(qVec16[it]) }
        val parentsProducer = QueryBitSetProducer(LTerm(Term("type", "parent")))
        val kParents = TermQuery("type", "parent")

        DirectoryReader.open(luceneDir).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(kDir).asStoreReader().use { kr ->
                val ks = IndexSearcher(kr)
                val filterIds = (0 until 12).map { "${it * 11}" }.toSet()
                val lFilter = LTermInSet("id", filterIds.map { BytesRef(it) })
                val kFilter = TermInSetQuery("id", filterIds)

                // Exact filtered KNN search parity across all 4 similarities
                // Note: kDir and luceneDir use different flush/merge thresholds, so compare by stored "id" + score.
                val lsStored = lr.storedFields()
                val ksStored = kr.storedFields()
                for ((name, _) in sims) {
                    val expected = ls.search(LKnnFloat(name, qVec32, 12, lFilter), 12).scoreDocs
                        .map { lsStored.document(it.doc).get("id") to it.score }
                    val actual = ks.search(KnnFloat16VectorQuery(name, qVec16, 12, kFilter), 12).scoreDocs
                        .map { ksStored.document(it.docId).get("id") to it.score.toFloat() }
                    assertTrue(expected.isNotEmpty())
                    assertEquals(expected.map { it.first }, actual.map { it.first }, "exact filtered ids for $name")
                    for (i in expected.indices) {
                        assertTrue(
                            abs(expected[i].second - actual[i].second) < 1e-5f,
                            "score[$i] mismatch for $name: ${expected[i].second} vs ${actual[i].second}",
                        )
                    }
                }

                // Float16VectorSimilarityQuery threshold search parity
                val expectedSimQ = ls.search(LFloatSimQuery.Adaptive("e", qVec32, 0.55f, 0.5f, lFilter), 50).scoreDocs
                    .map { lsStored.document(it.doc).get("id") to it.score }
                val actualSimQ = ks.search(Float16VectorSimilarityQuery.adaptive("e", qVec16, 0.55f, 0.5f, kFilter), 50).scoreDocs
                    .map { ksStored.document(it.docId).get("id") to it.score.toFloat() }
                assertEquals(expectedSimQ.map { it.first }, actualSimQ.map { it.first })
                for (i in expectedSimQ.indices) {
                    assertTrue(abs(expectedSimQ[i].second - actualSimQ[i].second) < 1e-5f)
                }

                // DiversifyingChildrenFloat16KnnVectorQuery exact parity
                val expectedDiv = ls.search(LDivFloat("e", qVec32, lFilter, 12, parentsProducer), 20).scoreDocs
                    .map { lsStored.document(it.doc).get("id") to it.score }
                val actualDiv = ks.search(DiversifyingChildrenFloat16KnnVectorQuery("e", qVec16, 12, kParents, kFilter), 20).scoreDocs
                    .map { ksStored.document(it.docId).get("id") to it.score.toFloat() }
                assertEquals(expectedDiv.map { it.first }, actualDiv.map { it.first })
                for (i in expectedDiv.indices) {
                    assertTrue(abs(expectedDiv[i].second - actualDiv[i].second) < 1e-5f)
                }

                // Unfiltered graph search returns at most 1 child per parent
                val parentDocs = ks.search(kParents, 1000).scoreDocs.map { it.docId }.sorted()
                val kDivGraph = ks.search(DiversifyingChildrenFloat16KnnVectorQuery("e", qVec16, 10, kParents), 10).scoreDocs.map { it.docId }
                assertEquals(10, kDivGraph.size)
                assertEquals(kDivGraph.size, kDivGraph.map { c -> parentDocs.first { it > c } }.toSet().size)
            }
        }

        // Single-segment comparison for DoubleValuesSource leaf similarity parity
        val kSingleDir = ByteArrayDirectory()
        val lSingleDir = ByteBuffersDirectory()
        Lucene10IndexWriter(kSingleDir).use { kw ->
            IndexWriter(lSingleDir, IndexWriterConfig()).use { lw ->
                for (i in 0 until 20) {
                    val v16 = unitVecs[i]
                    val v32 = FloatArray(dim) { java.lang.Float.float16ToFloat(v16[it]) }
                    kw.addDocument(
                        Lucene10Document(
                            listOf(
                                IndexableField.Indexed.keyword("id", "$i"),
                                IndexableField.Float16Vector("e", v16, KuceneVectorSimilarity.Euclidean),
                                IndexableField.Float16Vector("d", v16, KuceneVectorSimilarity.DotProduct),
                            ),
                        ),
                    )
                    lw.addDocument(
                        Document().apply {
                            add(StringField("id", "$i", Field.Store.NO))
                            add(KnnFloatVectorField("e", v32, VectorSimilarityFunction.EUCLIDEAN))
                            add(KnnFloatVectorField("d", v32, VectorSimilarityFunction.DOT_PRODUCT))
                        },
                    )
                }
                kw.commit()
                lw.commit()
            }
        }
        DirectoryReader.open(lSingleDir).use { lr ->
            Lucene10IndexReader.open(kSingleDir).asStoreReader().use { kr ->
                val lCtx = lr.leaves().single()
                val kCtx = kr.leaves().single()
                val kVs = FullPrecisionFloat16VectorSimilarityValuesSource(qVec16, "e", VectorSimilarityKind.COSINE)
                val lVs = LFullPrecFloatSource(qVec32, "e", VectorSimilarityFunction.COSINE)
                val ldvs = lVs.getSimilarityScores(lCtx)
                val kdvs = kVs.getSimilarityScores(kCtx)
                for (doc in 0 until lCtx.reader().maxDoc()) {
                    assertEquals(ldvs.advanceExact(doc), kdvs.advanceExact(doc))
                    if (ldvs.advanceExact(doc)) {
                        assertEquals(ldvs.doubleValue(), kdvs.doubleValue(), 1e-5)
                    }
                }
                val stdDvs = (DoubleValuesSource.similarityToQueryVector(qVec16, "d") as Float16VectorSimilarityValuesSource).getValues(kCtx)
                assertTrue(stdDvs.advanceExact(0))
            }
        }
    }

    @Test
    fun float16VectorsSurviveIndexSortAndMerge() {
        val dir = ByteArrayDirectory()
        val sort = listOf(IndexSortField.Basic("ord", SortType.Long))
        val v1 = Float16.fromFloatArray(floatArrayOf(1f, 0f, 0f, 0f))
        val v2 = Float16.fromFloatArray(floatArrayOf(0f, 1f, 0f, 0f))
        val v3 = Float16.fromFloatArray(floatArrayOf(0f, 0f, 1f, 0f))

        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 2, indexSort = sort, mergePolicy = TieredMergePolicy().setSegmentsPerTier(2.toDouble()))).use { w ->
            w.addDocument(
                Lucene10Document(
                    listOf(
                        IndexableField.Stored("id", StoredValue.Text("late")),
                        IndexableField.DocValue.numeric("ord", 30L),
                        IndexableField.Float16Vector("v16", v3, KuceneVectorSimilarity.Cosine),
                    ),
                ),
            )
            w.addDocument(
                Lucene10Document(
                    listOf(
                        IndexableField.Stored("id", StoredValue.Text("first")),
                        IndexableField.DocValue.numeric("ord", 10L),
                        IndexableField.Float16Vector("v16", v1, KuceneVectorSimilarity.Cosine),
                    ),
                ),
            )
            w.addDocument(
                Lucene10Document(
                    listOf(
                        IndexableField.Stored("id", StoredValue.Text("middle")),
                        IndexableField.DocValue.numeric("ord", 20L),
                        IndexableField.Float16Vector("v16", v2, KuceneVectorSimilarity.Cosine),
                    ),
                ),
            )
            w.commit()
        }

        Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
            val searcher = IndexSearcher(reader)
            val hits = searcher.search(KnnFloat16VectorQuery("v16", v2, 1), 1)
            assertEquals(1, hits.scoreDocs.size)
            val topDocId = hits.scoreDocs[0].docId
            assertEquals("middle", reader.storedFields().document(topDocId).get("id"))

            val leaf = reader.leaves().first { topDocId in it.docBase until (it.docBase + it.reader.maxDoc) }
            val vv = leaf.reader.float16VectorValues("v16")!!
            assertEquals(4, vv.dimension())
            val localDoc = topDocId - leaf.docBase
            val ord = (0 until vv.size()).first { vv.ordToDoc(it) == localDoc }
            assertContentEquals(v2, vv.vectorValue(ord))
        }
    }
}
