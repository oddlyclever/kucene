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
package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.GroupSelector
import com.oddlyclever.kucene.GroupingSearch
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LongRangeFactory
import com.oddlyclever.kucene.LongRangeGroup
import com.oddlyclever.kucene.LongRangeGroupSelector
import com.oddlyclever.kucene.SearchGroup
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.TermGroupSelector
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.LongValuesSource
import org.apache.lucene.search.Scorable as LuceneScorable
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.grouping.GroupSelector as LuceneGroupSelector
import org.apache.lucene.search.grouping.GroupingSearch as LuceneGroupingSearch
import org.apache.lucene.search.grouping.LongRange as LuceneLongRange
import org.apache.lucene.search.grouping.LongRangeFactory as LuceneLongRangeFactory
import org.apache.lucene.search.grouping.LongRangeGroupSelector as LuceneLongRangeGroupSelector
import org.apache.lucene.search.grouping.SearchGroup as LuceneSearchGroup
import org.apache.lucene.search.grouping.TermGroupSelector as LuceneTermGroupSelector
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef

class LuceneGroupingGapParityTest {
    private fun copy(lucene: ByteBuffersDirectory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return dir
    }

    @Test
    fun groupSelectorsAndGroupingSearchMatchLucene106() {
        val luceneDir = ByteBuffersDirectory()
        IndexWriter(luceneDir, IndexWriterConfig()).use { w ->
            val tags = listOf("a", "b", "a", null, "c")
            val freqs = listOf(1, 3, 2, 1, 2)
            for (i in tags.indices) {
                w.addDocument(
                    Document().apply {
                        add(TextField("body", List(freqs[i]) { "news" }.joinToString(" "), Field.Store.NO))
                        val t = tags[i]
                        if (t != null) add(SortedDocValuesField("tag", BytesRef(t)))
                        add(NumericDocValuesField("num", (i * 10).toLong()))
                    },
                )
            }
            w.commit()
        }

        DirectoryReader.open(luceneDir).use { lr ->
            Lucene10IndexReader.open(copy(luceneDir)).asStoreReader().use { kr ->
                val lCtx = lr.leaves().single()
                val kCtx = kr.leaves().single()

                // 1. TermGroupSelector parity
                val lTermSel = LuceneTermGroupSelector("tag")
                val kTermSel = TermGroupSelector("tag")
                lTermSel.setNextReader(lCtx)
                kTermSel.setNextReader(kCtx)
                for (doc in 0 until lr.maxDoc()) {
                    val lState = lTermSel.advanceTo(doc) == LuceneGroupSelector.State.ACCEPT
                    val kState = kTermSel.advanceTo(doc) == GroupSelector.State.ACCEPT
                    assertEquals(lState, kState)
                    assertEquals(lTermSel.currentValue()?.utf8ToString(), kTermSel.currentValue())
                }
                lTermSel.setGroups(
                    listOf(
                        LuceneSearchGroup<BytesRef>().apply { groupValue = BytesRef("b") },
                        LuceneSearchGroup<BytesRef>().apply { groupValue = null },
                    ),
                )
                kTermSel.setGroups(listOf(SearchGroup("b", emptyList()), SearchGroup(null, emptyList())))
                lTermSel.setNextReader(lCtx)
                kTermSel.setNextReader(kCtx)
                for (doc in 0 until lr.maxDoc()) {
                    assertEquals(
                        lTermSel.advanceTo(doc) == LuceneGroupSelector.State.ACCEPT,
                        kTermSel.advanceTo(doc) == GroupSelector.State.ACCEPT,
                    )
                }

                // 2. LongRangeGroupSelector parity
                val lLongSel = LuceneLongRangeGroupSelector(LongValuesSource.fromLongField("num"), LuceneLongRangeFactory(0, 15, 50))
                val kLongSel = LongRangeGroupSelector("num", LongRangeFactory(0, 15, 50))
                lLongSel.setNextReader(lCtx)
                lLongSel.setScorer(object : LuceneScorable() {
                    override fun score(): Float = 1f
                })
                kLongSel.setNextReader(kCtx)
                kLongSel.setScorer(object : com.oddlyclever.kucene.Scorable() {
                    override fun score(): Float = 1f
                })
                for (doc in 0 until lr.maxDoc()) {
                    assertEquals(
                        lLongSel.advanceTo(doc) == LuceneGroupSelector.State.ACCEPT,
                        kLongSel.advanceTo(doc) == GroupSelector.State.ACCEPT,
                    )
                    val lrVal = lLongSel.currentValue()
                    val krVal = kLongSel.currentValue()
                    assertEquals(lrVal?.min, krVal?.min)
                    assertEquals(lrVal?.max, krVal?.max)
                }
                lLongSel.setGroups(listOf(LuceneSearchGroup<LuceneLongRange>().apply { groupValue = LuceneLongRange(15, 30) }))
                kLongSel.setGroups(listOf(SearchGroup(LongRangeGroup(15, 30), emptyList())))
                lLongSel.setNextReader(lCtx)
                lLongSel.setScorer(object : LuceneScorable() {
                    override fun score(): Float = 1f
                })
                kLongSel.setNextReader(kCtx)
                kLongSel.setScorer(object : com.oddlyclever.kucene.Scorable() {
                    override fun score(): Float = 1f
                })
                for (doc in 0 until lr.maxDoc()) {
                    assertEquals(
                        lLongSel.advanceTo(doc) == LuceneGroupSelector.State.ACCEPT,
                        kLongSel.advanceTo(doc) == GroupSelector.State.ACCEPT,
                    )
                }

                // 3. GroupingSearch includeMaxScore=false, allGroups, setAllGroupHeads, getAllGroupHeads, getAllMatchingGroups
                val ls = LuceneSearcher(lr)
                val ks = IndexSearcher(kr)
                val lgs = LuceneGroupingSearch("tag")
                    .setAllGroups(true)
                    .setAllGroupHeads(true)
                    .setIncludeMaxScore(false)
                    .setSortWithinGroup(LuceneSort(LuceneSortField("num", LuceneSortField.Type.LONG, true)))
                val kgs = GroupingSearch("tag").apply { allGroups = true }
                    .setAllGroupHeads(true)
                    .setIncludeMaxScore(false)
                kgs.sortWithinGroup = Sort(listOf(SortField.Numeric("num", reverse = true)))

                val lTop = lgs.search<BytesRef>(ls, LuceneTermQuery(Term("body", "news")), 0, 10)
                val kTop = kgs.search(ks, TermQuery("body", "news"), 0, 10)
                assertTrue(lTop.maxScore.isNaN() && kTop.maxScore.isNaN())
                val lMatching = lgs.getAllMatchingGroups<BytesRef>().map { it?.utf8ToString() }.toSet()
                assertEquals(lMatching, kgs.getAllMatchingGroups().toSet())

                val lHeads = lgs.allGroupHeads
                val kHeads = kgs.getAllGroupHeads()
                for (doc in 0 until lr.maxDoc()) {
                    assertEquals(lHeads.get(doc), kHeads.get(doc))
                }
            }
        }
    }
}
