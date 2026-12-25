package com.oddlyclever.kucene.compat.lucene9

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.CompoundDirectory
import com.oddlyclever.kucene.compat.lucene.DocValuesField
import com.oddlyclever.kucene.compat.lucene.DocValuesSkipIndexType
import com.oddlyclever.kucene.compat.lucene.DocValuesType as ApacheDocValuesType
import com.oddlyclever.kucene.compat.lucene.FieldInfo as ApacheFieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos as ApacheFieldInfos
import com.oddlyclever.kucene.compat.lucene.FieldNorms
import com.oddlyclever.kucene.compat.lucene.FieldVectors
import com.oddlyclever.kucene.compat.lucene.HnswGraphData
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions as ApacheIndexOptions
import com.oddlyclever.kucene.compat.lucene.Lucene90CompoundFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90DocValuesFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90LiveDocsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90NormsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90PointsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90StoredFieldsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90TermVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene94FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99FlatVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99HnswVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99SegmentInfoFormat
import com.oddlyclever.kucene.compat.lucene.Lucene9xHnswVectorsFormats
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.Lucene99QuantizedFieldVectors
import com.oddlyclever.kucene.compat.lucene.Lucene99ScalarQuantizedVectorsFormat as SharedScalarQuantizedVectorsFormat
import com.oddlyclever.kucene.compat.lucene.PointsSource
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfo as ApacheSegmentInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfoReader
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.SegmentValueReaders
import com.oddlyclever.kucene.compat.lucene.StoredFieldValue
import com.oddlyclever.kucene.compat.lucene.StoredFieldsReader
import com.oddlyclever.kucene.compat.lucene.StoredValue as ApacheStoredValue
import com.oddlyclever.kucene.compat.lucene.TermVectorsReader
import com.oddlyclever.kucene.compat.lucene.VectorEncoding as ApacheVectorEncoding
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction as ApacheVectorSimilarity
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.Float16
import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesSkipper
import com.oddlyclever.kucene.store.index.DocValuesType as StoreDocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo as StoreFieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos as StoreFieldInfos
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.IndexOptions as StoreIndexOptions
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PointValues
import com.oddlyclever.kucene.store.index.SegmentCodec
import com.oddlyclever.kucene.store.index.SegmentInfo as StoreSegmentInfo
import com.oddlyclever.kucene.store.index.SegmentWriteData
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.StoredValue as StoreStoredValue
import com.oddlyclever.kucene.store.index.TermVectors
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.VectorEncoding as StoreVectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.math.sqrt

/**
 * [SegmentCodec] implementing Apache Lucene 9.12 read/write compatibility (`Lucene912`) along with
 * read-only support for earlier Apache Lucene 9.x codecs (`Lucene90`, `Lucene91`, `Lucene92`,
 * `Lucene94`, `Lucene95`, and `Lucene99`).
 */
