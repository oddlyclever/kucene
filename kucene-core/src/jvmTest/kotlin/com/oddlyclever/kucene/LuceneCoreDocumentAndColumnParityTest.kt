package com.oddlyclever.kucene

import com.oddlyclever.kucene.document.column.Column
import com.oddlyclever.kucene.document.column.ColumnValidation
import com.oddlyclever.kucene.document.column.LongValuesCursor
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.IndexOptions
import org.apache.lucene.document.DocumentStoredFieldVisitor as LuceneDocumentStoredFieldVisitor
import org.apache.lucene.document.FieldType as LuceneFieldType
import org.apache.lucene.document.FloatRange as LuceneFloatRange
import org.apache.lucene.document.IntRange as LuceneIntRange
import org.apache.lucene.document.ShapeField as LuceneShapeField
import org.apache.lucene.document.column.ColumnValidation as LuceneColumnValidation
import org.apache.lucene.document.column.LongValuesCursor as LuceneLongValuesCursor
import org.apache.lucene.index.DocValuesType as LuceneDocValuesType
import org.apache.lucene.index.IndexOptions as LuceneIndexOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneCoreDocumentAndColumnParityTest {
    @Test
    fun shapeFieldTriangleAndRangeEncodingMatchLuceneBytes() {
        val kBytes = ByteArray(28)
        val lBytes = ByteArray(28)
        ShapeField.encodeTriangle(kBytes, 10, 20, true, 50, 60, false, 30, 80, true)
        LuceneShapeField.encodeTriangle(lBytes, 10, 20, true, 50, 60, false, 30, 80, true)
        assertTrue(kBytes.contentEquals(lBytes))

        val kDec = ShapeField.DecodedTriangle()
        val lDec = LuceneShapeField.DecodedTriangle()
        ShapeField.decodeTriangle(kBytes, kDec)
        LuceneShapeField.decodeTriangle(lBytes, lDec)
        assertEquals(lDec.aX, kDec.aX)
        assertEquals(lDec.aY, kDec.aY)
        assertEquals(lDec.bX, kDec.bX)
        assertEquals(lDec.bY, kDec.bY)
        assertEquals(lDec.cX, kDec.cX)
        assertEquals(lDec.cY, kDec.cY)
        assertEquals(lDec.type.name, kDec.type.name)

        val kIntRange = IntRange("r", intArrayOf(-5, 10), intArrayOf(15, 30))
        val lIntRange = LuceneIntRange("r", intArrayOf(-5, 10), intArrayOf(15, 30))
        assertTrue(kIntRange.packedValue.contentEquals(lIntRange.binaryValue().bytes.copyOf(lIntRange.binaryValue().length)))

        val kFloatRange = FloatRange("f", floatArrayOf(-1.5f), floatArrayOf(2.25f))
        val lFloatRange = LuceneFloatRange("f", floatArrayOf(-1.5f), floatArrayOf(2.25f))
        assertTrue(kFloatRange.packedValue.contentEquals(lFloatRange.binaryValue().bytes.copyOf(lFloatRange.binaryValue().length)))
    }

    @Test
    fun columnValidationAndPointEncodingMatchLucene() {
        val kType = FieldType().apply {
            setStored(true)
            setIndexOptions(IndexOptions.DOCS_AND_FREQS)
            setDocValuesType(DocValuesType.NUMERIC)
            setDimensions(1, 8)
            freeze()
        }
        val lType = LuceneFieldType().apply {
            setStored(true)
            setIndexOptions(LuceneIndexOptions.DOCS_AND_FREQS)
            setDocValuesType(LuceneDocValuesType.NUMERIC)
            setDimensions(1, 8)
            freeze()
        }
        val kMask = ColumnValidation.featureMask(kType)
        val lMask = LuceneColumnValidation.featureMask(lType)
        assertEquals(lMask, kMask)
        assertEquals(LuceneColumnValidation.featureNames(lMask), ColumnValidation.featureNames(kMask))

        val values = longArrayOf(-100L, 0L, 987654321L)
        val kCursor = object : LongValuesCursor(values.size) {
            var i = 0
            override fun nextLong() = values[i++]
        }
        val lCursor = object : LuceneLongValuesCursor(values.size) {
            var i = 0
            override fun nextLong() = values[i++]
        }
        val kDst = ByteArray(values.size * 8)
        val lDst = ByteArray(values.size * 8)
        kCursor.fillLongPoints(kDst, 0, values.size)
        lCursor.fillLongPoints(lDst, 0, values.size)
        assertTrue(kDst.contentEquals(lDst))

        // Verify DocumentStoredFieldVisitor matches Lucene field name preservation
        val kVis = DocumentStoredFieldVisitor("a")
        val lVis = LuceneDocumentStoredFieldVisitor("a")
        kVis.stringField(com.oddlyclever.kucene.store.index.FieldInfo("a", 0), "val")
        assertEquals("val", kVis.getDocument().get("a"))
        assertTrue(lVis.needsField(org.apache.lucene.index.FieldInfo(
            "a", 0, false, false, false, LuceneIndexOptions.NONE,
            LuceneDocValuesType.NONE, org.apache.lucene.index.DocValuesSkipIndexType.NONE,
            -1, emptyMap(), 0, 0, 0, 0,
            org.apache.lucene.index.VectorEncoding.FLOAT32,
            org.apache.lucene.index.VectorSimilarityFunction.EUCLIDEAN, false, false,
        )) == org.apache.lucene.index.StoredFieldVisitor.Status.YES)
    }
}
