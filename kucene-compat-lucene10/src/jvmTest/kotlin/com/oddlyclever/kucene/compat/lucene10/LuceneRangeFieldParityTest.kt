package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.RangeEncoding
import com.oddlyclever.kucene.RangeFieldQuery
import com.oddlyclever.kucene.RangeRelation
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleRange
import org.apache.lucene.document.FloatRange
import org.apache.lucene.document.IntRange
import org.apache.lucene.document.LongRange
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.Query as LQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneRangeFieldParityTest {
    private fun lucene(r: RangeRelation, intersects: () -> LQuery, within: () -> LQuery, contains: () -> LQuery, crosses: () -> LQuery) = when (r) {
        RangeRelation.Intersects -> intersects()
        RangeRelation.Within -> within()
        RangeRelation.Contains -> contains()
        RangeRelation.Crosses -> crosses()
    }

    @Test
    fun rangeQueriesMatchLuceneOnBothWriters() {
        val random = Random(81)
        data class Doc(val l: Pair<LongArray, LongArray>, val i: Pair<IntArray, IntArray>, val d: Pair<DoubleArray, DoubleArray>, val f: Pair<FloatArray, FloatArray>)
        val docs = List(300) {
            val l0 = LongArray(2) { random.nextLong(-1000, 1000) }
            val i0 = IntArray(1) { random.nextInt(-1000, 1000) }
            val d0 = DoubleArray(3) { random.nextDouble(-100.0, 100.0) }
            val f0 = FloatArray(2) { random.nextFloat() * 200 - 100 }
            Doc(
                l0 to LongArray(2) { l0[it] + random.nextLong(0, 400) },
                i0 to IntArray(1) { i0[it] + random.nextInt(0, 400) },
                d0 to DoubleArray(3) { d0[it] + random.nextDouble(0.0, 60.0) },
                f0 to FloatArray(2) { f0[it] + random.nextFloat() * 60 },
            )
        }
        val luceneDir = ByteBuffersDirectory()
        IndexWriter(luceneDir, IndexWriterConfig().setMaxBufferedDocs(80)).use { w ->
            for (d in docs) w.addDocument(Document().apply {
                add(LongRange("l", d.l.first, d.l.second))
                add(IntRange("i", d.i.first, d.i.second))
                add(DoubleRange("d", d.d.first, d.d.second))
                add(FloatRange("f", d.f.first, d.f.second))
            })
            w.commit()
        }
        val kuceneDir = ByteArrayDirectory()
        Lucene10IndexWriter(kuceneDir, Lucene10IndexWriterConfig(maxBufferedDocs = 80)).use { w ->
            for (d in docs) w.addDocument(Lucene10Document(listOf(
                IndexableField.Point("l", RangeEncoding.longs(d.l.first, d.l.second), 4, 8),
                IndexableField.Point("i", RangeEncoding.ints(d.i.first, d.i.second), 2, 4),
                IndexableField.Point("d", RangeEncoding.doubles(d.d.first, d.d.second), 6, 8),
                IndexableField.Point("f", RangeEncoding.floats(d.f.first, d.f.second), 4, 4),
            )))
            w.commit()
        }
        val kuceneAsLucene = ByteBuffersDirectory()
        for (name in kuceneDir.listAll()) {
            if (name == "write.lock") continue
            val bytes = kuceneDir.openInput(name).use { i -> ByteArray(i.length.toInt()).also { i.readBytes(it, 0, it.size) } }
            kuceneAsLucene.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        CheckIndex(kuceneAsLucene).use { assertTrue(it.checkIndex().clean) }
        val luceneCopy = ByteArrayDirectory()
        for (name in luceneDir.listAll()) luceneDir.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            luceneCopy.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val qlMin = longArrayOf(-200, -100); val qlMax = longArrayOf(300, 500)
        val qiMin = intArrayOf(-100); val qiMax = intArrayOf(200)
        val qdMin = doubleArrayOf(-30.0, -40.0, -20.0); val qdMax = doubleArrayOf(40.0, 50.0, 60.0)
        val qfMin = floatArrayOf(-20f, -30f); val qfMax = floatArrayOf(25f, 35f)
        for ((ours, theirs) in listOf(luceneCopy to luceneDir, kuceneDir to kuceneAsLucene)) {
            DirectoryReader.open(theirs).use { lr ->
                val ls = LuceneSearcher(lr)
                Lucene10IndexReader.open(ours).asStoreReader().use { reader ->
                    val ks = IndexSearcher(reader)
                    for (r in RangeRelation.entries) {
                        val cases = listOf(
                            RangeFieldQuery.longs("l", qlMin, qlMax, r) to lucene(r, { LongRange.newIntersectsQuery("l", qlMin, qlMax) }, { LongRange.newWithinQuery("l", qlMin, qlMax) }, { LongRange.newContainsQuery("l", qlMin, qlMax) }, { LongRange.newCrossesQuery("l", qlMin, qlMax) }),
                            RangeFieldQuery.ints("i", qiMin, qiMax, r) to lucene(r, { IntRange.newIntersectsQuery("i", qiMin, qiMax) }, { IntRange.newWithinQuery("i", qiMin, qiMax) }, { IntRange.newContainsQuery("i", qiMin, qiMax) }, { IntRange.newCrossesQuery("i", qiMin, qiMax) }),
                            RangeFieldQuery.doubles("d", qdMin, qdMax, r) to lucene(r, { DoubleRange.newIntersectsQuery("d", qdMin, qdMax) }, { DoubleRange.newWithinQuery("d", qdMin, qdMax) }, { DoubleRange.newContainsQuery("d", qdMin, qdMax) }, { DoubleRange.newCrossesQuery("d", qdMin, qdMax) }),
                            RangeFieldQuery.floats("f", qfMin, qfMax, r) to lucene(r, { FloatRange.newIntersectsQuery("f", qfMin, qfMax) }, { FloatRange.newWithinQuery("f", qfMin, qfMax) }, { FloatRange.newContainsQuery("f", qfMin, qfMax) }, { FloatRange.newCrossesQuery("f", qfMin, qfMax) }),
                        )
                        for ((kq, lq) in cases) {
                            val expected = ls.search(lq, 1000).scoreDocs.associate { it.doc to it.score }
                            val got = ks.search(kq, 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                            assertEquals(expected, got, "$lq")
                        }
                    }
                }
            }
        }
    }
}
