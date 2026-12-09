package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.BitSetIterator
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SecondPassGroupingAndBlockJoinSelectorTest {

    private class CountAndTopReducer<T> : GroupReducer<T, TopScoreDocCollector>() {
        override fun needsScores(): Boolean = true
        override fun newCollector(): TopScoreDocCollector = TopScoreDocCollector(2)
    }

    @Test
    fun secondPassGroupingCollectorAndGroupReducerWorkAcrossSelectors() {
        val index = InMemoryIndex().apply {
            addDocument(Document.of(TextField("body", "kotlin"), SortedDocValuesField("dept", "eng"), NumericDocValuesField("size", 5L), DoubleDocValuesField("weight", 1.0)))
            addDocument(Document.of(TextField("body", "kotlin kotlin"), SortedDocValuesField("dept", "eng"), NumericDocValuesField("size", 8L), DoubleDocValuesField("weight", 1.0)))
            addDocument(Document.of(TextField("body", "kotlin"), SortedDocValuesField("dept", "sales"), NumericDocValuesField("size", 25L), DoubleDocValuesField("weight", 2.0)))
            addDocument(Document.of(TextField("body", "kotlin"), SortedDocValuesField("dept", "ops"), NumericDocValuesField("size", 45L), DoubleDocValuesField("weight", 4.0)))
            addDocument(Document.of(TextField("body", "other"), SortedDocValuesField("dept", "eng"), NumericDocValuesField("size", 9L), DoubleDocValuesField("weight", 1.0)))
        }
        val searcher = IndexSearcher(index.asReader())
        val q = TermQuery("body", "kotlin")

        val selected = searcher.search(
            q,
            FirstPassGroupingCollectorManager(
                groupSelector = TermGroupSelector("dept"),
                topNGroups = 2,
            ),
        )
        assertEquals(2, selected.size)

        val reducer = CountAndTopReducer<String>()
        val secondPass = SecondPassGroupingCollector(
            groupSelector = TermGroupSelector("dept"),
            groups = selected,
            groupReducer = reducer,
        )
        searcher.search(q, secondPass)
        assertEquals(4, secondPass.totalHitCount)
        assertEquals(3, secondPass.totalGroupedHitCount)
        assertEquals(2, reducer.getCollector("eng").topDocs().totalHits)
        assertEquals(1, reducer.getCollector("eng").topDocs().scoreDocs.first().docId)
        assertEquals(1, reducer.getCollector("sales").topDocs().totalHits)
        assertFailsWith<NoSuchElementException> { reducer.getCollector("ops") }

        // Empty groups rejected cleanly
        assertFailsWith<IllegalArgumentException> {
            SecondPassGroupingCollector(TermGroupSelector("dept"), emptyList(), CountAndTopReducer())
        }

        // LongRangeGroupSelector streaming via SecondPassGroupingCollector
        val factory = LongRangeFactory(0L, 20L, 40L)
        val rangeGroups = listOf(SearchGroup(LongRangeGroup(0L, 20L), emptyList()))
        val rangeReducer = CountAndTopReducer<LongRangeGroup>()
        val rangeSecondPass = SecondPassGroupingCollector(
            LongRangeGroupSelector("size", factory),
            rangeGroups,
            rangeReducer,
        )
        searcher.search(q, rangeSecondPass)
        assertEquals(4, rangeSecondPass.totalHitCount)
        assertEquals(2, rangeSecondPass.totalGroupedHitCount)
        assertEquals(2, rangeReducer.getCollector(LongRangeGroup(0L, 20L)).topDocs().totalHits)
    }

    @Test
    fun blockJoinSelectorWrapsBitsNumericSortedAndMultiValuedDocValues() {
        // Block 1: children [0, 1], parent 2 (child 1 missing price)
        // Block 2: children [3, 4], parent 5 (all children have values)
        // Block 3: childless parent 6
        val index = InMemoryIndex().apply {
            addDocument(Document.of(StringField("type", "child"), NumericDocValuesField("price", 30L), SortedNumericDocValuesField("prices", 5L), SortedNumericDocValuesField("prices", 30L), SortedDocValuesField("tag", "z"), SortedSetDocValuesField("tags", "b"), SortedSetDocValuesField("tags", "z")))
            addDocument(Document.of(StringField("type", "child"), SortedNumericDocValuesField("prices", 15L), SortedDocValuesField("tag", "m"), SortedSetDocValuesField("tags", "m")))
            addDocument(Document.of(StringField("type", "parent")))
            addDocument(Document.of(StringField("type", "child"), NumericDocValuesField("price", 50L), SortedNumericDocValuesField("prices", 50L), SortedDocValuesField("tag", "a"), SortedSetDocValuesField("tags", "a")))
            addDocument(Document.of(StringField("type", "child"), NumericDocValuesField("price", 10L), SortedNumericDocValuesField("prices", 10L), SortedNumericDocValuesField("prices", 90L), SortedDocValuesField("tag", "k"), SortedSetDocValuesField("tags", "k")))
            addDocument(Document.of(StringField("type", "parent")))
            addDocument(Document.of(StringField("type", "parent")))
        }
        val leaf = index.asReader().leaves().single()
        val reader = leaf.reader

        val parents = FixedBitSet(reader.maxDoc).apply { set(2); set(5); set(6) }
        val children = FixedBitSet(reader.maxDoc).apply { set(0); set(1); set(3); set(4) }

        // Bits wrapper
        val childWithPrice = FixedBitSet(reader.maxDoc).apply { set(3) }
        val parentBits = BlockJoinSelector.wrap(childWithPrice, parents, children)
        assertEquals(reader.maxDoc, parentBits.length)
        assertFalse(parentBits.get(2))
        assertTrue(parentBits.get(5))
        assertFalse(parentBits.get(6))

        // NumericDocValues MIN & MAX without missing value
        val numMin = BlockJoinSelector.wrap(reader.numericDocValues("price")!!, BlockJoinSelector.Type.MIN, parents, BitSetIterator(children))
        assertEquals(2, numMin.nextDoc())
        assertEquals(30L, numMin.longValue())
        assertEquals(5, numMin.nextDoc())
        assertEquals(10L, numMin.longValue())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, numMin.nextDoc())

        // NumericDocValues MIN with childMissingValue = 2L (parent 2 has child 1 missing price)
        val numMinWithMissing = BlockJoinSelector.wrap(
            reader.numericDocValues("price")!!,
            BlockJoinSelector.Type.MIN,
            parents,
            BitSetIterator(children),
            childMissingValue = 2L,
        )
        assertTrue(numMinWithMissing.advanceExact(2))
        assertEquals(2L, numMinWithMissing.longValue())
        assertTrue(numMinWithMissing.advanceExact(5))
        assertEquals(10L, numMinWithMissing.longValue())
        assertFalse(numMinWithMissing.advanceExact(6))

        // Already-consumed iterator throws IllegalArgumentException
        val consumed = reader.numericDocValues("price")!!.also { it.nextDoc() }
        assertFailsWith<IllegalArgumentException> {
            BlockJoinSelector.wrap(consumed, BlockJoinSelector.Type.MAX, parents, BitSetIterator(children))
        }

        // SortedNumericDocValues MAX
        val snMax = BlockJoinSelector.wrap(reader.sortedNumericDocValues("prices")!!, BlockJoinSelector.Type.MAX, parents, BitSetIterator(children))
        assertEquals(2, snMax.nextDoc())
        assertEquals(30L, snMax.longValue())
        assertEquals(5, snMax.nextDoc())
        assertEquals(90L, snMax.longValue())

        // SortedDocValues MIN / SortedSetDocValues MAX
        val sMin = BlockJoinSelector.wrap(reader.sortedDocValues("tag")!!, BlockJoinSelector.Type.MIN, parents, BitSetIterator(children))
        assertEquals(2, sMin.nextDoc())
        assertEquals("m", sMin.stringValue())
        assertEquals(5, sMin.nextDoc())
        assertEquals("a", sMin.stringValue())

        val ssMax = BlockJoinSelector.wrap(reader.sortedSetDocValues("tags")!!, BlockJoinSelector.Type.MAX, parents, BitSetIterator(children))
        assertEquals(2, ssMax.nextDoc())
        assertEquals("z", ssMax.stringValue())
        assertEquals(5, ssMax.nextDoc())
        assertEquals("k", ssMax.stringValue())
    }
}