public class Lucene9SegmentCodec(
    /** Whether written segments pack per-segment files into `.cfs` / `.cfe` compound files. */
    public val useCompoundFile: Boolean = false,
    /** Whether written float vector fields also emit `Lucene99ScalarQuantizedVectorsFormat` files. */
    public val scalarQuantizeVectors: Boolean = false,
    /** Bit depth (`7` or `4`) when [scalarQuantizeVectors] is enabled. */
    public val quantizationBits: Int = 7,
    /** Whether 4-bit quantized vectors pack two dimensions per byte (`compress = true`). */
    public val compressQuantizedVectors: Boolean = false,
) : SegmentCodec {
    override val name: String = CODEC_NAME

    /**
     * Writes [data] as one Lucene 9.12 segment. [SegmentWriteData] carries no doc values or term vectors, so a field
     * that declares either is refused: its segment would name files that do not exist, which Lucene cannot open.
     */
    override fun writeSegment(directory: Directory, data: SegmentWriteData): StoreSegmentInfo {
        for (fi in data.fieldInfos.infos) {
            require(fi.docValuesType == StoreDocValuesType.NONE && !fi.storeTermVector) {
                "field '${fi.name}' declares doc values or term vectors, which the Lucene 9 writer does not write"
            }
        }
        val segName = data.segmentInfo.name
        val segId = data.segmentInfo.id
        val maxDoc = data.segmentInfo.maxDoc

        val activePostingsFields = data.termsByField.entries
            .filter { (_, terms) -> terms.values.any { it.isNotEmpty() } }
            .map { it.key }
            .toSet()

        val activeVectorFields = data.vectorsByField.entries
            .filter { (_, vecs) -> vecs.isNotEmpty() }
            .map { it.key }
            .toSet()

        val vectorFormatName = if (scalarQuantizeVectors) {
            KnnFormatNames.LUCENE99_HNSW_SCALAR_QUANTIZED
        } else {
            KnnFormatNames.LUCENE99_HNSW
        }

        val apacheFieldInfos = ApacheFieldInfos(
            data.fieldInfos.infos.map { fi ->
                val attrs = LinkedHashMap(fi.attributes)
                if (fi.name in activePostingsFields && fi.indexOptions != StoreIndexOptions.NONE) {
                    attrs[PER_FIELD_POSTINGS_FORMAT_KEY] = CODEC_NAME
                    attrs[PER_FIELD_POSTINGS_SUFFIX_KEY] = "0"
                }
                if (fi.name in activeVectorFields && fi.hasVectors) {
                    attrs[PER_FIELD_VECTORS_FORMAT_KEY] = vectorFormatName
                    attrs[PER_FIELD_VECTORS_SUFFIX_KEY] = "0"
                }
                fi.toApache(attrs)
            },
        )

        val segAttributes = LinkedHashMap(data.segmentInfo.attributes).apply {
            this[Lucene90StoredFieldsFormat.MODE_KEY] = Lucene90StoredFieldsFormat.BEST_SPEED
        }

        val baseSegInfo = ApacheSegmentInfo(
            name = segName,
            id = segId,
            version = LuceneVersion.LUCENE_9_12_0,
            minVersion = LuceneVersion.LUCENE_9_12_0,
            maxDoc = maxDoc,
            isCompoundFile = false,
            hasBlocks = false,
            diagnostics = data.segmentInfo.diagnostics,
            files = emptySet(),
            attributes = segAttributes,
            codecName = CODEC_NAME,
        )

        val writtenFiles = LinkedHashSet<String>()

        // 1. Field infos (.fnm)
        writtenFiles += Lucene94FieldInfosFormat.write(
            directory,
            baseSegInfo,
            apacheFieldInfos,
            Lucene94FieldInfosFormat.FORMAT_PARENT_FIELD,
        )

        // 2. Stored fields (.fdt, .fdx, .fdm)
        val storedDocs = List(maxDoc) { docId ->
            val doc = data.storedDocuments.getOrNull(docId) ?: StoredDocument()
            doc.fields.map { entry ->
                val fi = apacheFieldInfos[entry.name]
                    ?: throw IllegalArgumentException("Stored field '${entry.name}' missing from FieldInfos")
                StoredFieldValue(fi.number, entry.value.toApache())
            }
        }
        Lucene90StoredFieldsFormat.write(directory, baseSegInfo, storedDocs)
        writtenFiles += IndexFileNames.segmentFileName(segName, "", Lucene90StoredFieldsFormat.META_EXTENSION)
        writtenFiles += IndexFileNames.segmentFileName(segName, "", Lucene90StoredFieldsFormat.FIELDS_EXTENSION)
        writtenFiles += IndexFileNames.segmentFileName(segName, "", Lucene90StoredFieldsFormat.INDEX_EXTENSION)

        // 3. Norms (.nvd, .nvm)
        val normsMap = LinkedHashMap<Int, FieldNorms>()
        for (fi in apacheFieldInfos) {
            if (!fi.hasNorms) continue
            val raw = data.normsByField[fi.name]
            if (raw != null) {
                require(raw.size == maxDoc) {
                    "Norms array for '${fi.name}' has ${raw.size} entries, expected maxDoc=$maxDoc"
                }
                val docList = ArrayList<Int>(maxDoc)
                val valList = ArrayList<Long>(maxDoc)
                for (docId in 0 until maxDoc) {
                    if (raw[docId] != 0L) {
                        docList += docId
                        valList += raw[docId]
                    }
                }
                normsMap[fi.number] = FieldNorms(docList.toIntArray(), valList.toLongArray())
            } else {
                normsMap[fi.number] = FieldNorms(IntArray(0), LongArray(0))
            }
        }
        if (normsMap.isNotEmpty()) {
            Lucene90NormsFormat.write(directory, baseSegInfo, normsMap)
            writtenFiles += IndexFileNames.segmentFileName(segName, "", Lucene90NormsFormat.DATA_EXTENSION)
            writtenFiles += IndexFileNames.segmentFileName(segName, "", Lucene90NormsFormat.METADATA_EXTENSION)
        }

        // 4. Inverted postings & BlockTree dictionary
        if (activePostingsFields.isNotEmpty()) {
            val postingsSuffix = "${CODEC_NAME}_0"
            Lucene912PostingsWriter(directory, baseSegInfo, apacheFieldInfos, postingsSuffix).use { postingsWriter ->
                Lucene90BlockTreeTermsWriter(directory, baseSegInfo, apacheFieldInfos, postingsWriter, postingsSuffix).use { blockTreeWriter ->
                    blockTreeWriter.write(
                        data.termsByField.filterKeys { it in activePostingsFields },
                        normsMap,
                    )
                    writtenFiles.addAll(postingsWriter.createdFiles)
                    writtenFiles.addAll(blockTreeWriter.createdFiles)
                }
            }
        }

        // 5. KNN vectors (flat + HNSW, and optionally scalar-quantized)
        if (activeVectorFields.isNotEmpty()) {
            val vectorSuffix = "${vectorFormatName}_0"
            val fieldsAndGraphs = ArrayList<Pair<FieldVectors, HnswGraphData?>>()
            val fieldVectorsOnly = ArrayList<FieldVectors>()
            for (fi in apacheFieldInfos) {
                if (!fi.vectorDimension.let { it > 0 } || fi.name !in activeVectorFields) continue
                val pairs = data.vectorsByField[fi.name].orEmpty().sortedBy { it.first }
                val docs = IntArray(pairs.size) { pairs[it].first }
                val vecs = pairs.map { it.second }
                val fv = FieldVectors(
                    fieldNumber = fi.number,
                    encoding = fi.vectorEncoding,
                    similarity = fi.vectorSimilarity,
                    dimension = fi.vectorDimension,
                    docs = docs,
                    floatVectors = if (fi.vectorEncoding == ApacheVectorEncoding.Float32) vecs else null,
                    byteVectors = if (fi.vectorEncoding == ApacheVectorEncoding.Byte) {
                        vecs.map { floats -> ByteArray(floats.size) { idx -> floats[idx].toInt().toByte() } }
                    } else {
                        null
                    },
                )
                fieldVectorsOnly += fv
                fieldsAndGraphs += fv to buildConnectedLevel0Graph(vecs, fi.vectorSimilarity)
            }

            if (scalarQuantizeVectors) {
                Lucene99ScalarQuantizedVectorsFormat.write(
                    directory,
                    baseSegInfo,
                    fieldVectorsOnly,
                    vectorSuffix,
                    bits = quantizationBits,
                    compress = compressQuantizedVectors,
                )
                writtenFiles += IndexFileNames.segmentFileName(segName, vectorSuffix, Lucene99ScalarQuantizedVectorsFormat.META_EXTENSION)
                writtenFiles += IndexFileNames.segmentFileName(segName, vectorSuffix, Lucene99ScalarQuantizedVectorsFormat.VECTOR_DATA_EXTENSION)
            } else {
                Lucene99FlatVectorsFormat.write(directory, baseSegInfo, fieldVectorsOnly, vectorSuffix)
            }
            writtenFiles += IndexFileNames.segmentFileName(segName, vectorSuffix, Lucene99FlatVectorsFormat.META_EXTENSION)
            writtenFiles += IndexFileNames.segmentFileName(segName, vectorSuffix, Lucene99FlatVectorsFormat.VECTOR_DATA_EXTENSION)

            Lucene99HnswVectorsFormat.write(
                directory,
                baseSegInfo,
                fieldsAndGraphs,
                vectorSuffix,
                version = Lucene99HnswVectorsFormat.VERSION_START,
            )
            writtenFiles += IndexFileNames.segmentFileName(segName, vectorSuffix, Lucene99HnswVectorsFormat.META_EXTENSION)
            writtenFiles += IndexFileNames.segmentFileName(segName, vectorSuffix, Lucene99HnswVectorsFormat.VECTOR_INDEX_EXTENSION)
        }

        // 6. Optional compound file packing + SegmentInfo (.si)
        val finalFiles: Set<String>
        if (useCompoundFile) {
            Lucene90CompoundFormat.write(directory, baseSegInfo.copy(files = writtenFiles))
            for (f in writtenFiles) {
                directory.deleteFile(f)
            }
            finalFiles = linkedSetOf(
                IndexFileNames.segmentFileName(segName, "", Lucene90CompoundFormat.DATA_EXTENSION),
                IndexFileNames.segmentFileName(segName, "", Lucene90CompoundFormat.ENTRIES_EXTENSION),
                IndexFileNames.segmentFileName(segName, "", Lucene99SegmentInfoFormat.SI_EXTENSION),
            )
        } else {
            finalFiles = linkedSetOf<String>().apply {
                addAll(writtenFiles)
                add(IndexFileNames.segmentFileName(segName, "", Lucene99SegmentInfoFormat.SI_EXTENSION))
            }
        }

        val finalSegInfo = baseSegInfo.copy(
            isCompoundFile = useCompoundFile,
            files = finalFiles,
        )
        Lucene99SegmentInfoFormat.write(directory, finalSegInfo)

        return data.segmentInfo.copy(
            codecName = CODEC_NAME,
            files = finalFiles,
            attributes = segAttributes,
        )
    }

    override fun openReader(directory: Directory, segmentInfo: StoreSegmentInfo, liveDocs: Bits?): LeafReader {
        val si = segmentInfoReader.read(directory, segmentInfo.codecName, segmentInfo.name, segmentInfo.id)
            .copy(codecName = segmentInfo.codecName)
        return Lucene9LeafReader.open(directory, si, delCount = 0, liveDocs = liveDocs, fieldInfosGen = -1L)
    }

    private fun buildConnectedLevel0Graph(
        vectors: List<FloatArray>,
        similarity: ApacheVectorSimilarity,
        maxConn: Int = 16,
    ): HnswGraphData {
        val n = vectors.size
        if (n == 0) {
            return HnswGraphData(maxConn, listOf(IntArray(0)), listOf(emptyList()))
        }
        val nodes = IntArray(n) { it }
        val adj = List(n) { src ->
            if (n == 1) {
                IntArray(0)
            } else {
                val neighborLimit = minOf(maxConn, n - 1)
                val scored = (0 until n)
                    .filter { it != src }
                    .map { dst -> dst to scoreSimilarity(vectors[src], vectors[dst], similarity) }
                    .sortedByDescending { it.second }
                    .take(neighborLimit)
                    .map { it.first }
                    .toMutableSet()
                // Guarantee connectivity around the ring so entry node 0 reaches all ordinals.
                if (scored.size < maxConn) scored += (src + 1) % n
                if (scored.size < maxConn) scored += (src - 1 + n) % n
                scored.filter { it != src }.sorted().toIntArray()
            }
        }
        return HnswGraphData(maxConn, listOf(nodes), listOf(adj))
    }

    private fun scoreSimilarity(a: FloatArray, b: FloatArray, sim: ApacheVectorSimilarity): Float = when (sim) {
        ApacheVectorSimilarity.Euclidean -> {
            var sum = 0f
            for (i in a.indices) {
                val d = a[i] - b[i]
                sum += d * d
            }
            1f / (1f + sum)
        }
        ApacheVectorSimilarity.DotProduct -> {
            var dot = 0f
            for (i in a.indices) dot += a[i] * b[i]
            dot
        }
        ApacheVectorSimilarity.Cosine -> {
            var dot = 0.0
            var na = 0.0
            var nb = 0.0
            for (i in a.indices) {
                dot += a[i].toDouble() * b[i].toDouble()
                na += a[i].toDouble() * a[i].toDouble()
                nb += b[i].toDouble() * b[i].toDouble()
            }
            val denom = sqrt(na) * sqrt(nb)
            if (denom == 0.0) 0f else (dot / denom).toFloat()
        }
        ApacheVectorSimilarity.MaximumInnerProduct -> {
            var dot = 0f
            for (i in a.indices) dot += a[i] * b[i]
            dot
        }
    }

    public companion object {
        /** Codec name written by Lucene 9.12. */
        public const val CODEC_NAME: String = "Lucene912"

        /** Read-only earlier Lucene 9.x codec names supported by [Lucene9IndexReader]. */
        public val SUPPORTED_READ_CODECS: Set<String> = setOf(
            "Lucene90",
            "Lucene91",
            "Lucene92",
            "Lucene94",
            "Lucene95",
            "Lucene99",
            "Lucene912",
        )

        internal const val PER_FIELD_POSTINGS_FORMAT_KEY = "PerFieldPostingsFormat.format"
        internal const val PER_FIELD_POSTINGS_SUFFIX_KEY = "PerFieldPostingsFormat.suffix"
        internal const val PER_FIELD_VECTORS_FORMAT_KEY = "PerFieldKnnVectorsFormat.format"
        internal const val PER_FIELD_VECTORS_SUFFIX_KEY = "PerFieldKnnVectorsFormat.suffix"

        /** [SegmentInfoReader] handling all Apache Lucene 9.0–9.12 `.si` formats. */
        public val segmentInfoReader: SegmentInfoReader = SegmentInfoReader { dir, codecName, segmentName, segmentId ->
            when (codecName) {
                "Lucene90", "Lucene91", "Lucene92", "Lucene94", "Lucene95" ->
                    Lucene90SegmentInfoFormat.read(dir, segmentName, segmentId)
                "Lucene99", "Lucene912" ->
                    Lucene99SegmentInfoFormat.read(dir, segmentName, segmentId)
                else ->
                    throw IllegalArgumentException(
                        "Unsupported codec '$codecName' for Lucene 9 reader (expected one of $SUPPORTED_READ_CODECS)",
                    )
            }
        }
    }
}

