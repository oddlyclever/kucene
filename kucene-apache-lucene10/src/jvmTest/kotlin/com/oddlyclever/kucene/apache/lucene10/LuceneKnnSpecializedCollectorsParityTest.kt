package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.DiversifyingNearestChildrenKnnCollectorManager as KuceneDiversifyingManager
import com.oddlyclever.kucene.HnswQueueSaturationCollector as KuceneHnswQueueSaturationCollector
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.KnnSearchStrategy as KuceneKnnSearchStrategy
import com.oddlyclever.kucene.QueryBitSetProducer as KuceneQueryBitSetProducer
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.TopKnnCollector as KuceneTopKnnCollector
import com.oddlyclever.kucene.TotalHitsRelation as KuceneTotalHitsRelation
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.HnswQueueSaturationCollector as LuceneHnswQueueSaturationCollector
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.TopKnnCollector as LuceneTopKnnCollector
import org.apache.lucene.search.TotalHits as LuceneTotalHits
import org.apache.lucene.search.join.DiversifyingNearestChildrenKnnCollectorManager as LuceneDiversifyingManager
import org.apache.lucene.search.join.QueryBitSetProducer as LuceneQueryBitSetProducer
import org.apache.lucene.search.knn.KnnSearchStrategy as LuceneKnnSearchStrategy
import org.apache.lucene.store.FSDirectory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LuceneKnnSpecializedCollectorsParityTest {

    private fun buildParentChildFixture(dir: Path) {
        FSDirectory.open(dir).use { luceneDir ->
            IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                // Block 1 in seg 1: children (0, 1), parent (2)
                writer.addDocuments(
                    listOf(
                        Document().apply { add(StringField("type", "child", Field.Store.YES)) },
                        Document().apply { add(StringField("type", "child", Field.Store.YES)) },
                        Document().apply { add(StringField("type", "parent", Field.Store.YES)) },
                    ),
                )
                // Block 2 in seg 1: children (3, 4), parent (5)
                writer.addDocuments(
                    listOf(
                        Document().apply { add(StringField("type", "child", Field.Store.YES)) },
                        Document().apply { add(StringField("type", "child", Field.Store.YES)) },
                        Document().apply { add(StringField("type", "parent", Field.Store.YES)) },
                    ),
                )
                writer.commit()

                // Segment 2 without any parent docs
                writer.addDocument(Document().apply { add(StringField("type", "orphan", Field.Store.YES)) })
                writer.commit()
            }
        }
    }

    @Test
    fun hnswQueueSaturationAndDiversifyingNearestChildrenMatchLucene10() {
        val lBase = LuceneTopKnnCollector(2, 20, LuceneKnnSearchStrategy.Hnsw.DEFAULT)
        val kBase = KuceneTopKnnCollector(2, 20, KuceneKnnSearchStrategy.Hnsw.DEFAULT)
        val lSat = LuceneHnswQueueSaturationCollector(lBase, 0.8, 1)
        val kSat = KuceneHnswQueueSaturationCollector(kBase, 0.8, 1)

        val lStrategy = lSat.getSearchStrategy()
        val kStrategy = kSat.getSearchStrategy()

        val steps = listOf(0 to 0.5f, 1 to 0.7f, 2 to 0.4f, 3 to 0.3f)
        for ((doc, sim) in steps) {
            lSat.incVisitedCount(1)
            kSat.incVisitedCount(1)
            assertEquals(lSat.collect(doc, sim), kSat.collect(doc, sim))
            lStrategy.nextVectorsBlock()
            kStrategy?.nextVectorsBlock()
            assertEquals(lSat.earlyTerminated(), kSat.earlyTerminated())
        }
        val lSatDocs = lSat.topDocs()
        val kSatDocs = kSat.topDocs()
        assertEquals(
            lSatDocs.scoreDocs.map { it.doc to it.score },
            kSatDocs.scoreDocs.map { it.docId to it.score.toFloat() },
        )
        assertEquals(
            lSatDocs.totalHits.relation == LuceneTotalHits.Relation.EQUAL_TO,
            kSatDocs.totalHitsRelation == KuceneTotalHitsRelation.EqualTo,
        )

        val dir = Files.createTempDirectory("kucene_div_children_parity")
        try {
            buildParentChildFixture(dir)
            FSDirectory.open(dir).use { lDir ->
                DirectoryReader.open(lDir).use { lReader ->
                    Lucene10IndexReader.open(MMapDirectory(dir)).use { kBaseReader ->
                        val kReader = kBaseReader.asStoreReader()
                        val lSearcher = LuceneIndexSearcher(lReader)
                        val kSearcher = KuceneIndexSearcher(kReader)

                        val lMgr = LuceneDiversifyingManager(
                            2,
                            LuceneQueryBitSetProducer(LuceneTermQuery(Term("type", "parent"))),
                            lSearcher,
                        )
                        val kMgr = KuceneDiversifyingManager(
                            2,
                            KuceneQueryBitSetProducer(KuceneTermQuery("type", "parent")),
                            kSearcher,
                        )
                        assertEquals(lMgr.isOptimistic, kMgr.isOptimistic())

                        // Segment 1 (has parents at doc 2 and doc 5)
                        val lCol1 = assertNotNull(
                            lMgr.newCollector(10, LuceneKnnSearchStrategy.Hnsw.DEFAULT, lReader.leaves()[0]),
                        )
                        val kCol1 = assertNotNull(
                            kMgr.newCollector(10, KuceneKnnSearchStrategy.Hnsw.DEFAULT, kReader.leaves()[0]),
                        )
                        for ((doc, sim) in listOf(0 to 0.50f, 1 to 0.85f, 0 to 0.70f, 3 to 0.80f, 4 to 0.90f)) {
                            lCol1.incVisitedCount(1)
                            kCol1.incVisitedCount(1)
                            assertEquals(lCol1.collect(doc, sim), kCol1.collect(doc, sim))
                        }
                        assertEquals(lCol1.minCompetitiveSimilarity(), kCol1.minCompetitiveSimilarity())
                        val lDivDocs = lCol1.topDocs()
                        val kDivDocs = kCol1.topDocs()
                        assertEquals(
                            lDivDocs.scoreDocs.map { it.doc to it.score },
                            kDivDocs.scoreDocs.map { it.docId to it.score.toFloat() },
                        )

                        // Optimistic collector check
                        val lOpt = assertNotNull(
                            lMgr.newOptimisticCollector(10, LuceneKnnSearchStrategy.Hnsw.DEFAULT, lReader.leaves()[0], 1),
                        )
                        val kOpt = assertNotNull(
                            kMgr.newOptimisticCollector(10, KuceneKnnSearchStrategy.Hnsw.DEFAULT, kReader.leaves()[0], 1),
                        )
                        assertEquals(lOpt.k(), kOpt.k())

                        // Segment 2 (no parent bits -> null)
                        assertNull(lMgr.newCollector(10, LuceneKnnSearchStrategy.Hnsw.DEFAULT, lReader.leaves()[1]))
                        assertNull(kMgr.newCollector(10, KuceneKnnSearchStrategy.Hnsw.DEFAULT, kReader.leaves()[1]))
                    }
                }
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
