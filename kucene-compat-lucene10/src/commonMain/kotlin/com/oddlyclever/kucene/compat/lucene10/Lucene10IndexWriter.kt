package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.ArrayNumericDocValues
import com.oddlyclever.kucene.compat.lucene.BkdConfig
import com.oddlyclever.kucene.compat.lucene.DocValuesField
import com.oddlyclever.kucene.compat.lucene.DocValuesSkipIndexType
import com.oddlyclever.kucene.compat.lucene.DocValuesType
import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.Lucene90DocValuesFormat
import com.oddlyclever.kucene.compat.lucene.Lucene94FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.FieldNorms
import com.oddlyclever.kucene.compat.lucene.FieldPoints
import com.oddlyclever.kucene.compat.lucene.FieldTermVector
import com.oddlyclever.kucene.compat.lucene.FieldVectors
import com.oddlyclever.kucene.compat.lucene.HnswGraphBuilder
import com.oddlyclever.kucene.compat.lucene.HnswGraphData
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.IndexSortField
import com.oddlyclever.kucene.compat.lucene.SortMissingValue
import com.oddlyclever.kucene.compat.lucene.SortType
import com.oddlyclever.kucene.compat.lucene.SortedNumericSelector
import com.oddlyclever.kucene.compat.lucene.SortedSetSelector
import com.oddlyclever.kucene.compat.lucene.LiveDocs
import com.oddlyclever.kucene.compat.lucene.Lucene90CompoundFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90LiveDocsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99FlatVectorsFormat
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.PointIntersectVisitor
import com.oddlyclever.kucene.compat.lucene.PointRelation
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.StoredFieldValue
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.compat.lucene.TrieWriter
import com.oddlyclever.kucene.compat.lucene.VectorEncoding
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.DirectoryLock
import com.oddlyclever.kucene.store.Float16
import com.oddlyclever.kucene.store.index.BitSet
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.CodecReader
import com.oddlyclever.kucene.store.index.FieldInfos as StoreFieldInfos
import com.oddlyclever.kucene.store.index.IndexCommit
import com.oddlyclever.kucene.store.index.IndexDeletionPolicy
import com.oddlyclever.kucene.store.index.KeepOnlyLastCommitDeletionPolicy
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms

/**
 * One field of a [Lucene10Document]. Analysis happens before the writer: text arrives as tokens.
 */
public sealed class IndexableField {
    /** The field name. */
    public abstract val name: String

    /**
     * An inverted (searchable) field. [tokens] carry their own positions, and offsets or payloads when
     * [indexOptions] or [storePayloads] ask for them. A field added twice to one document continues
     * after the previous instance's last position.
     */
    public class Indexed(
        override val name: String,
        public val tokens: List<TokenOccurrence>,
        public val indexOptions: IndexOptions = IndexOptions.DocsAndFreqsAndPositions,
        public val omitNorms: Boolean = false,
        public val storePayloads: Boolean = false,
    ) : IndexableField() {
        init {
            require(indexOptions != IndexOptions.None) { "an indexed field needs index options" }
        }

        public companion object {
            /** A single untokenized term, like Lucene's `StringField`: docs only, no norms. */
            public fun keyword(name: String, value: String): Indexed =
                Indexed(name, listOf(TokenOccurrence(value.encodeToByteArray(), 0)), IndexOptions.Docs, omitNorms = true)
        }
    }

    /** A stored value, returned by the stored-fields reader. */
    public class Stored(override val name: String, public val value: StoredValue) : IndexableField()

    /** A doc value: [type] decides which of [long] or [bytes] it carries. */
    public class DocValue private constructor(
        override val name: String,
        public val type: DocValuesType,
        public val long: Long,
        public val bytes: ByteArray?,
        public val skipIndex: Boolean,
    ) : IndexableField() {
        public companion object {
            /** A `NumericDocValuesField`; [skipIndex] gives it Lucene 10's skip index (`indexedField`). */
            public fun numeric(name: String, value: Long, skipIndex: Boolean = false): DocValue = DocValue(name, DocValuesType.Numeric, value, null, skipIndex)

            /** A `BinaryDocValuesField`. */
            public fun binary(name: String, value: ByteArray): DocValue = DocValue(name, DocValuesType.Binary, 0, value, false)

            /** A `SortedDocValuesField`. */
            public fun sorted(name: String, value: ByteArray, skipIndex: Boolean = false): DocValue = DocValue(name, DocValuesType.Sorted, 0, value, skipIndex)

            /** One value of a `SortedSetDocValuesField`; add several to one document for a set. */
            public fun sortedSet(name: String, value: ByteArray, skipIndex: Boolean = false): DocValue = DocValue(name, DocValuesType.SortedSet, 0, value, skipIndex)

            /** One value of a `SortedNumericDocValuesField`; add several to one document for many. */
            public fun sortedNumeric(name: String, value: Long, skipIndex: Boolean = false): DocValue = DocValue(name, DocValuesType.SortedNumeric, value, null, skipIndex)
        }
    }

    /** A BKD point: [packedValue] is [numDims] sortable values of [bytesPerDim] bytes each. */
    public class Point(
        override val name: String,
        public val packedValue: ByteArray,
        public val numDims: Int,
        public val bytesPerDim: Int,
        /** Dimensions the BKD tree splits on, the leading ones; fewer than [numDims] for `LatLonShape`'s data-only dimensions. */
        public val numIndexDims: Int = numDims,
    ) : IndexableField() {
        public companion object {
            /** A `LatLonShape` triangle from `LatLonShapeEncoding` in kucene-core: 7 dimensions of 4 bytes, 4 indexed. */
            public fun latLonShapeTriangle(name: String, packed: ByteArray): Point = Point(name, packed, 7, 4, 4)
        }

        init {
            require(packedValue.size == numDims * bytesPerDim) { "packed value must be numDims * bytesPerDim bytes" }
        }
    }

    /** A float vector for nearest-neighbour search. */
    public class Vector(
        override val name: String,
        public val vector: FloatArray,
        public val similarity: VectorSimilarityFunction = VectorSimilarityFunction.Euclidean,
    ) : IndexableField()

    /** A byte vector for nearest-neighbour search, like Lucene's `KnnByteVectorField`. */
    public class ByteVector(
        override val name: String,
        public val vector: ByteArray,
        public val similarity: VectorSimilarityFunction = VectorSimilarityFunction.Euclidean,
    ) : IndexableField()

    /**
     * An IEEE-754 binary16 half-precision vector for nearest-neighbour search, matching Lucene's
     * `KnnFloat16VectorField`.
     */
    public class Float16Vector(
        override val name: String,
        public val vector: ShortArray,
        public val similarity: VectorSimilarityFunction = VectorSimilarityFunction.Euclidean,
    ) : IndexableField() {
        init {
            require(vector.isNotEmpty()) { "cannot index an empty vector" }
            Float16.checkFiniteFloat16(vector)
            if (similarity == VectorSimilarityFunction.Cosine) {
                require(!Float16.isZeroVectorFloat16(vector)) {
                    "zero vector not allowed with cosine similarity function"
                }
            }
        }
    }
}

/** A document to add to a [Lucene10IndexWriter]. */
public class Lucene10Document(public val fields: List<IndexableField>)

/** A term to delete documents by: the documents whose [field] contains exactly [bytes]. */
public class Term(public val field: String, public val bytes: ByteArray) {
    public constructor(field: String, text: String) : this(field, text.encodeToByteArray())
}

/**
 * Settings for a [Lucene10IndexWriter].
 *
 * @property maxBufferedDocs documents held in memory before they are flushed as a segment, or [DISABLE_AUTO_FLUSH]
 * (the default, as in Lucene) to flush by [ramBufferSizeMB] alone. At least 2 when enabled, as Lucene requires.
 * @property ramBufferSizeMB megabytes of buffered documents that trigger a flush, or `-1.0` ([DISABLE_AUTO_FLUSH])
 * to flush by [maxBufferedDocs] alone; 16 by default, as in Lucene. The writer counts its buffered documents with
 * fixed object-size constants ([Lucene10IndexWriter.ramBytesUsed]), so the same documents flush at the same points on
 * every platform, but not at exactly the documents where Lucene, whose estimate depends on the JVM, would flush.
 * Whichever limit is reached first flushes; at least one must be enabled.
 * @property useCompoundFile whether new segments pack their files into `.cfs`/`.cfe`.
 * @property hnswMaxConn the HNSW `M` vector fields' graphs are built with.
 * @property hnswBeamWidth the HNSW beam width (efConstruction) vector fields' graphs are built with.
 * @property indexSort the order documents are kept in within each segment, by doc-values fields, as
 * Lucene's `IndexWriterConfig.setIndexSort`; null keeps insertion order. An existing index's sort is
 * adopted when this is null, and must match when it is not.
 * @property softDeletesField the numeric doc-values field that marks a document soft-deleted, as Lucene's
 * `IndexWriterConfig.setSoftDeletesField`; [Lucene10IndexWriter.softUpdateDocument] sets it on the documents
 * it replaces. Merges drop soft-deleted documents.
 * @property mergePolicy the [MergePolicy] choosing which segments merge, and when merged segments use compound
 * files; [TieredMergePolicy] by default, as Lucene's `IndexWriterConfig`, so merges match Lucene's for the same
 * segments. Wrap it (for example in [BPReorderingMergePolicy]) to reorder documents during merges.
 * @property deletionPolicy decides which earlier commits are deleted, as Lucene's `IndexWriterConfig.setIndexDeletionPolicy`:
 * the writer calls its `onInit` with every commit when it opens and its `onCommit` after each commit, and keeps the
 * files of every commit the policy leaves undeleted. [KeepOnlyLastCommitDeletionPolicy] by default.
 * @property similarity computes each field's norm at index time, as Lucene's `IndexWriterConfig.setSimilarity`; search with
 * the same similarity. `BM25Similarity()` by default, as in Lucene.
 */
public data class Lucene10IndexWriterConfig(
    public val maxBufferedDocs: Int = DISABLE_AUTO_FLUSH,
    public val ramBufferSizeMB: Double = DEFAULT_RAM_BUFFER_SIZE_MB,
    public val useCompoundFile: Boolean = true,
    public val hnswMaxConn: Int = HnswGraphBuilder.DEFAULT_MAX_CONN,
    public val hnswBeamWidth: Int = HnswGraphBuilder.DEFAULT_BEAM_WIDTH,
    public val indexSort: List<IndexSortField>? = null,
    public val softDeletesField: String? = null,
    public val mergePolicy: MergePolicy = TieredMergePolicy(),
    public val indexCreatedVersionMajor: Int = 10,
    public val parentField: String? = null,
    public val maxDocValuesOverlays: Int = 0,
    public val deletionPolicy: IndexDeletionPolicy = KeepOnlyLastCommitDeletionPolicy(),
    public val similarity: com.oddlyclever.kucene.Similarity = com.oddlyclever.kucene.BM25Similarity(),
) {
    init {
        require(maxBufferedDocs == DISABLE_AUTO_FLUSH || maxBufferedDocs >= 2) { "maxBufferedDocs must at least be 2 when enabled" }
        require(ramBufferSizeMB == DISABLE_AUTO_FLUSH.toDouble() || ramBufferSizeMB > 0.0) { "ramBufferSize should be > 0.0 MB when enabled" }
        require(maxBufferedDocs != DISABLE_AUTO_FLUSH || ramBufferSizeMB != DISABLE_AUTO_FLUSH.toDouble()) {
            "at least one of ramBufferSize and maxBufferedDocs must be enabled"
        }
        require(indexCreatedVersionMajor >= 7) { "indexCreatedVersionMajor must be >= 7" }
        require(maxDocValuesOverlays >= 0) { "maxDocValuesOverlays must be >= 0" }
    }

    public companion object {
        /** Disables a flush trigger ([maxBufferedDocs] or [ramBufferSizeMB]), as Lucene's `IndexWriterConfig.DISABLE_AUTO_FLUSH`. */
        public const val DISABLE_AUTO_FLUSH: Int = -1

        /** Lucene's default flush threshold, 16 MB of buffered documents. */
        public const val DEFAULT_RAM_BUFFER_SIZE_MB: Double = 16.0
    }
}

/**
 * Writes Lucene 10.6 indexes (`Lucene104Codec`) incrementally: buffers added documents and flushes them as
 * segments by memory or document count (ADR-0016), deletes and updates by term or query, merges through the
 * configured [MergePolicy] (Lucene's `TieredMergePolicy` by default, ADR-0015), keeps the commits its
 * [IndexDeletionPolicy] asks for, and commits through `pending_segments_N` and `segments_N` as Lucene does. Opening a directory that already holds an index
 * (written by Lucene 9.0 or later, or by Kucene) appends to it, and [upgrade] rewrites its older segments.
 *
 * Changes become visible to readers only at [commit]. [close] without a commit discards everything since
 * the last commit, and [rollback] does so explicitly. One writer holds `write.lock` at a time.
 *
 * Merges rewrite postings, norms, stored fields, doc values, points, term vectors, and vectors,
 * and every flushed or merged vector field gets a fresh HNSW graph from [HnswGraphBuilder]. Segments
 * from every Lucene 10.x release can be merged.
 */