internal object KnnFormatNames {
    const val LUCENE99_HNSW = "Lucene99HnswVectorsFormat"
    const val LUCENE99_HNSW_SCALAR_QUANTIZED = "Lucene99HnswScalarQuantizedVectorsFormat"
}

/**
 * Opens Apache Lucene 9.0–9.12 commit points (`segments_N`) as composite [IndexReader]s compatible
 * with `:kucene-core`'s `IndexSearcher`.
 */
public object Lucene9IndexReader {
    /**
     * Opens the latest committed `segments_N` in [directory], loading all leaves, live-docs deletion
     * bitsets, terms dictionaries, norms, stored fields, doc values (committed doc-values updates
     * included), points, term vectors, and vectors.
     */
    public fun open(directory: Directory): IndexReader {
        val infos = SegmentInfos.readLatestCommit(
            dir = directory,
            segmentInfoReader = Lucene9SegmentCodec.segmentInfoReader,
            maxFormat = SegmentInfos.VERSION_86,
        )
        val leaves = ArrayList<LeafReaderContext>(infos.segments.size)
        var docBase = 0
        try {
            for ((ord, commitInfo) in infos.segments.withIndex()) {
                val liveDocs = if (commitInfo.delGen != -1L) {
                    val apacheLive = Lucene90LiveDocsFormat.read(directory, commitInfo)
                    object : Bits {
                        override val length: Int get() = apacheLive.maxDoc
                        override fun get(index: Int): Boolean = apacheLive.isLive(index)
                    }
                } else {
                    null
                }
                val leaf = Lucene9LeafReader.open(directory, commitInfo.info, commitInfo.delCount, liveDocs, commitInfo.fieldInfosGen)
                leaves += LeafReaderContext(leaf, ord, docBase)
                docBase += leaf.maxDoc
            }
        } catch (t: Throwable) {
            for (ctx in leaves) {
                runCatching { ctx.reader.close() }
            }
            throw t
        }
        return Lucene9CompositeIndexReader(leaves)
    }
}

