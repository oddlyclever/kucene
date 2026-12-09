package com.oddlyclever.kucene.compat.lucene.codecs

import com.oddlyclever.kucene.compat.lucene.BkdConfig
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.NumericPointUtils
import com.oddlyclever.kucene.compat.lucene.PointIntersectVisitor
import com.oddlyclever.kucene.compat.lucene.PointRelation
import com.oddlyclever.kucene.compat.lucene.PointTree
import com.oddlyclever.kucene.compat.lucene.PointValues
import com.oddlyclever.kucene.compat.lucene.codecs.lucene90.Lucene90PointsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextCodec
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextCompoundFormat
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextFieldInfosFormat
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextKnnVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextKnnVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextKnnVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextLiveDocsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextNormsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextPointsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextSegmentInfoFormat
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextStoredFieldsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextStoredFieldsReader
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextStoredFieldsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextTermVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextTermVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.simpletext.SimpleTextTermVectorsWriter
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.IOContext
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesSkipIndex
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.StoredFieldVisitor
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SimpleTextCodecTest {
    private val segId = ByteArray(16) { (it + 1).toByte() }

    @Test
    fun metadataCompoundAndLiveDocsRoundTrip() {
        val codec = SimpleTextCodec()
        assertEquals("SimpleText", codec.getName())
        assertEquals("SimpleText", codec.postingsFormat().getName())
        assertEquals("SimpleText", codec.docValuesFormat().getName())
        assertEquals("SimpleTextKnnVectorsFormat", codec.knnVectorsFormat().getName())

        val dir = ByteArrayDirectory()
        val rawInfos = FieldInfos(
            listOf(
                FieldInfo(
                    name = "body",
                    number = 0,
                    indexOptions = IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS,
                    storeTermVector = true,
                    omitNorms = false,
                    storePayloads = true,
                    attributes = mapOf("k1" to "v\n1\\2"),
                ),
                FieldInfo(
                    name = "num",
                    number = 1,
                    docValuesType = DocValuesType.NUMERIC,
                    omitNorms = true,
                    docValuesSkipIndex = DocValuesSkipIndex.RANGE,
                    docValuesGen = 7L,
                    pointDimensionCount = 1,
                    pointIndexDimensionCount = 1,
                    pointNumBytes = 4,
                ),
                FieldInfo(
                    name = "vec",
                    number = 2,
                    omitNorms = true,
                    vectorDimension = 3,
                    vectorEncoding = VectorEncoding.FLOAT32,
                    vectorSimilarity = VectorSimilarityKind.COSINE,
                    isSoftDeletesField = true,
                    isParentField = false,
                ),
            ),
        )
        val si = SegmentInfo(
            name = "_0",
            id = segId,
            maxDoc = 12,
            codecName = SimpleTextCodec.NAME,
            files = setOf("_0.inf"),
            diagnostics = mapOf("os" to "kmp\ntest\\box"),
            attributes = mapOf("tag" to "a=b"),
            useCompoundFile = false,
            hasBlocks = true,
        )

        val fiFmt: SimpleTextFieldInfosFormat = codec.fieldInfosFormat() as SimpleTextFieldInfosFormat
        fiFmt.write(dir, si, "", rawInfos, IOContext.DEFAULT)
        val readInfos = fiFmt.read(dir, si, "", IOContext.DEFAULT)
        assertEquals(3, readInfos.size)
        assertEquals("v\n1\\2", readInfos.fieldInfo("body")!!.attributes["k1"])
        assertEquals(DocValuesSkipIndex.RANGE, readInfos.fieldInfo("num")!!.docValuesSkipIndex)
        assertEquals(7L, readInfos.fieldInfo("num")!!.docValuesGen)
        assertEquals(1, readInfos.fieldInfo("num")!!.pointDimensionCount)
        assertEquals(4, readInfos.fieldInfo("num")!!.pointNumBytes)
        assertTrue(readInfos.fieldInfo("vec")!!.isSoftDeletesField)
        assertEquals(VectorSimilarityKind.COSINE, readInfos.fieldInfo("vec")!!.vectorSimilarity)

        val siFmt = codec.segmentInfoFormat() as SimpleTextSegmentInfoFormat
        siFmt.write(dir, si, IOContext.DEFAULT)
        val readSi = siFmt.read(dir, "_0", segId, IOContext.DEFAULT)
        assertEquals(12, readSi.maxDoc)
        assertEquals("kmp\ntest\\box", readSi.diagnostics["os"])
        assertTrue(readSi.hasBlocks)
        assertTrue(readSi.files.contains("_0.si"))
        assertTrue(readSi.files.contains("_0.inf"))

        assertFailsWith<CorruptIndexException> {
            siFmt.read(dir, "_0", ByteArray(16) { 99 }, IOContext.DEFAULT)
        }

        // LiveDocs round-trip
        val livFmt = codec.liveDocsFormat() as SimpleTextLiveDocsFormat
        val bits = FixedBitSet(12).apply {
            set(0)
            set(3)
            set(7)
            set(11)
        }
        livFmt.writeLiveDocs(bits, dir, si, 8, 1L, IOContext.DEFAULT)
        val tracked = ArrayList<String>()
        livFmt.files(si, 1L, tracked)
        assertEquals(listOf("_0_1.liv"), tracked)
        val readBits = livFmt.readLiveDocs(dir, si, 1L, IOContext.DEFAULT)
        for (i in 0 until 12) {
            assertEquals(bits.get(i), readBits.get(i))
        }

        // Compound format round-trip
        val cfsFmt = codec.compoundFormat() as SimpleTextCompoundFormat
        val siWithFiles = si.copy(files = setOf("_0.inf", "_0.si"))
        cfsFmt.write(dir, siWithFiles, IOContext.DEFAULT)
        cfsFmt.getCompoundReader(dir, siWithFiles).use { cDir ->
            assertEquals(listOf("_0.inf", "_0.si"), cDir.listAll())
            assertContentEquals(dir.toByteArray("_0.inf"), cDir.openInput("_0.inf").use { inp -> ByteArray(inp.length.toInt()).also { inp.readBytes(it, 0, it.size) } })
            assertContentEquals(dir.toByteArray("_0.si"), cDir.openInput("_0.si").use { inp -> ByteArray(inp.length.toInt()).also { inp.readBytes(it, 0, it.size) } })
        }

        // Checksum failure detection
        val corruptDir = ByteArrayDirectory()
        val siBytes = dir.toByteArray("_0.si").copyOf()
        siBytes[siBytes.size - 3] = if (siBytes[siBytes.size - 3] == '0'.code.toByte()) '1'.code.toByte() else '0'.code.toByte()
        corruptDir.createOutput("_0.si").use { it.writeBytes(siBytes) }
        assertFailsWith<CorruptIndexException> {
            siFmt.read(corruptDir, "_0", segId, IOContext.DEFAULT)
        }
    }

    @Test
    fun postingsDocValuesStoredTermVectorsPointsAndKnnRoundTrip() {
        val codec = SimpleTextCodec()
        val dir = ByteArrayDirectory()
        val maxDoc = 20
        val si = SegmentInfo("_k0", segId, maxDoc, SimpleTextCodec.NAME)
        val fiBody = FieldInfo(
            name = "body",
            number = 0,
            indexOptions = IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS,
            storeTermVector = true,
            omitNorms = false,
            storePayloads = true,
        )
        val fiNum = FieldInfo("num", 1, docValuesType = DocValuesType.NUMERIC, omitNorms = true)
        val fiBin = FieldInfo("bin", 2, docValuesType = DocValuesType.BINARY, omitNorms = true)
        val fiSorted = FieldInfo("str", 3, docValuesType = DocValuesType.SORTED, omitNorms = true)
        val fiSNum = FieldInfo("snum", 4, docValuesType = DocValuesType.SORTED_NUMERIC, omitNorms = true)
        val fiSSet = FieldInfo("sset", 5, docValuesType = DocValuesType.SORTED_SET, omitNorms = true)
        val fiPt = FieldInfo(
            name = "pt",
            number = 6,
            omitNorms = true,
            pointDimensionCount = 1,
            pointIndexDimensionCount = 1,
            pointNumBytes = 4,
        )
        val fiVecF = FieldInfo("vec_f", 7, omitNorms = true, vectorDimension = 2, vectorEncoding = VectorEncoding.FLOAT32)
        val fiVecB = FieldInfo("vec_b", 8, omitNorms = true, vectorDimension = 2, vectorEncoding = VectorEncoding.BYTE)
        val fiVecH = FieldInfo("vec_h", 9, omitNorms = true, vectorDimension = 2, vectorEncoding = VectorEncoding.FLOAT16)
        val infos = FieldInfos(listOf(fiBody, fiNum, fiBin, fiSorted, fiSNum, fiSSet, fiPt, fiVecF, fiVecB, fiVecH))

        val writeState = SegmentWriteState(InfoStream.NO_OUTPUT, dir, si, infos, segmentSuffix = "")
        val readState = SegmentReadState(dir, si, infos, segmentSuffix = "")

        // 1. Norms (.len)
        val normsFmt = codec.normsFormat() as SimpleTextNormsFormat
        val normsProd = object : NormsProducer() {
            override fun getNorms(field: FieldInfo): NumericDocValues? =
                if (field.name == "body") numericDv(maxDoc) { d -> (d + 1).toLong() } else null
            override fun checkIntegrity() {}
            override fun close() {}
        }
        normsFmt.normsConsumer(writeState).use { nc ->
            nc.addNormsField(fiBody, normsProd)
        }
        normsFmt.normsProducer(readState).use { np ->
            (np as SimpleTextNormsFormat.SimpleTextNormsProducer).checkIntegrity()
            val n = assertNotNull(np.getNorms(fiBody))
            assertTrue(n.advanceExact(15))
            assertEquals(16L, n.longValue())
        }

        // 2. Postings (.pst) with >8 docs to trigger multi-level skip list
        val docsForAlpha = (0 until maxDoc).filter { it % 2 == 0 || it > 10 }
        val fieldsToWrite = object : Fields() {
            override fun iterator(): Iterator<String> = listOf("body").iterator()
            override fun size(): Int = 1
            override fun terms(field: String): Terms? = if (field == "body") {
                object : Terms() {
                    private val terms = listOf("alpha", "zeta")
                    override fun size(): Long = 2L
                    override fun docCount(): Int = docsForAlpha.size
                    override fun sumTotalTermFreq(): Long = docsForAlpha.size.toLong() + 2L
                    override fun hasFreqs(): Boolean = true
                    override fun hasPositions(): Boolean = true
                    override fun hasOffsets(): Boolean = true
                    override fun hasPayloads(): Boolean = true
                    override fun iterator(): TermsEnum = object : TermsEnum() {
                        private var idx = -1
                        override fun next(): String? = (++idx).let { if (it < terms.size) terms[it] else null }
                        override fun seekCeil(term: String): SeekStatus = error("unused")
                        override fun term(): String = terms[idx]
                        override fun docFreq(): Int = if (idx == 0) docsForAlpha.size else 1
                        override fun totalTermFreq(): Long = docFreq().toLong()
                        override fun postings(flags: Int): PostingsEnum {
                            val list = if (idx == 0) docsForAlpha else listOf(17)
                            return object : PostingsEnum() {
                                private var dIdx = -1
                                private var pIdx = -1
                                override fun docID(): Int = when {
                                    dIdx < 0 -> -1
                                    dIdx >= list.size -> NO_MORE_DOCS
                                    else -> list[dIdx]
                                }
                                override fun nextDoc(): Int {
                                    dIdx++; pIdx = -1; return docID()
                                }
                                override fun advance(target: Int): Int = slowAdvance(target)
                                override fun cost(): Long = list.size.toLong()
                                override fun freq(): Int = 1
                                override fun nextPosition(): Int {
                                    pIdx++; return pIdx * 2 + 3
                                }
                                override fun startOffset(): Int = 10
                                override fun endOffset(): Int = 15
                                override fun payload(): ByteArray? =
                                    if (idx == 0 && docID() % 2 == 0) byteArrayOf(0x0A, 0x5C, docID().toByte()) else null
                            }
                        }
                    }
                }
            } else {
                null
            }
        }
        codec.postingsFormat().fieldsConsumer(writeState).use { it.write(fieldsToWrite, normsProd) }
        codec.postingsFormat().fieldsProducer(readState).use { prod ->
            prod.checkIntegrity()
            val t = assertNotNull(prod.terms("body"))
            val te = t.iterator()
            assertEquals(SeekStatus.FOUND, te.seekCeil("alpha"))
            val pe = te.postings(PostingsEnum.ALL)
            assertEquals(12, pe.advance(12))
            assertEquals(3, pe.nextPosition())
            assertEquals(10, pe.startOffset())
            assertEquals(15, pe.endOffset())
            assertContentEquals(byteArrayOf(0x0A, 0x5C, 12), pe.payload())
        }

        // 3. DocValues (.dat) all 5 types including Long.MIN_VALUE and newlines
        val dvProducer = object : DocValuesProducer() {
            override fun getNumeric(field: FieldInfo): NumericDocValues? = when (field.name) {
                "num" -> numericDv(maxDoc) { d ->
                    when {
                        d == 0 -> Long.MIN_VALUE
                        d == 1 -> Long.MAX_VALUE
                        d % 5 == 0 -> null
                        else -> d * 100L - 500L
                    }
                }
                else -> null
            }
            override fun getBinary(field: FieldInfo): BinaryDocValues? = object : BinaryDocValues() {
                private var d = -1
                override fun docID() = d
                override fun cost() = maxDoc.toLong()
                override fun nextDoc(): Int {
                    while (++d < maxDoc) {
                        if (d % 4 != 0) return d
                    }
                    d = NO_MORE_DOCS; return d
                }
                override fun advance(target: Int) = slowAdvance(target)
                override fun advanceExact(target: Int) = (target % 4 != 0).also { d = target }
                override fun binaryValue(): ByteArray = "b\n$d\\x".encodeToByteArray()
            }
            override fun getSorted(field: FieldInfo): SortedDocValues? = object : SortedDocValues() {
                private var d = -1
                override fun docID() = d
                override fun cost() = maxDoc.toLong()
                override fun nextDoc() = if (++d < maxDoc) d else NO_MORE_DOCS.also { d = it }
                override fun advance(target: Int) = slowAdvance(target)
                override fun advanceExact(target: Int) = true.also { d = target }
                override fun stringValue(): String = "val_${d % 3}"
            }
            override fun getSortedNumeric(field: FieldInfo): SortedNumericDocValues? = object : SortedNumericDocValues() {
                private var d = -1
                override fun docID() = d
                override fun cost() = maxDoc.toLong()
                override fun nextDoc(): Int {
                    while (++d < maxDoc) {
                        if (d % 3 != 0) return d
                    }
                    d = NO_MORE_DOCS; return d
                }
                override fun advance(target: Int) = slowAdvance(target)
                override fun advanceExact(target: Int) = (target % 3 != 0).also { d = target }
                override fun longValues(): LongArray = longArrayOf(-10L + d, d * 2L)
            }
            override fun getSortedSet(field: FieldInfo): SortedSetDocValues? = object : SortedSetDocValues() {
                private var d = -1
                override fun docID() = d
                override fun cost() = maxDoc.toLong()
                override fun nextDoc(): Int {
                    while (++d < maxDoc) {
                        if (d % 2 == 0) return d
                    }
                    d = NO_MORE_DOCS; return d
                }
                override fun advance(target: Int) = slowAdvance(target)
                override fun advanceExact(target: Int) = (target % 2 == 0).also { d = target }
                override fun stringValues(): List<String> = listOf("a_${d % 5}", "z_${d % 3}")
            }
            override fun checkIntegrity() {}
            override fun close() {}
        }
        codec.docValuesFormat().fieldsConsumer(writeState).use { c ->
            c.addNumericField(fiNum, dvProducer)
            c.addBinaryField(fiBin, dvProducer)
            c.addSortedField(fiSorted, dvProducer)
            c.addSortedNumericField(fiSNum, dvProducer)
            c.addSortedSetField(fiSSet, dvProducer)
        }
        codec.docValuesFormat().fieldsProducer(readState).use { p ->
            p.checkIntegrity()
            val num = assertNotNull(p.getNumeric(fiNum))
            assertTrue(num.advanceExact(0))
            assertEquals(Long.MIN_VALUE, num.longValue())
            assertTrue(num.advanceExact(1))
            assertEquals(Long.MAX_VALUE, num.longValue())
            assertFalse(num.advanceExact(5))
            val bin = assertNotNull(p.getBinary(fiBin))
            assertTrue(bin.advanceExact(3))
            assertEquals("b\n3\\x", bin.binaryValue().decodeToString())
            val srt = assertNotNull(p.getSorted(fiSorted))
            assertTrue(srt.advanceExact(7))
            assertEquals("val_1", srt.stringValue())
            val snum = assertNotNull(p.getSortedNumeric(fiSNum))
            assertTrue(snum.advanceExact(4))
            assertContentEquals(longArrayOf(-6L, 8L), snum.longValues())
            val sset = assertNotNull(p.getSortedSet(fiSSet))
            assertTrue(sset.advanceExact(6))
            assertEquals(listOf("a_1", "z_0"), sset.stringValues())
        }

        // 4. StoredFields (.fld)
        val sfFmt = codec.storedFieldsFormat() as SimpleTextStoredFieldsFormat
        sfFmt.fieldsWriter(dir, si, IOContext.DEFAULT).use { sfw ->
            sfw.startDocument()
            sfw.writeField(fiBody, StoredValue.Text("hello\n\\world"))
            sfw.writeField(fiBin, StoredValue.Binary(byteArrayOf(1, 10, 92, 127)))
            sfw.writeField(fiNum, StoredValue.IntVal(-42))
            sfw.writeField(fiSNum, StoredValue.LongVal(9_999_999_999L))
            sfw.writeField(fiSorted, StoredValue.FloatVal(3.25f))
            sfw.writeField(fiSSet, StoredValue.DoubleVal(-0.125))
            sfw.finishDocument()
            for (d in 1 until maxDoc) {
                sfw.startDocument()
                sfw.writeField(fiNum, StoredValue.IntVal(d))
                sfw.finishDocument()
            }
            sfw.finish(maxDoc)
        }
        (sfFmt.fieldsReader(dir, si, infos, IOContext.DEFAULT) as SimpleTextStoredFieldsReader).use { sfr ->
            sfr.checkIntegrity()
            sfr.clone().use { cloned ->
                val d0 = cloned.document(0)
                assertEquals("hello\n\\world", d0.get("body"))
                assertContentEquals(byteArrayOf(1, 10, 92, 127), (d0.fields[1].value as StoredValue.Binary).value)
                var seen = 0
                cloned.document(
                    0,
                    object : StoredFieldVisitor() {
                        override fun needsField(fieldInfo: FieldInfo) =
                            if (fieldInfo.name == "body") Status.YES else Status.NO
                        override fun stringField(fieldInfo: FieldInfo, value: String) {
                            seen++
                            assertEquals("hello\n\\world", value)
                        }
                    },
                )
                assertEquals(1, seen)
            }
        }

        // 5. TermVectors (.tvc)
        val tvFmt = codec.termVectorsFormat() as SimpleTextTermVectorsFormat
        tvFmt.vectorsWriter(dir, si, IOContext.DEFAULT).use { tvw ->
            tvw.startDocument(1)
            tvw.startField(fiBody, 1, positions = true, offsets = true, payloads = true)
            tvw.startTerm("tok\n\\1".encodeToByteArray(), 1)
            tvw.addPosition(4, 20, 26, byteArrayOf(0x0A, 0x01))
            tvw.finishTerm()
            tvw.finishField()
            tvw.finishDocument()
            for (d in 1 until maxDoc) {
                tvw.startDocument(0)
                tvw.finishDocument()
            }
            tvw.finish(maxDoc)
        }
        (tvFmt.vectorsReader(dir, si, infos, IOContext.DEFAULT) as SimpleTextTermVectorsReader).use { tvr ->
            tvr.checkIntegrity()
            tvr.clone().use { cloned ->
                val m = assertNotNull(cloned.get(0))
                val te = assertNotNull(m["body"]).iterator()
                assertEquals("tok\n\\1", te.next())
                val pe = te.postings(PostingsEnum.ALL)
                assertEquals(0, pe.nextDoc())
                assertEquals(4, pe.nextPosition())
                assertEquals(20, pe.startOffset())
                assertEquals(26, pe.endOffset())
                assertContentEquals(byteArrayOf(0x0A, 0x01), pe.payload())
                assertNull(cloned.get(1))
            }
        }

        // 6. Points (.dim/.dii) >512 points to trigger BKD split
        val ptCount = 560
        val ptCfg = BkdConfig(1, 1, 4)
        val ptLookup = object : PointsReader(), Lucene90PointsWriter.PointValuesLookup {
            private val pv = object : PointValues() {
                override val config: BkdConfig = ptCfg
                override val minPackedValue: ByteArray = NumericPointUtils.encodeInt(0)
                override val maxPackedValue: ByteArray = NumericPointUtils.encodeInt(ptCount - 1)
                override val size: Long = ptCount.toLong()
                override val docCount: Int = maxDoc
                override fun pointTree(): PointTree = error("unused")
            }.let { _ ->
                // Direct PointValues implementing intersect for writer ingestion
                object : PointValues() {
                    override val config: BkdConfig = ptCfg
                    override val minPackedValue: ByteArray = NumericPointUtils.encodeInt(0)
                    override val maxPackedValue: ByteArray = NumericPointUtils.encodeInt(ptCount - 1)
                    override val size: Long = ptCount.toLong()
                    override val docCount: Int = maxDoc
                    override fun pointTree(): PointTree = object : PointTree {
                        override fun clone(): PointTree = this
                        override fun moveToChild(): Boolean = false
                        override fun moveToSibling(): Boolean = false
                        override fun moveToParent(): Boolean = false
                        override val minPackedValue: ByteArray = NumericPointUtils.encodeInt(0)
                        override val maxPackedValue: ByteArray = NumericPointUtils.encodeInt(ptCount - 1)
                        override fun size(): Long = ptCount.toLong()
                        override fun visitDocIds(visitor: PointIntersectVisitor) {
                            for (i in 0 until ptCount) visitor.visit(i % maxDoc)
                        }
                        override fun visitDocValues(visitor: PointIntersectVisitor) {
                            for (i in 0 until ptCount) visitor.visit(i % maxDoc, NumericPointUtils.encodeInt(i))
                        }
                    }
                }
            }
            override fun getValues(fieldName: String): PointValues? = if (fieldName == "pt") pv else null
            override fun checkIntegrity() {}
            override fun close() {}
        }
        val ptsFmt = codec.pointsFormat() as SimpleTextPointsFormat
        ptsFmt.fieldsWriter(writeState).use { pw ->
            pw.writeField(fiPt, ptLookup)
            pw.finish()
        }
        ptsFmt.fieldsReader(readState).use { pr ->
            pr.checkIntegrity()
            val pv = assertNotNull((pr as Lucene90PointsWriter.PointValuesLookup).getValues("pt"))
            assertEquals(ptCount.toLong(), pv.size)
            val hits = pv.rangeQuery(NumericPointUtils.encodeInt(500), NumericPointUtils.encodeInt(510))
            assertEquals(11, hits.size)
        }

        // 7. KNN Vectors (.gri/.vec) for float32, float16, and byte
        val knnFmt = codec.knnVectorsFormat() as SimpleTextKnnVectorsFormat
        knnFmt.fieldsWriter(writeState).use { kw ->
            val fw = kw.addField(fiVecF) as KnnFieldVectorsWriter<FloatArray>
            fw.addValue(1, floatArrayOf(1.5f, -2.5f))
            val hw = kw.addField(fiVecH) as KnnFieldVectorsWriter<ShortArray>
            hw.addValue(2, shortArrayOf(100, -200))
            val bw = kw.addField(fiVecB) as KnnFieldVectorsWriter<ByteArray>
            bw.addValue(3, byteArrayOf(-10, 42))
            kw.flush(maxDoc, null)
            kw.finish()
        }
        knnFmt.fieldsReader(readState).use { kr ->
            val sr = kr as SimpleTextKnnVectorsReader
            sr.checkIntegrity()
            assertEquals(1, sr.getVectorCount(fiVecF))
            val fvs = assertNotNull(sr.getFloatVectorValues("vec_f"))
            assertEquals(1, fvs.ordToDoc(0))
            assertContentEquals(floatArrayOf(1.5f, -2.5f), fvs.vectorValue(0))
            val hvs = assertNotNull(sr.getFloat16VectorValues("vec_h"))
            assertEquals(2, hvs.ordToDoc(0))
            assertContentEquals(shortArrayOf(100, -200), hvs.vectorValue(0))
            val bvs = assertNotNull(sr.getByteVectorValues("vec_b"))
            assertEquals(3, bvs.ordToDoc(0))
            assertContentEquals(byteArrayOf(-10, 42), bvs.vectorValue(0))
        }
    }

    private fun numericDv(maxDoc: Int, valueAt: (Int) -> Long?): NumericDocValues = object : NumericDocValues() {
        private var d = -1
        private var cur = 0L
        override fun docID() = d
        override fun cost() = maxDoc.toLong()
        override fun nextDoc(): Int {
            while (++d < maxDoc) {
                val v = valueAt(d)
                if (v != null) {
                    cur = v
                    return d
                }
            }
            d = NO_MORE_DOCS
            return d
        }
        override fun advance(target: Int) = slowAdvance(target)
        override fun advanceExact(target: Int): Boolean {
            d = target
            val v = valueAt(target)
            if (v != null) {
                cur = v
                return true
            }
            return false
        }
        override fun longValue() = cur
    }
}
