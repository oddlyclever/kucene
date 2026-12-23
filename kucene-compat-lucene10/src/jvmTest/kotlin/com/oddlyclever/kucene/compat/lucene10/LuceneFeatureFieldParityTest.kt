package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.FeatureFunction
import com.oddlyclever.kucene.FeatureQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.FeatureField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.BoostQuery as LBoost
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.Query as LQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneFeatureFieldParityTest {
    @Test
    fun featureQueriesMatchLucene() {
        val random = Random(68)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(70)).use { w ->
            for (i in 0 until 250) w.addDocument(Document().apply {
                if (i % 3 != 0) add(FeatureField("features", "pagerank", random.nextFloat() * 100 + 0.01f))
                if (i % 4 != 0) add(FeatureField("features", "popularity", random.nextFloat() * 5000 + 1f))
            })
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
                val cases = listOf<Pair<com.oddlyclever.kucene.Query, LQuery>>(
                    FeatureQuery("features", "pagerank", FeatureFunction.Linear) to FeatureField.newLinearQuery("features", "pagerank", 1f),
                    FeatureQuery("features", "pagerank", FeatureFunction.Linear, 0.3f) to FeatureField.newLinearQuery("features", "pagerank", 0.3f),
                    FeatureQuery("features", "popularity", FeatureFunction.Log(4f), 2f) to FeatureField.newLogQuery("features", "popularity", 2f, 4f),
                    FeatureQuery("features", "pagerank", FeatureFunction.Saturation(10f), 1.5f) to FeatureField.newSaturationQuery("features", "pagerank", 1.5f, 10f),
                    FeatureQuery("features", "popularity", FeatureFunction.Saturation()) to FeatureField.newSaturationQuery("features", "popularity"),
                    FeatureQuery("features", "pagerank", FeatureFunction.Sigmoid(20f, 0.6f), 3f) to FeatureField.newSigmoidQuery("features", "pagerank", 3f, 20f, 0.6f),
                    BoostQuery(FeatureQuery("features", "popularity", FeatureFunction.Log(1f)), 2.5f) to LBoost(FeatureField.newLogQuery("features", "popularity", 1f, 1f), 2.5f),
                )
                for ((ours, theirs) in cases) {
                    val expected = ls.search(theirs, 1000).scoreDocs.associate { it.doc to it.score }
                    val got = ks.search(ours, 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                    assertTrue(expected.isNotEmpty())
                    assertEquals(expected, got, "$theirs")
                }
            }
        }
    }
}
