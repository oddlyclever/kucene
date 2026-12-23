package com.oddlyclever.kucene.store.index

import org.apache.lucene.search.DocIdSetIterator as LuceneDISI
import org.apache.lucene.util.Bits as LuceneBits
import org.apache.lucene.util.FixedBitSet as LuceneFixedBitSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LuceneBitsAndFixedBitSetMethodGapsParityTest {

    @Test
    fun bitsApplyMaskMatchesLucene106() {
        val allowed = setOf(2, 4, 7, 10)
        val kBits = object : Bits {
            override val length: Int = 12
            override fun get(index: Int): Boolean = index in allowed
        }
        val lBits = object : LuceneBits {
            override fun get(index: Int): Boolean = index in allowed
            override fun length(): Int = 12
        }

        val kSet = FixedBitSet(10).apply { set(0); set(2); set(5); set(8) }
        val lSet = LuceneFixedBitSet(10).apply { set(0); set(2); set(5); set(8) }
        kBits.applyMask(kSet, 2)
        lBits.applyMask(lSet, 2)

        assertEquals(lSet.cardinality(), kSet.cardinality())
        for (i in 0 until 10) {
            assertEquals(lSet.get(i), kSet.get(i), "applyMask mismatch at bit $i")
        }

        val kOob = FixedBitSet(10).apply { set(9) }
        val lOob = LuceneFixedBitSet(10).apply { set(9) }
        assertFailsWith<IllegalArgumentException> { kBits.applyMask(kOob, 5) }
        val kFixed = FixedBitSet(12).apply { for (i in allowed) set(i) }
        val lFixed = LuceneFixedBitSet(12).apply { for (i in allowed) set(i) }
        assertFailsWith<IllegalArgumentException> { kFixed.applyMask(kOob, 5) }
        assertFailsWith<IllegalArgumentException> { lFixed.applyMask(lOob, 5) }
    }

    @Test
    fun fixedBitSetFlipCardinalityXorAndRangeMatchLucene106() {
        val kA = FixedBitSet(130)
        val lA = LuceneFixedBitSet(130)
        for (idx in listOf(0, 1, 63, 64, 65, 127, 129)) {
            kA.flip(idx)
            lA.flip(idx)
        }
        assertEquals(lA.cardinality(), kA.cardinality())
        for (i in 0 until 130) {
            assertEquals(lA.get(i), kA.get(i), "flip mismatch at $i")
        }

        for ((s, e) in listOf(0 to 0, 0 to 1, 0 to 64, 1 to 65, 63 to 128, 64 to 130, 0 to 130)) {
            assertEquals(lA.cardinality(s, e), kA.cardinality(s, e), "cardinality($s, $e) mismatch")
        }

        val docs = intArrayOf(1, 5, 64, 100, 129)
        val kIter = object : DocIdSetIterator() {
            private var pos = -1
            override fun docID(): Int = if (pos < 0) -1 else if (pos >= docs.size) NO_MORE_DOCS else docs[pos]
            override fun nextDoc(): Int {
                pos++
                return docID()
            }
            override fun advance(target: Int): Int = slowAdvance(target)
            override fun cost(): Long = docs.size.toLong()
        }
        val lIter = object : LuceneDISI() {
            private var pos = -1
            override fun docID(): Int = if (pos < 0) -1 else if (pos >= docs.size) NO_MORE_DOCS else docs[pos]
            override fun nextDoc(): Int {
                pos++
                return docID()
            }
            override fun advance(target: Int): Int = slowAdvance(target)
            override fun cost(): Long = docs.size.toLong()
        }
        kA.xor(kIter)
        lA.xor(lIter)
        for (i in 0 until 130) {
            assertEquals(lA.get(i), kA.get(i), "xor(iter) mismatch at $i")
        }

        val kSrc = FixedBitSet(100).apply { set(3); set(7); set(66); set(70) }
        val lSrc = LuceneFixedBitSet(100).apply { set(3); set(7); set(66); set(70) }
        val kDst = FixedBitSet(100).apply { set(1); set(5); set(64); set(68) }
        val lDst = LuceneFixedBitSet(100).apply { set(1); set(5); set(64); set(68) }
        FixedBitSet.andRange(kSrc, 2, kDst, 0, 80)
        LuceneFixedBitSet.andRange(lSrc, 2, lDst, 0, 80)
        for (i in 0 until 100) {
            assertEquals(lDst.get(i), kDst.get(i), "andRange mismatch at $i")
        }
    }
}
