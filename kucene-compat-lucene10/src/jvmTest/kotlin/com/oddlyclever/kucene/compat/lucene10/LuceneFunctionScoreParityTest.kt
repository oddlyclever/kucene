package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.FunctionMatchQuery
import com.oddlyclever.kucene.FunctionScoreQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleDocValuesField
import org.apache.lucene.document.Field
import org.apache.lucene.document.FloatDocValuesField
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.queries.function.FunctionMatchQuery as LuceneFunctionMatch
import org.apache.lucene.queries.function.FunctionScoreQuery as LuceneFunctionScore
import org.apache.lucene.search.BoostQuery as LuceneBoost
import org.apache.lucene.search.DoubleValuesSource as LuceneSource
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneFunctionScoreParityTest {
    private val words = listOf("red", "green", "blue", "fast", "slow")

    @Test
    fun functionScoresMatchLucene() {
        val random = Random(51)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(60)).use { w ->
            for (i in 0 until 300) w.addDocument(Document().apply {
                add(StringField("id", "$i", Field.Store.NO))
                add(TextField("body", List(1 + random.nextInt(8)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
                if (i % 7 != 0) add(NumericDocValuesField("pop", random.nextLong(-20, 1000)))
                if (i % 5 != 0) add(DoubleDocValuesField("rating", random.nextDouble(-1.0, 5.0)))
                if (i % 3 != 0) add(FloatDocValuesField("weight", random.nextFloat() * 3))
            })
            w.deleteDocuments(Term("id", "4"))
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                fun lucene(q: LuceneQuery) = ls.search(q, 1000).scoreDocs.associate { it.doc to it.score }
                fun ours(q: com.oddlyclever.kucene.Query) = ks.search(q, 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                val sources = listOf(
                    DoubleValuesSource.fromLongField("pop") to LuceneSource.fromLongField("pop"),
                    DoubleValuesSource.fromIntField("pop") to LuceneSource.fromIntField("pop"),
                    DoubleValuesSource.fromDoubleField("rating") to LuceneSource.fromDoubleField("rating"),
                    DoubleValuesSource.fromFloatField("weight") to LuceneSource.fromFloatField("weight"),
                    DoubleValuesSource.constant(2.5) to LuceneSource.constant(2.5),
                    DoubleValuesSource.Scores to LuceneSource.SCORES,
                    DoubleValuesSource.fromQuery(TermQuery("body", "slow")) to LuceneSource.fromQuery(LuceneTermQuery(Term("body", "slow"))),
                )
                for (word in listOf("red", "fast")) {
                    val oq = TermQuery("body", word)
                    val lq = LuceneTermQuery(Term("body", word))
                    for ((o, l) in sources) {
                        val expected = lucene(LuceneFunctionScore(lq, l))
                        assertTrue(expected.isNotEmpty())
                        assertEquals(expected, ours(FunctionScoreQuery(oq, o)), "$word scored by $o")
                        assertEquals(lucene(LuceneFunctionScore.boostByValue(lq, l)), ours(FunctionScoreQuery.boostByValue(oq, o)), "$word boostByValue $o")
                        assertEquals(lucene(LuceneBoost(LuceneFunctionScore(lq, l), 1.7f)), ours(BoostQuery(FunctionScoreQuery(oq, o), 1.7f)), "$word boosted $o")
                    }
                    assertEquals(
                        lucene(LuceneFunctionScore.boostByQuery(lq, LuceneTermQuery(Term("body", "blue")), 3.5f)),
                        ours(FunctionScoreQuery.boostByQuery(oq, TermQuery("body", "blue"), 3.5f)),
                        "$word boostByQuery",
                    )
                }
                val expected = lucene(LuceneFunctionMatch(LuceneSource.fromLongField("pop")) { it > 500 })
                assertTrue(expected.isNotEmpty())
                assertEquals(expected, ours(FunctionMatchQuery(DoubleValuesSource.fromLongField("pop")) { it > 500 }))
                assertEquals(
                    lucene(LuceneFunctionMatch(LuceneSource.fromDoubleField("rating")) { it in 1.0..2.0 }),
                    ours(FunctionMatchQuery(DoubleValuesSource.fromDoubleField("rating")) { it in 1.0..2.0 }),
                )
            }
        }
    }
}
