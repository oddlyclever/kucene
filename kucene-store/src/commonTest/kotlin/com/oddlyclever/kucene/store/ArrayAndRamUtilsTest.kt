package com.oddlyclever.kucene.store

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ArrayAndRamUtilsTest {
    @Test
    fun arrayUtilOversizeGrowParseSortSelectAndUnsignedCompareWork() {
        assertEquals(0, ArrayUtil.oversize(0, 1))
        assertEquals(8, ArrayUtil.oversize(1, 1))
        assertEquals(4, ArrayUtil.oversize(1, 4))
        assertFailsWith<IllegalArgumentException> { ArrayUtil.oversize(-1, 1) }

        val ia = intArrayOf(1, 2, 3)
        val grown = ArrayUtil.grow(ia, 4)
        assertTrue(grown.size >= 4)
        assertEquals(1, grown[0])
        assertEquals(3, grown[2])
        assertSame(grown, ArrayUtil.grow(grown, 4))

        val exact = ArrayUtil.growExact(ia, 5)
        assertEquals(5, exact.size)
        assertContentEquals(intArrayOf(1, 2, 3, 0, 0), exact)

        val bounded = ArrayUtil.growInRange(ia, 4, 4)
        assertEquals(4, bounded.size)
        assertFailsWith<IllegalArgumentException> { ArrayUtil.growInRange(ia, 5, 4) }

        val strArr = Array<String?>(2) { if (it == 0) "a" else "b" }
        val grownStr = ArrayUtil.grow(strArr, 3)
        assertTrue(grownStr.size >= 3)
        assertEquals("a", grownStr[0])
        assertEquals("b", grownStr[1])

        // parseInt
        assertEquals(42, ArrayUtil.parseInt("xx42yy".toCharArray(), 2, 2))
        assertEquals(-123, ArrayUtil.parseInt("-123".toCharArray(), 0, 4))
        assertEquals(255, ArrayUtil.parseInt("ff".toCharArray(), 0, 2, 16))
        assertFailsWith<NumberFormatException> { ArrayUtil.parseInt("-".toCharArray(), 0, 1) }
        assertFailsWith<NumberFormatException> { ArrayUtil.parseInt("99999999999".toCharArray(), 0, 11) }

        // hashCode (reverse char order)
        assertEquals('b'.code * 31 + 'a'.code, ArrayUtil.hashCode("xaby".toCharArray(), 1, 3))

        // introSort, timSort, select
        val s1 = arrayOf(5, 1, 4, 2, 8, 0, 3)
        ArrayUtil.introSort(s1)
        assertContentEquals(arrayOf(0, 1, 2, 3, 4, 5, 8), s1)

        val s2 = arrayOf(5, 1, 4, 2, 8, 0, 3)
        ArrayUtil.timSort(s2, reverseOrder())
        assertContentEquals(arrayOf(8, 5, 4, 3, 2, 1, 0), s2)

        val s3 = arrayOf(9, 2, 7, 1, 5, 8, 3)
        ArrayUtil.select(s3, 0, s3.size, 3, naturalOrder())
        assertEquals(5, s3[3])
        for (i in 0 until 3) assertTrue(s3[i] <= s3[3])
        for (i in 4 until s3.size) assertTrue(s3[i] >= s3[3])

        // Unsigned comparators
        val a = byteArrayOf(0x01, 0x00, 0x00, 0x01)
        val b = byteArrayOf(-1, 0x00, 0x00, 0x00) // 0xFF000000 > 0x01000001 unsigned
        assertTrue(ArrayUtil.compareUnsigned4(a, 0, b, 0) < 0)
        val cmp4 = ArrayUtil.getUnsignedComparator(4)
        assertTrue(cmp4.compare(b, 0, a, 0) > 0)
        val a8 = byteArrayOf(0, 0, 0, 0, 0, 0, 0, 1)
        val b8 = byteArrayOf(-1, 0, 0, 0, 0, 0, 0, 0)
        assertTrue(ArrayUtil.compareUnsigned8(a8, 0, b8, 0) < 0)
        val cmp6 = ArrayUtil.getUnsignedComparator(6)
        assertTrue(cmp6.compare(byteArrayOf(0, 0, 0, 0, 0, -1), 0, byteArrayOf(0, 0, 0, 0, 0, 1), 0) > 0)
    }

    @Test
    fun ramUsageEstimatorAndAccountablesFormatCorrectly() {
        assertEquals(0L, Accountable.NULL_ACCOUNTABLE.ramBytesUsed())
        assertEquals(0, Accountable.NULL_ACCOUNTABLE.getChildResources().size)
        assertEquals(16L, RamUsageEstimator.alignObjectSize(9L))
        assertEquals(0L, RamUsageEstimator.sizeOf(null as String?))
        assertEquals("512 bytes", RamUsageEstimator.humanReadableUnits(512L))
        assertEquals("1.5 KB", RamUsageEstimator.humanReadableUnits(1536L))
        assertEquals("2 MB", RamUsageEstimator.humanReadableUnits(2L * RamUsageEstimator.ONE_MB))
        assertEquals("1.5 GB", RamUsageEstimator.humanReadableUnits((RamUsageEstimator.ONE_GB * 3L) / 2L))

        val leafA = Accountables.namedAccountable("leafA", 2048L)
        val leafB = Accountables.namedAccountable("leafB", 512L)
        val root = Accountables.namedAccountable("root", listOf(leafA, leafB), 4096L)
        val tree = Accountables.toString(root)
        assertTrue(tree.contains("root: 4 KB"))
        assertTrue(tree.contains("|-- leafA: 2 KB"))
        assertTrue(tree.contains("|-- leafB: 512 bytes"))

        val wrapped = Accountables.namedAccountables("seg", mapOf("s1" to leafA, "s0" to leafB))
        assertEquals(listOf("seg 's0' [leafB]", "seg 's1' [leafA]"), wrapped.map { it.toString() })
    }

    @Test
    fun simpleCaseFoldingHandlesSpecialAndSupplementaryCodePoints() {
        assertEquals('a'.code, SimpleCaseFolding.fold('A'.code))
        assertEquals(0x03BC, SimpleCaseFolding.fold(0x00B5)) // µ -> μ
        assertEquals(0x0130, SimpleCaseFolding.fold(0x0130)) // İ -> İ
        assertEquals(0x0073, SimpleCaseFolding.fold(0x017F)) // ſ -> s
        assertEquals(0x03C3, SimpleCaseFolding.fold(0x03C2)) // ς -> σ
        assertEquals(0x13F0, SimpleCaseFolding.fold(0x13F8)) // Cherokee ᏸ -> Ᏸ
        assertEquals(0x13A0, SimpleCaseFolding.fold(0xAB70)) // Cherokee ꭰ -> Ꭰ
        assertEquals(0x0432, SimpleCaseFolding.fold(0x1C80)) // Cyrillic ᲀ -> в
        assertEquals(0x1C8A, SimpleCaseFolding.fold(0x1C89))
        assertEquals(0x10D70, SimpleCaseFolding.fold(0x10D50)) // Garay
        assertEquals(0x10428, SimpleCaseFolding.fold(0x10400)) // Deseret fallback
    }
}
