package com.oddlyclever.kucene

import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.DoubleRange as LuceneDoubleRange
import org.apache.lucene.document.LateInteractionField as LuceneLateInteractionField
import org.apache.lucene.document.LongRange as LuceneLongRange
import org.apache.lucene.document.NumericDocValuesField as LuceneNumericDocValuesField
import org.apache.lucene.document.ShapeField as LuceneShapeField
import org.apache.lucene.document.SortedDocValuesField as LuceneSortedDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField as LuceneSortedNumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField as LuceneSortedSetDocValuesField
import org.apache.lucene.document.XYShape as LuceneXYShape
import org.apache.lucene.geo.XYCircle as LuceneXYCircle
import org.apache.lucene.geo.XYLine as LuceneXYLine
import org.apache.lucene.geo.XYPolygon as LuceneXYPolygon
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneDocumentGapParityTest {

    @Test
    fun docValuesSlowQueriesRangeEncodingAndLateInteractionMatchLucene() {
        // 1. LongRange & DoubleRange verifyAndEncode byte parity
        val lLongBytes = ByteArray(16)
        LuceneLongRange.verifyAndEncode(longArrayOf(-50L), longArrayOf(125L), lLongBytes)
        val kLongBytes = LongRange.verifyAndEncode(longArrayOf(-50L), longArrayOf(125L))
        assertContentEquals(lLongBytes, kLongBytes)

        val lDoubleBytes = ByteArray(32)
        LuceneDoubleRange.verifyAndEncode(doubleArrayOf(-1.5, 10.25), doubleArrayOf(2.5, 99.75), lDoubleBytes)
        val kDoubleBytes = DoubleRange.verifyAndEncode(doubleArrayOf(-1.5, 10.25), doubleArrayOf(2.5, 99.75))
        assertContentEquals(lDoubleBytes, kDoubleBytes)

        // 2. LateInteractionField.setValue byte parity
        val m1 = arrayOf(floatArrayOf(1.0f, 2.0f))
        val m2 = arrayOf(floatArrayOf(0.5f, -1.25f), floatArrayOf(3.0f, 4.0f))
        val lLi = LuceneLateInteractionField("li", m1)
        lLi.setValue(m2)
        val kLi = LateInteractionField("li", m1)
        kLi.setValue(m2)
        assertContentEquals(lLi.binaryValue().bytes.copyOfRange(lLi.binaryValue().offset, lLi.binaryValue().offset + lLi.binaryValue().length), kLi.binaryValue)

        // 3. Slow doc-values queries & range-field relation parity
        ByteBuffersDirectory().use { lDir ->
            val kIdx = InMemoryIndex()
            IndexWriter(lDir, IndexWriterConfig(StandardAnalyzer())).use { lIw ->
                fun add(n: Long, sn: List<Long>, s: String, ss: List<String>, rMin: Long, rMax: Long) {
                    val ld = LuceneDocument().apply {
                        add(LuceneNumericDocValuesField("n", n))
                        for (v in sn) add(LuceneSortedNumericDocValuesField("sn", v))
                        add(LuceneSortedDocValuesField("s", BytesRef(s)))
                        for (v in ss) add(LuceneSortedSetDocValuesField("ss", BytesRef(v)))
                        add(LuceneLongRange("r", longArrayOf(rMin), longArrayOf(rMax)))
                    }
                    lIw.addDocument(ld)

                    val kFields = mutableListOf<Field>(
                        NumericDocValuesField("n", n),
                        SortedDocValuesField("s", s),
                        PackedPointField("r", LongRange.verifyAndEncode(longArrayOf(rMin), longArrayOf(rMax)), 8),
                    )
                    for (v in sn) kFields.add(SortedNumericDocValuesField("sn", v))
                    for (v in ss) kFields.add(SortedSetDocValuesField("ss", v))
                    kIdx.addDocument(Document(kFields))
                }
                add(10L, listOf(10L, 40L), "alpha", listOf("kmp", "core"), 10L, 20L)
                add(20L, listOf(20L), "beta", listOf("kmp", "facets"), 15L, 35L)
                add(30L, listOf(30L, 50L), "gamma", listOf("codecs"), 40L, 60L)
                lIw.commit()
            }

            DirectoryReader.open(lDir).use { lIr ->
                val ls = LuceneIndexSearcher(lIr)
                val ks = IndexSearcher(kIdx.asReader())

                assertEquals(
                    ls.count(LuceneNumericDocValuesField.newSlowExactQuery("n", 20L)),
                    ks.count(NumericDocValuesField.newSlowExactQuery("n", 20L)),
                )
                assertEquals(
                    ls.count(LuceneNumericDocValuesField.newSlowRangeQuery("n", 10L, 25L)),
                    ks.count(NumericDocValuesField.newSlowRangeQuery("n", 10L, 25L)),
                )
                assertEquals(
                    ls.count(LuceneNumericDocValuesField.newSlowSetQuery("n", 10L, 30L)),
                    ks.count(NumericDocValuesField.newSlowSetQuery("n", 10L, 30L)),
                )
                assertEquals(
                    ls.count(LuceneSortedNumericDocValuesField.newSlowSetQuery("sn", 40L, 50L)),
                    ks.count(SortedNumericDocValuesField.newSlowSetQuery("sn", 40L, 50L)),
                )
                assertEquals(
                    ls.count(LuceneSortedDocValuesField.newSlowRangeQuery("s", BytesRef("alpha"), BytesRef("beta"), true, false)),
                    ks.count(SortedDocValuesField.newSlowRangeQuery("s", "alpha", "beta", true, false)),
                )
                assertEquals(
                    ls.count(LuceneSortedSetDocValuesField.newSlowSetQuery("ss", listOf(BytesRef("facets"), BytesRef("codecs")))),
                    ks.count(SortedSetDocValuesField.newSlowSetQuery("ss", listOf("facets", "codecs"))),
                )

                // LongRange relations parity
                val qMin = longArrayOf(12L)
                val qMax = longArrayOf(25L)
                assertEquals(
                    ls.count(LuceneLongRange.newIntersectsQuery("r", qMin, qMax)),
                    ks.count(LongRange.newIntersectsQuery("r", qMin, qMax)),
                )
                assertEquals(
                    ls.count(LuceneLongRange.newContainsQuery("r", longArrayOf(16L), longArrayOf(19L))),
                    ks.count(LongRange.newContainsQuery("r", longArrayOf(16L), longArrayOf(19L))),
                )
                assertEquals(
                    ls.count(LuceneLongRange.newWithinQuery("r", longArrayOf(14L), longArrayOf(36L))),
                    ks.count(LongRange.newWithinQuery("r", longArrayOf(14L), longArrayOf(36L))),
                )
                assertEquals(
                    ls.count(LuceneLongRange.newCrossesQuery("r", qMin, qMax)),
                    ks.count(LongRange.newCrossesQuery("r", qMin, qMax)),
                )
            }
        }
    }

    @Test
    fun xyShapeIndexableFieldsAndQueriesMatchLucene() {
        val lPoly = LuceneXYPolygon(floatArrayOf(0f, 10f, 10f, 0f, 0f), floatArrayOf(0f, 0f, 10f, 10f, 0f))
        val kPoly = XYPolygon(floatArrayOf(0f, 10f, 10f, 0f, 0f), floatArrayOf(0f, 0f, 10f, 10f, 0f))
        val lLine = LuceneXYLine(floatArrayOf(20f, 30f), floatArrayOf(20f, 30f))
        val kLine = XYLine(floatArrayOf(20f, 30f), floatArrayOf(20f, 30f))

        ByteBuffersDirectory().use { lDir ->
            val kIdx = InMemoryIndex()
            IndexWriter(lDir, IndexWriterConfig(StandardAnalyzer())).use { lIw ->
                lIw.addDocument(
                    LuceneDocument().apply {
                        for (f in LuceneXYShape.createIndexableFields("xy", lPoly)) add(f)
                        add(LuceneXYShape.createDocValueField("xydv", lPoly))
                    },
                )
                lIw.addDocument(
                    LuceneDocument().apply {
                        for (f in LuceneXYShape.createIndexableFields("xy", lLine)) add(f)
                        add(LuceneXYShape.createDocValueField("xydv", lLine))
                    },
                )
                lIw.addDocument(
                    LuceneDocument().apply {
                        for (f in LuceneXYShape.createIndexableFields("xy", 50f, 50f)) add(f)
                        add(LuceneXYShape.createDocValueField("xydv", 50f, 50f))
                    },
                )
                lIw.commit()
            }

            kIdx.addDocument(
                Document(
                    XYShape.createIndexableFields("xy", kPoly).toList() +
                        XYShape.createDocValueField("xydv", kPoly),
                ),
            )
            kIdx.addDocument(
                Document(
                    XYShape.createIndexableFields("xy", kLine).toList() +
                        XYShape.createDocValueField("xydv", kLine),
                ),
            )
            kIdx.addDocument(
                Document(
                    XYShape.createIndexableFields("xy", 50f, 50f).toList() +
                        XYShape.createDocValueField("xydv", 50f, 50f),
                ),
            )

            DirectoryReader.open(lDir).use { lIr ->
                val ls = LuceneIndexSearcher(lIr)
                val ks = IndexSearcher(kIdx.asReader())

                assertEquals(
                    ls.count(LuceneXYShape.newBoxQuery("xy", LuceneShapeField.QueryRelation.INTERSECTS, 2f, 4f, 2f, 4f)),
                    ks.count(XYShape.newBoxQuery("xy", ShapeRelation.Intersects, 2f, 4f, 2f, 4f)),
                )
                assertEquals(
                    ls.count(LuceneXYShape.newSlowDocValuesBoxQuery("xydv", LuceneShapeField.QueryRelation.INTERSECTS, 2f, 4f, 2f, 4f)),
                    ks.count(XYShape.newSlowDocValuesBoxQuery("xydv", ShapeRelation.Intersects, 2f, 4f, 2f, 4f)),
                )
                assertEquals(
                    ls.count(LuceneXYShape.newLineQuery("xy", LuceneShapeField.QueryRelation.INTERSECTS, LuceneXYLine(floatArrayOf(22f, 28f), floatArrayOf(22f, 28f)))),
                    ks.count(XYShape.newLineQuery("xy", ShapeRelation.Intersects, XYLine(floatArrayOf(22f, 28f), floatArrayOf(22f, 28f)))),
                )
                assertEquals(
                    ls.count(LuceneXYShape.newPointQuery("xy", LuceneShapeField.QueryRelation.INTERSECTS, floatArrayOf(50f, 50f))),
                    ks.count(XYShape.newPointQuery("xy", ShapeRelation.Intersects, floatArrayOf(50f, 50f))),
                )
                assertEquals(
                    ls.count(LuceneXYShape.newDistanceQuery("xy", LuceneShapeField.QueryRelation.INTERSECTS, LuceneXYCircle(50f, 50f, 2f))),
                    ks.count(XYShape.newDistanceQuery("xy", ShapeRelation.Intersects, XYCircle(50f, 50f, 2f))),
                )
            }
        }
    }
}
