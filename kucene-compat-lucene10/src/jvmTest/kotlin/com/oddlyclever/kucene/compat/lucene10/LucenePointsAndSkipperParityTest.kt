package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesSkipper
import com.oddlyclever.kucene.store.index.PointIntersectVisitor
import com.oddlyclever.kucene.store.index.PointRelation
import com.oddlyclever.kucene.store.index.PointValues
import org.apache.lucene.document.Document
import org.apache.lucene.document.IntPoint
import org.apache.lucene.document.LongPoint
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.DocValuesSkipper as LuceneDocValuesSkipper
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.PointValues as LucenePointValues
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.NumericUtils
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** `LeafReader.pointValues` and `LeafReader.docValuesSkipper` read Lucene-written segments as Lucene 10.6 does. */
class LucenePointsAndSkipperParityTest {
    @Test
    fun pointsAndSkipIndexMatchLucene() {
        val random = Random(11)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(9000).setMergePolicy(org.apache.lucene.index.NoMergePolicy.INSTANCE)).use { w ->
            repeat(20_000) { i ->
                w.addDocument(Document().apply {
                    add(LongPoint("lp", random.nextLong(-1_000_000, 1_000_000)))
                    if (i % 2 == 0) add(LongPoint("lp", random.nextLong(-5, 5)))
                    add(IntPoint("ip2", random.nextInt(-100, 100), random.nextInt(0, 1000)))
                    if (i % 7 != 0) add(NumericDocValuesField.indexedField("k", (i / 50).toLong() + random.nextLong(0, 3)))
                    repeat(random.nextInt(3)) { add(SortedNumericDocValuesField.indexedField("sk", random.nextLong(-1000, 1000))) }
                })
            }
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                for (f in listOf("lp", "ip2")) {
                    assertEquals(LucenePointValues.size(lr, f), PointValues.size(kr, f))
                    assertEquals(LucenePointValues.getDocCount(lr, f), PointValues.getDocCount(kr, f))
                    assertContentEquals(LucenePointValues.getMinPackedValue(lr, f), PointValues.getMinPackedValue(kr, f))
                    assertContentEquals(LucenePointValues.getMaxPackedValue(lr, f), PointValues.getMaxPackedValue(kr, f))
                }
                val lo = ByteArray(8).also { NumericUtils.longToSortableBytes(-3, it, 0) }
                val hi = ByteArray(8).also { NumericUtils.longToSortableBytes(400_000, it, 0) }
                for ((li, lctx) in lr.leaves().withIndex()) {
                    val lp = lctx.reader().getPointValues("lp")
                    val kp = kr.leaves()[li].reader.pointValues("lp")!!
                    assertEquals(lp.size(), kp.size()); assertEquals(lp.docCount, kp.docCount)
                    val lv = object : LucenePointValues.IntersectVisitor {
                        override fun visit(docID: Int) {}
                        override fun visit(docID: Int, packedValue: ByteArray) {}
                        override fun compare(min: ByteArray, max: ByteArray): LucenePointValues.Relation = relation(min, max, lo, hi).let { LucenePointValues.Relation.valueOf(it) }
                    }
                    val kv = object : PointIntersectVisitor {
                        override fun visit(docId: Int) {}
                        override fun visit(docId: Int, packedValue: ByteArray) {}
                        override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray): PointRelation =
                            when (relation(minPackedValue, maxPackedValue, lo, hi)) {
                                "CELL_INSIDE_QUERY" -> PointRelation.CellInsideQuery
                                "CELL_OUTSIDE_QUERY" -> PointRelation.CellOutsideQuery
                                else -> PointRelation.CellCrossesQuery
                            }
                    }
                    assertEquals(lp.estimatePointCount(lv), kp.estimatePointCount(kv), "estimatePointCount leaf $li")
                    assertEquals(lp.estimateDocCount(lv), kp.estimateDocCount(kv), "estimateDocCount leaf $li")
                    for (bound in listOf(1L, 100L, 5000L, 1_000_000L)) {
                        assertEquals(
                            LucenePointValues.isEstimatedPointCountGreaterThanOrEqualTo(lv, lp.pointTree, bound),
                            PointValues.isEstimatedPointCountGreaterThanOrEqualTo(kv, kp.pointTree(), bound),
                        )
                    }
                }
                for (f in listOf("k", "sk")) {
                    assertEquals(LuceneDocValuesSkipper.globalMinValue(lr, f), DocValuesSkipper.globalMinValue(kr, f))
                    assertEquals(LuceneDocValuesSkipper.globalMaxValue(lr, f), DocValuesSkipper.globalMaxValue(kr, f))
                    assertEquals(LuceneDocValuesSkipper.globalDocCount(lr, f), DocValuesSkipper.globalDocCount(kr, f))
                    for ((li, lctx) in lr.leaves().withIndex()) {
                        val ls = lctx.reader().getDocValuesSkipper(f)
                        val ks = kr.leaves()[li].reader.docValuesSkipper(f)!!
                        assertEquals(ls.maxValueCount(), ks.maxValueCount())
                        assertEquals(ls.docCount(), ks.docCount()); assertEquals(ls.minValue(), ks.minValue()); assertEquals(ls.maxValue(), ks.maxValue())
                        var target = 0
                        while (true) {
                            ls.advance(target); ks.advance(target)
                            assertEquals(ls.numLevels(), ks.numLevels(), "$f leaf $li target $target levels")
                            for (lvl in 0 until ls.numLevels()) {
                                assertEquals(ls.minDocID(lvl), ks.minDocID(lvl)); assertEquals(ls.maxDocID(lvl), ks.maxDocID(lvl))
                                if (ls.minDocID(0) == DocIdSetIterator.NO_MORE_DOCS) continue
                                assertEquals(ls.minValue(lvl), ks.minValue(lvl)); assertEquals(ls.maxValue(lvl), ks.maxValue(lvl)); assertEquals(ls.docCount(lvl), ks.docCount(lvl))
                            }
                            if (ls.minDocID(0) == DocIdSetIterator.NO_MORE_DOCS) break
                            target = ls.maxDocID(0) + 1 + random.nextInt(3000)
                        }
                    }
                }
            }
        }
    }

    private fun relation(min: ByteArray, max: ByteArray, lo: ByteArray, hi: ByteArray): String {
        val outside = java.util.Arrays.compareUnsigned(max, lo) < 0 || java.util.Arrays.compareUnsigned(min, hi) > 0
        if (outside) return "CELL_OUTSIDE_QUERY"
        val inside = java.util.Arrays.compareUnsigned(min, lo) >= 0 && java.util.Arrays.compareUnsigned(max, hi) <= 0
        return if (inside) "CELL_INSIDE_QUERY" else "CELL_CROSSES_QUERY"
    }
}
