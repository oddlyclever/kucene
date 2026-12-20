package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.NumericPointUtils
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.LongPoint
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StoredField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.KnnFloatVectorQuery
import org.apache.lucene.search.MatchAllDocsQuery
import org.apache.lucene.search.Sort
import org.apache.lucene.search.SortField
import org.apache.lucene.search.TermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Lucene10IndexWriterTest {
    private val words = listOf("alpha", "beta", "gamma", "delta", "epsilon", "zeta", "eta", "theta")

    private fun tokens(text: String): List<TokenOccurrence> {
        var offset = 0
        return text.split(' ').mapIndexed { i, w ->
            val start = text.indexOf(w, offset)
            offset = start + w.length
            TokenOccurrence(w.encodeToByteArray(), i, start, start + w.length)
        }
    }

    private fun text(i: Int) = List(3 + i % 5) { words[(i * (it + 3)) % words.size] }.joinToString(" ")

    private fun doc(i: Int, version: Int = 0): Lucene10Document {
        val longBytes = ByteArray(8).also { NumericPointUtils.longToSortableBytes(i.toLong(), it, 0) }
        return Lucene10Document(listOf(
            IndexableField.Indexed.keyword("id", "$i"),
            IndexableField.Indexed("body", tokens(text(i)), IndexOptions.DocsAndFreqsAndPositionsAndOffsets),
            IndexableField.Stored("id", StoredValue.Text("$i")),
            IndexableField.Stored("version", StoredValue.LongValue(version.toLong())),
            IndexableField.DocValue.numeric("price", (i * 31L) % 1000, skipIndex = true),
            IndexableField.DocValue.sorted("cat", "c${i % 7}".encodeToByteArray()),
            IndexableField.Point("n", longBytes, 1, 8),
            IndexableField.Vector("v", floatArrayOf(i % 10 / 10f, (i % 3).toFloat(), 1f)),
        ))
    }

    private fun toLucene(dir: ByteArrayDirectory): ByteBuffersDirectory {
        val target = ByteBuffersDirectory()
        for (name in dir.listAll()) {
            if (name == "write.lock") continue
            val bytes = dir.openInput(name).use { i -> ByteArray(i.length.toInt()).also { i.readBytes(it, 0, it.size) } }
            target.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return target
    }

    private fun checkLucene(dir: ByteBuffersDirectory, expectedDocs: Set<Int>, updated: Set<Int>) {
        assertTrue(CheckIndex(dir).use { it.checkIndex() }.clean)
        DirectoryReader.open(dir).use { reader ->
            assertEquals(expectedDocs.size, reader.numDocs())
            val searcher = IndexSearcher(reader)
            for (w in words) {
                val expected = expectedDocs.count { w in text(it).split(' ') }
                assertEquals(expected, searcher.count(TermQuery(org.apache.lucene.index.Term("body", w))), "count of $w")
            }
            assertEquals(expectedDocs.count { it in 100..199 }, searcher.count(LongPoint.newRangeQuery("n", 100, 199)))
            val sorted = searcher.search(MatchAllDocsQuery.INSTANCE, 5, Sort(SortField("price", SortField.Type.LONG)))
            val prices = sorted.scoreDocs.map { reader.storedFields().document(it.doc).get("id").toInt().let { id -> (id * 31L) % 1000 } }
            assertEquals(expectedDocs.map { (it * 31L) % 1000 }.sorted().take(5), prices)
            for (u in updated.filter { it in expectedDocs }) {
                val hit = searcher.search(TermQuery(org.apache.lucene.index.Term("id", "$u")), 2)
                assertEquals(1, hit.totalHits.value())
                assertEquals(1L, reader.storedFields().document(hit.scoreDocs[0].doc).getField("version").numericValue())
            }
            assertEquals(5, searcher.search(KnnFloatVectorQuery("v", floatArrayOf(0.5f, 1f, 1f), 5), 5).scoreDocs.size)
        }
    }

    @Test
    fun addsDeletesUpdatesFlushesMergesAndCommits() {
        val dir = ByteArrayDirectory()
        val expected = HashSet<Int>()
        val updated = HashSet<Int>()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 100, mergePolicy = TieredMergePolicy().setSegmentsPerTier(3.toDouble()))).use { w ->
            for (i in 0 until 2500) {
                w.addDocument(doc(i))
                expected += i
            }
            for (i in 0 until 2500 step 17) {
                w.deleteDocuments(Term("id", "$i"))
                expected -= i
            }
            for (i in 5 until 2500 step 23) {
                w.updateDocument(Term("id", "$i"), doc(i, version = 1))
                expected += i
                updated += i
            }
            w.commit()
            assertTrue(w.segmentCount < 25, "merges ran: ${w.segmentCount} segments")
            assertEquals(expected.size, w.numDocs)
        }
        checkLucene(toLucene(dir), expected, updated)

        Lucene10IndexWriter(dir).use { w ->
            w.forceMerge(1)
            w.commit()
            assertEquals(1, w.segmentCount)
        }
        val merged = toLucene(dir)
        checkLucene(merged, expected, updated)
        DirectoryReader.open(merged).use { assertEquals(it.numDocs(), it.maxDoc()) }
        assertEquals(1, dir.listAll().count { it.startsWith("segments_") })
    }

    @Test
    fun appendsToALuceneWrittenIndex() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            for (i in 0 until 50) w.addDocument(Document().apply {
                add(StringField("id", "$i", Field.Store.YES))
                add(TextField("body", text(i), Field.Store.NO))
                add(NumericDocValuesField("price", (i * 31L) % 1000))
                add(LongPoint("n", i.toLong()))
                add(StoredField("version", 0L))
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val expected = (0 until 50).toHashSet()
        Lucene10IndexWriter(dir).use { w ->
            for (i in 50 until 70) {
                w.addDocument(Lucene10Document(listOf(
                    IndexableField.Indexed.keyword("id", "$i"),
                    IndexableField.Stored("id", StoredValue.Text("$i")),
                    IndexableField.Indexed("body", tokens(text(i))),
                    IndexableField.DocValue.numeric("price", (i * 31L) % 1000),
                    IndexableField.Point("n", ByteArray(8).also { NumericPointUtils.longToSortableBytes(i.toLong(), it, 0) }, 1, 8),
                    IndexableField.Stored("version", StoredValue.LongValue(0)),
                )))
                expected += i
            }
            for (i in listOf(3, 9, 27, 55)) {
                w.deleteDocuments(Term("id", "$i"))
                expected -= i
            }
            w.commit()
            w.forceMerge(1)
            w.commit()
        }
        val target = toLucene(dir)
        assertTrue(CheckIndex(target).use { it.checkIndex() }.clean)
        DirectoryReader.open(target).use { reader ->
            assertEquals(expected.size, reader.numDocs())
            assertEquals(1, reader.leaves().size)
            val searcher = IndexSearcher(reader)
            for (w in words) assertEquals(expected.count { w in text(it).split(' ') }, searcher.count(TermQuery(org.apache.lucene.index.Term("body", w))), w)
            assertEquals(expected.count { it in 10..60 }, searcher.count(LongPoint.newRangeQuery("n", 10, 60)))
        }
    }
    @Test
    fun builtHnswGraphsGiveLuceneHighRecall() = assertHnswRecall(merged = false)

    /** Segments built by merging (natural merges, then forceMerge) get a full graph, not exhaustive search. */
    @Test
    fun mergedSegmentsKeepHighRecallHnswGraphs() = assertHnswRecall(merged = true)

    private fun assertHnswRecall(merged: Boolean) {
        val random = kotlin.random.Random(5)
        val vectors = List(5000) { FloatArray(16) { random.nextFloat() } }
        val dir = ByteArrayDirectory()
        val config = if (merged) Lucene10IndexWriterConfig(maxBufferedDocs = 400, mergePolicy = TieredMergePolicy().setSegmentsPerTier(3.toDouble())) else Lucene10IndexWriterConfig(maxBufferedDocs = 10_000)
        Lucene10IndexWriter(dir, config).use { w ->
            for ((i, v) in vectors.withIndex()) w.addDocument(Lucene10Document(listOf(
                IndexableField.Stored("id", StoredValue.IntValue(i)),
                IndexableField.Vector("v", v),
            )))
            w.commit()
            if (merged) {
                w.forceMerge(1)
                w.commit()
                assertEquals(1, w.segmentCount)
            }
        }
        val lucene = toLucene(dir)
        assertTrue(CheckIndex(lucene).use { it.checkIndex() }.clean)
        DirectoryReader.open(lucene).use { reader ->
            val graph = reader.leaves().single().reader().let { it as org.apache.lucene.index.CodecReader }.vectorReader
                .let { (it as org.apache.lucene.codecs.perfield.PerFieldKnnVectorsFormat.FieldsReader).getFieldReader("v") as org.apache.lucene.codecs.hnsw.HnswGraphProvider }
                .getGraph("v")
            assertTrue(graph.numLevels() >= 2, "graph has upper levels")
            val searcher = IndexSearcher(reader)
            var hits = 0
            repeat(50) {
                val q = FloatArray(16) { random.nextFloat() }
                val exact = vectors.indices.sortedBy { i -> vectors[i].indices.sumOf { ((vectors[i][it] - q[it]) * (vectors[i][it] - q[it])).toDouble() } }.take(10).toSet()
                val got = searcher.search(KnnFloatVectorQuery("v", q, 10), 10).scoreDocs.map { reader.storedFields().document(it.doc).getField("id").numericValue().toInt() }
                hits += got.count { it in exact }
            }
            val recall = hits / 500.0
            assertTrue(recall >= 0.95, "recall@10 = $recall")
        }
    }
}
