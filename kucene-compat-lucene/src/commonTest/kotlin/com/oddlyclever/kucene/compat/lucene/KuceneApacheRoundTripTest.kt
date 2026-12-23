package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** Round trips through every format on every target, so native and web builds exercise the encoders too. */
class KuceneApacheRoundTripTest {
    private val segment = SegmentInfo(
        name = "_0", id = ByteArray(16) { it.toByte() }, version = LuceneVersion.LUCENE_10_6_0,
        minVersion = LuceneVersion.LUCENE_10_6_0, maxDoc = 300, isCompoundFile = false,
        attributes = mapOf(Lucene90StoredFieldsFormat.MODE_KEY to Lucene90StoredFieldsFormat.BEST_SPEED),
        codecName = "Lucene104",
    )

    @Test
    fun lz4RoundTrips() {
        val data = "kotlin multiplatform search ".repeat(500).encodeToByteArray() + Random(1).nextBytes(3000)
        val out = ByteArrayDataOutput()
        LZ4.compress(data, 0, data.size, out)
        val decoded = ByteArray(data.size)
        LZ4.decompress(ByteArrayDataInput(out.toByteArray()), data.size, decoded, 0)
        assertContentEquals(data, decoded)
    }

    @Test
    fun deflateRoundTrips() {
        val dictionary = "search index segment ".repeat(30).encodeToByteArray()
        val data = "kotlin multiplatform search index ".repeat(2000).encodeToByteArray() + Random(2).nextBytes(40_000)
        for (dict in listOf(ByteArray(0), dictionary)) {
            val compressed = Deflate.deflate(data, dictionary = dict)
            assertContentEquals(data, Deflate.inflate(compressed, dictionary = dict))
        }
    }

    @Test
    fun bestCompressionStoredFieldsRoundTrip() {
        val dir = ByteArrayDirectory()
        val high = segment.copy(maxDoc = 5000, attributes = mapOf(Lucene90StoredFieldsFormat.MODE_KEY to Lucene90StoredFieldsFormat.BEST_COMPRESSION))
        val docs = List(5000) { listOf(StoredFieldValue(0, StoredValue.Text("doc $it " + "lorem ipsum ".repeat(it % 13))), StoredFieldValue(1, StoredValue.LongValue(it * 7L))) }
        Lucene90StoredFieldsFormat.write(dir, high, docs, mode = Lucene90StoredFieldsFormat.BEST_COMPRESSION)
        Lucene90StoredFieldsFormat.open(dir, high).use { reader ->
            for (d in listOf(0, 1234, 4096, 4999)) assertEquals(docs[d], reader.document(d))
        }
    }

    @Test
    fun scalarQuantizedVectorsRoundTrip() {
        val random = Random(4)
        val vectors = List(40) { FloatArray(19) { f32(random.nextFloat() - 0.5f) } }
        val field = FieldVectors(2, VectorEncoding.Float32, VectorSimilarityFunction.Cosine, 19, IntArray(40) { it * 2 }, floatVectors = vectors)
        val seg = segment.copy(maxDoc = 80)
        for (encoding in ScalarEncoding.entries) {
            val dir = ByteArrayDirectory()
            Lucene104ScalarQuantizedVectorsFormat.write(dir, seg, listOf(field), "sq", encoding)
            val read = Lucene104ScalarQuantizedVectorsFormat.read(dir, seg, "sq").getValue(2)
            assertEquals(encoding, read.encoding)
            assertContentEquals(field.docs, read.docs)
            val quantizer = OptimizedScalarQuantizer(VectorSimilarityFunction.Cosine)
            for (ord in listOf(0, 17, 39)) {
                val v = vectors[ord]
                val norm = f32(kotlin.math.sqrt(OptimizedScalarQuantizer.dotProduct(v, v).toDouble()))
                val expected = ByteArray(encoding.discreteDimensions(19))
                val c = quantizer.scalarQuantize(FloatArray(19) { f32(v[it] / norm) }, expected, encoding.bits, read.centroid)
                assertContentEquals(expected, read.quantized[ord], "$encoding ord $ord")
                assertEquals(c, read.corrections[ord])
            }
        }
    }

