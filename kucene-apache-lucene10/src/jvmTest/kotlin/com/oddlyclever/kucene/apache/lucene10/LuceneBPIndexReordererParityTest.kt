package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.BitSet as KuceneBitSet
import org.apache.lucene.analysis.standard.StandardAnalyzer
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
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.misc.index.BPIndexReorderer as LuceneBPIndexReorderer
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneBPIndexReordererParityTest {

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

    @Test
    fun docMapAndReorderedSegmentMatchLucene10() {
        val luceneInput = ByteBuffersDirectory()
        val vocab = listOf("apple apricot", "banana berry", "cherry citrus", "date durian")
        val rng = java.util.Random(42L)
        IndexWriter(luceneInput, IndexWriterConfig(StandardAnalyzer())).use { w ->
            for (i in 0 until 128) {
                val cIdx = rng.nextInt(4)
                val commonIdx = rng.nextInt(6)
                val d = LuceneDocument().apply {
                    add(LuceneStringField("id", "doc_$i", LuceneField.Store.YES))
                    add(LuceneTextField("body", "${vocab[cIdx]} common$commonIdx", LuceneField.Store.NO))
                    add(LuceneNumericDocValuesField("ord", i.toLong()))
                }
                w.addDocument(d)
            }
            w.forceMerge(1)
            w.commit()
        }

        val luceneDocMap = DirectoryReader.open(luceneInput).use { reader ->
            val codecReader = reader.leaves().single().reader() as CodecReader
            LuceneBPIndexReorderer().apply {
                setMinDocFreq(2)
                setMinPartitionSize(4)
                setMaxIters(20)
                setFields(setOf("body"))
            }.computeDocMap(codecReader, ByteBuffersDirectory(), null)
        }

        val luceneOutDir = ByteBuffersDirectory()
        DirectoryReader.open(luceneInput).use { reader ->
            val codecReader = reader.leaves().single().reader() as CodecReader
            val reorderedView = LuceneBPIndexReorderer().apply {
                setMinDocFreq(2)
                setMinPartitionSize(4)
                setMaxIters(20)
                setFields(setOf("body"))
            }.reorder(codecReader, ByteBuffersDirectory(), null)
            IndexWriter(luceneOutDir, IndexWriterConfig(StandardAnalyzer())).use { w ->
                w.addIndexes(reorderedView)
                w.commit()
            }
        }
        val expectedIds = DirectoryReader.open(luceneOutDir).use { r ->
            val sf = r.storedFields()
            (0 until r.maxDoc()).map { d -> sf.document(d).get("id")!! }
        }

        val kuceneInput = toKucene(luceneInput)
        val kuceneReorderer = BPIndexReorderer().apply {
            setMinDocFreq(2)
            setMinPartitionSize(4)
            setMaxIters(20)
            setFields(setOf("body"))
        }
        val kuceneDocMap = Lucene10IndexReader.open(kuceneInput).use { reader ->
            kuceneReorderer.computeDocMap(Lucene10LeafReader(reader.segments.single()))
        }

        assertEquals(luceneDocMap.size(), kuceneDocMap.size)
        for (d in 0 until kuceneDocMap.size) {
            assertEquals(luceneDocMap.newToOld(d), kuceneDocMap.newToOld(d), "newToOld mismatch at d=$d")
            assertEquals(luceneDocMap.oldToNew(d), kuceneDocMap.oldToNew(d), "oldToNew mismatch at d=$d")
        }

        val kuceneOut = ByteArrayDirectory()
        kuceneReorderer.reorder(kuceneInput, kuceneOut)
        checkClean(kuceneOut)

        val actualIdsFromLuceneReader = DirectoryReader.open(toLucene(kuceneOut)).use { r ->
            val sf = r.storedFields()
            (0 until r.maxDoc()).map { d -> sf.document(d).get("id")!! }
        }
        assertEquals(expectedIds, actualIdsFromLuceneReader)

        // Compare BM25 search scores between Kucene-reordered and Lucene-reordered outputs
        val luceneHits = DirectoryReader.open(luceneOutDir).use { dr ->
            val s = LuceneIndexSearcher(dr)
            val sf = s.storedFields()
            s.search(LuceneTermQuery(LuceneTerm("body", "apple")), 20).scoreDocs.map {
                sf.document(it.doc).get("id")!! to it.score
            }
        }
        val kuceneHits = Lucene10IndexReader.open(kuceneOut).use { kr ->
            val s = IndexSearcher(kr.asStoreReader())
            s.search(TermQuery("body", "apple"), 20).scoreDocs.map {
                s.storedDocument(it.docId).get("id")!! to it.score.toFloat()
            }
        }
        assertEquals(luceneHits.size, kuceneHits.size)
        for (i in luceneHits.indices) {
            assertEquals(luceneHits[i].first, kuceneHits[i].first)
            assertTrue(abs(luceneHits[i].second - kuceneHits[i].second) < 1e-6f)
        }
    }

    @Test
    fun parentBlockDocMapMatchesLucene10() {
        val luceneInput = ByteBuffersDirectory()
        val iwc = IndexWriterConfig(StandardAnalyzer()).setParentField("parent")
        IndexWriter(luceneInput, iwc).use { w ->
            for (b in 0 until 40) {
                val sz = 1 + (b % 3)
                val docs = ArrayList<LuceneDocument>(sz)
                val bodyTerm = if (b % 2 == 0) "even_group" else "odd_group"
                for (c in 0 until sz) {
                    val d = LuceneDocument().apply {
                        add(LuceneStringField("id", "${b}_$c", LuceneField.Store.YES))
                        add(LuceneTextField("body", bodyTerm, LuceneField.Store.NO))
                    }
                    docs.add(d)
                }
                w.addDocuments(docs)
            }
            w.forceMerge(1)
            w.commit()
        }

        val luceneDocMap = DirectoryReader.open(luceneInput).use { reader ->
            val codecReader = reader.leaves().single().reader() as CodecReader
            LuceneBPIndexReorderer().apply {
                setMinDocFreq(2)
                setMinPartitionSize(4)
                setFields(setOf("body"))
            }.computeDocMap(codecReader, ByteBuffersDirectory(), null)
        }

        val kuceneInput = toKucene(luceneInput)
        val kuceneDocMap = Lucene10IndexReader.open(kuceneInput).use { reader ->
            val leaf = Lucene10LeafReader(reader.segments.single())
            val parents = KuceneBitSet.of(leaf.numericDocValues("parent")!!, leaf.maxDoc)
            BPIndexReorderer().apply {
                setMinDocFreq(2)
                setMinPartitionSize(4)
                setFields(setOf("body"))
            }.computeDocMap(leaf, parents)
        }

        assertEquals(luceneDocMap.size(), kuceneDocMap.size)
        for (d in 0 until kuceneDocMap.size) {
            assertEquals(luceneDocMap.newToOld(d), kuceneDocMap.newToOld(d), "parent-block newToOld mismatch at d=$d")
        }
    }
}
