package com.oddlyclever.kucene.compat.lucene.codecs

import com.oddlyclever.kucene.compat.lucene.BkdConfig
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
import com.oddlyclever.kucene.compat.lucene.copyInto
import com.oddlyclever.kucene.compat.lucene.toKucene
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.IOContext
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesType as StoreDocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo as StoreFieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos as StoreFieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.IndexOptions as StoreIndexOptions
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SegmentInfo as StoreSegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState as StoreSegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState as StoreSegmentWriteState
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import com.oddlyclever.kucene.store.index.VectorEncoding as StoreVectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PayloadAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.codecs.Codec as LuceneCodec
import org.apache.lucene.codecs.DocValuesProducer as LuceneDocValuesProducer
import org.apache.lucene.codecs.NormsProducer as LuceneNormsProducer
import org.apache.lucene.codecs.PointsReader as LucenePointsReader
import org.apache.lucene.codecs.simpletext.SimpleTextCodec as LuceneSimpleTextCodec
import org.apache.lucene.document.BinaryDocValuesField
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.DoubleField
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.FloatField
import org.apache.lucene.document.IntField
import org.apache.lucene.document.IntPoint
import org.apache.lucene.document.KnnByteVectorField
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.LongField
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.document.StoredField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.index.BinaryDocValues as LuceneBinaryDocValues
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.DocValuesSkipIndexType
import org.apache.lucene.index.DocValuesType as LuceneDocValuesType
import org.apache.lucene.index.FieldInfo as LuceneFieldInfo
import org.apache.lucene.index.FieldInfos as LuceneFieldInfos
import org.apache.lucene.index.IndexOptions as LuceneIndexOptions
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.NumericDocValues as LuceneNumericDocValues
import org.apache.lucene.index.PointValues as LucenePointValues
import org.apache.lucene.index.PostingsEnum as LucenePostingsEnum
import org.apache.lucene.index.SegmentCommitInfo as LuceneSegmentCommitInfo
import org.apache.lucene.index.SegmentInfo as LuceneSegmentInfo
import org.apache.lucene.index.SegmentInfos as LuceneSegmentInfos
import org.apache.lucene.index.SegmentReadState as LuceneSegmentReadState
import org.apache.lucene.index.SegmentWriteState as LuceneSegmentWriteState
import org.apache.lucene.index.SortedDocValues as LuceneSortedDocValues
import org.apache.lucene.index.SortedNumericDocValues as LuceneSortedNumericDocValues
import org.apache.lucene.index.SortedSetDocValues as LuceneSortedSetDocValues
import org.apache.lucene.index.Term
import org.apache.lucene.index.VectorEncoding as LuceneVectorEncoding
import org.apache.lucene.index.VectorSimilarityFunction as LuceneVectorSimilarityFunction
import org.apache.lucene.search.AcceptDocs
import org.apache.lucene.search.DocIdSetIterator as LuceneDocIdSetIterator
import org.apache.lucene.search.TopKnnCollector
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext as LuceneIOContext
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.IOUtils
import org.apache.lucene.util.Version

class LuceneSimpleTextParityTest {

    @Test
    fun simpleTextPublicClassParityMatchesLucene106() {
        val luceneSimpleTextPackage = LuceneSimpleTextCodec::class.java.packageName
        val expected16 = listOf(
            "SimpleTextCodec",
            "SimpleTextCompoundFormat",
            "SimpleTextFieldInfosFormat",
            "SimpleTextKnnVectorsFormat",
            "SimpleTextKnnVectorsReader",
            "SimpleTextKnnVectorsWriter",
            "SimpleTextLiveDocsFormat",
            "SimpleTextNormsFormat",
            "SimpleTextPointsFormat",
            "SimpleTextSegmentInfoFormat",
            "SimpleTextStoredFieldsFormat",
            "SimpleTextStoredFieldsReader",
            "SimpleTextStoredFieldsWriter",
            "SimpleTextTermVectorsFormat",
            "SimpleTextTermVectorsReader",
            "SimpleTextTermVectorsWriter",
        )
        assertEquals("org.apache.lucene.codecs.simpletext", luceneSimpleTextPackage)
        assertEquals(LuceneSimpleTextCodec().name, SimpleTextCodec().getName())
        assertEquals(
            org.apache.lucene.codecs.simpletext.SimpleTextKnnVectorsFormat().name,
            SimpleTextKnnVectorsFormat().getName(),
        )
        val kClasses = listOf(
            SimpleTextCodec::class.simpleName,
            SimpleTextCompoundFormat::class.simpleName,
            SimpleTextFieldInfosFormat::class.simpleName,
            SimpleTextKnnVectorsFormat::class.simpleName,
            SimpleTextKnnVectorsReader::class.simpleName,
            SimpleTextKnnVectorsWriter::class.simpleName,
            SimpleTextLiveDocsFormat::class.simpleName,
            SimpleTextNormsFormat::class.simpleName,
            SimpleTextPointsFormat::class.simpleName,
            SimpleTextSegmentInfoFormat::class.simpleName,
            SimpleTextStoredFieldsFormat::class.simpleName,
            SimpleTextStoredFieldsReader::class.simpleName,
            SimpleTextStoredFieldsWriter::class.simpleName,
            SimpleTextTermVectorsFormat::class.simpleName,
            SimpleTextTermVectorsReader::class.simpleName,
            SimpleTextTermVectorsWriter::class.simpleName,
        )
        assertEquals(expected16, kClasses)
    }

