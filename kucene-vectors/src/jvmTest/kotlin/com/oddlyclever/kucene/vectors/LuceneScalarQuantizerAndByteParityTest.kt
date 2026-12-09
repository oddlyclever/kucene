package com.oddlyclever.kucene.vectors

import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.KnnByteVectorField
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.StoredField as LuceneStoredField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.FloatVectorValues
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.index.VectorSimilarityFunction
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.KnnByteVectorQuery
import org.apache.lucene.search.KnnFloatVectorQuery
import org.apache.lucene.search.TermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.VectorUtil
import org.apache.lucene.util.quantization.ScalarQuantizedVectorSimilarity as LuceneQuantizedSimilarity
import org.apache.lucene.util.quantization.ScalarQuantizer as LuceneScalarQuantizer
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneScalarQuantizerAndByteParityTest {
    private val mapping = listOf(
        VectorSimilarity.Euclidean to VectorSimilarityFunction.EUCLIDEAN,
        VectorSimilarity.DotProduct to VectorSimilarityFunction.DOT_PRODUCT,
        VectorSimilarity.Cosine to VectorSimilarityFunction.COSINE,
        VectorSimilarity.MaximumInnerProduct to VectorSimilarityFunction.MAXIMUM_INNER_PRODUCT,
    )

    @Test
    fun byteSimilarityFunctionsMatchLucene() {
        val pairs = listOf(
            byteArrayOf(10, 20, -30, 40) to byteArrayOf(12, 18, -28, 42),
            byteArrayOf(64, 64, 0, -64) to byteArrayOf(-64, 64, 15, 32),
            byteArrayOf(127, -128, 1, -1) to byteArrayOf(-10, 50, -90, 110),
        )

        for ((a, b) in pairs) {
            for ((kSim, lSim) in mapping) {
                val expected = lSim.compare(a, b)
                val actual = kSim.compare(a, b)
                assertTrue(
                    abs(expected - actual) < 1e-6f,
                    "Byte score mismatch for $kSim: expected=$expected actual=$actual",
                )
            }
        }
    }

    @Test
    fun byteHnswMatchesLuceneKnnByteVectorQuery() {
        val vectors = listOf(
            byteArrayOf(100, 0, 0, 0),
            byteArrayOf(90, 30, 0, 0),
            byteArrayOf(0, 100, 0, 0),
            byteArrayOf(0, 0, 100, 0),
            byteArrayOf(0, 0, 0, 100),
            byteArrayOf(50, 50, 50, 50),
        )
        val categories = listOf("even", "odd", "even", "odd", "even", "odd")
        val query = byteArrayOf(95, 15, 0, 0)

        for ((kSim, lSim) in mapping) {
            val kIndex = ByteHnswVectorIndex(dimensions = 4, similarity = kSim)
            vectors.forEachIndexed { idx, vec -> kIndex.add(idx, vec) }
            val kUnfiltered = kIndex.search(query, topK = 3)
            val kFiltered = kIndex.search(query, topK = 2) { categories[it] == "odd" }

            ByteBuffersDirectory().use { dir ->
                IndexWriter(dir, IndexWriterConfig()).use { writer ->
                    vectors.forEachIndexed { idx, vec ->
                        val doc = LuceneDocument()
                        doc.add(LuceneStoredField("id", idx))
                        doc.add(LuceneStringField("cat", categories[idx], LuceneField.Store.NO))
                        doc.add(KnnByteVectorField("vec", vec, lSim))
                        writer.addDocument(doc)
                    }
                    writer.commit()
                }
                DirectoryReader.open(dir).use { reader ->
                    val searcher = IndexSearcher(reader)
                    val stored = searcher.storedFields()

                    val lUnfiltered = searcher.search(KnnByteVectorQuery("vec", query, 3), 3)
                    assertEquals(
                        lUnfiltered.scoreDocs.map { stored.document(it.doc).getField("id").numericValue().toInt() },
                        kUnfiltered.scoreDocs.map { it.docId },
                        "Unfiltered doc order mismatch for $kSim",
                    )
                    for (i in lUnfiltered.scoreDocs.indices) {
                        assertTrue(
                            abs(lUnfiltered.scoreDocs[i].score - kUnfiltered.scoreDocs[i].score) < 1e-5,
                            "Score mismatch at rank $i for $kSim",
                        )
                    }

                    val lFiltered = searcher.search(
                        KnnByteVectorQuery("vec", query, 2, TermQuery(Term("cat", "odd"))),
                        2,
                    )
                    assertEquals(
                        lFiltered.scoreDocs.map { stored.document(it.doc).getField("id").numericValue().toInt() },
                        kFiltered.scoreDocs.map { it.docId },
                        "Filtered doc order mismatch for $kSim",
                    )
                    for (i in lFiltered.scoreDocs.indices) {
                        assertTrue(
                            abs(lFiltered.scoreDocs[i].score - kFiltered.scoreDocs[i].score) < 1e-5,
                            "Filtered score mismatch at rank $i for $kSim",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun filteredFloatHnswMatchesLucene() {
        val random = Random(99)
        val dim = 8
        val vectors = List(60) { FloatArray(dim) { random.nextFloat() * 2f - 1f } }
        val keep = BooleanArray(vectors.size) { it % 5 == 0 }
        val query = FloatArray(dim) { random.nextFloat() * 2f - 1f }

        val kIndex = HnswVectorIndex(dimensions = dim, similarity = VectorSimilarity.Euclidean)
        vectors.forEachIndexed { idx, vec -> kIndex.add(idx, vec) }
        val kHits = kIndex.search(query, topK = 5) { keep[it] }

        ByteBuffersDirectory().use { dir ->
            IndexWriter(dir, IndexWriterConfig()).use { writer ->
                vectors.forEachIndexed { idx, vec ->
                    val doc = LuceneDocument()
                    doc.add(LuceneStoredField("id", idx))
                    if (keep[idx]) {
                        doc.add(LuceneStringField("keep", "y", LuceneField.Store.NO))
                    }
                    doc.add(KnnFloatVectorField("vec", vec, VectorSimilarityFunction.EUCLIDEAN))
                    writer.addDocument(doc)
                }
                writer.commit()
            }
            DirectoryReader.open(dir).use { reader ->
                val searcher = IndexSearcher(reader)
                val stored = searcher.storedFields()
                val lHits = searcher.search(
                    KnnFloatVectorQuery("vec", query, 5, TermQuery(Term("keep", "y"))),
                    5,
                )
                assertEquals(
                    lHits.scoreDocs.map { stored.document(it.doc).getField("id").numericValue().toInt() },
                    kHits.scoreDocs.map { it.docId },
                )
                for (i in lHits.scoreDocs.indices) {
                    assertTrue(
                        abs(lHits.scoreDocs[i].score - kHits.scoreDocs[i].score) < 1e-5,
                        "Filtered float score mismatch at rank $i",
                    )
                }
            }
        }
    }

    @Test
    fun scalarQuantizerAndSimilarityMatchLucene() {
        val random = Random(2026)
        val dim = 24
        val vectors = List(40) {
            val raw = FloatArray(dim) { random.nextFloat() * 2f - 1f }
            val norm = sqrt(raw.sumOf { (it * it).toDouble() }).toFloat()
            FloatArray(dim) { raw[it] / norm }
        }

        val ci = 0.95f

        for (bits in listOf(4.toByte(), 7.toByte())) {
            val lFull = LuceneScalarQuantizer.fromVectors(FloatVectorValues.fromFloats(vectors, dim), 1.0f, vectors.size, bits)
            val kFull = ScalarQuantizer.fromVectors(vectors, 1.0f, bits)
            assertTrue(abs(lFull.lowerQuantile - kFull.lowerQuantile) < 1e-6f)
            assertTrue(abs(lFull.upperQuantile - kFull.upperQuantile) < 1e-6f)

            val lCi = LuceneScalarQuantizer.fromVectors(FloatVectorValues.fromFloats(vectors, dim), ci, vectors.size, bits)
            val kCi = ScalarQuantizer.fromVectors(vectors, ci, bits)
            assertTrue(
                abs(lCi.lowerQuantile - kCi.lowerQuantile) < 1e-5f,
                "lowerQuantile mismatch: lucene=${lCi.lowerQuantile} kucene=${kCi.lowerQuantile}",
            )
            assertTrue(
                abs(lCi.upperQuantile - kCi.upperQuantile) < 1e-5f,
                "upperQuantile mismatch: lucene=${lCi.upperQuantile} kucene=${kCi.upperQuantile}",
            )

            for ((kSim, lSim) in mapping) {
                val lQBytes = ByteArray(dim)
                val kQBytes = ByteArray(dim)
                val lVBytes = ByteArray(dim)
                val kVBytes = ByteArray(dim)

                val lQOff = lCi.quantize(vectors[0], lQBytes, lSim)
                val kQOff = kCi.quantize(vectors[0], kQBytes, kSim)
                val lVOff = lCi.quantize(vectors[1], lVBytes, lSim)
                val kVOff = kCi.quantize(vectors[1], kVBytes, kSim)

                assertContentEquals(lQBytes, kQBytes, "Quantized bytes mismatch for $kSim bits=$bits")
                assertContentEquals(lVBytes, kVBytes, "Quantized doc bytes mismatch for $kSim bits=$bits")
                assertTrue(abs(lQOff - kQOff) < 1e-5f, "Offset mismatch: $lQOff vs $kQOff")
                assertTrue(abs(lVOff - kVOff) < 1e-5f, "Doc offset mismatch: $lVOff vs $kVOff")

                val lRecalc = lFull.recalculateCorrectiveOffset(lVBytes, lCi, lSim)
                val kRecalc = kFull.recalculateCorrectiveOffset(kVBytes, kCi, kSim)
                assertTrue(abs(lRecalc - kRecalc) < 1e-5f, "Recalc offset mismatch: $lRecalc vs $kRecalc")

                val lDequant = FloatArray(dim)
                val kDequant = FloatArray(dim)
                lCi.deQuantize(lVBytes, lDequant)
                kCi.deQuantize(kVBytes, kDequant)
                for (d in 0 until dim) {
                    assertTrue(abs(lDequant[d] - kDequant[d]) < 1e-5f)
                }

                val lQuantSim = LuceneQuantizedSimilarity.fromVectorSimilarity(lSim, lCi.constantMultiplier, bits)
                val kQuantSim = ScalarQuantizedVectorSimilarity.fromVectorSimilarity(kSim, kCi.constantMultiplier, bits)
                val lScore = lQuantSim.score(lQBytes, lQOff, lVBytes, lVOff)
                val kScore = kQuantSim.score(kQBytes, kQOff, kVBytes, kVOff)
                assertTrue(
                    abs(lScore - kScore) < 1e-5f,
                    "Quantized score mismatch for $kSim bits=$bits: $lScore vs $kScore",
                )

                if (kSim != VectorSimilarity.Cosine) {
                    val lAuto = LuceneScalarQuantizer.fromVectorsAutoInterval(
                        FloatVectorValues.fromFloats(vectors, dim),
                        lSim,
                        vectors.size,
                        bits,
                    )
                    val kAuto = ScalarQuantizer.fromVectorsAutoInterval(vectors, kSim, bits)
                    assertTrue(
                        abs(lAuto.lowerQuantile - kAuto.lowerQuantile) < 1e-5f,
                        "Auto lowerQuantile mismatch for $kSim bits=$bits: ${lAuto.lowerQuantile} vs ${kAuto.lowerQuantile}",
                    )
                    assertTrue(
                        abs(lAuto.upperQuantile - kAuto.upperQuantile) < 1e-5f,
                        "Auto upperQuantile mismatch for $kSim bits=$bits: ${lAuto.upperQuantile} vs ${kAuto.upperQuantile}",
                    )
                }
            }
        }
    }

    @Test
    fun int4PackUnpackMatchesLuceneVectorUtil() {
        val unpacked = ByteArray(16) { ((it * 3 + 1) % 16).toByte() }
        val packed = ByteArray(8)
        ScalarQuantizer.packInt4(unpacked, packed)

        val lUnpacked = ByteArray(16)
        VectorUtil.int4Unpack(packed, lUnpacked)
        assertContentEquals(unpacked, lUnpacked)

        val kUnpacked = ByteArray(16)
        ScalarQuantizer.unpackInt4(packed, kUnpacked)
        assertContentEquals(lUnpacked, kUnpacked)

        val queryUnpacked = ByteArray(16) { ((it + 2) % 16).toByte() }
        val expectedDot = VectorUtil.int4DotProduct(queryUnpacked, lUnpacked)
        val packedDot = VectorUtil.int4DotProductSinglePacked(queryUnpacked, packed)
        assertEquals(expectedDot, packedDot)
    }
}
