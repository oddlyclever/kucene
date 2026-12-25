package com.oddlyclever.kucene.nativeformat.v1

import com.oddlyclever.kucene.BinaryDocValuesField
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.DoubleDocValuesField
import com.oddlyclever.kucene.DoublePointField
import com.oddlyclever.kucene.DoubleRangeQuery
import com.oddlyclever.kucene.Field
import com.oddlyclever.kucene.FloatDocValuesField
import com.oddlyclever.kucene.GeoShape
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.IntPointField
import com.oddlyclever.kucene.KnnFloatVectorField
import com.oddlyclever.kucene.LatLonDocValuesField
import com.oddlyclever.kucene.LatLonPointField
import com.oddlyclever.kucene.LatLonQuery
import com.oddlyclever.kucene.LongPointField
import com.oddlyclever.kucene.LongRangeQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.NumericDocValuesField
import com.oddlyclever.kucene.PackedPointField
import com.oddlyclever.kucene.PointPredicateQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.SortedDocValuesField
import com.oddlyclever.kucene.SortedNumericDocValuesField
import com.oddlyclever.kucene.SortedSetDocValuesField
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.XYDocValuesField
import com.oddlyclever.kucene.XYPointField
import com.oddlyclever.kucene.compat.lucene.DocValuesField
import com.oddlyclever.kucene.nativeformat.KsegReader
import com.oddlyclever.kucene.nativeformat.KsegWriter
import com.oddlyclever.kucene.nativeformat.NativeSegmentValues
import com.oddlyclever.kucene.nativeformat.TieredMergePolicy
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SegmentWriteData
import com.oddlyclever.kucene.store.index.StoredDocument
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Points and doc values in `.kseg` segments, compared with [InMemoryIndex] over the same documents. */
class NativeV1PointsAndDocValuesTest {
    /** Every point and doc-values field type; each field is missing from some documents. */
    private fun document(i: Int): Document {
        val fields = ArrayList<Field>()
        fields += StringField("id", "$i")
        if (i % 7 != 0) {
            fields += IntPointField("int", (i * 7919) % 200 - 100)
            fields += NumericDocValuesField("int_dv", ((i * 7919) % 200 - 100).toLong())
        }
        fields += LongPointField("long", (i - 50) * 10_000_000_000L)
        if (i % 3 == 0) fields += LongPointField("long", i.toLong())
        fields += DoublePointField("double", (i % 40) / 8.0 - 2)
        fields += DoubleDocValuesField("double_dv", (i % 40) / 8.0 - 2)
        if (i % 5 != 0) fields += FloatDocValuesField("float_dv", i / 4f - 10)
        fields += SortedDocValuesField("name", "n\u00e4me-${(i * 31) % 57}")
        repeat(i % 4) { fields += SortedSetDocValuesField("tags", "tag-${(i + it * 5) % 11}") }
        repeat(i % 3) { fields += SortedNumericDocValuesField("sizes", ((i * 13 + it * 77) % 90 - 45).toLong()) }
        if (i % 2 == 0) fields += BinaryDocValuesField("raw", ByteArray(i % 6) { (i * 41 + it).toByte() })
        fields += LatLonPointField("place", i % 90 - 45.0, i * 3 % 360 - 180.0)
        fields += LatLonDocValuesField("place_dv", i % 90 - 45.0, i * 3 % 360 - 180.0)
        fields += XYPointField("xy", i.toFloat(), 75f - i)
        fields += XYDocValuesField("xy_dv", i.toFloat(), 75f - i)
        fields += PackedPointField("packed", byteArrayOf(i.toByte(), 0, 1, (i * 3).toByte(), 5, 6), 2)
        return Document(fields)
    }

    private val queries: List<Query> = listOf(
        LongRangeQuery("int", -20, 35),
        LongRangeQuery("long", -100_000_000_000L, 60),
        DoubleRangeQuery("double", -0.5, 1.25),
        NumericDocValuesField.newSlowRangeQuery("int_dv", -20, 35),
        SortedNumericDocValuesField.newSlowRangeQuery("sizes", 0, 20),
        SortedDocValuesField.newSlowRangeQuery("name", "n\u00e4me-2", "n\u00e4me-4"),
        SortedSetDocValuesField.newSlowSetQuery("tags", "tag-3", "tag-7"),
        LatLonQuery("place", GeoShape.Box(-10.0, 30.0, -100.0, 60.0)),
        LatLonQuery("place", GeoShape.Distance(5.0, 5.0, 3_000_000.0)),
        PointPredicateQuery("packed", "first byte is even") { it[0] % 2 == 0 },
        PointPredicateQuery("xy", "positive y") { (it[4].toInt() and 0x80) != 0 },
    )