/**
 * Convenience writer creating complete Apache Lucene 9.12 commits (`segments_N` + segment files).
 */
public object Lucene9IndexWriter {
    /**
     * Writes each segment in [segments] using [codec] and atomically commits `segments_N` via
     * [SegmentInfos.VERSION_86] (two-phase `pending_segments_N` -> `segments_N` rename).
     */
    public fun writeIndex(
        directory: Directory,
        segments: List<SegmentWriteData>,
        codec: Lucene9SegmentCodec = Lucene9SegmentCodec(),
        userData: Map<String, String> = emptyMap(),
    ): SegmentInfos {
        val infos = SegmentInfos(indexCreatedVersionMajor = 9)
        infos.userData = userData
        infos.version = 1L
        infos.counter = segments.size.toLong()
        for (segData in segments) {
            val writtenInfo = codec.writeSegment(directory, segData)
            val apacheInfo = ApacheSegmentInfo(
                name = writtenInfo.name,
                id = writtenInfo.id,
                version = LuceneVersion.LUCENE_9_12_0,
                minVersion = LuceneVersion.LUCENE_9_12_0,
                maxDoc = writtenInfo.maxDoc,
                isCompoundFile = codec.useCompoundFile,
                hasBlocks = false,
                diagnostics = writtenInfo.diagnostics,
                files = writtenInfo.files,
                attributes = writtenInfo.attributes,
                codecName = codec.name,
            )
            infos.segments += SegmentCommitInfo(
                info = apacheInfo,
                id = CodecUtil.ID_LENGTH.let { IndexFileNames.randomId() },
            )
        }
        infos.commit(directory, SegmentInfos.VERSION_86, LuceneVersion.LUCENE_9_12_0)
        return infos
    }
}

/**
 * Read-only [LeafReader] over a single Lucene 9.0–9.12 segment (compound or standalone).
 *
 * It has no [vectorGraph], so kNN search over it compares every vector: exact, but slower than Lucene's graph search.
 */
