package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.AfterEffect
import com.oddlyclever.kucene.AxiomaticSimilarity
import com.oddlyclever.kucene.BM25Similarity
import com.oddlyclever.kucene.BasicModel
import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BooleanSimilarity
import com.oddlyclever.kucene.ClassicSimilarity
import com.oddlyclever.kucene.CombinedFieldQuery
import com.oddlyclever.kucene.DFRSimilarity
import com.oddlyclever.kucene.Distribution
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.IBSimilarity
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LMDirichletSimilarity
import com.oddlyclever.kucene.LMJelinekMercerSimilarity
import com.oddlyclever.kucene.Lambda
import com.oddlyclever.kucene.Normalization
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.Similarity
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.queries.spans.SpanNearQuery as LSpanNear
import org.apache.lucene.queries.spans.SpanQuery as LSpanQuery
import org.apache.lucene.queries.spans.SpanTermQuery as LSpanTerm
import org.apache.lucene.sandbox.search.CombinedFieldQuery as LCombined
import org.apache.lucene.search.BooleanClause as LClause
import org.apache.lucene.search.BooleanQuery as LBoolean
import org.apache.lucene.search.FuzzyQuery as LFuzzy
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.PhraseQuery as LPhrase
import org.apache.lucene.search.Query as LQuery
import org.apache.lucene.search.TermQuery as LTerm
import org.apache.lucene.search.similarities.AfterEffectB
import org.apache.lucene.search.similarities.AfterEffectL
import org.apache.lucene.search.similarities.AxiomaticF1EXP
import org.apache.lucene.search.similarities.AxiomaticF1LOG
import org.apache.lucene.search.similarities.AxiomaticF2EXP
import org.apache.lucene.search.similarities.AxiomaticF2LOG
import org.apache.lucene.search.similarities.AxiomaticF3EXP
import org.apache.lucene.search.similarities.AxiomaticF3LOG
import org.apache.lucene.search.similarities.BasicModelG
import org.apache.lucene.search.similarities.BasicModelIF
import org.apache.lucene.search.similarities.BasicModelIn
import org.apache.lucene.search.similarities.BasicModelIne
import org.apache.lucene.search.similarities.DistributionLL
import org.apache.lucene.search.similarities.DistributionSPL
import org.apache.lucene.search.similarities.LambdaDF
import org.apache.lucene.search.similarities.LambdaTTF
import org.apache.lucene.search.similarities.NormalizationH1
import org.apache.lucene.search.similarities.NormalizationH2
import org.apache.lucene.search.similarities.NormalizationH3
import org.apache.lucene.search.similarities.NormalizationZ
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.apache.lucene.search.similarities.BM25Similarity as LBM25
import org.apache.lucene.search.similarities.BooleanSimilarity as LBoolSim
import org.apache.lucene.search.similarities.ClassicSimilarity as LClassic
import org.apache.lucene.search.similarities.DFRSimilarity as LDFR
import org.apache.lucene.search.similarities.IBSimilarity as LIB
import org.apache.lucene.search.similarities.LMDirichletSimilarity as LLMD
import org.apache.lucene.search.similarities.LMJelinekMercerSimilarity as LLMJM
import org.apache.lucene.search.similarities.Similarity as LSimilarity

class LuceneSimilarityParityTest {
    private val words = listOf("red", "green", "blue", "fast", "slow", "big", "small", "car", "boat", "cart")

