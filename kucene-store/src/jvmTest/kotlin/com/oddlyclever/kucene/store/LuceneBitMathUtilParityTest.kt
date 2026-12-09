package com.oddlyclever.kucene.store

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.apache.lucene.util.BitUtil as LuceneBitUtil
import org.apache.lucene.util.LongBitSet as LuceneLongBitSet
import org.apache.lucene.util.MathUtil as LuceneMathUtil

class LuceneBitMathUtilParityTest {

    @Test
    fun testLongBitSetParityWithLucene() {
        val rng = Random(20401)
        for (numBits in listOf(0L, 1L, 63L, 64L, 65L, 250L, 1024L)) {
            assertEquals(LuceneLongBitSet.bits2words(numBits), LongBitSet.bits2words(numBits))
            val k = LongBitSet(numBits)
            val l = LuceneLongBitSet(numBits)
            if (numBits > 0L) {
                repeat(40) {
                    val idx = rng.nextLong(numBits)
                    when (rng.nextInt(4)) {
                        0 -> {
                            k.set(idx)
                            l.set(idx)
                        }
                        1 -> {
                            k.clear(idx)
                            l.clear(idx)
                        }
                        2 -> {
                            k.flip(idx)
                            l.flip(idx)
                        }
                        3 -> assertEquals(l.getAndSet(idx), k.getAndSet(idx))
                    }
                    assertEquals(l.cardinality(), k.cardinality())
                    assertEquals(l.hashCode(), k.hashCode())
                    assertEquals(l.scanIsEmpty(), k.scanIsEmpty())
                }
                val s = rng.nextLong(numBits)
                val e = rng.nextLong(s, numBits + 1L)
                k.set(s, e)
                l.set(s, e)
                k.flip(0L, minOf(numBits, s + 5L))
                l.flip(0L, minOf(numBits, s + 5L))
                k.clear(s, e)
                l.clear(s, e)
                for (q in 0 until numBits.toInt()) {
                    val qi = q.toLong()
                    assertEquals(l.get(qi), k.get(qi))
                    assertEquals(l.nextSetBit(qi), k.nextSetBit(qi))
                    assertEquals(l.prevSetBit(qi), k.prevSetBit(qi))
                }
            }
            assertContentEquals(l.bits, k.getBits())
            assertEquals(l.hashCode(), k.hashCode())
        }
    }

    @Test
    fun testMathUtilParityWithLucene() {
        val rng = Random(20402)
        val longValues = listOf(0L, -1L, 1L, 2L, 7L, 54L, -24L, Long.MIN_VALUE, Long.MAX_VALUE) +
            List(50) { rng.nextLong() }
        for (a in longValues) {
            for (base in listOf(2, 3, 5, 10, 16)) {
                assertEquals(LuceneMathUtil.log(a, base), MathUtil.log(a, base))
            }
            for (b in longValues) {
                assertEquals(LuceneMathUtil.gcd(a, b), MathUtil.gcd(a, b))
            }
        }
        val doubles = listOf(
            0.0, -0.0, 0.5, -0.5, 1.0, -1.0, 2.5, 10.0, 1e8,
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
        )
        for (d in doubles) {
            assertEquals(LuceneMathUtil.asinh(d).toRawBits(), MathUtil.asinh(d).toRawBits())
            assertEquals(LuceneMathUtil.acosh(d).toRawBits(), MathUtil.acosh(d).toRawBits())
            assertEquals(LuceneMathUtil.atanh(d).toRawBits(), MathUtil.atanh(d).toRawBits())
        }
        for (n in listOf(0, 1, 2, 3, 17, 1000)) {
            assertEquals(LuceneMathUtil.sumRelativeErrorBound(n), MathUtil.sumRelativeErrorBound(n))
            assertEquals(LuceneMathUtil.sumUpperBound(42.5, n), MathUtil.sumUpperBound(42.5, n))
        }
        repeat(100) {
            val a = rng.nextInt()
            val b = rng.nextInt()
            assertEquals(LuceneMathUtil.unsignedMin(a, b), MathUtil.unsignedMin(a, b))
        }
    }

    @Test
    fun testBitUtilParityWithLucene() {
        val rng = Random(20403)
        repeat(100) {
            val i1 = rng.nextInt()
            val i2 = rng.nextInt()
            val l1 = rng.nextLong()
            assertEquals(LuceneBitUtil.nextHighestPowerOfTwo(i1), BitUtil.nextHighestPowerOfTwo(i1))
            assertEquals(LuceneBitUtil.nextHighestPowerOfTwo(l1), BitUtil.nextHighestPowerOfTwo(l1))
            assertEquals(LuceneBitUtil.interleave(i1, i2), BitUtil.interleave(i1, i2))
            assertEquals(LuceneBitUtil.deinterleave(l1), BitUtil.deinterleave(l1))
            assertEquals(LuceneBitUtil.flipFlop(l1), BitUtil.flipFlop(l1))
            assertEquals(LuceneBitUtil.zigZagEncode(i1), BitUtil.zigZagEncode(i1))
            assertEquals(LuceneBitUtil.zigZagDecode(i1), BitUtil.zigZagDecode(i1))
            assertEquals(LuceneBitUtil.zigZagEncode(l1), BitUtil.zigZagEncode(l1))
            assertEquals(LuceneBitUtil.zigZagDecode(l1), BitUtil.zigZagDecode(l1))
            assertEquals(LuceneBitUtil.isZeroOrPowerOfTwo(i1), BitUtil.isZeroOrPowerOfTwo(i1))
        }
    }
}
