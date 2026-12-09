package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.StoredValue
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PayloadAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexOptions as LuceneIndexOptions
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.PostingsEnum
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LuceneTermVectorsMergeTest {
    private data class TokSpec(
        val term: String,
        val posInc: Int,
        val startOffset: Int,
        val endOffset: Int,
        val payload: ByteArray?,
    )

    private class FixedTokenStream(private val tokens: List<TokSpec>) : TokenStream() {
        private val termAttr = addAttribute(CharTermAttribute::class.java)
        private val posAttr = addAttribute(PositionIncrementAttribute::class.java)
        private val offAttr = addAttribute(OffsetAttribute::class.java)
        private val payAttr = addAttribute(PayloadAttribute::class.java)
        private var idx = 0

        override fun incrementToken(): Boolean {
            if (idx >= tokens.size) return false
            clearAttributes()
            val tok = tokens[idx++]
            termAttr.setEmpty()!!.append(tok.term)
            posAttr.positionIncrement = tok.posInc
            offAttr.setOffset(tok.startOffset, tok.endOffset)
            payAttr.payload = tok.payload?.let { BytesRef(it) }
            return true
        }

        override fun reset() {
            idx = 0
        }
    }

    private fun tvType(positions: Boolean, offsets: Boolean, payloads: Boolean): FieldType =
        FieldType(TextField.TYPE_NOT_STORED).apply {
            setIndexOptions(LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS)
            setStoreTermVectors(true)
            setStoreTermVectorPositions(positions)
            setStoreTermVectorOffsets(offsets)
            setStoreTermVectorPayloads(payloads)
            freeze()
        }

    private data class ExpectedOccurrence(
        val position: Int,
        val startOffset: Int,
        val endOffset: Int,
        val payload: ByteArray?,
    )

    private data class ExpectedTv(
        val bodyTerms: Map<String, List<ExpectedOccurrence>>,
        val tagsTerms: List<String>,
    )

    private fun buildMultiSegmentTvCorpus(totalDocs: Int, maxBufferedDocs: Int): Pair<ByteBuffersDirectory, Map<String, ExpectedTv?>> {
        val bodyType = tvType(positions = true, offsets = true, payloads = true)
        val tagsType = tvType(positions = false, offsets = false, payloads = false)
        val expectedById = LinkedHashMap<String, ExpectedTv?>()
        val luceneDir = ByteBuffersDirectory()

        IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(maxBufferedDocs)).use { w ->
            for (i in 0 until totalDocs) {
                val id = "doc-$i"
                val doc = Document().apply {
                    add(StringField("id", id, Field.Store.YES))
                    if (i % 6 == 0) {
                        expectedById[id] = null
                    } else {
                        val p1 = byteArrayOf((i and 0x7F).toByte(), 0x11)
                        val p2 = byteArrayOf((i and 0x3F).toByte(), 0x22, 0x33)
                        add(
                            Field(
                                "body",
                                FixedTokenStream(
                                    listOf(
                                        TokSpec("alpha", 1, 0, 5, p1),
                                        TokSpec("gamma$i", 2, 6, 13, null),
                                        TokSpec("alpha", 3, 14, 19, p2),
                                    ),
                                ),
                                bodyType,
                            ),
                        )
                        add(
                            Field(
                                "tags",
                                FixedTokenStream(
                                    listOf(
                                        TokSpec("kmp", 1, 0, 3, null),
                                        TokSpec("t${i % 5}", 1, 4, 6, null),
                                    ),
                                ),
                                tagsType,
                            ),
                        )
                        expectedById[id] = ExpectedTv(
                            bodyTerms = mapOf(
                                "alpha" to listOf(
                                    ExpectedOccurrence(0, 0, 5, p1),
                                    ExpectedOccurrence(5, 14, 19, p2),
                                ),
                                "gamma$i" to listOf(
                                    ExpectedOccurrence(2, 6, 13, null),
                                ),
                            ),
                            tagsTerms = listOf("kmp", "t${i % 5}").sorted(),
                        )
                    }
                }
                w.addDocument(doc)
            }
            w.commit()
        }
        return luceneDir to expectedById
    }

    private fun verifyMergedTermVectors(
        luceneDir: ByteBuffersDirectory,
        expectedById: Map<String, ExpectedTv?>,
        label: String,
    ) {
        val checkOut = ByteArrayOutputStream()
        val status = CheckIndex(luceneDir).use { it.setInfoStream(PrintStream(checkOut)); it.checkIndex() }
        assertTrue(status.clean, "CheckIndex failed ($label):\n$checkOut")

        DirectoryReader.open(luceneDir).use { reader ->
            assertEquals(expectedById.size, reader.numDocs(), "$label numDocs")
            val stored = reader.storedFields()
            val vectors = reader.termVectors()
            val seenIds = HashSet<String>()

            for (docId in 0 until reader.maxDoc()) {
                val id = stored.document(docId).get("id")!!
                assertTrue(seenIds.add(id), "Duplicate id $id")
                val expected = expectedById.getValue(id)
                val fields = vectors.get(docId)
                if (expected == null) {
                    assertTrue(fields == null || fields.size() == 0, "Expected empty TVs for $id")
                    continue
                }
                assertNotNull(fields, "Missing TVs for $id")
                val bodyTerms = fields.terms("body")
                assertNotNull(bodyTerms, "Missing 'body' TV for $id")
                assertEquals(expected.bodyTerms.size.toLong(), bodyTerms.size(), "Term count mismatch for $id")

                val te = bodyTerms.iterator()
                while (true) {
                    val termBytes = te.next() ?: break
                    val term = termBytes.utf8ToString()
                    val expectedOccs = expected.bodyTerms.getValue(term)
                    val pe = te.postings(null, PostingsEnum.ALL.toInt())!!
                    assertEquals(0, pe.nextDoc())
                    assertEquals(expectedOccs.size, pe.freq(), "freq mismatch for $id/$term")
                    for (occ in expectedOccs) {
                        assertEquals(occ.position, pe.nextPosition(), "pos mismatch for $id/$term")
                        assertEquals(occ.startOffset, pe.startOffset(), "startOffset mismatch for $id/$term")
                        assertEquals(occ.endOffset, pe.endOffset(), "endOffset mismatch for $id/$term")
                        val actualPayload = pe.payload?.let { it.bytes.copyOfRange(it.offset, it.offset + it.length) }
                        assertContentEquals(occ.payload, actualPayload, "payload mismatch for $id/$term")
                    }
                }

                val tagTerms = fields.terms("tags")
                assertNotNull(tagTerms, "Missing 'tags' TV for $id")
                val tagIter = tagTerms.iterator()
                val actualTags = ArrayList<String>()
                while (true) {
                    val t = tagIter.next() ?: break
                    actualTags += t.utf8ToString()
                }
                assertEquals(expected.tagsTerms, actualTags, "Tags TV mismatch for $id")
            }
            assertEquals(expectedById.keys, seenIds, "$label missing surviving IDs")
        }

        Lucene10IndexReader.open(luceneDir.toKucene()).use { kReader ->
            assertEquals(expectedById.size, kReader.numDocs)
            var base = 0
            for (seg in kReader.segments) {
                for (localDoc in 0 until seg.maxDoc) {
                    val globalDoc = base + localDoc
                    val id = (seg.document(localDoc).first { it.value is StoredValue.Text }.value as StoredValue.Text).value
                    val expected = expectedById.getValue(id)
                    val kTv = kReader.termVectors(globalDoc)
                    if (expected == null) {
                        assertTrue(kTv == null || kTv.isEmpty())
                    } else {
                        assertNotNull(kTv)
                        assertEquals(2, kTv.size)
                    }
                }
                base += seg.maxDoc
            }
        }
    }

    @Test
    fun forceMergeCarriesTermVectorsThroughWithDeletionsAndMatchesLucene() {
        val totalLuceneDocs = 54
        val deletedIds = setOf("doc-2", "doc-7", "doc-19", "doc-33", "doc-48")

        for (compound in listOf(false, true)) {
            val (srcLuceneDir, allExpected) = buildMultiSegmentTvCorpus(totalLuceneDocs, maxBufferedDocs = 15)
            val kDir = srcLuceneDir.toKucene()
            Lucene10IndexWriter(
                kDir,
                Lucene10IndexWriterConfig(useCompoundFile = compound),
            ).use { w ->
                assertTrue(w.segmentCount >= 3, "expected >= 3 segments before merge")
                for (delId in deletedIds) {
                    w.deleteDocuments(Term("id", delId))
                }
                // Appended non-TV doc exercises mixed TV + non-TV segment merging.
                w.addDocument(
                    Lucene10Document(
                        listOf(
                            IndexableField.Indexed.keyword("id", "doc-appended"),
                            IndexableField.Stored("id", StoredValue.Text("doc-appended")),
                        ),
                    ),
                )
                w.forceMerge(1)
                assertEquals(1, w.segmentCount, "expected single merged segment (compound=$compound)")
                w.commit()
            }

            val expectedSurviving = LinkedHashMap<String, ExpectedTv?>()
            for ((k, v) in allExpected) {
                if (k !in deletedIds) expectedSurviving[k] = v
            }
            expectedSurviving["doc-appended"] = null

            val mergedLuceneDir = ByteBuffersDirectory()
            kDir.copyInto(mergedLuceneDir)
            verifyMergedTermVectors(mergedLuceneDir, expectedSurviving, "forceMerge/compound=$compound")
        }
    }

    @Test
    fun autoMergeMergesTermVectorSegments() {
        val (srcLuceneDir, expected) = buildMultiSegmentTvCorpus(totalDocs = 40, maxBufferedDocs = 10)
        val kDir = srcLuceneDir.toKucene()
        Lucene10IndexWriter(
            kDir,
            Lucene10IndexWriterConfig(
                maxBufferedDocs = 50,
                segmentsPerTier = 2,
                maxMergeAtOnce = 2,
                floorSegmentDocs = 5,
            ),
        ).use { w ->
            val beforeSegments = w.segmentCount
            assertTrue(beforeSegments >= 4, "expected >= 4 Lucene segments")
            w.maybeMerge()
            assertTrue(w.segmentCount < beforeSegments, "expected auto-merge to reduce segment count")
            w.commit()
        }

        val mergedLuceneDir = ByteBuffersDirectory()
        kDir.copyInto(mergedLuceneDir)
        verifyMergedTermVectors(mergedLuceneDir, expected, "autoMerge")
    }
}
