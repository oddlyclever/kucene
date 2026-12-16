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
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.IntPoint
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
}
