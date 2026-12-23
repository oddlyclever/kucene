package com.oddlyclever.kucene.compat.lucene.codecs

import com.oddlyclever.kucene.compat.lucene.Lucene94FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99SegmentInfoFormat
import com.oddlyclever.kucene.compat.lucene.SegmentInfoReader
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.codecs.bitvectors.FlatBitVectorsScorer
import com.oddlyclever.kucene.compat.lucene.codecs.bitvectors.HnswBitVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.blockterms.BlockTermsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.blockterms.FixedGapTermsIndexWriter
import com.oddlyclever.kucene.compat.lucene.codecs.bloom.BloomFilteringPostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.HnswGraphProvider
import com.oddlyclever.kucene.compat.lucene.codecs.memory.DirectPostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.memory.FSTPostingsFormat
import com.oddlyclever.kucene.compat.lucene.copyInto
import com.oddlyclever.kucene.compat.lucene.lucene10SegmentInfoReader
import com.oddlyclever.kucene.compat.lucene.toKucene
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo as StoreFieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos as StoreFieldInfos
import com.oddlyclever.kucene.store.index.SegmentInfo as StoreSegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState as StoreSegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState as StoreSegmentWriteState
import com.oddlyclever.kucene.store.index.VectorEncoding as StoreVectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.codecs.KnnVectorsFormat
import org.apache.lucene.codecs.bitvectors.FlatBitVectorsScorer as LuceneFlatBitVectorsScorer
import org.apache.lucene.codecs.bitvectors.HnswBitVectorsFormat as LuceneHnswBitVectorsFormat
import org.apache.lucene.codecs.blockterms.BlockTermsWriter as LuceneBlockTermsWriter
import org.apache.lucene.codecs.blockterms.FixedGapTermsIndexWriter as LuceneFixedGapTermsIndexWriter
import org.apache.lucene.codecs.bloom.BloomFilteringPostingsFormat as LuceneBloomFilteringPostingsFormat
import org.apache.lucene.codecs.lucene104.Lucene104Codec
import org.apache.lucene.codecs.memory.DirectPostingsFormat as LuceneDirectPostingsFormat
import org.apache.lucene.codecs.memory.FSTPostingsFormat as LuceneFSTPostingsFormat
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.KnnByteVectorField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.index.ByteVectorValues as LuceneByteVectorValues
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.DocValuesSkipIndexType
import org.apache.lucene.index.DocValuesType
import org.apache.lucene.index.FieldInfo as LuceneFieldInfo
import org.apache.lucene.index.FieldInfos as LuceneFieldInfos
import org.apache.lucene.index.IndexOptions
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.SegmentInfo as LuceneSegmentInfo
import org.apache.lucene.index.SegmentReadState as LuceneSegmentReadState
import org.apache.lucene.index.VectorEncoding as LuceneVectorEncoding
import org.apache.lucene.index.VectorSimilarityFunction as LuceneVectorSimilarityFunction
import org.apache.lucene.search.AcceptDocs
import org.apache.lucene.search.TopKnnCollector
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.Version

class LuceneAlternateCodecsPart1ParityTest {
    @Test
    fun flatBitVectorsScorerMatchesLucene106BitForBit() {
        val vectors = listOf(
            byteArrayOf(0, 0, 0, 0),
            byteArrayOf(-1, -1, -1, -1),
            byteArrayOf(0x0F, 0x33.toByte(), 0x55, 0xAA.toByte()),
            byteArrayOf(0x12, 0x34, 0x56, 0x78),
            byteArrayOf(-86, 85, -16, 15),
        )
        val queries = listOf(
            byteArrayOf(0, 0, 0, 0),
            byteArrayOf(-1, 0, 0x55, 0x12),
            byteArrayOf(0x3C, 0x7E, 0x11, 0x99.toByte()),
        )

        val luceneBv = LuceneByteVectorValues.fromBytes(vectors, 4)
        val kuceneBv = object : ByteVectorValues() {
            override fun dimension(): Int = 4
            override fun size(): Int = vectors.size
            override fun vectorValue(ord: Int): ByteArray = vectors[ord]
            override fun ordToDoc(ord: Int): Int = ord
        }

        val luceneScorer = LuceneFlatBitVectorsScorer()
        val kuceneScorer = FlatBitVectorsScorer()
        assertEquals(luceneScorer.toString(), kuceneScorer.toString())

        for (q in queries) {
            val lq = luceneScorer.getRandomVectorScorer(LuceneVectorSimilarityFunction.EUCLIDEAN, luceneBv, q)
            val kq = kuceneScorer.getRandomVectorScorer(VectorSimilarityKind.EUCLIDEAN, kuceneBv, q)
            for (ord in vectors.indices) {
                assertEquals(lq.score(ord).toRawBits(), kq.score(ord).toRawBits())
            }
        }
    }

