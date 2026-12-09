package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldTermVector
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.StoredFieldValue
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.compat.lucene.TermVectorEntry
import com.oddlyclever.kucene.store.ByteArrayDirectory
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
import org.apache.lucene.index.Term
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

class LuceneTermVectorsCodecTest {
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

    @Test
    fun lucene104CodecWritesTermVectorsVerifiedByLucene() {
        val count = 120
        val idField = FieldInfo("id", 0, omitNorms = true, indexOptions = IndexOptions.Docs)
        val bodyField = FieldInfo(
            name = "body",
            number = 1,
            storeTermVectors = true,
            indexOptions = IndexOptions.DocsAndFreqsAndPositionsAndOffsets,
        )
        val tagsField = FieldInfo(
            name = "tags",
            number = 2,
            storeTermVectors = true,
            indexOptions = IndexOptions.DocsAndFreqs,
        )
        val idInverter = FieldInverter(idField)
        val bodyInverter = FieldInverter(bodyField)
        val tagsInverter = FieldInverter(tagsField)

        val docsTv = ArrayList<List<FieldTermVector>>(count)
        for (d in 0 until count) {
            idInverter.add(d, listOf(TokenOccurrence("doc$d".encodeToByteArray(), 0)))
            if (d % 5 == 0) {
                docsTv.add(emptyList())
                continue
            }
            val payloadA = byteArrayOf((d and 0x7F).toByte(), 1)
            val payloadB = byteArrayOf((d and 0x3F).toByte(), 2, 3)
            bodyInverter.add(
                d,
                listOf(
                    TokenOccurrence("alpha".encodeToByteArray(), 0, 0, 5, payloadA),
                    TokenOccurrence("beta".encodeToByteArray(), 1, 6, 10, payloadB),
                    TokenOccurrence("alpha".encodeToByteArray(), 3, 15, 20, null),
                ),
            )
            tagsInverter.add(
                d,
                listOf(
                    TokenOccurrence("kmp".encodeToByteArray(), 0),
                    TokenOccurrence("search".encodeToByteArray(), 1),
                ),
            )
            docsTv.add(
                listOf(
                    FieldTermVector(
                        fieldNumber = 1,
                        terms = listOf(
                            TermVectorEntry(
                                term = "alpha".encodeToByteArray(),
                                freq = 2,
                                positions = intArrayOf(0, 3),
                                startOffsets = intArrayOf(0, 15),
                                endOffsets = intArrayOf(5, 20),
                                payloads = listOf(payloadA, null),
                            ),
                            TermVectorEntry(
                                term = "beta".encodeToByteArray(),
                                freq = 1,
                                positions = intArrayOf(1),
                                startOffsets = intArrayOf(6),
                                endOffsets = intArrayOf(10),
                                payloads = listOf(payloadB),
                            ),
                        ),
                        hasPositions = true,
                        hasOffsets = true,
                        hasPayloads = true,
                    ),
                    FieldTermVector(
                        fieldNumber = 2,
                        terms = listOf(
                            TermVectorEntry(term = "kmp".encodeToByteArray(), freq = 1),
                            TermVectorEntry(term = "search".encodeToByteArray(), freq = 1),
                        ),
                        hasPositions = false,
                        hasOffsets = false,
                        hasPayloads = false,
                    ),
                ),
            )
        }

        val data = SegmentData(
            maxDoc = count,
            fields = listOf(idField, bodyField, tagsField),
            inverted = listOf(idInverter.build(), bodyInverter.build(), tagsInverter.build()),
            storedFields = List(count) { d -> listOf(StoredFieldValue(0, StoredValue.Text("doc$d"))) },
            termVectors = docsTv,
        )

        for (compound in listOf(false, true)) {
            val dir = ByteArrayDirectory()
            val sci = Lucene104Codec.writeSegment(dir, "_0", data, useCompoundFile = compound)
            val infos = SegmentInfos(indexCreatedVersionMajor = 10).apply {
                counter = 1
                version = 1
                segments += sci
            }
            infos.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)

            val target = ByteBuffersDirectory()
            dir.copyInto(target)
            val check = ByteArrayOutputStream()
            val status = CheckIndex(target).use { it.setInfoStream(PrintStream(check)); it.checkIndex() }
            assertTrue(status.clean, "CheckIndex failed (compound=$compound):\n$check")

            DirectoryReader.open(target).use { reader ->
                val vectors = reader.termVectors()
                for (d in 0 until count) {
                    val fields = vectors.get(d)
                    if (d % 5 == 0) {
                        assertEquals(0, fields?.size() ?: 0)
                        continue
                    }
                    assertNotNull(fields)
                    val bodyTerms = fields.terms("body")
                    assertNotNull(bodyTerms)
                    val te = bodyTerms.iterator()
                    assertEquals("alpha", te.next()!!.utf8ToString())
                    val pe = te.postings(null, PostingsEnum.ALL.toInt())!!
                    assertEquals(0, pe.nextDoc())
                    assertEquals(2, pe.freq())
                    assertEquals(0, pe.nextPosition())
                    assertEquals(0, pe.startOffset())
                    assertEquals(5, pe.endOffset())
                    assertContentEquals(byteArrayOf((d and 0x7F).toByte(), 1), pe.payload?.bytes?.copyOfRange(pe.payload.offset, pe.payload.offset + pe.payload.length))
                    assertEquals(3, pe.nextPosition())
                    assertEquals(15, pe.startOffset())
                    assertEquals(20, pe.endOffset())
                    assertNull(pe.payload)

                    val tagTerms = fields.terms("tags")
                    assertNotNull(tagTerms)
                    assertEquals(2L, tagTerms.size())
                }
            }
        }
    }

    @Test
    fun lucene10IndexReaderReadsLuceneMultiSegmentTermVectors() {
        val totalDocs = 90
        val luceneDir = ByteBuffersDirectory()
        val bodyType = tvType(positions = true, offsets = true, payloads = true)
        val tagsType = tvType(positions = false, offsets = false, payloads = false)
        IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(25)).use { w ->
            for (i in 0 until totalDocs) {
                w.addDocument(
                    Document().apply {
                        add(StringField("id", "doc$i", Field.Store.YES))
                        if (i % 7 != 0) {
                            add(
                                Field(
                                    "body",
                                    FixedTokenStream(
                                        listOf(
                                            TokSpec("term$i", 1, 0, 5, byteArrayOf(i.toByte(), 9)),
                                            TokSpec("shared", 2, 6, 12, null),
                                        ),
                                    ),
                                    bodyType,
                                ),
                            )
                            add(
                                Field(
                                    "tags",
                                    FixedTokenStream(listOf(TokSpec("t${i % 4}", 1, 0, 2, null))),
                                    tagsType,
                                ),
                            )
                        }
                    },
                )
            }
            w.commit()
            w.deleteDocuments(Term("id", "doc3"))
            w.commit()
        }

        Lucene10IndexReader.open(luceneDir.toKucene()).use { kReader ->
            DirectoryReader.open(luceneDir).use { lReader ->
                assertTrue(kReader.segments.size > 1, "expected multi-segment index")
                val lVectors = lReader.termVectors()
                for (doc in 0 until totalDocs) {
                    val lFields = lVectors.get(doc)
                    val kFields = kReader.termVectors(doc)
                    if (doc % 7 == 0) {
                        assertTrue(kFields == null || kFields.isEmpty())
                        continue
                    }
                    assertNotNull(lFields)
                    assertNotNull(kFields)
                    val bodyVec = kFields.firstOrNull { kReader.segments[0].fieldInfos.byNumber(it.fieldNumber)?.name == "body" }
                        ?: run {
                            var rem = doc
                            var nameMatch: FieldTermVector? = null
                            for (seg in kReader.segments) {
                                if (rem < seg.maxDoc) {
                                    val fn = seg.fieldInfos["body"]!!.number
                                    nameMatch = kFields.first { it.fieldNumber == fn }
                                    break
                                }
                                rem -= seg.maxDoc
                            }
                            nameMatch!!
                        }
                    val actualTerms = bodyVec.terms.map { it.term.decodeToString() }
                    assertEquals(listOf("shared", "term$doc").sorted(), actualTerms)
                }
            }
        }
    }
}
