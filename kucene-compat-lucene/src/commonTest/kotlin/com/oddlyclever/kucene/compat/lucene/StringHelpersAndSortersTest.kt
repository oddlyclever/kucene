package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.IntsRef
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StringHelpersAndSortersTest {

    @Test
    fun testStringHelperPrefixesHashesAndIds() {
        val a = BytesRef.fromUtf8("apple")
        val b = BytesRef.fromUtf8("application")
        assertEquals(4, StringHelper.bytesDifference(a, b))
        assertEquals(5, StringHelper.sortKeyLength(a, b))
        assertFailsWith<IllegalArgumentException> { StringHelper.bytesDifference(a, a) }

        assertTrue(StringHelper.startsWith(b.toByteArray(), BytesRef.fromUtf8("app")))
        assertFalse(StringHelper.startsWith(b.toByteArray(), BytesRef.fromUtf8("apt")))
        assertTrue(StringHelper.startsWith(b, BytesRef.fromUtf8("app")))
        assertTrue(StringHelper.endsWith(b, BytesRef.fromUtf8("tion")))
        assertFalse(StringHelper.endsWith(b, BytesRef.fromUtf8("apple")))

        val id1 = StringHelper.randomId()
        val id2 = StringHelper.randomId()
        assertEquals(StringHelper.ID_LENGTH, id1.size)
        assertFalse(id1.contentEquals(id2))
        assertEquals("(null)", StringHelper.idToString(null))
        assertEquals(32, StringHelper.idToString(id1).length)
        assertEquals("0001ff (INVALID FORMAT)", StringHelper.idToString(byteArrayOf(0, 1, -1)))

        val ints = IntsRef(intArrayOf(9, 65, 255, 100), offset = 1, length = 2)
        assertContentEquals(byteArrayOf(65, -1), StringHelper.intsRefToBytesRef(ints).toByteArray())
        assertFailsWith<IllegalArgumentException> {
            StringHelper.intsRefToBytesRef(IntsRef(intArrayOf(256), 0, 1))
        }
    }

    @Test
    fun testBytesRefComparatorAndStringSorters() {
        val natural = BytesRefComparator.NATURAL
        assertTrue(natural.compare(BytesRef.fromUtf8("alpha"), BytesRef.fromUtf8("beta")) < 0)
        assertEquals(0, natural.compare(BytesRef.fromUtf8("alpha"), BytesRef.fromUtf8("alpha")))
        assertTrue(natural.compare(BytesRef(byteArrayOf(0x7f)), BytesRef(byteArrayOf(0x80.toByte()))) < 0)

        val skipPrefixCmp = object : BytesRefComparator(4) {
            override fun byteAt(ref: BytesRef, i: Int): Int {
                val idx = 2 + i
                return if (idx < ref.length) ref.bytes[ref.offset + idx].toInt() and 0xFF else -1
            }
        }

        // Non-stable radix sort and comparator fallback
        val keys = Array(60) { idx ->
            val tag = (idx % 7).toString()
            BytesRef.fromUtf8("xx_${tag}_item_$idx")
        }
        val orderRadix = IntArray(keys.size) { it }
        object : StringSorter(skipPrefixCmp) {
            override fun get(builder: BytesRefBuilder, i: Int): BytesRef = keys[orderRadix[i]]
            override fun swap(i: Int, j: Int) {
                val t = orderRadix[i]
                orderRadix[i] = orderRadix[j]
                orderRadix[j] = t
            }
        }.sort(0, orderRadix.size)

        for (i in 1 until orderRadix.size) {
            assertTrue(skipPrefixCmp.compare(keys[orderRadix[i - 1]], keys[orderRadix[i]]) <= 0)
        }

        // StableStringSorter on both radix and generic comparator paths
        data class Item(val key: BytesRef, val seq: Int)
        val duplicates = Array(40) { seq ->
            Item(BytesRef.fromUtf8("key_${seq % 5}"), seq)
        }

        val stableRadix = duplicates.copyOf()
        val tmpRadix = arrayOfNulls<Item>(stableRadix.size)
        object : StableStringSorter(BytesRefComparator.NATURAL) {
            override fun get(builder: BytesRefBuilder, i: Int): BytesRef = stableRadix[i].key
            override fun swap(i: Int, j: Int) {
                val t = stableRadix[i]
                stableRadix[i] = stableRadix[j]
                stableRadix[j] = t
            }
            override fun save(i: Int, j: Int) {
                tmpRadix[j] = stableRadix[i]
            }
            override fun restore(i: Int, j: Int) {
                for (k in i until j) stableRadix[k] = tmpRadix[k]!!
            }
        }.sort(0, stableRadix.size)

        for (i in 1 until stableRadix.size) {
            val c = stableRadix[i - 1].key.compareTo(stableRadix[i].key)
            assertTrue(c <= 0)
            if (c == 0) {
                assertTrue(stableRadix[i - 1].seq < stableRadix[i].seq)
            }
        }

        val stableFallback = duplicates.copyOf()
        val tmpFallback = arrayOfNulls<Item>(stableFallback.size)
        val reverseCmp = Comparator<BytesRef> { a, b -> b.compareTo(a) }
        object : StableStringSorter(reverseCmp) {
            override fun get(builder: BytesRefBuilder, i: Int): BytesRef = stableFallback[i].key
            override fun swap(i: Int, j: Int) {
                val t = stableFallback[i]
                stableFallback[i] = stableFallback[j]
                stableFallback[j] = t
            }
            override fun save(i: Int, j: Int) {
                tmpFallback[j] = stableFallback[i]
            }
            override fun restore(i: Int, j: Int) {
                for (k in i until j) stableFallback[k] = tmpFallback[k]!!
            }
        }.sort(0, stableFallback.size)

        for (i in 1 until stableFallback.size) {
            val c = reverseCmp.compare(stableFallback[i - 1].key, stableFallback[i].key)
            assertTrue(c <= 0)
            if (c == 0) {
                assertTrue(stableFallback[i - 1].seq < stableFallback[i].seq)
            }
        }

        // BytesRefArray.sort with custom BytesRefComparator
        val array = BytesRefArray()
        array.append(BytesRef.fromUtf8("aa_z"))
        array.append(BytesRef.fromUtf8("zz_a"))
        array.append(BytesRef.fromUtf8("mm_m"))
        val it = array.iterator(skipPrefixCmp)
        assertEquals("zz_a", it.next()!!.utf8ToString())
        assertEquals("mm_m", it.next()!!.utf8ToString())
        assertEquals("aa_z", it.next()!!.utf8ToString())
    }
}
