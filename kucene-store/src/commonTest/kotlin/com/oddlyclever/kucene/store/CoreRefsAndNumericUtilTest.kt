package com.oddlyclever.kucene.store

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class CoreRefsAndNumericUtilTest {
    @Test
    fun numericUtilsSortableConversionsAndArithmetic() {
        val doubles = listOf(Double.NEGATIVE_INFINITY, -1e100, -1.5, -0.0, 0.0, 1.5, 1e100, Double.POSITIVE_INFINITY, Double.NaN)
        val encodedDoubles = doubles.map { NumericUtils.doubleToSortableLong(it) }
        for (i in 0 until encodedDoubles.size - 1) {
            assertTrue(encodedDoubles[i] < encodedDoubles[i + 1], "Expected ${doubles[i]} < ${doubles[i + 1]}")
        }
        for (d in doubles) {
            val rt = NumericUtils.sortableLongToDouble(NumericUtils.doubleToSortableLong(d))
            if (d.isNaN()) assertTrue(rt.isNaN()) else assertEquals(d.toRawBits(), rt.toRawBits())
        }

        val floats = listOf(Float.NEGATIVE_INFINITY, -100f, -0.0f, 0.0f, 0.5f, 100f, Float.POSITIVE_INFINITY, Float.NaN)
        val encodedFloats = floats.map { NumericUtils.floatToSortableInt(it) }
        for (i in 0 until encodedFloats.size - 1) {
            assertTrue(encodedFloats[i] < encodedFloats[i + 1], "Expected ${floats[i]} < ${floats[i + 1]}")
        }
        for (f in floats) {
            val rt = NumericUtils.sortableIntToFloat(NumericUtils.floatToSortableInt(f))
            if (f.isNaN()) assertTrue(rt.isNaN()) else assertEquals(f.toRawBits(), rt.toRawBits())
        }

        val intBuf = ByteArray(8)
        NumericUtils.intToSortableBytes(-42, intBuf, 2)
        assertEquals(-42, NumericUtils.sortableBytesToInt(intBuf, 2))
        val intPos = ByteArray(4)
        val intNeg = ByteArray(4)
        NumericUtils.intToSortableBytes(10, intPos, 0)
        NumericUtils.intToSortableBytes(-10, intNeg, 0)
        assertTrue((intNeg[0].toInt() and 0xFF) < (intPos[0].toInt() and 0xFF))

        val longBuf = ByteArray(10)
        NumericUtils.longToSortableBytes(Long.MIN_VALUE + 7, longBuf, 1)
        assertEquals(Long.MIN_VALUE + 7, NumericUtils.sortableBytesToLong(longBuf, 1))

        val a = byteArrayOf(0x00, 0x01, 0x05, 0x00) // dim0=[0,1], dim1=[5,0]
        val b = byteArrayOf(0x00, 0x02, 0x01, 0xFF.toByte())
        val sum = ByteArray(2)
        NumericUtils.add(2, 1, a, b, sum)
        assertContentEquals(byteArrayOf(0x06, 0xFF.toByte()), sum)
        val diff = ByteArray(2)
        NumericUtils.subtract(2, 1, a, b, diff)
        assertContentEquals(byteArrayOf(0x03, 0x01), diff)
        assertFailsWith<IllegalArgumentException> { NumericUtils.subtract(2, 0, a, b, diff) }
        assertFailsWith<IllegalArgumentException> {
            NumericUtils.add(2, 0, byteArrayOf(0xFF.toByte(), 0xFF.toByte()), byteArrayOf(0x00, 0x01), sum)
        }

        val negBig = byteArrayOf((-1).toByte(), (-5).toByte()) // -5
        val encodedBig = ByteArray(8)
        NumericUtils.bigIntBytesToSortableBytes(negBig, 8, encodedBig, 0)
        val decodedBig = NumericUtils.sortableBytesToBigIntBytes(encodedBig, 0, 8)
        assertEquals((-1).toByte(), decodedBig[0])
        assertEquals((-5).toByte(), decodedBig[7])
    }

    @Test
    fun versionAndTokenizerBehavior() {
        val tok = StrictStringTokenizer("10..6", '.')
        assertTrue(tok.hasMoreTokens())
        assertEquals("10", tok.nextToken())
        assertEquals("", tok.nextToken())
        assertEquals("6", tok.nextToken())
        assertFalse(tok.hasMoreTokens())
        assertFailsWith<IllegalStateException> { tok.nextToken() }

        assertEquals(Version.LUCENE_10_6_0, Version.LATEST)
        assertEquals(Version.LATEST, Version.LUCENE_CURRENT)
        assertEquals(Version.LUCENE_10_6_0, Version.parse("10.6.0"))
        assertEquals(Version.LUCENE_10_6_0, Version.parse("10.6"))
        assertEquals(Version.LUCENE_10_6_0, Version.parseLeniently("lucene_10_6_0"))
        assertEquals(Version.LUCENE_10_6_0, Version.parseLeniently("LUCENE_10_6"))
        assertEquals(Version.LUCENE_9_9_0, Version.parseLeniently("LUCENE_99"))
        assertEquals(Version.LATEST, Version.parseLeniently("latest"))
        assertTrue(Version.LUCENE_10_6_0.onOrAfter(Version.LUCENE_9_12_0))
        assertFalse(Version.LUCENE_9_12_0.onOrAfter(Version.LUCENE_10_0_0))

        val pre = Version.parse("10.0.0.1") // privacy-check: allow
        assertEquals("10.0.0.1", pre.toString()) // privacy-check: allow
        assertFailsWith<VersionParseException> { Version.parse("10") }
        assertFailsWith<VersionParseException> { Version.parse("10.0.0.0") } // privacy-check: allow
        assertFailsWith<VersionParseException> { Version.parse("10.1.0.1") } // privacy-check: allow
    }

    @Test
    fun longsRefAndCharsRefBehavior() {
        val lr1 = LongsRef(longArrayOf(0L, 10L, 255L, 99L), 1, 2)
        val lr2 = LongsRef.deepCopyOf(lr1)
        assertEquals(lr1, lr2)
        assertEquals(lr1.hashCode(), lr2.hashCode())
        assertEquals("[a ff]", lr1.toString())
        assertTrue(lr1.compareTo(LongsRef(longArrayOf(10L, 254L), 0, 2)) > 0)
        assertEquals(lr1, lr1.clone())

        val cr = CharsRef("hello world").let { CharsRef(it.chars, 6, 5) }
        assertEquals("world", cr.toString())
        assertEquals('w', cr[0])
        assertEquals('d', cr[4])
        assertEquals("orl", cr.subSequence(1, 4).toString())
        assertFailsWith<IndexOutOfBoundsException> { cr[5] }
        val crCopy = CharsRef.deepCopyOf(cr)
        assertEquals(cr, crCopy)
        assertEquals(cr.hashCode(), crCopy.hashCode())
        assertNotEquals(CharsRef("abc"), CharsRef("abd"))

        val utf8Cmp = CharsRef.getUTF16SortedAsUTF8Comparator()
        val supplementary = CharsRef("\uD83D\uDE00") // U+1F600 -> sorted > BMP 0xE000..0xFFFF in UTF-8
        val bmpHigh = CharsRef("\uFF01")
        assertTrue(supplementary.compareTo(bmpHigh) < 0)
        assertTrue(utf8Cmp.compare(supplementary, bmpHigh) > 0)
    }
}
