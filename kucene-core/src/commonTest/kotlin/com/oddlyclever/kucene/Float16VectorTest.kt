package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.Float16
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.FilterLeafReader
import com.oddlyclever.kucene.store.index.Float16VectorValues
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Float16VectorTest {

    private fun float16Reader(): IndexReader {
        // docs: 0 (child), 1 (child), 2 (parent), 3 (child), 4 (parent)
        val base = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("type", "child", stored = false))))
            addDocument(Document(listOf(StringField("type", "child", stored = false))))
            addDocument(Document(listOf(StringField("type", "parent", stored = false))))
            addDocument(Document(listOf(StringField("type", "child", stored = false))))
            addDocument(Document(listOf(StringField("type", "parent", stored = false))))
        }
        val baseLeaf = base.asReader().leaves().single().reader
        val vectors = listOf(
            0 to Float16.fromFloatArray(floatArrayOf(1.0f, 0.0f)),
            1 to Float16.fromFloatArray(floatArrayOf(0.8f, 0.2f)),
            3 to Float16.fromFloatArray(floatArrayOf(0.0f, 1.0f)),
        )
        val mergedInfos = FieldInfos(
            baseLeaf.fieldInfos.infos + FieldInfo(
                name = "v16",
                number = baseLeaf.fieldInfos.size,
                vectorDimension = 2,
                vectorEncoding = VectorEncoding.FLOAT16,
                vectorSimilarity = VectorSimilarityKind.EUCLIDEAN,
            ),
        )
        val wrapped = object : FilterLeafReader(baseLeaf) {
            override val fieldInfos: FieldInfos = mergedInfos

            override fun float16VectorValues(field: String): Float16VectorValues? {
                if (field != "v16") return null
                return object : Float16VectorValues() {
                    override fun dimension(): Int = 2
                    override fun size(): Int = vectors.size
                    override fun vectorValue(ord: Int): ShortArray = vectors[ord].second
                    override fun ordToDoc(ord: Int): Int = vectors[ord].first
                }
            }
        }
        return object : IndexReader() {
            private val leavesList = listOf(LeafReaderContext(wrapped, 0, 0))
            override fun leaves(): List<LeafReaderContext> = leavesList
            override fun doClose() {}
        }
    }

    @Test
    fun float16QueriesAndValueSourcesWork() {
        val reader = float16Reader()
        val searcher = IndexSearcher(reader)
        val qVec = Float16.fromFloatArray(floatArrayOf(1.0f, 0.0f))

        val knn = KnnFloat16VectorQuery("v16", qVec, 2)
        val top = searcher.search(knn, 2)
        assertEquals(listOf(0, 1), top.scoreDocs.map { it.docId })
        assertEquals(1.0, top.scoreDocs[0].score.toDouble(), 1e-6)
        assertTrue(searcher.explain(knn, 0).isMatch)
        assertFalse(searcher.explain(knn, 3).isMatch)

        val simQ = Float16VectorSimilarityQuery.adaptive("v16", qVec, 0.9f)
        assertEquals(listOf(0, 1), searcher.search(simQ, 10).scoreDocs.map { it.docId })

        val divQ = DiversifyingChildrenFloat16KnnVectorQuery("v16", qVec, 2, TermQuery("type", "parent"))
        val divHits = searcher.search(divQ, 10)
        // docs 0 and 1 share parent 2 (best is doc 0), doc 3 belongs to parent 4
        assertEquals(listOf(0, 3), divHits.scoreDocs.map { it.docId })

        val seeded = SeededKnnVectorQuery.fromFloat16Query(knn, TermQuery("type", "child"))
        val patience = PatienceKnnVectorQuery.fromFloat16Query(knn)
        assertEquals(listOf(0, 1), searcher.search(seeded, 2).scoreDocs.map { it.docId })
        assertEquals(listOf(0, 1), searcher.search(patience, 2).scoreDocs.map { it.docId })

        val ctx = reader.leaves().single()
        val vs = DoubleValuesSource.similarityToQueryVector(qVec, "v16") as Float16VectorSimilarityValuesSource
        val dv = vs.getValues(ctx)
        assertTrue(dv.advanceExact(0))
        assertEquals(1.0, dv.doubleValue(), 1e-6)
        assertFalse(dv.advanceExact(2))

        val fp = DoubleValuesSource.fullPrecisionFloat16VectorSimilarity(
            qVec,
            "v16",
            VectorSimilarityKind.COSINE,
        ) as FullPrecisionFloat16VectorSimilarityValuesSource
        val fdv = fp.getSimilarityScores(ctx)
        assertTrue(fdv.advanceExact(0))
        assertEquals(1.0, fdv.doubleValue(), 1e-5)

        val visited = HashSet<String>()
        val visitor = object : QueryVisitor() {
            override fun acceptField(field: String): Boolean {
                visited.add(field)
                return true
            }
        }
        knn.visit(visitor)
        simQ.visit(visitor)
        divQ.visit(visitor)
        assertEquals(setOf("v16", "type"), visited)

        val sortField = ToParentBlockJoinSortField(
            field = "price",
            type = BlockJoinSortType.Long,
            parentsFilter = TermQuery("type", "parent"),
            childFilter = TermQuery("type", "child"),
        )
        assertEquals("price", sortField.field)
    }

    @Test
    fun validationRejectsEmptyAndNonFiniteTargets() {
        assertFailsWith<IllegalArgumentException> { KnnFloat16VectorQuery("v16", shortArrayOf(), 1) }
        assertFailsWith<IllegalArgumentException> { KnnFloat16VectorQuery("v16", shortArrayOf(0x7C00.toShort()), 1) }
        assertFailsWith<IllegalArgumentException> {
            Float16VectorSimilarityValuesSource(shortArrayOf(0x7E00.toShort()), "v16")
        }
    }
}