    private val sorts = listOf(
        Sort.of(SortField.Numeric("int_dv"), SortField.Doc()),
        Sort.of(SortField.Numeric("int_dv", reverse = true, missingValue = 1000), SortField.Doc()),
        Sort.of(SortField.DoubleField("double_dv", reverse = true), SortField.Doc()),
        Sort.of(SortField.StringField("name"), SortField.Doc()),
        Sort.of(SortField.LatLonDistance("place_dv", 10.0, 20.0), SortField.Doc()),
    )

    private fun ids(reader: IndexReader, query: Query, sort: Sort): List<String?> =
        IndexSearcher(reader).search(query, 1000, sort).scoreDocs.map { reader.storedFields().document(it.docId).get("id") }

    private fun LeafReader.values(field: String): Map<Int, Any> {
        val out = LinkedHashMap<Int, Any>()
        fun DocIdSetIterator.collect(value: () -> Any) {
            while (nextDoc() != DocIdSetIterator.NO_MORE_DOCS) out[docID()] = value()
        }
        when (assertNotNull(fieldInfos.fieldInfo(field)).docValuesType) {
            DocValuesType.NUMERIC -> assertNotNull(numericDocValues(field)).let { it.collect { it.longValue() } }
            DocValuesType.SORTED_NUMERIC -> assertNotNull(sortedNumericDocValues(field)).let { it.collect { it.longValues().toList() } }
            DocValuesType.SORTED -> assertNotNull(sortedDocValues(field)).let { it.collect { it.stringValue() } }
            DocValuesType.SORTED_SET -> assertNotNull(sortedSetDocValues(field)).let { it.collect { it.stringValues() } }
            DocValuesType.BINARY -> assertNotNull(binaryDocValues(field)).let { it.collect { it.binaryValue().toList() } }
            DocValuesType.NONE -> error("no doc values in $field")
        }
        return out
    }

    /** The values the fields of [document] should come back with. */
    private fun expectedValues(document: Document, field: String): Any? {
        val fields = document.getFields(field).ifEmpty { return null }
        return when (fields[0]) {
            is NumericDocValuesField -> (fields[0] as NumericDocValuesField).numericValue
            is DoubleDocValuesField -> (fields[0] as DoubleDocValuesField).doubleValue.toRawBits()
            is FloatDocValuesField -> (fields[0] as FloatDocValuesField).floatValue.toRawBits().toLong()
            is SortedDocValuesField -> fields[0].value
            is SortedSetDocValuesField -> fields.map { it.value }.distinct().sorted()
            is SortedNumericDocValuesField -> fields.map { (it as SortedNumericDocValuesField).numericValue }.sorted()
            is LatLonDocValuesField -> listOf((fields[0] as LatLonDocValuesField).numericValue)
            is XYDocValuesField -> listOf((fields[0] as XYDocValuesField).numericValue)
            is BinaryDocValuesField -> (fields[0] as BinaryDocValuesField).binaryValue.toList()
            else -> error("not a doc-values field: $field")
        }
    }

    private fun assertMatches(expected: List<Int>, directory: ByteArrayDirectory) {
        val memory = InMemoryIndex()
        // A merge can reorder segments, so ties are compared in the order the native index holds its documents.
        val inIndexOrder = NativeV1Index.openReader(directory).use { ids(it, MatchAllDocsQuery, Sort.of(SortField.Doc())) }.map { it!!.toInt() }
        assertEquals(expected, inIndexOrder.sorted())
        for (i in inIndexOrder) memory.addDocument(document(i))
        memory.asReader().use { memoryReader ->
            NativeV1Index.openReader(directory).use { reader ->
                assertEquals(expected.size, reader.numDocs)
                for (query in queries) {
                    val hits = ids(memoryReader, query, Sort.of(SortField.Doc())).toSet()
                    assertTrue(hits.isNotEmpty() && hits.size < expected.size, "$query should match some documents")
                    assertEquals(hits, ids(reader, query, Sort.of(SortField.Doc())).toSet(), "$query")
                }
                for (sort in sorts) {
                    assertEquals(ids(memoryReader, MatchAllDocsQuery, sort), ids(reader, MatchAllDocsQuery, sort), "$sort")
                }
                for (field in listOf("int_dv", "double_dv", "float_dv", "name", "tags", "sizes", "raw", "place_dv", "xy_dv")) {
                    var seen = 0
                    for (context in reader.leaves()) {
                        val leaf = context.reader
                        if (leaf.fieldInfos.fieldInfo(field) == null) continue
                        for ((doc, value) in leaf.values(field)) {
                            if (leaf.liveDocs?.get(doc) == false) continue
                            val id = leaf.storedFields().document(doc).get("id")!!.toInt()
                            assertEquals(expectedValues(document(id), field), value, "$field of document $id")
                            seen++
                        }
                    }
                    assertEquals(expected.count { document(it).getField(field) != null }, seen, "documents with $field")
                }
            }
        }
    }

