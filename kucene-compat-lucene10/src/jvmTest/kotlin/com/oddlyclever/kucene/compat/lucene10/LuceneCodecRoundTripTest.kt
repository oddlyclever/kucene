package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.DocValuesSkipIndexType
import com.oddlyclever.kucene.compat.lucene.DocValuesType
import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.StoredFieldValue
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause
import org.apache.lucene.search.BooleanQuery
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.PhraseQuery
import org.apache.lucene.search.Query
import org.apache.lucene.search.TermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneCodecRoundTripTest {
    private val vocab = listOf("socket", "timeout", "retry", "handshake", "error", "warn", "cache", "node", "dns", "tls") + (0 until 200).map { "t$it" }

    private fun texts(n: Int): List<String> {
        val random = Random(8)
        return List(n) { (0 until 2 + random.nextInt(25)).joinToString(" ") { vocab[minOf(random.nextInt(vocab.size), random.nextInt(vocab.size))] } }
    }

    private fun tokens(analyzer: StandardAnalyzer, text: String): List<TokenOccurrence> {
        val out = ArrayList<TokenOccurrence>()
        analyzer.tokenStream("body", text).use { ts ->
            val term = ts.addAttribute(CharTermAttribute::class.java)
            val inc = ts.addAttribute(PositionIncrementAttribute::class.java)
            val off = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var pos = -1
            while (ts.incrementToken()) {
                pos += inc.positionIncrement
                out += TokenOccurrence(term.toString().encodeToByteArray(), pos, off.startOffset(), off.endOffset())
            }
            ts.end()
        }
        return out
    }

    private fun kuceneIndex(docs: List<String>, compound: Boolean): ByteArrayDirectory {
        val idField = FieldInfo("id", 0, omitNorms = true, indexOptions = IndexOptions.Docs)
        val bodyField = FieldInfo("body", 1, indexOptions = IndexOptions.DocsAndFreqsAndPositions)
        val ids = FieldInverter(idField)
        val body = FieldInverter(bodyField)
        StandardAnalyzer().use { analyzer ->
            docs.forEachIndexed { i, text ->
                ids.add(i, listOf(TokenOccurrence("doc$i".encodeToByteArray(), 0)))
                body.add(i, tokens(analyzer, text))
            }
        }
        val data = SegmentData(
            maxDoc = docs.size,
            fields = listOf(idField, bodyField),
            inverted = listOf(ids.build(), body.build()),
            storedFields = docs.indices.map { listOf(StoredFieldValue(0, StoredValue.Text("doc$it"))) },
        )
        val dir = ByteArrayDirectory()
        val sci = Lucene104Codec.writeSegment(dir, "_0", data, compound)
        val infos = SegmentInfos(indexCreatedVersionMajor = 10)
        infos.counter = 1
        infos.version = 1
        infos.segments += sci
        infos.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)
        return dir
    }

    private fun luceneIndex(docs: List<String>): ByteBuffersDirectory {
        val dir = ByteBuffersDirectory()
        IndexWriter(dir, IndexWriterConfig(StandardAnalyzer()).setUseCompoundFile(false)).use { w ->
            docs.forEachIndexed { i, text ->
                w.addDocument(Document().apply {
                    add(StringField("id", "doc$i", Field.Store.YES))
                    add(TextField("body", text, Field.Store.NO))
                })
            }
            w.commit()
        }
        return dir
    }

    @Test
    fun luceneOpensAndScoresKuceneWrittenSegmentsLikeItsOwn() {
        val docs = texts(3000)
        val expected = luceneIndex(docs)
        val queries: List<Query> = listOf(
            TermQuery(Term("body", "socket")),
            TermQuery(Term("body", "t150")),
            TermQuery(Term("id", "doc42")),
            BooleanQuery.Builder()
                .add(TermQuery(Term("body", "timeout")), BooleanClause.Occur.MUST)
                .add(TermQuery(Term("body", "retry")), BooleanClause.Occur.SHOULD)
                .add(TermQuery(Term("body", "dns")), BooleanClause.Occur.MUST_NOT).build(),
            PhraseQuery("body", "socket", "timeout"),
        )
        for (compound in listOf(false, true)) {
            val target = ByteBuffersDirectory()
            kuceneIndex(docs, compound).copyInto(target)
            val check = ByteArrayOutputStream()
            val status = CheckIndex(target).use { it.setInfoStream(PrintStream(check)); it.checkIndex() }
            assertTrue(status.clean, "CheckIndex failed (compound=$compound):\n$check")
            DirectoryReader.open(target).use { kReader ->
                DirectoryReader.open(expected).use { lReader ->
                    assertEquals(lReader.numDocs(), kReader.numDocs())
                    for (q in queries) {
                        val l = IndexSearcher(lReader).search(q, 50)
                        val k = IndexSearcher(kReader).search(q, 50)
                        assertEquals(l.totalHits.value(), k.totalHits.value(), "hits for $q")
                        for (i in l.scoreDocs.indices) {
                            assertEquals(l.scoreDocs[i].doc, k.scoreDocs[i].doc, "rank $i doc for $q")
                            assertEquals(l.scoreDocs[i].score, k.scoreDocs[i].score, "rank $i score for $q")
                        }
                    }
                    assertEquals("doc7", kReader.storedFields().document(7).get("id"))
                }
            }
        }
    }

    @Test
    fun kuceneSearchesLuceneWrittenIndexWithLuceneScores() {
        val docs = texts(5000)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(1500)).use { w ->
            docs.forEachIndexed { i, text ->
                w.addDocument(Document().apply {
                    add(StringField("id", "doc$i", Field.Store.YES))
                    add(TextField("body", text, Field.Store.NO))
                })
            }
            w.commit()
            for (i in 0 until 5000 step 37) w.deleteDocuments(Term("id", "doc$i"))
            w.commit()
        }
        Lucene10IndexReader.open(lucene.toKucene()).use { kReader ->
            DirectoryReader.open(lucene).use { lReader ->
                assertTrue(kReader.segments.size > 1, "expected several segments")
                assertEquals(lReader.numDocs(), kReader.numDocs)
                for (word in listOf("socket", "timeout", "t3", "t199", "tls")) {
                    val l = IndexSearcher(lReader).search(TermQuery(Term("body", word)), 20)
                    val k = kReader.termQuery("body", word.encodeToByteArray(), 20)
                    assertEquals(l.scoreDocs.size, k.size, "hits for $word")
                    for (i in k.indices) {
                        assertEquals(l.scoreDocs[i].score, k[i].score, "score rank $i for $word")
                        assertEquals(l.scoreDocs[i].doc, k[i].doc, "doc rank $i for $word")
                    }
                }
            }
        }
    }

    @Test
    fun luceneSearchesKuceneWrittenVectors() {
        val random = Random(12)
        val vectors = List(60) { FloatArray(4) { random.nextFloat() } }
        val vecField = FieldInfo("vec", 0, vectorDimension = 4, vectorEncoding = com.oddlyclever.kucene.compat.lucene.VectorEncoding.Float32, vectorSimilarity = com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction.Euclidean)
        val data = SegmentData(
            maxDoc = 60,
            fields = listOf(vecField),
            inverted = emptyList(),
            storedFields = List(60) { emptyList() },
            vectors = listOf(com.oddlyclever.kucene.compat.lucene.FieldVectors(0, com.oddlyclever.kucene.compat.lucene.VectorEncoding.Float32, com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction.Euclidean, 4, IntArray(60) { it }, floatVectors = vectors) to null),
        )
        val dir = ByteArrayDirectory()
        val infos = SegmentInfos(10).apply { segments += Lucene104Codec.writeSegment(dir, "_0", data); counter = 1 }
        infos.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)
        val target = ByteBuffersDirectory()
        dir.copyInto(target)
        assertTrue(CheckIndex(target).use { it.checkIndex() }.clean)
        DirectoryReader.open(target).use { reader ->
            val query = floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f)
            val hits = IndexSearcher(reader).search(org.apache.lucene.search.KnnFloatVectorQuery("vec", query, 5), 5)
            val expected = vectors.indices.sortedByDescending { i ->
                1f / (1f + vectors[i].indices.sumOf { ((vectors[i][it] - query[it]) * (vectors[i][it] - query[it])).toDouble() }.toFloat())
            }.take(5)
            assertEquals(expected, hits.scoreDocs.map { it.doc })
        }
    }
    @Test
    fun luceneSearchesKuceneWrittenScalarQuantizedVectors() {
        val random = Random(13)
        val vectors = List(60) { FloatArray(8) { random.nextFloat() } }
        val similarity = com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction.Euclidean
        val vecField = FieldInfo("vec", 0, vectorDimension = 8, vectorEncoding = com.oddlyclever.kucene.compat.lucene.VectorEncoding.Float32, vectorSimilarity = similarity)
        for (encoding in com.oddlyclever.kucene.compat.lucene.ScalarEncoding.entries) {
            val data = SegmentData(
                maxDoc = 60,
                fields = listOf(vecField),
                inverted = emptyList(),
                storedFields = List(60) { emptyList() },
                vectors = listOf(com.oddlyclever.kucene.compat.lucene.FieldVectors(0, com.oddlyclever.kucene.compat.lucene.VectorEncoding.Float32, similarity, 8, IntArray(60) { it }, floatVectors = vectors) to null),
            )
            val dir = ByteArrayDirectory()
            val infos = SegmentInfos(10).apply { segments += Lucene104Codec.writeSegment(dir, "_0", data, vectorQuantization = encoding); counter = 1 }
            infos.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)
            val target = ByteBuffersDirectory()
            dir.copyInto(target)
            assertTrue(CheckIndex(target).use { it.checkIndex() }.clean, "$encoding")
            DirectoryReader.open(target).use { reader ->
                val hits = IndexSearcher(reader).search(org.apache.lucene.search.KnnFloatVectorQuery("vec", FloatArray(8) { 0.5f }, 5), 5)
                assertEquals(5, hits.scoreDocs.size, "$encoding")
            }
        }
    }
    @Test
    fun luceneSortsByKuceneWrittenDocValuesAndKuceneReadsThemBack() {
        val fields = listOf(
            FieldInfo("price", 0, docValuesType = DocValuesType.Numeric, docValuesSkipIndex = DocValuesSkipIndexType.Range),
            FieldInfo("tag", 1, docValuesType = DocValuesType.Sorted),
            FieldInfo("tags", 2, docValuesType = DocValuesType.SortedSet),
            FieldInfo("sizes", 3, docValuesType = DocValuesType.SortedNumeric),
            FieldInfo("blob", 4, docValuesType = DocValuesType.Binary),
        )
        val docs = IntArray(200) { it }
        val values = listOf(
            0 to com.oddlyclever.kucene.compat.lucene.DocValuesField.Numeric(docs, LongArray(200) { ((it * 37) % 200).toLong() }),
            1 to com.oddlyclever.kucene.compat.lucene.DocValuesField.Sorted(docs, List(200) { "t${it % 13}".encodeToByteArray() }),
            2 to com.oddlyclever.kucene.compat.lucene.DocValuesField.SortedSet(docs, List(200) { listOf("a${it % 5}".encodeToByteArray(), "b${it % 3}".encodeToByteArray()) }),
            3 to com.oddlyclever.kucene.compat.lucene.DocValuesField.SortedNumeric(IntArray(100) { it * 2 }, List(100) { longArrayOf(it.toLong(), -it.toLong()) }),
            4 to com.oddlyclever.kucene.compat.lucene.DocValuesField.Binary(IntArray(50) { it * 4 }, List(50) { "blob$it".encodeToByteArray() }),
        )
        val data = SegmentData(maxDoc = 200, fields = fields, inverted = emptyList(), storedFields = List(200) { emptyList() }, docValues = values)
        val dir = ByteArrayDirectory()
        val infos = SegmentInfos(10).apply { segments += Lucene104Codec.writeSegment(dir, "_0", data, useCompoundFile = true); counter = 1 }
        infos.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)
        val target = ByteBuffersDirectory()
        dir.copyInto(target)
        assertTrue(CheckIndex(target).use { it.checkIndex() }.clean)
        DirectoryReader.open(target).use { reader ->
            val sort = org.apache.lucene.search.Sort(org.apache.lucene.search.SortField("price", org.apache.lucene.search.SortField.Type.LONG))
            val top = IndexSearcher(reader).search(org.apache.lucene.search.MatchAllDocsQuery.INSTANCE, 3, sort)
            val expected = (0 until 200).sortedBy { (it * 37) % 200 }.take(3)
            assertEquals(expected, top.scoreDocs.map { it.doc })
            val sets = reader.leaves().single().reader().getSortedSetDocValues("tags")
            sets.advanceExact(7)
            assertEquals(listOf("a2", "b1"), List(sets.docValueCount()) { sets.lookupOrd(sets.nextOrd()).utf8ToString() })
        }
        Lucene10IndexReader.open(dir).use { r ->
            val seg = r.segments.single()
            val sizes = seg.docValues("sizes") as com.oddlyclever.kucene.compat.lucene.DocValuesField.SortedNumeric
            assertEquals(listOf(-5L, 5L), sizes.values[5].toList())
            val tag = seg.docValues("tag") as com.oddlyclever.kucene.compat.lucene.DocValuesField.Sorted
            assertEquals("t${150 % 13}", tag.values[150].decodeToString())
        }
    }

    @Test
    fun kuceneReadsLuceneWrittenDocValues() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setUseCompoundFile(true)).use { w ->
            for (i in 0 until 300) w.addDocument(Document().apply {
                add(org.apache.lucene.document.NumericDocValuesField("n", i * 3L))
                if (i % 2 == 0) add(org.apache.lucene.document.SortedDocValuesField("s", org.apache.lucene.util.BytesRef("v${i % 7}")))
            })
            w.commit()
        }
        val kucene = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, org.apache.lucene.store.IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            kucene.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        Lucene10IndexReader.open(kucene).use { r ->
            val seg = r.segments.single()
            assertEquals(897L, (seg.docValues("n") as com.oddlyclever.kucene.compat.lucene.DocValuesField.Numeric).values[299])
            val s = seg.docValues("s") as com.oddlyclever.kucene.compat.lucene.DocValuesField.Sorted
            assertEquals(150, s.docs.size)
            assertEquals("v${20 % 7}", s.values[10].decodeToString())
        }
    }
}
