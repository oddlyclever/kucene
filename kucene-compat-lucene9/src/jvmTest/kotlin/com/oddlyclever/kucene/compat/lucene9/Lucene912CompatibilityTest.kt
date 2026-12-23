package com.oddlyclever.kucene.compat.lucene9

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.FieldInfo as ApacheFieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos as ApacheFieldInfos
import com.oddlyclever.kucene.compat.lucene.FieldNorms
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions as ApacheIndexOptions
import com.oddlyclever.kucene.compat.lucene.Lucene90NormsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90StoredFieldsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene94FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99SegmentInfoFormat
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfo as ApacheSegmentInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.StoredFieldValue
import com.oddlyclever.kucene.compat.lucene.StoredValue as ApacheStoredValue
import com.oddlyclever.kucene.compat.lucene.fst.ByteSequenceOutputs
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef as FstBytesRef
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.store.ByteArrayDirectory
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
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PayloadAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.codecs.KnnVectorsFormat
import org.apache.lucene.codecs.lucene912.Lucene912Codec
import org.apache.lucene.util.BytesRef
import org.apache.lucene.codecs.lucene99.Lucene99HnswScalarQuantizedVectorsFormat
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.StoredField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexOptions as JIndexOptions
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.index.VectorSimilarityFunction as JVectorSimilarityFunction
import org.apache.lucene.search.BooleanClause as JBooleanClause
import org.apache.lucene.search.BooleanQuery as JBooleanQuery
import org.apache.lucene.search.IndexSearcher as JIndexSearcher
import org.apache.lucene.search.KnnFloatVectorQuery
import org.apache.lucene.search.PhraseQuery as JPhraseQuery
import org.apache.lucene.search.TermQuery as JTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.Directory as LuceneDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.Version as JVersion

class Lucene912CompatibilityTest {
    private fun LuceneDirectory.toKucene(): ByteArrayDirectory {
        val kucene = ByteArrayDirectory()
        for (name in listAll()) {
            if (name == "write.lock") continue
            val bytes = openInput(name, IOContext.READONCE).use { input ->
                ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            }
            kucene.createOutput(name).use { it.writeBytes(bytes) }
        }
        return kucene
    }