public class Lucene9LeafReader private constructor(
    override val maxDoc: Int,
    override val numDocs: Int,
    override val liveDocs: Bits?,
    override val fieldInfos: StoreFieldInfos,
    private val apacheFieldInfos: ApacheFieldInfos,
    private val compoundDir: CompoundDirectory?,
    private val blockTreeReaders: Map<String, Lucene90BlockTreeTermsReader>,
    private val normsByField: Map<String, FieldNorms>,
    private val storedFieldsReader: StoredFieldsReader,
    private val vectorsByField: Map<String, FloatVectorValues>,
    private val byteVectorsByField: Map<String, ByteVectorValues>,
    private val quantizedByField: Map<String, QuantizedFieldVectors>,
    /** Reads the quantized vectors, by field number, in the form that scores them as Lucene does. */
    private val readQuantizedScorers: (suffix: String) -> Map<Int, Lucene99QuantizedFieldVectors>,
    docValues: Map<Int, DocValuesField>,
    private val points: PointsSource?,
    private val termVectorsReader: TermVectorsReader?,
) : LeafReader() {
    private val values = SegmentValueReaders(apacheFieldInfos, docValues, points, termVectorsReader)
    private val quantizedScorers = HashMap<String, Map<Int, Lucene99QuantizedFieldVectors>>()

    override fun terms(field: String): Terms? {
        val fi = apacheFieldInfos[field] ?: return null
        if (fi.indexOptions == ApacheIndexOptions.None) return null
        val suffix = postingsSuffixForField(fi, defaultCodecName = "")
        val reader = blockTreeReaders[suffix] ?: return null
        return reader.terms(field)
    }

    override fun norms(field: String): NumericDocValues? {
        val fieldNorms = normsByField[field] ?: return null
        return FieldNormsDocValues(fieldNorms)
    }

    override fun storedFields(): StoredFields {
        return object : StoredFields {
            override fun document(docId: Int): StoredDocument {
                val values = storedFieldsReader.document(docId)
                val entries = values.mapNotNull { sfv ->
                    val fi = apacheFieldInfos.byNumber(sfv.fieldNumber) ?: return@mapNotNull null
                    StoredFieldEntry(fi.name, sfv.value.toStore())
                }
                return StoredDocument(entries)
            }
        }
    }

    override fun numericDocValues(field: String): NumericDocValues? = values.numericDocValues(field)

    override fun binaryDocValues(field: String): BinaryDocValues? = values.binaryDocValues(field)

    override fun sortedDocValues(field: String): SortedDocValues? = values.sortedDocValues(field)

    override fun sortedSetDocValues(field: String): SortedSetDocValues? = values.sortedSetDocValues(field)

    override fun sortedNumericDocValues(field: String): SortedNumericDocValues? = values.sortedNumericDocValues(field)

    override fun singleValuedNumericDocValues(field: String): NumericDocValues? = values.singleValuedNumericDocValues(field)

    override fun docValuesSkipper(field: String): DocValuesSkipper? = values.docValuesSkipper(field)

    override fun pointValues(field: String): PointValues? = values.pointValues(field)

    override fun longPointRange(field: String, minValue: Long, maxValue: Long): DocIdSetIterator? =
        values.longPointRange(field, minValue, maxValue)

    override fun doublePointRange(field: String, minValue: Double, maxValue: Double): DocIdSetIterator? =
        values.doublePointRange(field, minValue, maxValue)

    override fun latLonPoints(field: String, boxes: List<IntArray>, accept: (lat: Int, lon: Int) -> Boolean): DocIdSetIterator? =
        values.latLonPoints(field, boxes, accept)

    override fun visitPoints(field: String, visit: (docId: Int, packedValue: ByteArray) -> Unit): Boolean =
        values.visitPoints(field, visit)

    override fun termVectors(): TermVectors = values.termVectors()

    /** Returns [field]'s vectors as floats; the components of a byte vector field are converted one by one. */
    override fun floatVectorValues(field: String): FloatVectorValues? = vectorsByField[field]

    override fun byteVectorValues(field: String): ByteVectorValues? = byteVectorsByField[field]

    override fun floatVectorScorer(field: String, target: FloatArray): ((Int) -> Float)? {
        if (field !in quantizedByField) return null
        val info = apacheFieldInfos[field] ?: return null
        val suffix = "${KnnFormatNames.LUCENE99_HNSW_SCALAR_QUANTIZED}_${info.attributes[Lucene9SegmentCodec.PER_FIELD_VECTORS_SUFFIX_KEY]}"
        val vectors = quantizedScorers.getOrPut(suffix) { readQuantizedScorers(suffix) }[info.number]
        return vectors?.takeIf { it.hasQuantizer }?.scorer(target)
    }

    /**
     * Returns scalar-quantized vector data (`.vemq`/`.veq`) for [field] when present, or `null`.
     */
    public fun quantizedVectorValues(field: String): QuantizedFieldVectors? = quantizedByField[field]

    override fun close() {
        var firstErr: Throwable? = null
        val resources = buildList<AutoCloseable> {
            add(storedFieldsReader)
            addAll(blockTreeReaders.values.distinct())
            points?.let(::add)
            termVectorsReader?.let(::add)
            compoundDir?.let(::add)
        }
        for (res in resources) {
            try {
                res.close()
            } catch (t: Throwable) {
                if (firstErr == null) firstErr = t else firstErr.addSuppressed(t)
            }
        }
        if (firstErr != null) throw firstErr
    }

    internal companion object {
        fun open(
            directory: Directory,
            segment: ApacheSegmentInfo,
            delCount: Int,
            liveDocs: Bits?,
            fieldInfosGen: Long,
        ): Lucene9LeafReader {
            val compound = if (segment.isCompoundFile) Lucene90CompoundFormat.open(directory, segment) else null
            val segDir: Directory = compound ?: directory
            var storedReader: StoredFieldsReader? = null
            var points: PointsSource? = null
            var termVectors: TermVectorsReader? = null
            val blockTreeBySuffix = LinkedHashMap<String, Lucene90BlockTreeTermsReader>()
            try {
                // A doc-values update leaves newer field infos beside the segment, outside any compound file.
                val infosDir = if (fieldInfosGen == -1L) segDir else directory
                val infosSuffix = if (fieldInfosGen == -1L) "" else fieldInfosGen.toString(36)
                val apacheFieldInfos = when (segment.codecName) {
                    "Lucene90", "Lucene91", "Lucene92" -> Lucene90FieldInfosFormat.read(infosDir, segment, infosSuffix)
                    else -> Lucene94FieldInfosFormat.read(infosDir, segment, infosSuffix)
                }
                val storeFieldInfos = StoreFieldInfos(apacheFieldInfos.map { it.toStore() })

                storedReader = Lucene90StoredFieldsFormat.open(segDir, segment)

                val normsByField = LinkedHashMap<String, FieldNorms>()
                if (apacheFieldInfos.any { it.hasNorms }) {
                    val byNumber = Lucene90NormsFormat.read(segDir, segment)
                    for ((num, fn) in byNumber) {
                        val fi = apacheFieldInfos.byNumber(num) ?: continue
                        normsByField[fi.name] = fn
                    }
                }

                // Open each (postingsFormat, suffix) group referenced by indexed fields.
                for (fi in apacheFieldInfos) {
                    if (fi.indexOptions == ApacheIndexOptions.None) continue
                    val format = fi.attributes[Lucene9SegmentCodec.PER_FIELD_POSTINGS_FORMAT_KEY]
                        ?: defaultPostingsFormatForCodec(segment.codecName)
                    val suffix = postingsSuffixForField(fi, segment.codecName)
                    if (suffix.isEmpty() && !fileExists(segDir, IndexFileNames.segmentFileName(segment.name, suffix, Lucene90BlockTreeConstants.TERMS_META_EXTENSION))) {
                        continue
                    }
                    // Skip fields recorded in FieldInfos that produced zero terms (absent .tmd for that suffix).
                    val tmdFile = IndexFileNames.segmentFileName(segment.name, suffix, Lucene90BlockTreeConstants.TERMS_META_EXTENSION)
                    if (!fileExists(segDir, tmdFile)) continue
                    if (!blockTreeBySuffix.containsKey(suffix)) {
                        val postingsReader: PostingsReaderContract = when (format) {
                            "Lucene912" -> Lucene912PostingsReader(segDir, segment, apacheFieldInfos, suffix)
                            "Lucene99" -> LegacyLucene9PostingsReader(segDir, segment, apacheFieldInfos, suffix, isLucene99 = true)
                            "Lucene90" -> LegacyLucene9PostingsReader(segDir, segment, apacheFieldInfos, suffix, isLucene99 = false)
                            else -> throw CorruptIndexException("Unsupported Lucene 9 postings format '$format'")
                        }
                        blockTreeBySuffix[suffix] = Lucene90BlockTreeTermsReader(
                            segDir,
                            segment,
                            apacheFieldInfos,
                            postingsReader,
                            suffix,
                        )
                    }
                }

                val docValues = Lucene90DocValuesFormat.readFields(directory, segDir, segment, apacheFieldInfos)
                if (apacheFieldInfos.any { it.pointDimensionCount > 0 }) {
                    points = Lucene90PointsFormat.open(segDir, segment, apacheFieldInfos)
                }
                if (apacheFieldInfos.any { it.storeTermVectors }) {
                    termVectors = Lucene90TermVectorsFormat.open(segDir, segment, apacheFieldInfos)
                }

                // Read the vectors of every 9.x format: 9.0-9.8 HNSW, and 9.9+ flat / scalar-quantized.
                val vectorsByField = LinkedHashMap<String, FloatVectorValues>()
                val byteVectorsByField = LinkedHashMap<String, ByteVectorValues>()
                val quantizedByField = LinkedHashMap<String, QuantizedFieldVectors>()
                val seenVecSuffixes = HashSet<String>()
                for (fi in apacheFieldInfos) {
                    if (fi.vectorDimension <= 0) continue
                    val vecFormat = fi.attributes[Lucene9SegmentCodec.PER_FIELD_VECTORS_FORMAT_KEY] ?: continue
                    val suffixIdx = fi.attributes[Lucene9SegmentCodec.PER_FIELD_VECTORS_SUFFIX_KEY] ?: continue
                    val vecSuffix = "${vecFormat}_$suffixIdx"
                    if (!seenVecSuffixes.add(vecSuffix)) continue
                    when (vecFormat) {
                        in Lucene9xHnswVectorsFormats.FORMAT_NAMES -> {
                            for ((num, data) in Lucene9xHnswVectorsFormats.read(segDir, segment, vecFormat, vecSuffix)) {
                                val targetFi = apacheFieldInfos.byNumber(num) ?: continue
                                vectorsByField[targetFi.name] = ApacheFieldFloatVectorValues(data.vectors)
                                if (data.vectors.encoding == ApacheVectorEncoding.Byte) {
                                    byteVectorsByField[targetFi.name] = ApacheFieldByteVectorValues(data.vectors)
                                }
                            }
                        }
                        KnnFormatNames.LUCENE99_HNSW -> {
                            val vemf = IndexFileNames.segmentFileName(segment.name, vecSuffix, Lucene99FlatVectorsFormat.META_EXTENSION)
                            if (fileExists(segDir, vemf)) {
                                val flatMap = Lucene99FlatVectorsFormat.read(segDir, segment, vecSuffix)
                                for ((num, fv) in flatMap) {
                                    val targetFi = apacheFieldInfos.byNumber(num) ?: continue
                                    vectorsByField[targetFi.name] = ApacheFieldFloatVectorValues(fv)
                                    if (fv.encoding == ApacheVectorEncoding.Byte) {
                                        byteVectorsByField[targetFi.name] = ApacheFieldByteVectorValues(fv)
                                    }
                                }
                            }
                        }
                        KnnFormatNames.LUCENE99_HNSW_SCALAR_QUANTIZED -> {
                            val vemq = IndexFileNames.segmentFileName(segment.name, vecSuffix, Lucene99ScalarQuantizedVectorsFormat.META_EXTENSION)
                            val vemf = IndexFileNames.segmentFileName(segment.name, vecSuffix, Lucene99FlatVectorsFormat.META_EXTENSION)
                            val rawMap = if (fileExists(segDir, vemf)) {
                                Lucene99FlatVectorsFormat.read(segDir, segment, vecSuffix)
                            } else {
                                emptyMap()
                            }
                            if (fileExists(segDir, vemq)) {
                                val qMap = Lucene99ScalarQuantizedVectorsFormat.read(segDir, segment, vecSuffix)
                                for ((num, qv) in qMap) {
                                    val targetFi = apacheFieldInfos.byNumber(num) ?: continue
                                    quantizedByField[targetFi.name] = qv
                                    val raw = rawMap[num]
                                    vectorsByField[targetFi.name] = if (raw != null && raw.docs.isNotEmpty()) {
                                        ApacheFieldFloatVectorValues(raw)
                                    } else {
                                        DequantizedFloatVectorValues(qv)
                                    }
                                }
                            }
                        }
                    }
                }

                return Lucene9LeafReader(
                    maxDoc = segment.maxDoc,
                    numDocs = segment.maxDoc - delCount,
                    liveDocs = liveDocs,
                    fieldInfos = storeFieldInfos,
                    apacheFieldInfos = apacheFieldInfos,
                    compoundDir = compound,
                    blockTreeReaders = blockTreeBySuffix,
                    normsByField = normsByField,
                    storedFieldsReader = storedReader,
                    vectorsByField = vectorsByField,
                    byteVectorsByField = byteVectorsByField,
                    quantizedByField = quantizedByField,
                    readQuantizedScorers = { suffix -> SharedScalarQuantizedVectorsFormat.read(segDir, segment, suffix) },
                    docValues = docValues,
                    points = points,
                    termVectorsReader = termVectors,
                )
            } catch (t: Throwable) {
                runCatching { storedReader?.close() }
                runCatching { points?.close() }
                runCatching { termVectors?.close() }
                for (r in blockTreeBySuffix.values.distinct()) runCatching { r.close() }
                runCatching { compound?.close() }
                throw t
            }
        }

        private fun fileExists(dir: Directory, name: String): Boolean =
            try {
                dir.fileLength(name) >= 0L
            } catch (_: Throwable) {
                false
            }

        private fun defaultPostingsFormatForCodec(codecName: String): String = when (codecName) {
            "Lucene90", "Lucene91", "Lucene92", "Lucene94", "Lucene95" -> "Lucene90"
            "Lucene99" -> "Lucene912"
            "Lucene912" -> "Lucene912"
            else -> codecName
        }

        private fun postingsSuffixForField(fi: ApacheFieldInfo, defaultCodecName: String): String {
            val fmt = fi.attributes[Lucene9SegmentCodec.PER_FIELD_POSTINGS_FORMAT_KEY]
                ?: defaultPostingsFormatForCodec(defaultCodecName)
            val idx = fi.attributes[Lucene9SegmentCodec.PER_FIELD_POSTINGS_SUFFIX_KEY] ?: return ""
            return "${fmt}_$idx"
        }
    }
}

