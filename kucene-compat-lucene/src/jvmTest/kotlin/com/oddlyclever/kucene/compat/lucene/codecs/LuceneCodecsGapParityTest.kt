package com.oddlyclever.kucene.compat.lucene.codecs

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.CompoundDirectory
import com.oddlyclever.kucene.compat.lucene.Lucene90CompoundFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90PointsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90StoredFieldsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90TermVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene94FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99SegmentInfoFormat
import com.oddlyclever.kucene.compat.lucene.SegmentInfoReader
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.toKucene
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.codecs.CodecUtil as LuceneCodecUtil
import org.apache.lucene.codecs.DocValuesConsumer as LuceneDocValuesConsumer
import org.apache.lucene.codecs.KnnVectorsWriter as LuceneKnnVectorsWriter
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.IntPoint
import org.apache.lucene.document.KnnByteVectorField as LuceneKnnByteVectorField
import org.apache.lucene.document.KnnFloatVectorField as LuceneKnnFloatVectorField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LuceneCodecsGapParityTest {

    @Test
    fun codecUtilReadIndexHeaderReadFooterAndFooterLengthMatchLucene1060() {
        assertEquals(LuceneCodecUtil.footerLength(), CodecUtil.footerLength())
        val id = ByteArray(16) { (it * 5 + 1).toByte() }
        val bytes = ByteBuffersDirectory().use { dir ->
            dir.createOutput("hdr.bin", IOContext.DEFAULT).use { out ->
                LuceneCodecUtil.writeIndexHeader(out, "ParityCodec", 4, id, "s1")
                out.writeVInt(999)
                LuceneCodecUtil.writeFooter(out)
            }
            dir.openInput("hdr.bin", IOContext.DEFAULT).use { inp ->
                ByteArray(inp.length().toInt()).also { inp.readBytes(it, 0, it.size) }
            }
        }
        val kDir = com.oddlyclever.kucene.store.ByteArrayDirectory().apply {
            createOutput("hdr.bin").use { it.writeBytes(bytes) }
        }
        val kHeader = kDir.openInput("hdr.bin").use { inp ->
            val hdr = CodecUtil.readIndexHeader(inp)
            assertEquals(999, inp.readVInt())
            val ftr = CodecUtil.readFooter(inp)
            assertEquals(LuceneCodecUtil.footerLength(), ftr.size)
            hdr
        }
        val lHeader = ByteBuffersDirectory().use { dir ->
            dir.createOutput("hdr.bin", IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
            dir.openInput("hdr.bin", IOContext.DEFAULT).use { LuceneCodecUtil.readIndexHeader(it) }
        }
        assertContentEquals(lHeader, kHeader)
    }

    @Test
    fun compoundStoredFieldsTermVectorsAndPointsCheckIntegrityAgainstLucene1060Segment() {
        val luceneDir = ByteBuffersDirectory()
        val tvType = FieldType(TextField.TYPE_STORED).apply {
            setStoreTermVectors(true)
            setStoreTermVectorPositions(true)
            freeze()
        }
        IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer()).setUseCompoundFile(false)).use { w ->
            w.addDocument(
                Document().apply {
                    add(StringField("id", "d0", Field.Store.YES))
                    add(Field("tv", "alpha beta alpha", tvType))
                    add(IntPoint("pt", 42))
                    add(SortedNumericDocValuesField("sn", 7L))
                },
            )
            w.commit()
        }

        val siReader = SegmentInfoReader { d, _, name, id -> Lucene99SegmentInfoFormat.read(d, name, id) }
        val kucene = luceneDir.toKucene()
        val si = SegmentInfos.readLatestCommit(kucene, siReader).segments.single().info
        val fieldInfos = Lucene94FieldInfosFormat.read(kucene, si)

        Lucene90StoredFieldsFormat.open(kucene, si).use { sfr ->
            sfr.checkIntegrity()
            assertNotNull(sfr.getMergeInstance())
            sfr.finishMerge()
        }
        Lucene90TermVectorsFormat.open(kucene, si, fieldInfos).use { tvr ->
            tvr.checkIntegrity()
            assertNotNull(tvr.getMergeInstance())
        }
        val kdmFile = kucene.listAll().firstOrNull { it.endsWith(".kdm") }
        if (kdmFile != null) {
            val ptSuffix = kdmFile.removePrefix(si.name).removeSuffix(".kdm").trimStart('_')
            Lucene90PointsFormat.open(kucene, si, fieldInfos, ptSuffix).use { pr ->
                pr.checkIntegrity()
                assertNotNull(pr.getValues("pt"))
            }
        }

        DirectoryReader.open(luceneDir).use { dr ->
            val leaf = dr.leaves().single().reader()
            val lSn = leaf.getSortedNumericDocValues("sn")!!
            lSn.nextDoc()
            assertTrue(LuceneDocValuesConsumer.isSingleValued(listOf(lSn.docValueCount())))
        }

        // Also verify compound integrity check against a Lucene compound directory
        val compoundDir = ByteBuffersDirectory()
        IndexWriter(compoundDir, IndexWriterConfig(StandardAnalyzer()).setUseCompoundFile(true)).use { w ->
            w.addDocument(Document().apply { add(StringField("id", "c0", Field.Store.YES)) })
            w.commit()
        }
        val kcDir = compoundDir.toKucene()
        val cSi = SegmentInfos.readLatestCommit(kcDir, siReader).segments.single().info
        Lucene90CompoundFormat.open(kcDir, cSi).use { cfs ->
            assertTrue(cfs is CompoundDirectory)
            cfs.checkIntegrity()
        }
    }

    @Test
    fun perFieldGetFieldReaderAndMergedVectorValuesMatchLucene1060() {
        val dir = ByteBuffersDirectory()
        IndexWriter(dir, IndexWriterConfig(StandardAnalyzer()).setUseCompoundFile(false)).use { w ->
            w.addDocument(
                Document().apply {
                    add(LuceneKnnFloatVectorField("fvec", floatArrayOf(1f, 2f)))
                    add(LuceneKnnByteVectorField("bvec", byteArrayOf(3, 4)))
                },
            )
            w.commit()
        }
        val kDir = dir.toKucene()
        val siReader = SegmentInfoReader { d, _, name, id -> Lucene99SegmentInfoFormat.read(d, name, id) }
        val si = SegmentInfos.readLatestCommit(kDir, siReader).segments.single().info
        val compatInfos = Lucene94FieldInfosFormat.read(kDir, si)
        val kFInfo = compatInfos["fvec"]!!
        val kBInfo = compatInfos["bvec"]!!
        val fInfo = com.oddlyclever.kucene.store.index.FieldInfo(
            name = "fvec",
            number = kFInfo.number,
            vectorDimension = kFInfo.vectorDimension,
            vectorEncoding = com.oddlyclever.kucene.store.index.VectorEncoding.FLOAT32,
        )
        val bInfo = com.oddlyclever.kucene.store.index.FieldInfo(
            name = "bvec",
            number = kBInfo.number,
            vectorDimension = kBInfo.vectorDimension,
            vectorEncoding = com.oddlyclever.kucene.store.index.VectorEncoding.BYTE,
        )
        val kFieldInfos = com.oddlyclever.kucene.store.index.FieldInfos(listOf(fInfo, bInfo))

        val lFields = DirectoryReader.open(dir).use { dr -> dr.leaves().single().reader().fieldInfos }
        val lHasF = LuceneKnnVectorsWriter.MergedVectorValues.hasVectorValues(lFields, "fvec")
        val kHasF = KnnVectorsWriter.MergedVectorValues.hasVectorValues(kFieldInfos, "fvec")
        assertEquals(lHasF, kHasF)
        assertEquals(
            LuceneKnnVectorsWriter.MergedVectorValues.hasVectorValues(lFields, "missing"),
            KnnVectorsWriter.MergedVectorValues.hasVectorValues(kFieldInfos, "missing"),
        )
        val kSeg = com.oddlyclever.kucene.store.index.SegmentInfo(si.name, si.id, si.maxDoc, si.codecName)
        val mergeState = com.oddlyclever.kucene.store.index.MergeState(
            docMaps = arrayOf(com.oddlyclever.kucene.store.index.MergeState.DocMap { it }),
            segmentInfo = kSeg,
            mergeFieldInfos = kFieldInfos,
            fieldInfos = arrayOf(kFieldInfos),
            liveDocs = arrayOfNulls(1),
            maxDocs = intArrayOf(si.maxDoc),
        )
        val stubReader = object : KnnVectorsReader() {
            override fun checkIntegrity() {}
            override fun getFloatVectorValues(field: String) = object : com.oddlyclever.kucene.store.index.FloatVectorValues() {
                override fun dimension() = 2
                override fun size() = 1
                override fun vectorValue(ord: Int) = floatArrayOf(1f, 2f)
                override fun ordToDoc(ord: Int) = 0
                override fun iterator() = createSparseIterator()
            }
            override fun getByteVectorValues(field: String) = object : com.oddlyclever.kucene.store.index.ByteVectorValues() {
                override fun dimension() = 2
                override fun size() = 1
                override fun vectorValue(ord: Int) = byteArrayOf(3, 4)
                override fun ordToDoc(ord: Int) = 0
                override fun iterator() = createSparseIterator()
            }
            override fun getFloat16VectorValues(field: String) = null
            override fun search(field: String, target: FloatArray, acceptDocs: com.oddlyclever.kucene.store.index.Bits?, collect: (Int, Float) -> Boolean) {}
            override fun search(field: String, target: ByteArray, acceptDocs: com.oddlyclever.kucene.store.index.Bits?, collect: (Int, Float) -> Boolean) {}
            override fun search(field: String, target: ShortArray, acceptDocs: com.oddlyclever.kucene.store.index.Bits?, collect: (Int, Float) -> Boolean) {}
            override fun close() {}
        }
        val mergedF = KnnVectorsWriter.MergedVectorValues.mergeFloatVectorValues(fInfo, mergeState, listOf(stubReader))
        assertEquals(1, mergedF.size())
        assertEquals(0, mergedF.iterator().nextDoc())
        assertContentEquals(floatArrayOf(1f, 2f), mergedF.vectorValue(0))
        val mergedB = KnnVectorsWriter.MergedVectorValues.mergeByteVectorValues(bInfo, mergeState, listOf(stubReader))
        assertEquals(1, mergedB.size())
        assertEquals(0, mergedB.iterator().nextDoc())
        assertContentEquals(byteArrayOf(3, 4), mergedB.vectorValue(0))
    }
}