    @Test
    fun simpleTextFullIndexLuceneWritesKuceneReads() {
        val rng = Random(0x1060_254L)
        val numDocs = 60
        val lDir = ByteBuffersDirectory()

        val tvRichType = FieldType().apply {
            setIndexOptions(LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS)
            setTokenized(true)
            setStored(false)
            setStoreTermVectors(true)
            setStoreTermVectorPositions(true)
            setStoreTermVectorOffsets(true)
            setStoreTermVectorPayloads(true)
            freeze()
        }
        val dfType = FieldType().apply {
            setIndexOptions(LuceneIndexOptions.DOCS_AND_FREQS)
            setTokenized(true)
            setOmitNorms(false)
            setStored(false)
            freeze()
        }

        StandardAnalyzer().use { analyzer ->
            IndexWriter(
                lDir,
                IndexWriterConfig(analyzer).setCodec(LuceneSimpleTextCodec()).setUseCompoundFile(false),
            ).use { iw ->
                for (docId in 0 until numDocs) {
                    val doc = LuceneDocument()
                    doc.add(LuceneStringField("id", docId.toString(), LuceneField.Store.YES))

                    // Postings across DOCS, DOCS_AND_FREQS, and FULL+payloads+TVs (some with df > 32)
                    val tokens = ArrayList<Triple<String, Int, ByteArray?>>()
                    if (docId % 2 == 0 || docId > 40) {
                        tokens.add(Triple("heavy_skip", 1, byteArrayOf(docId.toByte(), 0x0A, 0x5C)))
                    }
                    repeat(1 + (docId % 3)) { rep ->
                        tokens.add(Triple("tok_${(docId + rep * 7) % 19}", 1, byteArrayOf(rep.toByte(), 0x7E)))
                    }
                    doc.add(LuceneField("rich", tokenStreamOf(tokens), tvRichType))
                    doc.add(
                        LuceneField(
                            "df_field",
                            tokenStreamOf(listOf(Triple("common", 1, null), Triple("rare_$docId", 1, null))),
                            dfType,
                        ),
                    )

                    // DocValues (all 5 types, some missing, special extremes)
                    if (docId == 0) {
                        doc.add(NumericDocValuesField("dv_num", Long.MIN_VALUE))
                    } else if (docId == 1) {
                        doc.add(NumericDocValuesField("dv_num", Long.MAX_VALUE))
                    } else if (docId % 5 != 0) {
                        doc.add(NumericDocValuesField("dv_num", docId * 17L - 400L))
                    }
                    if (docId % 4 != 0) {
                        doc.add(BinaryDocValuesField("dv_bin", LuceneBytesRef("bin\n$docId\\end")))
                    }
                    doc.add(SortedDocValuesField("dv_sorted", LuceneBytesRef("grp_${docId % 7}")))
                    if (docId % 3 != 0) {
                        doc.add(SortedNumericDocValuesField("dv_snum", docId.toLong() - 50L))
                        doc.add(SortedNumericDocValuesField("dv_snum", docId * 3L))
                    }
                    if (docId % 2 == 0) {
                        doc.add(SortedSetDocValuesField("dv_sset", LuceneBytesRef("tag_${docId % 5}")))
                        doc.add(SortedSetDocValuesField("dv_sset", LuceneBytesRef("cat_${docId % 4}")))
                    }

                    // Stored fields (all 6 types including escaped newline/backslash)
                    doc.add(StoredField("sf_str", "line1\nline2\\$docId"))
                    doc.add(StoredField("sf_bin", byteArrayOf(0x00, 0x0A, 0x5C, docId.toByte())))
                    doc.add(IntField("sf_int", docId * -13, LuceneField.Store.YES))
                    doc.add(LongField("sf_long", 1_000_000_000_000L + docId, LuceneField.Store.YES))
                    doc.add(FloatField("sf_float", docId * 1.25f, LuceneField.Store.YES))
                    doc.add(DoubleField("sf_double", docId * -0.5, LuceneField.Store.YES))

                    // Points: 10 per doc => 600 points (> 512 leaf split)
                    repeat(10) { k ->
                        doc.add(IntPoint("pt_1d", docId * 10 + k))
                    }

                    // KNN Vectors: dense float32 + sparse byte
                    doc.add(KnnFloatVectorField("vec_f", floatArrayOf(rng.nextFloat(), docId.toFloat()), LuceneVectorSimilarityFunction.COSINE))
                    if (docId % 2 == 0) {
                        doc.add(KnnByteVectorField("vec_b", byteArrayOf((docId * 3).toByte(), (docId - 30).toByte()), LuceneVectorSimilarityFunction.EUCLIDEAN))
                    }

                    iw.addDocument(doc)
                }
                iw.forceMerge(1)
                iw.deleteDocuments(Term("id", "0"), Term("id", "7"), Term("id", "42"))
                iw.commit()
            }
        }

        val kDir = lDir.toKucene()
        val lCommit = LuceneSegmentInfos.readLatestCommit(lDir).info(0)
        val segName = lCommit.info.name
        val segId = lCommit.info.id
        val kCodec = SimpleTextCodec()

        // SegmentInfo + FieldInfos + LiveDocs
        val kSi = kCodec.segmentInfoFormat().read(kDir, segName, segId, IOContext.DEFAULT)
        assertEquals(numDocs, kSi.maxDoc)
        val kInfos = kCodec.fieldInfosFormat().read(kDir, kSi, "", IOContext.DEFAULT)
        assertEquals(lCommit.info.files().sorted(), kSi.files.sorted())

        val kLive = kCodec.liveDocsFormat().readLiveDocs(kDir, kSi, lCommit.delGen, IOContext.DEFAULT)
        DirectoryReader.open(lDir).use { lReader ->
            val lLeaf = lReader.leaves().single().reader()
            val lLive = assertNotNull(lLeaf.liveDocs)
            for (d in 0 until numDocs) {
                assertEquals(lLive.get(d), kLive.get(d), "liveDocs mismatch at doc=$d")
            }

            val kReadState = StoreSegmentReadState(kDir, kSi, kInfos)

            // Postings + skip advance() + Norms
            kCodec.normsFormat().normsProducer(kReadState).use { kNorms ->
                kNorms.checkIntegrity()
                val kNormRich = assertNotNull(kNorms.getNorms(kInfos.fieldInfo("rich")!!))
                val lNormRich = assertNotNull(lLeaf.getNormValues("rich"))
                for (d in 0 until numDocs) {
                    assertEquals(lNormRich.advanceExact(d), kNormRich.advanceExact(d))
                    if (lNormRich.docID() == d) {
                        assertEquals(lNormRich.longValue(), kNormRich.longValue())
                    }
                }
            }

            kCodec.postingsFormat().fieldsProducer(kReadState).use { kPostings ->
                kPostings.checkIntegrity()
                for (fieldName in listOf("id", "rich", "df_field")) {
                    val lTerms = assertNotNull(lLeaf.terms(fieldName))
                    val kTerms = assertNotNull(kPostings.terms(fieldName))
                    assertEquals(lTerms.size(), kTerms.size())
                    val lTe = lTerms.iterator()
                    val kTe = kTerms.iterator()
                    while (true) {
                        val lt = lTe.next()
                        val kt = kTe.next()
                        if (lt == null) {
                            assertNull(kt)
                            break
                        }
                        assertEquals(lt.utf8ToString(), kt)
                        assertEquals(lTe.docFreq(), kTe.docFreq())
                        val fi = kInfos.fieldInfo(fieldName)!!
                        val lPe = lTe.postings(null, if (fi.indexOptions.hasPos) LucenePostingsEnum.ALL.toInt() else LucenePostingsEnum.FREQS.toInt())
                        val kPe = kTe.postings(if (fi.indexOptions.hasPos) PostingsEnum.ALL else PostingsEnum.FREQS)
                        while (true) {
                            val ld = lPe.nextDoc()
                            val kd = kPe.nextDoc()
                            assertEquals(ld, kd)
                            if (ld == DocIdSetIterator.NO_MORE_DOCS) break
                            if (fi.indexOptions.hasFreqs) {
                                assertEquals(lPe.freq(), kPe.freq())
                                if (fi.indexOptions.hasPos) {
                                    repeat(lPe.freq()) {
                                        assertEquals(lPe.nextPosition(), kPe.nextPosition())
                                        if (fi.indexOptions == StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS) {
                                            assertEquals(lPe.startOffset(), kPe.startOffset())
                                            assertEquals(lPe.endOffset(), kPe.endOffset())
                                        }
                                        if (fi.storePayloads) {
                                            val lp = lPe.payload?.let { it.bytes.copyOfRange(it.offset, it.offset + it.length) }
                                            assertContentEquals(lp, kPe.payload())
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (fieldName == "rich") {
                        assertTrue(kTe.seekExact("heavy_skip"))
                        assertTrue(lTe.seekExact(LuceneBytesRef("heavy_skip")))
                        val kAdv = kTe.postings(PostingsEnum.ALL)
                        val lAdv = lTe.postings(null, LucenePostingsEnum.ALL.toInt())
                        for (t in intArrayOf(5, 16, 44, 58)) {
                            assertEquals(lAdv.advance(t), kAdv.advance(t))
                        }
                    }
                }
            }

            // DocValues (.dat)
            kCodec.docValuesFormat().fieldsProducer(kReadState).use { kDvs ->
                kDvs.checkIntegrity()
                val kNum = assertNotNull(kDvs.getNumeric(kInfos.fieldInfo("dv_num")!!))
                val lNum = assertNotNull(lLeaf.getNumericDocValues("dv_num"))
                for (d in 0 until numDocs) {
                    assertEquals(lNum.advanceExact(d), kNum.advanceExact(d))
                    if (lNum.docID() == d && d % 5 != 0) assertEquals(lNum.longValue(), kNum.longValue())
                }
                val kBin = assertNotNull(kDvs.getBinary(kInfos.fieldInfo("dv_bin")!!))
                val lBin = assertNotNull(lLeaf.getBinaryDocValues("dv_bin"))
                for (d in 0 until numDocs) {
                    assertEquals(lBin.advanceExact(d), kBin.advanceExact(d))
                    if (d % 4 != 0) {
                        val lBytes = lBin.binaryValue().let { it.bytes.copyOfRange(it.offset, it.offset + it.length) }
                        assertContentEquals(lBytes, kBin.binaryValue())
                    }
                }
                val kSorted = assertNotNull(kDvs.getSorted(kInfos.fieldInfo("dv_sorted")!!))
                val lSorted = assertNotNull(lLeaf.getSortedDocValues("dv_sorted"))
                for (d in 0 until numDocs) {
                    assertTrue(kSorted.advanceExact(d))
                    assertTrue(lSorted.advanceExact(d))
                    assertEquals(lSorted.lookupOrd(lSorted.ordValue()).utf8ToString(), kSorted.stringValue())
                }
                val kSNum = assertNotNull(kDvs.getSortedNumeric(kInfos.fieldInfo("dv_snum")!!))
                val lSNum = assertNotNull(lLeaf.getSortedNumericDocValues("dv_snum"))
                for (d in 0 until numDocs) {
                    assertEquals(lSNum.advanceExact(d), kSNum.advanceExact(d))
                    if (d % 3 != 0) {
                        val expected = LongArray(lSNum.docValueCount()) { lSNum.nextValue() }
                        assertContentEquals(expected, kSNum.longValues())
                    }
                }
                val kSSet = assertNotNull(kDvs.getSortedSet(kInfos.fieldInfo("dv_sset")!!))
                val lSSet = assertNotNull(lLeaf.getSortedSetDocValues("dv_sset"))
                for (d in 0 until numDocs) {
                    assertEquals(lSSet.advanceExact(d), kSSet.advanceExact(d))
                    if (d % 2 == 0) {
                        val expected = List(lSSet.docValueCount()) { lSSet.lookupOrd(lSSet.nextOrd()).utf8ToString() }
                        assertEquals(expected, kSSet.stringValues())
                    }
                }
            }

            // StoredFields (.fld)
            val lSf = lLeaf.storedFields()
            (kCodec.storedFieldsFormat().fieldsReader(kDir, kSi, kInfos, IOContext.DEFAULT) as SimpleTextStoredFieldsReader).use { kSf ->
                kSf.checkIntegrity()
                for (d in 0 until numDocs) {
                    val ld = lSf.document(d)
                    val kd = kSf.document(d)
                    assertEquals(ld.get("sf_str"), kd.get("sf_str"))
                    assertContentEquals(ld.getBinaryValue("sf_bin").let { it.bytes.copyOfRange(it.offset, it.offset + it.length) },
                        (kd.fields.first { it.name == "sf_bin" }.value as StoredValue.Binary).value)
                    assertEquals(ld.getField("sf_int").numericValue().toInt(), (kd.fields.first { it.name == "sf_int" }.value as StoredValue.IntVal).value)
                    assertEquals(ld.getField("sf_long").numericValue().toLong(), (kd.fields.first { it.name == "sf_long" }.value as StoredValue.LongVal).value)
                    assertEquals(ld.getField("sf_float").numericValue().toFloat().toRawBits(),
                        (kd.fields.first { it.name == "sf_float" }.value as StoredValue.FloatVal).value.toRawBits())
                    assertEquals(ld.getField("sf_double").numericValue().toDouble().toRawBits(),
                        (kd.fields.first { it.name == "sf_double" }.value as StoredValue.DoubleVal).value.toRawBits())
                }
            }

            // TermVectors (.tvc)
            val lTv = lLeaf.termVectors()
            (kCodec.termVectorsFormat().vectorsReader(kDir, kSi, kInfos, IOContext.DEFAULT) as SimpleTextTermVectorsReader).use { kTv ->
                kTv.checkIntegrity()
                for (d in 0 until numDocs) {
                    val lt = assertNotNull(lTv.get(d, "rich"))
                    val kt = assertNotNull(kTv.get(d, "rich"))
                    assertEquals(lt.size(), kt.size())
                }
            }

            // Points (.dim/.dii)
            kCodec.pointsFormat().fieldsReader(kReadState).use { kPts ->
                kPts.checkIntegrity()
                val kPv = assertNotNull((kPts as Lucene90PointsWriter.PointValuesLookup).getValues("pt_1d"))
                val lPv = assertNotNull(lLeaf.getPointValues("pt_1d"))
                assertEquals(lPv.size(), kPv.size)
                assertContentEquals(IntArray(11) { 250 + it }.map { it / 10 }.distinct().sorted().toIntArray(),
                    kPv.rangeQuery(NumericPointUtils.encodeInt(250), NumericPointUtils.encodeInt(260)).sortedArray())
            }

            // KNN Vectors (.gri/.vec)
            kCodec.knnVectorsFormat().fieldsReader(kReadState).use { kVec ->
                (kVec as SimpleTextKnnVectorsReader).checkIntegrity()
                val kf = assertNotNull(kVec.getFloatVectorValues("vec_f"))
                val lf = assertNotNull(lLeaf.getFloatVectorValues("vec_f"))
                assertEquals(lf.size(), kf.size())
                for (ord in 0 until lf.size()) {
                    assertContentEquals(lf.vectorValue(ord), kf.vectorValue(ord))
                }
                val kb = assertNotNull(kVec.getByteVectorValues("vec_b"))
                val lb = assertNotNull(lLeaf.getByteVectorValues("vec_b"))
                assertEquals(lb.size(), kb.size())
                for (ord in 0 until lb.size()) {
                    assertEquals(lb.ordToDoc(ord), kb.ordToDoc(ord))
                    assertContentEquals(lb.vectorValue(ord), kb.vectorValue(ord))
                }
            }
        }

        // Also test Lucene compound file (.scf) written by Lucene -> read by Kucene SimpleTextCompoundFormat
        val lCfsDir = ByteBuffersDirectory()
        StandardAnalyzer().use { analyzer ->
            IndexWriter(
                lCfsDir,
                IndexWriterConfig(analyzer).setCodec(LuceneSimpleTextCodec()).setUseCompoundFile(true),
            ).use { iw ->
                iw.addDocument(LuceneDocument().apply { add(LuceneStringField("id", "cfs_doc", LuceneField.Store.YES)) })
                iw.commit()
            }
        }
        val lCfsCommit = LuceneSegmentInfos.readLatestCommit(lCfsDir).info(0)
        val kCfsDir = lCfsDir.toKucene()
        val kCfsSi = kCodec.segmentInfoFormat().read(kCfsDir, lCfsCommit.info.name, lCfsCommit.info.id, IOContext.DEFAULT)
        assertTrue(kCfsSi.useCompoundFile)
        kCodec.compoundFormat().getCompoundReader(kCfsDir, kCfsSi).use { cr ->
            assertTrue(cr.listAll().isNotEmpty())
            val fiFromCfs = kCodec.fieldInfosFormat().read(cr, kCfsSi, "", IOContext.DEFAULT)
            assertNotNull(fiFromCfs.fieldInfo("id"))
        }
        lCfsDir.close()
        lDir.close()
    }

    @Test
    fun simpleTextMetadataAndCompoundKuceneWritesLuceneReads() {
        val kCodec = SimpleTextCodec()
        val lCodec = LuceneSimpleTextCodec()
        val kDir = ByteArrayDirectory()
        val segId = ByteArray(16) { (it + 21).toByte() }
        val maxDoc = 10
        val kInfos = StoreFieldInfos(
            listOf(
                StoreFieldInfo("f1", 0, StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS, storeTermVector = true, omitNorms = false, storePayloads = true),
                StoreFieldInfo("f2", 1, StoreIndexOptions.NONE, docValuesType = StoreDocValuesType.NUMERIC, omitNorms = true, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 4),
            ),
        )
        val kSi = StoreSegmentInfo("_kw0", segId, maxDoc, SimpleTextCodec.NAME, files = setOf("_kw0.inf"))
        kCodec.fieldInfosFormat().write(kDir, kSi, "", kInfos, IOContext.DEFAULT)
        kCodec.segmentInfoFormat().write(kDir, kSi, IOContext.DEFAULT)
        val bits = FixedBitSet(maxDoc).apply {
            set(0); set(2); set(5); set(9)
        }
        kCodec.liveDocsFormat().writeLiveDocs(bits, kDir, kSi, 6, 2L, IOContext.DEFAULT)
        kCodec.compoundFormat().write(kDir, kSi.copy(files = setOf("_kw0.inf", "_kw0.si")), IOContext.DEFAULT)

        val lDir = kuceneToLucene(kDir)
        val lSi = lCodec.segmentInfoFormat().read(lDir, "_kw0", segId, LuceneIOContext.READONCE)
        assertEquals(maxDoc, lSi.maxDoc())
        val lInfos = lCodec.fieldInfosFormat().read(lDir, lSi, "", LuceneIOContext.READONCE)
        assertEquals(2, lInfos.size())
        assertEquals(LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS, lInfos.fieldInfo("f1")!!.indexOptions)
        assertTrue(lInfos.fieldInfo("f1")!!.hasPayloads())
        assertEquals(LuceneDocValuesType.NUMERIC, lInfos.fieldInfo("f2")!!.docValuesType)

        val lCommitInfo = LuceneSegmentCommitInfo(lSi, 6, 0, 2L, -1L, -1L, ByteArray(16))
        val lLive = lCodec.liveDocsFormat().readLiveDocs(lDir, lCommitInfo, LuceneIOContext.READONCE)
        for (d in 0 until maxDoc) assertEquals(bits.get(d), lLive.get(d))

        lCodec.compoundFormat().getCompoundReader(lDir, lSi).use { lCr ->
            assertEquals(setOf("_kw0.inf", "_kw0.si"), lCr.listAll().toSet())
        }
        lDir.close()
    }

    @Test
    fun simpleTextPostingsAndSkipListsKuceneWritesLuceneReads() {
        val kCodec = SimpleTextCodec()
        val lCodec = LuceneSimpleTextCodec()
        val kDir = ByteArrayDirectory()
        val segId = ByteArray(16) { (it + 31).toByte() }
        val maxDoc = 50
        val fiDocs = StoreFieldInfo("docs_only", 0, StoreIndexOptions.DOCS, omitNorms = true)
        val fiFull = StoreFieldInfo("full", 1, StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS, omitNorms = true, storePayloads = true)
        val infos = StoreFieldInfos(listOf(fiDocs, fiFull))
        val si = StoreSegmentInfo("_kp0", segId, maxDoc, SimpleTextCodec.NAME)

        val docsAlpha = (0 until maxDoc).filter { it % 2 == 0 || it > 30 } // df=40 > 8 (multi-level skips)
        val kFields = object : Fields() {
            override fun iterator(): Iterator<String> = listOf("docs_only", "full").iterator()
            override fun size(): Int = 2
            override fun terms(field: String): Terms? {
                val isFull = field == "full"
                return object : Terms() {
                    override fun size(): Long = 1L
                    override fun docCount(): Int = docsAlpha.size
                    override fun sumTotalTermFreq(): Long = if (isFull) docsAlpha.size * 2L else docsAlpha.size.toLong()
                    override fun hasFreqs(): Boolean = isFull
                    override fun hasPositions(): Boolean = isFull
                    override fun hasOffsets(): Boolean = isFull
                    override fun hasPayloads(): Boolean = isFull
                    override fun iterator(): TermsEnum = object : TermsEnum() {
                        private var step = -1
                        override fun next(): String? = if (++step == 0) "skip_term" else null
                        override fun seekCeil(term: String) = error("unused")
                        override fun term(): String = "skip_term"
                        override fun docFreq(): Int = docsAlpha.size
                        override fun totalTermFreq(): Long = if (isFull) docsAlpha.size * 2L else docsAlpha.size.toLong()
                        override fun postings(flags: Int): PostingsEnum = object : PostingsEnum() {
                            private var idx = -1
                            private var pIdx = -1
                            override fun docID() = when {
                                idx < 0 -> -1
                                idx >= docsAlpha.size -> NO_MORE_DOCS
                                else -> docsAlpha[idx]
                            }
                            override fun nextDoc(): Int {
                                idx++; pIdx = -1; return docID()
                            }
                            override fun advance(target: Int) = slowAdvance(target)
                            override fun cost() = docsAlpha.size.toLong()
                            override fun freq() = if (isFull) 2 else 1
                            override fun nextPosition(): Int {
                                pIdx++; return pIdx * 3 + 1
                            }
                            override fun startOffset() = pIdx * 10
                            override fun endOffset() = pIdx * 10 + 4
                            override fun payload() = byteArrayOf(docID().toByte(), pIdx.toByte())
                        }
                    }
                }
            }
        }

        val writeState = StoreSegmentWriteState(InfoStream.NO_OUTPUT, kDir, si, infos)
        kCodec.postingsFormat().fieldsConsumer(writeState).use { it.write(kFields, null) }

        val lDir = kuceneToLucene(kDir)
        val lSi = LuceneSegmentInfo(lDir, Version.LATEST, Version.LATEST, "_kp0", maxDoc, false, false, lCodec, emptyMap(), segId, emptyMap(), null)
        val lInfos = toLuceneFieldInfos(infos)
        val lReadState = LuceneSegmentReadState(lDir, lSi, lInfos, LuceneIOContext.READONCE, "")
        lCodec.postingsFormat().fieldsProducer(lReadState).use { lp ->
            lp.checkIntegrity()
            for (name in listOf("docs_only", "full")) {
                val te = assertNotNull(lp.terms(name)).iterator()
                assertTrue(te.seekExact(LuceneBytesRef("skip_term")))
                assertEquals(docsAlpha.size, te.docFreq())
                val pe = te.postings(null, if (name == "full") LucenePostingsEnum.ALL.toInt() else LucenePostingsEnum.NONE.toInt())
                for (expectedDoc in docsAlpha) {
                    assertEquals(expectedDoc, pe.nextDoc())
                    if (name == "full") {
                        assertEquals(2, pe.freq())
                        for (p in 0 until 2) {
                            assertEquals(p * 3 + 1, pe.nextPosition())
                            assertEquals(p * 10, pe.startOffset())
                            assertEquals(p * 10 + 4, pe.endOffset())
                            val pay = pe.payload.let { it.bytes.copyOfRange(it.offset, it.offset + it.length) }
                            assertContentEquals(byteArrayOf(expectedDoc.toByte(), p.toByte()), pay)
                        }
                    }
                }
                assertEquals(LuceneDocIdSetIterator.NO_MORE_DOCS, pe.nextDoc())

                // Exercise Lucene skip reader advance()
                val adv = te.postings(null, LucenePostingsEnum.FREQS.toInt())
                for (t in intArrayOf(9, 25, 37, 49)) {
                    val expected = docsAlpha.firstOrNull { it >= t } ?: LuceneDocIdSetIterator.NO_MORE_DOCS
                    assertEquals(expected, adv.advance(t))
                }
            }
        }
        lDir.close()
    }

    @Test
    fun simpleTextDocValuesAndNormsKuceneWritesLuceneReads() {
        val kCodec = SimpleTextCodec()
        val lCodec = LuceneSimpleTextCodec()
        val kDir = ByteArrayDirectory()
        val segId = ByteArray(16) { (it + 41).toByte() }
        val maxDoc = 20
        val fiNum = StoreFieldInfo("dv_num", 0, docValuesType = StoreDocValuesType.NUMERIC, omitNorms = false)
        val fiBin = StoreFieldInfo("dv_bin", 1, docValuesType = StoreDocValuesType.BINARY, omitNorms = true)
        val fiSorted = StoreFieldInfo("dv_sorted", 2, docValuesType = StoreDocValuesType.SORTED, omitNorms = true)
        val fiSNum = StoreFieldInfo("dv_snum", 3, docValuesType = StoreDocValuesType.SORTED_NUMERIC, omitNorms = true)
        val fiSSet = StoreFieldInfo("dv_sset", 4, docValuesType = StoreDocValuesType.SORTED_SET, omitNorms = true)
        val fiIndexed = StoreFieldInfo("normed", 5, StoreIndexOptions.DOCS_AND_FREQS, omitNorms = false)
        val infos = StoreFieldInfos(listOf(fiNum, fiBin, fiSorted, fiSNum, fiSSet, fiIndexed))
        val si = StoreSegmentInfo("_kd0", segId, maxDoc, SimpleTextCodec.NAME)
        val writeState = StoreSegmentWriteState(InfoStream.NO_OUTPUT, kDir, si, infos)

        val normsProd = object : NormsProducer() {
            override fun getNorms(field: StoreFieldInfo): NumericDocValues? =
                if (field.name == "normed") numericDv(maxDoc) { d -> (d * 3 + 1).toLong() } else null
            override fun checkIntegrity() {}
            override fun close() {}
        }
        kCodec.normsFormat().normsConsumer(writeState).use { it.addNormsField(fiIndexed, normsProd) }

        val kDvProd = object : DocValuesProducer() {
            override fun getNumeric(field: StoreFieldInfo): NumericDocValues? =
                numericDv(maxDoc) { d -> if (d == 0) Long.MIN_VALUE else if (d == 1) Long.MAX_VALUE else if (d % 5 == 0) null else d * 11L }
            override fun getBinary(field: StoreFieldInfo): BinaryDocValues? = object : BinaryDocValues() {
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
                override fun binaryValue() = byteArrayOf(0x0A, d.toByte(), 0x5C)
            }
            override fun getSorted(field: StoreFieldInfo): SortedDocValues? = object : SortedDocValues() {
                private var d = -1
                override fun docID() = d
                override fun cost() = maxDoc.toLong()
                override fun nextDoc() = if (++d < maxDoc) d else NO_MORE_DOCS.also { d = it }
                override fun advance(target: Int) = slowAdvance(target)
                override fun advanceExact(target: Int) = true.also { d = target }
                override fun stringValue() = "term_${(d * 3) % 7}"
            }
            override fun getSortedNumeric(field: StoreFieldInfo): SortedNumericDocValues? = object : SortedNumericDocValues() {
                private var d = -1
                override fun docID() = d
                override fun cost() = maxDoc.toLong()
                override fun nextDoc() = if (++d < maxDoc) d else NO_MORE_DOCS.also { d = it }
                override fun advance(target: Int) = slowAdvance(target)
                override fun advanceExact(target: Int) = true.also { d = target }
                override fun longValues() = if (d % 2 == 0) longArrayOf(d.toLong(), d * 5L) else longArrayOf(d.toLong())
            }
            override fun getSortedSet(field: StoreFieldInfo): SortedSetDocValues? = object : SortedSetDocValues() {
                private var d = -1
                override fun docID() = d
                override fun cost() = maxDoc.toLong()
                override fun nextDoc() = if (++d < maxDoc) d else NO_MORE_DOCS.also { d = it }
                override fun advance(target: Int) = slowAdvance(target)
                override fun advanceExact(target: Int) = true.also { d = target }
                override fun stringValues() = listOf("a_${d % 4}", "b_${d % 3}")
            }
            override fun checkIntegrity() {}
            override fun close() {}
        }
        kCodec.docValuesFormat().fieldsConsumer(writeState).use { c ->
            c.addNumericField(fiNum, kDvProd)
            c.addBinaryField(fiBin, kDvProd)
            c.addSortedField(fiSorted, kDvProd)
            c.addSortedNumericField(fiSNum, kDvProd)
            c.addSortedSetField(fiSSet, kDvProd)
        }

        val lDir = kuceneToLucene(kDir)
        val lSi = LuceneSegmentInfo(lDir, Version.LATEST, Version.LATEST, "_kd0", maxDoc, false, false, lCodec, emptyMap(), segId, emptyMap(), null)
        val lInfos = toLuceneFieldInfos(infos)
        val lReadState = LuceneSegmentReadState(lDir, lSi, lInfos, LuceneIOContext.READONCE, "")

        lCodec.normsFormat().normsProducer(lReadState).use { lNorms ->
            lNorms.checkIntegrity()
            val lN = assertNotNull(lNorms.getNorms(lInfos.fieldInfo("normed")!!))
            for (d in 0 until maxDoc) {
                assertTrue(lN.advanceExact(d))
                assertEquals((d * 3 + 1).toLong(), lN.longValue())
            }
        }
        lCodec.docValuesFormat().fieldsProducer(lReadState).use { lDvs ->
            lDvs.checkIntegrity()
            val lNum = assertNotNull(lDvs.getNumeric(lInfos.fieldInfo("dv_num")!!))
            assertTrue(lNum.advanceExact(0)); assertEquals(Long.MIN_VALUE, lNum.longValue())
            assertTrue(lNum.advanceExact(1)); assertEquals(Long.MAX_VALUE, lNum.longValue())
            val lBin = assertNotNull(lDvs.getBinary(lInfos.fieldInfo("dv_bin")!!))
            assertTrue(lBin.advanceExact(2))
            assertContentEquals(byteArrayOf(0x0A, 2, 0x5C), lBin.binaryValue().let { it.bytes.copyOfRange(it.offset, it.offset + it.length) })
            val lSrt = assertNotNull(lDvs.getSorted(lInfos.fieldInfo("dv_sorted")!!))
            assertTrue(lSrt.advanceExact(4)); assertEquals("term_${(4 * 3) % 7}", lSrt.lookupOrd(lSrt.ordValue()).utf8ToString())
            val lSNum = assertNotNull(lDvs.getSortedNumeric(lInfos.fieldInfo("dv_snum")!!))
            assertTrue(lSNum.advanceExact(4)); assertEquals(2, lSNum.docValueCount()); assertEquals(4L, lSNum.nextValue()); assertEquals(20L, lSNum.nextValue())
            val lSSet = assertNotNull(lDvs.getSortedSet(lInfos.fieldInfo("dv_sset")!!))
            assertTrue(lSSet.advanceExact(5)); assertEquals(2, lSSet.docValueCount())
        }
        lDir.close()
    }

    @Test
    fun simpleTextStoredFieldsAndTermVectorsKuceneWritesLuceneReads() {
        val kCodec = SimpleTextCodec()
        val lCodec = LuceneSimpleTextCodec()
        val kDir = ByteArrayDirectory()
        val segId = ByteArray(16) { (it + 51).toByte() }
        val maxDoc = 5
        val fiStr = StoreFieldInfo("s_str", 0, StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS, storeTermVector = true, omitNorms = true, storePayloads = true)
        val fiBin = StoreFieldInfo("s_bin", 1, omitNorms = true)
        val fiInt = StoreFieldInfo("s_int", 2, omitNorms = true)
        val fiLng = StoreFieldInfo("s_lng", 3, omitNorms = true)
        val fiFlt = StoreFieldInfo("s_flt", 4, omitNorms = true)
        val fiDbl = StoreFieldInfo("s_dbl", 5, omitNorms = true)
        val infos = StoreFieldInfos(listOf(fiStr, fiBin, fiInt, fiLng, fiFlt, fiDbl))
        val si = StoreSegmentInfo("_ks0", segId, maxDoc, SimpleTextCodec.NAME)

        kCodec.storedFieldsFormat().fieldsWriter(kDir, si, IOContext.DEFAULT).use { w ->
            for (d in 0 until maxDoc) {
                w.startDocument()
                w.writeField(fiStr, StoredValue.Text("sf\n\\$d"))
                w.writeField(fiBin, StoredValue.Binary(byteArrayOf(0x0A, d.toByte(), 0x5C)))
                w.writeField(fiInt, StoredValue.IntVal(d - 10))
                w.writeField(fiLng, StoredValue.LongVal(5000L + d))
                w.writeField(fiFlt, StoredValue.FloatVal(d + 0.5f))
                w.writeField(fiDbl, StoredValue.DoubleVal(d * -2.25))
                w.finishDocument()
            }
            w.finish(maxDoc)
        }
        kCodec.termVectorsFormat().vectorsWriter(kDir, si, IOContext.DEFAULT).use { tvw ->
            for (d in 0 until maxDoc) {
                if (d == 2) {
                    tvw.startDocument(0)
                    tvw.finishDocument()
                } else {
                    tvw.startDocument(1)
                    tvw.startField(fiStr, 1, positions = true, offsets = true, payloads = true)
                    tvw.startTerm("tv_tok_$d".encodeToByteArray(), 1)
                    tvw.addPosition(1, 0, 8, byteArrayOf(0x0A, 0x77))
                    tvw.finishTerm()
                    tvw.finishField()
                    tvw.finishDocument()
                }
            }
            tvw.finish(maxDoc)
        }

        val lDir = kuceneToLucene(kDir)
        val lSi = LuceneSegmentInfo(lDir, Version.LATEST, Version.LATEST, "_ks0", maxDoc, false, false, lCodec, emptyMap(), segId, emptyMap(), null)
        val lInfos = toLuceneFieldInfos(infos)
        lCodec.storedFieldsFormat().fieldsReader(lDir, lSi, lInfos, LuceneIOContext.READONCE).use { lSf ->
            lSf.checkIntegrity()
            val doc0 = lSf.document(0)
            assertEquals("sf\n\\0", doc0.get("s_str"))
            assertContentEquals(byteArrayOf(0x0A, 0, 0x5C), doc0.getBinaryValue("s_bin").let { it.bytes.copyOfRange(it.offset, it.offset + it.length) })
            assertEquals(-10, doc0.getField("s_int").numericValue().toInt())
        }
        lCodec.termVectorsFormat().vectorsReader(lDir, lSi, lInfos, LuceneIOContext.READONCE).use { lTv ->
            lTv.checkIntegrity()
            assertNull(lTv.get(2))
            val t = assertNotNull(lTv.get(0, "s_str"))
            val te = t.iterator()
            assertEquals("tv_tok_0", te.next()!!.utf8ToString())
            val pe = te.postings(null, LucenePostingsEnum.ALL.toInt())
            assertEquals(0, pe.nextDoc())
            assertEquals(1, pe.nextPosition())
            assertContentEquals(byteArrayOf(0x0A, 0x77), pe.payload.let { it.bytes.copyOfRange(it.offset, it.offset + it.length) })
        }
        lDir.close()
    }

    @Test
    fun simpleTextPointsAndKnnVectorsKuceneWritesLuceneReads() {
        val kCodec = SimpleTextCodec()
        val lCodec = LuceneSimpleTextCodec()
        val kDir = ByteArrayDirectory()
        val segId = ByteArray(16) { (it + 61).toByte() }
        val maxDoc = 60
        val fiPt1 = StoreFieldInfo("pt1", 0, omitNorms = true, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 4)
        val fiPt2 = StoreFieldInfo("pt2", 1, omitNorms = true, pointDimensionCount = 2, pointIndexDimensionCount = 2, pointNumBytes = 4)
        val fiVecF = StoreFieldInfo("vf", 2, omitNorms = true, vectorDimension = 3, vectorEncoding = StoreVectorEncoding.FLOAT32, vectorSimilarity = VectorSimilarityKind.EUCLIDEAN)
        val fiVecB = StoreFieldInfo("vb", 3, omitNorms = true, vectorDimension = 3, vectorEncoding = StoreVectorEncoding.BYTE, vectorSimilarity = VectorSimilarityKind.DOT_PRODUCT)
        val infos = StoreFieldInfos(listOf(fiPt1, fiPt2, fiVecF, fiVecB))
        val si = StoreSegmentInfo("_kv0", segId, maxDoc, SimpleTextCodec.NAME)
        val writeState = StoreSegmentWriteState(InfoStream.NO_OUTPUT, kDir, si, infos)

        val ptCount1 = 600 // > 512 to exercise balanced multi-leaf BKD write/read
        val ptLookup = object : PointsReader(), Lucene90PointsWriter.PointValuesLookup {
            private fun makePv(dims: Int, count: Int, gen: (Int) -> ByteArray) = object : PointValues() {
                override val config = BkdConfig(dims, dims, 4)
                override val minPackedValue = gen(0)
                override val maxPackedValue = gen(count - 1)
                override val size = count.toLong()
                override val docCount = maxDoc
                override fun pointTree(): PointTree = object : PointTree {
                    override fun clone() = this
                    override fun moveToChild() = false
                    override fun moveToSibling() = false
                    override fun moveToParent() = false
                    override val minPackedValue = gen(0)
                    override val maxPackedValue = gen(count - 1)
                    override fun size() = count.toLong()
                    override fun visitDocIds(visitor: PointIntersectVisitor) {
                        for (i in 0 until count) visitor.visit(i % maxDoc)
                    }
                    override fun visitDocValues(visitor: PointIntersectVisitor) {
                        for (i in 0 until count) visitor.visit(i % maxDoc, gen(i))
                    }
                }
            }
            private val pv1 = makePv(1, ptCount1) { NumericPointUtils.encodeInt(it) }
            private val pv2 = makePv(2, 120) { NumericPointUtils.encodeInt(it) + NumericPointUtils.encodeInt(it * 2) }
            override fun getValues(fieldName: String): PointValues? = when (fieldName) {
                "pt1" -> pv1
                "pt2" -> pv2
                else -> null
            }
            override fun checkIntegrity() {}
            override fun close() {}
        }
        kCodec.pointsFormat().fieldsWriter(writeState).use { pw ->
            pw.writeField(fiPt1, ptLookup)
            pw.writeField(fiPt2, ptLookup)
            pw.finish()
        }

        val floatVecs = List(maxDoc) { d -> floatArrayOf(d.toFloat(), (d * 2).toFloat(), -d.toFloat()) }
        val byteDocs = listOf(1, 5, 19, 33, 55)
        val byteVecs = mapOf(
            1 to byteArrayOf(120, 0, 0),
            5 to byteArrayOf(0, 120, 0),
            19 to byteArrayOf(0, 0, 120),
            33 to byteArrayOf(60, 60, 60),
            55 to byteArrayOf(-60, 60, 0),
        )
        kCodec.knnVectorsFormat().fieldsWriter(writeState).use { kw ->
            val fw = kw.addField(fiVecF) as KnnFieldVectorsWriter<FloatArray>
            for (d in 0 until maxDoc) fw.addValue(d, floatVecs[d])
            val bw = kw.addField(fiVecB) as KnnFieldVectorsWriter<ByteArray>
            for (d in byteDocs) bw.addValue(d, byteVecs.getValue(d))
            kw.flush(maxDoc, null)
            kw.finish()
        }

        val lDir = kuceneToLucene(kDir)
        val lSi = LuceneSegmentInfo(lDir, Version.LATEST, Version.LATEST, "_kv0", maxDoc, false, false, lCodec, emptyMap(), segId, emptyMap(), null)
        val lInfos = toLuceneFieldInfos(infos)
        val lReadState = LuceneSegmentReadState(lDir, lSi, lInfos, LuceneIOContext.READONCE, "")

        lCodec.pointsFormat().fieldsReader(lReadState).use { lPts ->
            lPts.checkIntegrity()
            val lPv1 = assertNotNull(lPts.getValues("pt1"))
            assertEquals(ptCount1.toLong(), lPv1.size())
            var visited = 0
            lPv1.intersect(
                object : LucenePointValues.IntersectVisitor {
                    override fun visit(docID: Int) { visited++ }
                    override fun visit(docID: Int, packedValue: ByteArray) { visited++ }
                    override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray) =
                        LucenePointValues.Relation.CELL_CROSSES_QUERY
                },
            )
            assertEquals(ptCount1, visited)
            val lPv2 = assertNotNull(lPts.getValues("pt2"))
            assertEquals(120L, lPv2.size())
        }

        lCodec.knnVectorsFormat().fieldsReader(lReadState).use { lKnn ->
            lKnn.checkIntegrity()
            val fc = TopKnnCollector(1, Int.MAX_VALUE)
            lKnn.search("vf", floatVecs[27], fc, AcceptDocs.fromLiveDocs(null, maxDoc))
            assertEquals(27, fc.topDocs().scoreDocs.single().doc)

            val bc = TopKnnCollector(1, Int.MAX_VALUE)
            lKnn.search("vb", byteVecs.getValue(33), bc, AcceptDocs.fromLiveDocs(null, maxDoc))
            assertEquals(33, bc.topDocs().scoreDocs.single().doc)
        }
        lDir.close()
    }

    private fun tokenStreamOf(tokens: List<Triple<String, Int, ByteArray?>>): TokenStream = object : TokenStream() {
        private val termAttr = addAttribute(CharTermAttribute::class.java)
        private val posAttr = addAttribute(PositionIncrementAttribute::class.java)
        private val offAttr = addAttribute(OffsetAttribute::class.java)
        private val payAttr = addAttribute(PayloadAttribute::class.java)
        private var idx = 0
        private var off = 0

        override fun reset() {
            super.reset(); idx = 0; off = 0
        }

        override fun incrementToken(): Boolean {
            if (idx >= tokens.size) return false
            clearAttributes()
            val (text, posInc, payload) = tokens[idx++]
            termAttr.append(text)
            posAttr.positionIncrement = posInc
            offAttr.setOffset(off, off + text.length)
            off += text.length + 1
            payAttr.payload = payload?.let { LuceneBytesRef(it) }
            return true
        }
    }

    private fun kuceneToLucene(src: ByteArrayDirectory): ByteBuffersDirectory {
        val dst = ByteBuffersDirectory()
        for (name in src.listAll()) {
            val bytes = src.toByteArray(name)
            dst.createOutput(name, LuceneIOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return dst
    }

    private fun toLuceneFieldInfos(infos: StoreFieldInfos): LuceneFieldInfos = LuceneFieldInfos(
        infos.map { fi ->
            LuceneFieldInfo(
                fi.name,
                fi.number,
                fi.storeTermVector,
                fi.omitNorms,
                fi.storePayloads,
                when (fi.indexOptions) {
                    StoreIndexOptions.NONE -> LuceneIndexOptions.NONE
                    StoreIndexOptions.DOCS -> LuceneIndexOptions.DOCS
                    StoreIndexOptions.DOCS_AND_FREQS -> LuceneIndexOptions.DOCS_AND_FREQS
                    StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS -> LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS
                    StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS -> LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
                },
                when (fi.docValuesType) {
                    StoreDocValuesType.NONE -> LuceneDocValuesType.NONE
                    StoreDocValuesType.NUMERIC -> LuceneDocValuesType.NUMERIC
                    StoreDocValuesType.BINARY -> LuceneDocValuesType.BINARY
                    StoreDocValuesType.SORTED -> LuceneDocValuesType.SORTED
                    StoreDocValuesType.SORTED_NUMERIC -> LuceneDocValuesType.SORTED_NUMERIC
                    StoreDocValuesType.SORTED_SET -> LuceneDocValuesType.SORTED_SET
                },
                DocValuesSkipIndexType.valueOf(fi.docValuesSkipIndex.name),
                fi.docValuesGen,
                fi.attributes,
                fi.pointDimensionCount,
                fi.pointIndexDimensionCount,
                fi.pointNumBytes,
                fi.vectorDimension,
                LuceneVectorEncoding.valueOf(fi.vectorEncoding.name),
                LuceneVectorSimilarityFunction.valueOf(fi.vectorSimilarity.name),
                fi.isSoftDeletesField,
                fi.isParentField,
            )
        }.toTypedArray(),
    )

    private fun numericDv(maxDoc: Int, valueAt: (Int) -> Long?): NumericDocValues = object : NumericDocValues() {
        private var d = -1
        private var cur = 0L
        override fun docID() = d
        override fun cost() = maxDoc.toLong()
        override fun nextDoc(): Int {
            while (++d < maxDoc) {
                val v = valueAt(d)
                if (v != null) {
                    cur = v; return d
                }
            }
            d = NO_MORE_DOCS; return d
        }
        override fun advance(target: Int) = slowAdvance(target)
        override fun advanceExact(target: Int): Boolean {
            d = target
            val v = valueAt(target)
            if (v != null) {
                cur = v; return true
            }
            return false
        }
        override fun longValue() = cur
    }

    private val StoreIndexOptions.hasFreqs: Boolean
        get() = this != StoreIndexOptions.NONE && this != StoreIndexOptions.DOCS

    private val StoreIndexOptions.hasPos: Boolean
        get() = this == StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS ||
            this == StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
}