public class Lucene10IndexWriter(
    private val dir: Directory,
    private val config: Lucene10IndexWriterConfig = Lucene10IndexWriterConfig(),
) : AutoCloseable {
    private val lock: DirectoryLock = dir.obtainLock("write.lock")
    private var infos: SegmentInfos
    private var committedInfos: List<SegmentCommitInfo>
    private val fieldNumbers = LinkedHashMap<String, FieldInfo>()
    private val buffered = ArrayList<Lucene10Document>()
    private val bufferedDeleted = ArrayList<Boolean>()
    private var bufferedBytes = 0L
    private val liveDocs = HashMap<String, LiveDocs>()
    private val dirtyLiveDocs = LinkedHashSet<String>()

    /** Doc-values updates not yet written, by segment name, then field name, then segment doc. */
    private val pendingUpdates = LinkedHashMap<String, LinkedHashMap<String, HashMap<Int, IndexableField.DocValue>>>()
    private val newFiles = LinkedHashSet<String>()

    /**
     * Commits the deletion policy has kept, oldest first, as Lucene's `IndexFileDeleter` tracks them: their files are
     * never deleted.
     */
    private val commits = ArrayList<CommitPoint>()

    /** A commit as the deletion policy sees it, like Lucene's `IndexFileDeleter.CommitPoint`. */
    private inner class CommitPoint(infos: SegmentInfos) : IndexCommit() {
        private val segmentsFile = infos.segmentsFileName!!
        private val files = infos.files(true).toSet()
        private val gen = infos.generation
        private val userData = infos.userData.toMap()
        private val segmentCount = infos.size()
        private var deleted = false

        override fun getSegmentsFileName(): String = segmentsFile
        override fun getFileNames(): Collection<String> = files
        override fun getDirectory(): Directory = dir
        override fun delete() {
            deleted = true
        }
        override fun isDeleted(): Boolean = deleted
        override fun getSegmentCount(): Int = segmentCount
        override fun getGeneration(): Long = gen
        override fun getUserData(): Map<String, String> = userData
        override fun toString(): String = "IndexFileDeleter.CommitPoint($segmentsFile)"
    }

    /** Files held by [incRefDeleter], by name, with how many holders each has. */
    private val heldFiles = HashMap<String, Int>()

    /** [changeVersion] when the last near-real-time reader was opened. */
    private var readerChangeVersion = -1L

    /**
     * Called with a reader over each newly merged segment before it replaces its sources, as Lucene's merged-segment
     * warmer is; `null` for none.
     */
    public var mergedSegmentWarmer: ((Lucene10LeafReader) -> Unit)? = null
    private var closed = false
    private val indexSort: List<IndexSortField>?
    private val graphBuilder = HnswGraphBuilder(config.hnswMaxConn, config.hnswBeamWidth)

    /** Monotonic mutation counter used by NRT readers/managers to detect uncommitted or committed changes. */
    internal var changeVersion: Long = 0L
        private set

    /** Disables automatic tiered merging when `true`; used by [IndexRearranger]. */
    internal var disableAutoMerges: Boolean = false

    init {
        val existing = SegmentInfos.lastCommitGeneration(dir.listAll())
        infos = if (existing == -1L) {
            SegmentInfos(indexCreatedVersionMajor = config.indexCreatedVersionMajor).apply { version = 1 }
        } else {
            SegmentInfos.readLatestCommit(dir, Lucene104Codec.segmentInfoReader)
        }
        committedInfos = infos.segments.toList()
        val usedNumbers = HashSet<Int>()
        var nextNumber = 0
        for (sci in infos.segments) withSegment(sci) { seg ->
            for (f in seg.fieldInfos) {
                if (f.name !in fieldNumbers) {
                    val assigned = if (usedNumbers.add(f.number)) {
                        f
                    } else {
                        while (nextNumber in usedNumbers) nextNumber++
                        usedNumbers.add(nextNumber)
                        f.copy(number = nextNumber)
                    }
                    fieldNumbers[f.name] = assigned
                    if (assigned.number >= nextNumber) nextNumber = assigned.number + 1
                }
            }
        }
        for (name in dir.listAll().filter { it.startsWith(IndexFileNames.SEGMENTS + "_") }.sortedBy { SegmentInfos.generationFromSegmentsFileName(it) }) {
            commits += CommitPoint(SegmentInfos.readCommit(dir, name, Lucene104Codec.segmentInfoReader))
        }
        try {
            config.deletionPolicy.onInit(commits.toList())
        } catch (e: Throwable) {
            lock.close()
            throw e
        }
        commits.removeAll { it.isDeleted() }
        val existingSort = infos.segments.firstNotNullOfOrNull { it.info.indexSort }
        indexSort = when {
            config.indexSort == null -> existingSort
            existingSort == null || existingSort == config.indexSort -> config.indexSort
            else -> {
                lock.close()
                throw IllegalArgumentException("cannot change the index sort from $existingSort to ${config.indexSort}")
            }
        }
        // As Lucene's IndexFileDeleter at startup: commits the policy deleted, and files no commit uses, go now.
        deleteUnreferenced()
    }

    /** Live documents in committed or flushed segments plus buffered documents not yet deleted. */
    public val numDocs: Int
        get() = infos.segments.sumOf { it.info.maxDoc - deletedCount(it) } + bufferedDeleted.count { !it }

    /** Segments currently in the index, flushed but not necessarily committed. */
    public val segmentCount: Int get() = infos.segments.size

    /** Number of documents buffered in RAM waiting for the next flush. */
    public val numRamDocs: Int get() = buffered.indices.count { !bufferedDeleted[it] }

    /** Field names currently known to this writer across existing and buffered segments. */
    public val fieldNames: Set<String> get() = fieldNumbers.keys.toSet()

    /** Current segment naming counter stored in [infos]. */
    public val segmentInfosCounter: Long get() = infos.counter

    /** Returns total deleted documents currently recorded for [info]. */
    public fun numDeletedDocs(info: SegmentCommitInfo): Int = deletedCount(info)

    /** Advances and returns the segment infos counter (`_N` sequence). */
    public fun advanceSegmentInfosCounter(): Long = ++infos.counter

    /** Increments the [SegmentInfos.version] stamp. */
    public fun advanceSegmentInfosVersion() {
        infos.changed()
    }

    /** Raises the [SegmentInfos.version] to at least [newVersion], then marks a change, as Lucene's `advanceSegmentInfosVersion(long)`. */
    public fun advanceSegmentInfosVersion(newVersion: Long) {
        if (infos.version < newVersion) infos.version = newVersion
        infos.changed()
    }

    /**
     * Keeps every file of [segmentInfos] from deletion until a matching [decRefDeleter], as Lucene's
     * `IndexWriter.incRefDeleter` does for near-real-time replication.
     */
    public fun incRefDeleter(segmentInfos: SegmentInfos) {
        checkOpen()
        for (f in segmentInfos.files(false)) heldFiles[f] = (heldFiles[f] ?: 0) + 1
    }

    /** Releases files held by [incRefDeleter], deleting those no commit or holder still needs, as Lucene's `decRefDeleter`. */
    public fun decRefDeleter(segmentInfos: SegmentInfos) {
        checkOpen()
        val released = ArrayList<String>()
        for (f in segmentInfos.files(false)) {
            val n = heldFiles[f] ?: throw IllegalStateException("file $f was not held")
            if (n == 1) {
                heldFiles.remove(f)
                released += f
            } else {
                heldFiles[f] = n - 1
            }
        }
        if (released.isNotEmpty()) {
            val live = liveFileNames() + newFiles
            for (f in released) if (f !in live && f in dir.listAll()) dir.deleteFile(f)
        }
    }

    /**
     * Adds [document], flushing a segment when [Lucene10IndexWriterConfig.maxBufferedDocs] documents or
     * [Lucene10IndexWriterConfig.ramBufferSizeMB] megabytes are buffered.
     */
    public fun addDocument(document: Lucene10Document) {
        checkOpen()
        buffered += document
        bufferedDeleted += false
        bufferedBytes += BufferedRam.document(document)
        changeVersion++
        maybeFlush()
    }

    /**
     * Estimated bytes held by buffered documents, counted from the documents themselves with fixed object-size
     * constants so the figure, and so the flush points, are the same on every platform.
     */
    public val ramBytesUsed: Long get() = bufferedBytes

    /** Flushes once the buffer reaches either configured limit, checked after each document or block, as Lucene's `FlushByRamOrCountsPolicy` does. */
    private fun maybeFlush() {
        val byCount = config.maxBufferedDocs != Lucene10IndexWriterConfig.DISABLE_AUTO_FLUSH && buffered.size >= config.maxBufferedDocs
        val byRam = config.ramBufferSizeMB != Lucene10IndexWriterConfig.DISABLE_AUTO_FLUSH.toDouble() &&
            bufferedBytes >= (config.ramBufferSizeMB * 1024.0 * 1024.0).toLong()
        if (byCount || byRam) flush()
    }

    /**
     * Adds [documents] as one block with consecutive doc ids, as Lucene's `IndexWriter.addDocuments` does: a
     * flush never splits the block, and merges keep it contiguous. Block joins rely on this, with each parent
     * added after its children. Refused when the index is sorted, since sorting would scatter the block.
     */
    public fun addDocuments(documents: List<Lucene10Document>) {
        checkOpen()
        require(indexSort == null) { "document blocks cannot be added to a sorted index" }
        for (document in documents) {
            buffered += document
            bufferedDeleted += false
            bufferedBytes += BufferedRam.document(document)
        }
        if (documents.isNotEmpty()) changeVersion++
        maybeFlush()
    }

    /** Deletes every document, flushed or buffered, whose field contains one of [terms]. */
    public fun deleteDocuments(vararg terms: Term) {
        checkOpen()
        var anyDeleted = false
        for (term in terms) {
            for (i in buffered.indices) if (!bufferedDeleted[i] && contains(buffered[i], term)) {
                bufferedDeleted[i] = true
                anyDeleted = true
            }
            for (sci in infos.segments) withSegment(sci) { seg ->
                val info = seg.fieldInfos[term.field] ?: return@withSegment
                val hit = seg.terms?.lookup(info, term.bytes) ?: return@withSegment
                val live = liveDocsOf(sci, seg)
                var changed = false
                for (doc in hit.postings.docs) if (live.isLive(doc)) {
                    live.delete(doc)
                    changed = true
                }
                if (changed) {
                    dirtyLiveDocs += sci.info.name
                    anyDeleted = true
                }
            }
        }
        if (anyDeleted) changeVersion++
    }

    /**
     * Deletes every document, flushed or buffered, that matches one of [queries], as Lucene's
     * `IndexWriter.deleteDocuments(Query...)`; a [com.oddlyclever.kucene.MatchAllDocsQuery] deletes everything, as
     * [deleteAll] does. Buffered documents are flushed first so the queries can see them, which can end a segment
     * sooner than Lucene would (see ADR-0016 on flush points); which documents are deleted is the same.
     */
    public fun deleteDocuments(vararg queries: com.oddlyclever.kucene.Query) {
        checkOpen()
        if (queries.any { it == com.oddlyclever.kucene.MatchAllDocsQuery }) {
            deleteAll()
            return
        }
        if (queries.isEmpty()) return
        flush()
        writePendingUpdates()
        val segments = infos.segments.toList()
        if (segments.isEmpty()) return
        val matched = Array(segments.size) { ArrayList<Int>() }
        nrtSnapshotReader().asStoreReader().use { reader ->
            val searcher = com.oddlyclever.kucene.IndexSearcher(reader)
            for (query in queries) {
                searcher.search(query, object : com.oddlyclever.kucene.Collector {
                    override fun scoreMode(): com.oddlyclever.kucene.ScoreMode = com.oddlyclever.kucene.ScoreMode.COMPLETE_NO_SCORES
                    override fun getLeafCollector(context: com.oddlyclever.kucene.store.index.LeafReaderContext): com.oddlyclever.kucene.LeafCollector =
                        object : com.oddlyclever.kucene.LeafCollector {
                            override fun setScorer(scorer: com.oddlyclever.kucene.Scorable) {}
                            override fun collect(doc: Int) {
                                matched[context.ord] += doc
                            }
                        }
                })
            }
        }
        var anyDeleted = false
        for ((i, sci) in segments.withIndex()) {
            if (matched[i].isEmpty()) continue
            withSegment(sci) { seg ->
                val live = liveDocsOf(sci, seg)
                var changed = false
                for (doc in matched[i]) if (live.isLive(doc)) {
                    live.delete(doc)
                    changed = true
                }
                if (changed) {
                    dirtyLiveDocs += sci.info.name
                    anyDeleted = true
                }
            }
        }
        if (anyDeleted) changeVersion++
    }

    /** Removes all documents (buffered and flushed) from the index until the next [commit] or [rollback]. */
    public fun deleteAll() {
        checkOpen()
        buffered.clear()
        bufferedDeleted.clear()
        bufferedBytes = 0L
        liveDocs.clear()
        dirtyLiveDocs.clear()
        pendingUpdates.clear()
        infos.segments.clear()
        changeVersion++
    }

    /**
     * Sets numeric doc-values [field] to [value] on every document, flushed or buffered, whose field
     * contains [term], without reindexing them, as Lucene's `updateNumericDocValue`. The field must be a
     * numeric doc-values field (it is created as one if the index does not have it yet).
     */
    public fun updateNumericDocValue(term: Term, field: String, value: Long): Unit =
        updateDocValue(term, IndexableField.DocValue.numeric(field, value))

    /** Sets binary doc-values [field] to [value] on the documents matching [term], as Lucene's `updateBinaryDocValue`. */
    public fun updateBinaryDocValue(term: Term, field: String, value: ByteArray): Unit =
        updateDocValue(term, IndexableField.DocValue.binary(field, value))

    /**
     * Sets sorted-numeric doc-values [field] to the single [value] on every document matching [term], replacing all
     * of its values, as Lucene's `updateSortedNumericDocValue`.
     */
    public fun updateSortedNumericDocValue(term: Term, field: String, value: Long): Unit =
        updateDocValue(term, IndexableField.DocValue.sortedNumeric(field, value))

    /**
     * Deletes document [docId] of [reader] when its segment is still in this writer, returning a positive sequence
     * number, or `-1` when the segment has since merged away, as Lucene's `tryDeleteDocument`.
     */
    public fun tryDeleteDocument(reader: Lucene10IndexReader, docId: Int): Long {
        checkOpen()
        val (sci, local) = segmentOf(reader, docId) ?: return -1
        withSegment(sci) { seg ->
            val live = liveDocsOf(sci, seg)
            if (live.isLive(local)) {
                live.delete(local)
                dirtyLiveDocs += sci.info.name
            }
        }
        return ++changeVersion
    }

    /**
     * Sets numeric or binary doc values [updates] on document [docId] of [reader] when its segment is still in this
     * writer, returning a positive sequence number, or `-1` otherwise, as Lucene's `tryUpdateDocValue`.
     */
    public fun tryUpdateDocValue(reader: Lucene10IndexReader, docId: Int, vararg updates: IndexableField.DocValue): Long {
        checkOpen()
        for (u in updates) require(u.type == DocValuesType.Numeric || u.type == DocValuesType.Binary) { "can only update NUMERIC or BINARY fields: ${u.name}" }
        val (sci, local) = segmentOf(reader, docId) ?: return -1
        for (u in updates) {
            schemaFor(u)
            pendingUpdates.getOrPut(sci.info.name) { LinkedHashMap() }.getOrPut(u.name) { HashMap() }[local] = u
        }
        return ++changeVersion
    }

    /** The writer's segment holding [docId] of [reader], with the segment-local doc, or `null` when it is gone. */
    private fun segmentOf(reader: Lucene10IndexReader, docId: Int): Pair<SegmentCommitInfo, Int>? {
        var base = 0
        for (seg in reader.segments) {
            if (docId < base + seg.maxDoc) {
                val sci = infos.segments.firstOrNull { it.info.name == seg.commit.info.name } ?: return null
                return sci to (docId - base)
            }
            base += seg.maxDoc
        }
        throw IllegalArgumentException("docID $docId is out of bounds for a reader of $base docs")
    }

    /** Applies multiple doc-values updates atomically to documents matching [term]. */
    public fun updateDocValues(term: Term, vararg updates: IndexableField.DocValue) {
        for (update in updates) {
            updateDocValue(term, update)
        }
    }

    /** Deletes the documents matching [query] and adds [documents] as one block, as Lucene's `updateDocuments(Query, ...)`. */
    public fun updateDocuments(query: com.oddlyclever.kucene.Query, documents: List<Lucene10Document>) {
        deleteDocuments(query)
        addDocuments(documents)
    }

    /** Whether the writer has deletions: buffered deleted documents, pending deletes, or segments with deletions. */
    public fun hasDeletions(): Boolean =
        bufferedDeleted.any { it } || dirtyLiveDocs.isNotEmpty() || infos.segments.any { deletedCount(it) > 0 || it.softDelCount > 0 }

    /** Replaces all documents matching [term] with a contiguous block [documents]. */
    public fun updateDocuments(term: Term, documents: List<Lucene10Document>) {
        deleteDocuments(term)
        addDocuments(documents)
    }

    /** Soft-deletes documents matching [term] and adds [documents] as an atomic block. */
    public fun softUpdateDocuments(
        term: Term,
        documents: List<Lucene10Document>,
        vararg softDeletes: IndexableField.DocValue,
    ) {
        val field = checkNotNull(config.softDeletesField) { "softUpdateDocuments needs a softDeletesField in the config" }
        require(softDeletes.isNotEmpty() && softDeletes.all { it.name == field && it.type == DocValuesType.Numeric }) {
            "soft deletes must be numeric doc values on $field"
        }
        for (dv in softDeletes) updateDocValue(term, dv)
        addDocuments(documents)
    }

    /**
     * Soft-deletes the documents matching [term], by setting [softDeletes] (doc values on the configured
     * [Lucene10IndexWriterConfig.softDeletesField]) on them, and adds [document], as Lucene's
     * `softUpdateDocument`. Soft-deleted documents stay in the index, hidden from readers that honour
     * soft deletes, until a merge drops them.
     *
     * @throws IllegalStateException if no soft-deletes field is configured.
     */
    public fun softUpdateDocument(term: Term, document: Lucene10Document, vararg softDeletes: IndexableField.DocValue) {
        val field = checkNotNull(config.softDeletesField) { "softUpdateDocument needs a softDeletesField in the config" }
        require(softDeletes.isNotEmpty() && softDeletes.all { it.name == field && it.type == DocValuesType.Numeric }) {
            "soft deletes must be numeric doc values on $field"
        }
        for (dv in softDeletes) updateDocValue(term, dv)
        addDocument(document)
    }

    private fun updateDocValue(term: Term, value: IndexableField.DocValue) {
        checkOpen()
        require(value.type == DocValuesType.Numeric || value.type == DocValuesType.Binary || value.type == DocValuesType.SortedNumeric) {
            "only numeric, binary and sorted-numeric doc values can be updated"
        }
        schemaFor(value)
        var anyUpdated = false
        for (i in buffered.indices) if (!bufferedDeleted[i] && contains(buffered[i], term)) {
            buffered[i] = Lucene10Document(buffered[i].fields.filterNot { it is IndexableField.DocValue && it.name == value.name } + value)
            anyUpdated = true
        }
        for (sci in infos.segments) withSegment(sci) { seg ->
            val info = seg.fieldInfos[term.field] ?: return@withSegment
            val hit = seg.terms?.lookup(info, term.bytes) ?: return@withSegment
            val live = liveDocs[sci.info.name] ?: seg.liveDocs
            val docs = hit.postings.docs.filter { live == null || live.isLive(it) }
            if (docs.isEmpty()) return@withSegment
            val byField = pendingUpdates.getOrPut(sci.info.name) { LinkedHashMap() }.getOrPut(value.name) { HashMap() }
            for (d in docs) byField[d] = value
            anyUpdated = true
        }
        if (anyUpdated) changeVersion++
    }

    /**
     * Writes pending doc-values updates as new generation files beside each segment, as Lucene's
     * `ReadersAndUpdates.writeFieldUpdates` does: each updated field is rewritten whole in a doc-values generation
     * of its own (`_N_<dvGen>_Lucene90_0.dv*`), and one new field-infos generation (`_N_<fiGen>.fnm`) records them.
     */
    private fun writePendingUpdates() {
        for ((name, byField) in pendingUpdates.toList()) {
            val index = infos.segments.indexOfFirst { it.info.name == name }
            if (index < 0) continue
            val sci = infos.segments[index]
            // As Lucene's ReadersAndUpdates: each updated field is written in its own doc-values generation, and the
            // field infos in one new field-infos generation.
            val fiGen = if (sci.fieldInfosGen == -1L) 1L else sci.fieldInfosGen + 1
            var nextDvGen = if (sci.docValuesGen == -1L) 1L else sci.docValuesGen + 1
            val genOf = LinkedHashMap<String, Long>().also { m -> for (f in byField.keys) m[f] = nextDvGen++ }
            val lastDvGen = nextDvGen - 1
            withSegment(sci) { seg ->
                val updated = LinkedHashMap<String, FieldInfo>()
                for (field in byField.keys) {
                    val global = fieldNumbers.getValue(field)
                    val local = seg.fieldInfos[field]
                    val attrs = LinkedHashMap(local?.attributes ?: global.attributes)
                    attrs["PerFieldDocValuesFormat.format"] = Lucene90DocValuesFormat.NAME
                    attrs["PerFieldDocValuesFormat.suffix"] = "0"
                    updated[field] = (local ?: global).copy(
                        docValuesType = global.docValuesType, docValuesSkipIndex = DocValuesSkipIndexType.None,
                        docValuesGen = genOf.getValue(field), attributes = attrs, isSoftDeletesField = field == config.softDeletesField,
                    )
                }
                val newInfos = seg.fieldInfos.map { updated[it.name] ?: it } + updated.values.filter { seg.fieldInfos[it.name] == null }
                val fieldInfos = FieldInfos(newInfos)
                val values = updated.map { (field, info) ->
                    val current = HashMap<Int, IndexableField.DocValue>()
                    val multi = HashMap<Int, LongArray>()
                    when (val dv = seg.docValues[info.number]) {
                        is DocValuesField.Numeric -> for ((i, d) in dv.docs.withIndex()) current[d] = IndexableField.DocValue.numeric(field, dv.values[i])
                        is DocValuesField.Binary -> for ((i, d) in dv.docs.withIndex()) current[d] = IndexableField.DocValue.binary(field, dv.values[i])
                        is DocValuesField.SortedNumeric -> for ((i, d) in dv.docs.withIndex()) multi[d] = dv.values[i]
                        else -> Unit
                    }
                    current.putAll(byField.getValue(field))
                    // A sorted-numeric update replaces all of a document's values with the one value, as Lucene's does.
                    for ((d, v) in byField.getValue(field)) multi[d] = longArrayOf(v.long)
                    info to when (info.docValuesType) {
                        DocValuesType.Numeric -> current.keys.sorted().toIntArray().let { docs -> DocValuesField.Numeric(docs, LongArray(docs.size) { current.getValue(docs[it]).long }) }
                        DocValuesType.SortedNumeric -> multi.keys.sorted().toIntArray().let { docs -> DocValuesField.SortedNumeric(docs, docs.map { multi.getValue(it) }) }
                        else -> current.keys.sorted().toIntArray().let { docs -> DocValuesField.Binary(docs, docs.map { current.getValue(it).bytes!! }) }
                    }
                }
                val filesByField = LinkedHashMap<Int, Set<String>>()
                for ((info, field) in values) {
                    val suffix = "${genOf.getValue(info.name).toString(36)}_${Lucene90DocValuesFormat.SUFFIX}"
                    Lucene90DocValuesFormat.write(dir, sci.info, listOf(info to field), suffix)
                    val dvFiles = listOf("dvd", "dvm", "dvs", "dvp").map { IndexFileNames.segmentFileName(sci.info.name, suffix, it) }.toSet()
                    filesByField[info.number] = dvFiles
                    newFiles += dvFiles
                }
                val fnm = Lucene94FieldInfosFormat.write(dir, sci.info, fieldInfos, Lucene94FieldInfosFormat.FORMAT_DOCVALUE_SKIPPER, fiGen.toString(36))
                newFiles += fnm
                infos.segments[index] = SegmentCommitInfo(
                    sci.info, sci.delCount, sci.softDelCount, sci.delGen, fiGen, lastDvGen, IndexFileNames.randomId(),
                    setOf(fnm), sci.docValuesUpdatesFiles + filesByField, sci.docValuesOverlays,
                )
            }
        }
        pendingUpdates.clear()
    }

    /** Live documents of [sci] that carry the soft-deletes field: Lucene's `softDelCount`. */
    private fun softDeletedCount(sci: SegmentCommitInfo, live: LiveDocs?): Int {
        val field = config.softDeletesField ?: return sci.softDelCount
        return withSegment(sci) { seg -> (seg.docValues(field)?.docs ?: IntArray(0)).count { live == null || live.isLive(it) } }
    }

    /** Atomically deletes the documents matching [term] and adds [document]. */
    public fun updateDocument(term: Term, document: Lucene10Document) {
        deleteDocuments(term)
        addDocument(document)
    }

    /** Writes buffered documents as a new segment, then runs any merges the policy asks for. */
    public fun flush() {
        checkOpen()
        val docs = buffered.filterIndexed { i, _ -> !bufferedDeleted[i] }
        buffered.clear()
        bufferedDeleted.clear()
        bufferedBytes = 0L
        if (docs.isNotEmpty()) addSegment(buildSegment(docs))
        maybeMerge()
    }

    /**
     * Runs the natural merges the merge policy asks for, every merge of each specification in order, until it asks
     * for none, as Lucene's `IndexWriter.maybeMerge` does with a serial merge scheduler.
     */
    public fun maybeMerge() {
        if (disableAutoMerges) return
        writePendingUpdates()
        runMerges { infos, ctx -> config.mergePolicy.findMerges(MergeTrigger.EXPLICIT, infos, ctx) }
    }

    /**
     * Runs the merges the merge policy's `findForcedDeletesMerges` asks for, to reclaim deleted documents, as
     * Lucene's `IndexWriter.forceMergeDeletes`.
     */
    public fun forceMergeDeletes() {
        checkOpen()
        flush()
        writePendingUpdates()
        runMerges { infos, ctx -> config.mergePolicy.findForcedDeletesMerges(infos, ctx) }
    }

    /** The writer's view for merge policies: deletes to reclaim and on-disk sizes of its segments. */
    private val mergeContext: MergePolicy.MergeContext = object : MergePolicy.MergeContext {
        override fun numDeletedDocs(info: SegmentCommitInfo): Int = allDeletedCount(info)

        // As Lucene's IndexWriter: the policy decides, from the segment as a merge reads it.
        override fun numDeletesToMerge(info: SegmentCommitInfo): Int =
            withMergeReader(info) { reader -> config.mergePolicy.numDeletesToMerge(info, reader.maxDoc - reader.numDocs) { reader } }

        override fun getInfoStream(): com.oddlyclever.kucene.store.InfoStream = com.oddlyclever.kucene.store.InfoStream.NO_OUTPUT

        override fun getMergingSegments(): Set<SegmentCommitInfo> = emptySet()

        override fun sizeInBytes(info: SegmentCommitInfo): Long = info.sizeInBytes(dir)

        override fun directory(): Directory = dir
    }

    /**
     * Asks [find] for merges over the mergeable segments and runs every merge it returns, in order, then asks again,
     * until it returns none. Merges whose segments are gone, or that would rewrite one segment with nothing to
     * reclaim, are skipped.
     */
    private fun runMerges(find: (SegmentInfos, MergePolicy.MergeContext) -> MergePolicy.MergeSpecification?) {
        while (true) {
            val mergeable = infos.segments.filter { canMerge(it) }
            val spec = find(mergeableSegmentInfos(mergeable), mergeContext) ?: return
            var ran = false
            for (oneMerge in spec.merges) {
                val active = resolveActiveSegments(oneMerge.segments)
                if (active.isEmpty() || active.size != oneMerge.segments.size) continue
                merge(active, oneMerge = oneMerge)
                ran = true
            }
            if (!ran) return
        }
    }

    /** Deletes any segment/commit files in [dir] no longer referenced by the committed [SegmentInfos]. */
    public fun deleteUnusedFiles() {
        checkOpen()
        deleteUnreferenced()
    }

    /**
     * Merges segments until at most [maxNumSegments] remain (counting only those that can be merged), as Lucene's
     * `IndexWriter.forceMerge`: the merge policy's `findForcedMerges` sees the segments present when it was called as
     * originals and the segments it produced as merged, and every merge of each specification runs in order.
     */
    public fun forceMerge(maxNumSegments: Int = 1) {
        require(maxNumSegments >= 1) { "maxNumSegments must be >= 1" }
        flush()
        writePendingUpdates()
        val originals = infos.segments.map { it.info.name }.toSet()
        val produced = HashSet<String>()
        while (true) {
            val mergeable = infos.segments.filter { canMerge(it) }
            val mergeableInfos = mergeableSegmentInfos(mergeable)
            val segmentsToMerge = LinkedHashMap<SegmentCommitInfo, Boolean>()
            for (sci in mergeableInfos.segments) {
                when (sci.info.name) {
                    in originals -> segmentsToMerge[sci] = true
                    in produced -> segmentsToMerge[sci] = false
                }
            }
            val spec = config.mergePolicy.findForcedMerges(mergeableInfos, maxNumSegments, segmentsToMerge, mergeContext) ?: return
            var ran = false
            for (oneMerge in spec.merges) {
                val active = resolveActiveSegments(oneMerge.segments)
                if (active.isEmpty() || active.size != oneMerge.segments.size) continue
                val before = infos.segments.map { it.info.name }.toSet()
                merge(active, oneMerge = oneMerge)
                produced += infos.segments.map { it.info.name }.filter { it !in before }
                ran = true
            }
            if (!ran) return
        }
    }

    /**
     * Rewrites every segment written by an older Lucene release (Lucene 9.0 to 10.5) as a Lucene 10.6 segment, as
     * Lucene's `IndexUpgrader` does with its default `TieredMergePolicy`: several old segments merge into one, largest
     * first, and a lone old segment is rewritten on its own; deleted documents are dropped on the way. Commit
     * afterwards to make the upgrade durable.
     *
     * @throws IllegalArgumentException if an old segment's codec cannot be read and so cannot be upgraded.
     */
    public fun upgrade() {
        checkOpen()
        flush()
        writePendingUpdates()
        val old = infos.segments.filter { it.info.version != LuceneVersion.LUCENE_10_6_0 || it.info.codecName != Lucene104Codec.NAME }
        for (sci in old) require(canMerge(sci)) { "segment ${sci.info.name} uses codec ${sci.info.codecName}, which cannot be upgraded" }
        if (old.isEmpty()) return
        if (old.size == 1) {
            merge(old)
            return
        }
        // TieredMergePolicy.findForcedMerges with maxSegmentCount 1: every eligible segment in one merge, by size
        // (bytes, discounted by deletes) descending, then by name.
        val bySize = old.map { sci ->
            val bytes = sci.sizeInBytes(dir)
            val maxDoc = sci.info.maxDoc
            val dels = deletedCount(sci)
            val size = if (maxDoc <= 0) bytes else (bytes * (1.0 - dels.toDouble() / maxDoc)).toLong()
            sci to size
        }.sortedWith(compareByDescending<Pair<SegmentCommitInfo, Long>> { it.second }.thenBy { it.first.info.name })
        merge(bySize.map { it.first })
    }

    /**
     * Flushes, writes changed live docs, and makes everything visible in a new `segments_N`. Files no
     * longer referenced by the new commit are deleted. Returns the commit generation.
     */
    public fun commit(userData: Map<String, String> = infos.userData): Long {
        checkOpen()
        flush()
        writePendingUpdates()
        val policy = config.mergePolicy
        if (!disableAutoMerges) {
            if (policy is MergeOnFlushMergePolicy && policy.attachedDir == null) {
                policy.attachedDir = dir
            }
            // Lucene's merge-on-commit: the full-flush merges (by default, natural merges of segments under the
            // policy's full-flush size) run before the commit point is written.
            val mergeable = infos.segments.filter { canMerge(it) }
            val fullFlushSpec = policy.findFullFlushMerges(MergeTrigger.COMMIT, mergeableSegmentInfos(mergeable), mergeContext)
            if (fullFlushSpec != null) {
                for (oneMerge in fullFlushSpec.merges) {
                    val active = resolveActiveSegments(oneMerge.segments)
                    if (active.isNotEmpty() && active.size == oneMerge.segments.size) {
                        merge(active, oneMerge = oneMerge)
                    }
                }
            }
        }
        writeDirtyLiveDocs()
        if (config.softDeletesField != null) {
            for ((i, sci) in infos.segments.withIndex()) {
                val soft = softDeletedCount(sci, liveDocs[sci.info.name] ?: withSegment(sci) { it.liveDocs })
                if (soft != sci.softDelCount) {
                    infos.segments[i] = SegmentCommitInfo(
                        sci.info, sci.delCount, soft, sci.delGen, sci.fieldInfosGen, sci.docValuesGen, IndexFileNames.randomId(),
                        sci.fieldInfosFiles, sci.docValuesUpdatesFiles, sci.docValuesOverlays,
                    )
                }
            }
        }
        dropFullyDeletedSegments()
        infos.userData = userData
        infos.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)
        committedInfos = infos.segments.toList()
        newFiles.clear()
        commits += CommitPoint(infos)
        config.deletionPolicy.onCommit(commits.toList())
        commits.removeAll { it.isDeleted() }
        deleteUnreferenced()
        return infos.generation
    }

    /**
     * Flushes and returns a near-real-time reader over the writer's current segments, with deletes made
     * since the last commit applied, without committing: nothing becomes durable and no `segments_N` is
     * written. The reader is a point-in-time view: later changes need a new reader. Close it when done.
     *
     * Merges or commits made while the reader is open may delete files it reads; on file systems that
     * forbid deleting open files, close the reader before the next commit.
     */
    public fun openReader(): Lucene10IndexReader = openReader(writeAllDeletes = false)

    /**
     * As [openReader]; with [writeAllDeletes], deletes are also written to the segments' files, so the reader's
     * infos describe them, as Lucene's `DirectoryReader.open(writer, applyAllDeletes, writeAllDeletes)` does for
     * near-real-time replication.
     */
    public fun openReader(writeAllDeletes: Boolean): Lucene10IndexReader {
        flush()
        writePendingUpdates()
        dropFullyDeletedSegments()
        if (writeAllDeletes) writeDirtyLiveDocs()
        // As Lucene's NRT readers: the infos version moves on whenever the index changed since the last reader.
        if (changeVersion != readerChangeVersion) {
            if (readerChangeVersion >= 0) infos.changed()
            readerChangeVersion = changeVersion
        }
        return nrtSnapshotReader()
    }

    /** A point-in-time reader over the writer's current segments and pending deletes, without flushing. */
    private fun nrtSnapshotReader(): Lucene10IndexReader {
        val snapshot = SegmentInfos(infos.indexCreatedVersionMajor).also {
            it.segments += infos.segments
            it.version = infos.version
            it.counter = infos.counter
            it.userData = infos.userData
            it.updateGeneration(infos)
        }
        val live = liveDocs.mapValues { (_, l) -> LiveDocs(l.maxDoc).also { copy -> for (d in 0 until l.maxDoc) if (!l.isLive(d)) copy.delete(d) } }
        return Lucene10IndexReader.of(dir, snapshot, live)
    }

    /** Discards everything since the last commit and closes the writer. */
    public fun rollback() {
        if (closed) return
        for (f in newFiles) if (f in dir.listAll()) dir.deleteFile(f)
        newFiles.clear()
        closed = true
        lock.close()
    }

    /** Discards uncommitted changes (as [rollback]) and releases `write.lock`. */
    override fun close() {
        rollback()
    }

    // ------------------------------------------------------------------------------------- flushing

    private class SegmentParts(
        val maxDoc: Int,
        val fields: List<FieldInfo>,
        val inverted: List<InvertedField>,
        val stored: List<List<StoredFieldValue>>,
        val docValues: List<Pair<Int, DocValuesField>>,
        val points: List<FieldPoints>,
        val vectors: List<Pair<FieldVectors, HnswGraphData?>>,
        val termVectors: List<List<FieldTermVector>> = emptyList(),
    )

    private fun fieldInfo(name: String, build: (Int) -> FieldInfo, merge: (FieldInfo) -> FieldInfo): FieldInfo {
        val existing = fieldNumbers[name]
        val info = if (existing == null) build((fieldNumbers.values.maxOfOrNull { it.number } ?: -1) + 1) else merge(existing)
        fieldNumbers[name] = info
        return info
    }

    private fun schemaFor(field: IndexableField): FieldInfo = when (field) {
        is IndexableField.Indexed -> fieldInfo(field.name, { n ->
            FieldInfo(field.name, n, omitNorms = field.omitNorms, storePayloads = field.storePayloads, indexOptions = field.indexOptions)
        }) { f ->
            if (f.indexOptions == IndexOptions.None) f.copy(indexOptions = field.indexOptions, omitNorms = field.omitNorms, storePayloads = field.storePayloads) else {
                require(f.indexOptions == field.indexOptions) { "field ${field.name} was indexed with ${f.indexOptions}, now ${field.indexOptions}" }
                f
            }
        }
        is IndexableField.Stored -> fieldInfo(field.name, { n -> FieldInfo(field.name, n) }) { it }
        is IndexableField.DocValue -> fieldInfo(field.name, { n ->
            FieldInfo(
                field.name, n, docValuesType = field.type, docValuesSkipIndex = if (field.skipIndex) DocValuesSkipIndexType.Range else DocValuesSkipIndexType.None,
                isSoftDeletesField = field.name == config.softDeletesField,
                isParentField = field.name == config.parentField,
            )
        }) { f ->
            if (f.docValuesType == DocValuesType.None) {
                f.copy(
                    docValuesType = field.type,
                    docValuesSkipIndex = if (field.skipIndex) DocValuesSkipIndexType.Range else DocValuesSkipIndexType.None,
                    isParentField = f.isParentField || field.name == config.parentField,
                )
            } else {
                require(f.docValuesType == field.type) { "field ${field.name} has ${f.docValuesType} doc values, now ${field.type}" }
                f
            }
        }
        is IndexableField.Point -> fieldInfo(field.name, { n ->
            FieldInfo(field.name, n, pointDimensionCount = field.numDims, pointIndexDimensionCount = field.numIndexDims, pointNumBytes = field.bytesPerDim)
        }) { f ->
            if (f.pointDimensionCount == 0) f.copy(pointDimensionCount = field.numDims, pointIndexDimensionCount = field.numIndexDims, pointNumBytes = field.bytesPerDim) else {
                require(f.pointDimensionCount == field.numDims && f.pointNumBytes == field.bytesPerDim) { "field ${field.name} changed point dimensions" }
                f
            }
        }
        is IndexableField.Vector -> vectorSchema(field.name, field.vector.size, VectorEncoding.Float32, field.similarity)
        is IndexableField.ByteVector -> vectorSchema(field.name, field.vector.size, VectorEncoding.Byte, field.similarity)
        is IndexableField.Float16Vector -> vectorSchema(field.name, field.vector.size, VectorEncoding.Float16, field.similarity)
    }

    private fun vectorSchema(name: String, dimension: Int, encoding: VectorEncoding, similarity: VectorSimilarityFunction): FieldInfo =
        fieldInfo(name, { n ->
            FieldInfo(name, n, vectorDimension = dimension, vectorEncoding = encoding, vectorSimilarity = similarity)
        }) { f ->
            if (f.vectorDimension == 0) f.copy(vectorDimension = dimension, vectorEncoding = encoding, vectorSimilarity = similarity) else {
                require(f.vectorDimension == dimension && f.vectorSimilarity == similarity && f.vectorEncoding == encoding) {
                    "field $name changed vector dimension, encoding or similarity"
                }
                f
            }
        }

    /** One field's vectors as [FieldVectors] in the field's encoding, each value a `FloatArray`, `ByteArray`, or `ShortArray`. */
    private fun fieldVectors(info: FieldInfo, values: List<Pair<Int, Any>>): FieldVectors {
        val docs = values.map { it.first }.toIntArray()
        return when (info.vectorEncoding) {
            VectorEncoding.Byte -> FieldVectors(
                info.number, VectorEncoding.Byte, info.vectorSimilarity, info.vectorDimension, docs,
                byteVectors = values.map { it.second as ByteArray },
            )
            VectorEncoding.Float32 -> FieldVectors(
                info.number, VectorEncoding.Float32, info.vectorSimilarity, info.vectorDimension, docs,
                floatVectors = values.map { it.second as FloatArray },
            )
            VectorEncoding.Float16 -> FieldVectors(
                info.number, VectorEncoding.Float16, info.vectorSimilarity, info.vectorDimension, docs,
                float16Vectors = values.map { it.second as ShortArray },
            )
        }
    }

    private fun buildSegment(docs: List<Lucene10Document>): SegmentParts {
        for (d in docs) for (f in d.fields) schemaFor(f)
        val used = LinkedHashSet<String>()
        val tokens = LinkedHashMap<String, MutableMap<Int, MutableList<TokenOccurrence>>>()
        val stored = List(docs.size) { ArrayList<StoredFieldValue>() }
        val dv = LinkedHashMap<String, MutableList<Pair<Int, IndexableField.DocValue>>>()
        val points = LinkedHashMap<String, MutableList<Pair<Int, ByteArray>>>()
        val vectors = LinkedHashMap<String, MutableList<Pair<Int, Any>>>()
        for ((doc, d) in docs.withIndex()) for (f in d.fields) {
            used += f.name
            when (f) {
                is IndexableField.Indexed -> {
                    val list = tokens.getOrPut(f.name) { LinkedHashMap() }.getOrPut(doc) { ArrayList() }
                    val shift = if (list.isEmpty()) 0 else list.last().position + 1
                    for (t in f.tokens) list += if (shift == 0) t else TokenOccurrence(t.term, t.position + shift, t.startOffset, t.endOffset, t.payload)
                }
                is IndexableField.Stored -> stored[doc] += StoredFieldValue(fieldNumbers.getValue(f.name).number, f.value)
                is IndexableField.DocValue -> dv.getOrPut(f.name) { ArrayList() } += doc to f
                is IndexableField.Point -> points.getOrPut(f.name) { ArrayList() } += doc to f.packedValue
                is IndexableField.Vector -> {
                    val list = vectors.getOrPut(f.name) { ArrayList() }
                    require(list.lastOrNull()?.first != doc) { "a document may hold one vector per field" }
                    list += doc to f.vector
                }
                is IndexableField.ByteVector -> {
                    val list = vectors.getOrPut(f.name) { ArrayList() }
                    require(list.lastOrNull()?.first != doc) { "a document may hold one vector per field" }
                    list += doc to f.vector
                }
                is IndexableField.Float16Vector -> {
                    val list = vectors.getOrPut(f.name) { ArrayList() }
                    require(list.lastOrNull()?.first != doc) { "a document may hold one vector per field" }
                    list += doc to f.vector
                }
            }
        }
        val infos = used.map { fieldNumbers.getValue(it) }.sortedBy { it.number }
        val inverted = tokens.map { (name, byDoc) ->
            val inverter = FieldInverter(fieldNumbers.getValue(name), config.similarity, this@Lucene10IndexWriter.infos.indexCreatedVersionMajor)
            for ((doc, list) in byDoc) inverter.add(doc, list)
            inverter.build()
        }
        val docValues = dv.map { (name, values) ->
            val info = fieldNumbers.getValue(name)
            val byDoc = values.groupBy({ it.first }, { it.second })
            val docIds = byDoc.keys.toIntArray()
            info.number to when (info.docValuesType) {
                DocValuesType.Numeric -> DocValuesField.Numeric(docIds, LongArray(docIds.size) { byDoc.getValue(docIds[it]).single().long })
                DocValuesType.Binary -> DocValuesField.Binary(docIds, docIds.map { byDoc.getValue(it).single().bytes!! })
                DocValuesType.Sorted -> DocValuesField.Sorted(docIds, docIds.map { byDoc.getValue(it).single().bytes!! })
                DocValuesType.SortedSet -> DocValuesField.SortedSet(docIds, docIds.map { d -> byDoc.getValue(d).map { it.bytes!! } })
                DocValuesType.SortedNumeric -> DocValuesField.SortedNumeric(docIds, docIds.map { d -> byDoc.getValue(d).map { it.long }.toLongArray() })
                DocValuesType.None -> error("unreachable")
            }
        }
        val pointFields = points.map { (name, values) ->
            val info = fieldNumbers.getValue(name)
            FieldPoints.fromPairs(info.number, BkdConfig(info.pointDimensionCount, info.pointIndexDimensionCount, info.pointNumBytes), values)
        }
        val vectorFields = vectors.map { (name, values) ->
            val info = fieldNumbers.getValue(name)
            fieldVectors(info, values).let { it to graphBuilder.build(it) }
        }
        return SegmentParts(docs.size, infos, inverted, stored, docValues, pointFields, vectorFields)
    }

    private fun addSegment(
        unsorted: SegmentParts,
        replacing: List<SegmentCommitInfo> = emptyList(),
        customNewToOld: IntArray? = null,
        extraDiagnostics: Map<String, String> = emptyMap(),
        compoundDecider: ((SegmentInfo) -> Boolean)? = null,
    ) {
        val parts = if (customNewToOld != null) permuteParts(unsorted, customNewToOld) else sortParts(unsorted)
        val name = infos.newSegmentName()
        val before = dir.listAll().toSet()
        val data = SegmentData(parts.maxDoc, parts.fields, parts.inverted, parts.stored, parts.vectors, parts.points, parts.docValues, parts.termVectors)
        val sci = Lucene104Codec.writeSegment(
            dir = dir,
            name = name,
            data = data,
            useCompoundFile = config.useCompoundFile,
            compoundDecider = compoundDecider,
            indexSort = indexSort,
            extraDiagnostics = extraDiagnostics,
        )
        newFiles += dir.listAll().toSet() - before
        if (replacing.isNotEmpty()) mergedSegmentWarmer?.let { warm -> warm(Lucene10LeafReader(Lucene10IndexReader.openSegment(dir, sci))) }
        if (replacing.isEmpty()) {
            infos.segments += sci
        } else {
            val at = replacing.minOf { infos.segments.indexOf(it) }
            infos.segments.removeAll(replacing.toSet())
            infos.segments.add(minOf(at, infos.segments.size), sci)
            for (r in replacing) {
                liveDocs.remove(r.info.name)
                dirtyLiveDocs.remove(r.info.name)
            }
        }
    }

    private fun contains(doc: Lucene10Document, term: Term): Boolean = doc.fields.any { f ->
        f is IndexableField.Indexed && f.name == term.field && f.tokens.any { it.term.contentEquals(term.bytes) }
    }

    // -------------------------------------------------------------------------------------- sorting

    /** Reorders [parts]'s documents by the index sort, as Lucene's `Sorter` does before writing a segment. */
    private fun sortParts(parts: SegmentParts): SegmentParts {
        val sort = indexSort ?: return parts
        if (parts.maxDoc <= 1) return parts
        val byName = parts.docValues.associate { (number, dv) -> parts.fields.first { it.number == number }.name to dv }
        val comparators = sort.map { comparatorFor(it, byName[it.field], parts.maxDoc) }
        val newToOld = (0 until parts.maxDoc).sortedWith { a, b ->
            for (c in comparators) {
                val r = c(a, b)
                if (r != 0) return@sortedWith r
            }
            a.compareTo(b)
        }.toIntArray()
        return permuteParts(parts, newToOld)
    }

    /** Permutes all components of [parts] according to [newToOld], rebuilding HNSW graphs if needed. */
    private fun permuteParts(parts: SegmentParts, newToOld: IntArray): SegmentParts {
        if (parts.maxDoc <= 1 || newToOld.withIndex().all { (i, v) -> i == v }) return parts
        val oldToNew = IntArray(parts.maxDoc)
        for ((n, o) in newToOld.withIndex()) oldToNew[o] = n
        val inverted = parts.inverted.map { field ->
            InvertedField(field.info, field.terms.map { (term, p) -> term to permute(p, oldToNew) }, field.norms?.let { n ->
                val order = n.docs.indices.sortedBy { oldToNew[n.docs[it]] }
                FieldNorms(IntArray(order.size) { oldToNew[n.docs[order[it]]] }, LongArray(order.size) { n.values[order[it]] })
            })
        }
        val docValues = parts.docValues.map { (number, dv) -> number to permute(dv, oldToNew) }
        val points = parts.points.map { FieldPoints(it.fieldNumber, it.config, IntArray(it.docIds.size) { i -> oldToNew[it.docIds[i]] }, it.packedValues) }
        val vectors = parts.vectors.map { (fv, _) ->
            val order = fv.docs.indices.sortedBy { oldToNew[fv.docs[it]] }
            val sorted = FieldVectors(fv.fieldNumber, fv.encoding, fv.similarity, fv.dimension, IntArray(order.size) { oldToNew[fv.docs[order[it]]] },
                floatVectors = fv.floatVectors?.let { v -> order.map { v[it] } },
                byteVectors = fv.byteVectors?.let { v -> order.map { v[it] } },
                float16Vectors = fv.float16Vectors?.let { v -> order.map { v[it] } })
            sorted to graphBuilder.build(sorted)
        }
        return SegmentParts(
            parts.maxDoc, parts.fields, inverted, newToOld.map { parts.stored[it] }, docValues, points, vectors,
            if (parts.termVectors.isEmpty()) parts.termVectors else newToOld.map { parts.termVectors[it] },
        )
    }

    private fun permute(p: TermPostings, oldToNew: IntArray): TermPostings {
        val freqOf = { i: Int -> p.freqs?.get(i) ?: 1 }
        val starts = IntArray(p.docs.size)
        var pos = 0
        for (i in p.docs.indices) {
            starts[i] = pos
            if (p.positions != null) pos += freqOf(i)
        }
        val order = p.docs.indices.sortedBy { oldToNew[p.docs[it]] }
        fun flat(values: IntArray?) = values?.let { v -> order.flatMap { i -> (0 until freqOf(i)).map { k -> v[starts[i] + k] } }.toIntArray() }
        return TermPostings(
            IntArray(order.size) { oldToNew[p.docs[order[it]]] },
            p.freqs?.let { f -> IntArray(order.size) { f[order[it]] } },
            flat(p.positions),
            flat(p.startOffsets),
            flat(p.endOffsets),
            p.payloads?.let { pl -> order.flatMap { i -> (0 until freqOf(i)).map { k -> pl[starts[i] + k] } } },
        )
    }

    private fun permute(dv: DocValuesField, oldToNew: IntArray): DocValuesField {
        val order = dv.docs.indices.sortedBy { oldToNew[dv.docs[it]] }
        val docs = IntArray(order.size) { oldToNew[dv.docs[order[it]]] }
        return when (dv) {
            is DocValuesField.Numeric -> DocValuesField.Numeric(docs, LongArray(order.size) { dv.values[order[it]] })
            is DocValuesField.Binary -> DocValuesField.Binary(docs, order.map { dv.values[it] })
            is DocValuesField.Sorted -> DocValuesField.Sorted(docs, order.map { dv.values[it] })
            is DocValuesField.SortedSet -> DocValuesField.SortedSet(docs, order.map { dv.values[it] })
            is DocValuesField.SortedNumeric -> DocValuesField.SortedNumeric(docs, order.map { dv.values[it] })
        }
    }

    /** A comparator over segment doc ids for one sort field, following Lucene's `IndexSorter`s. */
    private fun comparatorFor(field: IndexSortField, dv: DocValuesField?, maxDoc: Int): (Int, Int) -> Int {
        val sign = if (field.reverse) -1 else 1
        fun <T> lookup(docs: IntArray?, values: (Int) -> T): (Int) -> T? {
            if (docs == null) return { null }
            val index = HashMap<Int, Int>(docs.size * 2)
            for ((i, d) in docs.withIndex()) index[d] = i
            return { doc -> index[doc]?.let(values) }
        }
        return when (field) {
            is IndexSortField.Basic -> when (field.type) {
                SortType.String -> {
                    val get = lookup((dv as? DocValuesField.Sorted)?.docs) { (dv as DocValuesField.Sorted).values[it] }
                    stringComparator(get, field.missing, sign)
                }
                SortType.Int, SortType.Long, SortType.Float, SortType.Double -> {
                    val get = lookup((dv as? DocValuesField.Numeric)?.docs) { (dv as DocValuesField.Numeric).values[it] }
                    val missing = numericMissing(field.type, field.missing)
                    val key = { doc: Int -> get(doc)?.let { sortableNumeric(field.type, it) } ?: missing }
                    { a, b -> sign * key(a).compareTo(key(b)) }
                }
                else -> throw IllegalArgumentException("cannot index-sort by ${field.type}")
            }
            is IndexSortField.SortedNumeric -> {
                val get = lookup((dv as? DocValuesField.SortedNumeric)?.docs) { i ->
                    val vs = (dv as DocValuesField.SortedNumeric).values[i]
                    if (field.selector == SortedNumericSelector.Max) vs.last() else vs.first()
                }
                val missing = numericMissing(field.type, field.missing)
                val key = { doc: Int -> get(doc) ?: missing }
                return { a, b -> sign * key(a).compareTo(key(b)) }
            }
            is IndexSortField.SortedSet -> {
                val get = lookup((dv as? DocValuesField.SortedSet)?.docs) { i ->
                    val vs = (dv as DocValuesField.SortedSet).values[i]
                    when (field.selector) {
                        SortedSetSelector.Min -> vs.first()
                        SortedSetSelector.Max -> vs.last()
                        SortedSetSelector.MiddleMin -> vs[(vs.size - 1) / 2]
                        SortedSetSelector.MiddleMax -> vs[vs.size / 2]
                    }
                }
                stringComparator(get, field.missing, sign)
            }
            is IndexSortField.Binary -> {
                val get = lookup((dv as? DocValuesField.Binary)?.docs) { (dv as DocValuesField.Binary).values[it] }
                stringComparator(get, field.missing, sign)
            }
        }
    }

    private fun stringComparator(get: (Int) -> ByteArray?, missing: SortMissingValue?, sign: Int): (Int, Int) -> Int {
        val missingLast = missing == SortMissingValue.StringLast
        return { a, b ->
            val x = get(a)
            val y = get(b)
            sign * when {
                x == null && y == null -> 0
                x == null -> if (missingLast) 1 else -1
                y == null -> if (missingLast) -1 else 1
                else -> TrieWriter.compareUnsigned(x, y)
            }
        }
    }

    /** A doc value as a `long` that orders like the decoded number: sortable bits for floats and doubles. */
    private fun sortableNumeric(type: SortType, raw: Long): Long = when (type) {
        SortType.Int -> raw.toInt().toLong()
        SortType.Float -> sortableFloat(Float.fromBits(raw.toInt())).toLong()
        SortType.Double -> sortableDouble(Double.fromBits(raw))
        else -> raw
    }

    private fun numericMissing(type: SortType, missing: SortMissingValue?): Long = when (missing) {
        is SortMissingValue.IntValue -> missing.value.toLong()
        is SortMissingValue.LongValue -> missing.value
        is SortMissingValue.FloatValue -> sortableFloat(missing.value).toLong()
        is SortMissingValue.DoubleValue -> sortableDouble(missing.value)
        else -> when (type) {
            SortType.Float -> sortableFloat(0f).toLong()
            SortType.Double -> sortableDouble(0.0)
            else -> 0L
        }
    }

    private fun sortableFloat(f: Float): Int = f.toBits().let { it xor ((it shr 31) and 0x7fffffff) }

    private fun sortableDouble(d: Double): Long = d.toBits().let { it xor ((it shr 63) and 0x7fffffffffffffffL) }

    // -------------------------------------------------------------------------------------- merging

    private fun deletedCount(sci: SegmentCommitInfo): Int = liveDocs[sci.info.name]?.deletedCount ?: sci.delCount

    private fun liveDocsOf(sci: SegmentCommitInfo, seg: Lucene10SegmentReader): LiveDocs =
        liveDocs.getOrPut(sci.info.name) { seg.liveDocs ?: LiveDocs(sci.info.maxDoc) }

    private fun canMerge(sci: SegmentCommitInfo): Boolean = when (sci.info.codecName) {
        in Lucene104Codec.READABLE -> true
        in Lucene104Codec.OLDER_READABLE -> true
        in Lucene104Codec.LUCENE90_READABLE -> true
        else -> false
    }

    /**
     * Adds every committed segment of each directory in [dirs], as Lucene's `IndexWriter.addIndexes(Directory...)`: each
     * source segment becomes one segment here, in order, with the same documents, its deleted ones included and still
     * deleted, then the merge policy may merge. Lucene copies the segment files as they are; Kucene rewrites each segment
     * in the Lucene 10.6 format, so an older segment comes in upgraded.
     */
    public fun addIndexes(vararg dirs: Directory): Unit = addIndexes(dirs.toList())

    /** As [addIndexes] with a list of directories. */
    public fun addIndexes(dirs: List<Directory>) {
        checkOpen()
        if (dirs.isEmpty()) return
        flush()
        writePendingUpdates()
        var added = false
        for (srcDir in dirs) {
            if (SegmentInfos.lastCommitGeneration(srcDir.listAll()) == -1L) continue
            val srcInfos = SegmentInfos.readLatestCommit(srcDir, Lucene104Codec.segmentInfoReader)
            for (sci in srcInfos.segments) {
                require(canMerge(sci)) { "segment ${sci.info.name} uses codec ${sci.info.codecName}, which cannot be merged" }
                val copied = mergeSegmentSources(listOf(srcDir to sci), useWriterLiveDocs = false, docValuesRemapper = null, docFilter = null, ignoreSourceLiveDocs = true)
                if (copied.maxDoc == 0) continue
                addSegment(copied, replacing = emptyList())
                val srcLive = Lucene10IndexReader.openSegment(srcDir, sci).use { it.liveDocs }
                if (srcLive != null && srcLive.deletedCount > 0) {
                    val newSci = infos.segments.last()
                    val live = LiveDocs(newSci.info.maxDoc)
                    for (d in 0 until newSci.info.maxDoc) if (!srcLive.isLive(d)) live.delete(d)
                    liveDocs[newSci.info.name] = live
                    dirtyLiveDocs += newSci.info.name
                }
                added = true
            }
        }
        if (added) {
            changeVersion++
            maybeMerge()
        }
    }

    /**
     * Merges [readers] into one new segment, as Lucene's `IndexWriter.addIndexes(CodecReader...)`: each reader's live
     * documents are copied (its own deletes and filters decide which), in order, and the merge policy may then merge.
     * Each reader must read a Lucene 10 segment: a leaf of a Kucene reader over a Lucene-format index, or a
     * `FilterCodecReader` chain over one, whose live documents may differ.
     *
     * @throws IllegalArgumentException if a reader does not read a Lucene 10 segment, or its segment's codec cannot be merged.
     */
    public fun addIndexes(vararg readers: com.oddlyclever.kucene.store.index.CodecReader) {
        checkOpen()
        if (readers.isEmpty()) return
        flush()
        writePendingUpdates()
        val sources = ArrayList<Pair<Directory, SegmentCommitInfo>>()
        val liveBySource = ArrayList<com.oddlyclever.kucene.store.index.Bits?>()
        for (reader in readers) {
            var inner: com.oddlyclever.kucene.store.index.CodecReader = reader
            while (inner is com.oddlyclever.kucene.store.index.FilterCodecReader) inner = inner.getDelegate()
            val leaf = inner as? Lucene10LeafReader
                ?: throw IllegalArgumentException("addIndexes needs readers over Lucene 10 segments, got ${reader::class.simpleName}")
            val sci = leaf.segment.commit
            val srcDir = requireNotNull(leaf.segment.directory) { "reader ${sci.info.name} has no directory" }
            require(canMerge(sci)) { "segment ${sci.info.name} uses codec ${sci.info.codecName}, which cannot be merged" }
            sources += srcDir to sci
            liveBySource += reader.liveDocs
        }
        val bases = IntArray(sources.size)
        var b = 0
        for (i in sources.indices) {
            bases[i] = b
            b += sources[i].second.info.maxDoc
        }
        val merged = mergeSegmentSources(
            sources = sources,
            useWriterLiveDocs = false,
            docValuesRemapper = null,
            docFilter = { globalBase, local -> liveBySource[bases.indexOf(globalBase)]?.get(local) ?: true },
            ignoreSourceLiveDocs = true,
        )
        if (merged.maxDoc > 0) {
            addSegment(merged, replacing = emptyList())
            changeVersion++
            maybeMerge()
        }
    }

    /**
     * Merges committed segments from [srcDir] while transforming doc-values fields through
     * [docValuesRemapper], used by [TaxonomyMergeUtils] to remap facet ordinals on ingest.
     */
    internal fun addIndexesWithDocValuesRemap(
        srcDir: Directory,
        docValuesRemapper: (fieldName: String, dv: DocValuesField) -> DocValuesField,
    ) {
        addIndexesInternal(listOf(srcDir), docValuesRemapper = docValuesRemapper, docFilter = null)
    }

    /**
     * Merges committed segments from [dirs] while retaining only live documents accepted by
     * [docFilter], used by index splitting utilities ([MultiPassIndexSplitter], [PKIndexSplitter]).
     */
    internal fun addIndexesWithDocFilter(
        dirs: List<Directory>,
        docFilter: (globalDocBase: Int, localDoc: Int) -> Boolean,
    ) {
        addIndexesInternal(dirs, docValuesRemapper = null, docFilter = docFilter)
    }

    /**
     * Merges committed segments from [dirs] into a single new segment without triggering automatic
     * merges, optionally ignoring source live-docs tombstones when [ignoreSourceLiveDocs] is `true`.
     * Used by [IndexRearranger].
     */
    internal fun addIndexesAsSingleSegment(
        dirs: List<Directory>,
        ignoreSourceLiveDocs: Boolean = false,
        docFilter: ((globalDocBase: Int, localDoc: Int) -> Boolean)? = null,
    ) {
        addIndexesInternal(
            dirs = dirs,
            docValuesRemapper = null,
            docFilter = docFilter,
            ignoreSourceLiveDocs = ignoreSourceLiveDocs,
        )
    }

    /**
     * Rewrites a single committed segment [sci] from [srcDir] into this writer with live documents
     * reordered according to [compactNewToOld], used by [BPIndexReorderer].
     */
    internal fun addReorderedSegment(
        srcDir: Directory,
        sci: SegmentCommitInfo,
        compactNewToOld: IntArray,
    ) {
        checkOpen()
        require(canMerge(sci)) {
            "segment ${sci.info.name} uses codec ${sci.info.codecName}, which cannot be reordered"
        }
        flush()
        writePendingUpdates()
        val merged = mergeSegmentSources(
            sources = listOf(srcDir to sci),
            useWriterLiveDocs = false,
            docValuesRemapper = null,
            docFilter = null,
        )
        if (merged.maxDoc > 0) {
            require(compactNewToOld.size == merged.maxDoc) {
                "Expected docMap size ${merged.maxDoc}, got ${compactNewToOld.size}"
            }
            addSegment(merged, replacing = emptyList(), customNewToOld = compactNewToOld)
            changeVersion++
            maybeMerge()
        }
    }

    /**
     * Marks every document whose bit is set in [deletedDocs] as deleted in segment [segmentName].
     * When [dropIfAllDeleted] is `true` and every document in the segment becomes deleted, the
     * segment is dropped from the writer (matching Apache Lucene's `IndexRearranger` contract).
     */
    internal fun deleteSegmentDocs(
        segmentName: String,
        deletedDocs: BitSet,
        dropIfAllDeleted: Boolean = false,
    ) {
        checkOpen()
        val index = infos.segments.indexOfFirst { it.info.name == segmentName }
        check(index >= 0) { "Segment $segmentName is not present in writer" }
        val sci = infos.segments[index]
        withSegment(sci) { seg ->
            val live = liveDocsOf(sci, seg)
            var changed = false
            val limit = minOf(sci.info.maxDoc, deletedDocs.length)
            for (doc in 0 until limit) {
                if (deletedDocs.get(doc) && live.isLive(doc)) {
                    live.delete(doc)
                    changed = true
                }
            }
            if (dropIfAllDeleted && live.deletedCount >= sci.info.maxDoc) {
                infos.segments.removeAt(index)
                liveDocs.remove(segmentName)
                dirtyLiveDocs.remove(segmentName)
                changeVersion++
            } else if (changed) {
                dirtyLiveDocs += segmentName
                changeVersion++
            }
        }
    }

    private fun addIndexesInternal(
        dirs: List<Directory>,
        docValuesRemapper: ((fieldName: String, dv: DocValuesField) -> DocValuesField)?,
        docFilter: ((globalDocBase: Int, localDoc: Int) -> Boolean)?,
        ignoreSourceLiveDocs: Boolean = false,
    ) {
        checkOpen()
        if (dirs.isEmpty()) return
        flush()
        writePendingUpdates()
        val sources = ArrayList<Pair<Directory, SegmentCommitInfo>>()
        for (srcDir in dirs) {
            if (SegmentInfos.lastCommitGeneration(srcDir.listAll()) == -1L) continue
            val srcInfos = SegmentInfos.readLatestCommit(srcDir, Lucene104Codec.segmentInfoReader)
            for (sci in srcInfos.segments) {
                require(canMerge(sci)) {
                    "segment ${sci.info.name} uses codec ${sci.info.codecName}, which cannot be merged"
                }
                sources += srcDir to sci
            }
        }
        if (sources.isEmpty()) return
        val merged = mergeSegmentSources(
            sources = sources,
            useWriterLiveDocs = false,
            docValuesRemapper = docValuesRemapper,
            docFilter = docFilter,
            ignoreSourceLiveDocs = ignoreSourceLiveDocs,
        )
        if (merged.maxDoc > 0) {
            addSegment(merged, replacing = emptyList())
            changeVersion++
            maybeMerge()
        }
    }

    private fun mergeableSegmentInfos(mergeable: List<SegmentCommitInfo>): SegmentInfos =
        SegmentInfos(infos.indexCreatedVersionMajor).apply {
            for (sci in mergeable) {
                val liveDel = deletedCount(sci)
                val clampedSoftDel = minOf(sci.softDelCount, sci.info.maxDoc - liveDel)
                segments.add(
                    if (liveDel == sci.delCount && clampedSoftDel == sci.softDelCount) {
                        sci
                    } else {
                        SegmentCommitInfo(
                            sci.info, liveDel, clampedSoftDel, sci.delGen, sci.fieldInfosGen, sci.docValuesGen,
                            sci.id, sci.fieldInfosFiles, sci.docValuesUpdatesFiles, sci.docValuesOverlays,
                        )
                    },
                )
            }
        }

    private fun resolveActiveSegments(selected: List<SegmentCommitInfo>): List<SegmentCommitInfo> {
        val byName = infos.segments.associateBy { it.info.name }
        return selected.mapNotNull { byName[it.info.name] }
    }

    private fun merge(segments: List<SegmentCommitInfo>, oneMerge: MergePolicy.OneMerge? = null) {
        if (segments.isEmpty()) return
        // A merge changes the segment list, so the next near-real-time reader is a new version, as in Lucene.
        changeVersion++
        val merged = mergeParts(segments, oneMerge)
        if (merged.maxDoc == 0) {
            infos.segments.removeAll(segments.toSet())
            for (r in segments) {
                liveDocs.remove(r.info.name)
                dirtyLiveDocs.remove(r.info.name)
            }
        } else {
            val customNewToOld: IntArray? = if (oneMerge != null && indexSort == null) {
                val reader = SegmentPartsLeafReader(merged)
                oneMerge.reorder(reader, dir)?.let { dm ->
                    IntArray(merged.maxDoc) { d -> dm.newToOld(d) }
                }
            } else {
                null
            }
            val mergeDiagnostics = mapOf("source" to "merge") + (oneMerge?.diagnostics() ?: emptyMap())
            // As Lucene's mergeMiddle: the merged segment is written, then the policy decides from its size, against
            // the index as it stands, whether to pack it into a compound file.
            val currentInfos = mergeableSegmentInfos(infos.segments.toList())
            val decideCompound: (SegmentInfo) -> Boolean = { written ->
                config.useCompoundFile && config.mergePolicy.useCompoundFile(currentInfos, SegmentCommitInfo(written), mergeContext)
            }
            addSegment(
                unsorted = merged,
                replacing = segments,
                customNewToOld = customNewToOld,
                extraDiagnostics = mergeDiagnostics,
                compoundDecider = decideCompound,
            )
        }
    }

    private class SegmentPartsLeafReader(
        private val parts: SegmentParts,
    ) : LeafReader() {
        override val maxDoc: Int get() = parts.maxDoc
        override val numDocs: Int get() = parts.maxDoc
        override val liveDocs: Bits? get() = null
        override val fieldInfos: StoreFieldInfos = StoreFieldInfos(parts.fields.map { it.toStore() })

        private val invertedByField = parts.inverted.associateBy { it.info.name }
        private val fieldByName = parts.fields.associateBy { it.name }
        private val docValuesByNumber = parts.docValues.toMap()

        override fun terms(field: String): Terms? {
            val inv = invertedByField[field] ?: return null
            if (inv.terms.isEmpty()) return null
            val docs = inv.terms.flatMapTo(HashSet()) { it.second.docs.asIterable() }.size
            val totalFreq = inv.terms.sumOf { (_, p) ->
                p.freqs?.sumOf { it.toLong() } ?: p.docs.size.toLong()
            }
            return MaterializedTerms(inv.terms, docs, totalFreq)
        }

        override fun numericDocValues(field: String): NumericDocValues? {
            val info = fieldByName[field] ?: return null
            return when (val dv = docValuesByNumber[info.number]) {
                is DocValuesField.Numeric -> ArrayNumericDocValues(dv.docs, dv.values)
                is DocValuesField.SortedNumeric -> if (dv.values.all { it.size <= 1 }) {
                    ArrayNumericDocValues(dv.docs, LongArray(dv.docs.size) { dv.values[it][0] })
                } else {
                    null
                }
                else -> null
            }
        }

        override fun norms(field: String): NumericDocValues? = null

        override fun storedFields(): StoredFields = object : StoredFields {
            override fun document(docId: Int): StoredDocument = StoredDocument(emptyList())
        }

        override fun close(): Unit = Unit
    }

    private class Remap(val docMap: IntArray, val base: Int)

    private fun registerFieldInfo(incoming: FieldInfo): FieldInfo {
        val existing = fieldNumbers[incoming.name]
        if (existing == null) {
            val used = fieldNumbers.values.mapTo(HashSet()) { it.number }
            val num = if (incoming.number >= 0 && incoming.number !in used) {
                incoming.number
            } else {
                (used.maxOrNull() ?: -1) + 1
            }
            val assigned = incoming.copy(number = num, docValuesGen = -1L)
            fieldNumbers[incoming.name] = assigned
            return assigned
        }
        var updated = existing
        if (updated.indexOptions == IndexOptions.None && incoming.indexOptions != IndexOptions.None) {
            updated = updated.copy(
                indexOptions = incoming.indexOptions,
                omitNorms = incoming.omitNorms,
                storePayloads = incoming.storePayloads,
            )
        }
        if (updated.docValuesType == DocValuesType.None && incoming.docValuesType != DocValuesType.None) {
            updated = updated.copy(
                docValuesType = incoming.docValuesType,
                docValuesSkipIndex = incoming.docValuesSkipIndex,
            )
        }
        if (updated.pointDimensionCount == 0 && incoming.pointDimensionCount > 0) {
            updated = updated.copy(
                pointDimensionCount = incoming.pointDimensionCount,
                pointIndexDimensionCount = incoming.pointIndexDimensionCount,
                pointNumBytes = incoming.pointNumBytes,
            )
        }
        if (updated.vectorDimension == 0 && incoming.vectorDimension > 0) {
            updated = updated.copy(
                vectorDimension = incoming.vectorDimension,
                vectorEncoding = incoming.vectorEncoding,
                vectorSimilarity = incoming.vectorSimilarity,
            )
        }
        if (!updated.storeTermVectors && incoming.storeTermVectors) {
            updated = updated.copy(storeTermVectors = true)
        }
        fieldNumbers[incoming.name] = updated
        return updated
    }

    private fun mergeParts(segments: List<SegmentCommitInfo>, oneMerge: MergePolicy.OneMerge? = null): SegmentParts =
        mergeSegmentSources(segments.map { dir to it }, useWriterLiveDocs = true, docValuesRemapper = null, docFilter = null, oneMerge = oneMerge)

    /**
     * [sci] as a merge reads it, as Lucene's `ReadersAndUpdates.getReaderForMerge`: a `CodecReader` whose live documents
     * leave out both hard deletes (including the writer's pending ones) and soft deletes.
     */
    private fun <T> withMergeReader(sci: SegmentCommitInfo, block: (CodecReader) -> T): T = withSegment(sci) { seg ->
        val hard = liveDocs[sci.info.name] ?: seg.liveDocs
        val soft = config.softDeletesField?.let { seg.docValues(it)?.docs?.toHashSet() } ?: emptySet()
        val live = BooleanArray(sci.info.maxDoc) { d -> (hard == null || hard.isLive(d)) && d !in soft }
        val base = com.oddlyclever.kucene.store.index.SegmentReader(
            com.oddlyclever.kucene.store.index.SegmentInfo(sci.info.name, sci.info.id, sci.info.maxDoc, sci.info.codecName),
            Lucene10LeafReader(seg),
        )
        block(LiveDocsCodecReader(base, if (live.all { it }) null else live))
    }

    /** [sci]'s deleted documents, hard and soft, as Lucene's `SegmentCommitInfo.getDelCount(softDeletesEnabled)`. */
    private fun allDeletedCount(sci: SegmentCommitInfo): Int =
        if (config.softDeletesField == null) deletedCount(sci) else withMergeReader(sci) { it.maxDoc - it.numDocs }

    /**
     * Drops segments whose documents are all deleted, hard or soft, unless the merge policy keeps them, as Lucene's
     * `IndexWriter` does when it applies deletes.
     */
    private fun dropFullyDeletedSegments() {
        val policy = config.mergePolicy
        val drop = infos.segments.filter { sci ->
            sci.info.maxDoc > 0 && allDeletedCount(sci) == sci.info.maxDoc &&
                !withMergeReader(sci) { reader -> policy.keepFullyDeletedSegment { reader } }
        }
        if (drop.isEmpty()) return
        infos.segments.removeAll(drop.toSet())
        for (sci in drop) {
            liveDocs.remove(sci.info.name)
            dirtyLiveDocs.remove(sci.info.name)
            pendingUpdates.remove(sci.info.name)
        }
        changeVersion++
    }

    private fun mergeSegmentSources(
        sources: List<Pair<Directory, SegmentCommitInfo>>,
        useWriterLiveDocs: Boolean,
        docValuesRemapper: ((fieldName: String, dv: DocValuesField) -> DocValuesField)?,
        docFilter: ((globalDocBase: Int, localDoc: Int) -> Boolean)?,
        ignoreSourceLiveDocs: Boolean = false,
        oneMerge: MergePolicy.OneMerge? = null,
    ): SegmentParts {
        val usedFields = LinkedHashSet<String>()
        val terms = LinkedHashMap<String, MutableList<Pair<ByteArray, TermPostings>>>()
        val norms = LinkedHashMap<String, Pair<MutableList<Int>, MutableList<Long>>>()
        val stored = ArrayList<List<StoredFieldValue>>()
        val dv = LinkedHashMap<String, MutableList<Pair<Int, DocValuesField>>>()
        val dvDocs = LinkedHashMap<String, MutableList<IntArray>>()
        val points = LinkedHashMap<String, MutableList<Pair<Int, ByteArray>>>()
        val vectors = LinkedHashMap<String, MutableList<Pair<Int, Any>>>()
        val tvFieldNames = HashSet<String>()
        val termVectors = ArrayList<List<FieldTermVector>>()
        var hasTermVectors = false
        var base = 0
        var inputGlobalBase = 0
        for ((srcDir, sci) in sources) {
            Lucene10IndexReader.openSegment(srcDir, sci).use { seg ->
                val live = if (ignoreSourceLiveDocs) null else if (useWriterLiveDocs) (liveDocs[sci.info.name] ?: seg.liveDocs) else seg.liveDocs
                // Merges drop soft-deleted documents as hard ones, unless the merge's wrapForMerge (Lucene's
                // SoftDeletesRetentionMergePolicy) gives them back.
                val softDeleted = if (ignoreSourceLiveDocs) emptySet() else (config.softDeletesField?.let { seg.docValues(it)?.docs?.toHashSet() } ?: emptySet())
                val mergeLive: com.oddlyclever.kucene.store.index.Bits? = if (oneMerge == null || srcDir !== dir) {
                    null
                } else {
                    withMergeReader(sci) { reader -> oneMerge.wrapForMerge(reader).liveDocs.let { b -> if (b == null) null else BooleanArray(sci.info.maxDoc) { b.get(it) } } }
                        ?.let { arr -> object : com.oddlyclever.kucene.store.index.Bits { override val length: Int get() = arr.size; override fun get(index: Int): Boolean = arr[index] } }
                }
                val docMap = IntArray(sci.info.maxDoc)
                var next = 0
                for (d in docMap.indices) {
                    val keep = if (oneMerge != null && srcDir === dir) {
                        mergeLive == null || mergeLive.get(d)
                    } else {
                        (live == null || live.isLive(d)) && d !in softDeleted
                    }
                    docMap[d] =
                        if (keep &&
                            (docFilter == null || docFilter(inputGlobalBase, d))
                        ) {
                            next++
                        } else {
                            -1
                        }
                }
                val remap = Remap(docMap, base)
                fun target(doc: Int): Int = if (docMap[doc] < 0) -1 else docMap[doc] + base
                for (f in seg.fieldInfos) {
                    usedFields += f.name
                    val global = registerFieldInfo(f)
                    if (f.storeTermVectors) {
                        tvFieldNames += f.name
                        hasTermVectors = true
                    }
                    if (f.indexOptions != IndexOptions.None) {
                        val list = terms.getOrPut(f.name) { ArrayList() }
                        for ((term, p) in seg.terms!!.allTerms(f)) {
                            val mapped = remapPostings(p, remap)
                            if (mapped != null) list += term to mapped
                        }
                    }
                    if (f.hasNorms) {
                        val n = seg.norms[f.number]
                        if (n != null) {
                            val (docs, values) = norms.getOrPut(f.name) { ArrayList<Int>() to ArrayList() }
                            for (i in n.docs.indices) {
                                val t = target(n.docs[i])
                                if (t >= 0) {
                                    docs += t
                                    values += n.values[i]
                                }
                            }
                        }
                    }
                    seg.docValues[f.number]?.let { values ->
                        val effective = docValuesRemapper?.invoke(f.name, values) ?: values
                        dv.getOrPut(f.name) { ArrayList() } += base to effective
                        dvDocs.getOrPut(f.name) { ArrayList() } += docMap
                    }
                    seg.points?.byNumber(f.number)?.let { pv ->
                        val list = points.getOrPut(f.name) { ArrayList() }
                        pv.pointTree().visitDocValues(object : PointIntersectVisitor {
                            override fun visit(docId: Int) = Unit
                            override fun visit(docId: Int, packedValue: ByteArray) {
                                val t = target(docId)
                                if (t >= 0) list += t to packedValue.copyOf()
                            }
                            override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray): PointRelation = PointRelation.CellCrossesQuery
                        })
                    }
                    check(global.number >= 0)
                }
                val vectorGroups = seg.fieldInfos.filter { it.vectorDimension > 0 }.groupBy { f ->
                    val format = f.attributes["PerFieldKnnVectorsFormat.format"] ?: "Lucene99HnswVectorsFormat"
                    val suffix = f.attributes["PerFieldKnnVectorsFormat.suffix"] ?: "0"
                    "${format}_$suffix"
                }
                if (vectorGroups.isNotEmpty()) {
                    val compound = if (sci.info.isCompoundFile) Lucene90CompoundFormat.open(srcDir, sci.info) else null
                    try {
                        for (suffix in vectorGroups.keys) {
                            val format = suffix.substringBeforeLast('_')
                            val fieldVectors = if (format in com.oddlyclever.kucene.compat.lucene.Lucene9xHnswVectorsFormats.FORMAT_NAMES) {
                                com.oddlyclever.kucene.compat.lucene.Lucene9xHnswVectorsFormats.read(compound ?: srcDir, sci.info, format, suffix).mapValues { it.value.vectors }
                            } else {
                                Lucene99FlatVectorsFormat.read(compound ?: srcDir, sci.info, suffix)
                            }
                            for ((number, fv) in fieldVectors) {
                                val name = seg.fieldInfos.byNumber(number)!!.name
                                val list = vectors.getOrPut(name) { ArrayList() }
                                for (i in fv.docs.indices) {
                                    val t = target(fv.docs[i])
                                    if (t >= 0) list += t to (fv.floatVectors?.get(i) ?: fv.byteVectors?.get(i) ?: fv.float16Vectors!![i])
                                }
                            }
                        }
                    } finally {
                        compound?.close()
                    }
                }
                for (d in 0 until sci.info.maxDoc) if (docMap[d] >= 0) {
                    stored += seg.document(d).map { StoredFieldValue(fieldNumbers.getValue(seg.fieldInfos.byNumber(it.fieldNumber)!!.name).number, it.value) }
                    val docTvs = seg.termVectors(d)
                    if (docTvs.isNullOrEmpty()) {
                        termVectors.add(emptyList())
                    } else {
                        termVectors.add(
                            docTvs
                                .map { ftv ->
                                    val globalFn = fieldNumbers.getValue(seg.fieldInfos.byNumber(ftv.fieldNumber)!!.name).number
                                    ftv.copy(fieldNumber = globalFn)
                                }
                                .sortedBy { it.fieldNumber },
                        )
                    }
                }
                base += next
            }
            inputGlobalBase += sci.info.maxDoc
        }
        val anyIndexedTerms = terms.values.any { it.isNotEmpty() }
        val infos = usedFields.map { name ->
            val fi = fieldNumbers.getValue(name)
            val updated = if (name in tvFieldNames && !fi.storeTermVectors) {
                fi.copy(storeTermVectors = true).also { fieldNumbers[name] = it }
            } else {
                fi
            }
            if (!anyIndexedTerms && updated.indexOptions != IndexOptions.None) {
                // Segment retains no indexed terms at all, so codec skips postings files; clear index
                // metadata for this segment so readers do not look for missing .psm/.tim/.tip files.
                val cleanAttrs = updated.attributes.filterKeys {
                    it != "PerFieldPostingsFormat.format" && it != "PerFieldPostingsFormat.suffix"
                }
                updated.copy(
                    indexOptions = IndexOptions.None,
                    omitNorms = true,
                    storePayloads = false,
                    attributes = cleanAttrs,
                )
            } else {
                updated
            }
        }.sortedBy { it.number }
        val inverted = if (!anyIndexedTerms) {
            emptyList()
        } else {
            terms.map { (name, list) ->
                val info = fieldNumbers.getValue(name)
                val mergedTerms = mergeTerms(list)
                val n = norms[name]
                InvertedField(info, mergedTerms, n?.let { FieldNorms(it.first.toIntArray(), it.second.toLongArray()) } ?: if (info.hasNorms) FieldNorms(IntArray(0), LongArray(0)) else null)
            }
        }
        val docValues = dv.map { (name, parts) ->
            fieldNumbers.getValue(name).number to mergeDocValues(parts, dvDocs.getValue(name))
        }
        val pointFields = points.map { (name, values) ->
            val info = fieldNumbers.getValue(name)
            FieldPoints.fromPairs(info.number, BkdConfig(info.pointDimensionCount, info.pointIndexDimensionCount, info.pointNumBytes), values)
        }
        val vectorFields = vectors.map { (name, values) ->
            val info = fieldNumbers.getValue(name)
            fieldVectors(info, values).let { it to graphBuilder.build(it) }
        }
        return SegmentParts(base, infos, inverted, stored, docValues, pointFields, vectorFields, if (hasTermVectors) termVectors else emptyList())
    }

    private fun remapPostings(p: TermPostings, remap: Remap): TermPostings? {
        val docs = ArrayList<Int>()
        val freqs = if (p.freqs != null) ArrayList<Int>() else null
        val positions = if (p.positions != null) ArrayList<Int>() else null
        val starts = if (p.startOffsets != null) ArrayList<Int>() else null
        val ends = if (p.endOffsets != null) ArrayList<Int>() else null
        val payloads = if (p.payloads != null) ArrayList<ByteArray?>() else null
        var posBase = 0
        for (i in p.docs.indices) {
            val freq = p.freqs?.get(i) ?: 1
            val t = remap.docMap[p.docs[i]]
            if (t >= 0) {
                docs += t + remap.base
                freqs?.add(freq)
                if (positions != null) for (k in 0 until freq) {
                    positions += p.positions!![posBase + k]
                    starts?.add(p.startOffsets!![posBase + k])
                    ends?.add(p.endOffsets!![posBase + k])
                    payloads?.add(p.payloads!![posBase + k])
                }
            }
            if (p.positions != null) posBase += freq
        }
        if (docs.isEmpty()) return null
        return TermPostings(docs.toIntArray(), freqs?.toIntArray(), positions?.toIntArray(), starts?.toIntArray(), ends?.toIntArray(), payloads)
    }

    private fun mergeTerms(list: List<Pair<ByteArray, TermPostings>>): List<Pair<ByteArray, TermPostings>> {
        val sorted = list.withIndex().sortedWith { a, b ->
            val c = TrieWriter.compareUnsigned(a.value.first, b.value.first)
            if (c != 0) c else a.index.compareTo(b.index)
        }.map { it.value }
        val out = ArrayList<Pair<ByteArray, TermPostings>>()
        var i = 0
        while (i < sorted.size) {
            var j = i + 1
            while (j < sorted.size && sorted[j].first.contentEquals(sorted[i].first)) j++
            val group = sorted.subList(i, j).map { it.second }
            out += sorted[i].first to if (group.size == 1) group[0] else concat(group)
            i = j
        }
        return out
    }

    private fun concat(parts: List<TermPostings>): TermPostings {
        fun <T> join(get: (TermPostings) -> T?, flat: (T) -> List<*>) = if (get(parts[0]) == null) null else parts.flatMap { flat(get(it)!!) }
        val docs = parts.flatMap { it.docs.toList() }.toIntArray()
        @Suppress("UNCHECKED_CAST")
        return TermPostings(
            docs,
            (join({ it.freqs }) { it.toList() } as List<Int>?)?.toIntArray(),
            (join({ it.positions }) { it.toList() } as List<Int>?)?.toIntArray(),
            (join({ it.startOffsets }) { it.toList() } as List<Int>?)?.toIntArray(),
            (join({ it.endOffsets }) { it.toList() } as List<Int>?)?.toIntArray(),
            join({ it.payloads }) { it } as List<ByteArray?>?,
        )
    }

    private fun mergeDocValues(parts: List<Pair<Int, DocValuesField>>, maps: List<IntArray>): DocValuesField {
        val docs = ArrayList<Int>()
        val picks = ArrayList<Pair<Int, Int>>() // (part, index in part)
        for ((p, part) in parts.withIndex()) {
            val (base, field) = part
            for ((i, d) in field.docs.withIndex()) {
                val t = maps[p][d]
                if (t >= 0) {
                    docs += base + t
                    picks += p to i
                }
            }
        }
        val docIds = docs.toIntArray()
        return when (parts[0].second) {
            is DocValuesField.Numeric -> DocValuesField.Numeric(docIds, LongArray(picks.size) { (parts[picks[it].first].second as DocValuesField.Numeric).values[picks[it].second] })
            is DocValuesField.Binary -> DocValuesField.Binary(docIds, picks.map { (p, i) -> (parts[p].second as DocValuesField.Binary).values[i] })
            is DocValuesField.Sorted -> DocValuesField.Sorted(docIds, picks.map { (p, i) -> (parts[p].second as DocValuesField.Sorted).values[i] })
            is DocValuesField.SortedSet -> DocValuesField.SortedSet(docIds, picks.map { (p, i) -> (parts[p].second as DocValuesField.SortedSet).values[i] })
            is DocValuesField.SortedNumeric -> DocValuesField.SortedNumeric(docIds, picks.map { (p, i) -> (parts[p].second as DocValuesField.SortedNumeric).values[i] })
        }
    }

    // ------------------------------------------------------------------------------------- plumbing

    private fun <T> withSegment(sci: SegmentCommitInfo, block: (Lucene10SegmentReader) -> T): T =
        Lucene10IndexReader.openSegment(dir, sci).use(block)

    /** Writes each segment's changed live docs as a new deletes generation, as Lucene's writer does on commit. */
    private fun writeDirtyLiveDocs() {
        for (name in dirtyLiveDocs.toList()) {
            val index = infos.segments.indexOfFirst { it.info.name == name }
            if (index < 0) continue
            val sci = infos.segments[index]
            val live = liveDocs.getValue(name)
            val gen = if (sci.delGen < 0) 1 else sci.delGen + 1
            newFiles += Lucene90LiveDocsFormat.write(dir, sci.info, live, gen)
            infos.segments[index] = SegmentCommitInfo(
                sci.info, live.deletedCount, sci.softDelCount, gen, sci.fieldInfosGen, sci.docValuesGen, IndexFileNames.randomId(),
                sci.fieldInfosFiles, sci.docValuesUpdatesFiles, sci.docValuesOverlays,
            )
        }
        dirtyLiveDocs.clear()
    }

    /** Every file the writer's current segments and commit use. */
    private fun liveFileNames(): Set<String> {
        val keep = HashSet<String>()
        keep += "write.lock"
        infos.segmentsFileName?.let { keep += it }
        for (sci in infos.segments) {
            keep += sci.info.files
            keep += IndexFileNames.segmentFileName(sci.info.name, "", "si")
            if (sci.delGen > 0) keep += IndexFileNames.fileNameFromGeneration(sci.info.name, Lucene90LiveDocsFormat.EXTENSION, sci.delGen)!!
            keep += sci.fieldInfosFiles
            sci.docValuesUpdatesFiles.values.forEach { keep += it }
        }
        return keep
    }

    private fun deleteUnreferenced() {
        val keep = HashSet(liveFileNames())
        // Files held for replication stay until released (incRefDeleter / decRefDeleter), and every commit the
        // deletion policy kept stays whole.
        keep += heldFiles.keys
        for (commit in commits) keep += commit.getFileNames()
        for (file in dir.listAll()) {
            if (file in keep) continue
            val isIndexFile = file.startsWith("_") || file.startsWith(SegmentInfos_SEGMENTS) || file.startsWith("pending_segments")
            if (isIndexFile) dir.deleteFile(file)
        }
    }

    private fun checkOpen() {
        check(!closed) { "this IndexWriter is closed" }
        lock.ensureValid()
    }

    private companion object {
        const val SegmentInfos_SEGMENTS = IndexFileNames.SEGMENTS
    }
}

