package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocumentGapClosureTest {

    @Test
    fun fieldStoreDocumentIterableFieldAndBinaryAccessorsWork() {
        assertTrue(Field.Store.YES.toBoolean())
        assertEquals(false, Field.Store.NO.toBoolean())

        val b1 = byteArrayOf(1, 2, 3)
        val b2 = byteArrayOf(4, 5, 6)
        val li = LateInteractionField("li", arrayOf(floatArrayOf(1f, 0f)))
        li.setValue(arrayOf(floatArrayOf(0f, 1f), floatArrayOf(0.5f, 0.5f)))
        assertEquals(2, li.getValue().size)

        val doc = Document.of(
            StringField("id", "doc-1", Field.Store.YES.toBoolean()),
            TextField("body", "hello", Field.Store.NO.toBoolean()),
            BinaryDocValuesField("bin", b1),
            BinaryDocValuesField("bin", b2),
            li,
        )

        val iterated = ArrayList<Field>()
        for (f in doc) iterated.add(f)
        assertEquals(5, iterated.size)
        assertEquals("doc-1", doc.getField("id")?.value)
        assertNull(doc.getField("missing"))
        assertEquals(2, doc.getFields("bin").size)
        assertContentEquals(b1, doc.getBinaryValue("bin"))
        assertEquals(listOf(b1.toList(), b2.toList()), doc.getBinaryValues("bin").map { it.toList() })
        assertContentEquals(LateInteractionField.encode(arrayOf(floatArrayOf(0f, 1f), floatArrayOf(0.5f, 0.5f))), doc.getBinaryValue("li"))
        assertNull(doc.getBinaryValue("id"))
    }

    @Test
    fun docValuesFieldSlowQueriesAndRangeFieldQueriesVisitWork() {
        val idx = InMemoryIndex().apply {
            addDocument(
                Document.of(
                    NumericDocValuesField.indexedField("n", 10L),
                    SortedNumericDocValuesField.indexedField("sn", 10L),
                    SortedNumericDocValuesField("sn", 25L),
                    SortedDocValuesField.indexedField("s", "alpha"),
                    SortedSetDocValuesField.indexedField("ss", "alpha"),
                    SortedSetDocValuesField("ss", "beta"),
                    PackedPointField("lr", LongRange.verifyAndEncode(longArrayOf(10L), longArrayOf(20L)), 8),
                    PackedPointField("dr", DoubleRange.verifyAndEncode(doubleArrayOf(1.5), doubleArrayOf(3.5)), 8),
                ),
            )
            addDocument(
                Document.of(
                    NumericDocValuesField.indexedField("n", 30L),
                    SortedNumericDocValuesField.indexedField("sn", 30L),
                    SortedDocValuesField.indexedField("s", "gamma"),
                    SortedSetDocValuesField.indexedField("ss", "gamma"),
                    PackedPointField("lr", LongRange.verifyAndEncode(longArrayOf(25L), longArrayOf(40L)), 8),
                    PackedPointField("dr", DoubleRange.verifyAndEncode(doubleArrayOf(4.0), doubleArrayOf(8.0)), 8),
                ),
            )
        }
        val searcher = IndexSearcher(idx.asReader())

        // NumericDocValuesField & SortedNumericDocValuesField
        assertEquals(1, searcher.count(NumericDocValuesField.newSlowExactQuery("n", 10L)))
        assertEquals(2, searcher.count(NumericDocValuesField.newSlowRangeQuery("n", 10L, 30L)))
        assertEquals(1, searcher.count(NumericDocValuesField.newSlowSetQuery("n", 30L, 99L)))
        assertEquals(1, searcher.count(NumericDocValuesField.newSlowSetQuery("n", listOf(10L))))

        assertEquals(1, searcher.count(SortedNumericDocValuesField.newSlowExactQuery("sn", 25L)))
        assertEquals(2, searcher.count(SortedNumericDocValuesField.newSlowRangeQuery("sn", 20L, 35L)))
        assertEquals(2, searcher.count(SortedNumericDocValuesField.newSlowSetQuery("sn", 25L, 30L)))
        assertEquals(1, searcher.count(SortedNumericDocValuesField.newSlowSetQuery("sn", listOf(10L))))

        // SortedDocValuesField & SortedSetDocValuesField
        assertEquals(1, searcher.count(SortedDocValuesField.newSlowExactQuery("s", "alpha")))
        assertEquals(1, searcher.count(SortedDocValuesField.newSlowRangeQuery("s", "beta", "zeta", true, true)))
        assertEquals(2, searcher.count(SortedDocValuesField.newSlowSetQuery("s", "alpha", "gamma")))
        assertEquals(1, searcher.count(SortedDocValuesField.newSlowSetQuery("s", listOf("gamma"))))

        assertEquals(1, searcher.count(SortedSetDocValuesField.newSlowExactQuery("ss", "beta")))
        assertEquals(1, searcher.count(SortedSetDocValuesField.newSlowRangeQuery("ss", "alpha", "beta", false, true)))
        assertEquals(2, searcher.count(SortedSetDocValuesField.newSlowSetQuery("ss", "beta", "gamma")))
        assertEquals(1, searcher.count(SortedSetDocValuesField.newSlowSetQuery("ss", listOf("beta"))))

        // LongRange & DoubleRange range-field queries + verifyAndEncode 3-arg + RangeFieldQuery.visit
        val buf = ByteArray(16)
        LongRange.verifyAndEncode(longArrayOf(10L), longArrayOf(20L), buf)
        assertContentEquals(LongRange.verifyAndEncode(longArrayOf(10L), longArrayOf(20L)), buf)
        val dbuf = ByteArray(16)
        DoubleRange.verifyAndEncode(doubleArrayOf(1.5), doubleArrayOf(3.5), dbuf)
        assertContentEquals(DoubleRange.verifyAndEncode(doubleArrayOf(1.5), doubleArrayOf(3.5)), dbuf)

        assertEquals(1, searcher.count(LongRange.newIntersectsQuery("lr", longArrayOf(15L), longArrayOf(22L))))
        assertEquals(1, searcher.count(LongRange.newContainsQuery("lr", longArrayOf(12L), longArrayOf(18L))))
        assertEquals(1, searcher.count(LongRange.newWithinQuery("lr", longArrayOf(8L), longArrayOf(22L))))
        assertEquals(1, searcher.count(LongRange.newCrossesQuery("lr", longArrayOf(15L), longArrayOf(22L))))

        assertEquals(1, searcher.count(DoubleRange.newIntersectsQuery("dr", doubleArrayOf(2.0), doubleArrayOf(3.0))))
        assertEquals(1, searcher.count(DoubleRange.newContainsQuery("dr", doubleArrayOf(2.0), doubleArrayOf(3.0))))
        assertEquals(1, searcher.count(DoubleRange.newWithinQuery("dr", doubleArrayOf(1.0), doubleArrayOf(3.8))))
        assertEquals(1, searcher.count(DoubleRange.newCrossesQuery("dr", doubleArrayOf(2.0), doubleArrayOf(3.8))))

        val visited = ArrayList<Query>()
        LongRange.newIntersectsQuery("lr", longArrayOf(0L), longArrayOf(50L)).visit(
            object : QueryVisitor() {
                override fun visitLeaf(query: Query) {
                    visited.add(query)
                }
            },
        )
        assertEquals(1, visited.size)
    }

    @Test
    fun xyShapeFactoriesXyDocValuesVisitAndShapeDocValuesNewGeometryQueryWork() {
        val poly = XYPolygon(floatArrayOf(0f, 10f, 10f, 0f, 0f), floatArrayOf(0f, 0f, 10f, 10f, 0f))
        val line = XYLine(floatArrayOf(20f, 25f), floatArrayOf(20f, 25f))
        val triFields = XYShape.createIndexableFields("xy", poly)
        val dvFromFields = XYShape.createDocValueField("xydv", triFields)
        assertNotNull(XYShape.createXYShapeDocValues(dvFromFields.binaryValue))

        val dvVisitQ = XYDocValuesPointInGeometryQuery("xydv_pt", XYRectangle(0f, 5f, 0f, 5f))
        val visited = ArrayList<Query>()
        dvVisitQ.visit(object : QueryVisitor() {
            override fun visitLeaf(query: Query) {
                visited.add(query)
            }
        })
        assertEquals(listOf<Query>(dvVisitQ), visited)

        val idx = InMemoryIndex().apply {
            addDocument(
                Document(
                    fields = triFields.toList() +
                        listOf(
                            dvFromFields,
                            XYShape.createDocValueField("ll", 1.0f, 2.0f),
                            XYDocValuesField("xydv_pt", 2f, 3f),
                        ),
                ),
            )
            addDocument(
                Document(
                    fields = XYShape.createIndexableFields("xy", line).toList() +
                        XYShape.createIndexableFields("xyp", 50f, 50f).toList() +
                        listOf(
                            XYShape.createDocValueField("xydv", line),
                            XYShape.createDocValueField("xydv_raw", XYShape.createDocValueField("t", 1f, 1f).binaryValue),
                        ),
                ),
            )
        }
        val searcher = IndexSearcher(idx.asReader())

        assertEquals(1, searcher.count(XYShape.newBoxQuery("xy", ShapeRelation.Intersects, 1f, 5f, 1f, 5f)))
        assertEquals(1, searcher.count(XYShape.newSlowDocValuesBoxQuery("xydv", ShapeRelation.Intersects, 1f, 5f, 1f, 5f)))
        assertEquals(1, searcher.count(XYShape.newLineQuery("xy", ShapeRelation.Intersects, XYLine(floatArrayOf(21f, 24f), floatArrayOf(21f, 24f)))))
        assertEquals(1, searcher.count(XYShape.newPolygonQuery("xy", ShapeRelation.Intersects, XYPolygon(floatArrayOf(1f, 2f, 2f, 1f, 1f), floatArrayOf(1f, 1f, 2f, 2f, 1f)))))
        assertEquals(1, searcher.count(XYShape.newPointQuery("xy", ShapeRelation.Intersects, floatArrayOf(5f, 5f))))
        assertEquals(1, searcher.count(XYShape.newDistanceQuery("xy", ShapeRelation.Intersects, 5f, 5f, 1f)))
        assertEquals(1, searcher.count(XYShape.newGeometryQuery("xy", ShapeRelation.Intersects, XYRectangle(1f, 5f, 1f, 5f), XYPoint(99f, 99f))))
        assertEquals(1, searcher.count(dvVisitQ))

        // ShapeDocValuesField.newGeometryQuery
        assertEquals(1, searcher.count(ShapeDocValuesField.newGeometryQuery("xydv", ShapeRelation.Intersects, XYRectangle(1f, 5f, 1f, 5f))))
        assertFailsWith<IllegalArgumentException> {
            ShapeDocValuesField.newGeometryQuery("xydv", ShapeRelation.Intersects, XYRectangle(0f, 1f, 0f, 1f), XYRectangle(2f, 3f, 2f, 3f))
        }
    }
}
