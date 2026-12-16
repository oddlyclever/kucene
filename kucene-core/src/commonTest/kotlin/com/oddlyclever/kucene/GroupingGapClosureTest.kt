/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.LeafReaderContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class GroupingGapClosureTest {
    @Test
    fun groupSelectorStatefulIterationAcrossAllImplementations() {
        val index = InMemoryIndex().apply {
            addDocument(Document(listOf(TextField("body", "hit"), SortedDocValuesField("tag", "red"), NumericDocValuesField("qty", 5L), DoubleDocValuesField("weight", 1.2))))
            addDocument(Document(listOf(TextField("body", "hit"), SortedDocValuesField("tag", "blue"), NumericDocValuesField("qty", 18L), DoubleDocValuesField("weight", 4.8))))
            addDocument(Document(listOf(TextField("body", "hit")))) // missing doc values
        }
        val reader = index.asReader()
        val ctx = reader.leaves().single()

        // TermGroupSelector pass 1 and pass 2 with includeEmpty
        val termSel = TermGroupSelector("tag")
        termSel.setNextReader(ctx)
        assertEquals(GroupSelector.State.ACCEPT, termSel.advanceTo(0))
        assertEquals("red", termSel.currentValue())
        assertEquals("red", termSel.copyValue())
        assertEquals(GroupSelector.State.ACCEPT, termSel.advanceTo(1))
        assertEquals("blue", termSel.currentValue())
        assertEquals(GroupSelector.State.SKIP, termSel.advanceTo(2))
        assertNull(termSel.currentValue())

        termSel.setGroups(listOf(SearchGroup("blue", emptyList()), SearchGroup(null, emptyList())))
        termSel.setNextReader(ctx)
        assertEquals(GroupSelector.State.SKIP, termSel.advanceTo(0))
        assertEquals(GroupSelector.State.ACCEPT, termSel.advanceTo(1))
        assertEquals(GroupSelector.State.ACCEPT, termSel.advanceTo(2))

        // LongRangeGroupSelector
        val longSel = LongRangeGroupSelector("qty", LongRangeFactory(0L, 10L, 30L))
        longSel.setNextReader(ctx)
        assertEquals(GroupSelector.State.ACCEPT, longSel.advanceTo(0))
        assertEquals(LongRangeGroup(0L, 10L), longSel.currentValue())
        assertEquals(LongRangeGroup(0L, 10L), longSel.copyValue())
        assertEquals(GroupSelector.State.SKIP, longSel.advanceTo(2))
        longSel.setGroups(listOf(SearchGroup(LongRangeGroup(10L, 20L), emptyList())))
        longSel.setNextReader(ctx)
        assertEquals(GroupSelector.State.SKIP, longSel.advanceTo(0))
        assertEquals(GroupSelector.State.ACCEPT, longSel.advanceTo(1))

        // DoubleRangeGroupSelector
        val dblSel = DoubleRangeGroupSelector("weight", DoubleRangeFactory(0.0, 2.5, 10.0))
        dblSel.setNextReader(ctx)
        assertEquals(GroupSelector.State.ACCEPT, dblSel.advanceTo(0))
        assertEquals(DoubleRangeGroup(0.0, 2.5), dblSel.currentValue())
        assertEquals(DoubleRangeGroup(0.0, 2.5), dblSel.copyValue())
        assertEquals(GroupSelector.State.SKIP, dblSel.advanceTo(2))

        // ValueSourceGroupSelector
        val vsSel = ValueSourceGroupSelector(DoubleValuesSource.fromDoubleField("weight"))
        vsSel.setNextReader(ctx)
        assertEquals(GroupSelector.State.ACCEPT, vsSel.advanceTo(1))
        assertEquals(4.8, vsSel.currentValue())
        assertEquals(4.8, vsSel.copyValue())
        assertEquals(GroupSelector.State.SKIP, vsSel.advanceTo(2))
    }

    @Test
    fun groupedFacetResultAddFacetCountSegmentResultAndGroupHead() {
        val result = GroupedFacetResult(size = 2, minCount = 2, orderByCount = true, totalCount = 10, totalMissingCount = 1)
        result.addFacetCount("below", 1)
        result.addFacetCount("gamma", 3)
        result.addFacetCount("beta", 5)
        result.addFacetCount("alpha", 3) // evicts gamma (3, gamma > alpha lex order)
        assertEquals(
            listOf(
                GroupedFacetResult.FacetEntry("beta", 5),
                GroupedFacetResult.FacetEntry("alpha", 3),
            ),
            result.getFacetEntries(0, 10),
        )
        assertEquals("FacetEntry{value=beta, count=5}", result.getFacetEntries(0, 1).single().toString())

        val segRes = GroupFacetCollector.SegmentResult(intArrayOf(1, 2), 3, 0, 2)
        segRes.mergeTerm = "t0"
        assertEquals(0, segRes.mergePos)
        segRes.nextTerm()
        assertEquals(1, segRes.mergePos)

        val head = object : AllGroupHeadsCollector.GroupHead<String>("g1", doc = 2, docBase = 10) {
            override fun setScorer(scorer: Scorable) {}
            override fun compare(compIDX: Int, doc: Int): Int = 0
            override fun updateDocHead(doc: Int) {
                this.doc = doc + docBase
            }
            fun switchLeaf(ctx: LeafReaderContext) = setNextReader(ctx)
        }
        assertEquals("g1", head.groupValue)
        assertEquals(12, head.doc)
        val leafCtx = InMemoryIndex().apply { addDocument(Document(emptyList())) }.asReader().leaves().single()
        head.switchLeaf(leafCtx)
    }

    @Test
    fun groupingSearchConfigurationAndHeadsAccessors() {
        val index = InMemoryIndex().apply {
            addDocument(Document(listOf(TextField("body", "item"), SortedDocValuesField("cat", "a"), NumericDocValuesField("rank", 2L))))
            addDocument(Document(listOf(TextField("body", "item item"), SortedDocValuesField("cat", "a"), NumericDocValuesField("rank", 1L))))
            addDocument(Document(listOf(TextField("body", "item"), SortedDocValuesField("cat", "b"), NumericDocValuesField("rank", 5L))))
        }
        val searcher = IndexSearcher(index.asReader())
        val gs = GroupingSearch("cat")
        assertSame(gs, gs.setCaching(100, true))
        assertSame(gs, gs.setCachingInMB(1.0, false))
        assertSame(gs, gs.disableCaching())
        assertSame(gs, gs.setIncludeMaxScore(false))
        assertSame(gs, gs.setAllGroupHeads(true))
        gs.allGroups = true

        val top = gs.search(searcher, TermQuery("body", "item"), 0, 10)
        assertTrue(top.maxScore.isNaN())
        assertEquals(setOf("a", "b"), gs.getAllMatchingGroups().toSet())
        val heads = gs.getAllGroupHeads()
        assertEquals(3, heads.length)
        assertFalse(heads.get(0))
        assertTrue(heads.get(1))
        assertTrue(heads.get(2))
    }
}