    @Test
    fun hnswBitVectorsFormatLuceneWritesKuceneReads() {
        val lDir = ByteBuffersDirectory()
        val codec = object : Lucene104Codec() {
            private val fmt = LuceneHnswBitVectorsFormat(16, 64)
            override fun getKnnVectorsFormatForField(field: String): KnnVectorsFormat = fmt
        }
        val numDenseDocs = 700
        val sparseDocs = setOf(0, 2, 5, 7, 9)
        val denseVectors = List(numDenseDocs) { doc ->
            byteArrayOf((doc * 17).toByte(), (doc * 31 + 3).toByte(), (doc xor 0x5A).toByte(), (255 - doc * 11).toByte())
        }
        val sparseVectors = sparseDocs.sorted().associateWith { doc ->
            byteArrayOf((doc * 29 + 1).toByte(), (doc xor 0x3C).toByte(), (doc * 7).toByte(), 0x55)
        }

        StandardAnalyzer().use { analyzer ->
            IndexWriter(
                lDir,
                IndexWriterConfig(analyzer).setCodec(codec).setUseCompoundFile(false),
            ).use { iw ->
                for (docId in 0 until numDenseDocs) {
                    val doc = LuceneDocument()
                    doc.add(LuceneStringField("id", docId.toString(), LuceneField.Store.YES))
                    doc.add(KnnByteVectorField("dense_bits", denseVectors[docId], LuceneVectorSimilarityFunction.EUCLIDEAN))
                    sparseVectors[docId]?.let { sv ->
                        doc.add(KnnByteVectorField("sparse_bits", sv, LuceneVectorSimilarityFunction.EUCLIDEAN))
                    }
                    iw.addDocument(doc)
                }
                iw.commit()
            }
        }

        val kDir = lDir.toKucene()
        val siReader = SegmentInfoReader { dir, _, segName, segId -> Lucene99SegmentInfoFormat.read(dir, segName, segId) }
        val segment = SegmentInfos.readLatestCommit(kDir, siReader).segments.single().info
        val infos = Lucene94FieldInfosFormat.read(kDir, segment)
        val vemfName = kDir.listAll().first { it.endsWith(".vemf") }
        val vemfStem = vemfName.removeSuffix(".vemf")
        val suffix = if (vemfStem == segment.name) "" else vemfStem.removePrefix("${segment.name}_")

        val storeInfos = StoreFieldInfos(
            infos.map { fi ->
                StoreFieldInfo(
                    name = fi.name,
                    number = fi.number,
                    vectorDimension = fi.vectorDimension,
                    vectorEncoding = StoreVectorEncoding.BYTE,
                    vectorSimilarity = VectorSimilarityKind.EUCLIDEAN,
                    attributes = fi.attributes,
                )
            },
        )
        val storeSi = StoreSegmentInfo(
            name = segment.name,
            id = segment.id,
            maxDoc = segment.maxDoc,
            codecName = segment.codecName,
            files = segment.files,
            diagnostics = segment.diagnostics,
            attributes = segment.attributes,
        )
        val kFormat = HnswBitVectorsFormat()
        kFormat.fieldsReader(StoreSegmentReadState(kDir, storeSi, storeInfos, segmentSuffix = suffix)).use { kReader ->
            kReader.checkIntegrity()

            val kDense = assertNotNull(kReader.getByteVectorValues("dense_bits"))
            assertEquals(numDenseDocs, kDense.size())
            assertEquals(4, kDense.dimension())
            for (ord in 0 until numDenseDocs) {
                assertEquals(ord, kDense.ordToDoc(ord))
                assertContentEquals(denseVectors[ord], kDense.vectorValue(ord))
            }

            val kSparse = assertNotNull(kReader.getByteVectorValues("sparse_bits"))
            assertEquals(sparseVectors.size, kSparse.size())
            val expectedSparseDocs = sparseVectors.keys.sorted()
            for (ord in expectedSparseDocs.indices) {
                val docId = expectedSparseDocs[ord]
                assertEquals(docId, kSparse.ordToDoc(ord))
                assertContentEquals(sparseVectors[docId]!!, kSparse.vectorValue(ord))
            }

            val graphProvider = kReader as HnswGraphProvider
            val denseGraph = assertNotNull(graphProvider.getGraph("dense_bits"))
            assertEquals(16, denseGraph.maxConn)
            assertTrue(denseGraph.numLevels >= 1)
            assertEquals(numDenseDocs, denseGraph.nodesByLevel[0].size)
            // sparse_bits has 5 docs (< tinySegmentsThreshold=100), so Lucene skips building a graph.
            assertEquals(null, graphProvider.getGraph("sparse_bits"))

            DirectoryReader.open(lDir).use { lReader ->
                val lLeaf = lReader.leaves().single().reader()
                val lDense = assertNotNull(lLeaf.getByteVectorValues("dense_bits"))
                val lScorer = LuceneFlatBitVectorsScorer()
                val kScorer = FlatBitVectorsScorer()
                val query = denseVectors[4]
                val lq = lScorer.getRandomVectorScorer(LuceneVectorSimilarityFunction.EUCLIDEAN, lDense, query)
                val kq = kScorer.getRandomVectorScorer(VectorSimilarityKind.EUCLIDEAN, kDense, query)
                for (ord in 0 until numDenseDocs) {
                    assertEquals(lq.score(ord).toRawBits(), kq.score(ord).toRawBits())
                }
            }
        }
        lDir.close()
    }