    private fun ByteArrayDirectory.copyInto(lucene: LuceneDirectory) {
        val existing = lucene.listAll().toSet()
        for (name in listAll()) {
            if (name in existing) lucene.deleteFile(name)
            val bytes = toByteArray(name)
            lucene.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
    }

    private fun runCheckIndex(luceneDir: LuceneDirectory) {
        val baos = ByteArrayOutputStream()
        val status = CheckIndex(luceneDir).use { checker ->
            checker.setInfoStream(PrintStream(baos, true, StandardCharsets.UTF_8))
            checker.checkIndex()
        }
        val report = baos.toString(StandardCharsets.UTF_8)
        assertTrue(status.clean, "Lucene 9.12.1 CheckIndex failed:\n$report")
    }

    @Test
    fun lucene912WritesKuceneReadsAndMatchesSearchScoresStandalone() {
        verifyLucene912WritesKuceneReads(useCompoundFile = false)
    }

    @Test
    fun lucene912WritesKuceneReadsAndMatchesSearchScoresCompound() {
        verifyLucene912WritesKuceneReads(useCompoundFile = true)
    }

    private fun verifyLucene912WritesKuceneReads(useCompoundFile: Boolean) {
        val luceneDir = ByteBuffersDirectory()
        val bodyType = FieldType(TextField.TYPE_STORED).apply {
            setIndexOptions(JIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS)
            setStoreTermVectors(false)
            freeze()
        }

        val docCount = 4250
        val cfg = IndexWriterConfig(StandardAnalyzer())
            .setCodec(Lucene912Codec())
            .setUseCompoundFile(useCompoundFile)
        IndexWriter(luceneDir, cfg).use { writer ->
            for (i in 0 until docCount) {
                val doc = Document()
                val docIdStr = "doc_${i.toString().padStart(4, '0')}"
                doc.add(StringField("id", docIdStr, Field.Store.YES))
                doc.add(StoredField("seq", i))

                val sb = StringBuilder("common ")
                if (i % 9 == 0) sb.append("common ")
                if (i < 140) {
                    sb.append("pref_${i.toString().padStart(3, '0')}_topic ")
                }
                if (i in listOf(10, 42, 4150, 4240)) {
                    sb.append("kotlin search engine multiplatform")
                } else if (i % 17 == 0) {
                    sb.append("kotlin runtime")
                } else {
                    sb.append("filler text")
                }
                doc.add(Field("body", sb.toString(), bodyType))

                if (i == 42) {
                    doc.add(KnnFloatVectorField("emb", floatArrayOf(1f, 0f, 0f, 0f), JVectorSimilarityFunction.COSINE))
                } else if (i == 4150) {
                    doc.add(KnnFloatVectorField("emb", floatArrayOf(0f, 1f, 0f, 0f), JVectorSimilarityFunction.COSINE))
                }
                writer.addDocument(doc)
            }
            writer.forceMerge(1)
            writer.deleteDocuments(Term("id", "doc_0010"), Term("id", "doc_4240"))
            writer.commit()
        }

        val kuceneDir = luceneDir.toKucene()
        Lucene9IndexReader.open(kuceneDir).use { kReader ->
            DirectoryReader.open(luceneDir).use { jReader ->
                assertEquals(jReader.maxDoc(), kReader.maxDoc)
                assertEquals(jReader.numDocs(), kReader.numDocs)
                assertEquals(docCount - 2, kReader.numDocs)

                val leaf = kReader.leaves().single().reader
                val live = leaf.liveDocs
                assertNotNull(live)
                assertFalse(live.get(10))
                assertFalse(live.get(4240))
                assertTrue(live.get(42))

                // Verify Level 0 (128) + Level 1 (4096) advance & offsets on "common"
                val bodyTerms = leaf.terms("body")!!
                val te = bodyTerms.iterator()
                assertTrue(te.seekExact("common"))
                assertEquals(docCount, te.docFreq())
                val postings = te.postings(PostingsEnum.ALL)
                assertEquals(0, postings.nextDoc())
                assertEquals(2, postings.freq())
                assertEquals(0, postings.nextPosition())
                assertEquals(0, postings.startOffset())
                assertEquals(6, postings.endOffset())
                assertEquals(4200, postings.advance(4200))
                assertEquals(4249, postings.advance(4249))
                assertEquals(DocIdSetIterator.NO_MORE_DOCS, postings.nextDoc())

                // Verify shared-prefix BlockTree sub-blocks
                assertTrue(te.seekExact("pref_000_topic"))
                assertTrue(te.seekExact("pref_139_topic"))

                // Verify float vectors
                val vecs = leaf.floatVectorValues("emb")!!
                assertEquals(2, vecs.size())
                assertEquals(4, vecs.dimension())

                // Compare BM25 search scores & ranking with Lucene 9.12.1
                val kSearcher = IndexSearcher(kReader)
                val jSearcher = JIndexSearcher(jReader)

                val kTermHits = kSearcher.search(TermQuery("body", "kotlin"), 20)
                val jTermHits = jSearcher.search(JTermQuery(Term("body", "kotlin")), 20)
                assertEquals(jTermHits.scoreDocs.size, kTermHits.scoreDocs.size)
                for (idx in jTermHits.scoreDocs.indices) {
                    assertEquals(jTermHits.scoreDocs[idx].doc, kTermHits.scoreDocs[idx].docId)
                    assertEquals(
                        jTermHits.scoreDocs[idx].score,
                        kTermHits.scoreDocs[idx].score.toFloat(),
                        1e-5f,
                    )
                    assertEquals(
                        jReader.storedFields().document(jTermHits.scoreDocs[idx].doc).get("id"),
                        kReader.storedFields().document(kTermHits.scoreDocs[idx].docId).get("id"),
                    )
                }

                val kBool = BooleanQuery(
                    listOf(
                        BooleanClause(TermQuery("body", "kotlin"), Occur.Must),
                        BooleanClause(TermQuery("body", "engine"), Occur.Must),
                    ),
                )
                val jBool = JBooleanQuery.Builder()
                    .add(JTermQuery(Term("body", "kotlin")), JBooleanClause.Occur.MUST)
                    .add(JTermQuery(Term("body", "engine")), JBooleanClause.Occur.MUST)
                    .build()
                val kBoolHits = kSearcher.search(kBool, 10)
                val jBoolHits = jSearcher.search(jBool, 10)
                assertEquals(jBoolHits.scoreDocs.size, kBoolHits.scoreDocs.size)
                for (idx in jBoolHits.scoreDocs.indices) {
                    assertEquals(jBoolHits.scoreDocs[idx].doc, kBoolHits.scoreDocs[idx].docId)
                    assertEquals(
                        jBoolHits.scoreDocs[idx].score,
                        kBoolHits.scoreDocs[idx].score.toFloat(),
                        1e-5f,
                    )
                }

                val kPhrase = PhraseQuery("body", listOf("search", "engine"))
                val jPhrase = JPhraseQuery("body", "search", "engine")
                val kPhraseHits = kSearcher.search(kPhrase, 10)
                val jPhraseHits = jSearcher.search(jPhrase, 10)
                assertEquals(jPhraseHits.scoreDocs.size, kPhraseHits.scoreDocs.size)
                assertEquals(2, kPhraseHits.totalHits)
                for (idx in jPhraseHits.scoreDocs.indices) {
                    assertEquals(jPhraseHits.scoreDocs[idx].doc, kPhraseHits.scoreDocs[idx].docId)
                    assertEquals(
                        jPhraseHits.scoreDocs[idx].score,
                        kPhraseHits.scoreDocs[idx].score.toFloat(),
                        1e-5f,
                    )
                }
            }
        }
    }

    @Test
    fun kuceneWritesLucene912ChecksAndSearchesStandalone() {
        verifyKuceneWritesLucene912Reads(useCompoundFile = false)
    }

    @Test
    fun kuceneWritesLucene912ChecksAndSearchesCompound() {
        verifyKuceneWritesLucene912Reads(useCompoundFile = true)
    }

    private fun verifyKuceneWritesLucene912Reads(useCompoundFile: Boolean) {
        val maxDoc = 4215
        val fieldInfos = FieldInfos(
            listOf(
                FieldInfo("id", 0, IndexOptions.DOCS, omitNorms = true),
                FieldInfo("body", 1, IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS),
                FieldInfo("emb", 2, IndexOptions.NONE, omitNorms = true, vectorDimension = 4, vectorEncoding = VectorEncoding.FLOAT32, vectorSimilarity = VectorSimilarityKind.COSINE),
            ),
        )

        val idTerms = linkedMapOf<String, List<SegmentTermPosting>>()
        val bodyTerms = linkedMapOf<String, MutableList<SegmentTermPosting>>()
        val bodyNorms = LongArray(maxDoc)
        val storedDocs = ArrayList<StoredDocument>(maxDoc)
        val commonPostings = ArrayList<SegmentTermPosting>(maxDoc)

        for (docId in 0 until maxDoc) {
            val tag = "doc_${docId.toString().padStart(4, '0')}"
            idTerms[tag] = listOf(SegmentTermPosting(docId, 1))
            val commonFreq = if (docId % 15 == 0) 2 else 1
            val positions = if (commonFreq == 2) intArrayOf(0, 1) else intArrayOf(0)
            val sOff = if (commonFreq == 2) intArrayOf(0, 7) else intArrayOf(0)
            val eOff = if (commonFreq == 2) intArrayOf(6, 13) else intArrayOf(6)
            commonPostings += SegmentTermPosting(docId, commonFreq, positions, sOff, eOff)
            bodyNorms[docId] = if (docId == 100 || docId == 4150) 4L else commonFreq.toLong()
            storedDocs += StoredDocument(listOf(StoredFieldEntry("id", StoredValue.Text(tag))))
        }
        bodyTerms["common"] = commonPostings
        for (t in 0 until 80) {
            val docId = t * 50
            bodyTerms["prefix_${t.toString().padStart(3, '0')}"] = mutableListOf(
                SegmentTermPosting(docId, 1, intArrayOf(2), intArrayOf(14), intArrayOf(22)),
            )
        }
        bodyTerms["search"] = mutableListOf(
            SegmentTermPosting(100, 2, intArrayOf(1, 3), intArrayOf(7, 21), intArrayOf(13, 27)),
            SegmentTermPosting(4150, 1, intArrayOf(1), intArrayOf(7), intArrayOf(13)),
        )
        bodyTerms["engine"] = mutableListOf(
            SegmentTermPosting(100, 1, intArrayOf(5), intArrayOf(28), intArrayOf(34)),
            SegmentTermPosting(4150, 1, intArrayOf(2), intArrayOf(14), intArrayOf(20)),
        )

        val segData = SegmentWriteData(
            segmentInfo = SegmentInfo("_0", IndexFileNames.randomId(), maxDoc, Lucene9SegmentCodec.CODEC_NAME),
            fieldInfos = fieldInfos,
            termsByField = mapOf("id" to idTerms, "body" to bodyTerms),
            normsByField = mapOf("body" to bodyNorms),
            storedDocuments = storedDocs,
            vectorsByField = mapOf(
                "emb" to listOf(
                    100 to floatArrayOf(1f, 0f, 0f, 0f),
                    4150 to floatArrayOf(0f, 1f, 0f, 0f),
                ),
            ),
        )

        val kuceneDir = ByteArrayDirectory()
        Lucene9IndexWriter.writeIndex(
            kuceneDir,
            listOf(segData),
            Lucene9SegmentCodec(useCompoundFile = useCompoundFile),
        )

        val luceneDir = ByteBuffersDirectory()
        kuceneDir.copyInto(luceneDir)
        runCheckIndex(luceneDir)

        Lucene9IndexReader.open(kuceneDir).use { kReader ->
            DirectoryReader.open(luceneDir).use { jReader ->
                assertEquals(maxDoc, jReader.numDocs())
                assertEquals(maxDoc, kReader.numDocs)

                val kSearcher = IndexSearcher(kReader)
                val jSearcher = JIndexSearcher(jReader)

                val kHits = kSearcher.search(TermQuery("body", "search"), 10)
                val jHits = jSearcher.search(JTermQuery(Term("body", "search")), 10)
                assertEquals(2, jHits.scoreDocs.size)
                assertEquals(jHits.scoreDocs.size, kHits.scoreDocs.size)
                for (i in jHits.scoreDocs.indices) {
                    assertEquals(jHits.scoreDocs[i].doc, kHits.scoreDocs[i].docId)
                    assertEquals(jHits.scoreDocs[i].score, kHits.scoreDocs[i].score.toFloat(), 1e-5f)
                }

                val phraseHits = jSearcher.search(JPhraseQuery("body", "search", "engine"), 10)
                assertEquals(1, phraseHits.scoreDocs.size)
                assertEquals(4150, phraseHits.scoreDocs[0].doc)

                val knnHits = jSearcher.search(KnnFloatVectorQuery("emb", floatArrayOf(0.95f, 0.05f, 0f, 0f), 2), 2)
                assertEquals(2, knnHits.scoreDocs.size)
                assertEquals(100, knnHits.scoreDocs[0].doc)
            }
        }
    }

    @Test
    fun scalarQuantizedVectorsBidirectionalCompatibility() {
        val docs = listOf(0, 2, 5, 9)
        val rawVecs = listOf(
            floatArrayOf(1.0f, 0.0f, 0.1f, -0.2f),
            floatArrayOf(0.0f, 1.0f, -0.1f, 0.2f),
            floatArrayOf(0.6f, 0.7f, 0.2f, 0.1f),
            floatArrayOf(-0.5f, 0.2f, 0.8f, -0.1f),
        )
        val unitVecs = rawVecs.map { v ->
            val norm = sqrt(v.fold(0f) { acc, x -> acc + x * x })
            FloatArray(v.size) { v[it] / norm }
        }

        // Direction A: Kucene writes 7-bit uncompressed & 4-bit half-byte compressed -> Lucene 9.12.1 CheckIndex + KNN
        for ((bits, compress) in listOf(7 to false, 4 to true)) {
            val fieldInfos = FieldInfos(
                listOf(
                    FieldInfo("id", 0, IndexOptions.DOCS, omitNorms = true),
                    FieldInfo("emb", 1, IndexOptions.NONE, omitNorms = true, vectorDimension = 4, vectorEncoding = VectorEncoding.FLOAT32, vectorSimilarity = VectorSimilarityKind.COSINE),
                ),
            )
            val idTerms = (0 until 10).associate { d -> "d$d" to listOf(SegmentTermPosting(d, 1)) }
            val segData = SegmentWriteData(
                segmentInfo = SegmentInfo("_0", IndexFileNames.randomId(), 10, Lucene9SegmentCodec.CODEC_NAME),
                fieldInfos = fieldInfos,
                termsByField = mapOf("id" to idTerms),
                normsByField = emptyMap(),
                storedDocuments = List(10) { StoredDocument() },
                vectorsByField = mapOf("emb" to docs.zip(unitVecs)),
            )

            val kDir = ByteArrayDirectory()
            Lucene9IndexWriter.writeIndex(
                kDir,
                listOf(segData),
                Lucene9SegmentCodec(scalarQuantizeVectors = true, quantizationBits = bits, compressQuantizedVectors = compress),
            )
            val lDir = ByteBuffersDirectory()
            kDir.copyInto(lDir)
            runCheckIndex(lDir)

            DirectoryReader.open(lDir).use { jReader ->
                val hits = JIndexSearcher(jReader).search(
                    KnnFloatVectorQuery("emb", floatArrayOf(0.98f, 0.05f, 0.1f, -0.1f), 2),
                    2,
                )
                assertEquals(2, hits.scoreDocs.size)
                assertEquals(0, hits.scoreDocs[0].doc)
            }
        }

        // Direction B: Lucene 9.12.1 Lucene99HnswScalarQuantizedVectorsFormat -> Kucene reads .vemq/.veq
        for ((bits, compress) in listOf(7 to false, 4 to true)) {
            val lDir = ByteBuffersDirectory()
            val sqCodec = object : Lucene912Codec() {
                private val qFormat: KnnVectorsFormat = Lucene99HnswScalarQuantizedVectorsFormat(
                    16,
                    100,
                    1,
                    bits,
                    compress,
                    0.99f,
                    null,
                )

                override fun getKnnVectorsFormatForField(field: String): KnnVectorsFormat = qFormat
            }
            IndexWriter(lDir, IndexWriterConfig(StandardAnalyzer()).setCodec(sqCodec).setUseCompoundFile(false)).use { w ->
                for ((idx, docId) in docs.withIndex()) {
                    while (w.docStats.maxDoc < docId) {
                        w.addDocument(Document().apply { add(StringField("id", "pad_${w.docStats.maxDoc}", Field.Store.YES)) })
                    }
                    w.addDocument(
                        Document().apply {
                            add(StringField("id", "vec_$docId", Field.Store.YES))
                            add(KnnFloatVectorField("emb", unitVecs[idx], JVectorSimilarityFunction.COSINE))
                        },
                    )
                }
                w.forceMerge(1)
                w.commit()
            }

            val kDir = lDir.toKucene()
            Lucene9IndexReader.open(kDir).use { kReader ->
                val leaf = kReader.leaves().single().reader as Lucene9LeafReader
                val qv = leaf.quantizedVectorValues("emb")
                assertNotNull(qv)
                assertEquals(bits.toByte(), qv.bits)
                assertEquals(compress, qv.compress)
                assertContentEquals(docs.toIntArray(), qv.docs)
                val q = qv.quantizer!!
                for (i in unitVecs.indices) {
                    for (d in 0 until 4) {
                        val clipped = unitVecs[i][d].coerceIn(q.minQuantile, q.maxQuantile)
                        assertTrue(abs(clipped - qv.dequantizedVectors[i][d]) <= q.alpha * 0.55f + 1e-4f)
                    }
                }
            }
        }
    }

    @Test
    fun backward9xCodecsLucene99VerifiedByBothLuceneAndKucene() {
        verifyBackwardCodecRoundTrip(codecName = "Lucene99", isLucene99 = true)
    }

    @Test
    fun backward9xCodecsLucene90VerifiedByBothLuceneAndKucene() {
        verifyBackwardCodecRoundTrip(codecName = "Lucene90", isLucene99 = false)
    }

    @Test
    fun backward9xCodecsLucene99WithPayloadsVerifiedByBothLuceneAndKucene() {
        verifyBackwardCodecRoundTrip(codecName = "Lucene99", isLucene99 = true, withPayloads = true)
    }

    @Test
    fun backward9xCodecsLucene90WithPayloadsVerifiedByBothLuceneAndKucene() {
        verifyBackwardCodecRoundTrip(codecName = "Lucene90", isLucene99 = false, withPayloads = true)
    }

    private fun verifyBackwardCodecRoundTrip(codecName: String, isLucene99: Boolean, withPayloads: Boolean = false) {
        val dir = ByteArrayDirectory()
        val segName = "_0"
        val segId = IndexFileNames.randomId()
        val maxDoc = 130
        val suffix = "${codecName}_0"
        val docCodec = if (isLucene99) "Lucene99PostingsWriterDoc" else "Lucene90PostingsWriterDoc"
        val posCodec = if (isLucene99) "Lucene99PostingsWriterPos" else "Lucene90PostingsWriterPos"
        val payCodec = if (isLucene99) "Lucene99PostingsWriterPay" else "Lucene90PostingsWriterPay"
        val versionObj = if (isLucene99) LuceneVersion(9, 9, 0) else LuceneVersion(9, 0, 0)

        val fieldInfos = ApacheFieldInfos(
            listOf(
                ApacheFieldInfo(
                    name = "body",
                    number = 0,
                    storeTermVectors = false,
                    omitNorms = false,
                    storePayloads = withPayloads,
                    indexOptions = ApacheIndexOptions.DocsAndFreqsAndPositions,
                    attributes = mapOf(
                        "PerFieldPostingsFormat.format" to codecName,
                        "PerFieldPostingsFormat.suffix" to "0",
                    ),
                ),
            ),
        )
        val baseSegInfo = ApacheSegmentInfo(
            name = segName,
            id = segId,
            version = versionObj,
            minVersion = versionObj,
            maxDoc = maxDoc,
            isCompoundFile = false,
            attributes = mapOf(Lucene90StoredFieldsFormat.MODE_KEY to Lucene90StoredFieldsFormat.BEST_SPEED),
        )

        val writtenFiles = linkedSetOf<String>()
        if (isLucene99) {
            Lucene94FieldInfosFormat.write(dir, baseSegInfo, fieldInfos, Lucene94FieldInfosFormat.FORMAT_PARENT_FIELD)
        } else {
            writeLucene90FieldInfos(dir, baseSegInfo, fieldInfos)
        }
        writtenFiles += IndexFileNames.segmentFileName(segName, "", "fnm")

        val storedDocs = List(maxDoc) { d ->
            listOf(StoredFieldValue(0, ApacheStoredValue.Text("doc_$d")))
        }
        val norms = FieldNorms((0 until maxDoc).toList().toIntArray(), LongArray(maxDoc) { 2L })
        Lucene90NormsFormat.write(dir, baseSegInfo, mapOf(0 to norms))
        writtenFiles += IndexFileNames.segmentFileName(segName, "", Lucene90NormsFormat.DATA_EXTENSION)
        writtenFiles += IndexFileNames.segmentFileName(segName, "", Lucene90NormsFormat.METADATA_EXTENSION)
        Lucene90StoredFieldsFormat.write(dir, baseSegInfo, storedDocs)
        writtenFiles += IndexFileNames.segmentFileName(segName, "", Lucene90StoredFieldsFormat.FIELDS_EXTENSION)
        writtenFiles += IndexFileNames.segmentFileName(segName, "", Lucene90StoredFieldsFormat.INDEX_EXTENSION)
        writtenFiles += IndexFileNames.segmentFileName(segName, "", Lucene90StoredFieldsFormat.META_EXTENSION)

        // Write 3 sorted terms in "body":
        // - "alpha": 128 docs (0 until 128), totalTermFreq = 129 when withPayloads else 128
        // - "beta": 1 doc (128), freq=2, pos=[1, 3] -> singleton optimization
        // - "gamma": 5 docs (0, 30, 60, 90, 129), freq=1, pos=2 -> GroupVInt9 (9.9) or VInt (9.0) tail
        val docFile = IndexFileNames.segmentFileName(segName, suffix, "doc")
        val posFile = IndexFileNames.segmentFileName(segName, suffix, "pos")
        val payFile = IndexFileNames.segmentFileName(segName, suffix, "pay")
        writtenFiles += docFile
        writtenFiles += posFile
        if (withPayloads) writtenFiles += payFile

        val docOut = dir.createOutput(docFile)
        val posOut = dir.createOutput(posFile)
        val payOut = if (withPayloads) dir.createOutput(payFile) else null
        CodecUtil.writeIndexHeader(docOut, docCodec, 0, segId, suffix)
        CodecUtil.writeIndexHeader(posOut, posCodec, 0, segId, suffix)
        if (payOut != null) CodecUtil.writeIndexHeader(payOut, payCodec, 0, segId, suffix)

        fun writeTailPositionsWithPayloads(deltas: IntArray, payloads: List<ByteArray?>) {
            var lastLen = -1
            for (i in deltas.indices) {
                val p = payloads[i]
                val len = p?.size ?: 0
                if (len != lastLen) {
                    posOut.writeVInt((deltas[i] shl 1) or 1)
                    posOut.writeVInt(len)
                    lastLen = len
                } else {
                    posOut.writeVInt(deltas[i] shl 1)
                }
                if (p != null && len > 0) posOut.writeBytes(p, 0, len)
            }
        }

        // alpha (docFreq=128, docs 0..127 -> docDeltas=[0, 1, 1, ..., 1] under Lucene 9.0/9.9 accum=0)
        val alphaDocStart = docOut.filePointer
        val alphaPosStart = posOut.filePointer
        val alphaPayStart = payOut?.filePointer ?: 0L
        val alphaDocDeltas = LongArray(128) { i -> if (i == 0) 0L else 1L }
        val alphaFreqs = LongArray(128) { i -> if (withPayloads && i == 0) 2L else 1L }
        if (isLucene99) {
            docOut.writeByte(1)
            ForUtil128.encode(alphaDocDeltas, 1, ForUtil128.primitiveSizeForPFor(1), docOut)
        } else {
            PForUtil912.encode(alphaDocDeltas, docOut)
        }
        PForUtil912.encode(alphaFreqs, docOut)
        val alphaPosDeltas = LongArray(128) { 0L }
        PForUtil912.encode(alphaPosDeltas, posOut)
        if (payOut != null) {
            val largePayload = ByteArray(150) { idx -> (idx * 3 + 7).toByte() }
            val alphaPayloads = Array(128) { idx ->
                when {
                    idx == 5 -> largePayload
                    idx % 5 == 0 -> null
                    else -> byteArrayOf(idx.toByte(), (idx xor 0x5A).toByte())
                }
            }
            val payLens = LongArray(128) { idx -> (alphaPayloads[idx]?.size ?: 0).toLong() }
            PForUtil912.encode(payLens, payOut)
            val totalPayBytes = alphaPayloads.sumOf { it?.size ?: 0 }
            payOut.writeVInt(totalPayBytes)
            for (p in alphaPayloads) if (p != null) payOut.writeBytes(p, 0, p.size)
        }
        val alphaLastPosOffset = if (withPayloads) {
            val off = posOut.filePointer - alphaPosStart
            // 129th position (for doc 127's tail when totalTermFreq=129)
            writeTailPositionsWithPayloads(intArrayOf(0), listOf(byteArrayOf(0x7E, 0x01)))
            off
        } else {
            -1L
        }

        // beta (singleton doc=128, freq=2, positions=[1, 3])
        val betaDocStart = docOut.filePointer
        val betaPosStart = posOut.filePointer
        val betaPayStart = payOut?.filePointer ?: 0L
        if (withPayloads) {
            writeTailPositionsWithPayloads(intArrayOf(1, 2), listOf(byteArrayOf(0x11, 0x22), null))
        } else {
            posOut.writeVInt(1)
            posOut.writeVInt(2)
        }

        // gamma (5 docs: 0, 30, 60, 90, 129 -> tail VInt / GroupVInt9 with accum=0)
        val gammaDocStart = docOut.filePointer
        val gammaPosStart = posOut.filePointer
        val gammaPayStart = payOut?.filePointer ?: 0L
        val gammaDocs = intArrayOf(0, 30, 60, 90, 129)
        val gammaCodes = LongArray(gammaDocs.size)
        var prevDoc = 0
        for (i in gammaDocs.indices) {
            val delta = gammaDocs[i] - prevDoc
            gammaCodes[i] = ((delta shl 1) or 1).toLong()
            prevDoc = gammaDocs[i]
        }
        if (isLucene99) {
            GroupVInt9.writeGroupVInts(docOut, gammaCodes, gammaCodes.size)
        } else {
            for (v in gammaCodes) docOut.writeVInt(v.toInt())
        }
        if (withPayloads) {
            writeTailPositionsWithPayloads(
                IntArray(gammaDocs.size) { 2 },
                listOf(
                    byteArrayOf(0xAA.toByte(), 0xBB.toByte()),
                    null,
                    byteArrayOf(0xCC.toByte(), 0xDD.toByte(), 0xEE.toByte()),
                    byteArrayOf(0x12, 0x34, 0x56),
                    byteArrayOf(0x7F),
                ),
            )
        } else {
            repeat(gammaDocs.size) { posOut.writeVInt(2) }
        }

        CodecUtil.writeFooter(docOut)
        CodecUtil.writeFooter(posOut)
        payOut?.let {
            CodecUtil.writeFooter(it)
            it.close()
        }
        docOut.close()
        posOut.close()

        val alphaTtf = if (withPayloads) 129L else 128L
        val states = listOf(
            "alpha" to IntBlockTermState().apply {
                docFreq = 128; totalTermFreq = alphaTtf; docStartFP = alphaDocStart; posStartFP = alphaPosStart; payStartFP = alphaPayStart; lastPosBlockOffset = alphaLastPosOffset; singletonDocID = -1
            },
            "beta" to IntBlockTermState().apply {
                docFreq = 1; totalTermFreq = 2L; docStartFP = betaDocStart; posStartFP = betaPosStart; payStartFP = betaPayStart; singletonDocID = 128
            },
            "gamma" to IntBlockTermState().apply {
                docFreq = 5; totalTermFreq = 5L; docStartFP = gammaDocStart; posStartFP = gammaPosStart; payStartFP = gammaPayStart; singletonDocID = -1
            },
        )
        val timFile = IndexFileNames.segmentFileName(segName, suffix, Lucene90BlockTreeConstants.TERMS_EXTENSION)
        val tipFile = IndexFileNames.segmentFileName(segName, suffix, Lucene90BlockTreeConstants.TERMS_INDEX_EXTENSION)
        val tmdFile = IndexFileNames.segmentFileName(segName, suffix, Lucene90BlockTreeConstants.TERMS_META_EXTENSION)
        writtenFiles += timFile
        writtenFiles += tipFile
        writtenFiles += tmdFile

        val timOut = dir.createOutput(timFile)
        val tipOut = dir.createOutput(tipFile)
        val tmdOut = dir.createOutput(tmdFile)
        CodecUtil.writeIndexHeader(timOut, Lucene90BlockTreeConstants.TERMS_CODEC_NAME, Lucene90BlockTreeConstants.VERSION_CURRENT, segId, suffix)
        CodecUtil.writeIndexHeader(tipOut, Lucene90BlockTreeConstants.TERMS_INDEX_CODEC_NAME, Lucene90BlockTreeConstants.VERSION_CURRENT, segId, suffix)
        CodecUtil.writeIndexHeader(tmdOut, Lucene90BlockTreeConstants.TERMS_META_CODEC_NAME, Lucene90BlockTreeConstants.VERSION_CURRENT, segId, suffix)

        // PostingsReader terms header embedded inside .tmd
        CodecUtil.writeIndexHeader(tmdOut, "Lucene90PostingsWriterTerms", 0, segId, suffix)
        tmdOut.writeVInt(128)

        val blockStartFP = timOut.filePointer
        timOut.writeVInt((states.size shl 1) or 1) // numEntries=3, isLastInFloor=true
        val suffixOut = BufferDataOutput()
        val suffixLengthsOut = BufferDataOutput()
        val statsOut = BufferDataOutput()
        val metaTermOut = BufferDataOutput()
        var lastDocFP = 0L
        var lastPosFP = 0L
        var lastPayFP = 0L
        var lastSingleton = -1
        for ((idx, pair) in states.withIndex()) {
            val (termStr, st) = pair
            val termBytes = termStr.encodeToByteArray()
            suffixLengthsOut.writeVInt(termBytes.size)
            suffixOut.writeBytes(termBytes, 0, termBytes.size)
            statsOut.writeVInt(st.docFreq shl 1)
            statsOut.writeVLong(st.totalTermFreq - st.docFreq)

            if (idx == 0) {
                lastDocFP = 0L; lastPosFP = 0L; lastPayFP = 0L; lastSingleton = -1
            }
            if (lastSingleton != -1 && st.singletonDocID != -1 && st.docStartFP == lastDocFP) {
                val delta = st.singletonDocID.toLong() - lastSingleton.toLong()
                metaTermOut.writeVLong((Lucene912PostingsConstants.zigZagEncode(delta) shl 1) or 0x01L)
            } else {
                metaTermOut.writeVLong((st.docStartFP - lastDocFP) shl 1)
                if (st.singletonDocID != -1) metaTermOut.writeVInt(st.singletonDocID)
            }
            metaTermOut.writeVLong(st.posStartFP - lastPosFP)
            if (withPayloads) metaTermOut.writeVLong(st.payStartFP - lastPayFP)
            if (st.totalTermFreq > 128L) metaTermOut.writeVLong(st.lastPosBlockOffset)
            lastDocFP = st.docStartFP
            lastPosFP = st.posStartFP
            lastPayFP = st.payStartFP
            lastSingleton = st.singletonDocID
        }
        val token = (suffixOut.size.toLong() shl 3) or 0x04L // isLeafBlock=true, compression=NONE
        timOut.writeVLong(token)
        suffixOut.copyTo(timOut)
        suffixLengthsOut.let { sl ->
            timOut.writeVInt(sl.size shl 1)
            sl.copyTo(timOut)
        }
        timOut.writeVInt(statsOut.size)
        statsOut.copyTo(timOut)
        timOut.writeVInt(metaTermOut.size)
        metaTermOut.copyTo(timOut)
        CodecUtil.writeFooter(timOut)
        val timEndFP = timOut.filePointer
        timOut.close()

        val rootCodeOut = BufferDataOutput()
        val rootCode = (blockStartFP shl Lucene90BlockTreeConstants.OUTPUT_FLAGS_NUM_BITS) or
            Lucene90BlockTreeConstants.OUTPUT_FLAG_HAS_TERMS.toLong()
        Lucene90BlockTreeConstants.writeMSBVLong(rootCodeOut, rootCode)
        val rootCodeBytes = rootCodeOut.toByteArray()

        val fstCompiler = FstCompiler(InputType.Byte1, ByteSequenceOutputs, version = Fst.VERSION_CURRENT)
        fstCompiler.add(IntArray(0), FstBytesRef(rootCodeBytes), 0, 0)
        val fstMeta = checkNotNull(fstCompiler.compile())
        val indexStartFP = tipOut.filePointer
        fstCompiler.getFstReader().writeTo(tipOut)
        CodecUtil.writeFooter(tipOut)
        val tipEndFP = tipOut.filePointer
        tipOut.close()

        tmdOut.writeVInt(1) // numFields
        tmdOut.writeVInt(0) // fieldNum
        tmdOut.writeVLong(states.size.toLong()) // numTerms
        Lucene90BlockTreeConstants.writeBytesRef(tmdOut, rootCodeBytes)
        tmdOut.writeVLong(alphaTtf + 2L + 5L) // sumTotalTermFreq
        tmdOut.writeVLong(134L) // sumDocFreq
        tmdOut.writeVInt(maxDoc) // docCount (docs 0..129 all have at least one term)
        Lucene90BlockTreeConstants.writeBytesRef(tmdOut, "alpha".encodeToByteArray())
        Lucene90BlockTreeConstants.writeBytesRef(tmdOut, "gamma".encodeToByteArray())
        tmdOut.writeVLong(indexStartFP)
        fstMeta.save(tmdOut)
        tmdOut.writeLong(tipEndFP)
        tmdOut.writeLong(timEndFP)
        CodecUtil.writeFooter(tmdOut)
        tmdOut.close()

        writtenFiles += IndexFileNames.segmentFileName(segName, "", "si")
        val finalSegInfo = baseSegInfo.copy(files = writtenFiles, codecName = codecName)
        if (isLucene99) {
            Lucene99SegmentInfoFormat.write(dir, finalSegInfo)
        } else {
            writeLucene90SegmentInfo(dir, finalSegInfo)
        }
        val infos = SegmentInfos(indexCreatedVersionMajor = 9).apply {
            version = 1L
            counter = 1L
        }
        infos.segments += SegmentCommitInfo(finalSegInfo)
        infos.commit(dir, SegmentInfos.VERSION_86, versionObj)

        // Verify with real Apache Lucene 9.12.1 CheckIndex + DirectoryReader + IndexSearcher
        val luceneDir = ByteBuffersDirectory()
        dir.copyInto(luceneDir)
        runCheckIndex(luceneDir)

        Lucene9IndexReader.open(dir).use { kReader ->
            DirectoryReader.open(luceneDir).use { jReader ->
                assertEquals(jReader.maxDoc(), kReader.maxDoc)
                assertEquals(jReader.numDocs(), kReader.numDocs)

                val leaf = kReader.leaves().single().reader
                val jLeaf = jReader.leaves().single().reader()
                val te = leaf.terms("body")!!.iterator()
                val jTe = jLeaf.terms("body")!!.iterator()
                for ((term, expectedDocs) in listOf(
                    "alpha" to (0 until 128).toList(),
                    "beta" to listOf(128),
                    "gamma" to listOf(0, 30, 60, 90, 129),
                )) {
                    assertTrue(te.seekExact(term))
                    assertTrue(jTe.seekExact(BytesRef(term)))
                    val pe = te.postings(PostingsEnum.ALL)
                    val jPe = jTe.postings(null, org.apache.lucene.index.PostingsEnum.ALL.toInt())
                    val actualDocs = ArrayList<Int>()
                    while (true) {
                        val d = pe.nextDoc()
                        val jd = jPe.nextDoc()
                        assertEquals(jd, d, "$codecName postings doc mismatch for '$term'")
                        if (d == DocIdSetIterator.NO_MORE_DOCS) break
                        actualDocs += d
                        assertEquals(jPe.freq(), pe.freq(), "$codecName freq mismatch for '$term' doc $d")
                        repeat(pe.freq()) { p ->
                            assertEquals(jPe.nextPosition(), pe.nextPosition(), "$codecName pos mismatch for '$term' doc $d#$p")
                            assertContentEquals(
                                jPe.payload?.let { BytesRef.deepCopyOf(it).bytes },
                                pe.payload(),
                                "$codecName payload mismatch for '$term' doc $d#$p",
                            )
                        }
                    }
                    assertEquals(expectedDocs, actualDocs, "$codecName postings mismatch for '$term'")

                    // Skip odd docs' positions + advance() across block boundary
                    val peSkip = te.postings(PostingsEnum.ALL)
                    val jPeSkip = jTe.postings(null, org.apache.lucene.index.PostingsEnum.ALL.toInt())
                    var step = 0
                    while (true) {
                        val d = if (step == 10) peSkip.advance(40) else peSkip.nextDoc()
                        val jd = if (step == 10) jPeSkip.advance(40) else jPeSkip.nextDoc()
                        assertEquals(jd, d, "$codecName skip/advance doc mismatch for '$term'")
                        if (d == DocIdSetIterator.NO_MORE_DOCS) break
                        if (step % 2 == 0) {
                            repeat(peSkip.freq()) { p ->
                                assertEquals(jPeSkip.nextPosition(), peSkip.nextPosition())
                                assertContentEquals(
                                    jPeSkip.payload?.let { BytesRef.deepCopyOf(it).bytes },
                                    peSkip.payload(),
                                    "$codecName skip payload mismatch for '$term' doc $d#$p",
                                )
                            }
                        }
                        step++
                    }
                }

                // Compare BM25 search scores between Apache Lucene 9.12.1 and Kucene
                val kSearcher = IndexSearcher(kReader)
                val jSearcher = JIndexSearcher(jReader)
                for (qTerm in listOf("alpha", "beta", "gamma")) {
                    val kHits = kSearcher.search(TermQuery("body", qTerm), 10)
                    val jHits = jSearcher.search(JTermQuery(Term("body", qTerm)), 10)
                    assertEquals(jHits.scoreDocs.size, kHits.scoreDocs.size)
                    for (i in jHits.scoreDocs.indices) {
                        assertEquals(jHits.scoreDocs[i].doc, kHits.scoreDocs[i].docId)
                        assertEquals(jHits.scoreDocs[i].score, kHits.scoreDocs[i].score.toFloat(), 1e-5f)
                    }
                }
            }
        }
    }

    private fun writeLucene90SegmentInfo(dir: ByteArrayDirectory, seg: ApacheSegmentInfo) {
        val fileName = IndexFileNames.segmentFileName(seg.name, "", "si")
        dir.createOutput(fileName).use { out ->
            CodecUtil.writeIndexHeader(out, "Lucene90SegmentInfo", 0, seg.id, "")
            out.writeInt(seg.version.major)
            out.writeInt(seg.version.minor)
            out.writeInt(seg.version.bugfix)
            val mv = seg.minVersion
            if (mv == null) {
                out.writeByte(0)
            } else {
                out.writeByte(1)
                out.writeInt(mv.major)
                out.writeInt(mv.minor)
                out.writeInt(mv.bugfix)
            }
            out.writeInt(seg.maxDoc)
            out.writeByte(if (seg.isCompoundFile) 1 else 0)
            out.writeMapOfStrings(seg.diagnostics)
            out.writeSetOfStrings(seg.files)
            out.writeMapOfStrings(seg.attributes)
            out.writeVInt(0) // numSortFields
            CodecUtil.writeFooter(out)
        }
    }

    private fun writeLucene90FieldInfos(dir: ByteArrayDirectory, seg: ApacheSegmentInfo, infos: ApacheFieldInfos) {
        val fileName = IndexFileNames.segmentFileName(seg.name, "", "fnm")
        dir.createOutput(fileName).use { out ->
            CodecUtil.writeIndexHeader(out, "Lucene90FieldInfos", 0, seg.id, "")
            out.writeVInt(infos.size)
            for (fi in infos) {
                out.writeString(fi.name)
                out.writeVInt(fi.number)
                var bits = 0
                if (fi.storeTermVectors) bits = bits or 0x1
                if (fi.omitNorms) bits = bits or 0x2
                if (fi.storePayloads) bits = bits or 0x4
                if (fi.isSoftDeletesField) bits = bits or 0x8
                out.writeByte(bits.toByte())
                val indexOptionsByte = when (fi.indexOptions) {
                    ApacheIndexOptions.None -> 0
                    ApacheIndexOptions.Docs -> 1
                    ApacheIndexOptions.DocsAndFreqs, ApacheIndexOptions.DocsAndCustomFreqs -> 2
                    ApacheIndexOptions.DocsAndFreqsAndPositions -> 3
                    ApacheIndexOptions.DocsAndFreqsAndPositionsAndOffsets -> 4
                }
                out.writeByte(indexOptionsByte.toByte())
                out.writeByte(0) // DocValuesType.NONE
                out.writeLong(-1L) // dvGen
                out.writeMapOfStrings(fi.attributes)
                out.writeVInt(0) // pointDims
                out.writeVInt(0) // vectorDimension
                out.writeByte(0) // VectorSimilarityFunction.EUCLIDEAN
            }
            CodecUtil.writeFooter(out)
        }
    }

    @Test
    fun lucene912PostingsReaderDecodesPayloadsAcrossBlocksSkipsAndOffsets() {
        data class Spec(val term: String, val posInc: Int, val start: Int, val end: Int, val payload: ByteArray?)

        fun streamOf(specs: List<Spec>): TokenStream = object : TokenStream() {
            private val termAttr = addAttribute(CharTermAttribute::class.java)
            private val posAttr = addAttribute(PositionIncrementAttribute::class.java)
            private val offAttr = addAttribute(OffsetAttribute::class.java)
            private val payAttr = addAttribute(PayloadAttribute::class.java)
            private var idx = 0

            override fun incrementToken(): Boolean {
                if (idx >= specs.size) return false
                clearAttributes()
                val s = specs[idx++]
                termAttr.append(s.term)
                posAttr.positionIncrement = s.posInc
                offAttr.setOffset(s.start, s.end)
                payAttr.payload = s.payload?.let { BytesRef(it) }
                return true
            }

            override fun reset() {
                super.reset()
                idx = 0
            }
        }

        val luceneDir = ByteBuffersDirectory()
        val payloadFieldType = FieldType(TextField.TYPE_NOT_STORED).apply {
            setIndexOptions(JIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS)
            freeze()
        }
        val plainFieldType = FieldType(TextField.TYPE_NOT_STORED).apply {
            setIndexOptions(JIndexOptions.DOCS_AND_FREQS_AND_POSITIONS)
            freeze()
        }

        IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer()).setCodec(Lucene912Codec())).use { w ->
            val bigPayload = ByteArray(210) { (it * 7 + 3).toByte() }
            for (d in 0 until 240) {
                val tokens = ArrayList<Spec>()
                var offset = 0
                // High-frequency multi-block term across all 240 docs (3+ PFOR blocks + tail VInt block, >450 totalTermFreq)
                val heavyCount = if (d % 3 == 0) 3 else 2
                for (k in 0 until heavyCount) {
                    val payload = when {
                        (d + k) % 5 == 0 -> null
                        d == 135 && k == 1 -> bigPayload
                        k == 0 -> byteArrayOf((d and 0x7F).toByte(), (d ushr 1).toByte())
                        else -> byteArrayOf(0x5A, 0x4B, k.toByte(), (d % 97).toByte())
                    }
                    tokens += Spec("heavy", if (k == 0) 1 else 2, offset, offset + 5, payload)
                    offset += 6
                }
                // Tail-only multi-doc term (< 128 totalTermFreq) with large >128B payload and repeated lengths
                if (d in 10..21) {
                    val tailPayload = when {
                        d == 15 -> bigPayload
                        d % 4 == 0 -> null
                        d % 2 == 0 -> byteArrayOf(0x11, 0x22, 0x33) // repeated length
                        else -> byteArrayOf((d + 1).toByte())
                    }
                    tokens += Spec("tail", 1, offset, offset + 4, tailPayload)
                    offset += 5
                    tokens += Spec("tail", 1, offset, offset + 4, byteArrayOf(0x11, 0x22, 0x33))
                    offset += 5
                }
                // Singleton term with payload
                if (d == 42) {
                    tokens += Spec("single_pay", 1, offset, offset + 6, byteArrayOf(1, 2, 3, 4, 5))
                    offset += 7
                }
                // Singleton term without payload on a payload field
                if (d == 43) {
                    tokens += Spec("single_null", 1, offset, offset + 6, null)
                }

                w.addDocument(
                    Document().apply {
                        add(Field("pfield", streamOf(tokens), payloadFieldType))
                        add(Field("plain", "plainval", plainFieldType))
                    },
                )
            }
            w.forceMerge(1)
            w.commit()
        }

