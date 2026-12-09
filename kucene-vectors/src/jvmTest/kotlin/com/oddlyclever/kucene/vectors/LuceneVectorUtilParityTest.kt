package com.oddlyclever.kucene.vectors

import org.apache.lucene.util.VectorUtil as LuceneVectorUtil
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneVectorUtilParityTest {
    @Test
    fun floatByteAndInt4VectorUtilMatchesLucene106() {
        val random = Random(208)
        for (dim in listOf(4, 15, 32, 33, 64, 97)) {
            val fa = FloatArray(dim) { (random.nextFloat() - 0.5f) * 4f }
            val fb = FloatArray(dim) { (random.nextFloat() - 0.5f) * 4f }

            assertEquals(LuceneVectorUtil.dotProduct(fa, fb).toRawBits(), VectorUtil.dotProduct(fa, fb).toRawBits())
            assertEquals(LuceneVectorUtil.squareDistance(fa, fb).toRawBits(), VectorUtil.squareDistance(fa, fb).toRawBits())
            assertTrue(abs(LuceneVectorUtil.cosine(fa, fb) - VectorUtil.cosine(fa, fb)) <= 1e-5f)
            assertEquals(LuceneVectorUtil.isUnitVector(fa), VectorUtil.isUnitVector(fa))

            val normL = LuceneVectorUtil.l2normalize(fa.copyOf(), true)
            val normK = VectorUtil.l2normalize(fa.copyOf(), true)
            for (i in normL.indices) {
                assertTrue(abs(normL[i] - normK[i]) <= 1e-6f)
            }
            assertEquals(LuceneVectorUtil.isUnitVector(normL), VectorUtil.isUnitVector(normK))

            val addL = fa.copyOf()
            val addK = fa.copyOf()
            LuceneVectorUtil.add(addL, fb)
            VectorUtil.add(addK, fb)
            assertContentEquals(addL, addK)

            val ba = ByteArray(dim) { random.nextInt(-128, 128).toByte() }
            val bb = ByteArray(dim) { random.nextInt(-128, 128).toByte() }
            assertEquals(LuceneVectorUtil.dotProduct(ba, bb), VectorUtil.dotProduct(ba, bb))
            assertEquals(LuceneVectorUtil.squareDistance(ba, bb), VectorUtil.squareDistance(ba, bb))
            assertTrue(abs(LuceneVectorUtil.cosine(ba, bb) - VectorUtil.cosine(ba, bb)) <= 1e-6f)
            assertEquals(LuceneVectorUtil.uint8DotProduct(ba, bb), VectorUtil.uint8DotProduct(ba, bb))
            assertEquals(LuceneVectorUtil.uint8SquareDistance(ba, bb), VectorUtil.uint8SquareDistance(ba, bb))
            assertEquals(LuceneVectorUtil.xorBitCount(ba, bb), VectorUtil.xorBitCount(ba, bb))
            assertEquals(LuceneVectorUtil.dotProductScore(ba, bb).toRawBits(), VectorUtil.dotProductScore(ba, bb).toRawBits())
        }
    }

    @Test
    fun int4PackingQuantizationAndFilteringMatchLucene106() {
        val random = Random(106)
        val dim = 32
        val rawA = ByteArray(dim) { random.nextInt(0, 16).toByte() }
        val rawB = ByteArray(dim) { random.nextInt(0, 16).toByte() }
        val half = dim / 2
        val packedA = ByteArray(half) { i -> ((rawA[i].toInt() shl 4) or rawA[i + half].toInt()).toByte() }
        val packedB = ByteArray(half) { i -> ((rawB[i].toInt() shl 4) or rawB[i + half].toInt()).toByte() }

        assertEquals(LuceneVectorUtil.int4DotProduct(rawA, rawB), VectorUtil.int4DotProduct(rawA, rawB))
        assertEquals(LuceneVectorUtil.int4DotProductSinglePacked(rawA, packedB), VectorUtil.int4DotProductSinglePacked(rawA, packedB))
        assertEquals(LuceneVectorUtil.int4DotProductBothPacked(packedA, packedB), VectorUtil.int4DotProductBothPacked(packedA, packedB))
        assertEquals(LuceneVectorUtil.int4SquareDistance(rawA, rawB), VectorUtil.int4SquareDistance(rawA, rawB))
        assertEquals(LuceneVectorUtil.int4SquareDistanceSinglePacked(rawA, packedB), VectorUtil.int4SquareDistanceSinglePacked(rawA, packedB))
        assertEquals(LuceneVectorUtil.int4SquareDistanceBothPacked(packedA, packedB), VectorUtil.int4SquareDistanceBothPacked(packedA, packedB))

        val lUnpacked = ByteArray(dim)
        val kUnpacked = ByteArray(dim)
        LuceneVectorUtil.int4Unpack(packedA, lUnpacked)
        VectorUtil.int4Unpack(packedA, kUnpacked)
        assertContentEquals(lUnpacked, kUnpacked)

        val qBit = ByteArray(32) { random.nextInt().toByte() }
        val dBit = ByteArray(8) { random.nextInt().toByte() }
        assertEquals(LuceneVectorUtil.int4BitDotProduct(qBit, dBit), VectorUtil.int4BitDotProduct(qBit, dBit))

        val qDibit = ByteArray(32) { random.nextInt().toByte() }
        val dDibit = ByteArray(16) { random.nextInt().toByte() }
        assertEquals(LuceneVectorUtil.int4DibitDotProduct(qDibit, dDibit), VectorUtil.int4DibitDotProduct(qDibit, dDibit))

        val fVec = FloatArray(32) { (random.nextFloat() - 0.5f) * 3f }
        val minQ = -1.2f
        val maxQ = 1.4f
        val scale = 127f / (maxQ - minQ)
        val alpha = (maxQ - minQ) / 127f
        val lDest = ByteArray(32)
        val kDest = ByteArray(32)
        val lCorr = LuceneVectorUtil.minMaxScalarQuantize(fVec, lDest, scale, alpha, minQ, maxQ)
        val kCorr = VectorUtil.minMaxScalarQuantize(fVec, kDest, scale, alpha, minQ, maxQ)
        assertContentEquals(lDest, kDest)
        assertEquals(lCorr.toRawBits(), kCorr.toRawBits())

        val newMin = -1.5f
        val newMax = 1.5f
        val newScale = 127f / (newMax - newMin)
        val newAlpha = (newMax - newMin) / 127f
        assertEquals(
            LuceneVectorUtil.recalculateOffset(lDest, alpha, minQ, newScale, newAlpha, newMin, newMax).toRawBits(),
            VectorUtil.recalculateOffset(kDest, alpha, minQ, newScale, newAlpha, newMin, newMax).toRawBits(),
        )

        val sorted = intArrayOf(1, 3, 7, 15, 22, 40)
        for (target in listOf(0, 1, 6, 7, 25, 100)) {
            assertEquals(
                LuceneVectorUtil.findNextGEQ(sorted, target, 0, sorted.size),
                VectorUtil.findNextGEQ(sorted, target, 0, sorted.size),
            )
        }

        val lDocs = intArrayOf(0, 1, 2, 3, 4, 5)
        val kDocs = lDocs.copyOf()
        val lScores = doubleArrayOf(0.1, 0.6, 0.5, 0.9, 0.3, 0.7)
        val kScores = lScores.copyOf()
        val lKept = LuceneVectorUtil.filterByScore(lDocs, lScores, 0.5, 6)
        val kKept = VectorUtil.filterByScore(kDocs, kScores, 0.5, 6)
        assertEquals(lKept, kKept)
        assertContentEquals(lDocs.copyOf(lKept), kDocs.copyOf(kKept))
    }
}
