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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class JoinGapClosureTest {
    private fun sortableDoubleBits(d: Double): Long {
        val bits = d.toRawBits()
        return bits xor ((bits shr 63) and 0x7fffffffffffffffL)
    }

    private fun sortableFloatBits(f: Float): Long {
        val bits = f.toRawBits()
        return (bits xor ((bits shr 31) and 0x7fffffff)).toLong()
    }

    @Test
    fun blockJoinQueriesRewriteAndVisit() {
        val index = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("type", "child"), TextField("body", "alpha"))))
            addDocument(Document(listOf(StringField("type", "parent"), TextField("title", "red"))))
        }
        val searcher = IndexSearcher(index.asReader())
        val parents = TermQuery("type", "parent")

        // Nested pure-disjunction BooleanQuery flattens on rewrite via BooleanQuery.flattened().
        val innerChild = BooleanQuery(listOf(BooleanClause(TermQuery("body", "alpha"), Occur.Should)))
        val rewritableChild = BooleanQuery(listOf(BooleanClause(innerChild, Occur.Should)))
        val innerParent = BooleanQuery(listOf(BooleanClause(TermQuery("title", "red"), Occur.Should)))
        val rewritableParent = BooleanQuery(listOf(BooleanClause(innerParent, Occur.Should)))

        val tp = ToParentBlockJoinQuery(rewritableChild, parents, JoinScoreMode.Max)
        val tpRewritten = tp.rewrite(searcher) as ToParentBlockJoinQuery
        assertEquals(innerChild, tpRewritten.childQuery)
        assertSame(tpRewritten, tpRewritten.rewrite(searcher))

        val tc = ToChildBlockJoinQuery(rewritableParent, parents)
        val tcRewritten = tc.rewrite(searcher) as ToChildBlockJoinQuery
        assertEquals(innerParent, tcRewritten.parentQuery)
        assertSame(tcRewritten, tcRewritten.rewrite(searcher))

        val pc = ParentChildrenBlockJoinQuery(parents, rewritableChild, 1)
        val pcRewritten = pc.rewrite(searcher) as ParentChildrenBlockJoinQuery
        assertEquals(innerChild, pcRewritten.childQuery)
        assertSame(pcRewritten, pcRewritten.rewrite(searcher))

        val pcs = ParentsChildrenBlockJoinQuery(parents, rewritableParent, rewritableChild, 5)
        val pcsRewritten = pcs.rewrite(searcher) as ParentsChildrenBlockJoinQuery
        assertEquals(innerParent, pcsRewritten.parentQuery)
        assertEquals(innerChild, pcsRewritten.childQuery)
        assertEquals(5, pcsRewritten.childLimitPerParent)
        assertSame(pcsRewritten, pcsRewritten.rewrite(searcher))

        val visited = ArrayList<Query>()
        val visitor = object : QueryVisitor() {
            override fun visitLeaf(query: Query) {
                visited += query
            }
        }
        tpRewritten.visit(visitor)
        tcRewritten.visit(visitor)
        pcRewritten.visit(visitor)
        pcsRewritten.visit(visitor)
        assertEquals(listOf<Query>(tpRewritten, tcRewritten, pcRewritten, pcsRewritten), visited)
    }

    @Test
    fun toParentBlockJoinSortFieldGetComparatorCoversAllTypes() {
        val index = InMemoryIndex().apply {
            // Block 0 (parent doc 2): labels [z, m], nums [30, 10], doubles [3.5, 1.5], floats [4.5f, 2.5f]
            addDocument(
                Document(
                    listOf(
                        StringField("type", "child"),
                        SortedDocValuesField("label", "z"),
                        SortedNumericDocValuesField("num", 30L),
                        SortedNumericDocValuesField("dbl", sortableDoubleBits(3.5)),
                        SortedNumericDocValuesField("flt", sortableFloatBits(4.5f)),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("type", "child"),
                        SortedDocValuesField("label", "m"),
                        SortedNumericDocValuesField("num", 10L),
                        SortedNumericDocValuesField("dbl", sortableDoubleBits(1.5)),
                        SortedNumericDocValuesField("flt", sortableFloatBits(2.5f)),
                    ),
                ),
            )
            addDocument(Document(listOf(StringField("type", "parent"), StringField("pid", "p0"))))

            // Block 1 (parent doc 4): label [b], num [20], double [2.0], float [3.0f]
            addDocument(
                Document(
                    listOf(
                        StringField("type", "child"),
                        SortedDocValuesField("label", "b"),
                        SortedNumericDocValuesField("num", 20L),
                        SortedNumericDocValuesField("dbl", sortableDoubleBits(2.0)),
                        SortedNumericDocValuesField("flt", sortableFloatBits(3.0f)),
                    ),
                ),
            )
            addDocument(Document(listOf(StringField("type", "parent"), StringField("pid", "p1"))))

            // Block 2 (parent doc 5): no children with values -> exercises parentMissingValue / missingLast
            addDocument(Document(listOf(StringField("type", "parent"), StringField("pid", "p2"))))
        }
        val searcher = IndexSearcher(index.asReader())
        val ctx = searcher.leaves.single()
        val parents = TermQuery("type", "parent")
        val children = TermQuery("type", "child")

        assertFailsWith<IllegalArgumentException> {
            ToParentBlockJoinSortField("num", BlockJoinSortType.Long, parents, children).getComparator(0, Pruning.NONE)
        }

        // String min (m vs b) + missingLast = true
        val strField = ToParentBlockJoinSortField("label", BlockJoinSortType.String, parents, children, missingLast = true)
        @Suppress("UNCHECKED_CAST")
        val strComp = strField.getComparator(3, Pruning.NONE) as FieldComparator<String?>
        val strLeaf = strComp.getLeafComparator(ctx)
        strLeaf.copy(0, 2)
        strLeaf.copy(1, 4)
        strLeaf.copy(2, 5)
        assertEquals("m", strComp.value(0))
        assertEquals("b", strComp.value(1))
        assertEquals(null, strComp.value(2))
        assertTrue(strComp.compare(1, 0) < 0) // b < m
        assertTrue(strComp.compare(0, 2) < 0) // m < missingLast

        // Long min (10 vs 20 vs missing 99) and Long max with reverseChildren
        val longMin = ToParentBlockJoinSortField("num", BlockJoinSortType.Long, parents, children, parentMissingValue = 99.0)
        @Suppress("UNCHECKED_CAST")
        val longComp = longMin.getComparator(3, Pruning.NONE) as FieldComparator<Long>
        val longLeaf = longComp.getLeafComparator(ctx)
        longLeaf.copy(0, 2)
        longLeaf.copy(1, 4)
        longLeaf.copy(2, 5)
        assertEquals(10L, longComp.value(0))
        assertEquals(20L, longComp.value(1))
        assertEquals(99L, longComp.value(2))
        longLeaf.setBottom(1)
        assertTrue(longLeaf.compareBottom(5) < 0) // 20 < 99 -> negative

        // Int max (30 vs 20)
        val intMax = ToParentBlockJoinSortField("num", BlockJoinSortType.Int, parents, children, reverse = true, reverseChildren = true)
        @Suppress("UNCHECKED_CAST")
        val intComp = intMax.getComparator(2, Pruning.NONE) as FieldComparator<Int>
        val intLeaf = intComp.getLeafComparator(ctx)
        intLeaf.copy(0, 2)
        intLeaf.copy(1, 4)
        assertEquals(30, intComp.value(0))
        assertEquals(20, intComp.value(1))

        // Double min (1.5 vs 2.0) and Float max (4.5f vs 3.0f)
        val dblField = ToParentBlockJoinSortField("dbl", BlockJoinSortType.Double, parents, children)
        @Suppress("UNCHECKED_CAST")
        val dblComp = dblField.getComparator(2, Pruning.NONE) as FieldComparator<Double>
        dblComp.getLeafComparator(ctx).apply {
            copy(0, 2)
            copy(1, 4)
        }
        assertEquals(1.5, dblComp.value(0))
        assertEquals(2.0, dblComp.value(1))

        val fltField = ToParentBlockJoinSortField("flt", BlockJoinSortType.Float, parents, children, reverseChildren = true)
        @Suppress("UNCHECKED_CAST")
        val fltComp = fltField.getComparator(2, Pruning.NONE) as FieldComparator<Float>
        fltComp.getLeafComparator(ctx).apply {
            copy(0, 2)
            copy(1, 4)
        }
        assertEquals(4.5f, fltComp.value(0))
        assertEquals(3.0f, fltComp.value(1))
    }
}
