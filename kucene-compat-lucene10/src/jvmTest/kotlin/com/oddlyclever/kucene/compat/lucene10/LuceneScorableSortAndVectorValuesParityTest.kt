package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.DoubleValuesSource as KuceneDoubleValuesSource
import com.oddlyclever.kucene.FunctionQuery as KuceneFunctionQuery
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.LeafCollector as KuceneLeafCollector
import com.oddlyclever.kucene.MatchAllDocsQuery as KuceneMatchAllDocsQuery
import com.oddlyclever.kucene.Scorable as KuceneScorable
import com.oddlyclever.kucene.ScoreCachingWrappingScorer as KuceneScoreCachingWrappingScorer
import com.oddlyclever.kucene.Sort as KuceneSort
import com.oddlyclever.kucene.SortField as KuceneSortField
import com.oddlyclever.kucene.TopFieldCollectorManager as KuceneTopFieldCollectorManager
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.KnnByteVectorField
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.LeafReaderContext as LuceneLeafReaderContext
import org.apache.lucene.index.VectorSimilarityFunction as LuceneSimFunc
import org.apache.lucene.search.DoubleValuesSource as LuceneDoubleValuesSource
import org.apache.lucene.search.FieldDoc as LuceneFieldDoc
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.LeafCollector as LuceneLeafCollector
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.Scorable as LuceneScorable
import org.apache.lucene.search.ScoreCachingWrappingScorer as LuceneScoreCachingWrappingScorer
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.store.FSDirectory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneScorableSortAndVectorValuesParityTest {

    private fun buildVectorAndSortFixture(dir: Path) {
        FSDirectory.open(dir).use { luceneDir ->
            IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                // Segment 1
                writer.addDocument(Document().apply {
                    add(StringField("id", "d0", Field.Store.YES))
                    add(NumericDocValuesField("rank", 30L))
                    add(KnnFloatVectorField("f_cos", floatArrayOf(1f, 0f), LuceneSimFunc.COSINE))
                    add(KnnByteVectorField("b_dot", byteArrayOf(4, 2), LuceneSimFunc.DOT_PRODUCT))
                })
                writer.addDocument(Document().apply {
                    add(StringField("id", "d1", Field.Store.YES))
                    add(NumericDocValuesField("rank", 10L))
                    // missing f_cos & b_dot
                })
                writer.commit()

                // Segment 2
                writer.addDocument(Document().apply {
                    add(StringField("id", "d2", Field.Store.YES))
                    add(NumericDocValuesField("rank", 50L))
                    add(KnnFloatVectorField("f_cos", floatArrayOf(0.6f, 0.8f), LuceneSimFunc.COSINE))
                    add(KnnByteVectorField("b_dot", byteArrayOf(1, 5), LuceneSimFunc.DOT_PRODUCT))
                })
                writer.commit()
            }
        }
    }

    @Test
    fun nonPruningSortAndVectorSimilarityValuesSourceMatchLucene10() {
        val dir = Files.createTempDirectory("kucene_scorable_sort_vec_parity")
        try {
            buildVectorAndSortFixture(dir)
            val floatQuery = floatArrayOf(1f, 0f)
            val byteQuery = byteArrayOf(3, 1)

            val lFloatPerLeaf = ArrayList<List<Pair<Boolean, Double>>>()
            val lBytePerLeaf = ArrayList<List<Pair<Boolean, Double>>>()
            val lSortOrder: List<Int>
            val lSortFieldValues: List<Long>

            FSDirectory.open(dir).use { luceneDir ->
                DirectoryReader.open(luceneDir).use { lReader ->
                    val lSearcher = LuceneIndexSearcher(lReader)
                    val lSort = LuceneSort(LuceneSortField("rank", LuceneSortField.Type.LONG, true))
                    val lTop = lSearcher.search(LuceneMatchAllDocsQuery(), 10, lSort)
                    lSortOrder = lTop.scoreDocs.map { it.doc }
                    lSortFieldValues = lTop.scoreDocs.map { ((it as LuceneFieldDoc).fields[0] as Number).toLong() }

                    for (ctx in lReader.leaves()) {
                        val fDv = LuceneDoubleValuesSource.similarityToQueryVector(ctx, floatQuery, "f_cos")
                        val bDv = LuceneDoubleValuesSource.similarityToQueryVector(ctx, byteQuery, "b_dot")
                        val fLeaf = ArrayList<Pair<Boolean, Double>>()
                        val bLeaf = ArrayList<Pair<Boolean, Double>>()
                        for (d in 0 until ctx.reader().maxDoc()) {
                            val fp = fDv.advanceExact(d)
                            fLeaf.add(fp to (if (fp) fDv.doubleValue() else 0.0))
                            val bp = bDv.advanceExact(d)
                            bLeaf.add(bp to (if (bp) bDv.doubleValue() else 0.0))
                        }
                        lFloatPerLeaf.add(fLeaf)
                        lBytePerLeaf.add(bLeaf)
                    }
                }
            }

            Lucene10IndexReader.open(MMapDirectory(dir)).use { kBase ->
                val kReader = kBase.asStoreReader()
                val kSearcher = KuceneIndexSearcher(kReader)

                val kSort = KuceneSort.of(
                    KuceneSortField.withoutPruning(KuceneSortField.Numeric("rank", reverse = true)),
                )
                val kTop = kSearcher.search(KuceneMatchAllDocsQuery, KuceneTopFieldCollectorManager(kSort, 10))
                assertEquals(lSortOrder, kTop.fieldDocs.map { it.docId })
                assertEquals(
                    lSortFieldValues,
                    kTop.fieldDocs.map { (it.fields[0] as Number).toLong() },
                )

                val kFloatSource = KuceneDoubleValuesSource.similarityToQueryVector(floatQuery, "f_cos")
                val kByteSource = KuceneDoubleValuesSource.similarityToQueryVector(byteQuery, "b_dot")

                for ((leafIdx, ctx) in kReader.leaves().withIndex()) {
                    val fDv = KuceneDoubleValuesSource.similarityToQueryVector(ctx, floatQuery, "f_cos")
                    val bDv = KuceneDoubleValuesSource.similarityToQueryVector(ctx, byteQuery, "b_dot")
                    for (d in 0 until ctx.reader.maxDoc) {
                        val kpF = fDv.advanceExact(d)
                        val (lpF, lvF) = lFloatPerLeaf[leafIdx][d]
                        assertEquals(lpF, kpF)
                        if (kpF) assertTrue(abs(lvF - fDv.doubleValue()) < 1e-5)

                        val kpB = bDv.advanceExact(d)
                        val (lpB, lvB) = lBytePerLeaf[leafIdx][d]
                        assertEquals(lpB, kpB)
                        if (kpB) assertTrue(abs(lvB - bDv.doubleValue()) < 1e-5)
                    }
                }

                // FunctionQuery ordering parity on float similarity
                val kFqHits = kSearcher.search(KuceneFunctionQuery(kFloatSource), 10).scoreDocs
                assertEquals(0, kFqHits[0].docId)
                assertEquals(2, kFqHits[1].docId)
                assertEquals(1, kFqHits[2].docId)
                assertEquals(0.0, kFqHits[2].score.toDouble())

                // Unused check to verify ByteVectorSimilarityValuesSource via FunctionQuery
                val kBqHits = kSearcher.search(KuceneFunctionQuery(kByteSource), 10).scoreDocs
                assertEquals(0, kBqHits[0].docId)
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun scoreCachingWrappingScorerCachesPerDocLikeLucene10() {
        var lCalls = 0
        var lRaw = 2.5f
        val lOut = ArrayList<Float>()
        val lWrapped = LuceneScoreCachingWrappingScorer.wrap(object : LuceneLeafCollector {
            private lateinit var s: LuceneScorable
            override fun setScorer(scorer: LuceneScorable) {
                s = scorer
            }

            override fun collect(doc: Int) {
                lOut.add(s.score())
                lOut.add(s.score())
            }
        })
        lWrapped.setScorer(object : LuceneScorable() {
            override fun score(): Float {
                lCalls++
                return lRaw
            }
        })
        lWrapped.collect(0)
        lRaw = 7.0f
        lWrapped.collect(1)

        var kCalls = 0
        var kRaw = 2.5f
        val kOut = ArrayList<Float>()
        val kWrapped = KuceneScoreCachingWrappingScorer.wrap(object : KuceneLeafCollector {
            private lateinit var s: KuceneScorable
            override fun setScorer(scorer: KuceneScorable) {
                s = scorer
            }

            override fun collect(doc: Int) {
                kOut.add(s.score())
                kOut.add(s.score())
            }
        })
        kWrapped.setScorer(object : KuceneScorable() {
            override fun score(): Float {
                kCalls++
                return kRaw
            }
        })
        kWrapped.collect(0)
        kRaw = 7.0f
        kWrapped.collect(1)

        assertEquals(lCalls, kCalls)
        assertEquals(2, kCalls)
        assertEquals(lOut, kOut)
    }
}
