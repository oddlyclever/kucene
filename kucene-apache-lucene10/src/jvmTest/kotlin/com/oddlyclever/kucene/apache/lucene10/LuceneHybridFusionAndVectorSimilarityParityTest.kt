package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.BayesianScoreEstimator
import com.oddlyclever.kucene.BayesianScoreQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.ByteVectorSimilarityQuery
import com.oddlyclever.kucene.FloatVectorSimilarityQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LogOddsFusionQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.KnnByteVectorField
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.index.VectorSimilarityFunction
import org.apache.lucene.search.BayesianScoreEstimator as LBayesianEstimator
import org.apache.lucene.search.BayesianScoreQuery as LBayesianScoreQuery
import org.apache.lucene.search.BoostQuery as LBoostQuery
import org.apache.lucene.search.ByteVectorSimilarityQuery as LByteVectorSimQuery
import org.apache.lucene.search.FloatVectorSimilarityQuery as LFloatVectorSimQuery
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.LogOddsFusionQuery as LLogOddsFusionQuery
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.TermQuery as LTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneHybridFusionAndVectorSimilarityParityTest {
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

    private fun assertParity(
        label: String,
        ls: LuceneSearcher,
        ks: IndexSearcher,
        lq: LuceneQuery,
        kq: Query,
    ) {
        val lt = ls.search(lq, 20)
        val kt = ks.search(kq, 20)
        assertEquals(lt.totalHits.value.toInt(), kt.totalHits, "$label totalHits")
        assertEquals(lt.scoreDocs.size, kt.scoreDocs.size, "$label scoreDocs.size")
        for (i in lt.scoreDocs.indices) {
            assertEquals(lt.scoreDocs[i].doc, kt.scoreDocs[i].docId, "$label doc[$i]")
            assertTrue(
                abs(lt.scoreDocs[i].score - kt.scoreDocs[i].score) < 1e-5,
                "$label score[$i] mismatch: lucene=${lt.scoreDocs[i].score} kucene=${kt.scoreDocs[i].score}",
            )
        }
    }

    @Test
    fun bayesianScoreLogOddsFusionAndVectorSimilarityMatchLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            fun add(id: String, title: String, body: String, tag: String, fv: FloatArray, bv: ByteArray) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(StringField("tag", tag, Field.Store.YES))
                add(TextField("title", title, Field.Store.NO))
                add(TextField("body", body, Field.Store.NO))
                add(KnnFloatVectorField("fv", fv, VectorSimilarityFunction.COSINE))
                add(KnnByteVectorField("bv", bv, VectorSimilarityFunction.DOT_PRODUCT))
            }
            w.addDocument(add("0", "red blue", "red green blue red", "keep", floatArrayOf(1.0f, 0.0f), byteArrayOf(10, 0)))
            w.addDocument(add("1", "red", "red red blue yellow orange", "drop", floatArrayOf(0.95f, 0.31f), byteArrayOf(9, 2)))
            w.addDocument(add("2", "green", "blue green yellow", "keep", floatArrayOf(0.8f, 0.6f), byteArrayOf(7, 5)))
            w.addDocument(add("3", "red green", "orange purple", "keep", floatArrayOf(0.0f, 1.0f), byteArrayOf(0, 10)))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ks = IndexSearcher(kr)

                // 1. BayesianScoreEstimator.estimate exact parameter parity
                val lp = LBayesianEstimator.estimate(ls, "body", 6, 2, 1234L)
                val kp = BayesianScoreEstimator.estimate(ks, "body", 6, 2, 1234L)
                assertTrue(abs(lp.alpha() - kp.alpha) < 1e-5, "alpha: ${lp.alpha()} vs ${kp.alpha}")
                assertTrue(abs(lp.beta() - kp.beta) < 1e-5, "beta: ${lp.beta()} vs ${kp.beta}")
                assertTrue(abs(lp.baseRate() - kp.baseRate) < 1e-5, "baseRate: ${lp.baseRate()} vs ${kp.baseRate}")

                // 2. BayesianScoreQuery (no baseRate, with baseRate, and BoostQuery-wrapped)
                val lBodyRed = LTermQuery(Term("body", "red"))
                val kBodyRed = TermQuery("body", "red")
                assertParity(
                    "BayesianScoreQuery(noBaseRate)",
                    ls,
                    ks,
                    LBayesianScoreQuery(lBodyRed, 1.2f, 0.3f),
                    BayesianScoreQuery(kBodyRed, 1.2f, 0.3f),
                )
                assertParity(
                    "BayesianScoreQuery(withBaseRate)",
                    ls,
                    ks,
                    LBayesianScoreQuery(lBodyRed, 1.2f, 0.3f, 0.2f),
                    BayesianScoreQuery(kBodyRed, 1.2f, 0.3f, 0.2f),
                )
                assertParity(
                    "BoostQuery(BayesianScoreQuery)",
                    ls,
                    ks,
                    LBoostQuery(LBayesianScoreQuery(lBodyRed, 1.2f, 0.3f, 0.2f), 1.8f),
                    BoostQuery(BayesianScoreQuery(kBodyRed, 1.2f, 0.3f, 0.2f), 1.8f),
                )

                // 3. LogOddsFusionQuery (uniform, weighted, normalized, and BoostQuery-wrapped)
                val lSigA = LBayesianScoreQuery(lBodyRed, 1.5f, 0.25f)
                val lSigB = LBayesianScoreQuery(LTermQuery(Term("title", "red")), 1.1f, 0.2f)
                val kSigA = BayesianScoreQuery(kBodyRed, 1.5f, 0.25f)
                val kSigB = BayesianScoreQuery(TermQuery("title", "red"), 1.1f, 0.2f)

                assertParity(
                    "LogOddsFusion(uniform)",
                    ls,
                    ks,
                    LLogOddsFusionQuery(listOf(lSigA, lSigB)),
                    LogOddsFusionQuery(listOf(kSigA, kSigB)),
                )
                assertParity(
                    "LogOddsFusion(weighted)",
                    ls,
                    ks,
                    LLogOddsFusionQuery(listOf(lSigA, lSigB), 0.7f, floatArrayOf(0.75f, 0.25f)),
                    LogOddsFusionQuery(listOf(kSigA, kSigB), 0.7f, floatArrayOf(0.75f, 0.25f)),
                )
                assertParity(
                    "LogOddsFusion(normalized)",
                    ls,
                    ks,
                    LLogOddsFusionQuery(
                        listOf(lSigA, lSigB),
                        0.5f,
                        floatArrayOf(0.6f, 0.4f),
                        floatArrayOf(-1.5f, -1.5f),
                        floatArrayOf(3.0f, 3.0f),
                    ),
                    LogOddsFusionQuery(
                        listOf(kSigA, kSigB),
                        0.5f,
                        floatArrayOf(0.6f, 0.4f),
                        floatArrayOf(-1.5f, -1.5f),
                        floatArrayOf(3.0f, 3.0f),
                    ),
                )
                assertParity(
                    "BoostQuery(LogOddsFusion)",
                    ls,
                    ks,
                    LBoostQuery(LLogOddsFusionQuery(listOf(lSigA, lSigB), 0.5f, floatArrayOf(0.3f, 0.7f)), 1.6f),
                    BoostQuery(LogOddsFusionQuery(listOf(kSigA, kSigB), 0.5f, floatArrayOf(0.3f, 0.7f)), 1.6f),
                )

                // 4. FloatVectorSimilarityQuery (Adaptive & Explicit, unfiltered & filtered)
                val targetF = floatArrayOf(1.0f, 0.0f)
                val lKeepFilter = LTermQuery(Term("tag", "keep"))
                val kKeepFilter = TermQuery("tag", "keep")
                assertParity(
                    "FloatVectorSimilarityQuery.Adaptive",
                    ls,
                    ks,
                    LFloatVectorSimQuery.Adaptive("fv", targetF, 0.85f, 1.0f, null),
                    FloatVectorSimilarityQuery.adaptive("fv", targetF, 0.85f, decay = 1.0f),
                )
                assertParity(
                    "FloatVectorSimilarityQuery.Explicit(filtered)",
                    ls,
                    ks,
                    LFloatVectorSimQuery.Explicit("fv", targetF, 0.5f, 0.85f, lKeepFilter),
                    FloatVectorSimilarityQuery.explicit("fv", targetF, 0.5f, 0.85f, kKeepFilter),
                )

                // 5. ByteVectorSimilarityQuery (Adaptive & Explicit, unfiltered & filtered)
                val targetB = byteArrayOf(10, 0)
                assertParity(
                    "ByteVectorSimilarityQuery.Adaptive",
                    ls,
                    ks,
                    LByteVectorSimQuery.Adaptive("bv", targetB, 0.75f, 1.0f, null),
                    ByteVectorSimilarityQuery.adaptive("bv", targetB, 0.75f, decay = 1.0f),
                )
                assertParity(
                    "ByteVectorSimilarityQuery.Explicit(filtered)",
                    ls,
                    ks,
                    LByteVectorSimQuery.Explicit("bv", targetB, 0.5f, 0.75f, lKeepFilter),
                    ByteVectorSimilarityQuery.explicit("bv", targetB, 0.5f, 0.75f, kKeepFilter),
                )
            }
        }
    }
}
