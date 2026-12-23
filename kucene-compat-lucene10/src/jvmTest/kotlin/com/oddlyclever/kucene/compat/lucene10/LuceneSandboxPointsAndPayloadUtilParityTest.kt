package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.DisjunctionMaxQuery
import com.oddlyclever.kucene.FloatPointNearestNeighbor
import com.oddlyclever.kucene.HalfFloatPoint
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LatLonBoundingBox
import com.oddlyclever.kucene.MultiPhraseQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PayloadSpanUtil
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.Analyzer
import org.apache.lucene.analysis.Tokenizer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.PayloadAttribute
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.FloatPoint
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.payloads.PayloadSpanUtil as LPayloadSpanUtil
import org.apache.lucene.queries.spans.SpanNearQuery as LSpanNearQuery
import org.apache.lucene.queries.spans.SpanTermQuery as LSpanTermQuery
import org.apache.lucene.sandbox.document.FloatPointNearestNeighbor as LFloatPointNearestNeighbor
import org.apache.lucene.sandbox.document.HalfFloatPoint as LHalfFloatPoint
import org.apache.lucene.sandbox.document.LatLonBoundingBox as LLatLonBoundingBox
import org.apache.lucene.search.BooleanClause as LBooleanClause
import org.apache.lucene.search.BooleanQuery as LBooleanQuery
import org.apache.lucene.search.DisjunctionMaxQuery as LDisjunctionMaxQuery
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.MultiPhraseQuery as LMultiPhraseQuery
import org.apache.lucene.search.PhraseQuery as LPhraseQuery
import org.apache.lucene.search.TermQuery as LTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneSandboxPointsAndPayloadUtilParityTest {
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
    fun halfFloatPointConversionAndBkdQueriesMatchLucene10() {
        val samples = listOf(
            0.0f, -0.0f, 1.0f, -1.0f, 1.5f, 0.33333334f, 65504f, 65519f, 65520f,
            -65504f, 1e-4f, 1e-6f, 1e-10f, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NaN,
        )
        for (v in samples) {
            assertEquals(LHalfFloatPoint.halfFloatToSortableShort(v), HalfFloatPoint.halfFloatToSortableShort(v), "sortableShort($v)")
            val s = HalfFloatPoint.halfFloatToSortableShort(v)
            assertEquals(LHalfFloatPoint.sortableShortToHalfFloat(s).toBits(), HalfFloatPoint.sortableShortToHalfFloat(s).toBits(), "roundtrip($v)")
            assertEquals(LHalfFloatPoint.nextUp(v).toBits(), HalfFloatPoint.nextUp(v).toBits(), "nextUp($v)")
            assertEquals(LHalfFloatPoint.nextDown(v).toBits(), HalfFloatPoint.nextDown(v).toBits(), "nextDown($v)")
        }

        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            fun doc(id: String, v1: Float, v2a: Float, v2b: Float) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(LHalfFloatPoint("hf", v1))
                add(LHalfFloatPoint("hf2", v2a, v2b))
            }
            w.addDocument(doc("d0", -12.5f, 1.0f, 10.0f))
            w.addDocument(doc("d1", 1.5f, 2.0f, 20.0f))
            w.addDocument(doc("d2", 7.25f, 4.0f, 30.0f))
            w.addDocument(doc("d3", 100.0f, 2.5f, 22.0f))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ls = LuceneSearcher(lr)
                val ks = IndexSearcher(kr)

                fun assertIds(label: String, lq: org.apache.lucene.search.Query, kq: com.oddlyclever.kucene.Query) {
                    val lIds = ls.search(lq, 20).scoreDocs.map { lr.storedFields().document(it.doc).get("id")!! }.toSet()
                    val kIds = ks.search(kq, 20).scoreDocs.map { ks.storedDocument(it.docId).fields.first { f -> f.name == "id" }.value }.toSet()
                    assertEquals(lIds, kIds, label)
                }

                assertIds("exact", LHalfFloatPoint.newExactQuery("hf", 1.5f), HalfFloatPoint.newExactQuery("hf", 1.5f))
                assertIds("range1d", LHalfFloatPoint.newRangeQuery("hf", 0.0f, 10.0f), HalfFloatPoint.newRangeQuery("hf", 0.0f, 10.0f))
                assertIds("set", LHalfFloatPoint.newSetQuery("hf", -12.5f, 100.0f, 3.0f), HalfFloatPoint.newSetQuery("hf", -12.5f, 100.0f, 3.0f))
                assertIds(
                    "range2d",
                    LHalfFloatPoint.newRangeQuery("hf2", floatArrayOf(1.5f, 15.0f), floatArrayOf(3.0f, 25.0f)),
                    HalfFloatPoint.newRangeQuery("hf2", floatArrayOf(1.5f, 15.0f), floatArrayOf(3.0f, 25.0f)),
                )
            }
        }
    }

    @Test
    fun latLonBoundingBoxAndFloatPointNearestNeighborMatchLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            fun add(id: String, minLat: Double, minLon: Double, maxLat: Double, maxLon: Double, pt: FloatArray) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(LLatLonBoundingBox("bbox", minLat, minLon, maxLat, maxLon))
                add(FloatPoint("pt", *pt))
            }
            w.addDocument(add("0", 10.0, 10.0, 20.0, 20.0, floatArrayOf(10f, 10f)))
            w.addDocument(add("1", 15.0, 15.0, 25.0, 25.0, floatArrayOf(3f, 4f)))
            w.commit()
            w.addDocument(add("2", 40.0, 40.0, 50.0, 50.0, floatArrayOf(-3f, -4f)))
            w.addDocument(add("3", 5.0, 5.0, 12.0, 12.0, floatArrayOf(0.5f, 0.5f)))
            w.addDocument(add("4", 1.0, 1.0, 2.0, 2.0, floatArrayOf(0.1f, 0.1f)))
            w.commit()
            w.deleteDocuments(Term("id", "4"))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ls = LuceneSearcher(lr)
                val ks = IndexSearcher(kr)

                fun assertBbox(label: String, lq: org.apache.lucene.search.Query, kq: com.oddlyclever.kucene.Query) {
                    val lIds = ls.search(lq, 20).scoreDocs.map { lr.storedFields().document(it.doc).get("id")!! }.toSet()
                    val kIds = ks.search(kq, 20).scoreDocs.map { ks.storedDocument(it.docId).fields.first { f -> f.name == "id" }.value }.toSet()
                    assertEquals(lIds, kIds, label)
                }

                assertBbox("intersects", LLatLonBoundingBox.newIntersectsQuery("bbox", 12.0, 12.0, 18.0, 18.0), LatLonBoundingBox.newIntersectsQuery("bbox", 12.0, 12.0, 18.0, 18.0))
                assertBbox("within", LLatLonBoundingBox.newWithinQuery("bbox", 9.0, 9.0, 21.0, 21.0), LatLonBoundingBox.newWithinQuery("bbox", 9.0, 9.0, 21.0, 21.0))
                assertBbox("contains", LLatLonBoundingBox.newContainsQuery("bbox", 11.0, 11.0, 14.0, 14.0), LatLonBoundingBox.newContainsQuery("bbox", 11.0, 11.0, 14.0, 14.0))
                assertBbox("crosses", LLatLonBoundingBox.newCrossesQuery("bbox", 9.0, 9.0, 21.0, 21.0), LatLonBoundingBox.newCrossesQuery("bbox", 9.0, 9.0, 21.0, 21.0))

                val lNearest = LFloatPointNearestNeighbor.nearest(ls, "pt", 3, 0f, 0f)
                val kNearest = FloatPointNearestNeighbor.nearest(ks, "pt", 3, 0f, 0f)
                assertEquals(lNearest.totalHits.value().toInt(), kNearest.totalHits)
                assertEquals(lNearest.scoreDocs.size, kNearest.fieldDocs.size)
                for (i in lNearest.scoreDocs.indices) {
                    val lFd = lNearest.scoreDocs[i] as org.apache.lucene.search.FieldDoc
                    val kFd = kNearest.fieldDocs[i]
                    assertEquals(lr.storedFields().document(lFd.doc).get("id"), ks.storedDocument(kFd.docId).fields.first { it.name == "id" }.value)
                    assertTrue(abs((lFd.fields[0] as Float) - (kFd.fields[0] as Float)) < 1e-5f)
                }
            }
        }
    }

    @Test
    fun payloadSpanUtilMatchesLucene10PayloadsAndOrder() {
        // Analyzer emitting word|payload tokens (space-separated).
        val payloadAnalyzer = object : Analyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val tok = object : Tokenizer() {
                    private val termAttr = addAttribute(CharTermAttribute::class.java)
                    private val payloadAttr = addAttribute(PayloadAttribute::class.java)
                    private var parts: List<Pair<String, ByteArray?>> = emptyList()
                    private var idx = 0

                    override fun reset() {
                        super.reset()
                        val text = input.readText().trim()
                        parts = if (text.isEmpty()) emptyList() else text.split(" ").map { token ->
                            val i = token.indexOf('|')
                            if (i < 0) token to null else token.substring(0, i) to token.substring(i + 1).toByteArray()
                        }
                        idx = 0
                    }

                    override fun incrementToken(): Boolean {
                        if (idx >= parts.size) return false
                        clearAttributes()
                        val (term, pl) = parts[idx++]
                        termAttr.append(term)
                        payloadAttr.payload = pl?.let { BytesRef(it) }
                        return true
                    }
                }
                return TokenStreamComponents(tok)
            }
        }

        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(payloadAnalyzer)).use { w ->
            w.addDocument(Document().apply { add(TextField("body", "alpha|a0 beta|b0 alpha|a1", Field.Store.NO)) })
            w.addDocument(Document().apply { add(TextField("body", "alpha|a2 gamma|g0 beta|b1", Field.Store.NO)) })
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val lUtil = LPayloadSpanUtil(lr.context)
                val kUtil = PayloadSpanUtil(kr)

                fun assertPayloadsMatch(label: String, lq: org.apache.lucene.search.Query, kq: com.oddlyclever.kucene.Query) {
                    val lp = lUtil.getPayloadsForQuery(lq).toList()
                    val kp = kUtil.getPayloadsForQuery(kq)
                    assertEquals(lp.size, kp.size, "$label size")
                    for (i in lp.indices) {
                        assertContentEquals(lp[i], kp[i], "$label[$i]")
                    }
                }

                assertPayloadsMatch("term", LTermQuery(Term("body", "alpha")), TermQuery("body", "alpha"))
                assertPayloadsMatch(
                    "phrase-in-order",
                    LPhraseQuery("body", "alpha", "beta"),
                    PhraseQuery("body", listOf("alpha", "beta")),
                )
                assertPayloadsMatch(
                    "phrase-slop",
                    LPhraseQuery(1, "body", "alpha", "beta"),
                    PhraseQuery("body", listOf("alpha", "beta"), slop = 1),
                )
                assertPayloadsMatch(
                    "multi-phrase",
                    LMultiPhraseQuery.Builder().add(Term("body", "alpha")).add(arrayOf(Term("body", "beta"), Term("body", "gamma"))).build(),
                    MultiPhraseQuery("body", listOf(listOf("alpha"), listOf("beta", "gamma"))),
                )
                assertPayloadsMatch(
                    "boolean",
                    LBooleanQuery.Builder()
                        .add(LTermQuery(Term("body", "gamma")), LBooleanClause.Occur.SHOULD)
                        .add(LTermQuery(Term("body", "beta")), LBooleanClause.Occur.SHOULD)
                        .add(LTermQuery(Term("body", "delta")), LBooleanClause.Occur.MUST_NOT)
                        .build(),
                    BooleanQuery(
                        listOf(
                            BooleanClause(TermQuery("body", "gamma"), Occur.Should),
                            BooleanClause(TermQuery("body", "beta"), Occur.Should),
                            BooleanClause(TermQuery("body", "delta"), Occur.MustNot),
                        ),
                    ),
                )
                assertPayloadsMatch(
                    "dismax",
                    LDisjunctionMaxQuery(listOf(LTermQuery(Term("body", "alpha")), LTermQuery(Term("body", "gamma"))), 0.1f),
                    DisjunctionMaxQuery(listOf(TermQuery("body", "alpha"), TermQuery("body", "gamma")), 0.1f),
                )
                assertPayloadsMatch(
                    "span-near",
                    LSpanNearQuery(arrayOf(LSpanTermQuery(Term("body", "alpha")), LSpanTermQuery(Term("body", "beta"))), 1, true),
                    SpanNearQuery(listOf(SpanTermQuery("body", "alpha"), SpanTermQuery("body", "beta")), slop = 1, inOrder = true),
                )
            }
        }
    }
}
