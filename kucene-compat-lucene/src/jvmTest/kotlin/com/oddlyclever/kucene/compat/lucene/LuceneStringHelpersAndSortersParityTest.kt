package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.IntsRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.BytesRefBuilder as LuceneBytesRefBuilder
import org.apache.lucene.util.BytesRefComparator as LuceneBytesRefComparator
import org.apache.lucene.util.IntsRef as LuceneIntsRef
import org.apache.lucene.util.StringHelper as LuceneStringHelper
import org.apache.lucene.util.StringSorter as LuceneStringSorter

class LuceneStringHelpersAndSortersParityTest {

    @Test
    fun testStringHelperParityWithLucene() {
        val rng = Random(20410)
        // Exercise every MurmurHash3 tail length 0..15 and multi-block lengths with non-zero offsets & seeds
        for (len in 0..48) {
            val offset = rng.nextInt(0, 5)
            val data = ByteArray(offset + len + 3) { rng.nextInt().toByte() }
            val seed = rng.nextInt()
            assertEquals(
                LuceneStringHelper.murmurhash3_x86_32(data, offset, len, seed),
                StringHelper.murmurhash3_x86_32(data, offset, len, seed),
            )
            assertContentEquals(
                LuceneStringHelper.murmurhash3_x64_128(data, offset, len, seed),
                StringHelper.murmurhash3_x64_128(data, offset, len, seed),
            )

            val kRef = BytesRef(data, offset, len)
            val lRef = LuceneBytesRef(data, offset, len)
            assertEquals(
                LuceneStringHelper.murmurhash3_x86_32(lRef, seed),
                StringHelper.murmurhash3_x86_32(kRef, seed),
            )
            assertContentEquals(
                LuceneStringHelper.murmurhash3_x64_128(lRef),
                StringHelper.murmurhash3_x64_128(kRef),
            )
        }

        val pairs = listOf(
            "a" to "b",
            "abc" to "abcd",
            "prefix_123" to "prefix_124",
            "" to "nonempty",
        )
        for ((p1, p2) in pairs) {
            val k1 = BytesRef.fromUtf8(p1)
            val k2 = BytesRef.fromUtf8(p2)
            val l1 = LuceneBytesRef(p1)
            val l2 = LuceneBytesRef(p2)
            assertEquals(LuceneStringHelper.bytesDifference(l1, l2), StringHelper.bytesDifference(k1, k2))
            assertEquals(LuceneStringHelper.sortKeyLength(l1, l2), StringHelper.sortKeyLength(k1, k2))
            assertEquals(LuceneStringHelper.startsWith(l2, l1), StringHelper.startsWith(k2, k1))
            assertEquals(LuceneStringHelper.endsWith(l2, l1), StringHelper.endsWith(k2, k1))
        }

        assertEquals(LuceneStringHelper.idToString(null), StringHelper.idToString(null))
        assertEquals(LuceneStringHelper.idToString(byteArrayOf(1, 2, -1)), StringHelper.idToString(byteArrayOf(1, 2, -1)))
        val id16 = ByteArray(16) { (it * 17).toByte() }
        assertEquals(LuceneStringHelper.idToString(id16), StringHelper.idToString(id16))

        val intsArr = intArrayOf(1, 0, 127, 255, 42)
        val kInts = IntsRef(intsArr, 1, 3)
        val lInts = LuceneIntsRef(intsArr, 1, 3)
        assertContentEquals(
            LuceneStringHelper.intsRefToBytesRef(lInts).bytes,
            StringHelper.intsRefToBytesRef(kInts).bytes,
        )
    }

    @Test
    fun testBytesRefComparatorAndStringSorterParityWithLucene() {
        val rng = Random(20411)
        val items = Array(150) {
            val len = rng.nextInt(0, 12)
            ByteArray(len) { rng.nextInt().toByte() }
        }

        val kPerm = IntArray(items.size) { it }
        val lPerm = IntArray(items.size) { it }

        object : StringSorter(BytesRefComparator.NATURAL) {
            override fun get(builder: BytesRefBuilder, i: Int): BytesRef = BytesRef(items[kPerm[i]])
            override fun swap(i: Int, j: Int) {
                val t = kPerm[i]
                kPerm[i] = kPerm[j]
                kPerm[j] = t
            }
        }.sort(0, kPerm.size)

        object : LuceneStringSorter(LuceneBytesRefComparator.NATURAL) {
            override fun get(builder: LuceneBytesRefBuilder, result: LuceneBytesRef, i: Int) {
                val b = items[lPerm[i]]
                result.bytes = b
                result.offset = 0
                result.length = b.size
            }

            override fun swap(i: Int, j: Int) {
                val t = lPerm[i]
                lPerm[i] = lPerm[j]
                lPerm[j] = t
            }
        }.sort(0, lPerm.size)

        for (i in items.indices) {
            assertContentEquals(items[lPerm[i]], items[kPerm[i]])
        }
    }
}
