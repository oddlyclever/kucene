package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.compat.lucene.IndexSortField
import com.oddlyclever.kucene.compat.lucene.SortType
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.FixedBitSet
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.BinaryDocValuesField as LuceneBinaryDocValuesField
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.NumericDocValuesField as LuceneNumericDocValuesField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.CodecReader
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.NoMergePolicy
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.misc.index.BinaryDocValueSelector as LuceneBinaryDocValueSelector
import org.apache.lucene.misc.index.IndexRearranger as LuceneIndexRearranger
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.FixedBitSet as LuceneFixedBitSet
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LuceneIndexRearrangerParityTest {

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

    private data class SegmentShape(
        val maxDoc: Int,
        val numDocs: Int,
        val ords: List<Long>,
        val liveFlags: List<Boolean>,
    )

    private fun inspectLuceneShape(dir: org.apache.lucene.store.Directory): List<SegmentShape> =
        DirectoryReader.open(dir).use { reader ->
            reader.leaves().map { ctx ->
                val leaf = ctx.reader()
                val live = leaf.liveDocs
                val ndv = leaf.getNumericDocValues("ord")
                val ords = ArrayList<Long>(leaf.maxDoc())
                val flags = ArrayList<Boolean>(leaf.maxDoc())
                for (d in 0 until leaf.maxDoc()) {
                    assertTrue(ndv != null && ndv.advanceExact(d))
                    ords += ndv.longValue()
                    flags += (live == null || live.get(d))
                }
                SegmentShape(leaf.maxDoc(), leaf.numDocs(), ords, flags)
            }
        }

    private fun inspectKuceneShape(dir: ByteArrayDirectory): List<SegmentShape> =
        Lucene10IndexReader.open(dir).use { reader ->
            reader.segments.map { seg ->
                val leaf = Lucene10LeafReader(seg)
                val live = leaf.liveDocs
                val ndv = assertNotNull(leaf.numericDocValues("ord"))
                val ords = ArrayList<Long>(leaf.maxDoc)
                val flags = ArrayList<Boolean>(leaf.maxDoc)
                for (d in 0 until leaf.maxDoc) {
                    assertTrue(ndv.advanceExact(d))
                    ords += ndv.longValue()
                    flags += (live == null || live.get(d))
                }
                SegmentShape(leaf.maxDoc, leaf.numDocs, ords, flags)
            }
        }

    @Test
    fun liveDeleteCombinationsAndDeleteEverythingParity() {
        val luceneInput = ByteBuffersDirectory()
        val luceneSort = LuceneSort(LuceneSortField("ord", LuceneSortField.Type.INT))
        fun luceneCfg(): IndexWriterConfig = IndexWriterConfig(null)
            .setOpenMode(IndexWriterConfig.OpenMode.CREATE)
            .setMergePolicy(NoMergePolicy.INSTANCE)
            .setIndexSort(luceneSort)

        IndexWriter(luceneInput, luceneCfg()).use { w ->
            for (i in 0 until 6) {
                val d = LuceneDocument().apply {
                    add(LuceneNumericDocValuesField("ord", i.toLong()))
                    if (i % 2 == 1) add(LuceneStringField("delete", "yes", LuceneField.Store.YES))
                }
                w.addDocument(d)
                if (i % 2 == 1) {
                    w.deleteDocuments(LuceneTerm("delete", "yes"))
                    w.commit()
                }
            }
        }
        val kuceneInput = toKucene(luceneInput)
        val kuceneConfig = Lucene10IndexWriterConfig(
            indexSort = listOf(IndexSortField.Basic("ord", SortType.Int)),
        )

        fun luceneOrdSelector(targets: Set<Long>) = LuceneIndexRearranger.DocumentSelector { reader: CodecReader ->
            val ndv = reader.getNumericDocValues("ord")
            val bits = LuceneFixedBitSet(reader.maxDoc())
            if (ndv != null) {
                for (d in 0 until reader.maxDoc()) {
                    if (ndv.advanceExact(d) && ndv.longValue() in targets) bits.set(d)
                }
            }
            bits
        }

        fun kuceneOrdSelector(targets: Set<Long>) = IndexRearranger.DocumentSelector { reader ->
            val ndv = reader.numericDocValues("ord")
            val bits = FixedBitSet(reader.maxDoc)
            if (ndv != null) {
                for (d in 0 until reader.maxDoc) {
                    if (ndv.advanceExact(d) && ndv.longValue() in targets) bits.set(d)
                }
            }
            bits
        }

        // Case 1: Live + Delete combinations
        val luceneOut1 = ByteBuffersDirectory()
        LuceneIndexRearranger(
            luceneInput,
            luceneOut1,
            luceneCfg(),
            listOf(luceneOrdSelector(setOf(0L, 2L)), luceneOrdSelector(setOf(3L, 5L))),
            luceneOrdSelector(setOf(1L, 2L, 4L, 5L)),
        ).execute()

        val kuceneOut1 = ByteArrayDirectory()
        IndexRearranger(
            kuceneInput,
            kuceneOut1,
            kuceneConfig,
            listOf(kuceneOrdSelector(setOf(0L, 2L)), kuceneOrdSelector(setOf(3L, 5L))),
            kuceneOrdSelector(setOf(1L, 2L, 4L, 5L)),
        ).execute()

        checkClean(kuceneOut1)
        val expected1 = inspectLuceneShape(luceneOut1)
        assertEquals(expected1, inspectKuceneShape(kuceneOut1))
        assertEquals(expected1, inspectLuceneShape(toLucene(kuceneOut1)))
        assertEquals(expected1, inspectKuceneShape(toKucene(luceneOut1)))

        // Case 2: Delete nothing
        val luceneOut2 = ByteBuffersDirectory()
        LuceneIndexRearranger(
            luceneInput,
            luceneOut2,
            luceneCfg(),
            listOf(luceneOrdSelector(setOf(0L, 2L)), luceneOrdSelector(setOf(3L, 5L))),
        ).execute()
        val kuceneOut2 = ByteArrayDirectory()
        IndexRearranger(
            kuceneInput,
            kuceneOut2,
            kuceneConfig,
            listOf(kuceneOrdSelector(setOf(0L, 2L)), kuceneOrdSelector(setOf(3L, 5L))),
        ).execute()
        checkClean(kuceneOut2)
        val expected2 = inspectLuceneShape(luceneOut2)
        assertEquals(expected2, inspectKuceneShape(kuceneOut2))
        assertEquals(expected2, inspectLuceneShape(toLucene(kuceneOut2)))

        // Case 3: Delete everything (drops empty segment)
        val luceneOut3 = ByteBuffersDirectory()
        LuceneIndexRearranger(
            luceneInput,
            luceneOut3,
            luceneCfg(),
            listOf(luceneOrdSelector(setOf(0L, 2L))),
            luceneOrdSelector(setOf(0L, 2L)),
        ).execute()
        val kuceneOut3 = ByteArrayDirectory()
        IndexRearranger(
            kuceneInput,
            kuceneOut3,
            kuceneConfig,
            listOf(kuceneOrdSelector(setOf(0L, 2L))),
            kuceneOrdSelector(setOf(0L, 2L)),
        ).execute()
        checkClean(kuceneOut3)
        assertEquals(0, inspectLuceneShape(luceneOut3).size)
        assertEquals(0, inspectKuceneShape(kuceneOut3).size)
        assertEquals(0, inspectLuceneShape(toLucene(kuceneOut3)).size)
    }

    @Test
    fun binaryDocValueSelectorGeometryAndCrossReadParity() {
        fun buildDoc(id: String, ord: Long, body: String): LuceneDocument = LuceneDocument().apply {
            add(LuceneStringField("id", id, LuceneField.Store.YES))
            add(LuceneTextField("body", body, LuceneField.Store.NO))
            add(LuceneNumericDocValuesField("ord", ord))
            add(LuceneBinaryDocValuesField("pk", LuceneBytesRef(id)))
        }

        // 3-segment shape index created with Lucene 10.6.0
        val luceneShapeDir = ByteBuffersDirectory()
        IndexWriter(
            luceneShapeDir,
            IndexWriterConfig(StandardAnalyzer()).setMergePolicy(NoMergePolicy.INSTANCE),
        ).use { w ->
            w.addDocument(buildDoc("p0", 0, "search engine"))
            w.addDocument(buildDoc("p1", 1, "search fast"))
            w.commit()
            w.addDocument(buildDoc("p2", 2, "lucene core"))
            w.addDocument(buildDoc("p3", 3, "search lucene"))
            w.commit()
            w.addDocument(buildDoc("p4", 4, "fast engine"))
            w.addDocument(buildDoc("p5", 5, "search kucene"))
            w.commit()
            w.deleteDocuments(LuceneTerm("id", "p1"), LuceneTerm("id", "p4"))
            w.commit()
        }

        // Single-segment unsorted-geometry input created with Lucene 10.6.0
        val luceneInputDir = ByteBuffersDirectory()
        IndexWriter(luceneInputDir, IndexWriterConfig(StandardAnalyzer())).use { w ->
            w.addDocument(buildDoc("p5", 5, "search kucene"))
            w.addDocument(buildDoc("p4", 4, "fast engine"))
            w.addDocument(buildDoc("p3", 3, "search lucene"))
            w.addDocument(buildDoc("p2", 2, "lucene core"))
            w.addDocument(buildDoc("p1", 1, "search fast"))
            w.addDocument(buildDoc("p0", 0, "search engine"))
            w.forceMerge(1)
            w.commit()
        }

        // Rearrange with Apache Lucene 10.6.0
        val luceneSelectors = LuceneBinaryDocValueSelector.createLiveSelectorsFromIndex("pk", luceneShapeDir)
        val luceneDelSelector = LuceneBinaryDocValueSelector.createDeleteSelectorFromIndex("pk", luceneShapeDir)
        val luceneOutputDir = ByteBuffersDirectory()
        LuceneIndexRearranger(
            luceneInputDir,
            luceneOutputDir,
            IndexWriterConfig(StandardAnalyzer()),
            luceneSelectors,
            luceneDelSelector,
        ).execute()

        // Rearrange identical Lucene-written inputs with Kucene
        val kuceneShapeDir = toKucene(luceneShapeDir)
        val kuceneInputDir = toKucene(luceneInputDir)
        val kuceneSelectors = BinaryDocValueSelector.createLiveSelectorsFromIndex("pk", kuceneShapeDir)
        val kuceneDelSelector = BinaryDocValueSelector.createDeleteSelectorFromIndex("pk", kuceneShapeDir)
        val kuceneOutputDir = ByteArrayDirectory()
        IndexRearranger(
            kuceneInputDir,
            kuceneOutputDir,
            Lucene10IndexWriterConfig(),
            kuceneSelectors,
            kuceneDelSelector,
        ).execute()

        checkClean(kuceneOutputDir)
        assertEquals(inspectLuceneShape(luceneOutputDir), inspectKuceneShape(kuceneOutputDir))
        assertEquals(inspectLuceneShape(luceneOutputDir), inspectLuceneShape(toLucene(kuceneOutputDir)))
        assertEquals(inspectKuceneShape(kuceneOutputDir), inspectKuceneShape(toKucene(luceneOutputDir)))

        // Verify BM25 top hits on Kucene-rearranged index match Lucene-rearranged index bit-for-bit
        val luceneHits = DirectoryReader.open(luceneOutputDir).use { dr ->
            val ls = LuceneIndexSearcher(dr)
            val sf = ls.storedFields()
            ls.search(LuceneTermQuery(LuceneTerm("body", "search")), 10).scoreDocs.map {
                sf.document(it.doc).get("id")!! to it.score
            }
        }
        val kuceneHits = Lucene10IndexReader.open(kuceneOutputDir).use { kr ->
            val ks = IndexSearcher(kr.asStoreReader())
            ks.search(TermQuery("body", "search"), 10).scoreDocs.map {
                ks.storedDocument(it.docId).get("id")!! to it.score.toFloat()
            }
        }
        assertEquals(luceneHits, kuceneHits)
    }
}
