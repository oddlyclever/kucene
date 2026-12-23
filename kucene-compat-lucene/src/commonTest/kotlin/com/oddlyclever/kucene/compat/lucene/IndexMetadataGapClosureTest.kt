package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.DocValuesSkipIndex as StoreDocValuesSkipIndex
import com.oddlyclever.kucene.store.index.DocValuesType as StoreDocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo as StoreFieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos as StoreFieldInfos
import com.oddlyclever.kucene.store.index.IndexOptions as StoreIndexOptions
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.StoredDocument
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class IndexMetadataGapClosureTest {
    @Test
    fun exceptionsAndCodecUtilPopulateMetadata() {
        val corrupt = CorruptIndexException("bad magic", "test.si")
        assertEquals("test.si", corrupt.getResourceDescription())
        assertEquals("bad magic", corrupt.getOriginalMessage())

        val tooOld = IndexFormatTooOldException("seg_0.si", "pre-Lucene 8")
        assertEquals("seg_0.si", tooOld.getResourceDescription())
        assertEquals("pre-Lucene 8", tooOld.getReason())
        assertNull(tooOld.getVersion())

        val dir = ByteArrayDirectory()
        dir.createOutput("v2.bin").use { out ->
            CodecUtil.writeHeader(out, "TestCodec", 2)
        }
        dir.openInput("v2.bin").use { inp ->
            val oldErr = assertFailsWith<IndexFormatTooOldException> {
                CodecUtil.checkHeader(inp, "TestCodec", 5, 10)
            }
            assertEquals(2, oldErr.getVersion())
            assertEquals(5, oldErr.getMinVersion())
            assertEquals(10, oldErr.getMaxVersion())
        }
        dir.openInput("v2.bin").use { inp ->
            val newErr = assertFailsWith<IndexFormatTooNewException> {
                CodecUtil.checkHeader(inp, "TestCodec", 0, 1)
            }
            assertEquals(2, newErr.getVersion())
            assertEquals(0, newErr.getMinVersion())
            assertEquals(1, newErr.getMaxVersion())
        }
    }

    @Test
    fun indexFileNamesSegmentInfoCommitAndSegmentInfosWork() {
        assertEquals("si", IndexFileNames.getExtension("_0.si"))
        assertNull(IndexFileNames.getExtension("segments_1"))
        assertTrue(IndexFileNames.matchesExtension("_3_2.liv", "liv"))
        assertFalse(IndexFileNames.matchesExtension("_3_2.liv", "si"))
        assertEquals("_0_1", IndexFileNames.stripExtension("_0_1.liv"))
        assertEquals("_2.liv", IndexFileNames.stripSegmentName("_a_2.liv"))
        assertEquals(".si", IndexFileNames.stripSegmentName("_a.si"))
        assertEquals(0L, IndexFileNames.parseGeneration("_0.si"))
        assertEquals(36L, IndexFileNames.parseGeneration("_0_10.liv"))
        assertEquals(10L, IndexFileNames.parseGeneration("_a_a_Lucene90_0.tim"))

        val dir = ByteArrayDirectory()
        dir.createOutput("_0.si").use { it.writeBytes(byteArrayOf(1, 2, 3, 4), 0, 4) }
        dir.createOutput("_0_1.liv").use { it.writeBytes(byteArrayOf(5, 6), 0, 2) }

        val si = SegmentInfo(
            name = "_0",
            id = ByteArray(16) { 7 },
            version = LuceneVersion.LUCENE_10_6_0,
            minVersion = LuceneVersion(10, 0, 0),
            maxDoc = 10,
            isCompoundFile = false,
            files = setOf("_0.si"),
        )
        si.addDiagnostics(mapOf("source" to "flush"))
        si.addFile("_0.fnm")
        si.addFiles(listOf("_0.fdt", "_0.fdx"))
        si.putAttribute("custom", "val")
        si.setCodec("Lucene104")
        assertEquals("flush", si.diagnostics["source"])
        assertTrue("_0.fnm" in si.files && "_0.fdt" in si.files)
        assertEquals("val", si.getAttribute("custom"))
        assertEquals("Lucene104", si.getCodec())

        val sci = SegmentCommitInfo(info = si, delCount = 2, delGen = 1L, fieldInfosGen = 2L, docValuesGen = 3L)
        assertTrue(sci.hasDeletions())
        assertTrue(sci.hasFieldUpdates())
        assertEquals(2L, sci.getNextDelGen())
        assertEquals(3L, sci.getNextFieldInfosGen())
        assertEquals(4L, sci.getNextDocValuesGen())
        assertTrue("_0_1.liv" in sci.files())

        val sciDiskOnly = SegmentCommitInfo(info = si.copy(files = setOf("_0.si")), delCount = 1, delGen = 1L)
        assertEquals(6L, sciDiskOnly.sizeInBytes(dir))

        val infos = SegmentInfos(10)
        val prevInfoStream = SegmentInfos.getInfoStream()
        val customStream = InfoStream.NO_OUTPUT
        SegmentInfos.setInfoStream(customStream)
        assertSame(customStream, SegmentInfos.getInfoStream())
        SegmentInfos.setInfoStream(prevInfoStream)

        infos.add(sciDiskOnly)
        assertEquals(1, infos.size())
        assertEquals(1, infos.toList().size)
        assertEquals(LuceneVersion(10, 0, 0), infos.getMinSegmentLuceneVersion())
        assertTrue("_0_1.liv" in infos.files(includeSegmentsFile = false))
        infos.changed()
        assertEquals(1L, infos.version)
        infos.setNextWriteGeneration(5L)
        assertEquals(5L, infos.generation)
        assertFailsWith<IllegalStateException> { infos.setNextWriteGeneration(4L) }

        val dirInfos = ByteArrayDirectory()
        val writtenInfos = SegmentInfos(10).apply {
            add(
                SegmentCommitInfo(
                    info = SegmentInfo(
                        name = "_0",
                        id = ByteArray(16) { 9 },
                        version = LuceneVersion.LUCENE_10_6_0,
                        minVersion = LuceneVersion.LUCENE_10_6_0,
                        maxDoc = 0,
                        isCompoundFile = true,
                        codecName = "Lucene104",
                    ),
                ),
            )
        }
        val commitFile = writtenInfos.commit(dirInfos, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)
        assertEquals(commitFile, SegmentInfos.getLastCommitSegmentsFileName(dirInfos))
        val readBack = SegmentInfos.readLatestCommit(dirInfos, { _, _, segName, segId ->
            SegmentInfo(segName, segId, LuceneVersion.LUCENE_10_6_0, LuceneVersion.LUCENE_10_6_0, 0, true, codecName = "Lucene104")
        })
        assertEquals(LuceneVersion.LUCENE_10_6_0, readBack.getCommitLuceneVersion())
        assertEquals(1L, readBack.getLastGeneration())
        assertEquals(commitFile, readBack.getLastCommitSegmentsFileName())
        assertTrue(commitFile in readBack.files(includeSegmentsFile = true))
        readBack.remove(readBack.asList().single())
        assertEquals(0, readBack.size())
        readBack.addAll(listOf(sciDiskOnly))
        assertEquals(1, readBack.size())
        readBack.clear()
        assertEquals(0, readBack.size())
    }

    @Test
    fun fieldInfoAndFieldInfosClosureAcrossStoreAndCompat() {
        assertTrue(IndexOptions.DocsAndFreqsAndPositions.subsumes(IndexOptions.DocsAndFreqs))
        assertTrue(IndexOptions.DocsAndCustomFreqs.subsumes(IndexOptions.DocsAndFreqs))
        assertTrue(IndexOptions.DocsAndFreqs.subsumes(IndexOptions.DocsAndCustomFreqs))
        assertTrue(IndexOptions.DocsAndCustomFreqs.subsumes(IndexOptions.Docs))

        val cField = FieldInfo(
            name = "body",
            number = 0,
            indexOptions = IndexOptions.DocsAndFreqsAndPositionsAndOffsets,
            storePayloads = true,
            storeTermVectors = true,
            docValuesType = DocValuesType.Numeric,
            vectorDimension = 4,
            isParentField = false,
        )
        assertEquals(0, cField.getFieldNumber())
        assertTrue(cField.hasPayloads() && cField.hasTermVectors() && cField.hasVectorValues())
        assertFalse(cField.omitsNorms())
        assertFalse(cField.isTermDocField())
        cField.setOmitsNorms()
        assertTrue(cField.omitsNorms())
        cField.putAttribute("k", "v")
        assertEquals("v", cField.getAttribute("k"))
        cField.setPointDimensions(2, 1, 4)
        cField.checkConsistency()
        val cCustom = FieldInfo("tf", 1, indexOptions = IndexOptions.DocsAndCustomFreqs)
        assertTrue(cCustom.isTermDocField())

        val cInfos = FieldInfos(listOf(cField, FieldInfo("del", 2, docValuesType = DocValuesType.Numeric, isSoftDeletesField = true), FieldInfo("par", 3, isParentField = true)))
        assertTrue(cInfos.hasFreq() && cInfos.hasPostings() && cInfos.hasProx() && cInfos.hasPayloads() && cInfos.hasOffsets())
        assertTrue(cInfos.hasTermVectors() && cInfos.hasDocValues() && cInfos.hasPointValues() && cInfos.hasVectorValues())
        assertEquals("del", cInfos.getSoftDeletesField())
        assertEquals("par", cInfos.getParentField())

        assertTrue(StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS.subsumes(StoreIndexOptions.DOCS))
        val sField = StoreFieldInfo(
            name = "text",
            number = 0,
            indexOptions = StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS,
            storeTermVector = true,
            storePayloads = true,
            docValuesType = StoreDocValuesType.SORTED,
            docValuesSkipIndex = StoreDocValuesSkipIndex.RANGE,
        )
        sField.setPointDimensions(1, 1, 8)
        sField.putAttribute("a", "1")
        sField.checkConsistency()
        assertEquals("1", sField.getAttribute("a"))
        val leaf1 = object : LeafReader() {
            override val maxDoc: Int = 1
            override val numDocs: Int = 1
            override val liveDocs: Bits? = null
            override val fieldInfos: StoreFieldInfos = StoreFieldInfos(listOf(sField))
            override fun terms(field: String): Terms? = null
            override fun numericDocValues(field: String): NumericDocValues? = null
            override fun norms(field: String): NumericDocValues? = null
            override fun storedFields(): StoredFields = object : StoredFields {
                override fun document(docId: Int): StoredDocument = StoredDocument(emptyList())
            }
            override fun close() {}
        }
        val leaf2 = object : LeafReader() {
            override val maxDoc: Int = 1
            override val numDocs: Int = 1
            override val liveDocs: Bits? = null
            override val fieldInfos: StoreFieldInfos = StoreFieldInfos(
                listOf(StoreFieldInfo("stored_only", 5, indexOptions = StoreIndexOptions.NONE)),
            )
            override fun terms(field: String): Terms? = null
            override fun numericDocValues(field: String): NumericDocValues? = null
            override fun norms(field: String): NumericDocValues? = null
            override fun storedFields(): StoredFields = object : StoredFields {
                override fun document(docId: Int): StoredDocument = StoredDocument(emptyList())
            }
            override fun close() {}
        }
        val composite = object : IndexReader() {
            override val maxDoc: Int = 2
            override val numDocs: Int = 2
            override fun leaves(): List<LeafReaderContext> = listOf(LeafReaderContext(leaf1, 0, 0), LeafReaderContext(leaf2, 1, 1))
            override fun doClose() {}
        }
        val merged = StoreFieldInfos.getMergedFieldInfos(composite)
        assertEquals(2, merged.size)
        assertTrue(merged.hasPostings() && merged.hasDocValues() && merged.hasPointValues() && merged.hasPayloads())
        assertEquals(setOf("text"), StoreFieldInfos.getIndexedFields(composite).toSet())
    }
}
