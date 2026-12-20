package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.JoinQuery
import com.oddlyclever.kucene.JoinScoreMode
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.ToChildBlockJoinQuery
import com.oddlyclever.kucene.ToParentBlockJoinQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.join.JoinUtil
import org.apache.lucene.search.join.QueryBitSetProducer
import org.apache.lucene.search.join.ScoreMode
import org.apache.lucene.search.join.ToChildBlockJoinQuery as LuceneToChild
import org.apache.lucene.search.join.ToParentBlockJoinQuery as LuceneToParent
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LuceneJoinParityTest {
    private val words = listOf("red", "green", "blue", "fast", "slow", "big", "small")

    private fun copy(lucene: ByteBuffersDirectory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return dir
    }

    private fun mode(m: JoinScoreMode): ScoreMode = when (m) {
        JoinScoreMode.None -> ScoreMode.None
        JoinScoreMode.Avg -> ScoreMode.Avg
        JoinScoreMode.Max -> ScoreMode.Max
        JoinScoreMode.Total -> ScoreMode.Total
        JoinScoreMode.Min -> ScoreMode.Min
    }

    private fun luceneHits(searcher: LuceneSearcher, query: LuceneQuery): Map<Int, Float> =
        searcher.search(query, maxOf(1, searcher.indexReader.maxDoc())).scoreDocs.associate { it.doc to it.score }

    private fun ourHits(searcher: IndexSearcher, query: com.oddlyclever.kucene.Query): Map<Int, Float> =
        searcher.search(query, maxOf(1, searcher.reader.maxDoc)).scoreDocs.associate { it.docId to it.score.toFloat() }

    @Test
    fun termJoinMatchesLucene() {
        val random = Random(49)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(70)).use { w ->
            for (i in 0 until 400) w.addDocument(Document().apply {
                if (i % 4 == 0) {
                    add(StringField("id", "p${i / 4}", Field.Store.NO))
                } else {
                    add(TextField("body", List(1 + random.nextInt(8)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
                    if (i % 11 != 0) add(SortedDocValuesField("product", BytesRef("p${random.nextInt(110)}")))
                    repeat(random.nextInt(4)) { add(SortedSetDocValuesField("products", BytesRef("p${random.nextInt(110)}"))) }
                }
            })
            w.deleteDocuments(Term("id", "p7"))
            w.commit()
        }
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(copy(lucene)).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                for (word in listOf("red", "fast", "small")) for (multi in listOf(false, true)) for (m in JoinScoreMode.entries) {
                    val field = if (multi) "products" else "product"
                    val expected = luceneHits(ls, JoinUtil.createJoinQuery(field, multi, "id", LuceneTermQuery(Term("body", word)), ls, mode(m)))
                    val got = ourHits(ks, JoinQuery(field, multi, "id", TermQuery("body", word), m))
                    assertTrue(expected.isNotEmpty(), "$word $multi $m matched nothing")
                    assertEquals(expected, got, "join $field from body:$word mode=$m")
                }
            }
        }
    }

    @Test
    fun blockJoinMatchesLucene() {
        val random = Random(7)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(40)).use { w ->
            for (b in 0 until 60) {
                val block = ArrayList<Document>()
                repeat(random.nextInt(6)) {
                    block += Document().apply {
                        add(TextField("skill", List(1 + random.nextInt(6)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
                    }
                }
                block += Document().apply {
                    add(StringField("type", "parent", Field.Store.NO))
                    add(StringField("block", "b$b", Field.Store.NO))
                    add(TextField("title", List(1 + random.nextInt(4)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
                }
                w.addDocuments(block)
            }
            w.commit()
        }
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            val parents = QueryBitSetProducer(LuceneTermQuery(Term("type", "parent")))
            Lucene10IndexReader.open(copy(lucene)).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                val ourParents = TermQuery("type", "parent")
                for (word in listOf("red", "slow", "big")) {
                    for (m in JoinScoreMode.entries) {
                        val expected = luceneHits(ls, LuceneToParent(LuceneTermQuery(Term("skill", word)), parents, mode(m)))
                        val got = ourHits(ks, ToParentBlockJoinQuery(TermQuery("skill", word), ourParents, m))
                        assertTrue(expected.isNotEmpty())
                        assertEquals(expected, got, "to-parent skill:$word mode=$m")
                    }
                    val expected = luceneHits(ls, LuceneToChild(LuceneTermQuery(Term("title", word)), parents))
                    val got = ourHits(ks, ToChildBlockJoinQuery(TermQuery("title", word), ourParents))
                    assertEquals(expected, got, "to-child title:$word")
                }
                assertFailsWith<IllegalStateException> { ks.search(ToParentBlockJoinQuery(TermQuery("type", "parent"), ourParents, JoinScoreMode.Max)) }
                assertFailsWith<IllegalStateException> { ks.search(ToChildBlockJoinQuery(TermQuery("skill", "red"), ourParents)) }
            }
        }
    }

    @Test
    fun writerKeepsBlocksTogetherThroughFlushesAndMerges() {
        val random = Random(3)
        fun tokens(text: String) = text.split(" ").mapIndexed { i, t -> TokenOccurrence(t.encodeToByteArray(), i, 0, t.length) }
        val dir = ByteArrayDirectory()
        val childCounts = ArrayList<Int>()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 7, mergePolicy = TieredMergePolicy().setSegmentsPerTier(4.0).setFloorSegmentMB(0.0001))).use { w ->
            for (b in 0 until 50) {
                val children = 1 + random.nextInt(5)
                childCounts += children
                w.addDocuments(List(children) { Lucene10Document(listOf(IndexableField.Indexed("skill", tokens("red")))) } +
                    Lucene10Document(listOf(IndexableField.Indexed.keyword("type", "parent"), IndexableField.Indexed.keyword("block", "b$b"))))
            }
            w.commit()
        }
        val lucene = ByteBuffersDirectory()
        for (name in dir.listAll()) {
            if (name == "write.lock") continue
            val bytes = dir.openInput(name).use { input -> ByteArray(input.length.toInt()).also { input.readBytes(it, 0, it.size) } }
            lucene.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        DirectoryReader.open(lucene).use { lr ->
            assertTrue(lr.leaves().size > 1, "expected several segments")
            val ls = LuceneSearcher(lr)
            val parents = QueryBitSetProducer(LuceneTermQuery(Term("type", "parent")))
            val hits = ls.search(LuceneToParent(LuceneTermQuery(Term("skill", "red")), parents, ScoreMode.Total), 100).scoreDocs
            assertEquals(50, hits.size)
            for (b in 0 until 50) {
                val parentDoc = ls.search(LuceneTermQuery(Term("block", "b$b")), 1).scoreDocs.single().doc
                val children = luceneHits(ls, LuceneToChild(LuceneTermQuery(Term("block", "b$b")), parents))
                assertEquals(childCounts[b], children.size, "block $b")
                assertEquals((parentDoc - childCounts[b] until parentDoc).toSet(), children.keys, "block $b children precede parent")
            }
        }
    }
}