    @Test
    fun everyPointAndDocValuesFieldReadsBackAcrossSegmentsDeletesAndMerges() {
        val directory = ByteArrayDirectory()
        val noMerges = TieredMergePolicy(maxMergeAtOnce = 100, segmentsPerTier = 100, floorSegmentDocs = 1)
        NativeV1Index.openWriter(directory, maxBufferedDocs = 60, mergePolicy = noMerges).use { writer ->
            for (i in 0 until 150) writer.addDocument(document(i))
            writer.commit()
        }
        NativeV1Index.openReader(directory).use { assertTrue(it.leaves().size > 1) }
        assertMatches((0 until 150).toList(), directory)

        val kept = (0 until 150).filter { it % 11 != 3 }
        NativeV1Index.openWriter(directory, maxBufferedDocs = 60, mergePolicy = noMerges).use { writer ->
            for (i in 0 until 150) if (i !in kept) writer.deleteDocuments("id", "$i")
            writer.commit()
            assertMatches(kept, directory)
            writer.forceMerge(1)
            writer.commit()
        }
        NativeV1Index.openReader(directory).use { assertEquals(1, it.leaves().size) }
        assertMatches(kept, directory)
    }

    @Test
    fun aFieldWhoseLastValueIsDeletedStaysReadable() {
        val directory = ByteArrayDirectory()
        val valued = document(5)
        NativeV1Index.openWriter(directory).use { writer ->
            // Deleted while still buffered, and then again by a merge.
            writer.addDocument(valued)
            writer.addDocument(Document.of(StringField("id", "kept")))
            writer.deleteDocuments("id", "5")
            writer.commit()
            writer.addDocument(valued)
            writer.addDocument(Document.of(StringField("id", "kept too")))
            writer.commit()
            writer.deleteDocuments("id", "5")
            writer.forceMerge(1)
            writer.commit()
        }
        NativeV1Index.openReader(directory).use { reader ->
            val leaf = reader.leaves().single().reader
            assertEquals(2, reader.maxDoc)
            for (field in valued.fields.map { it.name }.distinct()) {
                if (leaf.fieldInfos.fieldInfo(field)!!.docValuesType != DocValuesType.NONE) assertEquals(emptyMap(), leaf.values(field), field)
            }
            for (query in queries) assertEquals(0, IndexSearcher(reader).search(query, 10).totalHits, "$query")
        }
    }

    @Test
    fun aTextOnlySegmentHasNoPointOrDocValuesSections() {
        val directory = ByteArrayDirectory()
        NativeV1Index.openWriter(directory).use { writer ->
            writer.addDocument(Document.of(TextField("body", "text")))
            writer.commit()
        }
        KsegReader.open(directory, "_0.kseg").use { kseg ->
            assertFalse(kseg.sections.keys.any { it.substringAfterLast('.').let { ext -> ext.startsWith("kd") || ext.startsWith("dv") } })
        }
    }

    @Test
    fun aFieldTheIndexCannotHoldIsRefusedAndTheDocumentNotAdded() {
        val directory = ByteArrayDirectory()
        fun refused(vararg fields: Field) {
            NativeV1Index.openWriter(directory).use { writer ->
                val before = writer.numDocs()
                assertFailsWith<IllegalArgumentException> { writer.addDocument(Document.of(StringField("id", "refused"), *fields)) }
                assertEquals(before, writer.numDocs())
            }
        }
        refused(NumericDocValuesField("n", 1), NumericDocValuesField("n", 2))
        refused(NumericDocValuesField("n", 1), SortedNumericDocValuesField("n", 2))
        refused(IntPointField("p", 1), LongPointField("p", 2))
        refused(SortedDocValuesField("s", "x".repeat(32767)))
        refused(PackedPointField("p", ByteArray(9), 1))
        refused(PackedPointField("p", ByteArray(17), 17))

        NativeV1Index.openWriter(directory).use { writer ->
            writer.addDocument(Document.of(NumericDocValuesField("n", 1), IntPointField("p", 1), KnnFloatVectorField("v", floatArrayOf(1f, 2f))))
            assertFailsWith<IllegalArgumentException> { writer.addDocument(Document.of(SortedDocValuesField("n", "a"))) }
            writer.commit()
        }
        // The same limits hold against segments already on disk.
        refused(SortedDocValuesField("n", "a"))
        refused(LongPointField("p", 1))
        refused(KnnFloatVectorField("v", floatArrayOf(1f)))
        NativeV1Index.openWriter(directory).use { writer ->
            writer.addDocument(Document.of(NumericDocValuesField("n", 2), IntPointField("p", 2)))
            writer.forceMerge(1)
            writer.commit()
        }
        NativeV1Index.openReader(directory).use { assertEquals(2, IndexSearcher(it).search(LongRangeQuery("p", 1, 2), 10).totalHits) }
    }

