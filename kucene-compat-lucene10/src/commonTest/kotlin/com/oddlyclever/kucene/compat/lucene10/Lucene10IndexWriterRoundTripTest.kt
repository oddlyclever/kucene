package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.DocValuesField
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/** Runs the writer end to end on every target: flush, merge, delete, commit, reopen. */
class Lucene10IndexWriterRoundTripTest {
    private fun doc(i: Int) = Lucene10Document(listOf(
        IndexableField.Indexed.keyword("id", "$i"),
        IndexableField.Indexed("body", listOf(TokenOccurrence("w${i % 4}".encodeToByteArray(), 0), TokenOccurrence("all".encodeToByteArray(), 1))),
        IndexableField.Stored("id", StoredValue.Text("$i")),
        IndexableField.DocValue.numeric("rank", i.toLong()),
        IndexableField.Vector("v", floatArrayOf((i % 17).toFloat(), (i % 5).toFloat())),
    ))

    @Test
    fun writesMergesDeletesAndReopens() {
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 20, mergePolicy = TieredMergePolicy().setSegmentsPerTier(2.toDouble()))).use { w ->
            for (i in 0 until 300) w.addDocument(doc(i))
            for (i in 0 until 300 step 10) w.deleteDocuments(Term("id", "$i"))
            w.commit()
            w.forceMerge(1)
            w.commit()
        }
        Lucene10IndexReader.open(dir).use { r ->
            assertEquals(270, r.numDocs)
            assertEquals(1, r.segments.size)
            assertEquals(270, r.termQuery("body", "all".encodeToByteArray(), n = 1000).size)
            // Merges combine segments by size, not by age, so document order is not insertion order.
            val seg = r.segments.single()
            val ids = (0 until seg.maxDoc).map { (seg.document(it).first().value as StoredValue.Text).value.toInt() }
            assertEquals((0 until 300).filter { it % 10 != 0 }.toSet(), ids.toSet())
            val rank = seg.docValues("rank") as DocValuesField.Numeric
            assertEquals(ids.map { it.toLong() }, rank.values.toList())
        }
        val segment = com.oddlyclever.kucene.compat.lucene.SegmentInfos.readLatestCommit(dir, Lucene104Codec.segmentInfoReader).segments.single().info
        // TieredMergePolicy, like Lucene's, leaves a merged segment above 10% of the index out of a compound file.
        kotlin.test.assertFalse(segment.isCompoundFile)
        dir.let {
            val graph = com.oddlyclever.kucene.compat.lucene.Lucene99HnswVectorsFormat.read(it, segment, Lucene104Codec.VECTORS_SUFFIX).values.single()!!
            assertEquals(270, graph.nodesByLevel[0].size)
            kotlin.test.assertTrue(graph.neighbors[0].all { n -> n.isNotEmpty() })
        }
    }
}
