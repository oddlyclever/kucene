package com.oddlyclever.kucene.vectors

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OptimizedScalarQuantizerTest {
    private fun unitVector(dims: Int, random: Random): FloatArray {
        val v = FloatArray(dims) { random.nextFloat() * 2f - 1f }
        val norm = sqrt(v.fold(0.0) { acc, x -> acc + x * x }).toFloat()
        for (i in v.indices) v[i] /= norm
        return v
    }

    @Test
    fun scalarAndMultiQuantizeAndDeQuantizeAcrossBitWidths() {
        val random = Random(212)
        val dims = 32
        val bitsList = byteArrayOf(1, 2, 4, 7, 8)
        for (similarity in VectorSimilarity.entries) {
            val quantizer = OptimizedScalarQuantizer(similarity)
            val raw = if (similarity == VectorSimilarity.Cosine) {
                unitVector(dims, random)
            } else {
                FloatArray(dims) { random.nextFloat() * 4f - 2f }
            }
            val centroid = if (similarity == VectorSimilarity.Cosine) {
                unitVector(dims, random)
            } else {
                FloatArray(dims) { random.nextFloat() * 2f - 1f }
            }

            val multiDest = Array(bitsList.size) { ByteArray(dims) }
            val multiRes = quantizer.multiScalarQuantize(raw.copyOf(), multiDest, bitsList, centroid)
            assertEquals(bitsList.size, multiRes.size)

            for (bi in bitsList.indices) {
                val b = bitsList[bi]
                val singleDest = ByteArray(dims)
                val singleRes = quantizer.scalarQuantize(raw.copyOf(), singleDest, b, centroid)
                assertContentEquals(singleDest, multiDest[bi], "Mismatch for $similarity b=$b")
                assertEquals(singleRes, multiRes[bi], "Result mismatch for $similarity b=$b")

                val maxLevel = (1 shl b.toInt()) - 1
                var sum = 0
                for (v in singleDest) {
                    val unsigned = v.toInt() and 0xFF
                    assertTrue(unsigned in 0..maxLevel, "Out of range code $unsigned for b=$b")
                    sum += unsigned
                }
                assertEquals(sum, singleRes.quantizedComponentSum)

                val reconstructed = FloatArray(dims)
                val ret = OptimizedScalarQuantizer.deQuantize(
                    singleDest,
                    reconstructed,
                    b,
                    singleRes.lowerInterval,
                    singleRes.upperInterval,
                    centroid,
                )
                assertTrue(ret === reconstructed)
                assertTrue(reconstructed.all { it.isFinite() })
                if (b >= 7) {
                    var mse = 0.0
                    for (i in raw.indices) {
                        val d = raw[i] - reconstructed[i]
                        mse += d * d
                    }
                    assertTrue(mse / dims < 0.05, "Unexpectedly high reconstruction MSE $mse for $similarity b=$b")
                }
            }
        }
    }

    @Test
    fun constantAndEqualToCentroidVectorsProduceFiniteResults() {
        val dims = 16
        val centroid = FloatArray(dims) { 0.25f }
        val equalVec = FloatArray(dims) { 0.25f }
        val quantizer = OptimizedScalarQuantizer(VectorSimilarity.Euclidean)
        val dest = ByteArray(dims)
        val res = quantizer.scalarQuantize(equalVec, dest, 4.toByte(), centroid)
        assertTrue(res.lowerInterval.isFinite())
        assertTrue(res.upperInterval.isFinite())
        assertEquals(0f, res.additionalCorrection)
        assertEquals(0, res.quantizedComponentSum)
        assertContentEquals(ByteArray(dims), dest)

        val recon = OptimizedScalarQuantizer.deQuantize(dest, FloatArray(dims), 4.toByte(), res.lowerInterval, res.upperInterval, centroid)
        for (i in recon.indices) {
            assertTrue(abs(recon[i] - centroid[i]) < 1e-6f)
        }
    }

    @Test
    fun binaryDibitHalfBytePackingAndDiscretizeRoundTrips() {
        assertEquals(0, OptimizedScalarQuantizer.discretize(0, 8))
        assertEquals(8, OptimizedScalarQuantizer.discretize(1, 8))
        assertEquals(16, OptimizedScalarQuantizer.discretize(13, 8))
        assertEquals(32, OptimizedScalarQuantizer.discretize(32, 8))

        for (dims in intArrayOf(13, 16)) {
            val buckets = OptimizedScalarQuantizer.discretize(dims, 8) / 8
            val bits = ByteArray(dims) { i -> ((i * 3 + 1) % 2).toByte() }
            val packedBin = ByteArray(buckets)
            OptimizedScalarQuantizer.packAsBinary(bits, packedBin)
            val unpackedBin = ByteArray(dims)
            OptimizedScalarQuantizer.unpackBinary(packedBin, unpackedBin)
            assertContentEquals(bits, unpackedBin)

            val dibits = ByteArray(dims) { i -> (i % 4).toByte() }
            val packedDibit = ByteArray(buckets * 2)
            OptimizedScalarQuantizer.transposeDibit(dibits, packedDibit)
            val unpackedDibit = ByteArray(dims)
            OptimizedScalarQuantizer.untransposeDibit(packedDibit, unpackedDibit)
            assertContentEquals(dibits, unpackedDibit)
        }

        val halfDims = 16
        val q = ByteArray(halfDims) { i -> (i % 16).toByte() }
        val dBin = ByteArray(halfDims) { i -> ((i + 1) % 2).toByte() }
        val qTransposed = ByteArray((halfDims / 8) * 4)
        val dPacked = ByteArray(halfDims / 8)
        OptimizedScalarQuantizer.transposeHalfByte(q, qTransposed)
        OptimizedScalarQuantizer.packAsBinary(dBin, dPacked)
        var expectedDot = 0L
        for (i in 0 until halfDims) expectedDot += q[i].toLong() * dBin[i].toLong()
        assertEquals(expectedDot, VectorUtil.int4BitDotProduct(qTransposed, dPacked))
    }
}
