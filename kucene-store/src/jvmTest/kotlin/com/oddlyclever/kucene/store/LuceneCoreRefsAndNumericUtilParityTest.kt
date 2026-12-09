package com.oddlyclever.kucene.store

import java.math.BigInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.apache.lucene.util.CharsRef as LuceneCharsRef
import org.apache.lucene.util.LongsRef as LuceneLongsRef
import org.apache.lucene.util.NumericUtils as LuceneNumericUtils
import org.apache.lucene.util.Version as LuceneVersion

class LuceneCoreRefsAndNumericUtilParityTest {
    @Test
    fun numericUtilsMatchesLucene106() {
        val doubles = doubleArrayOf(Double.NEGATIVE_INFINITY, -1234.5, -0.0, 0.0, 0.125, 42.75, Double.POSITIVE_INFINITY, Double.NaN)
        for (d in doubles) {
            val lEnc = LuceneNumericUtils.doubleToSortableLong(d)
            val kEnc = NumericUtils.doubleToSortableLong(d)
            assertEquals(lEnc, kEnc)
            assertEquals(
                LuceneNumericUtils.sortableLongToDouble(lEnc).toRawBits(),
                NumericUtils.sortableLongToDouble(kEnc).toRawBits(),
            )
        }

        val floats = floatArrayOf(Float.NEGATIVE_INFINITY, -99.25f, -0.0f, 0.0f, 1.5f, Float.POSITIVE_INFINITY, Float.NaN)
        for (f in floats) {
            val lEnc = LuceneNumericUtils.floatToSortableInt(f)
            val kEnc = NumericUtils.floatToSortableInt(f)
            assertEquals(lEnc, kEnc)
            assertEquals(
                LuceneNumericUtils.sortableIntToFloat(lEnc).toRawBits(),
                NumericUtils.sortableIntToFloat(kEnc).toRawBits(),
            )
        }

        val random = Random(209)
        for (v in listOf(Int.MIN_VALUE, -1, 0, 1, Int.MAX_VALUE) + List(20) { random.nextInt() }) {
            val lBytes = ByteArray(4)
            val kBytes = ByteArray(4)
            LuceneNumericUtils.intToSortableBytes(v, lBytes, 0)
            NumericUtils.intToSortableBytes(v, kBytes, 0)
            assertContentEquals(lBytes, kBytes)
            assertEquals(LuceneNumericUtils.sortableBytesToInt(lBytes, 0), NumericUtils.sortableBytesToInt(kBytes, 0))
        }

        for (v in listOf(Long.MIN_VALUE, -1L, 0L, 1L, Long.MAX_VALUE) + List(20) { random.nextLong() }) {
            val lBytes = ByteArray(8)
            val kBytes = ByteArray(8)
            LuceneNumericUtils.longToSortableBytes(v, lBytes, 0)
            NumericUtils.longToSortableBytes(v, kBytes, 0)
            assertContentEquals(lBytes, kBytes)
            assertEquals(LuceneNumericUtils.sortableBytesToLong(lBytes, 0), NumericUtils.sortableBytesToLong(kBytes, 0))
        }

        val bigValues = listOf(BigInteger.ZERO, BigInteger.valueOf(-1234567890123L), BigInteger.ONE.shiftLeft(96).subtract(BigInteger.TEN))
        for (bi in bigValues) {
            val lBytes = ByteArray(16)
            val kBytes = ByteArray(16)
            LuceneNumericUtils.bigIntToSortableBytes(bi, 16, lBytes, 0)
            NumericUtils.bigIntBytesToSortableBytes(bi.toByteArray(), 16, kBytes, 0)
            assertContentEquals(lBytes, kBytes)
            assertEquals(
                LuceneNumericUtils.sortableBytesToBigInt(lBytes, 0, 16),
                BigInteger(NumericUtils.sortableBytesToBigIntBytes(kBytes, 0, 16)),
            )
        }

        val a = ByteArray(16) { random.nextInt(0, 100).toByte() }
        val b = ByteArray(16) { random.nextInt(0, 100).toByte() }
        val aAdd = ByteArray(8)
        val bAdd = ByteArray(8)
        LuceneNumericUtils.add(8, 1, a, b, aAdd)
        NumericUtils.add(8, 1, a, b, bAdd)
        assertContentEquals(aAdd, bAdd)
    }

    @Test
    fun versionLongsRefAndCharsRefMatchLucene106() {
        for (s in listOf("9.12.4", "10.0.0", "10.5.2", "10.6.0", "10.0.0.1")) { // privacy-check: allow
            val lv = LuceneVersion.parse(s)
            val kv = Version.parse(s)
            assertEquals(lv.toString(), kv.toString())
            assertEquals(lv.hashCode(), kv.hashCode())
            assertEquals(lv.onOrAfter(LuceneVersion.LUCENE_10_0_0), kv.onOrAfter(Version.LUCENE_10_0_0))
        }
        for (s in listOf("LUCENE_10_6_0", "LUCENE_10_6", "LUCENE_99", "LUCENE_9_12_4")) {
            assertEquals(LuceneVersion.parseLeniently(s).toString(), Version.parseLeniently(s).toString())
        }

        val la = longArrayOf(0L, 1L, 0xDEAD_BEEF_CAFE_BABEuL.toLong(), -1L)
        val lb = longArrayOf(0L, 1L, 0xDEAD_BEEF_CAFE_BAC0uL.toLong(), -1L)
        val llr = LuceneLongsRef(la, 1, 3)
        val klr = LongsRef(la, 1, 3)
        assertEquals(llr.hashCode(), klr.hashCode())
        assertEquals(llr.toString(), klr.toString())
        assertEquals(llr.compareTo(LuceneLongsRef(lb, 1, 3)).coerceIn(-1, 1), klr.compareTo(LongsRef(lb, 1, 3)).coerceIn(-1, 1))

        val strings = listOf("", "abc", "ab\uD83D\uDE00", "ab\uFF01", "\uD800", "\uFFFF")
        val lCmp = LuceneCharsRef.getUTF16SortedAsUTF8Comparator()
        val kCmp = CharsRef.getUTF16SortedAsUTF8Comparator()
        for (x in strings) {
            val lcr = LuceneCharsRef(x)
            val kcr = CharsRef(x)
            assertEquals(lcr.hashCode(), kcr.hashCode())
            assertEquals(lcr.toString(), kcr.toString())
            for (y in strings) {
                assertEquals(
                    lcr.compareTo(LuceneCharsRef(y)).compareTo(0),
                    kcr.compareTo(CharsRef(y)).compareTo(0),
                )
                assertEquals(
                    lCmp.compare(lcr, LuceneCharsRef(y)).compareTo(0),
                    kCmp.compare(kcr, CharsRef(y)).compareTo(0),
                )
            }
        }
    }
}