private class Lucene9CompositeIndexReader(
    private val leafContexts: List<LeafReaderContext>,
) : IndexReader() {
    override fun leaves(): List<LeafReaderContext> = leafContexts

    override fun doClose() {
        var firstError: Throwable? = null
        for (ctx in leafContexts) {
            try {
                ctx.reader.close()
            } catch (t: Throwable) {
                if (firstError == null) firstError = t else firstError.addSuppressed(t)
            }
        }
        if (firstError != null) throw firstError
    }
}

private class FieldNormsDocValues(private val norms: FieldNorms) : NumericDocValues() {
    private var cursor = -1

    override fun docID(): Int = when {
        cursor < 0 -> -1
        cursor >= norms.docs.size -> NO_MORE_DOCS
        else -> norms.docs[cursor]
    }

    override fun nextDoc(): Int {
        cursor++
        return docID()
    }

    override fun advance(target: Int): Int {
        var lo = maxOf(0, cursor + 1)
        var hi = norms.docs.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (norms.docs[mid] < target) lo = mid + 1 else hi = mid - 1
        }
        cursor = lo
        return docID()
    }

    override fun advanceExact(target: Int): Boolean {
        var lo = 0
        var hi = norms.docs.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val d = norms.docs[mid]
            when {
                d < target -> lo = mid + 1
                d > target -> hi = mid - 1
                else -> {
                    cursor = mid
                    return true
                }
            }
        }
        cursor = lo
        return false
    }

    override fun longValue(): Long = norms.values[cursor]

    override fun cost(): Long = norms.docs.size.toLong()
}

