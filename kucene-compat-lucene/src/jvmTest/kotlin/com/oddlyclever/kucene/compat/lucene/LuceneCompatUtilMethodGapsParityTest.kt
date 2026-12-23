package com.oddlyclever.kucene.compat.lucene

import org.apache.lucene.util.BytesRefBuilder as LuceneBytesRefBuilder
import org.apache.lucene.util.packed.PackedInts as LucenePackedInts
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LuceneCompatUtilMethodGapsParityTest {

    @Test
    fun bytesRefBuilderCopyCharsSlicesMatchLucene106() {
        val chars = "hello café world".toCharArray()
        val kBuf = BytesRefBuilder()
        val lBuf = LuceneBytesRefBuilder()

        kBuf.copyChars(chars, 6, 4)
        lBuf.copyChars(chars, 6, 4)
        assertContentEquals(lBuf.toBytesRef().bytes.copyOf(lBuf.length()), kBuf.toBytesRef().toByteArray())

        val cs: CharSequence = "alpha beta gamma"
        kBuf.copyChars(cs, 6, 4)
        lBuf.copyChars(cs, 6, 4)
        assertContentEquals(lBuf.toBytesRef().bytes.copyOf(lBuf.length()), kBuf.toBytesRef().toByteArray())

        assertFailsWith<IllegalArgumentException> { kBuf.copyChars(chars, -1, 2) }
        assertFailsWith<IllegalArgumentException> { kBuf.copyChars(cs, 10, 20) }
    }

    @Test
    fun packedIntsIntOverloadsMatchLucene106() {
        for (v in intArrayOf(0, 1, 2, 3, 7, 8, 255, 256, Int.MAX_VALUE)) {
            assertEquals(LucenePackedInts.bitsRequired(v.toLong()), PackedInts.bitsRequired(v), "bitsRequired($v)")
        }
        assertFailsWith<IllegalArgumentException> { PackedInts.bitsRequired(-1) }

        for (v in intArrayOf(0, 1, 2, 15, 16, Int.MAX_VALUE, -1, Int.MIN_VALUE)) {
            assertEquals(
                LucenePackedInts.unsignedBitsRequired(v.toLong() and 0xFFFF_FFFFL),
                PackedInts.unsignedBitsRequired(v),
                "unsignedBitsRequired($v)",
            )
        }
        assertEquals(32, PackedInts.unsignedBitsRequired(-1))
        assertEquals(32, PackedInts.unsignedBitsRequired(Int.MIN_VALUE))
    }
}