/**
 * Merges multiple Lucene 10 index directories into a single destination directory, matching Apache
 * Lucene's `org.apache.lucene.misc.IndexMergeTool`.
 */
public object IndexMergeTool {
    /**
     * Merges all committed segments from [srcDirs] into [mergedDir], compacting to at most
     * [forceMergeSegments] segments (when `>= 1`) and committing the result.
     */
    public fun merge(
        mergedDir: Directory,
        vararg srcDirs: Directory,
        forceMergeSegments: Int = 1,
        config: Lucene10IndexWriterConfig = Lucene10IndexWriterConfig(),
    ): Unit = merge(mergedDir, srcDirs.toList(), forceMergeSegments, config)

    /**
     * Merges all committed segments from [srcDirs] into [mergedDir], compacting to at most
     * [forceMergeSegments] segments (when `>= 1`) and committing the result.
     */
    public fun merge(
        mergedDir: Directory,
        srcDirs: List<Directory>,
        forceMergeSegments: Int = 1,
        config: Lucene10IndexWriterConfig = Lucene10IndexWriterConfig(),
    ) {
        Lucene10IndexWriter(mergedDir, config).use { writer ->
            writer.addIndexes(srcDirs)
            if (forceMergeSegments >= 1) {
                writer.forceMerge(forceMergeSegments)
            }
            writer.commit()
        }
    }
}
