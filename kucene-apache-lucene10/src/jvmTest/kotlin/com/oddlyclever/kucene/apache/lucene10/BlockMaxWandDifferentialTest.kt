package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Block-Max WAND must return exactly the exhaustive top-k, on real Lucene 10 block impacts. */
class BlockMaxWandDifferentialTest {
    @Test
    fun wandTopKEqualsExhaustiveTopK() {
        val random = Random(17)
        // Zipf-ish vocabulary so some terms span many 128/256-doc blocks and others are rare.
        val vocab = List(60) { "t$it" }
        fun word(): String = vocab[minOf(vocab.size - 1, (vocab.size * random.nextDouble().let { it * it * it }).toInt())]
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 3000)).use { w ->
            for (i in 0 until 9000) {
                val len = 1 + random.nextInt(if (random.nextInt(10) == 0) 200 else 20)
                val words = List(len) { word() }
                w.addDocument(Lucene10Document(listOf(
                    IndexableField.Indexed.keyword("id", "$i"),
                    IndexableField.Indexed("body", words.mapIndexed { p, t -> TokenOccurrence(t.encodeToByteArray(), p) }),
                )))
            }
            for (i in 0 until 9000 step 11) w.deleteDocuments(Term("id", "$i"))
            w.commit()
        }
        Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
            val searcher = IndexSearcher(reader)
            var compared = 0
            repeat(300) {
                val n = 1 + random.nextInt(5)
                val q: Query = if (n == 1) TermQuery("body", word()) else BooleanQuery(List(n) { BooleanClause(TermQuery("body", word()), Occur.Should) })
                val k = listOf(1, 5, 10, 50)[random.nextInt(4)]
                val exhaustive = searcher.search(q, k, totalHitsThreshold = Int.MAX_VALUE)
                val wand = searcher.search(q, k, totalHitsThreshold = 0)
                assertEquals(exhaustive.scoreDocs.size, wand.scoreDocs.size, "$q k=$k size")
                for ((e, g) in exhaustive.scoreDocs.zip(wand.scoreDocs)) {
                    assertTrue(abs(e.score - g.score) < 1e-9, "$q k=$k scores ${exhaustive.scoreDocs} vs ${wand.scoreDocs}")
                }
                assertEquals(exhaustive.scoreDocs.map { it.docId }, wand.scoreDocs.map { it.docId }, "$q k=$k docs")
                compared++
            }
            assertEquals(300, compared)
        }
    }
}
