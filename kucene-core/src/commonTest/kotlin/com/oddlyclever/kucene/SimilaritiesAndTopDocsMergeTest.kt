package com.oddlyclever.kucene

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SimilaritiesAndTopDocsMergeTest {

    private fun sampleIndex(): InMemoryIndex = InMemoryIndex().apply {
        addDocument(Document(listOf(StringField("id", "0", stored = true), TextField("title", "alpha beta"), TextField("body", "lucene search alpha beta"))))
        addDocument(Document(listOf(StringField("id", "1", stored = true), TextField("title", "alpha"), TextField("body", "lucene alpha alpha search engine"))))
        addDocument(Document(listOf(StringField("id", "2", stored = true), TextField("title", "gamma"), TextField("body", "unrelated words"))))
    }

    @Test
    fun dfiIndriRawTfMultiAndPerFieldSimilaritiesWork() {
        val reader = sampleIndex().asReader()
        val qBody = TermQuery("body", "alpha")

        for (indep in listOf(Independence.Standardized, Independence.Saturated, Independence.ChiSquared)) {
            val hits = IndexSearcher(reader, similarity = DFISimilarity(indep)).search(qBody, 10)
            assertEquals(2, hits.totalHits)
            assertTrue(hits.scoreDocs.first().score > 0.0)
        }

        val indriDefault = IndexSearcher(reader, similarity = IndriDirichletSimilarity(500f, IndriDirichletSimilarity.CollectionModel.Indri)).search(qBody, 10)
        assertEquals(2, indriDefault.totalHits)
        assertTrue(indriDefault.scoreDocs[0].docId == 1) // higher tf -> less negative log prob
        assertTrue(indriDefault.scoreDocs[0].score < 0.0)

        val indriLaplace = IndexSearcher(reader, similarity = IndriDirichletSimilarity(500f, IndriDirichletSimilarity.CollectionModel.Default)).search(qBody, 10)
        assertEquals(2, indriLaplace.totalHits)

        val rawHits = IndexSearcher(reader, similarity = BoostQuery(qBody, 2.0f).let { RawTFSimilarity() }).search(BoostQuery(qBody, 2.0f), 10)
        val rawByDoc = rawHits.scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(2.0, rawByDoc[0])
        assertEquals(4.0, rawByDoc[1])

        val bmHits = IndexSearcher(reader, similarity = BM25Similarity()).search(qBody, 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        val clHits = IndexSearcher(reader, similarity = ClassicSimilarity()).search(qBody, 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        val multiHits = IndexSearcher(reader, similarity = MultiSimilarity(BM25Similarity(), ClassicSimilarity())).search(qBody, 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        for (doc in bmHits.keys) {
            assertTrue(abs((bmHits.getValue(doc) + clHits.getValue(doc)).toFloat().toDouble() - multiHits.getValue(doc)) < 1e-6)
        }

        // PerFieldSimilarityWrapper + FunctionValues unwrapping for IDF/TF/Norm
        val perField = object : PerFieldSimilarityWrapper() {
            private val titleSim = ClassicSimilarity()
            private val bodySim = RawTFSimilarity()
            override fun get(name: String): Similarity = if (name == "title") titleSim else bodySim
        }
        val pfSearcher = IndexSearcher(reader, similarity = perField)
        val pfTitle = pfSearcher.search(TermQuery("title", "alpha"), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        val classicTitle = IndexSearcher(reader, similarity = ClassicSimilarity()).search(TermQuery("title", "alpha"), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals(classicTitle, pfTitle)
        assertEquals(2.0, pfSearcher.search(qBody, 10).scoreDocs.first { it.docId == 1 }.score.toDouble())
        assertTrue(pfSearcher.search(FunctionQuery(DoubleValuesSource.idf("title", "alpha")), 10).scoreDocs.first().score > 0.0)
        assertTrue(pfSearcher.search(FunctionQuery(DoubleValuesSource.tf("title", "alpha")), 10).scoreDocs.first().score > 0.0)
        assertTrue(pfSearcher.search(FunctionQuery(DoubleValuesSource.norm("title")), 10).scoreDocs.first().score > 0.0)
    }

    @Test
    fun topDocsMergeOrdersAndPaginatesWithShardIndex() {
        val shard0 = TopDocs(
            totalHits = 3,
            scoreDocs = listOf(ScoreDoc(10, 5.0f), ScoreDoc(20, 3.0f), ScoreDoc(30, 1.0f)),
        )
        val shard1 = TopDocs(
            totalHits = 2,
            scoreDocs = listOf(ScoreDoc(2, 5.0f), ScoreDoc(5, 4.0f)),
            totalHitsRelation = TotalHitsRelation.GreaterThanOrEqualTo,
        )
        val merged = TopDocs.merge(start = 1, topN = 3, shardHits = listOf(shard0, shard1), setShardIndex = true)
        assertEquals(5, merged.totalHits)
        assertEquals(TotalHitsRelation.GreaterThanOrEqualTo, merged.totalHitsRelation)
        assertEquals(
            listOf(
                ScoreDoc(2, 5.0f, shardIndex = 1),
                ScoreDoc(5, 4.0f, shardIndex = 1),
                ScoreDoc(20, 3.0f, shardIndex = 0),
            ),
            merged.scoreDocs,
        )

        val defaultMerged = TopDocs.merge(start = 0, topN = 1, shardHits = listOf(shard0, shard1))
        assertEquals(-1, defaultMerged.scoreDocs.single().shardIndex)
        assertEquals(0, TopDocs.merge(0, listOf(shard0, shard1)).scoreDocs.size)
    }
}