        val kDir = luceneDir.toKucene()
        Lucene9IndexReader.open(kDir).use { kReader ->
            DirectoryReader.open(luceneDir).use { jReader ->
                val kLeaf = kReader.leaves().single().reader
                val jLeaf = jReader.leaves().single().reader()

                val kTerms = kLeaf.terms("pfield")!!.iterator()
                val jTerms = jLeaf.terms("pfield")!!.iterator()

                for (term in listOf("heavy", "tail", "single_pay", "single_null")) {
                    assertTrue(jTerms.seekExact(BytesRef(term)), "Lucene missing $term")
                    assertTrue(kTerms.seekExact(term), "Kucene missing $term")

                    // 1. Full sequential walk comparing doc, freq, pos, offsets, and payload
                    val jp = jTerms.postings(null, org.apache.lucene.index.PostingsEnum.ALL.toInt())
                    val kp = kTerms.postings(PostingsEnum.ALL)
                    while (true) {
                        val jd = jp.nextDoc()
                        val kd = kp.nextDoc()
                        assertEquals(jd, kd, "$term doc mismatch")
                        if (jd == DocIdSetIterator.NO_MORE_DOCS) break
                        assertEquals(jp.freq(), kp.freq(), "$term freq at doc $jd")
                        repeat(jp.freq()) { p ->
                            assertEquals(jp.nextPosition(), kp.nextPosition(), "$term pos#$p at doc $jd")
                            assertEquals(jp.startOffset(), kp.startOffset(), "$term startOffset#$p at doc $jd")
                            assertEquals(jp.endOffset(), kp.endOffset(), "$term endOffset#$p at doc $jd")
                            assertContentEquals(
                                jp.payload?.let { BytesRef.deepCopyOf(it).bytes },
                                kp.payload(),
                                "$term payload#$p at doc $jd",
                            )
                        }
                    }

                    // 2. Skip-doc walk (skip calling nextPosition() on odd docs, plus advance() across blocks)
                    val jp2 = jTerms.postings(null, org.apache.lucene.index.PostingsEnum.ALL.toInt())
                    val kp2 = kTerms.postings(PostingsEnum.ALL)
                    var step = 0
                    while (true) {
                        val nextTarget = if (step % 7 == 5) kp2.docID() + 19 else -1
                        val jd = if (nextTarget > 0) jp2.advance(nextTarget) else jp2.nextDoc()
                        val kd = if (nextTarget > 0) kp2.advance(nextTarget) else kp2.nextDoc()
                        assertEquals(jd, kd, "$term skip/advance doc mismatch")
                        if (jd == DocIdSetIterator.NO_MORE_DOCS) break
                        if (step % 2 == 0) {
                            repeat(jp2.freq()) { p ->
                                assertEquals(jp2.nextPosition(), kp2.nextPosition(), "$term skip pos#$p at doc $jd")
                                assertEquals(jp2.startOffset(), kp2.startOffset(), "$term skip start#$p at doc $jd")
                                assertEquals(jp2.endOffset(), kp2.endOffset(), "$term skip end#$p at doc $jd")
                                assertContentEquals(
                                    jp2.payload?.let { BytesRef.deepCopyOf(it).bytes },
                                    kp2.payload(),
                                    "$term skip payload#$p at doc $jd",
                                )
                            }
                        }
                        step++
                    }
                }

                // 3. Non-payload field returns null payload
                val plainTe = kLeaf.terms("plain")!!.iterator()
                assertTrue(plainTe.seekExact("plainval"))
                val plainPe = plainTe.postings(PostingsEnum.POSITIONS)
                assertEquals(0, plainPe.nextDoc())
                plainPe.nextPosition()
                assertEquals(null, plainPe.payload())
            }
        }
    }
}
