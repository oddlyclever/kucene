package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.IntsRef
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

/** Lucene's `BytesRef`/`IntsRef` helpers (issue #3). */
class RefHelpersTest {
    @Test
    fun deepCopyAndEquality() {
        val b = BytesRef(byteArrayOf(9, 1, 2, 3), 1, 2)
        val copy = BytesRef.deepCopyOf(b)
        assertNotSame(b.bytes, copy.bytes)
        assertContentEquals(byteArrayOf(1, 2), copy.bytes)
        assertTrue(b.bytesEquals(copy) && copy.isValid())
        val i = IntsRef(intArrayOf(5, 6, 7), 1, 2)
        val icopy = IntsRef.deepCopyOf(i)
        assertContentEquals(intArrayOf(6, 7), icopy.ints)
        assertTrue(i.intsEquals(icopy) && icopy.isValid())
    }
}