    @Test
    fun hnswBitVectorsFormatKuceneWritesLuceneReads() {
        val segName = "_k0"
        val segId = ByteArray(16) { (it + 11).toByte() }
        val maxDoc = 12
        val suffix = "HnswBitVectorsFormat_0"

        val kDir = ByteArrayDirectory()
        val storeSi = StoreSegmentInfo(segName, segId, maxDoc, "Lucene104")
        val denseInfo = StoreFieldInfo("dense_bits", 0, vectorDimension = 4, vectorEncoding = StoreVectorEncoding.BYTE)
        val sparseInfo = StoreFieldInfo("sparse_bits", 1, vectorDimension = 4, vectorEncoding = StoreVectorEncoding.BYTE)
        val storeInfos = StoreFieldInfos(listOf(denseInfo, sparseInfo))

        val denseVectors = List(maxDoc) { doc ->
            byteArrayOf((doc * 19).toByte(), (doc * 7 + 5).toByte(), (doc * 3 xor 0x2F).toByte(), (doc * 13).toByte())
        }
        val sparseDocs = listOf(1, 3, 6, 8, 10, 11)
        val sparseVectors = sparseDocs.map { doc ->
            byteArrayOf((doc * 23).toByte(), (doc xor 0x7E).toByte(), (doc + 40).toByte(), 0x11)
        }

        val kFormat = HnswBitVectorsFormat(16, 64)
        @Suppress("UNCHECKED_CAST")
        kFormat.fieldsWriter(StoreSegmentWriteState(InfoStream.NO_OUTPUT, kDir, storeSi, storeInfos, segmentSuffix = suffix)).use { kWriter ->
            val denseW = kWriter.addField(denseInfo) as com.oddlyclever.kucene.compat.lucene.codecs.KnnFieldVectorsWriter<ByteArray>
            for (d in 0 until maxDoc) denseW.addValue(d, denseVectors[d])
            val sparseW = kWriter.addField(sparseInfo) as com.oddlyclever.kucene.compat.lucene.codecs.KnnFieldVectorsWriter<ByteArray>
            for (i in sparseDocs.indices) sparseW.addValue(sparseDocs[i], sparseVectors[i])
            kWriter.flush(maxDoc, null)
            kWriter.finish()
        }

        val lDir = ByteBuffersDirectory()
        kDir.copyInto(lDir)
        val lSi = LuceneSegmentInfo(
            lDir,
            Version.LATEST,
            Version.LATEST,
            segName,
            maxDoc,
            false,
            false,
            Lucene104Codec(),
            emptyMap(),
            segId,
            emptyMap(),
            null,
        )
        val lFi = LuceneFieldInfos(
            arrayOf(
                LuceneFieldInfo(
                    "dense_bits",
                    0,
                    false,
                    true,
                    false,
                    IndexOptions.NONE,
                    DocValuesType.NONE,
                    DocValuesSkipIndexType.NONE,
                    -1L,
                    mapOf("PerFieldKnnVectorsFormat.format" to "HnswBitVectorsFormat", "PerFieldKnnVectorsFormat.suffix" to "0"),
                    0,
                    0,
                    0,
                    4,
                    LuceneVectorEncoding.BYTE,
                    LuceneVectorSimilarityFunction.EUCLIDEAN,
                    false,
                    false,
                ),
                LuceneFieldInfo(
                    "sparse_bits",
                    1,
                    false,
                    true,
                    false,
                    IndexOptions.NONE,
                    DocValuesType.NONE,
                    DocValuesSkipIndexType.NONE,
                    -1L,
                    mapOf("PerFieldKnnVectorsFormat.format" to "HnswBitVectorsFormat", "PerFieldKnnVectorsFormat.suffix" to "0"),
                    0,
                    0,
                    0,
                    4,
                    LuceneVectorEncoding.BYTE,
                    LuceneVectorSimilarityFunction.EUCLIDEAN,
                    false,
                    false,
                ),
            ),
        )
        val lReadState = LuceneSegmentReadState(lDir, lSi, lFi, IOContext.READONCE, suffix)
        LuceneHnswBitVectorsFormat(16, 64).fieldsReader(lReadState).use { lReader ->
            lReader.checkIntegrity()

            val lDense = assertNotNull(lReader.getByteVectorValues("dense_bits"))
            assertEquals(maxDoc, lDense.size())
            for (ord in 0 until maxDoc) {
                assertContentEquals(denseVectors[ord], lDense.vectorValue(ord))
            }

            val lSparse = assertNotNull(lReader.getByteVectorValues("sparse_bits"))
            assertEquals(sparseDocs.size, lSparse.size())
            val iter = lSparse.iterator()
            for (i in sparseDocs.indices) {
                val doc = iter.nextDoc()
                assertEquals(sparseDocs[i], doc)
                assertContentEquals(sparseVectors[i], lSparse.vectorValue(iter.index()))
            }
            assertEquals(DocIdSetIterator.NO_MORE_DOCS, iter.nextDoc())

            val denseCollector = TopKnnCollector(1, Int.MAX_VALUE)
            lReader.search("dense_bits", denseVectors[5], denseCollector, AcceptDocs.fromLiveDocs(null, maxDoc))
            val denseTop = denseCollector.topDocs().scoreDocs
            assertTrue(denseTop.isNotEmpty())
            assertEquals(5, denseTop[0].doc)

            val sparseCollector = TopKnnCollector(1, Int.MAX_VALUE)
            lReader.search("sparse_bits", sparseVectors[3], sparseCollector, AcceptDocs.fromLiveDocs(null, maxDoc))
            val sparseTop = sparseCollector.topDocs().scoreDocs
            assertTrue(sparseTop.isNotEmpty())
            assertEquals(sparseDocs[3], sparseTop[0].doc)
        }
        lDir.close()
    }

