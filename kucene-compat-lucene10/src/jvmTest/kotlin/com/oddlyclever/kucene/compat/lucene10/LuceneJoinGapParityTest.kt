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

import com.oddlyclever.kucene.BlockJoinSortType
import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.FieldComparator
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.JoinScoreMode
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.ParentChildrenBlockJoinQuery
import com.oddlyclever.kucene.ParentsChildrenBlockJoinQuery
import com.oddlyclever.kucene.Pruning
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.QueryVisitor
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.ToChildBlockJoinQuery
import com.oddlyclever.kucene.ToParentBlockJoinQuery
import com.oddlyclever.kucene.ToParentBlockJoinSortField
import com.oddlyclever.kucene.getComparator
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause as LuceneClause
import org.apache.lucene.search.BooleanQuery as LuceneBoolean
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.Pruning as LucenePruning
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.QueryVisitor as LuceneVisitor
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.join.ParentChildrenBlockJoinQuery as LuceneParentChildren
import org.apache.lucene.search.join.ParentsChildrenBlockJoinQuery as LuceneParentsChildren
import org.apache.lucene.search.join.QueryBitSetProducer as LuceneQueryBitSetProducer
import org.apache.lucene.search.join.ScoreMode as LuceneJoinScoreMode
import org.apache.lucene.search.join.ToChildBlockJoinQuery as LuceneToChild
import org.apache.lucene.search.join.ToParentBlockJoinQuery as LuceneToParent
import org.apache.lucene.search.join.ToParentBlockJoinSortField as LuceneBlockJoinSortField
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.NumericUtils

class LuceneJoinGapParityTest {
    private fun copy(lucene: ByteBuffersDirectory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return dir
    }

