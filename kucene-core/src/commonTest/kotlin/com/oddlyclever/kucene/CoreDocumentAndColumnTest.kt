package com.oddlyclever.kucene

import com.oddlyclever.kucene.document.column.BinaryColumn
import com.oddlyclever.kucene.document.column.Column
import com.oddlyclever.kucene.document.column.ColumnBatch
import com.oddlyclever.kucene.document.column.ColumnFieldAdapter
import com.oddlyclever.kucene.document.column.ColumnValidation
import com.oddlyclever.kucene.document.column.DictionaryColumn
import com.oddlyclever.kucene.document.column.LongColumn
import com.oddlyclever.kucene.document.column.LongTupleCursor
import com.oddlyclever.kucene.document.column.LongValuesCursor
import com.oddlyclever.kucene.document.column.ObjectTupleCursor
import com.oddlyclever.kucene.document.column.OrdinalsTupleCursor
import com.oddlyclever.kucene.document.column.TokenStreamColumn
import com.oddlyclever.kucene.document.column.VectorColumn
import com.oddlyclever.kucene.store.NumericUtils
import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesSkipIndex
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreDocumentAndColumnTest {
    @Test
    fun fieldTypeInvertableTypeAndDocumentStoredFieldVisitor() {
        assertEquals(listOf(InvertableType.BINARY, InvertableType.TOKEN_STREAM), InvertableType.entries)

        val ft = FieldType()
        ft.setStored(true)
        ft.setTokenized(false)
        ft.setIndexOptions(IndexOptions.DOCS_AND_FREQS_AND_POSITIONS)
        ft.setDocValuesType(DocValuesType.NUMERIC)
        ft.setDocValuesSkipIndexType(DocValuesSkipIndex.RANGE)
        ft.setDimensions(2, 4)
        ft.putAttribute("custom", "yes")
        ft.freeze()
        assertTrue(ft.isFrozen())
        assertFailsWith<IllegalStateException> { ft.setStored(false) }

        val copy = FieldType(ft)
        assertFalse(copy.isFrozen())
        assertEquals(ft, copy)
        assertEquals(ft.hashCode(), copy.hashCode())
        assertEquals("yes", copy.getAttributes()["custom"])
        assertEquals(2, copy.pointDimensionCount())
        assertEquals(4, copy.pointNumBytes())

        val visitor = DocumentStoredFieldVisitor("title", "count", "bin")
        val storedReader = object : StoredFields {
            override fun document(docId: Int) = StoredDocument(
                listOf(
                    StoredFieldEntry("title", StoredValue.Text("hello")),
                    StoredFieldEntry("ignored", StoredValue.Text("nope")),
                    StoredFieldEntry("count", StoredValue.IntVal(9)),
                    StoredFieldEntry("bin", StoredValue.Binary(byteArrayOf(0x0a, 0x1b))),
                ),
            )
        }
        storedReader.document(0, visitor)
        assertEquals(DocStatusYes("title"), visitor.needsField(FieldInfo("title", 0)))
        val doc = visitor.getDocument()
        assertEquals("hello", doc.get("title"))
        assertEquals("9", doc.get("count"))
        assertEquals("0a1b", doc.get("bin"))
        assertNull(doc.get("ignored"))
        assertEquals(3, visitor.storedEntries.size)
    }

    private fun DocStatusYes(name: String) =
        com.oddlyclever.kucene.store.index.StoredFieldVisitor.Status.YES

    @Test
    fun rangePointGeoXyKnnVectorAndShapeFieldsWorkInIndex() {
        val idx = InMemoryIndex()
        val poly = Polygon(
            doubleArrayOf(0.0, 0.0, 10.0, 10.0, 0.0),
            doubleArrayOf(0.0, 10.0, 10.0, 0.0, 0.0),
        )
        idx.addDocument(
            Document.of(
                StoredField("id", "d0"),
                IntRange("ir", intArrayOf(10), intArrayOf(20)),
                FloatRange("fr", floatArrayOf(1.5f), floatArrayOf(3.5f)),
                IntRangeDocValuesField("irdv", intArrayOf(1), intArrayOf(5)),
                LongRangeDocValuesField("lrdv", longArrayOf(100L), longArrayOf(200L)),
                FloatRangeDocValuesField("frdv", floatArrayOf(0.5f), floatArrayOf(2.5f)),
                DoubleRangeDocValuesField("drdv", doubleArrayOf(10.0), doubleArrayOf(30.0)),
                LatLonPoint("geo", 5.0, 5.0),
                LatLonDocValuesField("geo", 5.0, 5.0),
                XYPointField("xy", 2f, 3f),
                XYDocValuesField("xydv", 2f, 3f),
                *LatLonShape.createIndexableFields("shape", poly),
                LatLonShape.createDocValueField("shapeDv", poly),
                KnnFloatVectorField("vec", floatArrayOf(1f, 0f), VectorSimilarityKind.COSINE),
                KnnByteVectorField("bvec", byteArrayOf(1, 2), VectorSimilarityKind.DOT_PRODUCT),
            ),
        )
        idx.addDocument(
            Document.of(
                StoredField("id", "d1"),
                IntRange("ir", intArrayOf(50), intArrayOf(60)),
                FloatRange("fr", floatArrayOf(10f), floatArrayOf(20f)),
                IntRangeDocValuesField("irdv", intArrayOf(50), intArrayOf(60)),
                LongRangeDocValuesField("lrdv", longArrayOf(500L), longArrayOf(600L)),
                FloatRangeDocValuesField("frdv", floatArrayOf(50f), floatArrayOf(60f)),
                DoubleRangeDocValuesField("drdv", doubleArrayOf(500.0), doubleArrayOf(600.0)),
                LatLonPoint("geo", 40.0, 40.0),
                LatLonDocValuesField("geo", 40.0, 40.0),
                XYPointField("xy", 20f, 30f),
                XYDocValuesField("xydv", 20f, 30f),
            ),
        )

        val searcher = IndexSearcher(idx.asReader())
        assertEquals(1, searcher.count(IntRange.newIntersectsQuery("ir", intArrayOf(15), intArrayOf(25))))
        assertEquals(1, searcher.count(FloatRange.newIntersectsQuery("fr", floatArrayOf(2f), floatArrayOf(4f))))
        assertEquals(1, searcher.count(IntRangeDocValuesField.newSlowIntersectsQuery("irdv", intArrayOf(3), intArrayOf(4))))
        assertEquals(1, searcher.count(LongRangeDocValuesField.newSlowIntersectsQuery("lrdv", longArrayOf(150L), longArrayOf(160L))))
        assertEquals(1, searcher.count(FloatRangeDocValuesField.newSlowIntersectsQuery("frdv", floatArrayOf(1f), floatArrayOf(2f))))
        assertEquals(1, searcher.count(DoubleRangeDocValuesField.newSlowIntersectsQuery("drdv", doubleArrayOf(15.0), doubleArrayOf(25.0))))
        assertEquals(1, searcher.count(LatLonPoint.newBoxQuery("geo", 0.0, 10.0, 0.0, 10.0)))
        assertEquals(1, searcher.count(LatLonDocValuesField.newSlowBoxQuery("geo", 0.0, 10.0, 0.0, 10.0)))
        assertEquals(1, searcher.count(XYPointField.newBoxQuery("xy", 0f, 5f, 0f, 5f)))
        assertEquals(1, searcher.count(XYDocValuesField.newSlowGeometryQuery("xydv", XYRectangle(0f, 5f, 0f, 5f))))
        assertEquals(1, searcher.count(LatLonShape.newBoxQuery("shape", ShapeField.QueryRelation.Intersects, 1.0, 2.0, 1.0, 2.0)))
        assertEquals(1, searcher.count(LatLonShape.newSlowDocValuesBoxQuery("shapeDv", ShapeField.QueryRelation.Intersects, 1.0, 2.0, 1.0, 2.0)))
        assertEquals(0, LatLonPoint.nearest(searcher, "geo", 5.0, 5.0, 1).fieldDocs[0].docId)

        assertFailsWith<IllegalArgumentException> {
            KnnFloatVectorField("bad", floatArrayOf(0f, 0f), VectorSimilarityKind.COSINE)
        }
        assertFailsWith<IllegalArgumentException> {
            KnnByteVectorField("bad", byteArrayOf(0, 0), VectorSimilarityKind.COSINE)
        }

        // BinaryRangeDocValues wrapper & ShapeField triangle encode/decode
        val packedBytes = RangeEncoding.ints(intArrayOf(2), intArrayOf(8))
        val dv = BinaryRangeDocValues(
            delegate = object : BinaryDocValues() {
                private var doc = -1
                override fun docID() = doc
                override fun nextDoc(): Int {
                    doc = if (doc < 0) 0 else DocIdSetIterator.NO_MORE_DOCS
                    return doc
                }
                override fun advance(target: Int) = nextDoc()
                override fun advanceExact(target: Int): Boolean = (target == 0).also { if (it) doc = 0 }
                override fun cost() = 1L
                override fun binaryValue() = packedBytes
            },
            numDims = 1,
            numBytesPerDimension = 4,
        )
        assertEquals(0, dv.nextDoc())
        assertTrue(dv.getPackedValue().contentEquals(packedBytes))

        val triBytes = ByteArray(28)
        ShapeField.encodeTriangle(triBytes, 1, 1, true, 5, 5, true, 1, 8, true)
        val decoded = ShapeField.DecodedTriangle()
        ShapeField.decodeTriangle(triBytes, decoded)
        assertEquals(ShapeField.DecodedTriangle.TYPE.TRIANGLE, decoded.type)
    }

    @Test
    fun columnApisValidationCursorsAndAdaptersWork() {
        val ftStoredFloat = FieldType().apply {
            setStored(true)
            setDimensions(1, 4)
            setDocValuesType(DocValuesType.NUMERIC)
            freeze()
        }
        val mask = ColumnValidation.featureMask(ftStoredFloat)
        assertEquals("[stored, doc values, points]", ColumnValidation.featureNames(mask))

        val floatCol = object : LongColumn("price", ftStoredFloat, Column.Density.DENSE, NumericKind.FLOAT) {
            val encoded = longArrayOf(NumericUtils.floatToSortableInt(12.5f).toLong())
            override fun tuples(): LongTupleCursor = object : LongTupleCursor() {
                private var idx = -1
                override fun nextDoc(): Int = if (++idx < encoded.size) idx else DocIdSetIterator.NO_MORE_DOCS
                override fun longValue(): Long = encoded[idx]
            }
            override fun values(): LongValuesCursor = object : LongValuesCursor(encoded.size) {
                private var idx = 0
                override fun nextLong(): Long = encoded[idx++]
            }
        }
        ColumnValidation.validateColumnHasIndexingFeature("price", ftStoredFloat)
        ColumnValidation.validateLongColumn(floatCol, ftStoredFloat)

        val adapter = ColumnFieldAdapter.create(floatCol)
        assertEquals(0, adapter.nextDoc())
        assertEquals(StoredValue.FloatVal(12.5f), adapter.storedValue())

        val ptsOut = ByteArray(4)
        floatCol.values().fillIntPoints(ptsOut, 0, 1)
        assertEquals(12.5f, NumericUtils.sortableIntToFloat(NumericUtils.sortableBytesToInt(ptsOut, 0)))

        val binCol = object : BinaryColumn("tag", ftStoredFloat.let {
            FieldType().apply {
                setStored(true)
                setDocValuesType(DocValuesType.BINARY)
                freeze()
            }
        }, Column.Density.SPARSE) {
            override fun tuples(): ObjectTupleCursor<ByteArray> = object : ObjectTupleCursor<ByteArray>() {
                private var doc = -1
                override fun nextDoc() = if (++doc == 0) 0 else DocIdSetIterator.NO_MORE_DOCS
                override fun value() = byteArrayOf(4, 5)
            }
        }
        ColumnValidation.validateBinaryColumn(binCol, binCol.fieldType())
        val dictCol = object : DictionaryColumn(
            "cat",
            FieldType().apply {
                setStored(true)
                setDocValuesType(DocValuesType.SORTED)
                freeze()
            },
            Column.Density.SPARSE,
            listOf("books".encodeToByteArray()),
        ) {
            override fun tuples(): OrdinalsTupleCursor = object : OrdinalsTupleCursor() {
                private var doc = -1
                override fun nextDoc() = if (++doc == 0) 0 else DocIdSetIterator.NO_MORE_DOCS
                override fun ordValue() = 0
            }
        }
        ColumnValidation.validateDictionaryColumn(dictCol, dictCol.fieldType())
        val dictAdapter = ColumnFieldAdapter.create(dictCol)
        assertEquals(0, dictAdapter.nextDoc())
        assertEquals(StoredValue.Text("books"), dictAdapter.storedValue())

        val tsType = FieldType().apply {
            setIndexOptions(IndexOptions.DOCS_AND_FREQS_AND_POSITIONS)
            setTokenized(true)
            freeze()
        }
        val tsCol = object : TokenStreamColumn("body", tsType, Column.Density.SPARSE) {
            override fun tuples(): ObjectTupleCursor<TokenStream> = object : ObjectTupleCursor<TokenStream>() {
                private var doc = -1
                override fun nextDoc() = if (++doc == 0) 0 else DocIdSetIterator.NO_MORE_DOCS
                override fun value() = TokenStream.fromTokens(listOf(Token("hi", 0, 0, 2)))
            }
        }
        ColumnValidation.validateTokenStreamColumn(tsCol, tsType)

        val vecType = FieldType().apply {
            setVectorAttributes(2, VectorEncoding.FLOAT32, VectorSimilarityKind.COSINE)
            freeze()
        }
        val vecCol = object : VectorColumn<FloatArray>("emb", vecType, Column.Density.SPARSE) {
            override fun tuples() = object : ObjectTupleCursor<FloatArray>() {
                override fun nextDoc() = DocIdSetIterator.NO_MORE_DOCS
                override fun value() = FloatArray(0)
            }
        }
        ColumnValidation.validateVectorColumn(vecCol, vecType)
        assertFailsWith<IllegalArgumentException> {
            ColumnValidation.checkFloatVectorValue(vecCol, floatArrayOf(0f, 0f), VectorSimilarityKind.COSINE, 0)
        }

        val batch = object : ColumnBatch() {
            override fun numDocs(): Int = 1
            override fun columns(): Iterable<Column> = listOf(floatCol, binCol, dictCol, tsCol, vecCol)
        }
        assertEquals(1, batch.numDocs())
        assertEquals(5, batch.columns().count())
    }
}
