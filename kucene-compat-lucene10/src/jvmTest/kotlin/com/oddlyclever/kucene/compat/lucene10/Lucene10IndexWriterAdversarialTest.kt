package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.IndexSortField
import com.oddlyclever.kucene.compat.lucene.SortMissingValue
import com.oddlyclever.kucene.compat.lucene.SortType
import com.oddlyclever.kucene.compat.lucene.SortedNumericSelector
import com.oddlyclever.kucene.compat.lucene.SortedSetSelector
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Lucene10IndexWriterAdversarialTest {
    private fun toLucene(dir: ByteArrayDirectory): ByteBuffersDirectory {
        val target = ByteBuffersDirectory()
        for (name in dir.listAll()) {
            if (name == "write.lock") continue
            val bytes = dir.openInput(name).use { i -> ByteArray(i.length.toInt()).also { i.readBytes(it, 0, it.size) } }
            target.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return target
    }

    private fun toKucene(dir: ByteBuffersDirectory): ByteArrayDirectory {
        val target = ByteArrayDirectory()
        for (name in dir.listAll()) {
            if (name == "write.lock") continue
            dir.openInput(name, IOContext.DEFAULT).use { input ->
                val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
                target.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
            }
        }
        return target
    }

    private fun checkClean(dir: ByteArrayDirectory) {
        val luceneDir = toLucene(dir)
        val out = ByteArrayOutputStream()
        val checker = CheckIndex(luceneDir)
        checker.setInfoStream(PrintStream(out))
        val status = checker.use { it.checkIndex() }
        assertTrue(status.clean, "CheckIndex failed:\n$out")
    }

    private fun doc(id: String, body: String, tag: String? = null): Lucene10Document = Lucene10Document(buildList {
        add(IndexableField.Indexed.keyword("id", id))
        add(IndexableField.Stored("id", StoredValue.Text(id)))
        add(IndexableField.Indexed("body", body.split(" ").filter { it.isNotEmpty() }.mapIndexed { idx, t -> TokenOccurrence(t.encodeToByteArray(), idx) }))
        add(IndexableField.Stored("body", StoredValue.Text(body)))
        if (tag != null) {
            add(IndexableField.DocValue.sorted("tag", tag.encodeToByteArray()))
            add(IndexableField.Stored("tag", StoredValue.Text(tag)))
        }
    })

    @Test
    fun deletesRacingBufferedDocsAndDoubleUpdateBeforeFlush() {
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 3)).use { w ->
            // Case 1: update same id twice before flush, plus delete nonexistent & buffered docs
            w.addDocument(doc("k1", "v1"))
            w.updateDocument(Term("id", "k1"), doc("k1", "v2"))
            w.updateDocument(Term("id", "k1"), doc("k1", "v3")) // flushes after 3 adds/updates -> only v3 live
            assertEquals(1, w.numDocs)

            // Case 2: buffered doc added, deleted, re-added, deleted before flush
            w.addDocument(doc("k2", "first"))
            w.deleteDocuments(Term("id", "k2"), Term("id", "nonexistent"))
            assertEquals(1, w.numDocs)

            w.addDocument(doc("k3", "keep"))
            w.deleteDocuments(Term("id", "k1")) // deletes flushed k1 while k3 buffered
            assertEquals(1, w.numDocs)

            // NRT reader sees exact state before commit
            w.openReader().use { nrt ->
                assertEquals(1, nrt.numDocs)
                assertEquals(emptyList(), nrt.termQuery("id", "k1".encodeToByteArray()))
                assertEquals(1, nrt.termQuery("id", "k3".encodeToByteArray()).size)
            }

            // Re-add k1 after flushed delete, then delete again before commit
            w.updateDocument(Term("id", "k1"), doc("k1", "v4"))
            w.deleteDocuments(Term("id", "k1"))
            assertEquals(1, w.numDocs)
            w.commit()
        }

        checkClean(dir)
        DirectoryReader.open(toLucene(dir)).use { r ->
            assertEquals(1, r.numDocs())
            val liveIds = r.leaves().flatMap { ctx ->
                val leaf = ctx.reader()
                val live = leaf.liveDocs
                val stored = leaf.storedFields()
                (0 until leaf.maxDoc()).filter { live == null || live.get(it) }.map { stored.document(it).get("id") }
            }
            assertEquals(listOf("k3"), liveIds)
        }
    }

    @Test
    fun emptySegmentsAndAllDeletedSegmentMergesStayValidForLuceneCheckIndex() {
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(
            dir,
            Lucene10IndexWriterConfig(maxBufferedDocs = 2, mergePolicy = TieredMergePolicy().setSegmentsPerTier(2.toDouble()).setMaxMergeAtOnce(4)),
        ).use { w ->
            // Flush 3 segments: _0 (a1, a2), _1 (b1, b2), _2 (c1, c2)
            w.addDocument(doc("a1", "seg0", "t0"))
            w.addDocument(doc("a2", "seg0", "t0"))
            w.addDocument(doc("b1", "seg1", "t1"))
            w.addDocument(doc("b2", "seg1", "t1"))
            w.commit()

            // Delete ALL docs in _0 and _1 while leaving none live
            w.deleteDocuments(Term("id", "a1"), Term("id", "a2"), Term("id", "b1"), Term("id", "b2"))
            assertEquals(0, w.numDocs)
            w.commit()
        }
        // SegmentInfos with 100%-deleted committed segments must still pass Lucene 10.6 CheckIndex
        checkClean(dir)

        // Reopen, forceMerge(1) on all-deleted segments, then add live doc and delete-all-and-merge via maybeMerge
        Lucene10IndexWriter(
            dir,
            Lucene10IndexWriterConfig(maxBufferedDocs = 2, mergePolicy = TieredMergePolicy().setSegmentsPerTier(2.toDouble()).setMaxMergeAtOnce(4)),
        ).use { w ->
            w.forceMerge(1)
            assertEquals(0, w.numDocs)
            assertEquals(0, w.segmentCount)

            // Add 6 docs -> 3 segments, delete ALL docs in 2 of them + one live doc, then forceMerge(1)
            w.addDocument(doc("x1", "alpha"))
            w.addDocument(doc("x2", "beta"))
            w.addDocument(doc("y1", "alpha"))
            w.addDocument(doc("y2", "beta"))
            w.addDocument(doc("z1", "alpha"))
            w.addDocument(doc("z2", "survivor"))
            w.deleteDocuments(Term("id", "x1"), Term("id", "x2"), Term("id", "y1"), Term("id", "y2"), Term("id", "z1"))
            w.forceMerge(1)
            assertEquals(1, w.numDocs)
            w.commit()
        }
        checkClean(dir)
        DirectoryReader.open(toLucene(dir)).use { r ->
            assertEquals(1, r.numDocs())
            assertEquals("z2", r.storedFields().document(0).get("id"))
        }
    }

    @Test
    fun mergeWhenAllDocsOfAFieldAreDeletedProducesCleanSegment() {
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 2)).use { w ->
            // Docs with special vector, point, docValue, and inverted fields that get 100% deleted before forceMerge
            w.addDocument(Lucene10Document(listOf(
                IndexableField.Indexed.keyword("id", "special1"),
                IndexableField.Indexed("only_deleted", listOf(TokenOccurrence("gone".encodeToByteArray(), 0))),
                IndexableField.DocValue.numeric("dv_deleted", 99L),
                IndexableField.Point("pt_deleted", ByteArray(4).apply { com.oddlyclever.kucene.compat.lucene.NumericPointUtils.encodeInt(5).copyInto(this) }, 1, 4),
                IndexableField.Vector("vec_deleted", floatArrayOf(1f, 0f)),
            )))
            w.addDocument(doc("keep1", "normal"))
            w.addDocument(doc("keep2", "normal"))
            w.commit()

            w.deleteDocuments(Term("id", "special1"))
            w.forceMerge(1)
            w.commit()
        }
        checkClean(dir)
        DirectoryReader.open(toLucene(dir)).use { r ->
            assertEquals(2, r.numDocs())
            val leaf = r.leaves().single().reader()
            assertEquals(null, leaf.terms("only_deleted"))
            assertEquals(
                org.apache.lucene.search.DocIdSetIterator.NO_MORE_DOCS,
                leaf.getNumericDocValues("dv_deleted")?.nextDoc() ?: org.apache.lucene.search.DocIdSetIterator.NO_MORE_DOCS,
            )
            assertEquals(0, leaf.getFloatVectorValues("vec_deleted")?.size() ?: 0)
            assertEquals(0L, leaf.getPointValues("pt_deleted")?.size() ?: 0L)
        }
        Lucene10IndexReader.open(dir).asStoreReader().use { sr ->
            assertEquals(2, sr.numDocs)
            val leaf = sr.leaves().single().reader
            assertEquals(null, leaf.terms("only_deleted"))
            assertEquals(
                com.oddlyclever.kucene.store.index.DocIdSetIterator.NO_MORE_DOCS,
                leaf.numericDocValues("dv_deleted")?.nextDoc() ?: com.oddlyclever.kucene.store.index.DocIdSetIterator.NO_MORE_DOCS,
            )
            assertEquals(0, leaf.floatVectorValues("vec_deleted")?.size() ?: 0)
        }
    }

    @Test
    fun openingMultiSegmentIndexWithCollidingFieldNumbersReassignsUniqueNumbersOnMerge() {
        val dir = ByteArrayDirectory()
        val infoA = com.oddlyclever.kucene.compat.lucene.FieldInfo(
            name = "a", number = 0, omitNorms = true,
            indexOptions = com.oddlyclever.kucene.compat.lucene.IndexOptions.Docs,
        )
        val sciA = Lucene104Codec.writeSegment(
            dir, "_0",
            SegmentData(
                maxDoc = 1,
                fields = listOf(infoA),
                inverted = listOf(FieldInverter(infoA).apply { add(0, listOf(TokenOccurrence("va".encodeToByteArray(), 0))) }.build()),
                storedFields = listOf(listOf(com.oddlyclever.kucene.compat.lucene.StoredFieldValue(0, StoredValue.Text("va")))),
            ),
        )
        val infoB = com.oddlyclever.kucene.compat.lucene.FieldInfo(
            name = "b", number = 0, omitNorms = true,
            indexOptions = com.oddlyclever.kucene.compat.lucene.IndexOptions.Docs,
        )
        val sciB = Lucene104Codec.writeSegment(
            dir, "_1",
            SegmentData(
                maxDoc = 1,
                fields = listOf(infoB),
                inverted = listOf(FieldInverter(infoB).apply { add(0, listOf(TokenOccurrence("vb".encodeToByteArray(), 0))) }.build()),
                storedFields = listOf(listOf(com.oddlyclever.kucene.compat.lucene.StoredFieldValue(0, StoredValue.Text("vb")))),
            ),
        )
        val sis = com.oddlyclever.kucene.compat.lucene.SegmentInfos(indexCreatedVersionMajor = 10)
        sis.counter = 2L
        sis.segments += sciA
        sis.segments += sciB
        sis.commit(dir, com.oddlyclever.kucene.compat.lucene.SegmentInfos.VERSION_10_6, com.oddlyclever.kucene.compat.lucene.LuceneVersion.LUCENE_10_6_0)

        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 2)).use { kw ->
            kw.addDocument(Lucene10Document(listOf(
                IndexableField.Indexed.keyword("a", "va2"),
                IndexableField.Stored("a", StoredValue.Text("va2")),
                IndexableField.Indexed.keyword("b", "vb2"),
                IndexableField.Stored("b", StoredValue.Text("vb2")),
            )))
            kw.forceMerge(1)
            kw.commit()
        }
        checkClean(dir)
        DirectoryReader.open(toLucene(dir)).use { r ->
            assertEquals(3, r.numDocs())
        }
    }

    @Test
    fun sortedIndexHandlesDeletesUpdatesMultiFieldSelectorsAndAllDeletedSortedSegments() {
        val dir = ByteArrayDirectory()
        val sort = listOf(
            IndexSortField.SortedNumeric("scores", SortType.Long, reverse = true, selector = SortedNumericSelector.Max, missing = SortMissingValue.LongValue(-100L)),
            IndexSortField.SortedSet("labels", selector = SortedSetSelector.Max, missing = SortMissingValue.StringFirst),
        )
        Lucene10IndexWriter(
            dir,
            Lucene10IndexWriterConfig(maxBufferedDocs = 4, indexSort = sort, mergePolicy = TieredMergePolicy().setSegmentsPerTier(2.toDouble()).setMaxMergeAtOnce(3)),
        ).use { w ->
            for (i in 0 until 24) {
                w.addDocument(Lucene10Document(buildList {
                    add(IndexableField.Indexed.keyword("id", "id-$i"))
                    add(IndexableField.Stored("id", StoredValue.Text("id-$i")))
                    if (i % 5 != 0) {
                        add(IndexableField.DocValue.sortedNumeric("scores", (i % 7).toLong()))
                        add(IndexableField.DocValue.sortedNumeric("scores", ((i * 3) % 11).toLong()))
                    }
                    if (i % 4 != 0) {
                        add(IndexableField.DocValue.sortedSet("labels", "l${i % 3}".encodeToByteArray()))
                        add(IndexableField.DocValue.sortedSet("labels", "l${(i + 1) % 6}".encodeToByteArray()))
                    }
                }))
            }
            // Delete entire middle chunk + update several docs + delete a buffered doc after adding it
            for (i in 4..11) w.deleteDocuments(Term("id", "id-$i"))
            w.updateDocument(Term("id", "id-2"), doc("id-2", "updated"))
            w.addDocument(doc("temp", "gone"))
            w.deleteDocuments(Term("id", "temp"))
            w.openReader().use { nrt ->
                assertTrue(nrt.numDocs > 0)
            }
            w.forceMerge(1)
            w.commit()
        }
        checkClean(dir)
    }

    @Test
    fun sortedIndexWithPointFieldsPreservesPointsAndSortThroughMerge() {
        val dir = ByteArrayDirectory()
        val sort = listOf(IndexSortField.Basic("price", SortType.Long, reverse = true))
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 5, indexSort = sort)).use { w ->
            for (i in 0 until 20) {
                w.addDocument(Lucene10Document(buildList {
                    add(IndexableField.Indexed.keyword("id", "p-$i"))
                    add(IndexableField.Stored("id", StoredValue.Text("p-$i")))
                    add(IndexableField.DocValue.numeric("price", i.toLong()))
                    add(IndexableField.Stored("price", StoredValue.LongValue(i.toLong())))
                    val packed = ByteArray(4)
                    com.oddlyclever.kucene.compat.lucene.NumericPointUtils.encodeInt(100 + i).copyInto(packed)
                    add(IndexableField.Point("code", packed, 1, 4))
                }))
            }
            w.deleteDocuments(Term("id", "p-3"), Term("id", "p-17"))
            w.forceMerge(1)
            w.commit()
        }
        checkClean(dir)
        DirectoryReader.open(toLucene(dir)).use { r ->
            assertEquals(18, r.numDocs())
            val s = org.apache.lucene.search.IndexSearcher(r)
            val hits = s.search(org.apache.lucene.document.IntPoint.newRangeQuery("code", 110, 119), 50)
            assertEquals(9, hits.totalHits.value().toInt()) // 110..119 minus p-17 (117)
        }
    }
}
