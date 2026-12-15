package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class LateInteractionBinarySortAndKnnWrappersTest {

    @Test
    fun lateInteractionFieldValuesSourceRescorerAndTopNQueryWork() {
        val m0 = arrayOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f))
        val m1 = arrayOf(floatArrayOf(0.8f, 0.6f), floatArrayOf(0.6f, 0.8f))
        val decoded = LateInteractionField.decode(LateInteractionField.encode(m0))
        assertEquals(2, decoded.size)
        assertContentEquals(m0[0], decoded[0])
        assertContentEquals(m0[1], decoded[1])

        assertFailsWith<IllegalArgumentException> { LateInteractionField.encode(emptyArray()) }
        assertFailsWith<IllegalArgumentException> { LateInteractionField.encode(arrayOf(floatArrayOf())) }
        assertFailsWith<IllegalArgumentException> {
            LateInteractionField.encode(arrayOf(floatArrayOf(1f, 2f), floatArrayOf(1f)))
        }
        assertFailsWith<IllegalArgumentException> { LateInteractionField.decode(byteArrayOf(1, 2, 3)) }

        val index = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("id", "0", stored = true), TextField("body", "lucene lucene"), LateInteractionField("li", m0))))
            addDocument(Document(listOf(StringField("id", "1", stored = true), TextField("body", "lucene"), LateInteractionField("li", m1))))
            addDocument(Document(listOf(StringField("id", "2", stored = true), TextField("body", "lucene"))))
        }
        val searcher = IndexSearcher(index.asReader())
        val baseQuery = TermQuery("body", "lucene")
        val firstPass = searcher.search(baseQuery, 10)
        val qVec = arrayOf(floatArrayOf(0.75f, 0.66f), floatArrayOf(0.6f, 0.8f))

        // LateInteractionRescorer assigns 0f for missing doc 2
        val rescorer = LateInteractionRescorer.create("li", qVec, VectorSimilarityKind.COSINE)
        val rescored = rescorer.rescore(searcher, firstPass, 10)
        assertEquals(listOf(1, 0, 2), rescored.scoreDocs.map { it.docId })
        assertEquals(0.0, rescored.scoreDocs.last().score.toDouble())

        // With fallback, missing doc 2 keeps its first-pass score
        val fallbackRescorer = LateInteractionRescorer.withFallbackToFirstPassScore("li", qVec, VectorSimilarityKind.COSINE)
        val fallback = fallbackRescorer.rescore(searcher, firstPass, 10)
        val expectedMissingScore = firstPass.scoreDocs.first { it.docId == 2 }.score
        assertTrue(abs(expectedMissingScore - fallback.scoreDocs.first { it.docId == 2 }.score) < 1e-6)

        val expl = rescorer.explain(searcher, searcher.explain(baseQuery, 1), 1)
        assertTrue(expl.isMatch && expl.value > 0.0)

        // RescoreTopNQuery.createLateInteractionQuery
        val topNQuery = RescoreTopNQuery.createLateInteractionQuery(baseQuery, 2, "li", qVec, VectorSimilarityKind.COSINE)
        val topNHits = searcher.search(topNQuery, 10)
        assertEquals(listOf(1, 0), topNHits.scoreDocs.map { it.docId })

        // Custom MultiVectorSimilarity
        val minMaxSim = MultiVectorSimilarity { _, _, _ -> 3.5f }
        val customSrc = DoubleValuesSource.lateInteraction("li", qVec, VectorSimilarityKind.DOT_PRODUCT, minMaxSim)
        assertEquals(3.5, searcher.search(FunctionQuery(customSrc), 10).scoreDocs.first().score.toDouble())
    }

    @Test
    fun sortFieldBinaryOrdersUnsignedBytesAndMissingValues() {
        val index = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("id", "0", stored = true), TextField("k", "x"), BinaryDocValuesField("bin", byteArrayOf(0x01, 0x20)))))
            addDocument(Document(listOf(StringField("id", "1", stored = true), TextField("k", "x"), BinaryDocValuesField("bin", byteArrayOf(0x7F)))))
            addDocument(Document(listOf(StringField("id", "2", stored = true), TextField("k", "x"), BinaryDocValuesField("bin", byteArrayOf(0x80.toByte())))))
            addDocument(Document(listOf(StringField("id", "3", stored = true), TextField("k", "x"))))
        }
        val reader = index.asReader()
        val searcher = IndexSearcher(reader)
        val q = TermQuery("k", "x")

        // Ascending, missing first (Lucene default): 3 (null), 0 (0x0120), 1 (0x7F), 2 (0x80)
        val ascMissingFirst = searcher.search(q, 10, Sort.of(SortField.Binary("bin")))
        assertEquals(listOf(3, 0, 1, 2), ascMissingFirst.scoreDocs.map { it.docId })
        assertEquals(ascMissingFirst.scoreDocs.map { it.docId }, index.search(q, 10, Sort.of(SortField.Binary("bin"))).scoreDocs.map { it.docId })

        // Ascending, missing last
        val ascMissingLast = searcher.search(q, 10, Sort.of(SortField.Binary("bin", reverse = false, missingLast = true)))
        assertEquals(listOf(0, 1, 2, 3), ascMissingLast.scoreDocs.map { it.docId })

        // Descending, missing last=false (flips natural cmp -> 2, 1, 0, 3)
        val desc = searcher.search(q, 10, Sort.of(SortField.Binary("bin", reverse = true)))
        assertEquals(listOf(2, 1, 0, 3), desc.scoreDocs.map { it.docId })
    }

    @Test
    fun seededAndPatienceKnnWrapperValidationAndEquality() {
        val fk = KnnFloatVectorQuery("fv", floatArrayOf(1f, 0f), k = 25, filter = TermQuery("t", "a"))
        val bk = KnnByteVectorQuery("bv", byteArrayOf(1, 2), k = 5)
        val seed = TermQuery("body", "lucene")

        val sf = SeededKnnVectorQuery.fromFloatQuery(fk, seed)
        val sb = SeededKnnVectorQuery.fromByteQuery(bk, seed)
        assertEquals("fv", sf.field)
        assertEquals(25, sf.k)
        assertEquals(TermQuery("t", "a"), sf.filter)
        assertEquals("bv", sb.field)
        assertEquals(5, sb.k)
        assertEquals(sf, SeededKnnVectorQuery.fromFloatQuery(fk, seed))
        assertNotEquals(sf, sb)

        val pf = PatienceKnnVectorQuery.fromFloatQuery(fk)
        assertEquals(PatienceKnnVectorQuery.DEFAULT_SATURATION_THRESHOLD, pf.saturationThreshold)
        assertEquals(7, pf.patience) // (25 * 0.3).toInt() == 7
        val pb = PatienceKnnVectorQuery.fromByteQuery(bk, saturationThreshold = 0.9, patience = 3)
        assertEquals(0.9, pb.saturationThreshold)
        assertEquals(3, pb.patience)
        val ps = PatienceKnnVectorQuery.fromSeededQuery(sf)
        assertEquals("fv", ps.field)

        assertEquals(0, InMemoryIndex().search(sf, 5).totalHits)
        assertEquals(0, InMemoryIndex().search(pf, 5).totalHits)

        assertFailsWith<IllegalArgumentException> { SeededKnnVectorQuery(seed, seed) }
        assertFailsWith<IllegalArgumentException> { PatienceKnnVectorQuery(seed) }
        assertFailsWith<IllegalArgumentException> { PatienceKnnVectorQuery.fromFloatQuery(fk, 1.1, 7) }
        assertFailsWith<IllegalArgumentException> { PatienceKnnVectorQuery.fromFloatQuery(fk, 0.995, -1) }
    }
}
