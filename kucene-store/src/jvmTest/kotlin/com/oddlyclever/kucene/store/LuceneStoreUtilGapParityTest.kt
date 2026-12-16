package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.automaton.Operations
import com.oddlyclever.kucene.store.index.BitSetIterator
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.SparseFixedBitSet
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame
import org.apache.lucene.search.DocIdSetIterator as LuceneDocIdSetIterator
import org.apache.lucene.util.BitSetIterator as LuceneBitSetIterator
import org.apache.lucene.util.Bits as LuceneBits
import org.apache.lucene.util.CollectionUtil as LuceneCollectionUtil
import org.apache.lucene.util.FixedBitSet as LuceneFixedBitSet
import org.apache.lucene.util.IOUtils as LuceneIOUtils
import org.apache.lucene.util.PriorityQueue as LucenePriorityQueue
import org.apache.lucene.util.SparseFixedBitSet as LuceneSparseFixedBitSet
import org.apache.lucene.util.Unwrappable as LuceneUnwrappable
import org.apache.lucene.util.automaton.Automata as LuceneAutomata
import org.apache.lucene.util.automaton.Operations as LuceneOperations

class LuceneStoreUtilGapParityTest {
    @Test
    fun bitSetSparseAndIteratorGapApisMatchLucene106() {
        val len = 10_000
        val kMatchNone = Bits.MatchNoBits(12)
        val lMatchNone = LuceneBits.MatchNoBits(12)
        assertEquals(lMatchNone.length(), kMatchNone.length)
        for (i in 0 until 12) {
            assertEquals(lMatchNone.get(i), kMatchNone.get(i))
        }

        val kSparse = SparseFixedBitSet(len)
        val lSparse = LuceneSparseFixedBitSet(len)
        val docsA = intArrayOf(3, 4, 5, 63, 64, 129, 4095, 4096, 4097, 8195)
        for (d in docsA) {
            kSparse.set(d)
            lSparse.set(d)
        }
        for (start in intArrayOf(0, 3, 63, 4095, 4097, 9999)) {
            val kNext = kSparse.nextClearBit(start)
            val lNext = lSparse.nextClearBit(start)
            assertEquals(
                if (lNext == LuceneDocIdSetIterator.NO_MORE_DOCS) DocIdSetIterator.NO_MORE_DOCS else lNext,
                kNext,
            )
            if (start < 4098) {
                assertEquals(
                    lSparse.nextClearBit(start, 4098).let { if (it == LuceneDocIdSetIterator.NO_MORE_DOCS) DocIdSetIterator.NO_MORE_DOCS else it },
                    kSparse.nextClearBit(start, 4098),
                )
            }
        }

        val kOther = FixedBitSet(len)
        val lOther = LuceneFixedBitSet(len)
        for (d in 0 until len step 7) {
            kOther.set(d)
            lOther.set(d)
        }
        kSparse.or(BitSetIterator(kOther))
        lSparse.or(LuceneBitSetIterator(lOther, lOther.cardinality().toLong()))
        assertEquals(lSparse.cardinality(), kSparse.cardinality())

        val kDest = FixedBitSet(256)
        val lDest = LuceneFixedBitSet(256)
        kDest.set(0, 256)
        lDest.set(0, 256)
        SparseFixedBitSet.andNotRange(kSparse, 4090, kDest, 17, 150)
        LuceneSparseFixedBitSet.andNotRange(lSparse, 4090, lDest, 17, 150)
        assertContentEquals(lDest.bits, kDest.getBits())

        val kIt = BitSetIterator(kOther)
        val lIt = LuceneBitSetIterator(lOther, lOther.cardinality().toLong())
        assertSame(kOther, BitSetIterator.getFixedBitSetOrNull(kIt))
        assertSame(lOther, LuceneBitSetIterator.getFixedBitSetOrNull(lIt))
        assertEquals(lIt.nextDoc(), kIt.nextDoc())
        assertEquals(lIt.docIDRunEnd(), kIt.docIDRunEnd())

        val kOut = FixedBitSet(100)
        val lOut = LuceneFixedBitSet(100)
        kIt.intoBitSet(50, kOut, 0)
        lIt.intoBitSet(50, lOut, 0)
        assertContentEquals(lOut.bits, kOut.getBits())
    }

    @Test
    fun automatonPriorityQueueCollectionAndUtilsMatchLucene106() {
        val kAuto = Operations.union(listOf(Automata.makeString("pre_x_suf"), Automata.makeString("pre_yy_suf")))
        val lAuto = LuceneOperations.union(listOf(LuceneAutomata.makeString("pre_x_suf"), LuceneAutomata.makeString("pre_yy_suf")))
        assertEquals(
            LuceneOperations.getCommonPrefixBytesRef(lAuto).utf8ToString(),
            Operations.getCommonPrefixBytesRef(kAuto).decodeToString(),
        )
        assertEquals(
            LuceneOperations.getCommonSuffixBytesRef(lAuto).utf8ToString(),
            Operations.getCommonSuffixBytesRef(kAuto).decodeToString(),
        )

        val kPq = PriorityQueue<Int>(4) { a, b -> a < b }
        val lPq = object : LucenePriorityQueue<Int>(4) {
            override fun lessThan(a: Int, b: Int): Boolean = a < b
        }
        for (v in listOf(30, 10, 20, 40)) {
            kPq.add(v)
            lPq.add(v)
        }
        assertEquals(lPq.remove(20), kPq.remove(20))
        assertEquals(lPq.remove(99), kPq.remove(99))
        while (lPq.size() > 0) {
            assertEquals(lPq.pop(), kPq.pop())
        }

        val kMap = CollectionUtil.newHashMap<String, Int>(4)
        val lMap = LuceneCollectionUtil.newHashMap<String, Int>(4)
        assertEquals(lMap.size, kMap.size)
        val kSet = CollectionUtil.newHashSet<String>(4)
        val lSet = LuceneCollectionUtil.newHashSet<String>(4)
        assertEquals(lSet.size, kSet.size)

        val token = "target"
        val kWrap = object : Unwrappable<String> {
            override fun unwrap(): String = token
        }
        val lWrap = LuceneUnwrappable<String> { token }
        assertSame(LuceneUnwrappable.unwrapAll(lWrap), Unwrappable.unwrapAll(kWrap))

        assertEquals(
            LuceneIOUtils.requireResourceNonNull("v", "n"),
            IOUtils.requireResourceNonNull("v", "n"),
        )
    }

    @Test
    fun fixedBitSetOrMaskMatchesLucene106() {
        val len = 256
        val kBits = FixedBitSet(len)
        val lBits = LuceneFixedBitSet(len)
        val cases = listOf(
            Triple(0, 0b1010_1101L, 8),
            Triple(59, 0x1FFF_0A55L, 29), // straddles 64-bit word boundary
            Triple(128, -1L, 64),
            Triple(248, 0xA5L, 8), // touches end of bitset
        )
        for ((start, mask, width) in cases) {
            kBits.orMask(start, mask, width)
            lBits.orMask(start, mask, width)
            assertContentEquals(lBits.bits, kBits.getBits(), "mismatch at start=$start width=$width")
        }
        assertEquals(lBits.cardinality(), kBits.cardinality())
    }
}