    @Test
    fun rewriteVisitAndSortFieldComparatorMatchLucene106() {
        val luceneDir = ByteBuffersDirectory()
        IndexWriter(luceneDir, IndexWriterConfig()).use { w ->
            w.addDocuments(
                listOf(
                    Document().apply {
                        add(StringField("type", "child", Field.Store.NO))
                        add(TextField("body", "alpha", Field.Store.NO))
                        add(SortedDocValuesField("label", BytesRef("zeta")))
                        add(SortedNumericDocValuesField("price", 30L))
                        add(SortedNumericDocValuesField("weight", NumericUtils.doubleToSortableLong(3.5)))
                    },
                    Document().apply {
                        add(StringField("type", "child", Field.Store.NO))
                        add(TextField("body", "beta", Field.Store.NO))
                        add(SortedDocValuesField("label", BytesRef("alpha")))
                        add(SortedNumericDocValuesField("price", 10L))
                        add(SortedNumericDocValuesField("weight", NumericUtils.doubleToSortableLong(1.5)))
                    },
                    Document().apply {
                        add(StringField("type", "parent", Field.Store.YES))
                        add(StringField("id", "p0", Field.Store.YES))
                    },
                ),
            )
            w.addDocuments(
                listOf(
                    Document().apply {
                        add(StringField("type", "child", Field.Store.NO))
                        add(TextField("body", "alpha", Field.Store.NO))
                        add(SortedDocValuesField("label", BytesRef("middle")))
                        add(SortedNumericDocValuesField("price", 20L))
                        add(SortedNumericDocValuesField("weight", NumericUtils.doubleToSortableLong(2.0)))
                    },
                    Document().apply {
                        add(StringField("type", "parent", Field.Store.YES))
                        add(StringField("id", "p1", Field.Store.YES))
                    },
                ),
            )
            w.commit()
        }

        DirectoryReader.open(luceneDir).use { lr ->
            Lucene10IndexReader.open(copy(luceneDir)).asStoreReader().use { kr ->
                val ls = LuceneSearcher(lr)
                val ks = IndexSearcher(kr)

                // Single-clause BooleanQuery rewrites to TermQuery in both Lucene and Kucene.
                val lInnerChild = LuceneBoolean.Builder().add(LuceneTermQuery(Term("body", "alpha")), LuceneClause.Occur.SHOULD).build()
                val lInnerParent = LuceneBoolean.Builder().add(LuceneTermQuery(Term("id", "p0")), LuceneClause.Occur.SHOULD).build()
                val lParents = LuceneQueryBitSetProducer(LuceneTermQuery(Term("type", "parent")))
                val lChildren = LuceneQueryBitSetProducer(LuceneTermQuery(Term("type", "child")))

                val kInnerChild = BooleanQuery(listOf(BooleanClause(TermQuery("body", "alpha"), Occur.Should)))
                val kInnerParent = BooleanQuery(listOf(BooleanClause(TermQuery("id", "p0"), Occur.Should)))
                val kParents = TermQuery("type", "parent")
                val kChildren = TermQuery("type", "child")

                val lQueries: List<LuceneQuery> = listOf(
                    LuceneToParent(lInnerChild, lParents, LuceneJoinScoreMode.Max),
                    LuceneToChild(lInnerParent, lParents),
                    LuceneParentChildren(lParents, lInnerChild, 2),
                    LuceneParentsChildren(lParents, lInnerParent, lInnerChild, 3),
                )
                val kQueries: List<Query> = listOf(
                    ToParentBlockJoinQuery(kInnerChild, kParents, JoinScoreMode.Max),
                    ToChildBlockJoinQuery(kInnerParent, kParents),
                    ParentChildrenBlockJoinQuery(kParents, kInnerChild, 2),
                    ParentsChildrenBlockJoinQuery(kParents, kInnerParent, kInnerChild, 3),
                )

                val lVisited = ArrayList<LuceneQuery>()
                val kVisited = ArrayList<Query>()
                for ((lq, kq) in lQueries.zip(kQueries)) {
                    val lRew = lq.rewrite(ls)
                    val kRew = kq.rewrite(ks)
                    lRew.visit(object : LuceneVisitor() {
                        override fun visitLeaf(query: LuceneQuery) {
                            lVisited += query
                        }
                    })
                    kRew.visit(object : QueryVisitor() {
                        override fun visitLeaf(query: Query) {
                            kVisited += query
                        }
                    })
                    assertEquals(
                        ls.search(lRew, 10).scoreDocs.map { it.doc },
                        ks.search(kRew, 10).scoreDocs.map { it.docId },
                    )
                }
                assertEquals(4, lVisited.size)
                assertEquals(4, kVisited.size)

                // ToParentBlockJoinSortField.getComparator parity for Long, Double, and String
                val lCtx = lr.leaves().single()
                val kCtx = kr.leaves().single()
                val pDocs = listOf(2, 4)

                val lLongComp = LuceneBlockJoinSortField("price", LuceneSortField.Type.LONG, false, lParents, lChildren)
                    .getComparator(2, LucenePruning.NONE)
                val kLongComp = ToParentBlockJoinSortField("price", BlockJoinSortType.Long, kParents, kChildren)
                    .getComparator(2, Pruning.NONE)
                @Suppress("UNCHECKED_CAST")
                val kLongTyped = kLongComp as FieldComparator<Long>
                val lLongLeaf = lLongComp.getLeafComparator(lCtx)
                val kLongLeaf = kLongTyped.getLeafComparator(kCtx)
                for ((slot, doc) in pDocs.withIndex()) {
                    lLongLeaf.copy(slot, doc)
                    kLongLeaf.copy(slot, doc)
                    assertEquals(lLongComp.value(slot), kLongTyped.value(slot))
                }
                assertEquals(lLongComp.compare(0, 1).coerceIn(-1, 1), kLongTyped.compare(0, 1).coerceIn(-1, 1))

                val lDblComp = LuceneBlockJoinSortField("weight", LuceneSortField.Type.DOUBLE, false, lParents, lChildren)
                    .getComparator(2, LucenePruning.NONE)
                val kDblComp = ToParentBlockJoinSortField("weight", BlockJoinSortType.Double, kParents, kChildren)
                    .getComparator(2, Pruning.NONE)
                @Suppress("UNCHECKED_CAST")
                val kDblTyped = kDblComp as FieldComparator<Double>
                val lDblLeaf = lDblComp.getLeafComparator(lCtx)
                val kDblLeaf = kDblTyped.getLeafComparator(kCtx)
                for ((slot, doc) in pDocs.withIndex()) {
                    lDblLeaf.copy(slot, doc)
                    kDblLeaf.copy(slot, doc)
                    assertEquals(lDblComp.value(slot), kDblTyped.value(slot))
                }
                assertTrue(kDblTyped.compare(0, 1) < 0)

                val lStrComp = LuceneBlockJoinSortField("label", LuceneSortField.Type.STRING, false, lParents, lChildren)
                    .getComparator(2, LucenePruning.NONE)
                val kStrComp = ToParentBlockJoinSortField("label", BlockJoinSortType.String, kParents, kChildren)
                    .getComparator(2, Pruning.NONE)
                @Suppress("UNCHECKED_CAST")
                val kStrTyped = kStrComp as FieldComparator<String?>
                val lStrLeaf = lStrComp.getLeafComparator(lCtx)
                val kStrLeaf = kStrTyped.getLeafComparator(kCtx)
                for ((slot, doc) in pDocs.withIndex()) {
                    lStrLeaf.copy(slot, doc)
                    kStrLeaf.copy(slot, doc)
                    assertEquals((lStrComp.value(slot) as? BytesRef)?.utf8ToString(), kStrTyped.value(slot))
                }
                assertEquals(lStrComp.compare(0, 1).coerceIn(-1, 1), kStrTyped.compare(0, 1).coerceIn(-1, 1))
            }
        }
    }
}
