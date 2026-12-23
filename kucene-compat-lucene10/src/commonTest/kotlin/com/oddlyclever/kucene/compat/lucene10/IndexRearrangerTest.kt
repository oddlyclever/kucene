package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.compat.lucene.IndexSortField
import com.oddlyclever.kucene.compat.lucene.SortType
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.FixedBitSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IndexRearrangerTest {

    private fun ordConfig(): Lucene10IndexWriterConfig = Lucene10IndexWriterConfig(
        indexSort = listOf(IndexSortField.Basic("ord", SortType.Int)),
    )

    private fun buildOrdSampleIndex(dir: ByteArrayDirectory) {
        // Mirrors Apache Lucene's TestIndexRearranger: 3 segments of 2 docs each, odd ords deleted. No merges, or
        // TieredMergePolicy would merge the half-deleted segments away.
        Lucene10IndexWriter(dir, ordConfig().copy(mergePolicy = NoMergePolicy.INSTANCE)).use { w ->
            for (i in 0 until 6) {
                val fields = ArrayList<IndexableField>()
                fields += IndexableField.DocValue.numeric("ord", i.toLong())
                fields += IndexableField.DocValue.binary("key", "k$i".encodeToByteArray())
                fields += IndexableField.Stored("key", StoredValue.Text("k$i"))
                if (i % 2 == 1) {
                    fields += IndexableField.Indexed.keyword("delete", "yes")
                }
                w.addDocument(Lucene10Document(fields))
                if (i % 2 == 1) {
                    w.flush()
                    w.deleteDocuments(Term("delete", "yes"))
                    w.commit()
                }
            }
        }
    }

    private fun ordSelector(targets: Set<Long>): IndexRearranger.DocumentSelector =
        IndexRearranger.DocumentSelector { reader ->
            val ndv = reader.numericDocValues("ord")
            val bits = FixedBitSet(reader.maxDoc)
            if (ndv != null) {
                for (docId in 0 until reader.maxDoc) {
                    if (ndv.advanceExact(docId) && ndv.longValue() in targets) {
                        bits.set(docId)
                    }
                }
            }
            bits
        }

    @Test
    fun liveDeleteCombinations() {
        val input = ByteArrayDirectory()
        buildOrdSampleIndex(input)
        val output = ByteArrayDirectory()

        IndexRearranger(
            input = input,
            output = output,
            config = ordConfig(),
            segmentSelectors = listOf(
                ordSelector(setOf(0L, 2L)),
                ordSelector(setOf(3L, 5L)),
            ),
            deletedDocsSelector = ordSelector(setOf(1L, 2L, 4L, 5L)),
        ).execute()

        Lucene10IndexReader.open(output).use { reader ->
            assertEquals(2, reader.segments.size)

            val leaf0 = Lucene10LeafReader(reader.segments[0])
            assertEquals(1, leaf0.numDocs)
            assertEquals(2, leaf0.maxDoc)
            val live0 = assertNotNull(leaf0.liveDocs)
            val ord0 = assertNotNull(leaf0.numericDocValues("ord"))
            assertTrue(ord0.advanceExact(0))
            assertTrue(live0.get(0))
            assertEquals(0L, ord0.longValue())
            assertTrue(ord0.advanceExact(1))
            assertFalse(live0.get(1))
            assertEquals(2L, ord0.longValue())

            val leaf1 = Lucene10LeafReader(reader.segments[1])
            assertEquals(1, leaf1.numDocs)
            assertEquals(2, leaf1.maxDoc)
            val live1 = assertNotNull(leaf1.liveDocs)
            val ord1 = assertNotNull(leaf1.numericDocValues("ord"))
            assertTrue(ord1.advanceExact(0))
            assertTrue(live1.get(0))
            assertEquals(3L, ord1.longValue())
            assertTrue(ord1.advanceExact(1))
            assertFalse(live1.get(1))
            assertEquals(5L, ord1.longValue())
        }
    }

    @Test
    fun deleteEverythingDropsAllDeletedSegment() {
        val input = ByteArrayDirectory()
        buildOrdSampleIndex(input)
        val output = ByteArrayDirectory()

        val selector = ordSelector(setOf(0L, 2L))
        IndexRearranger(
            input = input,
            output = output,
            config = ordConfig(),
            segmentSelectors = listOf(selector),
            deletedDocsSelector = selector,
        ).execute()

        Lucene10IndexReader.open(output).use { reader ->
            assertEquals(0, reader.segments.size)
            assertEquals(0, reader.numDocs)
        }
    }

    @Test
    fun deleteNothingKeepsAllSelectedDocsLive() {
        val input = ByteArrayDirectory()
        buildOrdSampleIndex(input)
        val output = ByteArrayDirectory()

        IndexRearranger(
            input = input,
            output = output,
            config = ordConfig(),
            segmentSelectors = listOf(
                ordSelector(setOf(0L, 2L)),
                ordSelector(setOf(3L, 5L)),
            ),
        ).execute()

        Lucene10IndexReader.open(output).use { reader ->
            assertEquals(2, reader.segments.size)

            val leaf0 = Lucene10LeafReader(reader.segments[0])
            assertEquals(2, leaf0.numDocs)
            assertEquals(2, leaf0.maxDoc)
            assertNull(leaf0.liveDocs)
            val ord0 = assertNotNull(leaf0.numericDocValues("ord"))
            assertTrue(ord0.advanceExact(0))
            assertEquals(0L, ord0.longValue())
            assertTrue(ord0.advanceExact(1))
            assertEquals(2L, ord0.longValue())

            val leaf1 = Lucene10LeafReader(reader.segments[1])
            assertEquals(2, leaf1.numDocs)
            assertEquals(2, leaf1.maxDoc)
            assertNull(leaf1.liveDocs)
            val ord1 = assertNotNull(leaf1.numericDocValues("ord"))
            assertTrue(ord1.advanceExact(0))
            assertEquals(3L, ord1.longValue())
            assertTrue(ord1.advanceExact(1))
            assertEquals(5L, ord1.longValue())
        }
    }

    @Test
    fun binaryDocValueSelectorReproducesIndexGeometry() {
        fun addDoc(w: Lucene10IndexWriter, key: String, topic: String) {
            w.addDocument(
                Lucene10Document(
                    listOf(
                        IndexableField.Indexed.keyword("id", key),
                        IndexableField.Indexed("body", listOf(TokenOccurrence(topic.encodeToByteArray(), 0))),
                        IndexableField.Stored("id", StoredValue.Text(key)),
                        IndexableField.DocValue.binary("pk", key.encodeToByteArray()),
                    ),
                ),
            )
        }

        // Shape index: 3 segments with specific key sets and deletes in seg0 & seg2.
        val shapeDir = ByteArrayDirectory()
        Lucene10IndexWriter(shapeDir, Lucene10IndexWriterConfig(mergePolicy = NoMergePolicy.INSTANCE)).use { w ->
            addDoc(w, "doc-a", "search")
            addDoc(w, "doc-b", "search")
            w.commit()
            addDoc(w, "doc-c", "lucene")
            addDoc(w, "doc-d", "search")
            w.commit()
            addDoc(w, "doc-e", "kucene")
            addDoc(w, "doc-f", "search")
            w.commit()
            w.deleteDocuments(Term("id", "doc-b"), Term("id", "doc-e"))
            w.commit()
        }

        // Unshaped source index: 1 segment with reverse document insertion order and no deletes.
        val inputDir = ByteArrayDirectory()
        Lucene10IndexWriter(inputDir).use { w ->
            for (k in listOf("doc-f", "doc-e", "doc-d", "doc-c", "doc-b", "doc-a")) {
                val topic = when (k) {
                    "doc-c" -> "lucene"
                    "doc-e" -> "kucene"
                    else -> "search"
                }
                addDoc(w, k, topic)
            }
            w.commit()
        }

        val liveSelectors = BinaryDocValueSelector.createLiveSelectorsFromIndex("pk", shapeDir)
        val deleteSelector = BinaryDocValueSelector.createDeleteSelectorFromIndex("pk", shapeDir)
        val outputDir = ByteArrayDirectory()

        IndexRearranger(
            input = inputDir,
            output = outputDir,
            config = Lucene10IndexWriterConfig(),
            segmentSelectors = liveSelectors,
            deletedDocsSelector = deleteSelector,
        ).execute()

        Lucene10IndexReader.open(outputDir).use { rearranged ->
            assertEquals(3, rearranged.segments.size)
            assertEquals(4, rearranged.numDocs)

            fun leafKeys(segIdx: Int): Pair<List<String>, List<String>> {
                val leaf = Lucene10LeafReader(rearranged.segments[segIdx])
                val all = ArrayList<String>()
                val liveOnly = ArrayList<String>()
                val live = leaf.liveDocs
                val dv = assertNotNull(leaf.binaryDocValues("pk"))
                for (d in 0 until leaf.maxDoc) {
                    assertTrue(dv.advanceExact(d))
                    val k = dv.binaryValue().decodeToString()
                    all += k
                    if (live == null || live.get(d)) liveOnly += k
                }
                return all.sorted() to liveOnly.sorted()
            }

            assertEquals(listOf("doc-a", "doc-b") to listOf("doc-a"), leafKeys(0))
            assertEquals(listOf("doc-c", "doc-d") to listOf("doc-c", "doc-d"), leafKeys(1))
            assertEquals(listOf("doc-e", "doc-f") to listOf("doc-f"), leafKeys(2))

            val searcher = IndexSearcher(rearranged.asStoreReader())
            assertEquals(4, searcher.count(MatchAllDocsQuery))
            assertEquals(3, searcher.count(TermQuery("body", "search")))
        }
    }

    @Test
    fun manySelectorsDoNotTriggerAutoMerge() {
        val input = ByteArrayDirectory()
        Lucene10IndexWriter(input).use { w ->
            for (i in 0 until 12) {
                w.addDocument(
                    Lucene10Document(
                        listOf(
                            IndexableField.DocValue.numeric("ord", i.toLong()),
                            IndexableField.DocValue.binary("pk", "k$i".encodeToByteArray()),
                        ),
                    ),
                )
            }
            w.commit()
        }

        val selectors = (0 until 12).map { i ->
            BinaryDocValueSelector("pk", listOf("k$i".encodeToByteArray()))
        }
        val output = ByteArrayDirectory()
        // The rearranger never merges, so 12 selectors give 12 segments.
        IndexRearranger(input, output, Lucene10IndexWriterConfig(), selectors).execute()

        Lucene10IndexReader.open(output).use { reader ->
            assertEquals(12, reader.segments.size)
            assertEquals(12, reader.numDocs)
        }
    }

    @Test
    fun overlappingSelectorsAndMissingKeyThrowIllegalState() {
        val input = ByteArrayDirectory()
        Lucene10IndexWriter(input).use { w ->
            w.addDocument(Lucene10Document(listOf(IndexableField.DocValue.numeric("ord", 0L))))
            w.commit()
        }

        val dupSelector = ordSelector(setOf(0L))
        assertFailsWith<IllegalStateException> {
            IndexRearranger(
                input = input,
                output = ByteArrayDirectory(),
                config = ordConfig(),
                segmentSelectors = listOf(dupSelector, dupSelector),
            ).execute()
        }

        assertFailsWith<IllegalStateException> {
            BinaryDocValueSelector.createLiveSelectorsFromIndex("missing_pk", input)
        }
    }
}
