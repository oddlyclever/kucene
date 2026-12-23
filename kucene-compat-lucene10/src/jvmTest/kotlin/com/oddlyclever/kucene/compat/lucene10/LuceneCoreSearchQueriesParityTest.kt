package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.DocAndScoreQuery
import com.oddlyclever.kucene.DocValuesRangeQuery
import com.oddlyclever.kucene.Explanation
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.IndexSortSortedNumericDocValuesRangeQuery
import com.oddlyclever.kucene.IndriAndQuery
import com.oddlyclever.kucene.IndriDirichletSimilarity
import com.oddlyclever.kucene.LongRangeQuery
import com.oddlyclever.kucene.NoMatchExplainer
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.IntPoint
import org.apache.lucene.document.LongPoint
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause as LBooleanClause
import org.apache.lucene.search.BoostQuery as LBoostQuery
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.IndexSortSortedNumericDocValuesRangeQuery as LIndexSortRangeQuery
import org.apache.lucene.search.IndriAndQuery as LIndriAndQuery
import org.apache.lucene.search.Sort as LSort
import org.apache.lucene.search.SortField as LSortField
import org.apache.lucene.search.SortedNumericSortField as LSortedNumericSortField
import org.apache.lucene.search.SortedNumericSelector as LSortedNumericSelector
import org.apache.lucene.search.TermQuery as LTermQuery
import org.apache.lucene.search.similarities.IndriDirichletSimilarity as LIndri
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LuceneCoreSearchQueriesParityTest {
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
    fun indriAndQueryMatchesLucene10DocSetsAndSingleClauseScores() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setSimilarity(LIndri())).use { w ->
            fun doc(id: String, body: String) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.YES))
            }
            w.addDocument(doc("d1", "alpha beta first leader"))
            w.addDocument(doc("d2", "the alpha head executive branch"))
            w.addDocument(doc("d3", "gamma beta general campaign"))
            w.addDocument(doc("d4", "company college can have alpha"))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ls = LuceneSearcher(lr).apply { similarity = LIndri() }
                val ks = IndexSearcher(kr, similarity = IndriDirichletSimilarity())

                // Multi-clause disjunction: matching doc-ID sets agree with Lucene 10.6.
                val lq1 = LIndriAndQuery(
                    listOf(
                        LBooleanClause(LTermQuery(Term("body", "gamma")), LBooleanClause.Occur.SHOULD),
                        LBooleanClause(LTermQuery(Term("body", "beta")), LBooleanClause.Occur.SHOULD),
                    ),
                )
                val kq1 = IndriAndQuery(
                    BooleanClause(TermQuery("body", "gamma"), Occur.Should),
                    BooleanClause(TermQuery("body", "beta"), Occur.Should),
                )
                val lt1 = ls.search(lq1, 10, LSort.INDEXORDER, true)
                val kt1 = ks.search(kq1, 10)
                assertEquals(lt1.totalHits.value().toInt(), kt1.totalHits)
                val lIds1 = lt1.scoreDocs.map { lr.storedFields().document(it.doc).get("id")!! }.toSet()
                val kIds1 = kt1.scoreDocs.map { ks.storedDocument(it.docId).fields.first { f -> f.name == "id" }.value }.toSet()
                assertEquals(lIds1, kIds1)
                assertTrue(kq1.toString().contains("gamma") && kq1.toString().contains("beta"))

                // Single active clause: IndriAndWeight returns direct TermScorer -> exact score parity with Lucene 10.6.
                val lqSingle = LIndriAndQuery(
                    listOf(
                        LBooleanClause(LTermQuery(Term("body", "alpha")), LBooleanClause.Occur.SHOULD),
                        LBooleanClause(LTermQuery(Term("body", "nonexistent")), LBooleanClause.Occur.SHOULD),
                    ),
                )
                val kqSingle = IndriAndQuery(
                    BooleanClause(TermQuery("body", "alpha"), Occur.Should),
                    BooleanClause(TermQuery("body", "nonexistent"), Occur.Should),
                )
                val ltSingle = ls.search(lqSingle, 10, LSort.INDEXORDER, true)
                val ktSingle = ks.search(kqSingle, 10)
                assertEquals(ltSingle.totalHits.value().toInt(), ktSingle.totalHits)
                val lScoreMap = ltSingle.scoreDocs.associate { lr.storedFields().document(it.doc).get("id")!! to it.score.toDouble() }
                val kScoreMap = ktSingle.scoreDocs.associate { ks.storedDocument(it.docId).fields.first { f -> f.name == "id" }.value to it.score }
                assertEquals(lScoreMap.keys, kScoreMap.keys)
                for (id in lScoreMap.keys) {
                    assertTrue(abs(lScoreMap.getValue(id) - kScoreMap.getValue(id)) < 1e-5, "single active score id=$id L=${lScoreMap[id]} K=${kScoreMap[id]}")
                }
            }
        }
    }

    @Test
    fun docAndScoreQueryMatchesLucene10AcrossMultipleSegments() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            fun add(id: String, body: String) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.NO))
            }
            w.addDocument(add("0", "apple orange"))
            w.addDocument(add("1", "apple apple banana"))
            w.commit()
            w.addDocument(add("2", "banana grape"))
            w.addDocument(add("3", "apple grape grape"))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ls = LuceneSearcher(lr)
                val ks = IndexSearcher(kr)
                val lBase = ls.search(LTermQuery(Term("body", "apple")), 10)
                val kBase = ks.search(TermQuery("body", "apple"), 10)

                val lDocAndScoreCls = Class.forName("org.apache.lucene.search.DocAndScoreQuery")
                val factory = lDocAndScoreCls.getDeclaredMethod(
                    "createDocAndScoreQuery",
                    org.apache.lucene.index.IndexReader::class.java,
                    org.apache.lucene.search.TopDocs::class.java,
                ).apply { isAccessible = true }
                val lq = factory.invoke(null, lr, lBase) as org.apache.lucene.search.Query
                val kq = DocAndScoreQuery.createDocAndScoreQuery(kr, kBase)
                assertEquals(lq.toString("body"), kq.toString())

                val lt = ls.search(lq, 10)
                val kt = ks.search(kq, 10)
                assertEquals(lt.totalHits.value().toInt(), kt.totalHits)
                assertEquals(lt.scoreDocs.map { it.doc }, kt.scoreDocs.map { it.docId })
                for (i in lt.scoreDocs.indices) {
                    assertTrue(abs(lt.scoreDocs[i].score.toDouble() - kt.scoreDocs[i].score) < 1e-5)
                }

                // Boosted DocAndScoreQuery
                val ltBoost = ls.search(LBoostQuery(lq, 2.5f), 10)
                val ktBoost = ks.search(BoostQuery(kq, 2.5f), 10)
                for (i in ltBoost.scoreDocs.indices) {
                    assertTrue(abs(ltBoost.scoreDocs[i].score.toDouble() - ktBoost.scoreDocs[i].score) < 1e-4)
                }

                // Explanations parity (match & default non-match)
                val hitDoc = lt.scoreDocs[0].doc
                val lExplHit = ls.explain(lq, hitDoc)
                val kExplHit = ks.explain(kq, hitDoc)
                assertEquals(lExplHit.isMatch, kExplHit.isMatch)
                assertEquals(lExplHit.description, kExplHit.description)
                val lExplMiss = ls.explain(lq, 2)
                val kExplMiss = ks.explain(kq, 2)
                assertFalse(lExplMiss.isMatch)
                assertFalse(kExplMiss.isMatch)
                assertEquals(lExplMiss.description, kExplMiss.description)

                // Kucene custom NoMatchExplainer hook
                val kqHook = DocAndScoreQuery.createDocAndScoreQuery(
                    kr,
                    kBase,
                    reentryCount = 2,
                    noMatchExplainer = NoMatchExplainer { ctx, doc, topN ->
                        if (ctx.docBase + doc == 2) Explanation.noMatch("miss doc 2 / $topN") else null
                    },
                )
                assertEquals("miss doc 2 / 3", ks.explain(kqHook, 2).description)

                // Wrong reader check
                val otherLucene = ByteBuffersDirectory()
                IndexWriter(otherLucene, IndexWriterConfig()).use { it.addDocument(Document()); it.commit() }
                DirectoryReader.open(otherLucene).use { otherLr ->
                    assertFailsWith<IllegalStateException> { LuceneSearcher(otherLr).search(lq, 10) }
                }
                Lucene10IndexReader.open(copyToByteArrayDir(otherLucene)).asStoreReader().use { otherKr ->
                    assertFailsWith<IllegalStateException> { IndexSearcher(otherKr).search(kq, 10) }
                }
            }
        }
    }

    @Test
    fun indexSortSortedNumericDocValuesRangeQueryMatchesLucene10() {
        // 1) Sorted ascending LONG index across 2 segments, with missing values inside range and deletions.
        val ascLucene = ByteBuffersDirectory()
        val ascSort = LSort(LSortedNumericSortField("ts", LSortField.Type.LONG, false, LSortedNumericSelector.Type.MIN, 5L))
        IndexWriter(ascLucene, IndexWriterConfig().setIndexSort(ascSort)).use { w ->
            fun add(id: String, ts: Long?) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                if (ts != null) {
                    add(SortedNumericDocValuesField("ts", ts))
                    add(LongPoint("ts", ts))
                }
            }
            w.addDocument(add("a", 1L))
            w.addDocument(add("b", 10L))
            w.addDocument(add("c", null))
            w.addDocument(add("d", 5L))
            w.commit()
            w.addDocument(add("e", 3L))
            w.addDocument(add("f", 7L))
            w.addDocument(add("g", 20L))
            w.commit()
            w.deleteDocuments(Term("id", "d"))
            w.commit()
        }

        // 2) Sorted descending INT index with reverse=true and missing values.
        val descLucene = ByteBuffersDirectory()
        val descSort = LSort(LSortField("rank", LSortField.Type.INT, true))
        IndexWriter(descLucene, IndexWriterConfig().setIndexSort(descSort)).use { w ->
            fun add(id: String, rank: Int?) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                if (rank != null) {
                    add(NumericDocValuesField("rank", rank.toLong()))
                    add(IntPoint("rank", rank))
                }
            }
            w.addDocument(add("0", 100))
            w.addDocument(add("1", 50))
            w.addDocument(add("2", 10))
            w.addDocument(add("3", null))
            w.addDocument(add("4", 25))
            w.commit()
        }

        // 3) Unsorted / multi-valued index verifying fallback delegation parity.
        val multiLucene = ByteBuffersDirectory()
        val multiSort = LSort(LSortedNumericSortField("ts", LSortField.Type.LONG, false))
        IndexWriter(multiLucene, IndexWriterConfig().setIndexSort(multiSort)).use { w ->
            w.addDocument(Document().apply {
                add(StringField("id", "m0", Field.Store.YES))
                add(SortedNumericDocValuesField("ts", 2L))
                add(SortedNumericDocValuesField("ts", 9L))
                add(LongPoint("ts", 2L))
                add(LongPoint("ts", 9L))
            })
            w.addDocument(Document().apply {
                add(StringField("id", "m1", Field.Store.YES))
                add(SortedNumericDocValuesField("ts", 20L))
                add(LongPoint("ts", 20L))
            })
            w.commit()
        }

        fun assertRangeParity(
            luceneDir: ByteBuffersDirectory,
            field: String,
            expectFastPath: Boolean,
            ranges: List<Pair<Long, Long>>,
            useLongPoint: Boolean = true,
        ) {
            val kDir = copyToByteArrayDir(luceneDir)
            DirectoryReader.open(luceneDir).use { lr ->
                Lucene10IndexReader.open(kDir).asStoreReader().use { kr ->
                    val ls = LuceneSearcher(lr)
                    val ks = IndexSearcher(kr)
                    for ((lo, hi) in ranges) {
                        val lFallback = if (useLongPoint) LongPoint.newRangeQuery(field, lo, hi) else IntPoint.newRangeQuery(field, lo.toInt(), hi.toInt())
                        val kFallback = if (useLongPoint) LongRangeQuery(field, lo, hi) else DocValuesRangeQuery(field, lo, hi)
                        val lq = LIndexSortRangeQuery(field, lo, hi, lFallback)
                        val kq = IndexSortSortedNumericDocValuesRangeQuery(field, lo, hi, kFallback)
                        for (ctx in kr.leaves()) {
                            assertEquals(expectFastPath, kq.canUseIndexSort(ctx.reader), "fastPath mismatch for field=$field leaf=${ctx.ord}")
                        }
                        val lt = ls.search(lq, 20)
                        val kt = ks.search(kq, 20)
                        assertEquals(lt.totalHits.value().toInt(), kt.totalHits, "range [$lo, $hi] totalHits")
                        val lIds = lt.scoreDocs.map { lr.storedFields().document(it.doc).get("id")!! }.toSet()
                        val kIds = kt.scoreDocs.map { ks.storedDocument(it.docId).fields.first { f -> f.name == "id" }.value }.toSet()
                        assertEquals(lIds, kIds, "range [$lo, $hi] ids")
                    }
                }
            }
        }

        assertRangeParity(
            ascLucene,
            "ts",
            expectFastPath = true,
            ranges = listOf(2L to 8L, 1L to 10L, 6L to 5L, Long.MIN_VALUE to Long.MAX_VALUE),
        )
        assertRangeParity(
            descLucene,
            "rank",
            expectFastPath = true,
            ranges = listOf(-10L to 30L, 25L to 100L, 50L to 10L),
            useLongPoint = false,
        )
        assertRangeParity(
            multiLucene,
            "ts",
            expectFastPath = false,
            ranges = listOf(5L to 12L, 1L to 25L),
        )
    }
}
