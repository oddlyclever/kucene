package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.index.BaseTermsEnum
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesSkipper
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Impact
import com.oddlyclever.kucene.store.index.Impacts
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.ImpactsSource
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.TermState
import com.oddlyclever.kucene.store.index.TermStates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FunctionalAndSkipperTest {
    @Test
    fun functionalInterfacesAndUnwrappable() {
        val delegate = "inner"
        val wrapper = object : Unwrappable<String> {
            override fun unwrap(): String = delegate
        }
        assertEquals("inner", wrapper.unwrap())

        var flag = true
        val boolSup = IOBooleanSupplier { flag }
        assertTrue(boolSup.get())
        flag = false
        assertFalse(boolSup.get())

        val seen = ArrayList<String>()
        val consumer = IOConsumer<String> { seen.add(it) }
        consumer.accept("alpha")
        consumer.accept("beta")
        assertEquals(listOf("alpha", "beta"), seen)

        val fn = IOFunction<String, Int> { it.length }
        assertEquals(5, fn.apply("hello"))

        var ran = false
        val runnable = IORunnable { ran = true }
        runnable.run()
        assertTrue(ran)

        val supplier = IOSupplier { 42 }
        assertEquals(42, supplier.get())

        val f2f = FloatToFloatFunction { it * 2.5f }
        assertEquals(5.0f, f2f.apply(2.0f))
    }

    @Test
    fun impactsSourceAndImpactsEnumGetImpacts() {
        val impactsEnum = object : ImpactsEnum() {
            private var doc = -1
            override fun docID(): Int = doc
            override fun nextDoc(): Int {
                doc = DocIdSetIterator.NO_MORE_DOCS
                return doc
            }
            override fun advance(target: Int): Int {
                doc = DocIdSetIterator.NO_MORE_DOCS
                return doc
            }
            override fun cost(): Long = 1L
            override fun freq(): Int = 1
            override fun nextPosition(): Int = -1
            override fun startOffset(): Int = -1
            override fun endOffset(): Int = -1
            override fun payload(): ByteArray? = null
            override fun advanceShallow(target: Int): Int = 15
            override fun blockImpacts(): List<Impact> = listOf(Impact(2, 10L), Impact(5, 20L))
        }

        val source: ImpactsSource = impactsEnum
        assertEquals(15, source.advanceShallow(3))
        val impacts: Impacts = source.getImpacts()
        assertEquals(1, impacts.numLevels())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, impacts.getDocIdUpTo(0))
        assertEquals(listOf(Impact(2, 10L), Impact(5, 20L)), impacts.getImpacts(0))

        val customSource = object : ImpactsSource {
            override fun advanceShallow(target: Int): Int = 15
            override fun getImpacts(): Impacts = object : Impacts() {
                override fun numLevels(): Int = 1
                override fun getDocIdUpTo(level: Int): Int = 15
                override fun getImpacts(level: Int): List<Impact> = listOf(Impact(2, 10L))
            }
        }
        assertEquals(15, customSource.getImpacts().getDocIdUpTo(0))
    }

    @Test
    fun docValuesSkipperMultiLevelAdvanceOverValueRange() {
        // Level 0 blocks of size 2; Level 1 blocks of size 4.
        // Docs: 0:[10..12], 1:[10..12], 2:[20..22], 3:[20..22], 4:[50..55], 5:[50..55]
        val blocksL0 = listOf(
            intArrayOf(0, 1, 2, 10, 12),
            intArrayOf(2, 3, 2, 20, 22),
            intArrayOf(4, 5, 2, 50, 55),
        )
        val blocksL1 = listOf(
            intArrayOf(0, 3, 4, 10, 22),
            intArrayOf(4, 5, 2, 50, 55),
        )
        val skipper = object : DocValuesSkipper() {
            private var pos0 = 0
            override fun advance(target: Int) {
                while (pos0 < blocksL0.size && blocksL0[pos0][1] < target) {
                    pos0++
                }
            }
            override fun numLevels(): Int = 2
            override fun minDocID(level: Int): Int {
                if (pos0 >= blocksL0.size) return DocIdSetIterator.NO_MORE_DOCS
                return if (level == 0) blocksL0[pos0][0] else blocksL1[pos0 / 2][0]
            }
            override fun maxDocID(level: Int): Int {
                if (pos0 >= blocksL0.size) return DocIdSetIterator.NO_MORE_DOCS
                return if (level == 0) blocksL0[pos0][1] else blocksL1[pos0 / 2][1]
            }
            override fun docCount(level: Int): Int =
                if (level == 0) blocksL0[pos0][2] else blocksL1[pos0 / 2][2]
            override fun minValue(level: Int): Long =
                (if (level == 0) blocksL0[pos0][3] else blocksL1[pos0 / 2][3]).toLong()
            override fun maxValue(level: Int): Long =
                (if (level == 0) blocksL0[pos0][4] else blocksL1[pos0 / 2][4]).toLong()
            override fun docCount(): Int = 6
            override fun minValue(): Long = 10L
            override fun maxValue(): Long = 55L
        }

        // Value range [45, 60] skips level-1 block [0..3] (values 10..22) straight to doc 4!
        skipper.advance(45L, 60L)
        assertEquals(4, skipper.minDocID(0))
        assertEquals(50L, skipper.minValue(0))
    }

    @Test
    fun baseTermsEnumAndTermStates() {
        val backing = listOf("apple", "banana", "cherry")
        val te = object : BaseTermsEnum() {
            private var idx = -1
            override fun seekCeil(term: String): SeekStatus {
                val found = backing.indexOfFirst { it >= term }
                if (found < 0) {
                    idx = backing.size
                    return SeekStatus.END
                }
                idx = found
                return if (backing[idx] == term) SeekStatus.FOUND else SeekStatus.NOT_FOUND
            }
            override fun next(): String? {
                idx++
                return if (idx < backing.size) backing[idx] else null
            }
            override fun term(): String = backing[idx]
            override fun docFreq(): Int = idx + 1
            override fun totalTermFreq(): Long = (idx + 1).toLong()
            override fun postings(flags: Int): PostingsEnum = error("unused")
        }

        assertFailsWith<UnsupportedOperationException> { te.ord() }
        assertTrue(te.prepareSeekExact("banana").get())
        assertEquals("banana", te.term())

        val st: TermState = te.termState()
        val cloned = st.clone()
        cloned.copyFrom(st)

        te.seekExact("cherry", st)
        assertEquals("cherry", te.term())
        assertFailsWith<IllegalArgumentException> { te.seekExact("missing", st) }

        val emptyLeaf = object : LeafReader() {
            override val maxDoc: Int = 1
            override val numDocs: Int = 1
            override val liveDocs: Bits? = null
            override fun storedFields() = error("unused")
            override val fieldInfos: FieldInfos = FieldInfos.EMPTY
            override fun terms(field: String) = null
            override fun numericDocValues(field: String) = null
            override fun binaryDocValues(field: String) = null
            override fun sortedDocValues(field: String) = null
            override fun sortedNumericDocValues(field: String) = null
            override fun sortedSetDocValues(field: String) = null
            override fun norms(field: String) = null
            override fun close() {}
        }
        val ctx = LeafReaderContext(emptyLeaf, docBase = 0, ord = 2)
        val states = TermStates("title", "cherry", numLeaves = 3)
        states.register(st, ord = 2, docFreq = 3, totalTermFreq = 9L)
        assertNotNull(states.get(ctx))
        assertEquals(3, states.docFreq())
        assertEquals(9L, states.totalTermFreq())
        states.clear()
        assertNull(states.get(ctx))
        assertEquals(0, states.docFreq())
        assertEquals(0L, states.totalTermFreq())
    }
}
