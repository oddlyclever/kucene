package com.oddlyclever.kucene.vectors

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.apache.lucene.index.VectorSimilarityFunction as LuceneSimilarity
import org.apache.lucene.util.quantization.OptimizedScalarQuantizer as LuceneOptimizedScalarQuantizer

class LuceneOptimizedScalarQuantizerParityTest {
    private fun unitVector(dims: Int, random: Random): FloatArray {
        val v = FloatArray(dims) { random.nextFloat() * 2f - 1f }
        val norm = sqrt(v.fold(0.0) { acc, x -> acc + x * x }).toFloat()
        for (i in v.indices) v[i] /= norm
        return v
    }

    @Test
    fun scalarMultiQuantizeAndDeQuantizeMatchLucene106() {
        val random = Random(106212)
        val pairs = listOf(
            VectorSimilarity.Euclidean to LuceneSimilarity.EUCLIDEAN,
            VectorSimilarity.DotProduct to LuceneSimilarity.DOT_PRODUCT,
            VectorSimilarity.Cosine to LuceneSimilarity.COSINE,
            VectorSimilarity.MaximumInnerProduct to LuceneSimilarity.MAXIMUM_INNER_PRODUCT,
        )
        val bitsList = byteArrayOf(1, 2, 4, 7, 8)
        for (dims in intArrayOf(32, 37)) {
            for ((kSim, lSim) in pairs) {
                val kQuantizer = OptimizedScalarQuantizer(kSim)
                val lQuantizer = LuceneOptimizedScalarQuantizer(lSim)
                val raw = if (kSim == VectorSimilarity.Cosine) {
                    unitVector(dims, random)
                } else {
                    FloatArray(dims) { random.nextFloat() * 5f - 2.5f }
                }
                val centroid = if (kSim == VectorSimilarity.Cosine) {
                    unitVector(dims, random)
                } else {
                    FloatArray(dims) { random.nextFloat() * 2f - 1f }
                }

                // multiScalarQuantize parity
                val kMultiDest = Array(bitsList.size) { ByteArray(dims) }
                val lMultiDest = Array(bitsList.size) { ByteArray(dims) }
                val kMultiRes = kQuantizer.multiScalarQuantize(raw.copyOf(), kMultiDest, bitsList, centroid)
                val lMultiRes = lQuantizer.multiScalarQuantize(raw.copyOf(), lMultiDest, bitsList, centroid)
                assertEquals(lMultiRes.size, kMultiRes.size)
                for (bi in bitsList.indices) {
                    assertContentEquals(lMultiDest[bi], kMultiDest[bi], "multi dest mismatch dims=$dims sim=$kSim b=${bitsList[bi]}")
                    assertEquals(lMultiRes[bi].quantizedComponentSum(), kMultiRes[bi].quantizedComponentSum)
                    assertTrue(abs(lMultiRes[bi].lowerInterval() - kMultiRes[bi].lowerInterval) < 1e-5f)
                    assertTrue(abs(lMultiRes[bi].upperInterval() - kMultiRes[bi].upperInterval) < 1e-5f)
                    assertTrue(abs(lMultiRes[bi].additionalCorrection() - kMultiRes[bi].additionalCorrection) < 1e-5f)
                }

                // single scalarQuantize + deQuantize parity
                for (b in bitsList) {
                    val kDest = ByteArray(dims)
                    val lDest = ByteArray(dims)
                    val kRes = kQuantizer.scalarQuantize(raw.copyOf(), kDest, b, centroid)
                    val lRes = lQuantizer.scalarQuantize(raw.copyOf(), lDest, b, centroid)
                    assertContentEquals(lDest, kDest, "single dest mismatch dims=$dims sim=$kSim b=$b")
                    assertEquals(lRes.quantizedComponentSum(), kRes.quantizedComponentSum)
                    assertTrue(abs(lRes.lowerInterval() - kRes.lowerInterval) < 1e-5f)
                    assertTrue(abs(lRes.upperInterval() - kRes.upperInterval) < 1e-5f)
                    assertTrue(abs(lRes.additionalCorrection() - kRes.additionalCorrection) < 1e-5f)

                    val kRecon = OptimizedScalarQuantizer.deQuantize(
                        kDest,
                        FloatArray(dims),
                        b,
                        kRes.lowerInterval,
                        kRes.upperInterval,
                        centroid,
                    )
                    val lRecon = LuceneOptimizedScalarQuantizer.deQuantize(
                        lDest,
                        FloatArray(dims),
                        b,
                        lRes.lowerInterval(),
                        lRes.upperInterval(),
                        centroid,
                    )
                    for (i in 0 until dims) {
                        assertTrue(abs(lRecon[i] - kRecon[i]) < 1e-6f)
                    }
                }
            }
        }
    }

    @Test
    fun packingAndTranspositionHelpersMatchLucene106() {
        for (dims in intArrayOf(19, 32, 37)) {
            assertEquals(
                LuceneOptimizedScalarQuantizer.discretize(dims, 8),
                OptimizedScalarQuantizer.discretize(dims, 8),
            )
            val bucketBytes = OptimizedScalarQuantizer.discretize(dims, 8) / 8

            // Binary pack/unpack
            val bits = ByteArray(dims) { i -> ((i * 7 + 1) % 2).toByte() }
            val kBinPacked = ByteArray(bucketBytes)
            val lBinPacked = ByteArray(bucketBytes)
            OptimizedScalarQuantizer.packAsBinary(bits, kBinPacked)
            LuceneOptimizedScalarQuantizer.packAsBinary(bits, lBinPacked)
            assertContentEquals(lBinPacked, kBinPacked)

            val kBinUnpacked = ByteArray(dims)
            val lBinUnpacked = ByteArray(dims)
            OptimizedScalarQuantizer.unpackBinary(kBinPacked, kBinUnpacked)
            LuceneOptimizedScalarQuantizer.unpackBinary(lBinPacked, lBinUnpacked)
            assertContentEquals(lBinUnpacked, kBinUnpacked)

            // Dibit transpose/untranspose
            val dibits = ByteArray(dims) { i -> ((i * 5 + 2) % 4).toByte() }
            val kDibitPacked = ByteArray(bucketBytes * 2)
            val lDibitPacked = ByteArray(bucketBytes * 2)
            OptimizedScalarQuantizer.transposeDibit(dibits, kDibitPacked)
            LuceneOptimizedScalarQuantizer.transposeDibit(dibits, lDibitPacked)
            assertContentEquals(lDibitPacked, kDibitPacked)

            val kDibitUnpacked = ByteArray(dims)
            val lDibitUnpacked = ByteArray(dims)
            OptimizedScalarQuantizer.untransposeDibit(kDibitPacked, kDibitUnpacked)
            LuceneOptimizedScalarQuantizer.untransposeDibit(lDibitPacked, lDibitUnpacked)
            assertContentEquals(lDibitUnpacked, kDibitUnpacked)

            // Half-byte transpose
            val halfBytes = ByteArray(dims) { i -> ((i * 11 + 3) % 16).toByte() }
            val kHalfPacked = ByteArray(bucketBytes * 4)
            val lHalfPacked = ByteArray(bucketBytes * 4)
            OptimizedScalarQuantizer.transposeHalfByte(halfBytes, kHalfPacked)
            LuceneOptimizedScalarQuantizer.transposeHalfByte(halfBytes, lHalfPacked)
            assertContentEquals(lHalfPacked, kHalfPacked)
        }
    }
}
