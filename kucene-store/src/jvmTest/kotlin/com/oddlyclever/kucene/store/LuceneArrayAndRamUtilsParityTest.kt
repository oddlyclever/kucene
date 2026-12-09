package com.oddlyclever.kucene.store

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.apache.lucene.analysis.CaseFoldingFilter as LuceneCaseFoldingFilter
import org.apache.lucene.analysis.TokenStream as LuceneTokenStream
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute as LuceneCharTermAttribute
import org.apache.lucene.util.Accountable as LuceneAccountable
import org.apache.lucene.util.Accountables as LuceneAccountables
import org.apache.lucene.util.ArrayUtil as LuceneArrayUtil
import org.apache.lucene.util.RamUsageEstimator as LuceneRamUsageEstimator

class LuceneArrayAndRamUtilsParityTest {
    private fun luceneCaseFold(codePoint: Int): Int {
        var emitted = false
        val ts = object : LuceneTokenStream() {
            val termAttr = addAttribute(LuceneCharTermAttribute::class.java)
            override fun incrementToken(): Boolean {
                if (emitted) return false
                emitted = true
                clearAttributes()
                val chars = Character.toChars(codePoint)
                termAttr.copyBuffer(chars, 0, chars.size)
                return true
            }
        }
        val filter = LuceneCaseFoldingFilter(ts)
        filter.reset()
        assertTrue(filter.incrementToken())
        val outAttr = filter.getAttribute(LuceneCharTermAttribute::class.java)
        val cp = Character.codePointAt(outAttr.buffer(), 0, outAttr.length)
        filter.end()
        filter.close()
        return cp
    }

    @Test
    fun arrayUtilMatchesLucene106() {
        for (bytesPerElement in intArrayOf(1, 2, 4, 8)) {
            for (sz in (0..512 step 7) + listOf(1024, 10000)) {
                assertEquals(
                    LuceneArrayUtil.oversize(sz, bytesPerElement),
                    ArrayUtil.oversize(sz, bytesPerElement),
                    "oversize mismatch sz=$sz bpe=$bytesPerElement",
                )
            }
        }

        val chars = "prefix-2147483647--80000000-zz".toCharArray()
        assertEquals(LuceneArrayUtil.parseInt(chars, 7, 10), ArrayUtil.parseInt(chars, 7, 10))
        assertEquals(LuceneArrayUtil.parseInt(chars, 18, 9, 16), ArrayUtil.parseInt(chars, 18, 9, 16))
        assertEquals(LuceneArrayUtil.hashCode(chars, 2, 12), ArrayUtil.hashCode(chars, 2, 12))

        val base = arrayOf(31, 4, 15, 92, 65, 35, 89, 79, 32, 38, 46, 26, 43)
        val lIntro = base.copyOf()
        val kIntro = base.copyOf()
        LuceneArrayUtil.introSort(lIntro)
        ArrayUtil.introSort(kIntro)
        assertContentEquals(lIntro, kIntro)

        val lTim = base.copyOf()
        val kTim = base.copyOf()
        LuceneArrayUtil.timSort(lTim, Comparator.reverseOrder())
        ArrayUtil.timSort(kTim, reverseOrder())
        assertContentEquals(lTim, kTim)

        val lSel = base.copyOf()
        val kSel = base.copyOf()
        LuceneArrayUtil.select(lSel, 1, lSel.size - 1, 5, Comparator.naturalOrder())
        ArrayUtil.select(kSel, 1, kSel.size - 1, 5, naturalOrder())
        assertEquals(lSel[5], kSel[5])

        val a4 = byteArrayOf(0x00, 0x01, -1, 0x10)
        val b4 = byteArrayOf(0x00, 0x01, -2, 0x10)
        assertEquals(LuceneArrayUtil.compareUnsigned4(a4, 0, b4, 0).compareTo(0), ArrayUtil.compareUnsigned4(a4, 0, b4, 0).compareTo(0))
        val a8 = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, -1)
        val b8 = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x7f)
        assertEquals(LuceneArrayUtil.compareUnsigned8(a8, 0, b8, 0).compareTo(0), ArrayUtil.compareUnsigned8(a8, 0, b8, 0).compareTo(0))
        val lCmp12 = LuceneArrayUtil.getUnsignedComparator(12)
        val kCmp12 = ArrayUtil.getUnsignedComparator(12)
        val a12 = ByteArray(12) { i -> (i * 19 - 50).toByte() }
        val b12 = a12.copyOf().also { it[10] = (it[10].toInt() + 1).toByte() }
        assertEquals(lCmp12.compare(a12, 0, b12, 0).compareTo(0), kCmp12.compare(a12, 0, b12, 0).compareTo(0))
    }

    @Test
    fun ramUsageEstimatorAccountablesAndSimpleCaseFoldingMatchLucene106() {
        val sampleBytes = longArrayOf(
            0L, 1L, 512L, 1024L, 1536L, 1048576L, 1572864L, 1073741824L, 2684354560L, 1280L, 1177600L,
        )
        for (b in sampleBytes) {
            assertEquals(LuceneRamUsageEstimator.humanReadableUnits(b), RamUsageEstimator.humanReadableUnits(b), "units mismatch bytes=$b")
        }

        val lChildA = LuceneAccountables.namedAccountable("childA", 2048L)
        val lChildB = LuceneAccountables.namedAccountable("childB", 512L)
        val lRoot = LuceneAccountables.namedAccountable("root", listOf(lChildA, lChildB), 1048576L)

        val kChildA = Accountables.namedAccountable("childA", 2048L)
        val kChildB = Accountables.namedAccountable("childB", 512L)
        val kRoot = Accountables.namedAccountable("root", listOf(kChildA, kChildB), 1048576L)
        assertEquals(LuceneAccountables.toString(lRoot).replace("\r\n", "\n"), Accountables.toString(kRoot))

        val lMap = LuceneAccountables.namedAccountables("seg", mapOf("b" to lChildB, "a" to lChildA) as Map<*, LuceneAccountable>)
        val kMap = Accountables.namedAccountables("seg", mapOf("b" to kChildB, "a" to kChildA))
        assertEquals(lMap.map { it.toString() }, kMap.map { it.toString() })

        val testCodePoints = listOf(
            'A'.code, 'z'.code, 0x00B5, 0x0130, 0x017F, 0x0345, 0x03C2, 0x03D0, 0x03D1, 0x03D5,
            0x03D6, 0x03F0, 0x03F1, 0x03F5, 0x13A0, 0x13F8, 0x1C80, 0x1C88, 0x1C89, 0x1E9B,
            0x1FBE, 0x1FD3, 0x1FE3, 0xA7CB, 0xA7CC, 0xA7DA, 0xA7DC, 0xAB70, 0xABBF, 0xFB05,
            0x10400, 0x104B0, 0x10C80, 0x10D50, 0x10D65, 0x118A0, 0x16E40, 0x1E900,
        )
        for (cp in testCodePoints) {
            assertEquals(luceneCaseFold(cp), SimpleCaseFolding.fold(cp), "fold mismatch at U+${cp.toString(16)}")
        }
    }
}
