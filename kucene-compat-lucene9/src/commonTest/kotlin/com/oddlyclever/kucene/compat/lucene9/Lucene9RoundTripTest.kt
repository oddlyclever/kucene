package com.oddlyclever.kucene.compat.lucene9

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.compat.lucene.FieldVectors
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.SegmentInfo as ApacheSegmentInfo
import com.oddlyclever.kucene.compat.lucene.VectorEncoding as ApacheVectorEncoding
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction as ApacheVectorSimilarity
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SegmentTermPosting
import com.oddlyclever.kucene.store.index.SegmentWriteData
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Lucene9RoundTripTest {
    @Test
    fun forUtil128AllBitWidthsRoundTrip() {
        val primitiveSizes = listOf(8, 16, 32)
        for (prim in primitiveSizes) {
            for (bpv in 1..prim) {
                val mask = if (bpv == 32) 0xFFFFFFFFL else (1L shl bpv) - 1L
                val inputValues = LongArray(BLOCK_SIZE) { i ->
                    ((i.toLong() * 0x9E3779B9L + bpv.toLong() * 17L) and mask)
                }
                val out = BufferDataOutput()
                ForUtil128.encode(inputValues, bpv, prim, out)
                assertEquals(ForUtil128.numBytes(bpv), out.size, "byte size mismatch prim=$prim bpv=$bpv")

                val decoded = LongArray(BLOCK_SIZE)
                val dataIn = ByteArrayDataInput(out.buffer, 0, out.size)
                ForUtil128.decode(bpv, prim, dataIn, decoded)
                assertEquals(out.size, dataIn.position, "consumed bytes mismatch prim=$prim bpv=$bpv")
                assertContentEquals(inputValues, decoded, "decoded mismatch prim=$prim bpv=$bpv")
            }
        }
    }

    @Test
    fun forDeltaAndPForRoundTrip() {
        // All-1s block
        val ones = LongArray(BLOCK_SIZE) { 1L }
        val deltaOut = BufferDataOutput()
        ForDeltaUtil912.encodeDeltas(ones, deltaOut)
        assertEquals(1, deltaOut.size)
        val decodedOnes = LongArray(BLOCK_SIZE)
        ForDeltaUtil912.decodeAndPrefixSum(ByteArrayDataInput(deltaOut.buffer, 0, deltaOut.size), 100L, decodedOnes)
        assertContentEquals(LongArray(BLOCK_SIZE) { 101L + it }, decodedOnes)

        // Variable deltas across all 9.12 primitive tiers (<=4, <=11, >11)
        for (shift in listOf(2, 7, 15, 25)) {
            val deltas = LongArray(BLOCK_SIZE) { i -> 1L + ((i.toLong() * 13L) and ((1L shl shift) - 1L)) }
            val out = BufferDataOutput()
            ForDeltaUtil912.encodeDeltas(deltas, out)
            val decoded = LongArray(BLOCK_SIZE)
            ForDeltaUtil912.decodeAndPrefixSum(ByteArrayDataInput(out.buffer, 0, out.size), 42L, decoded)
            var expected = 42L
            for (i in 0 until BLOCK_SIZE) {
                expected += deltas[i]
                assertEquals(expected, decoded[i], "delta prefix mismatch shift=$shift idx=$i")
            }
        }

        // PFor all equal
        val eqOut = BufferDataOutput()
        val equalVals = LongArray(BLOCK_SIZE) { 7L }
        PForUtil912.encode(equalVals, eqOut)
        val eqDecoded = LongArray(BLOCK_SIZE)
        PForUtil912.decode(ByteArrayDataInput(eqOut.buffer, 0, eqOut.size), eqDecoded)
        assertContentEquals(equalVals, eqDecoded)

        // PFor with 5 exceptions needing patch bytes
        val patched = LongArray(BLOCK_SIZE) { i -> (i % 5 + 1).toLong() }
        patched[3] = 900L
        patched[19] = 1020L
        patched[55] = 750L
        patched[99] = 888L
        patched[120] = 600L
        val pOut = BufferDataOutput()
        PForUtil912.encode(patched, pOut)
        val pDecoded = LongArray(BLOCK_SIZE)
        PForUtil912.decode(ByteArrayDataInput(pOut.buffer, 0, pOut.size), pDecoded)
        assertContentEquals(patched, pDecoded)

        // GroupVInt tails (0..13)
        for (len in 0..13) {
            val gvVals = LongArray(len) { i -> ((i + 1).toLong() * 0x010203L) and 0x7FFFFFFFL }
            val gvOut = BufferDataOutput()
            GroupVInt9.writeGroupVInts(gvOut, gvVals, len)
            val gvDec = LongArray(len)
            GroupVInt9.readGroupVInts(ByteArrayDataInput(gvOut.buffer, 0, gvOut.size), gvDec, len)
            assertContentEquals(gvVals, gvDec)
        }
    }

    @Test
    fun lowercaseAsciiCompressionRoundTrip() {
        val sample = "alpha_beta.gamma-delta_epsilon_zeta_eta_theta_iota_kappa".encodeToByteArray()
        val out = BufferDataOutput()
        assertTrue(LowercaseAsciiCompression.compress(sample, sample.size, out))
        assertTrue(out.size < sample.size)
        val decoded = ByteArray(sample.size)
        LowercaseAsciiCompression.decompress(ByteArrayDataInput(out.buffer, 0, out.size), decoded, sample.size)
        assertContentEquals(sample, decoded)

        // With scattered uppercase / punctuation exceptions (> 255 gap too)
        val longText = buildString {
            append("a".repeat(260))
            append("Z!")
            append("b".repeat(270))
            append("Q")
            append("c".repeat(40))
        }.encodeToByteArray()
        val exOut = BufferDataOutput()
        assertTrue(LowercaseAsciiCompression.compress(longText, longText.size, exOut))
        val exDecoded = ByteArray(longText.size)
        LowercaseAsciiCompression.decompress(ByteArrayDataInput(exOut.buffer, 0, exOut.size), exDecoded, longText.size)
        assertContentEquals(longText, exDecoded)
    }

    @Test
    fun scalarQuantizedVectorsRoundTrip() {
        val dir = ByteArrayDirectory()
        val seg = ApacheSegmentInfo(
            name = "_0",
            id = IndexFileNames.randomId(),
            version = LuceneVersion.LUCENE_9_12_0,
            minVersion = LuceneVersion.LUCENE_9_12_0,
            maxDoc = 6,
            isCompoundFile = false,
            codecName = "Lucene912",
        )
        val sparseDocs = intArrayOf(0, 2, 3, 5)
        val vecs = listOf(
            floatArrayOf(0.1f, 0.9f, -0.3f, 0.5f, 0.2f, -0.8f),
            floatArrayOf(0.4f, 0.2f, 0.6f, -0.1f, 0.7f, 0.3f),
            floatArrayOf(-0.5f, 0.1f, 0.8f, 0.4f, -0.2f, 0.6f),
            floatArrayOf(0.9f, -0.4f, 0.1f, 0.2f, -0.6f, 0.8f),
        )
        val fv = FieldVectors(
            fieldNumber = 0,
            encoding = ApacheVectorEncoding.Float32,
            similarity = ApacheVectorSimilarity.DotProduct,
            dimension = 6,
            docs = sparseDocs,
            floatVectors = vecs,
        )

        // 7-bit uncompressed (default confidenceInterval clips top/bottom extreme tail values)
        Lucene99ScalarQuantizedVectorsFormat.write(dir, seg, listOf(fv), "q7", bits = 7, compress = false)
        val read7 = Lucene99ScalarQuantizedVectorsFormat.read(dir, seg, "q7")[0]!!
        assertContentEquals(sparseDocs, read7.docs)
        assertEquals(7.toByte(), read7.bits)
        assertEquals(false, read7.compress)
        val q7 = read7.quantizer!!
        for (i in vecs.indices) {
            for (d in 0 until 6) {
                val clipped = vecs[i][d].coerceIn(q7.minQuantile, q7.maxQuantile)
                assertTrue(abs(clipped - read7.dequantizedVectors[i][d]) <= q7.alpha * 0.55f + 1e-5f)
            }
        }

        // 7-bit uncompressed with confidenceInterval = 1.0f preserves raw extreme values without clipping
        Lucene99ScalarQuantizedVectorsFormat.write(
            dir,
            seg,
            listOf(fv),
            "q7full",
            bits = 7,
            compress = false,
            confidenceInterval = 1.0f,
        )
        val read7Full = Lucene99ScalarQuantizedVectorsFormat.read(dir, seg, "q7full")[0]!!
        val q7Full = read7Full.quantizer!!
        for (i in vecs.indices) {
            for (d in 0 until 6) {
                assertTrue(abs(vecs[i][d] - read7Full.dequantizedVectors[i][d]) <= q7Full.alpha * 0.55f + 1e-5f)
            }
        }

        // 4-bit half-byte compressed
        Lucene99ScalarQuantizedVectorsFormat.write(dir, seg, listOf(fv), "q4", bits = 4, compress = true)
        val read4 = Lucene99ScalarQuantizedVectorsFormat.read(dir, seg, "q4")[0]!!
        assertContentEquals(sparseDocs, read4.docs)
        assertEquals(4.toByte(), read4.bits)
        assertEquals(true, read4.compress)
        val q4 = read4.quantizer!!
        for (i in vecs.indices) {
            for (d in 0 until 6) {
                val clipped = vecs[i][d].coerceIn(q4.minQuantile, q4.maxQuantile)
                assertTrue(abs(clipped - read4.dequantizedVectors[i][d]) <= q4.alpha * 0.55f + 1e-5f)
            }
        }
    }

    @Test
    fun kuceneSegmentRoundTripWithSkipBlocksFloorBlocksAndSearch() {
        // 4200 docs so common term exercises both Level 0 (128) and Level 1 (4096) skip blocks,
        // plus 70 distinct terms with shared prefix to force BlockTree sub-blocks and floor blocks.
        val maxDoc = 4210
        val fieldInfos = FieldInfos(
            listOf(
                FieldInfo("id", 0, IndexOptions.DOCS, omitNorms = true),
                FieldInfo("body", 1, IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS),
                FieldInfo("num", 2, IndexOptions.NONE, omitNorms = true),
                FieldInfo("emb", 3, IndexOptions.NONE, omitNorms = true, vectorDimension = 4, vectorEncoding = VectorEncoding.FLOAT32, vectorSimilarity = VectorSimilarityKind.COSINE),
            ),
        )

        val idTerms = linkedMapOf<String, List<SegmentTermPosting>>()
        val bodyTerms = linkedMapOf<String, MutableList<SegmentTermPosting>>()
        val bodyNorms = LongArray(maxDoc) { 3L }
        val storedDocs = ArrayList<StoredDocument>(maxDoc)
        val commonPostings = ArrayList<SegmentTermPosting>(maxDoc)

        for (docId in 0 until maxDoc) {
            val docTag = "doc_${docId.toString().padStart(4, '0')}"
            idTerms[docTag] = listOf(SegmentTermPosting(docId, 1))
            val commonFreq = if (docId % 10 == 0) 2 else 1
            val positions = if (commonFreq == 2) intArrayOf(0, 2) else intArrayOf(0)
            val sOff = if (commonFreq == 2) intArrayOf(0, 12) else intArrayOf(0)
            val eOff = if (commonFreq == 2) intArrayOf(6, 18) else intArrayOf(6)
            commonPostings += SegmentTermPosting(docId, commonFreq, positions, sOff, eOff)
            storedDocs += StoredDocument(
                listOf(
                    StoredFieldEntry("id", StoredValue.Text(docTag)),
                    StoredFieldEntry("num", StoredValue.IntVal(docId)),
                ),
            )
        }
        bodyTerms["common"] = commonPostings

        // 70 shared-prefix terms forcing floor/sub-blocks + lowercase ASCII / LZ4 compression
        for (t in 0 until 70) {
            val term = "pre_shared_${t.toString().padStart(2, '0')}_suffix_${if (t % 2 == 0) "alpha" else "beta"}"
            val docId = t * 50
            bodyTerms[term] = mutableListOf(
                SegmentTermPosting(docId, 1, intArrayOf(1), intArrayOf(7), intArrayOf(11)),
            )
        }
        bodyTerms["search"] = mutableListOf(
            SegmentTermPosting(50, 2, intArrayOf(1, 5), intArrayOf(7, 20), intArrayOf(13, 26)),
            SegmentTermPosting(250, 1, intArrayOf(1), intArrayOf(7), intArrayOf(13)),
        )
        bodyTerms["engine"] = mutableListOf(
            SegmentTermPosting(50, 1, intArrayOf(2), intArrayOf(14), intArrayOf(20)),
            SegmentTermPosting(250, 1, intArrayOf(3), intArrayOf(16), intArrayOf(22)),
        )

        val segData = SegmentWriteData(
            segmentInfo = SegmentInfo("_0", IndexFileNames.randomId(), maxDoc, Lucene9SegmentCodec.CODEC_NAME),
            fieldInfos = fieldInfos,
            termsByField = mapOf("id" to idTerms, "body" to bodyTerms),
            normsByField = mapOf("body" to bodyNorms),
            storedDocuments = storedDocs,
            vectorsByField = mapOf(
                "emb" to listOf(
                    50 to floatArrayOf(1f, 0f, 0f, 0f),
                    250 to floatArrayOf(0f, 1f, 0f, 0f),
                ),
            ),
        )

        for (compound in listOf(false, true)) {
            val dir = ByteArrayDirectory()
            Lucene9IndexWriter.writeIndex(
                dir,
                listOf(segData),
                Lucene9SegmentCodec(useCompoundFile = compound, scalarQuantizeVectors = true),
            )

            Lucene9IndexReader.open(dir).use { reader ->
                assertEquals(maxDoc, reader.maxDoc)
                assertEquals(maxDoc, reader.numDocs)

                // Verify Level 1 postings + advance across 4210 docs
                val leaf = reader.leaves().single().reader
                val bodyTermsReader = leaf.terms("body")!!
                val te = bodyTermsReader.iterator()
                assertTrue(te.seekExact("common"))
                assertEquals(maxDoc, te.docFreq())
                val postings = te.postings(PostingsEnum.ALL)
                assertEquals(0, postings.nextDoc())
                assertEquals(2, postings.freq())
                assertEquals(0, postings.nextPosition())
                assertEquals(0, postings.startOffset())
                assertEquals(6, postings.endOffset())
                assertEquals(2, postings.nextPosition())
                assertEquals(4105, postings.advance(4105))
                assertEquals(4209, postings.advance(4209))
                assertEquals(DocIdSetIterator.NO_MORE_DOCS, postings.nextDoc())

                // Verify singleton id lookup + floor/sub-blocks
                val idEnum = leaf.terms("id")!!.iterator()
                assertTrue(idEnum.seekExact("doc_3999"))
                val idPost = idEnum.postings(PostingsEnum.NONE)
                assertEquals(3999, idPost.nextDoc())

                // Verify stored fields + vectors + quantized vectors
                val doc50 = reader.storedFields().document(50)
                assertEquals("doc_0050", doc50.get("id"))
                assertEquals(StoredValue.IntVal(50), doc50.fields.first { it.name == "num" }.value)

                val vecs = leaf.floatVectorValues("emb")
                assertNotNull(vecs)
                assertEquals(2, vecs.size())
                assertEquals(50, vecs.ordToDoc(0))

                // Verify Kucene Core IndexSearcher works end-to-end
                val searcher = IndexSearcher(reader)
                val phraseHits = searcher.search(PhraseQuery("body", listOf("search", "engine")), 10)
                assertEquals(1, phraseHits.totalHits)
                assertEquals(50, phraseHits.scoreDocs.single().docId)

                val boolHits = searcher.search(
                    BooleanQuery.of(
                        BooleanClause(TermQuery("body", "common"), Occur.Must),
                        BooleanClause(TermQuery("body", "engine"), Occur.Must),
                    ),
                    10,
                )
                assertEquals(2, boolHits.totalHits)
            }
        }
    }

    @Test
    fun rejectsUnsupportedFutureCodec() {
        val dir = ByteArrayDirectory()
        val seg = ApacheSegmentInfo(
            name = "_0",
            id = IndexFileNames.randomId(),
            version = LuceneVersion.LUCENE_10_6_0,
            minVersion = LuceneVersion.LUCENE_10_6_0,
            maxDoc = 1,
            isCompoundFile = false,
            codecName = "Lucene104",
        )
        com.oddlyclever.kucene.compat.lucene.Lucene99SegmentInfoFormat.write(dir, seg)
        val infos = com.oddlyclever.kucene.compat.lucene.SegmentInfos(10)
        infos.segments += com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo(seg)
        infos.commit(dir, com.oddlyclever.kucene.compat.lucene.SegmentInfos.VERSION_86, LuceneVersion.LUCENE_10_6_0)

        assertFailsWith<IllegalArgumentException> {
            Lucene9IndexReader.open(dir)
        }

        // Also check corrupt header magic rejection
        dir.createOutput("segments_999").use { it.writeBEInt(0x12345678) }
        assertFailsWith<com.oddlyclever.kucene.compat.lucene.IndexFormatTooOldException> {
            com.oddlyclever.kucene.compat.lucene.SegmentInfos.readCommit(dir, "segments_999", Lucene9SegmentCodec.segmentInfoReader)
        }
    }

    @Test
    fun writerRefusesFieldsItWouldOnlyDeclare() {
        val declared = listOf(
            com.oddlyclever.kucene.store.index.FieldInfo("f", 0, docValuesType = com.oddlyclever.kucene.store.index.DocValuesType.NUMERIC),
            com.oddlyclever.kucene.store.index.FieldInfo("f", 0, storeTermVector = true),
        )
        for (info in declared) {
            val directory = ByteArrayDirectory()
            kotlin.test.assertFailsWith<IllegalArgumentException> {
                Lucene9SegmentCodec().writeSegment(
                    directory,
                    com.oddlyclever.kucene.store.index.SegmentWriteData(
                        segmentInfo = com.oddlyclever.kucene.store.index.SegmentInfo(name = "_0", id = ByteArray(16), maxDoc = 1, codecName = "Lucene912"),
                        fieldInfos = com.oddlyclever.kucene.store.index.FieldInfos(listOf(info)),
                        termsByField = emptyMap(),
                        normsByField = emptyMap(),
                        storedDocuments = listOf(com.oddlyclever.kucene.store.index.StoredDocument()),
                    ),
                )
            }
            assertEquals(0, directory.listAll().size)
        }
    }
}
