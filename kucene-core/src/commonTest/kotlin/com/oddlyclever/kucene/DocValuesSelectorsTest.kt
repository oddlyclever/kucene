package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocValues
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DocValuesSelectorsTest {

    @Test
    fun docValuesReadersAndSelectorsWrapCorrectly() {
        val index = InMemoryIndex().apply {
            // doc 0: odd number of values (3)
            addDocument(Document.of(NumericDocValuesField("num", 10L), SortedNumericDocValuesField("snum", 5L), SortedNumericDocValuesField("snum", 20L), SortedNumericDocValuesField("snum", 50L), SortedDocValuesField("str", "cat"), SortedSetDocValuesField("sstr", "a"), SortedSetDocValuesField("sstr", "m"), SortedSetDocValuesField("sstr", "z"), BinaryDocValuesField("bin", byteArrayOf(1, 2))))
            // doc 1: even number of values (4)
            addDocument(Document.of(NumericDocValuesField("num", 99L), SortedNumericDocValuesField("snum", -3L), SortedNumericDocValuesField("snum", 7L), SortedDocValuesField("str", "dog"), SortedSetDocValuesField("sstr", "b"), SortedSetDocValuesField("sstr", "d"), SortedSetDocValuesField("sstr", "f"), SortedSetDocValuesField("sstr", "h")))
        }
        val leaf = index.asReader().leaves().single()
        val reader = leaf.reader

        assertTrue(DocValues.isCacheable(leaf, "num", "sstr"))
        assertFalse(DocValues.getNumeric(reader, "missing").advanceExact(0))
        assertFailsWith<IllegalStateException> { DocValues.getNumeric(reader, "str") }
        assertFailsWith<IllegalStateException> { DocValues.getSorted(reader, "num") }
        assertFailsWith<IllegalStateException> { DocValues.getBinary(reader, "num") }
        assertFailsWith<IllegalStateException> { DocValues.getSortedNumeric(reader, "str") }
        assertFailsWith<IllegalStateException> { DocValues.getSortedSet(reader, "num") }

        // Singleton fallback for single-valued NUMERIC / SORTED fields
        val snSingle = DocValues.getSortedNumeric(reader, "num")
        val unwrappedNum = DocValues.unwrapSingleton(snSingle)
        assertTrue(unwrappedNum != null)
        assertSame(unwrappedNum, SortedNumericSelector.wrap(snSingle, SortedNumericSelector.Min))

        val ssSingle = DocValues.getSortedSet(reader, "str")
        val unwrappedSorted = DocValues.unwrapSingleton(ssSingle)
        assertTrue(unwrappedSorted != null)
        assertSame(unwrappedSorted, SortedSetSelector.wrap(ssSingle, SortedSetSelector.Min))

        // SortedNumericSelector Min / Max
        val snMin = SortedNumericSelector.wrap(DocValues.getSortedNumeric(reader, "snum"), SortedNumericSelector.Min)
        val snMax = SortedNumericSelector.wrap(DocValues.getSortedNumeric(reader, "snum"), SortedNumericSelector.Max)
        assertTrue(snMin.advanceExact(0) && snMax.advanceExact(0))
        assertEquals(5L, snMin.longValue())
        assertEquals(50L, snMax.longValue())
        assertTrue(snMin.advanceExact(1) && snMax.advanceExact(1))
        assertEquals(-3L, snMin.longValue())
        assertEquals(7L, snMax.longValue())

        // SortedSetSelector Min / Max / MiddleMin / MiddleMax (odd 3 values on doc 0, even 4 values on doc 1)
        val sMin = SortedSetSelector.wrap(DocValues.getSortedSet(reader, "sstr"), SortedSetSelector.Min)
        val sMax = SortedSetSelector.wrap(DocValues.getSortedSet(reader, "sstr"), SortedSetSelector.Max)
        val sMidMin = SortedSetSelector.wrap(DocValues.getSortedSet(reader, "sstr"), SortedSetSelector.MiddleMin)
        val sMidMax = SortedSetSelector.wrap(DocValues.getSortedSet(reader, "sstr"), SortedSetSelector.MiddleMax)

        assertTrue(sMin.advanceExact(0) && sMax.advanceExact(0) && sMidMin.advanceExact(0) && sMidMax.advanceExact(0))
        assertEquals("a", sMin.stringValue())
        assertEquals("z", sMax.stringValue())
        assertEquals("m", sMidMin.stringValue())
        assertEquals("m", sMidMax.stringValue())

        assertTrue(sMin.advanceExact(1) && sMax.advanceExact(1) && sMidMin.advanceExact(1) && sMidMax.advanceExact(1))
        assertEquals("b", sMin.stringValue())
        assertEquals("h", sMax.stringValue())
        assertEquals("d", sMidMin.stringValue())
        assertEquals("f", sMidMax.stringValue())
    }
}