private class ApacheFieldFloatVectorValues(private val fv: FieldVectors) : FloatVectorValues() {
    override fun dimension(): Int = fv.dimension
    override fun size(): Int = fv.docs.size
    override fun vectorValue(ord: Int): FloatArray = when (fv.encoding) {
        ApacheVectorEncoding.Float32 -> fv.floatVectors!![ord]
        ApacheVectorEncoding.Byte -> {
            val bytes = fv.byteVectors!![ord]
            FloatArray(fv.dimension) { i -> bytes[i].toFloat() }
        }
        ApacheVectorEncoding.Float16 -> Float16.toFloatArray(fv.float16Vectors!![ord])
    }
    override fun ordToDoc(ord: Int): Int = fv.docs[ord]
}

private class ApacheFieldByteVectorValues(private val fv: FieldVectors) : ByteVectorValues() {
    override fun dimension(): Int = fv.dimension
    override fun size(): Int = fv.docs.size
    override fun vectorValue(ord: Int): ByteArray = fv.byteVectors!![ord]
    override fun ordToDoc(ord: Int): Int = fv.docs[ord]
}

private class DequantizedFloatVectorValues(private val qv: QuantizedFieldVectors) : FloatVectorValues() {
    override fun dimension(): Int = qv.dimension
    override fun size(): Int = qv.docs.size
    override fun vectorValue(ord: Int): FloatArray = qv.dequantizedVectors[ord]
    override fun ordToDoc(ord: Int): Int = qv.docs[ord]
}

