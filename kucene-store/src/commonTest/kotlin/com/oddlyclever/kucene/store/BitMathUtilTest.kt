package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.index.FixedBitSet
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BitMathUtilTest {

    @Test
    fun testLongBitSetBasicAndRangeOps() {
        val bits = LongBitSet(200L)
        assertEquals(200L, bits.length())
        assertTrue(bits.scanIsEmpty())
        assertEquals(0L, bits.cardinality())
        assertEquals(-1L, bits.nextSetBit(0L))
        assertEquals(-1L, bits.prevSetBit(199L))

        bits.set(5L)
        bits.set(64L)
        bits.set(199L)
        assertFalse(bits.scanIsEmpty())
        assertTrue(bits.get(5L))
        assertTrue(bits.get(64L))
        assertTrue(bits.get(199L))
        assertFalse(bits.get(63L))
        assertEquals(3L, bits.cardinality())

        assertEquals(5L, bits.nextSetBit(0L))
        assertEquals(64L, bits.nextSetBit(6L))
        assertEquals(64L, bits.nextSetBit(64L))
        assertEquals(199L, bits.nextSetBit(65L))
        assertEquals(199L, bits.prevSetBit(199L))
        assertEquals(64L, bits.prevSetBit(198L))
        assertEquals(5L, bits.prevSetBit(63L))
        assertEquals(-1L, bits.prevSetBit(4L))

        assertTrue(bits.getAndSet(64L))
        assertFalse(bits.getAndSet(65L))
        assertTrue(bits.getAndClear(65L))
        assertFalse(bits.getAndClear(65L))

        bits.flip(10L, 140L)
        assertTrue(bits.get(10L))
        assertFalse(bits.get(64L))
        assertTrue(bits.get(139L))
        assertFalse(bits.get(140L))

        bits.set(15L, 150L)
        bits.clear(20L, 130L)
        assertTrue(bits.get(15L))
        assertFalse(bits.get(20L))
        assertFalse(bits.get(129L))
        assertTrue(bits.get(130L))

        val clone = bits.clone()
        assertEquals(bits, clone)
        assertEquals(bits.hashCode(), clone.hashCode())
        clone.flip(15L)
        assertNotEquals(bits, clone)
    }

    @Test
    fun testLongBitSetSetAlgebraAndCapacity() {
        val a = LongBitSet(130L)
        val b = LongBitSet(130L)
        a.set(0L, 70L)
        b.set(60L, 125L)

        assertTrue(a.intersects(b))
        val union = a.clone()
        union.or(b)
        assertEquals(125L, union.cardinality())

        val inter = a.clone()
        inter.and(b)
        assertEquals(10L, inter.cardinality())

        val diff = a.clone()
        diff.andNot(b)
        assertEquals(60L, diff.cardinality())

        val sym = a.clone()
        sym.xor(b)
        assertEquals(115L, sym.cardinality())

        val expanded = LongBitSet.ensureCapacity(a, 500L)
        assertTrue(expanded.length() >= 501L)
        assertTrue(expanded.get(69L))
        assertFalse(expanded.get(70L))

        assertEquals(0, LongBitSet.bits2words(0L))
        assertEquals(1, LongBitSet.bits2words(1L))
        assertEquals(1, LongBitSet.bits2words(64L))
        assertEquals(2, LongBitSet.bits2words(65L))

        assertFailsWith<IllegalArgumentException> { LongBitSet(-1L) }
        assertFailsWith<IllegalArgumentException> { LongBitSet(longArrayOf(-1L), 5L) }
    }

    @Test
    fun testMathUtil() {
        assertEquals(0, MathUtil.log(0L, 2))
        assertEquals(0, MathUtil.log(1L, 2))
        assertEquals(10, MathUtil.log(1024L, 2))
        assertEquals(3, MathUtil.log(1000L, 10))
        assertFailsWith<IllegalArgumentException> { MathUtil.log(10L, 1) }

        assertEquals(3.0, MathUtil.log(2.0, 8.0), 1e-12)

        assertEquals(6L, MathUtil.gcd(54L, 24L))
        assertEquals(6L, MathUtil.gcd(-54L, 24L))
        assertEquals(Long.MIN_VALUE, MathUtil.gcd(Long.MIN_VALUE, 0L))
        assertEquals(Long.MIN_VALUE, MathUtil.gcd(0L, Long.MIN_VALUE))
        assertEquals(Long.MIN_VALUE, MathUtil.gcd(Long.MIN_VALUE, Long.MIN_VALUE))
        assertEquals(2L, MathUtil.gcd(Long.MIN_VALUE, 2L))

        assertEquals(0L, MathUtil.asinh(0.0).toRawBits())
        assertEquals((-0.0).toRawBits(), MathUtil.asinh(-0.0).toRawBits())
        assertEquals(Double.NEGATIVE_INFINITY, MathUtil.asinh(Double.NEGATIVE_INFINITY))
        assertEquals(Double.POSITIVE_INFINITY, MathUtil.asinh(Double.POSITIVE_INFINITY))
        assertTrue(MathUtil.asinh(Double.NaN).isNaN())

        assertEquals(0.0, MathUtil.acosh(1.0), 1e-12)
        assertTrue(MathUtil.acosh(0.5).isNaN())
        assertEquals(Double.POSITIVE_INFINITY, MathUtil.acosh(Double.POSITIVE_INFINITY))

        assertEquals(0L, MathUtil.atanh(0.0).toRawBits())
        assertEquals((-0.0).toRawBits(), MathUtil.atanh(-0.0).toRawBits())
        assertEquals(Double.POSITIVE_INFINITY, MathUtil.atanh(1.0))
        assertEquals(Double.NEGATIVE_INFINITY, MathUtil.atanh(-1.0))
        assertTrue(MathUtil.atanh(2.0).isNaN())

        assertEquals(0.0, MathUtil.sumRelativeErrorBound(1))
        assertEquals(10.0, MathUtil.sumUpperBound(10.0, 2))
        assertTrue(MathUtil.sumUpperBound(10.0, 10) > 10.0)

        assertEquals(5, MathUtil.unsignedMin(5, -1))
        assertEquals(-2, MathUtil.unsignedMin(-1, -2))

        val backing = FixedBitSet(128)
        backing.set(1)
        backing.set(65)
        backing.set(127)
        val wrapped = FixedBitSet(backing.getBits().copyOf(), 128)
        assertEquals(3, wrapped.cardinality())
        assertTrue(wrapped.get(65))
        assertFailsWith<IllegalArgumentException> { FixedBitSet(longArrayOf(1L shl 10), 4) }
    }

    @Test
    fun testBitUtil() {
        assertEquals(0, BitUtil.nextHighestPowerOfTwo(0))
        assertEquals(8, BitUtil.nextHighestPowerOfTwo(8))
        assertEquals(16, BitUtil.nextHighestPowerOfTwo(9))
        assertEquals(1L shl 40, BitUtil.nextHighestPowerOfTwo((1L shl 39) + 1L))

        val even = 0x12345678
        val odd = -0x543210FE
        val interleaved = BitUtil.interleave(even, odd)
        assertEquals(even.toLong() and 0xFFFFFFFFL, BitUtil.deinterleave(interleaved))
        assertEquals(odd.toLong() and 0xFFFFFFFFL, BitUtil.deinterleave(BitUtil.flipFlop(interleaved)))

        for (i in listOf(0, 1, -1, 42, -42, Int.MIN_VALUE, Int.MAX_VALUE)) {
            assertEquals(i, BitUtil.zigZagDecode(BitUtil.zigZagEncode(i)))
        }
        for (l in listOf(0L, 1L, -1L, 1234567890123L, -1234567890123L, Long.MIN_VALUE, Long.MAX_VALUE)) {
            assertEquals(l, BitUtil.zigZagDecode(BitUtil.zigZagEncode(l)))
        }

        assertTrue(BitUtil.isZeroOrPowerOfTwo(0))
        assertTrue(BitUtil.isZeroOrPowerOfTwo(1))
        assertTrue(BitUtil.isZeroOrPowerOfTwo(Int.MIN_VALUE))
        assertFalse(BitUtil.isZeroOrPowerOfTwo(3))

        val buf = ByteArray(16)
        BitUtil.writeShortLE(buf, 1, (-1234).toShort())
        assertEquals((-1234).toShort(), BitUtil.readShortLE(buf, 1))
        BitUtil.writeIntLE(buf, 2, 0x12345678)
        assertEquals(0x12345678, BitUtil.readIntLE(buf, 2))
        BitUtil.writeLongLE(buf, 3, -0x123456789ABCDEF0L)
        assertEquals(-0x123456789ABCDEF0L, BitUtil.readLongLE(buf, 3))
        BitUtil.writeFloatLE(buf, 0, -3.5f)
        assertEquals((-3.5f).toRawBits(), BitUtil.readFloatLE(buf, 0).toRawBits())
        BitUtil.writeDoubleLE(buf, 4, 123.456789)
        assertEquals(123.456789.toRawBits(), BitUtil.readDoubleLE(buf, 4).toRawBits())

        BitUtil.writeShortBE(buf, 1, 0x1234.toShort())
        assertContentEquals(byteArrayOf(0x12, 0x34), buf.copyOfRange(1, 3))
        assertEquals(0x1234.toShort(), BitUtil.readShortBE(buf, 1))
        BitUtil.writeIntBE(buf, 2, 0x1A2B3C4D)
        assertContentEquals(byteArrayOf(0x1A, 0x2B, 0x3C, 0x4D), buf.copyOfRange(2, 6))
        assertEquals(0x1A2B3C4D, BitUtil.readIntBE(buf, 2))
        BitUtil.writeLongBE(buf, 4, 0x0102030405060708L)
        assertContentEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), buf.copyOfRange(4, 12))
        assertEquals(0x0102030405060708L, BitUtil.readLongBE(buf, 4))
        BitUtil.writeFloatBE(buf, 0, 2.25f)
        assertEquals(2.25f.toRawBits(), BitUtil.readFloatBE(buf, 0).toRawBits())
        BitUtil.writeDoubleBE(buf, 6, -987.654321)
        assertEquals((-987.654321).toRawBits(), BitUtil.readDoubleBE(buf, 6).toRawBits())
    }
}