    private fun similarities(): List<Pair<Similarity, LSimilarity>> = listOf(
        BM25Similarity(1.5f, 0.6f) to LBM25(1.5f, 0.6f),
        ClassicSimilarity() to LClassic(),
        BooleanSimilarity() to LBoolSim(),
        LMDirichletSimilarity() to LLMD(),
        LMDirichletSimilarity(50f) to LLMD(50f),
        LMJelinekMercerSimilarity(0.3f) to LLMJM(0.3f),
        DFRSimilarity(BasicModel.G, AfterEffect.B, Normalization.H1()) to LDFR(BasicModelG(), AfterEffectB(), NormalizationH1()),
        DFRSimilarity(BasicModel.IF, AfterEffect.L, Normalization.H2(2f)) to LDFR(BasicModelIF(), AfterEffectL(), NormalizationH2(2f)),
        DFRSimilarity(BasicModel.In, AfterEffect.B, Normalization.H3()) to LDFR(BasicModelIn(), AfterEffectB(), NormalizationH3()),
        DFRSimilarity(BasicModel.Ine, AfterEffect.L, Normalization.Z()) to LDFR(BasicModelIne(), AfterEffectL(), NormalizationZ()),
        IBSimilarity(Distribution.LL, Lambda.DF, Normalization.H2()) to LIB(DistributionLL(), LambdaDF(), NormalizationH2()),
        IBSimilarity(Distribution.SPL, Lambda.TTF, Normalization.H1(1.5f)) to LIB(DistributionSPL(), LambdaTTF(), NormalizationH1(1.5f)),
        IBSimilarity(Distribution.SPL, Lambda.DF, Normalization.H3(400f)) to LIB(DistributionSPL(), LambdaDF(), NormalizationH3(400f)),
        AxiomaticSimilarity.F1EXP() to AxiomaticF1EXP(),
        AxiomaticSimilarity.F1LOG(0.5f) to AxiomaticF1LOG(0.5f),
        AxiomaticSimilarity.F2EXP(0.3f, 0.4f) to AxiomaticF2EXP(0.3f, 0.4f),
        AxiomaticSimilarity.F2LOG() to AxiomaticF2LOG(),
        AxiomaticSimilarity.F3EXP(0.25f, 3) to AxiomaticF3EXP(0.25f, 3),
        AxiomaticSimilarity.F3LOG(0.25f, 2) to AxiomaticF3LOG(0.25f, 2),
    )

    private fun queries(): List<Pair<com.oddlyclever.kucene.Query, LQuery>> {
        fun lt(t: String) = LTerm(Term("body", t))
        val combined = LCombined.Builder().addField("body").addField("title", 2f).addTerm(BytesRef("car")).addTerm(BytesRef("red")).build()
        return listOf(
            TermQuery("body", "red") to lt("red"),
            PhraseQuery("body", listOf("red", "car")) to LPhrase("body", "red", "car"),
            PhraseQuery("body", listOf("big", "boat"), slop = 2) to LPhrase(2, "body", "big", "boat"),
            BooleanQuery(listOf(BooleanClause(TermQuery("body", "fast"), Occur.Should), BooleanClause(TermQuery("body", "small"), Occur.Should))) to
                LBoolean.Builder().add(lt("fast"), LClause.Occur.SHOULD).add(lt("small"), LClause.Occur.SHOULD).build(),
            FuzzyQuery("body", "cat") to LFuzzy(Term("body", "cat")),
            SpanNearQuery(listOf(SpanTermQuery("body", "green"), SpanTermQuery("body", "boat")), 3, true) to
                LSpanNear(arrayOf<LSpanQuery>(LSpanTerm(Term("body", "green")), LSpanTerm(Term("body", "boat"))), 3, true),
            CombinedFieldQuery(setOf("car", "red"), mapOf("body" to 1f, "title" to 2f)) to combined,
        )
    }

    @Test
    fun scoresMatchLuceneForEverySimilarity() {
        val random = Random(62)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(100)).use { w ->
            for (i in 0 until 300) w.addDocument(Document().apply {
                add(TextField("body", List(2 + random.nextInt(25)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
                add(TextField("title", List(1 + random.nextInt(4)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                for ((ours, theirs) in similarities()) {
                    val ls = LuceneSearcher(lr).apply { similarity = theirs }
                    val ks = IndexSearcher(reader, similarity = ours)
                    for ((oq, lq) in queries()) {
                        val expected = ls.search(lq, 1000).scoreDocs.associate { it.doc to it.score }
                        val got = ks.search(oq, 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                        assertTrue(expected.isNotEmpty(), "$lq matched nothing")
                        assertEquals(expected, got, "$theirs on $lq")
                        val doc = expected.keys.first()
                        assertEquals(expected.getValue(doc), ks.explain(oq, doc).value.toFloat(), "$theirs explain on $lq")
                    }
                }
            }
        }
    }
}