private fun StoreFieldInfo.toApache(attributes: Map<String, String>): ApacheFieldInfo = ApacheFieldInfo(
    name = name,
    number = number,
    storeTermVectors = storeTermVector,
    omitNorms = omitNorms,
    storePayloads = storePayloads,
    indexOptions = when (indexOptions) {
        StoreIndexOptions.NONE -> ApacheIndexOptions.None
        StoreIndexOptions.DOCS -> ApacheIndexOptions.Docs
        StoreIndexOptions.DOCS_AND_FREQS -> ApacheIndexOptions.DocsAndFreqs
        StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS -> ApacheIndexOptions.DocsAndFreqsAndPositions
        StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS -> ApacheIndexOptions.DocsAndFreqsAndPositionsAndOffsets
    },
    docValuesType = when (docValuesType) {
        StoreDocValuesType.NONE -> ApacheDocValuesType.None
        StoreDocValuesType.NUMERIC -> ApacheDocValuesType.Numeric
        StoreDocValuesType.BINARY -> ApacheDocValuesType.Binary
        StoreDocValuesType.SORTED -> ApacheDocValuesType.Sorted
        StoreDocValuesType.SORTED_NUMERIC -> ApacheDocValuesType.SortedNumeric
        StoreDocValuesType.SORTED_SET -> ApacheDocValuesType.SortedSet
    },
    docValuesSkipIndex = DocValuesSkipIndexType.None,
    docValuesGen = -1L,
    attributes = attributes,
    vectorDimension = vectorDimension,
    vectorEncoding = when (vectorEncoding) {
        StoreVectorEncoding.BYTE -> ApacheVectorEncoding.Byte
        StoreVectorEncoding.FLOAT32 -> ApacheVectorEncoding.Float32
        StoreVectorEncoding.FLOAT16 -> ApacheVectorEncoding.Float16
    },
    vectorSimilarity = when (vectorSimilarity) {
        VectorSimilarityKind.EUCLIDEAN -> ApacheVectorSimilarity.Euclidean
        VectorSimilarityKind.DOT_PRODUCT -> ApacheVectorSimilarity.DotProduct
        VectorSimilarityKind.COSINE -> ApacheVectorSimilarity.Cosine
        VectorSimilarityKind.MAXIMUM_INNER_PRODUCT -> ApacheVectorSimilarity.MaximumInnerProduct
    },
)

private fun ApacheFieldInfo.toStore(): StoreFieldInfo = StoreFieldInfo(
    name = name,
    number = number,
    indexOptions = when (indexOptions) {
        ApacheIndexOptions.None -> StoreIndexOptions.NONE
        ApacheIndexOptions.Docs -> StoreIndexOptions.DOCS
        ApacheIndexOptions.DocsAndFreqs, ApacheIndexOptions.DocsAndCustomFreqs -> StoreIndexOptions.DOCS_AND_FREQS
        ApacheIndexOptions.DocsAndFreqsAndPositions -> StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS
        ApacheIndexOptions.DocsAndFreqsAndPositionsAndOffsets -> StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
    },
    storeTermVector = storeTermVectors,
    omitNorms = omitNorms,
    storePayloads = storePayloads,
    docValuesType = when (docValuesType) {
        ApacheDocValuesType.None -> StoreDocValuesType.NONE
        ApacheDocValuesType.Numeric -> StoreDocValuesType.NUMERIC
        ApacheDocValuesType.Binary -> StoreDocValuesType.BINARY
        ApacheDocValuesType.Sorted -> StoreDocValuesType.SORTED
        ApacheDocValuesType.SortedNumeric -> StoreDocValuesType.SORTED_NUMERIC
        ApacheDocValuesType.SortedSet -> StoreDocValuesType.SORTED_SET
    },
    vectorDimension = vectorDimension,
    vectorEncoding = when (vectorEncoding) {
        ApacheVectorEncoding.Byte -> StoreVectorEncoding.BYTE
        ApacheVectorEncoding.Float32 -> StoreVectorEncoding.FLOAT32
        ApacheVectorEncoding.Float16 -> StoreVectorEncoding.FLOAT16
    },
    vectorSimilarity = when (vectorSimilarity) {
        ApacheVectorSimilarity.Euclidean -> VectorSimilarityKind.EUCLIDEAN
        ApacheVectorSimilarity.DotProduct -> VectorSimilarityKind.DOT_PRODUCT
        ApacheVectorSimilarity.Cosine -> VectorSimilarityKind.COSINE
        ApacheVectorSimilarity.MaximumInnerProduct -> VectorSimilarityKind.MAXIMUM_INNER_PRODUCT
    },
    attributes = attributes,
)

private fun StoreStoredValue.toApache(): ApacheStoredValue = when (this) {
    is StoreStoredValue.Text -> ApacheStoredValue.Text(value)
    is StoreStoredValue.Binary -> ApacheStoredValue.Bytes(value)
    is StoreStoredValue.IntVal -> ApacheStoredValue.IntValue(value)
    is StoreStoredValue.LongVal -> ApacheStoredValue.LongValue(value)
    is StoreStoredValue.FloatVal -> ApacheStoredValue.FloatValue(value)
    is StoreStoredValue.DoubleVal -> ApacheStoredValue.DoubleValue(value)
}

private fun ApacheStoredValue.toStore(): StoreStoredValue = when (this) {
    is ApacheStoredValue.Text -> StoreStoredValue.Text(value)
    is ApacheStoredValue.Bytes -> StoreStoredValue.Binary(value)
    is ApacheStoredValue.IntValue -> StoreStoredValue.IntVal(value)
    is ApacheStoredValue.LongValue -> StoreStoredValue.LongVal(value)
    is ApacheStoredValue.FloatValue -> StoreStoredValue.FloatVal(value)
    is ApacheStoredValue.DoubleValue -> StoreStoredValue.DoubleVal(value)
}
