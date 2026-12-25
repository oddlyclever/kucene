package com.oddlyclever.kucene.nativeformat.v1

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.KnnByteVectorField
import com.oddlyclever.kucene.KnnByteVectorQuery
import com.oddlyclever.kucene.KnnFloatVectorField
import com.oddlyclever.kucene.KnnFloatVectorQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.compat.lucene.FieldInfos as ApacheFieldInfos
import com.oddlyclever.kucene.compat.lucene.SegmentInfo as ApacheSegmentInfo
import com.oddlyclever.kucene.nativeformat.KsegReader
import com.oddlyclever.kucene.nativeformat.KsegSectionSink
import com.oddlyclever.kucene.nativeformat.NativeVectorSectionCodec
import com.oddlyclever.kucene.nativeformat.TieredMergePolicy
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.ByteArraySyncFileHandle
import com.oddlyclever.kucene.store.SyncFileContainerDirectory
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NativeV1EndToEndTest {
    @Test
    fun indexWriterSearchBm25ParityAndSingleFileLayout() {
        val corpus = listOf(
            Document.of(
                StringField("id", "doc_00", stored = true),
                TextField("body", "kotlin multiplatform search engine core", stored = true),
                StoredField("tag", "core"),
            ),
            Document.of(
                StringField("id", "doc_01", stored = true),
                TextField("body", "kotlin native single file segment container", stored = true),
                StoredField("tag", "native"),
            ),
            Document.of(
                StringField("id", "doc_02", stored = true),
                TextField("body", "full text search engine with prefix trie and packed postings", stored = true),
                StoredField("tag", "search"),
            ),
            Document.of(
                StringField("id", "doc_03", stored = true),
                TextField("body", "kotlin search engine search engine ranked scoring", stored = true),
                StoredField("tag", "ranking"),
            ),
        )

        val mem = InMemoryIndex()
        val dir = ByteArrayDirectory()
        NativeV1Index.openWriter(dir, maxBufferedDocs = 10).use { writer ->
            for (doc in corpus) {
                mem.addDocument(doc)
                writer.addDocument(doc)
            }
            writer.commit(mapOf("commit_tag" to "initial"))
        }

        // Only segments_1 and _0.kseg exist (plus segments.gen if written); no sidecar files.
        val committedFiles = dir.listAll()
        assertTrue("_0.kseg" in committedFiles)
        assertTrue("segments_1" in committedFiles)
        assertFalse(committedFiles.any { it.endsWith(".si") || it.endsWith(".tim") || it.endsWith(".doc") || it.endsWith(".cfs") })

        // Text-only segment omits all vector sections.
        KsegReader.open(dir, "_0.kseg").use { kseg ->
            assertFalse(kseg.sections.keys.any { it.endsWith(".vemf") || it.endsWith(".vec") || it.endsWith(".vex") })
        }

        mem.asReader().use { memReader ->
            NativeV1Index.openReader(dir).use { nativeReader ->
                assertEquals(1L, nativeReader.generation)
                assertEquals(mapOf("commit_tag" to "initial"), nativeReader.userData)
                assertEquals(corpus.size, nativeReader.numDocs)

                val memSearcher = IndexSearcher(memReader)
                val nativeSearcher = IndexSearcher(nativeReader)

                val queries = listOf(
                    TermQuery("body", "kotlin"),
                    TermQuery("body", "engine"),
                    PhraseQuery("body", listOf("search", "engine")),
                    BooleanQuery.of(
                        BooleanClause(TermQuery("body", "kotlin"), Occur.Must),
                        BooleanClause(TermQuery("body", "engine"), Occur.Should),
                    ),
                    PrefixQuery("body", "multi"),
                    WildcardQuery("body", "seg*t"),
                    TermRangeQuery("id", "doc_01", "doc_02"),
                )

                for (q in queries) {
                    val expected = memSearcher.search(q, 10)
                    val actual = nativeSearcher.search(q, 10)
                    assertEquals(expected.totalHits, actual.totalHits, "totalHits mismatch for $q")
                    assertEquals(expected.scoreDocs.size, actual.scoreDocs.size, "count mismatch for $q")
                    for (i in expected.scoreDocs.indices) {
                        assertEquals(expected.scoreDocs[i].docId, actual.scoreDocs[i].docId, "doc mismatch for $q")
                        assertTrue(
                            abs(expected.scoreDocs[i].score - actual.scoreDocs[i].score) < 1e-5,
                            "score mismatch for $q: expected=${expected.scoreDocs[i].score}, actual=${actual.scoreDocs[i].score}",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun flushDeleteUpdateGenerationalLivAndTieredMerge() {
        val dir = ByteArrayDirectory()
        val policy = TieredMergePolicy(maxMergeAtOnce = 4, segmentsPerTier = 3, floorSegmentDocs = 5)
        NativeV1Index.openWriter(dir, maxBufferedDocs = 4, mergePolicy = policy).use { writer ->
            // Add 24 docs -> triggers multiple 4-doc flushes and automatic tiered merge on commit.
            for (i in 0 until 24) {
                writer.addDocument(
                    Document.of(
                        StringField("id", "doc_${i.toString().padStart(2, '0')}", stored = true),
                        TextField("body", "segment doc number $i alpha", stored = true),
                    ),
                    vectors = if (i % 6 == 0) mapOf("emb" to floatArrayOf(i.toFloat(), 1f, 0f, 0f)) else emptyMap(),
                    vectorSimilarity = mapOf("emb" to VectorSimilarityKind.COSINE),
                )
            }
            val gen1 = writer.commit()
            assertEquals(1L, gen1)
            assertTrue(writer.flushedSegmentCount() <= 4, "Expected TieredMergePolicy to cap segments: ${writer.flushedSegmentCount()}")
            assertEquals(24, writer.numDocs())

            // Update one doc and delete several docs -> writes generational .liv on commit.
            writer.updateDocument(
                "id",
                "doc_06",
                Document.of(
                    StringField("id", "doc_06", stored = true),
                    TextField("body", "updated payload omega", stored = true),
                ),
                vectors = mapOf("emb" to floatArrayOf(99f, 1f, 0f, 0f)),
            )
            writer.deleteDocuments("id", "doc_00")
            writer.deleteDocuments("id", "doc_12")
            writer.commit()
            assertEquals(22, writer.numDocs())
            assertTrue(dir.listAll().any { it.endsWith(".liv") }, "Expected generational .liv file after deletes")
        }

        NativeV1Index.openReader(dir).use { reader ->
            val searcher = IndexSearcher(reader)
            assertEquals(22, reader.numDocs)
            assertEquals(0, searcher.search(TermQuery("id", "doc_00"), 10).totalHits)
            assertEquals(0, searcher.search(TermQuery("id", "doc_12"), 10).totalHits)
            val updated = searcher.search(TermQuery("body", "omega"), 10)
            assertEquals(1, updated.totalHits)
            assertEquals("doc_06", reader.storedFields().document(updated.scoreDocs.single().docId).get("id"))
        }

        // Reopen writer, forceMerge(1) to reclaim deletes and old .liv/.kseg files.
        NativeV1Index.openWriter(dir, maxBufferedDocs = 4, mergePolicy = policy).use { writer ->
            writer.forceMerge(1)
            writer.commit()
        }

        val afterForceMerge = dir.listAll()
        val ksegFiles = afterForceMerge.filter { it.endsWith(".kseg") }
        assertEquals(1, ksegFiles.size, "Expected single .kseg after forceMerge(1): $afterForceMerge")
        assertFalse(afterForceMerge.any { it.endsWith(".liv") }, "Expected no .liv files after forceMerge(1): $afterForceMerge")

        NativeV1Index.openReader(dir).use { reader ->
            assertEquals(22, reader.numDocs)
            assertEquals(22, reader.maxDoc)
            val leaf = reader.leaves().single().reader
            val vecs = leaf.floatVectorValues("emb")
            assertNotNull(vecs)
            // Originally docs 0, 6, 12, 18 had vectors; 0 and 12 were deleted, 6 was updated, 18 survived -> 2 live vectors.
            assertEquals(2, vecs.size())
            val vectorById = (0 until vecs.size()).associate { ord ->
                val docId = vecs.ordToDoc(ord)
                reader.storedFields().document(docId).get("id") to vecs.vectorValue(ord)
            }
            assertContentEquals(floatArrayOf(99f, 1f, 0f, 0f), vectorById["doc_06"])
            assertContentEquals(floatArrayOf(18f, 1f, 0f, 0f), vectorById["doc_18"])
        }
    }

    @Test
    fun crashSafePendingCommitRollbackAndOpfsContainerDurability() {
        val handle = ByteArraySyncFileHandle()
        val opfsDir = SyncFileContainerDirectory(handle)

        // Commit 1
        NativeV1Index.openWriter(opfsDir, maxBufferedDocs = 2).use { writer ->
            writer.addDocument(Document.of(StringField("id", "1"), TextField("body", "first committed doc")))
            writer.commit(mapOf("step" to "1"))
        }

        // Start Commit 2 with prepareCommit() ONLY (simulate crash before finishCommit()).
        val writerCrash = NativeV1Index.openWriter(opfsDir, maxBufferedDocs = 2)
        writerCrash.addDocument(Document.of(StringField("id", "2"), TextField("body", "uncommitted crash doc")))
        writerCrash.prepareCommit(mapOf("step" to "2"))

        // Reader opening directory sees only Commit 1 despite pending_segments_2 existing.
        assertTrue(opfsDir.listAll().any { it.startsWith("pending_segments_") })
        NativeV1Index.openReader(opfsDir).use { r ->
            assertEquals(1L, r.generation)
            assertEquals(1, r.numDocs)
            assertEquals(0, IndexSearcher(r).search(TermQuery("id", "2"), 10).totalHits)
        }

        // Rollback removes pending_segments_2 and uncommitted .kseg; close releases lock cleanly.
        writerCrash.rollback()
        writerCrash.close()
        assertFalse(opfsDir.listAll().any { it.startsWith("pending_segments_") })

        // Reopen persisted SyncFileContainerDirectory from the same handle (simulates worker restart), commit doc 2.
        val reopenedOpfs = SyncFileContainerDirectory(handle)
        NativeV1Index.openWriter(reopenedOpfs, maxBufferedDocs = 2).use { writer ->
            writer.addDocument(Document.of(StringField("id", "2"), TextField("body", "durably committed doc")))
            val gen = writer.commit(mapOf("step" to "2"))
            assertEquals(2L, gen)
        }

        val finalOpfs = SyncFileContainerDirectory(handle)
        NativeV1Index.openReader(finalOpfs).use { r ->
            assertEquals(2L, r.generation)
            assertEquals(2, r.numDocs)
            val hits = IndexSearcher(r).search(TermQuery("body", "durably"), 10)
            assertEquals(1, hits.totalHits)
        }
    }

    @Test
    fun vectorFieldsOfADocumentAreIndexedAndSurviveAMerge() {
        val dir = ByteArrayDirectory()
        NativeV1Index.openWriter(dir, maxBufferedDocs = 2).use { writer ->
            for (i in 0 until 5) {
                writer.addDocument(
                    Document.of(
                        StringField("id", "$i"),
                        KnnFloatVectorField("floats", floatArrayOf(i.toFloat(), 1f), VectorSimilarityKind.EUCLIDEAN),
                        KnnByteVectorField("bytes", byteArrayOf((i * 50 - 100).toByte(), -128, 127), VectorSimilarityKind.EUCLIDEAN),
                    ),
                )
            }
            writer.commit()
            writer.forceMerge(1)
            writer.commit()
        }
        NativeV1Index.openReader(dir).use { reader ->
            val leaf = reader.leaves().single().reader
            assertEquals(VectorSimilarityKind.EUCLIDEAN, leaf.fieldInfos.fieldInfo("floats")?.vectorSimilarity)
            assertNull(leaf.byteVectorValues("floats"))
            val floats = assertNotNull(leaf.floatVectorValues("floats"))
            val bytes = assertNotNull(leaf.byteVectorValues("bytes"))
            assertEquals(5, floats.size())
            assertEquals(5, bytes.size())
            for (ord in 0 until 5) {
                val i = leaf.storedFields().document(floats.ordToDoc(ord)).get("id")!!.toInt()
                assertContentEquals(floatArrayOf(i.toFloat(), 1f), floats.vectorValue(ord))
                assertContentEquals(byteArrayOf((i * 50 - 100).toByte(), -128, 127), bytes.vectorValue(ord))
            }
            val searcher = IndexSearcher(reader)
            val byFloat = searcher.search(KnnFloatVectorQuery("floats", floatArrayOf(3f, 1f), 1), 1)
            assertEquals("3", reader.storedFields().document(byFloat.scoreDocs.single().docId).get("id"))
            val byByte = searcher.search(KnnByteVectorQuery("bytes", byteArrayOf(100, -128, 127), 1), 1)
            assertEquals("4", reader.storedFields().document(byByte.scoreDocs.single().docId).get("id"))
        }
    }

    @Test
    fun aDocumentWithAnInvalidVectorIsNotAdded() {
        NativeV1Index.openWriter(ByteArrayDirectory()).use { writer ->
            writer.addDocument(Document.of(KnnFloatVectorField("v", floatArrayOf(1f, 2f))))
            assertFailsWith<IllegalArgumentException> { writer.addDocument(Document.of(KnnFloatVectorField("v", floatArrayOf(1f)))) }
            assertFailsWith<IllegalArgumentException> { writer.addDocument(Document.of(KnnByteVectorField("v", byteArrayOf(1, 2)))) }
            assertFailsWith<IllegalArgumentException> {
                writer.addDocument(Document.of(KnnFloatVectorField("v", floatArrayOf(1f, 2f))), vectors = mapOf("v" to floatArrayOf(1f, 2f)))
            }
            assertEquals(1, writer.numDocs())
        }
    }

    @Test
    fun pluggableVectorSectionCodecIntegration() {
        val customCodec = object : NativeVectorSectionCodec {
            override val name: String = "CustomTinyVec"

            override fun writeVectors(
                segment: ApacheSegmentInfo,
                fieldInfos: ApacheFieldInfos,
                vectorsByField: Map<String, List<Pair<Int, FloatArray>>>,
                sectionSink: KsegSectionSink,
            ) {
                for ((fieldName, pairs) in vectorsByField) {
                    val secName = "${segment.name}_custom_vec_$fieldName"
                    sectionSink.writeSection(secName) { out ->
                        out.writeVInt(pairs[0].second.size)
                        out.writeVInt(pairs.size)
                        for ((docId, vec) in pairs) {
                            out.writeVInt(docId)
                            for (v in vec) out.writeInt(v.toRawBits())
                        }
                    }
                }
            }

            override fun openVectors(
                segment: ApacheSegmentInfo,
                fieldInfos: ApacheFieldInfos,
                ksegReader: KsegReader,
            ): Map<String, FloatVectorValues> {
                val result = LinkedHashMap<String, FloatVectorValues>()
                for (fi in fieldInfos) {
                    val sec = "${segment.name}_custom_vec_${fi.name}"
                    if (sec !in ksegReader.sections) continue
                    ksegReader.openSection(sec).use { inp ->
                        val buf = ByteArray(inp.length.toInt())
                        inp.readBytes(buf, 0, buf.size)
                        val din = ByteArrayDataInput(buf)
                        val dim = din.readVInt()
                        val count = din.readVInt()
                        val docs = IntArray(count)
                        val vecs = Array(count) { FloatArray(dim) }
                        for (i in 0 until count) {
                            docs[i] = din.readVInt()
                            for (d in 0 until dim) vecs[i][d] = Float.fromBits(din.readInt())
                        }
                        result[fi.name] = object : FloatVectorValues() {
                            override fun dimension(): Int = dim
                            override fun size(): Int = count
                            override fun vectorValue(ord: Int): FloatArray = vecs[ord]
                            override fun ordToDoc(ord: Int): Int = docs[ord]
                        }
                    }
                }
                return result
            }
        }

        val dir = ByteArrayDirectory()
        NativeV1Index.openWriter(dir, vectorCodec = customCodec).use { w ->
            w.addDocument(Document.of(StringField("id", "a")), vectors = mapOf("v" to floatArrayOf(0.25f, 0.75f)))
            w.addDocument(Document.of(StringField("id", "b")))
            w.commit()
        }

        NativeV1Index.openReader(dir, vectorCodec = customCodec).use { r ->
            val leaf = r.leaves().single().reader
            assertNull(leaf.floatVectorValues("missing"))
            val fvv = leaf.floatVectorValues("v")
            assertNotNull(fvv)
            assertEquals(1, fvv.size())
            assertEquals(2, fvv.dimension())
            assertEquals(0, fvv.ordToDoc(0))
            assertContentEquals(floatArrayOf(0.25f, 0.75f), fvv.vectorValue(0))
        }
    }
}
