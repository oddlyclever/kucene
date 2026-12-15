package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BM25Similarity
import com.oddlyclever.kucene.ClassicSimilarity
import com.oddlyclever.kucene.DFISimilarity
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.FunctionQuery
import com.oddlyclever.kucene.Independence
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.IndriDirichletSimilarity
import com.oddlyclever.kucene.MultiSimilarity
import com.oddlyclever.kucene.PerFieldSimilarityWrapper
import com.oddlyclever.kucene.RawTFSimilarity
import com.oddlyclever.kucene.ScoreDoc
import com.oddlyclever.kucene.Similarity
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TopDocs
import com.oddlyclever.kucene.TotalHitsRelation
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.queries.function.FunctionQuery as LFunctionQuery
import org.apache.lucene.queries.function.valuesource.IDFValueSource
import org.apache.lucene.queries.function.valuesource.NormValueSource
import org.apache.lucene.queries.function.valuesource.TFValueSource
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.ScoreDoc as LScoreDoc
import org.apache.lucene.search.Sort as LSort
import org.apache.lucene.search.TermQuery as LTermQuery
import org.apache.lucene.search.TopDocs as LTopDocs
import org.apache.lucene.search.TotalHits
import org.apache.lucene.search.similarities.BM25Similarity as LBM25
import org.apache.lucene.search.similarities.ClassicSimilarity as LClassic
import org.apache.lucene.search.similarities.DFISimilarity as LDFI
import org.apache.lucene.search.similarities.IndependenceChiSquared
import org.apache.lucene.search.similarities.IndependenceSaturated
import org.apache.lucene.search.similarities.IndependenceStandardized
import org.apache.lucene.search.similarities.IndriDirichletSimilarity as LIndri
import org.apache.lucene.search.similarities.LMSimilarity
import org.apache.lucene.search.similarities.MultiSimilarity as LMulti
import org.apache.lucene.search.similarities.PerFieldSimilarityWrapper as LPerField
import org.apache.lucene.search.similarities.RawTFSimilarity as LRawTF
import org.apache.lucene.search.similarities.Similarity as LSimilarity
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneMoreSimilaritiesAndMergeParityTest {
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
    fun dfiIndriRawTfMultiPerFieldAndTopDocsMergeMatchLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            fun add(id: String, title: String, body: String) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("title", title, Field.Store.NO))
                add(TextField("body", body, Field.Store.NO))
            }
            w.addDocument(add("0", "red blue", "red green blue yellow red"))
            w.addDocument(add("1", "red", "red red blue"))
            w.addDocument(add("2", "green", "blue yellow green green"))
            w.addDocument(add("3", "yellow red", "red orange blue purple yellow"))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                fun assertSearchMatches(
                    label: String,
                    lSim: LSimilarity,
                    kSim: Similarity,
                    lQuery: org.apache.lucene.search.Query,
                    kQuery: com.oddlyclever.kucene.Query,
                    useIndexOrderForNegativeScores: Boolean = false,
                ) {
                    val ls = LuceneSearcher(lr).apply { similarity = lSim }
                    val ks = IndexSearcher(kr, similarity = kSim)
                    val lt = if (useIndexOrderForNegativeScores) {
                        ls.search(lQuery, 10, LSort.INDEXORDER, true)
                    } else {
                        ls.search(lQuery, 10)
                    }
                    val kt = ks.search(kQuery, 10)
                    assertEquals(lt.totalHits.value().toInt(), kt.totalHits, "$label totalHits")
                    val lMap = lt.scoreDocs.associate { lr.storedFields().document(it.doc).get("id")!! to it.score.toDouble() }
                    val kMap = kt.scoreDocs.associate { ks.storedDocument(it.docId).fields.first { f -> f.name == "id" }.value to it.score.toDouble() }
                    assertEquals(lMap.keys, kMap.keys, "$label doc ids")
                    for (id in lMap.keys) {
                        val lv = lMap.getValue(id)
                        val kv = kMap.getValue(id)
                        assertTrue(lv == kv || abs(lv - kv) < 1e-5, "$label score for id=$id: L=$lv K=$kv")
                    }
                }

                val lqBody = LTermQuery(Term("body", "red"))
                val kqBody = TermQuery("body", "red")
                val lqTitle = LTermQuery(Term("title", "red"))
                val kqTitle = TermQuery("title", "red")

                assertSearchMatches("DFI(Std)", LDFI(IndependenceStandardized()), DFISimilarity(Independence.Standardized), lqBody, kqBody)
                assertSearchMatches("DFI(Sat)", LDFI(IndependenceSaturated()), DFISimilarity(Independence.Saturated), lqBody, kqBody)
                assertSearchMatches("DFI(Chi)", LDFI(IndependenceChiSquared()), DFISimilarity(Independence.ChiSquared), lqBody, kqBody)
                assertSearchMatches("Indri(default)", LIndri(), IndriDirichletSimilarity(), lqBody, kqBody, useIndexOrderForNegativeScores = true)
                assertSearchMatches("Indri(DefaultCM)", LIndri(LMSimilarity.DefaultCollectionModel(), 500f), IndriDirichletSimilarity(500f, IndriDirichletSimilarity.CollectionModel.Default), lqBody, kqBody, useIndexOrderForNegativeScores = true)
                assertSearchMatches("RawTF", LRawTF(), RawTFSimilarity(), lqBody, kqBody)
                assertSearchMatches(
                    "MultiSim",
                    LMulti(arrayOf(LBM25(), LClassic())),
                    MultiSimilarity(BM25Similarity(), ClassicSimilarity()),
                    lqBody,
                    kqBody,
                )

                val lPerField = object : LPerField() {
                    private val t = LClassic()
                    private val b = LRawTF()
                    override fun get(name: String): LSimilarity = if (name == "title") t else b
                }
                val kPerField = object : PerFieldSimilarityWrapper() {
                    private val t = ClassicSimilarity()
                    private val b = RawTFSimilarity()
                    override fun get(name: String): Similarity = if (name == "title") t else b
                }
                assertSearchMatches("PerField(title)", lPerField, kPerField, lqTitle, kqTitle)
                assertSearchMatches("PerField(body)", lPerField, kPerField, lqBody, kqBody)
                assertSearchMatches(
                    "PerField+IDF",
                    lPerField,
                    kPerField,
                    LFunctionQuery(IDFValueSource("title", "red", "title", BytesRef("red"))),
                    FunctionQuery(DoubleValuesSource.idf("title", "red")),
                )
                assertSearchMatches(
                    "PerField+TF",
                    lPerField,
                    kPerField,
                    LFunctionQuery(TFValueSource("title", "red", "title", BytesRef("red"))),
                    FunctionQuery(DoubleValuesSource.tf("title", "red")),
                )
                assertSearchMatches(
                    "PerField+Norm",
                    lPerField,
                    kPerField,
                    LFunctionQuery(NormValueSource("title")),
                    FunctionQuery(DoubleValuesSource.norm("title")),
                )
            }
        }

        // TopDocs.merge differential parity
        val lTd0 = LTopDocs(
            TotalHits(4L, TotalHits.Relation.EQUAL_TO),
            arrayOf(LScoreDoc(0, 4.5f), LScoreDoc(3, 2.0f)),
        )
        val lTd1 = LTopDocs(
            TotalHits(5L, TotalHits.Relation.GREATER_THAN_OR_EQUAL_TO),
            arrayOf(LScoreDoc(1, 4.5f), LScoreDoc(2, 3.0f)),
        )
        val lMerged = LTopDocs.merge(1, 2, arrayOf(lTd0, lTd1))

        val kTd0 = TopDocs(4, listOf(ScoreDoc(0, 4.5f), ScoreDoc(3, 2.0f)), TotalHitsRelation.EqualTo)
        val kTd1 = TopDocs(5, listOf(ScoreDoc(1, 4.5f), ScoreDoc(2, 3.0f)), TotalHitsRelation.GreaterThanOrEqualTo)
        val kMerged = TopDocs.merge(1, 2, listOf(kTd0, kTd1))

        assertEquals(lMerged.totalHits.value().toInt(), kMerged.totalHits)
        assertEquals(TotalHitsRelation.GreaterThanOrEqualTo, kMerged.totalHitsRelation)
        assertEquals(lMerged.scoreDocs.size, kMerged.scoreDocs.size)
        for (i in lMerged.scoreDocs.indices) {
            assertEquals(lMerged.scoreDocs[i].doc, kMerged.scoreDocs[i].docId)
            assertEquals(lMerged.scoreDocs[i].shardIndex, kMerged.scoreDocs[i].shardIndex)
            assertEquals(lMerged.scoreDocs[i].score.toDouble(), kMerged.scoreDocs[i].score.toDouble())
        }
    }
}
