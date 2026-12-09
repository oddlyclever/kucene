package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.RangeEncoding
import com.oddlyclever.kucene.RangeFieldQuery
import com.oddlyclever.kucene.RangeRelation
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/** Range fields indexed and queried by kucene alone, on every target. */
class RangeFieldRoundTripTest {
    @Test
    fun matchesEachRelation() {
        val ranges = listOf(0L to 10L, 5L to 15L, 20L to 30L, -5L to 40L)
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir).use { w ->
            for ((lo, hi) in ranges) w.addDocument(Lucene10Document(listOf(IndexableField.Point("r", RangeEncoding.longs(longArrayOf(lo), longArrayOf(hi)), 2, 8))))
            w.commit()
        }
        Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
            val s = IndexSearcher(reader)
            fun docs(r: RangeRelation) = s.search(RangeFieldQuery.longs("r", longArrayOf(8), longArrayOf(25), r), 10).scoreDocs.map { it.docId }.toSet()
            assertEquals(setOf(0, 1, 2, 3), docs(RangeRelation.Intersects))
            assertEquals(emptySet(), docs(RangeRelation.Within))
            assertEquals(setOf(3), docs(RangeRelation.Contains))
            assertEquals(setOf(0, 1, 2, 3), docs(RangeRelation.Crosses))
            assertEquals(setOf(1), s.search(RangeFieldQuery.longs("r", longArrayOf(4), longArrayOf(16), RangeRelation.Within), 10).scoreDocs.map { it.docId }.toSet())
        }
    }
}
