package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.index.DocValuesSkipIndex
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.IndexableFieldType
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredFieldVisitor
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.test.Test
import kotlin.test.assertEquals

class StoredFieldVisitorTest {
    @Test
    fun storedFieldVisitorDispatchesYesNoAndStopAndValueTypes() {
        val sample = StoredDocument(
            listOf(
                StoredFieldEntry("id", StoredValue.Text("doc-1")),
                StoredFieldEntry("skip", StoredValue.IntVal(7)),
                StoredFieldEntry("count", StoredValue.LongVal(42L)),
                StoredFieldEntry("score", StoredValue.FloatVal(2.5f)),
                StoredFieldEntry("weight", StoredValue.DoubleVal(9.25)),
                StoredFieldEntry("raw", StoredValue.Binary(byteArrayOf(1, 2, 3))),
                StoredFieldEntry("afterStop", StoredValue.Text("ignored")),
            ),
        )
        assertEquals(StoredValue.Type.STRING, sample.fields[0].value.type)
        assertEquals(StoredValue.Type.INTEGER, sample.fields[1].value.type)
        assertEquals(StoredValue.Type.LONG, sample.fields[2].value.type)
        assertEquals(StoredValue.Type.FLOAT, sample.fields[3].value.type)
        assertEquals(StoredValue.Type.DOUBLE, sample.fields[4].value.type)
        assertEquals(StoredValue.Type.BINARY, sample.fields[5].value.type)

        val reader = object : StoredFields {
            override fun document(docId: Int): StoredDocument = sample
        }
        val visited = ArrayList<String>()
        val visitor = object : StoredFieldVisitor() {
            override fun needsField(fieldInfo: FieldInfo): Status = when (fieldInfo.name) {
                "skip" -> Status.NO
                "afterStop" -> Status.STOP
                else -> Status.YES
            }

            override fun stringField(fieldInfo: FieldInfo, value: String) {
                visited.add("${fieldInfo.name}=$value")
            }

            override fun longField(fieldInfo: FieldInfo, value: Long) {
                visited.add("${fieldInfo.name}=$value")
            }

            override fun floatField(fieldInfo: FieldInfo, value: Float) {
                visited.add("${fieldInfo.name}=$value")
            }

            override fun doubleField(fieldInfo: FieldInfo, value: Double) {
                visited.add("${fieldInfo.name}=$value")
            }

            override fun binaryField(fieldInfo: FieldInfo, value: ByteArray) {
                visited.add("${fieldInfo.name}=${value.size}B")
            }
        }
        reader.document(0, visitor)
        assertEquals(listOf("id=doc-1", "count=42", "score=2.5", "weight=9.25", "raw=3B"), visited)

        val minimalType = object : IndexableFieldType {
            override fun stored() = true
            override fun tokenized() = false
            override fun storeTermVectors() = false
            override fun storeTermVectorOffsets() = false
            override fun storeTermVectorPositions() = false
            override fun storeTermVectorPayloads() = false
            override fun omitNorms() = false
            override fun indexOptions() = IndexOptions.NONE
            override fun docValuesType() = DocValuesType.NONE
            override fun pointDimensionCount() = 0
            override fun pointIndexDimensionCount() = 0
            override fun pointNumBytes() = 0
            override fun vectorDimension() = 0
            override fun vectorEncoding() = VectorEncoding.FLOAT32
            override fun vectorSimilarityFunction() = VectorSimilarityKind.EUCLIDEAN
            override fun getAttributes(): Map<String, String> = emptyMap()
        }
        assertEquals(DocValuesSkipIndex.NONE, minimalType.docValuesSkipIndexType())
    }
}