    @Test
    fun docValuesRoundTrip() {
        val seg = segment.copy(maxDoc = 20_000)
        val random = Random(9)
        val infos = FieldInfos(listOf(
            FieldInfo("n", 0, docValuesType = DocValuesType.Numeric, docValuesSkipIndex = DocValuesSkipIndexType.Range),
            FieldInfo("blk", 1, docValuesType = DocValuesType.Numeric),
            FieldInfo("b", 2, docValuesType = DocValuesType.Binary),
            FieldInfo("s", 3, docValuesType = DocValuesType.Sorted),
            FieldInfo("ss", 4, docValuesType = DocValuesType.SortedSet, docValuesSkipIndex = DocValuesSkipIndexType.Range),
            FieldInfo("sn", 5, docValuesType = DocValuesType.SortedNumeric),
        ))
        val all = IntArray(20_000) { it }
        val sparse = IntArray(6_000) { it * 3 }
        val fields = listOf(
            DocValuesField.Numeric(sparse, LongArray(6_000) { random.nextLong(-50, 50) * 7 }),
            DocValuesField.Numeric(all, LongArray(20_000) { if (it < 16_384) (it % 3).toLong() else random.nextLong() }),
            DocValuesField.Binary(sparse, List(6_000) { "v$it".repeat(it % 3 + 1).encodeToByteArray() }),
            DocValuesField.Sorted(all, List(20_000) { "term${it % 2_500}".encodeToByteArray() }),
            DocValuesField.SortedSet(sparse, List(6_000) { listOf("x${it % 90}".encodeToByteArray(), "y${it % 11}".encodeToByteArray()) }),
            DocValuesField.SortedNumeric(sparse, List(6_000) { longArrayOf(it.toLong(), (it % 4).toLong()) }),
        )
        val dir = ByteArrayDirectory()
        Lucene90DocValuesFormat.write(dir, seg, fields.mapIndexed { i, f -> infos.byNumber(i)!! to f })
        val read = Lucene90DocValuesFormat.read(dir, seg, infos)
        for ((i, f) in fields.withIndex()) {
            val r = read.getValue(i)
            assertContentEquals(f.docs, r.docs, "field $i docs")
            when (f) {
                is DocValuesField.Numeric -> assertContentEquals(f.values, (r as DocValuesField.Numeric).values)
                is DocValuesField.Binary -> assertEquals(f.values.map { it.toList() }, (r as DocValuesField.Binary).values.map { it.toList() })
                is DocValuesField.Sorted -> assertEquals(f.values.map { it.toList() }, (r as DocValuesField.Sorted).values.map { it.toList() })
                is DocValuesField.SortedSet -> assertEquals(f.values.map { d -> d.map { it.toList() } }, (r as DocValuesField.SortedSet).values.map { d -> d.map { it.toList() } })
                is DocValuesField.SortedNumeric -> assertEquals(f.values.map { it.toList() }, (r as DocValuesField.SortedNumeric).values.map { it.toList() })
            }
        }
    }

    @Test
    fun segmentFilesRoundTrip() {
        val dir = ByteArrayDirectory()
        val fields = FieldInfos(listOf(FieldInfo("body", 0, indexOptions = IndexOptions.DocsAndFreqsAndPositions), FieldInfo("id", 1, indexOptions = IndexOptions.Docs, omitNorms = true)))
        Lucene94FieldInfosFormat.write(dir, segment, fields, Lucene94FieldInfosFormat.FORMAT_DOCVALUE_SKIPPER)
        assertEquals(fields.toList(), Lucene94FieldInfosFormat.read(dir, segment).toList())

        val norms = mapOf(0 to FieldNorms(IntArray(150) { it * 2 }, LongArray(150) { (it % 9).toLong() }))
        Lucene90NormsFormat.write(dir, segment, norms)
        val readNorms = Lucene90NormsFormat.read(dir, segment).getValue(0)
        assertContentEquals(norms.getValue(0).docs, readNorms.docs)
        assertContentEquals(norms.getValue(0).values, readNorms.values)

        val docs = List(300) { listOf(StoredFieldValue(0, StoredValue.Text("doc $it")), StoredFieldValue(1, StoredValue.LongValue(it * 1000L))) }
        Lucene90StoredFieldsFormat.write(dir, segment, docs)
        Lucene90StoredFieldsFormat.open(dir, segment).use { reader ->
            for (d in listOf(0, 150, 299)) assertEquals(docs[d], reader.document(d))
        }

        val live = LiveDocs(300).apply { delete(7); delete(299) }
        Lucene90LiveDocsFormat.write(dir, segment, live, 1)
        val sort = listOf(
            IndexSortField.Basic("id", SortType.Float, true, SortMissingValue.FloatValue(-0.5f)),
            IndexSortField.SortedSet("tags", selector = SortedSetSelector.MiddleMin, missing = SortMissingValue.StringFirst),
        )
        val commit = SegmentCommitInfo(segment.copy(files = setOf("_0.si", "_0.fnm"), indexSort = sort), delCount = 2, delGen = 1)
        assertEquals(2, Lucene90LiveDocsFormat.read(dir, commit).deletedCount)

        Lucene99SegmentInfoFormat.write(dir, commit.info)
        val infos = SegmentInfos(10).apply { segments += commit }
        infos.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)
        val reread = SegmentInfos.readLatestCommit(dir, { d, _, name, id -> Lucene99SegmentInfoFormat.read(d, name, id) })
        assertEquals(1, reread.segments.size)
        assertEquals(2, reread.segments[0].delCount)
        assertEquals("Lucene104", reread.segments[0].info.codecName)
        assertEquals(sort, reread.segments[0].info.indexSort)
    }

    @Test
    fun trieRoundTrips() {
        val entries = listOf("a", "ab", "abc", "b", "bcd", "zz").map { it.encodeToByteArray() to TrieOutput(it.length * 100L, it.length % 2 == 0) }
        val dir = ByteArrayDirectory()
        val meta = ByteArrayDataOutput()
        dir.createOutput("t").use { TrieWriter.save(null, entries, meta, it) }
        val m = ByteArrayDataInput(meta.toByteArray())
        val start = m.readVLong()
        val root = m.readVLong()
        val end = m.readVLong()
        dir.openInput("t").use { input ->
            val reader = TrieReader(input.slice("trie", start, end - start), root)
            for ((k, v) in entries) assertEquals(v.fp, reader.find(k)!!.outputFp)
        }
    }
}
