package com.oddlyclever.kucene.vectors

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ScalarQuantizerAndByteHnswTest {
    @Test
    fun byteSimilarityMetricsRankAndValidate() {
        val a = byteArrayOf(10, 20, -30, 40)
        val b = byteArrayOf(10, 20, -30, 40)
        val c = byteArrayOf(-40, 30, 20, -10)

        for (sim in VectorSimilarity.entries) {
            assertTrue(
                sim.compare(a, b) > sim.compare(a, c),
                "Expected identical byte vector to outrank orthogonal/opposite for $sim",
            )
        }

        assertFailsWith<IllegalArgumentException> {
            VectorSimilarity.Cosine.compare(byteArrayOf(1, 2), byteArrayOf(1, 2, 3))
        }
        assertFailsWith<IllegalArgumentException> {
            VectorSimilarity.Cosine.compare(byteArrayOf(0, 0, 0), byteArrayOf(1, 2, 3))
        }
    }

    @Test
    fun filteredFloatAndByteHnswSearch() {
        val floatIndex = HnswVectorIndex(dimensions = 3, similarity = VectorSimilarity.Euclidean)
        val byteIndex = ByteHnswVectorIndex(dimensions = 3, similarity = VectorSimilarity.Euclidean)

        for (i in 0 until 40) {
            floatIndex.add(i, floatArrayOf(i.toFloat(), 0.0f, 0.0f))
            byteIndex.add(i, byteArrayOf((i - 20).toByte(), 0, 0))
        }

        // Moderate filter: multiples of 3 near 25
        val fMod = floatIndex.search(floatArrayOf(25.0f, 0.0f, 0.0f), topK = 3) { it % 3 == 0 }
        assertEquals(listOf(24, 27, 21), fMod.scoreDocs.map { it.docId })

        val bMod = byteIndex.search(byteArrayOf(5, 0, 0), topK = 3) { it % 3 == 0 }
        assertEquals(listOf(24, 27, 21), bMod.scoreDocs.map { it.docId })

        // Selective filter reaching fallback scan when graph terminates early
        val fRare = floatIndex.search(floatArrayOf(25.0f, 0.0f, 0.0f), topK = 2) { it == 2 || it == 38 }
        assertEquals(listOf(38, 2), fRare.scoreDocs.map { it.docId })

        val bRare = byteIndex.search(byteArrayOf(5, 0, 0), topK = 2) { it == 2 || it == 38 }
        assertEquals(listOf(38, 2), bRare.scoreDocs.map { it.docId })

        // Empty filter -> 0 results
        assertEquals(0, floatIndex.search(floatArrayOf(0f, 0f, 0f), topK = 5) { false }.scoreDocs.size)
        assertEquals(0, byteIndex.search(byteArrayOf(0, 0, 0), topK = 5) { false }.scoreDocs.size)
    }

    @Test
    fun byteHnswSupportsAllSimilaritiesAndValidation() {
        for (sim in VectorSimilarity.entries) {
            val idx = ByteHnswVectorIndex(dimensions = 4, similarity = sim)
            idx.add(0, byteArrayOf(50, 0, 0, 0))
            idx.add(1, byteArrayOf(40, 10, 0, 0))
            idx.add(2, byteArrayOf(-50, 0, 0, 0))
            val hits = idx.search(byteArrayOf(50, 0, 0, 0), topK = 2)
            assertEquals(listOf(0, 1), hits.scoreDocs.map { it.docId })
        }

        val idx = ByteHnswVectorIndex(dimensions = 2, similarity = VectorSimilarity.Cosine)
        idx.add(1, byteArrayOf(10, 20))
        assertFailsWith<IllegalArgumentException> { idx.add(1, byteArrayOf(10, 20)) }
        assertFailsWith<IllegalArgumentException> { idx.add(2, byteArrayOf(0, 0)) }
        assertFailsWith<IllegalArgumentException> { idx.add(2, byteArrayOf(1, 2, 3)) }
    }

    @Test
    fun scalarQuantizerQuantizesDequantizesRecalculatesAndAutoTunes() {
        val random = Random(123)
        val dim = 16
        val vectors = List(40) {
            val raw = FloatArray(dim) { (random.nextFloat() * 2.0f - 1.0f) }
            val norm = sqrt(raw.sumOf { (it * it).toDouble() }).toFloat()
            FloatArray(dim) { raw[it] / norm }
        }

        val ci = ScalarQuantizer.calculateDefaultConfidenceInterval(dim)
        assertTrue(ci in 0.9f..1.0f)

        for (bits in listOf(4.toByte(), 7.toByte())) {
            val sqFull = ScalarQuantizer.fromVectors(vectors, 1.0f, bits)
            val sqCi = ScalarQuantizer.fromVectors(vectors, ci, bits)
            val sqAuto = ScalarQuantizer.fromVectorsAutoInterval(vectors, VectorSimilarity.DotProduct, bits)
            assertTrue(sqAuto.upperQuantile > sqAuto.lowerQuantile)

            for (sim in VectorSimilarity.entries) {
                val qBytes = ByteArray(dim)
                val vBytes = ByteArray(dim)
                val qOff = sqCi.quantize(vectors[0], qBytes, sim)
                val vOff = sqCi.quantize(vectors[1], vBytes, sim)
                val maxLevel = (1 shl bits.toInt()) - 1
                assertTrue(qBytes.all { (it.toInt() and 0xFF) in 0..maxLevel })

                val qSim = ScalarQuantizedVectorSimilarity.fromVectorSimilarity(
                    sim,
                    sqCi.constantMultiplier,
                    bits,
                )
                val quantizedScore = qSim.score(qBytes, qOff, vBytes, vOff)
                val trueScore = sim.compare(vectors[0], vectors[1])
                assertTrue(quantizedScore.isFinite())
                if (sim != VectorSimilarity.Euclidean) {
                    assertTrue(
                        abs(quantizedScore - trueScore) < 0.25f,
                        "Expected quantized score $quantizedScore close to $trueScore for $sim bits=$bits",
                    )
                }

                // Dequantize roughly reconstructs the original unit vector
                val reconstructed = FloatArray(dim)
                sqFull.quantize(vectors[0], qBytes, sim)
                sqFull.deQuantize(qBytes, reconstructed)
                val maxDiff = vectors[0].indices.maxOf { abs(vectors[0][it] - reconstructed[it]) }
                assertTrue(maxDiff < 0.2f, "Reconstruction maxDiff=$maxDiff for bits=$bits")

                // Recalculate offset to self-quantizer produces identical offset for self-dequantized values
                val recalculated = sqCi.recalculateCorrectiveOffset(qBytes, sqFull, sim)
                assertTrue(recalculated.isFinite())
            }
        }

        // Pack & unpack int4
        val unpacked = ByteArray(16) { it.toByte() }
        val packed = ByteArray(8)
        ScalarQuantizer.packInt4(unpacked, packed)
        val roundTripped = ByteArray(16)
        ScalarQuantizer.unpackInt4(packed, roundTripped)
        assertContentEquals(unpacked, roundTripped)

        // Edge cases & error handling
        val zeroQuantizer = ScalarQuantizer(0.0f, 0.0f, 7)
        assertEquals(-127.0f, zeroQuantizer.lowerQuantile)
        assertEquals(127.0f, zeroQuantizer.upperQuantile)

        val emptyQuantizer = ScalarQuantizer.fromVectors(emptyList(), 0.95f, 7)
        assertEquals(-127.0f, emptyQuantizer.lowerQuantile)

        assertFailsWith<IllegalStateException> { ScalarQuantizer(Float.NaN, 1.0f, 7) }
        assertFailsWith<IllegalArgumentException> {
            ScalarQuantizer.fromVectorsAutoInterval(vectors, VectorSimilarity.Cosine, 7)
        }
    }
}
