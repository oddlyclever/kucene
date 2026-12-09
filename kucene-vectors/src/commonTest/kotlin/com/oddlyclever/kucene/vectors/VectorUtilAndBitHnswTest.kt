package com.oddlyclever.kucene.vectors

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VectorUtilAndBitHnswTest {
    @Test
    fun floatVectorOpsAndValidation() {
        val a = FloatArray(40) { (it + 1) * 0.25f }
        val b = FloatArray(40) { (40 - it) * 0.1f }
        val dot = VectorUtil.dotProduct(a, b)
        val sqDist = VectorUtil.squareDistance(a, b)
        val cos = VectorUtil.cosine(a, b)

        var expectedDot = 0.0
        var expectedSq = 0.0
        for (i in a.indices) {
            expectedDot += a[i] * b[i]
            val d = a[i] - b[i]
            expectedSq += d * d
        }
        assertTrue(abs(dot - expectedDot) < 1e-2)
        assertTrue(abs(sqDist - expectedSq) < 1e-2)
        assertTrue(cos in -1.0001f..1.0001f)

        val added = a.copyOf()
        VectorUtil.add(added, b)
        assertTrue(abs(added[0] - (a[0] + b[0])) < 1e-6f)
        assertTrue(abs(added[39] - (a[39] + b[39])) < 1e-6f)

        assertFailsWith<IllegalArgumentException> { VectorUtil.dotProduct(floatArrayOf(1f), floatArrayOf(1f, 2f)) }
        assertFailsWith<IllegalArgumentException> { VectorUtil.checkFinite(floatArrayOf(1f, Float.NaN)) }
        assertEquals(2, VectorUtil.checkFinite(floatArrayOf(1f, 2f)).size)
        assertTrue(VectorUtil.isZeroVector(floatArrayOf(0f, -0f)))
        assertFalse(VectorUtil.isZeroVector(floatArrayOf(0f, 1f)))
    }

    @Test
    fun normalizeAndScoreScaling() {
        val v = floatArrayOf(3f, 4f)
        assertFalse(VectorUtil.isUnitVector(v))
        VectorUtil.l2normalize(v)
        assertTrue(VectorUtil.isUnitVector(v))
        assertTrue(abs(v[0] - 0.6f) < 1e-5f)
        assertTrue(abs(v[1] - 0.8f) < 1e-5f)

        val zero = floatArrayOf(0f, 0f)
        assertFailsWith<IllegalArgumentException> { VectorUtil.l2normalize(zero) }
        assertContentEquals(floatArrayOf(0f, 0f), VectorUtil.l2normalize(zero, throwOnZero = false))

        assertTrue(abs(VectorUtil.scaleMaxInnerProductScore(-3f) - 0.25f) < 1e-6f)
        assertTrue(abs(VectorUtil.scaleMaxInnerProductScore(2.5f) - 3.5f) < 1e-6f)
        assertTrue(abs(VectorUtil.normalizeToUnitInterval(-1.5f) - 0f) < 1e-6f)
        assertTrue(abs(VectorUtil.normalizeToUnitInterval(0.5f) - 0.75f) < 1e-6f)
        assertTrue(abs(VectorUtil.normalizeDistanceToUnitInterval(3f) - 0.25f) < 1e-6f)
    }

    @Test
    fun byteInt4BitAndQuantizationOps() {
        val b1 = byteArrayOf(10, -20, 30, -40)
        val b2 = byteArrayOf(-5, 10, 15, 20)
        assertEquals(-50 - 200 + 450 - 800, VectorUtil.dotProduct(b1, b2))
        assertEquals(225 + 900 + 225 + 3600, VectorUtil.squareDistance(b1, b2))
        assertTrue(VectorUtil.dotProductScore(b1, b2) in 0f..1f)

        val u1 = byteArrayOf((-1).toByte(), 2) // unsigned: 255, 2
        val u2 = byteArrayOf(3, 4)
        assertEquals(255 * 3 + 8, VectorUtil.uint8DotProduct(u1, u2))
        assertEquals((255 - 3) * (255 - 3) + 4, VectorUtil.uint8SquareDistance(u1, u2))

        val raw = byteArrayOf(1, 2, 3, 4, 5, 6)
        val packed = ByteArray(3) { i -> ((raw[i].toInt() shl 4) or raw[i + 3].toInt()).toByte() }
        val unpacked = ByteArray(6)
        VectorUtil.int4Unpack(packed, unpacked)
        assertContentEquals(raw, unpacked)
        assertEquals(VectorUtil.int4DotProduct(raw, raw), VectorUtil.int4DotProductSinglePacked(raw, packed))
        assertEquals(VectorUtil.int4DotProduct(raw, raw), VectorUtil.int4DotProductBothPacked(packed, packed))
        assertEquals(0, VectorUtil.int4SquareDistance(raw, raw))
        assertEquals(0, VectorUtil.int4SquareDistanceSinglePacked(raw, packed))
        assertEquals(0, VectorUtil.int4SquareDistanceBothPacked(packed, packed))

        val bitsA = byteArrayOf(0x0F.toByte(), 0xAA.toByte())
        val bitsB = byteArrayOf(0xFF.toByte(), 0x55.toByte())
        assertEquals(4 + 8, VectorUtil.xorBitCount(bitsA, bitsB))

        // Bit-stripe dot products
        val q4 = byteArrayOf(0xFF.toByte(), 0x00, 0xFF.toByte(), 0x00)
        val d1 = byteArrayOf(0x0F.toByte())
        assertEquals(4L + (4L shl 2), VectorUtil.int4BitDotProduct(q4, d1))
        val d2 = byteArrayOf(0x0F.toByte(), 0x03.toByte())
        assertEquals(VectorUtil.int4DibitDotProduct(q4, d2), (4L + (2L shl 1)) + ((4L + (2L shl 1)) shl 2))

        // GEQ, filterByScore, and minMaxScalarQuantize
        val buf = intArrayOf(2, 5, 8, 12, 20)
        assertEquals(2, VectorUtil.findNextGEQ(buf, 6, 0, buf.size))
        assertEquals(5, VectorUtil.findNextGEQ(buf, 99, 0, buf.size))

        val docs = intArrayOf(10, 11, 12, 13)
        val scores = doubleArrayOf(0.4, 0.8, 0.2, 0.9)
        assertEquals(2, VectorUtil.filterByScore(docs, scores, 0.5, 4))
        assertEquals(11, docs[0])
        assertEquals(13, docs[1])

        val src = floatArrayOf(-1f, 0f, 0.5f, 1f)
        val qDest = ByteArray(4)
        val offset = VectorUtil.minMaxScalarQuantize(src, qDest, 127f / 2f, 2f / 127f, -1f, 1f)
        assertTrue(offset.isFinite())
        val recalc = VectorUtil.recalculateOffset(qDest, 2f / 127f, -1f, 127f / 2f, 2f / 127f, -1f, 1f)
        assertTrue(recalc.isFinite())
    }

    @Test
    fun bitHnswVectorIndexSearchAndFiltering() {
        val index = BitHnswVectorIndex(dimensions = 2, maxConnections = 4, efConstruction = 16, efSearch = 16)
        val vecs = listOf(
            byteArrayOf(0x00, 0x00), // all zeros valid!
            byteArrayOf(0x0F.toByte(), 0x00),
            byteArrayOf(0xFF.toByte(), 0x00),
            byteArrayOf(0xFF.toByte(), 0xFF.toByte()),
            byteArrayOf(0xF0.toByte(), 0xF0.toByte()),
        )
        vecs.forEachIndexed { docId, v -> index.add(docId, v) }
        assertEquals(5, index.size)
        assertEquals(16, index.bitDimensions)

        val exact = index.search(byteArrayOf(0xFF.toByte(), 0x00), topK = 2)
        assertEquals(2, exact.scoreDocs.size)
        assertEquals(2, exact.scoreDocs[0].docId)
        assertTrue(abs(exact.scoreDocs[0].score - 1.0) < 1e-6)

        val zeroHits = index.search(byteArrayOf(0x00, 0x00), topK = 1)
        assertEquals(0, zeroHits.scoreDocs[0].docId)

        val filtered = index.search(byteArrayOf(0xFF.toByte(), 0x00), topK = 2) { it != 2 && it % 2 == 0 }
        assertEquals(2, filtered.scoreDocs.size)
        assertTrue(filtered.scoreDocs.all { it.docId != 2 && it.docId % 2 == 0 })

        assertFailsWith<IllegalArgumentException> { index.add(0, byteArrayOf(0x00, 0x00)) }
        assertFailsWith<IllegalArgumentException> { index.add(9, byteArrayOf(0x00)) }
    }
}
