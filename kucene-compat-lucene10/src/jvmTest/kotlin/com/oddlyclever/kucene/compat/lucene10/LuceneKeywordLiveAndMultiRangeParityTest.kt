package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.FacetsCollectorManager
import com.oddlyclever.kucene.FloatPoint
import com.oddlyclever.kucene.FloatPointMultiRangeBuilder
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.IntPoint
import com.oddlyclever.kucene.IntPointMultiRangeBuilder
import com.oddlyclever.kucene.KeywordField
import com.oddlyclever.kucene.LargeNumHitsTopDocsCollectorManager
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortedSetSelector
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.FloatPoint as LFloatPoint
import org.apache.lucene.document.IntPoint as LIntPoint
import org.apache.lucene.document.KeywordField as LKeywordField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.facet.FacetsCollectorManager as LFacetsCollectorManager
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LTerm
import org.apache.lucene.sandbox.document.FloatPointMultiRangeBuilder as LFloatPointMultiRangeBuilder
import org.apache.lucene.sandbox.document.IntPointMultiRangeBuilder as LIntPointMultiRangeBuilder
import org.apache.lucene.sandbox.search.LargeNumHitsTopDocsCollectorManager as LLargeNumHitsTopDocsCollectorManager
import org.apache.lucene.search.DocIdSetIterator
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LMatchAllDocsQuery
import org.apache.lucene.search.Sort as LSort
import org.apache.lucene.search.SortedSetSelector as LSortedSetSelector
import org.apache.lucene.search.TermQuery as LTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneKeywordLiveAndMultiRangeParityTest {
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
    fun keywordFieldPointsAndMultiRangeBuildersMatchLucene10() {
        val sampleInts = listOf(Int.MIN_VALUE, -100, -1, 0, 1, 42, Int.MAX_VALUE)
        for (v in sampleInts) {
            val lEnc = ByteArray(4).also { LIntPoint.encodeDimension(v, it, 0) }
            val kEnc = IntPoint.encode(v)
            assertContentEquals(lEnc, kEnc, "IntPoint.encode($v)")
            assertEquals(v, IntPoint.decodeDimension(lEnc))
        }

        val sampleFloats = listOf(
            Float.NEGATIVE_INFINITY,
            -123.45f,
            -0.0f,
            +0.0f,
            0.001f,
            42.5f,
            Float.POSITIVE_INFINITY,
            Float.NaN,
        )
        for (f in sampleFloats) {
            val lEnc = ByteArray(4).also { LFloatPoint.encodeDimension(f, it, 0) }
            val kEnc = FloatPoint.encode(f)
            assertContentEquals(lEnc, kEnc, "FloatPoint.encode($f)")
            assertEquals(LFloatPoint.nextUp(f), FloatPoint.nextUp(f))
            assertEquals(LFloatPoint.nextDown(f), FloatPoint.nextDown(f))
        }

        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(2)).use { w ->
            fun add(id: String, body: String, kws: List<String>, i1: Int, i2: IntArray, f1: Float, f2: FloatArray) =
                Document().apply {
                    add(StringField("id", id, Field.Store.YES))
                    add(TextField("body", body, Field.Store.NO))
                    for (kw in kws) add(LKeywordField("kw", kw, Field.Store.NO))
                    add(LIntPoint("i1", i1))
                    add(LIntPoint("i2", *i2))
                    add(LFloatPoint("f1", f1))
                    add(LFloatPoint("f2", *f2))
                }
            w.addDocument(add("d0", "lucene search", listOf("delta", "alpha"), -10, intArrayOf(0, 5), -0.0f, floatArrayOf(1.0f, 2.0f)))
            w.addDocument(add("d1", "search engine", listOf("charlie"), 25, intArrayOf(10, 15), 3.5f, floatArrayOf(5.0f, 6.0f)))
            w.addDocument(add("d2", "kotlin search search", listOf("bravo", "zulu"), 100, intArrayOf(30, 40), 10.0f, floatArrayOf(9.0f, 10.0f)))
            w.addDocument(add("d3", "collector test", listOf("echo"), 200, intArrayOf(50, 60), -4.5f, floatArrayOf(-1.0f, 0.5f)))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ls = LuceneSearcher(lr)
                val ks = IndexSearcher(kr)

                fun assertIds(label: String, lq: org.apache.lucene.search.Query, kq: com.oddlyclever.kucene.Query) {
                    val lIds = ls.search(lq, 20).scoreDocs.map { lr.storedFields().document(it.doc).get("id")!! }.toSet()
                    val kIds = ks.search(kq, 20).scoreDocs.map { ks.storedDocument(it.docId).get("id")!! }.toSet()
                    assertEquals(lIds, kIds, label)
                }

                // KeywordField exact, set, and sort
                assertIds("KeywordField.newExactQuery", LKeywordField.newExactQuery("kw", "bravo"), KeywordField.newExactQuery("kw", "bravo"))
                assertIds(
                    "KeywordField.newSetQuery",
                    LKeywordField.newSetQuery("kw", listOf(BytesRef("alpha"), BytesRef("echo"))),
                    KeywordField.newSetQuery("kw", "alpha", "echo"),
                )
                val lSortMin = ls.search(LMatchAllDocsQuery(), 10, LSort(LKeywordField.newSortField("kw", false, LSortedSetSelector.Type.MIN)))
                val kSortMin = ks.search(MatchAllDocsQuery, 10, Sort(listOf(KeywordField.newSortField("kw", false, SortedSetSelector.Min))))
                assertEquals(
                    lSortMin.scoreDocs.map { lr.storedFields().document(it.doc).get("id")!! },
                    kSortMin.scoreDocs.map { ks.storedDocument(it.docId).get("id")!! },
                )
                val lSortMaxRev = ls.search(LMatchAllDocsQuery(), 10, LSort(LKeywordField.newSortField("kw", true, LSortedSetSelector.Type.MAX)))
                val kSortMaxRev = ks.search(MatchAllDocsQuery, 10, Sort(listOf(KeywordField.newSortField("kw", true, SortedSetSelector.Max))))
                assertEquals(
                    lSortMaxRev.scoreDocs.map { lr.storedFields().document(it.doc).get("id")!! },
                    kSortMaxRev.scoreDocs.map { ks.storedDocument(it.docId).get("id")!! },
                )

                // IntPoint & FloatPoint exact/range/set + MultiRangeBuilders
                assertIds("IntPoint.newRangeQuery(2D)", LIntPoint.newRangeQuery("i2", intArrayOf(5, 10), intArrayOf(20, 20)), IntPoint.newRangeQuery("i2", intArrayOf(5, 10), intArrayOf(20, 20)))
                assertIds("IntPoint.newSetQuery", LIntPoint.newSetQuery("i1", -10, 200), IntPoint.newSetQuery("i1", -10, 200))
                assertIds("FloatPoint.newExactQuery(+0f)", LFloatPoint.newExactQuery("f1", +0.0f), FloatPoint.newExactQuery("f1", +0.0f))
                assertIds("FloatPoint.newExactQuery(-0f)", LFloatPoint.newExactQuery("f1", -0.0f), FloatPoint.newExactQuery("f1", -0.0f))
                assertIds("FloatPoint.newRangeQuery(2D)", LFloatPoint.newRangeQuery("f2", floatArrayOf(-2f, 0f), floatArrayOf(2f, 3f)), FloatPoint.newRangeQuery("f2", floatArrayOf(-2f, 0f), floatArrayOf(2f, 3f)))

                val lIntMr = LIntPointMultiRangeBuilder("i2", 2).apply {
                    add(intArrayOf(-1, 0), intArrayOf(5, 10))
                    add(intArrayOf(25, 35), intArrayOf(35, 45))
                }.build()
                val kIntMr = IntPointMultiRangeBuilder("i2", 2).apply {
                    add(intArrayOf(-1, 0), intArrayOf(5, 10))
                    add(intArrayOf(25, 35), intArrayOf(35, 45))
                }.build()
                assertIds("IntPointMultiRangeBuilder", lIntMr, kIntMr)

                val lFltMr = LFloatPointMultiRangeBuilder("f2", 2).apply {
                    add(floatArrayOf(0.5f, 1.5f), floatArrayOf(1.5f, 2.5f))
                    add(floatArrayOf(-2.0f, 0.0f), floatArrayOf(0.0f, 1.0f))
                }.build()
                val kFltMr = FloatPointMultiRangeBuilder("f2", 2).apply {
                    add(floatArrayOf(0.5f, 1.5f), floatArrayOf(1.5f, 2.5f))
                    add(floatArrayOf(-2.0f, 0.0f), floatArrayOf(0.0f, 1.0f))
                }.build()
                assertIds("FloatPointMultiRangeBuilder", lFltMr, kFltMr)

                // LargeNumHitsTopDocsCollectorManager & FacetsCollectorManager parity
                val lq = LTermQuery(LTerm("body", "search"))
                val kq = TermQuery("body", "search")

                val lLarge = ls.search(lq, LLargeNumHitsTopDocsCollectorManager(2))
                val kLarge = ks.search(kq, LargeNumHitsTopDocsCollectorManager(2))
                assertEquals(lLarge.totalHits.value().toInt(), kLarge.totalHits)
                assertEquals(
                    lLarge.scoreDocs.map { it.doc to it.score },
                    kLarge.scoreDocs.map { it.docId to it.score.toFloat() },
                )

                val lFacets = ls.search(lq, LFacetsCollectorManager(true))
                val kFacets = ks.search(kq, FacetsCollectorManager(keepScores = true))
                val lDocs = lFacets.matchingDocs.flatMap { md ->
                    val out = ArrayList<Int>()
                    val it = md.bits().iterator()
                    while (true) {
                        val d = it.nextDoc()
                        if (d == DocIdSetIterator.NO_MORE_DOCS) break
                        out.add(md.context().docBase + d)
                    }
                    out
                }.sorted()
                val kDocs = kFacets.getMatchingDocs().flatMap { md ->
                    md.docs.map { md.context.docBase + it }
                }.sorted()
                assertTrue(lDocs.isNotEmpty())
                assertEquals(lDocs, kDocs)
            }
        }
    }
}