    @Test
    fun spiNamesAndFormatConstantsMatchLucene106() {
        assertEquals(LuceneHnswBitVectorsFormat.NAME, HnswBitVectorsFormat.NAME)
        assertEquals(LuceneHnswBitVectorsFormat().name, HnswBitVectorsFormat().getName())
        assertEquals(
            LuceneHnswBitVectorsFormat().getMaxDimensions("f"),
            HnswBitVectorsFormat().getMaxDimensions("f"),
        )

        assertEquals(LuceneBloomFilteringPostingsFormat.BLOOM_CODEC_NAME, BloomFilteringPostingsFormat.BLOOM_CODEC_NAME)
        assertEquals(LuceneBloomFilteringPostingsFormat.VERSION_START, BloomFilteringPostingsFormat.VERSION_START)
        assertEquals(LuceneBloomFilteringPostingsFormat.VERSION_CURRENT, BloomFilteringPostingsFormat.VERSION_CURRENT)
        assertEquals(LuceneBloomFilteringPostingsFormat().name, BloomFilteringPostingsFormat().getName())

        assertEquals(LuceneDirectPostingsFormat().name, DirectPostingsFormat().getName())
        assertEquals(LuceneFSTPostingsFormat().name, FSTPostingsFormat().getName())

        assertEquals(
            LuceneFixedGapTermsIndexWriter.DEFAULT_TERM_INDEX_INTERVAL,
            FixedGapTermsIndexWriter.DEFAULT_TERM_INDEX_INTERVAL,
        )
        assertEquals(LuceneBlockTermsWriter.VERSION_START, BlockTermsWriter.VERSION_START)
        assertEquals(LuceneBlockTermsWriter.VERSION_CURRENT, BlockTermsWriter.VERSION_CURRENT)
    }
}