    @Test
    fun theCodecRefusesFieldsItIsGivenNoValuesFor() {
        fun data(info: FieldInfo) = SegmentWriteData(
            segmentInfo = SegmentInfo(name = "_0", id = ByteArray(16), maxDoc = 1, codecName = KuceneNativeV1Codec.CODEC_NAME),
            fieldInfos = FieldInfos(listOf(info)),
            termsByField = emptyMap(),
            normsByField = emptyMap(),
            storedDocuments = listOf(StoredDocument()),
        )
        val directory = ByteArrayDirectory()
        val codec = KuceneNativeV1Codec()
        val declared = listOf(
            FieldInfo("f", 0, storeTermVector = true),
            FieldInfo("f", 0, docValuesType = DocValuesType.NUMERIC),
            FieldInfo("f", 0, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 4),
        )
        for (info in declared) assertFailsWith<IllegalArgumentException> { codec.writeSegment(directory, data(info)) }
        val values = NativeSegmentValues(docValues = mapOf("f" to DocValuesField.Numeric(intArrayOf(0), longArrayOf(1))))
        assertFailsWith<IllegalArgumentException> { codec.writeNativeSegment(directory, data(FieldInfo("f", 0)), values) }
        assertEquals(emptyList(), directory.listAll().toList())
    }

    @Test
    fun aSegmentMissingItsDeclaredSectionsIsRefused() {
        for (missing in listOf(".kdd", ".dvd")) {
            val directory = ByteArrayDirectory()
            NativeV1Index.openWriter(directory).use { writer ->
                writer.addDocument(document(1))
                writer.commit()
            }
            val damaged = ByteArrayDirectory()
            KsegReader.open(directory, "_0.kseg").use { kseg ->
                KsegWriter(damaged, "_0.kseg", kseg.header.segmentId, kseg.header.maxDoc).use { out ->
                    for (name in kseg.sections.keys.filterNot { it.endsWith(missing) }) {
                        kseg.openSection(name).use { section ->
                            val bytes = ByteArray(section.length.toInt()).also { section.readBytes(it, 0, it.size) }
                            out.writeSectionBytes(name, bytes)
                        }
                    }
                }
            }
            val commit = directory.toByteArray("segments_1")
            damaged.createOutput("segments_1").use { it.writeBytes(commit, 0, commit.size) }
            assertFailsWith<CorruptIndexException>(missing) { NativeV1Index.openReader(damaged) }
        }
    }

    @Test
    fun anIndexFromBeforeTheseSectionsIsReadAndMergedWithNewSegments() {
        val directory = Kucene010Index.open()
        NativeV1Index.openReader(directory).use { reader ->
            val leaf = reader.leaves().single().reader
            assertEquals(1, IndexSearcher(reader).search(TermQuery("body", "second"), 10).totalHits)
            assertContentEquals(floatArrayOf(1f, 2f), assertNotNull(leaf.floatVectorValues("v")).vectorValue(0))
            assertNull(leaf.numericDocValues("body"))
            assertNull(leaf.pointValues("body"))
            assertFalse(leaf.visitPoints("body") { _, _ -> })
        }
        NativeV1Index.openWriter(directory).use { writer ->
            writer.addDocument(Document.of(StringField("id", "c"), IntPointField("n", 3), NumericDocValuesField("n", 3)))
            writer.forceMerge(1)
            writer.commit()
        }
        NativeV1Index.openReader(directory).use { reader ->
            val searcher = IndexSearcher(reader)
            assertEquals(1, reader.leaves().size)
            assertEquals(3, reader.numDocs)
            assertEquals(1, searcher.search(TermQuery("body", "second"), 10).totalHits)
            val hit = searcher.search(LongRangeQuery("n", 3, 3), 10).scoreDocs.single()
            assertEquals("c", reader.storedFields().document(hit.docId).get("id"))
        }
    }
}
