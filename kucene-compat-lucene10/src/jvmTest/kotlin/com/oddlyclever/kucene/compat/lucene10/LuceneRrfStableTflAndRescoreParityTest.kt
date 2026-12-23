package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.DoubleValuesSourceRescorer
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.NGramPhraseQuery
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.RescoreTopNQuery
import com.oddlyclever.kucene.ScoreDoc
import com.oddlyclever.kucene.StableTflSimilarity
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TopDocs
import com.oddlyclever.kucene.TotalHitsRelation
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.BoostQuery as LBoostQuery
import org.apache.lucene.search.DoubleValuesSource as LDoubleValuesSource
import org.apache.lucene.search.DoubleValuesSourceRescorer as LDoubleValuesSourceRescorer
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.NGramPhraseQuery as LNGramPhraseQuery
import org.apache.lucene.search.PhraseQuery as LPhraseQuery
import org.apache.lucene.search.RescoreTopNQuery as LRescoreTopNQuery
import org.apache.lucene.search.ScoreDoc as LScoreDoc
import org.apache.lucene.search.TermQuery as LTermQuery
import org.apache.lucene.search.TopDocs as LTopDocs
import org.apache.lucene.search.TotalHits
import org.apache.lucene.search.similarities.StableTflSimilarity as LStableTfl
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneRrfStableTflAndRescoreParityTest {
    private fun copyToByteArrayDir(lucene: ByteBuffersDirectory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) {
            lucene.openInput(name, IOContext.DEFAULT).use { input ->
                val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
                dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
            }
        }
        return dir
    }

    @Test
    fun topDocsRrfMatchesLucene10() {
        val l1 = LTopDocs(
            TotalHits(5, TotalHits.Relation.EQUAL_TO),
            arrayOf(LScoreDoc(2, 10f), LScoreDoc(0, 8f), LScoreDoc(4, 3f)),
        )
        val l2 = LTopDocs(
            TotalHits(7, TotalHits.Relation.GREATER_THAN_OR_EQUAL_TO),
            arrayOf(LScoreDoc(0, 9f), LScoreDoc(3, 6f), LScoreDoc(2, 4f)),
        )
        val k1 = TopDocs(5, listOf(ScoreDoc(2, 10.0f), ScoreDoc(0, 8.0f), ScoreDoc(4, 3.0f)), TotalHitsRelation.EqualTo)
        val k2 = TopDocs(7, listOf(ScoreDoc(0, 9.0f), ScoreDoc(3, 6.0f), ScoreDoc(2, 4.0f)), TotalHitsRelation.GreaterThanOrEqualTo)

        val lRrf = LTopDocs.rrf(4, 60, arrayOf(l1, l2))
        val kRrf = TopDocs.rrf(4, 60, listOf(k1, k2))
        assertEquals(lRrf.totalHits.value.toInt(), kRrf.totalHits)
        assertEquals(TotalHitsRelation.GreaterThanOrEqualTo, kRrf.totalHitsRelation)
        assertEquals(lRrf.scoreDocs.size, kRrf.scoreDocs.size)
        for (i in lRrf.scoreDocs.indices) {
            assertEquals(lRrf.scoreDocs[i].doc, kRrf.scoreDocs[i].docId)
            assertEquals(lRrf.scoreDocs[i].shardIndex, kRrf.scoreDocs[i].shardIndex)
            assertTrue(abs(lRrf.scoreDocs[i].score - kRrf.scoreDocs[i].score) < 1e-7)
        }

        // Tie-breaking with explicit shardIndex values
        val ls1 = LTopDocs(TotalHits(2, TotalHits.Relation.EQUAL_TO), arrayOf(LScoreDoc(5, 1f, 2), LScoreDoc(1, 0.5f, 0)))
        val ls2 = LTopDocs(TotalHits(1, TotalHits.Relation.EQUAL_TO), arrayOf(LScoreDoc(5, 1f, 0)))
        val ks1 = TopDocs(2, listOf(ScoreDoc(5, 1.0f, 2), ScoreDoc(1, 0.5f, 0)))
        val ks2 = TopDocs(1, listOf(ScoreDoc(5, 1.0f, 0)))
        val lSharded = LTopDocs.rrf(10, 10, arrayOf(ls1, ls2))
        val kSharded = TopDocs.rrf(10, 10, listOf(ks1, ks2))
        assertEquals(lSharded.scoreDocs.map { it.doc to it.shardIndex }, kSharded.scoreDocs.map { it.docId to it.shardIndex })
    }

    @Test
    fun stableTflRescorerRescoreTopNAndNGramPhraseMatchLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            fun add(id: String, body: String, ngram: String, weight: Long?) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.NO))
                add(TextField("ngram", ngram, Field.Store.NO))
                if (weight != null) add(NumericDocValuesField("weight", weight))
            }
            w.addDocument(add("0", "red extraordinary red", "ab bc cd de ef", 10L))
            w.addDocument(add("1", "red blue green yellow orange", "ab xx cd de ef", 50L))
            w.addDocument(add("2", "red extraordinary blue", "xx ab bc cd de", 30L))
            w.addDocument(add("3", "red", "ab bc cd", null))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                // 1. StableTflSimilarity (default and custom k1, c)
                for ((lSim, kSim) in listOf(
                    LStableTfl() to StableTflSimilarity(),
                    LStableTfl(1.6f, 0.5f) to StableTflSimilarity(1.6f, 0.5f),
                )) {
                    val ls = LuceneSearcher(lr).apply { similarity = lSim }
                    val ks = IndexSearcher(kr, similarity = kSim)
                    for ((lq, kq) in listOf(
                        LTermQuery(Term("body", "red")) to TermQuery("body", "red"),
                        LTermQuery(Term("body", "extraordinary")) to TermQuery("body", "extraordinary"),
                        LPhraseQuery("body", "red", "extraordinary") to PhraseQuery("body", listOf("red", "extraordinary")),
                    )) {
                        val lt = ls.search(lq, 10)
                        val kt = ks.search(kq, 10)
                        assertEquals(lt.scoreDocs.size, kt.scoreDocs.size)
                        for (i in lt.scoreDocs.indices) {
                            assertEquals(lt.scoreDocs[i].doc, kt.scoreDocs[i].docId)
                            assertTrue(
                                abs(lt.scoreDocs[i].score - kt.scoreDocs[i].score) < 1e-5,
                                "StableTfl mismatch at $i: lucene=${lt.scoreDocs[i].score} kucene=${kt.scoreDocs[i].score}",
                            )
                        }
                    }
                }

                val ls = LuceneSearcher(lr)
                val ks = IndexSearcher(kr)

                // 2. DoubleValuesSourceRescorer parity
                val lFirst = ls.search(LTermQuery(Term("body", "red")), 10)
                val kFirst = ks.search(TermQuery("body", "red"), 10)
                val lRescorer = object : LDoubleValuesSourceRescorer(LDoubleValuesSource.fromLongField("weight")) {
                    override fun combine(firstPassScore: Float, valuePresent: Boolean, sourceValue: Double): Float =
                        if (valuePresent) (firstPassScore + sourceValue * 0.25).toFloat() else firstPassScore
                }
                val kRescorer = object : DoubleValuesSourceRescorer(DoubleValuesSource.fromLongField("weight")) {
                    override fun combine(firstPassScore: Float, valuePresent: Boolean, sourceValue: Double): Float =
                        if (valuePresent) (firstPassScore + sourceValue * 0.25).toFloat() else firstPassScore
                }
                val lRescored = lRescorer.rescore(ls, lFirst, 3)
                val kRescored = kRescorer.rescore(ks, kFirst, 3)
                assertEquals(lRescored.scoreDocs.size, kRescored.scoreDocs.size)
                for (i in lRescored.scoreDocs.indices) {
                    assertEquals(lRescored.scoreDocs[i].doc, kRescored.scoreDocs[i].docId)
                    assertTrue(abs(lRescored.scoreDocs[i].score - kRescored.scoreDocs[i].score) < 1e-5)
                }

                // 3. RescoreTopNQuery + BoostQuery wrapping parity
                val lRescoreQ = LRescoreTopNQuery(LTermQuery(Term("body", "red")), LDoubleValuesSource.fromLongField("weight"), 3)
                val kRescoreQ = RescoreTopNQuery(TermQuery("body", "red"), DoubleValuesSource.fromLongField("weight"), 3)
                val ltRescore = ls.search(lRescoreQ, 10)
                val ktRescore = ks.search(kRescoreQ, 10)
                assertEquals(ltRescore.scoreDocs.map { it.doc }, ktRescore.scoreDocs.map { it.docId })
                for (i in ltRescore.scoreDocs.indices) {
                    assertTrue(abs(ltRescore.scoreDocs[i].score - ktRescore.scoreDocs[i].score) < 1e-5)
                }

                val ltBoosted = ls.search(LBoostQuery(lRescoreQ, 1.5f), 10)
                val ktBoosted = ks.search(BoostQuery(kRescoreQ, 1.5f), 10)
                assertEquals(ltBoosted.scoreDocs.map { it.doc }, ktBoosted.scoreDocs.map { it.docId })
                for (i in ltBoosted.scoreDocs.indices) {
                    assertTrue(abs(ltBoosted.scoreDocs[i].score - ktBoosted.scoreDocs[i].score) < 1e-5)
                }

                // 4. NGramPhraseQuery rewrite & search parity
                val lNgram = LNGramPhraseQuery(2, LPhraseQuery("ngram", "ab", "bc", "cd", "de", "ef"))
                val kNgram = NGramPhraseQuery(2, PhraseQuery("ngram", listOf("ab", "bc", "cd", "de", "ef")))
                val lRewritten = lNgram.rewrite(ls) as LPhraseQuery
                val kRewritten = kNgram.rewrite()
                assertEquals(lRewritten.terms.map { it.text() }, kRewritten.terms)
                assertEquals(lRewritten.positions.toList(), kRewritten.positions)

                val ltNgram = ls.search(lNgram, 10)
                val ktNgram = ks.search(kNgram, 10)
                assertEquals(ltNgram.scoreDocs.map { it.doc }, ktNgram.scoreDocs.map { it.docId })
                for (i in ltNgram.scoreDocs.indices) {
                    assertTrue(abs(ltNgram.scoreDocs[i].score - ktNgram.scoreDocs[i].score) < 1e-5)
                }
            }
        }
    }
}
