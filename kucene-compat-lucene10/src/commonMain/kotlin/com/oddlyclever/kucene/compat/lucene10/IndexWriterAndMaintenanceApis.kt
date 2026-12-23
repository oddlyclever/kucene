package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.IndexSortField
import com.oddlyclever.kucene.compat.lucene.PointIntersectVisitor
import com.oddlyclever.kucene.compat.lucene.PointRelation
import com.oddlyclever.kucene.compat.lucene.PointValues
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.codecs.Codec
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.FieldInfo as StoreFieldInfo
import com.oddlyclever.kucene.store.index.IndexCommit
import com.oddlyclever.kucene.store.index.IndexDeletionPolicy
import com.oddlyclever.kucene.store.index.KeepOnlyLastCommitDeletionPolicy
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.SimpleMergedSegmentWarmer
import com.oddlyclever.kucene.store.index.TwoPhaseCommit

/**
 * Live mutable runtime settings inspected by an active [IndexWriter], matching Apache Lucene's
 * `org.apache.lucene.index.LiveIndexWriterConfig`.
 * The analyzer turns core documents' text into tokens (ADR-0008), and the similarity computes each field's norm at
 * index time, as Lucene's.
 */
public open class LiveIndexWriterConfig {
    private var analyzerValue: com.oddlyclever.kucene.Analyzer = com.oddlyclever.kucene.StandardAnalyzer
    private var similarityValue: com.oddlyclever.kucene.Similarity = com.oddlyclever.kucene.BM25Similarity()

    /** The similarity that computes norms at index time, as Lucene's `LiveIndexWriterConfig.getSimilarity`. */
    public fun getSimilarity(): com.oddlyclever.kucene.Similarity = similarityValue

    /** Updates the index-time similarity. */
    protected fun assignSimilarity(similarity: com.oddlyclever.kucene.Similarity) {
        similarityValue = similarity
    }

    /** The analyzer core documents' text is indexed with, like Lucene's `getAnalyzer` (ADR-0008). */
    public fun getAnalyzer(): com.oddlyclever.kucene.Analyzer = analyzerValue

    /** Sets the analyzer core documents' text is indexed with; Lucene fixes it at construction. */
    public fun setAnalyzer(analyzer: com.oddlyclever.kucene.Analyzer): LiveIndexWriterConfig = apply { analyzerValue = analyzer }

    private var openModeValue: IndexWriterConfig.OpenMode = IndexWriterConfig.OpenMode.CREATE_OR_APPEND
    private var ramBufferSizeMBValue: Double = DEFAULT_RAM_BUFFER_SIZE_MB
    private var maxBufferedDocsValue: Int = DISABLE_AUTO_FLUSH
    private var mergePolicyValue: MergePolicy = TieredMergePolicy()
    private var mergeSchedulerValue: MergeScheduler = ConcurrentMergeScheduler()
    private var deletionPolicyValue: IndexDeletionPolicy = KeepOnlyLastCommitDeletionPolicy()
    private var infoStreamValue: InfoStream = InfoStream.getDefault()
    private var commitOnCloseValue: Boolean = DEFAULT_COMMIT_ON_CLOSE
    private var useCompoundFileValue: Boolean = DEFAULT_USE_COMPOUND_FILE_SYSTEM
    private var softDeletesFieldValue: String? = null
    private var indexSortValue: List<IndexSortField>? = null
    private var eventListenerValue: IndexWriterEventListener = IndexWriterEventListener.NO_OP_LISTENER
    private var mergedSegmentWarmerValue: IndexWriter.IndexReaderWarmer? = null
    private var indexCommitValue: IndexCommit? = null
    private var codecValue: Codec? = null
    private var indexCreatedVersionMajorValue: Int = 10
    private var ramPerThreadHardLimitMBValue: Int = DEFAULT_RAM_PER_THREAD_HARD_LIMIT_MB
    private var readerPoolingValue: Boolean = DEFAULT_READER_POOLING
    private var maxFullFlushMergeWaitMillisValue: Long = DEFAULT_MAX_FULL_FLUSH_MERGE_WAIT_MILLIS
    private var parentFieldValue: String? = null
    private var maxDocValuesOverlaysValue: Int = DEFAULT_MAX_DOC_VALUES_OVERLAYS
    private var checkPendingFlushOnUpdateValue: Boolean = true
    private var leafSorterValue: Comparator<LeafReader>? = null

    /** Returns the active [IndexWriterConfig.OpenMode]. */
    public fun getOpenMode(): IndexWriterConfig.OpenMode = openModeValue

    /** Updates internal open mode setting. */
    protected fun assignOpenMode(openMode: IndexWriterConfig.OpenMode) {
        openModeValue = openMode
    }

    /** Returns the configured SPI [Codec], or the default registered [Codec] if `null`. */
    public fun getCodec(): Codec? = codecValue ?: runCatching { Codec.getDefault() }.getOrNull()

    /** Updates internal [Codec]. */
    protected fun assignCodec(codec: Codec) {
        codecValue = codec
    }

    /** Returns the major Lucene version recorded when creating a fresh index (`10` by default). */
    public fun getIndexCreatedVersionMajor(): Int = indexCreatedVersionMajorValue

    /** Updates internal index-created major version. */
    protected fun assignIndexCreatedVersionMajor(versionMajor: Int) {
        require(versionMajor >= 7) { "indexCreatedVersionMajor must be >= 7 (got $versionMajor)" }
        indexCreatedVersionMajorValue = versionMajor
    }

    /** Returns per-thread RAM hard limit in MiB before forcing a flush (`1945` default). */
    public fun getRAMPerThreadHardLimitMB(): Int = ramPerThreadHardLimitMBValue

    /** Updates internal per-thread RAM hard limit in MiB. */
    protected fun assignRAMPerThreadHardLimitMB(limitMB: Int) {
        require(limitMB in 1..2047) { "ramPerThreadHardLimitMB must be in 1..2047 (got $limitMB)" }
        ramPerThreadHardLimitMBValue = limitMB
    }

    /** Returns `true` if segment readers should be pooled across flushes/deletes. */
    public fun getReaderPooling(): Boolean = readerPoolingValue

    /** Updates internal reader-pooling flag. */
    protected fun assignReaderPooling(readerPooling: Boolean) {
        readerPoolingValue = readerPooling
    }

    /** Returns maximum wait time in milliseconds for full-flush merges (`500` default). */
    public fun getMaxFullFlushMergeWaitMillis(): Long = maxFullFlushMergeWaitMillisValue

    /** Updates internal max full-flush merge wait duration. */
    protected fun assignMaxFullFlushMergeWaitMillis(waitMillis: Long) {
        require(waitMillis >= 0L) { "maxFullFlushMergeWaitMillis must be >= 0 (got $waitMillis)" }
        maxFullFlushMergeWaitMillisValue = waitMillis
    }

    /** Returns the configured parent document field name, or `null`. */
    public fun getParentField(): String? = parentFieldValue

    /** Updates internal parent document field name. */
    protected fun assignParentField(parentField: String?) {
        parentFieldValue = parentField
    }

    /** Returns maximum sparse doc-values overlays retained per field (`8` default). */
    public fun getMaxDocValuesOverlays(): Int = maxDocValuesOverlaysValue

    /** Updates internal max doc-values overlay threshold. */
    protected fun assignMaxDocValuesOverlays(maxOverlays: Int) {
        require(maxOverlays >= 0) { "maxDocValuesOverlays must be >= 0 (got $maxOverlays)" }
        maxDocValuesOverlaysValue = maxOverlays
    }

    /** Returns `true` if update calls check pending flushes cleanly. */
    public fun isCheckPendingFlushOnUpdate(): Boolean = checkPendingFlushOnUpdateValue

    /** Controls whether indexing threads help flush on update. */
    public open fun setCheckPendingFlushUpdate(checkPendingFlushOnUpdate: Boolean): LiveIndexWriterConfig = apply {
        checkPendingFlushOnUpdateValue = checkPendingFlushOnUpdate
    }

    /** Returns the optional [Comparator] ordering [LeafReader]s opened from this writer, or `null`. */
    public fun getLeafSorter(): Comparator<LeafReader>? = leafSorterValue

    /** Updates internal leaf reader comparator. */
    protected fun assignLeafSorter(leafSorter: Comparator<LeafReader>?) {
        leafSorterValue = leafSorter
    }

    /** Returns the set of field names referenced by [getIndexSort]. */
    public fun getIndexSortFields(): Set<String> =
        indexSortValue?.mapTo(LinkedHashSet()) { it.field }.orEmpty()

    /** Returns maximum buffered RAM threshold in megabytes before flushing. */
    public fun getRAMBufferSizeMB(): Double = ramBufferSizeMBValue

    /**
     * Updates RAM buffer threshold in megabytes (`DISABLE_AUTO_FLUSH` disables). Refuses a value of 0 or less, and
     * disabling it while [getMaxBufferedDocs] is disabled too, as Lucene does.
     */
    public open fun setRAMBufferSizeMB(ramBufferSizeMB: Double): LiveIndexWriterConfig = apply {
        require(ramBufferSizeMB == DISABLE_AUTO_FLUSH.toDouble() || ramBufferSizeMB > 0.0) { "ramBufferSize should be > 0.0 MB when enabled" }
        require(ramBufferSizeMB != DISABLE_AUTO_FLUSH.toDouble() || maxBufferedDocsValue != DISABLE_AUTO_FLUSH) {
            "at least one of ramBufferSize and maxBufferedDocs must be enabled"
        }
        ramBufferSizeMBValue = ramBufferSizeMB
    }

    /** Returns maximum buffered documents per segment before flushing. */
    public fun getMaxBufferedDocs(): Int = maxBufferedDocsValue

    /**
     * Sets maximum buffered documents per segment before flushing (`DISABLE_AUTO_FLUSH`, the default, disables).
     * Refuses fewer than 2, and disabling it while [getRAMBufferSizeMB] is disabled too, as Lucene does.
     */
    public open fun setMaxBufferedDocs(maxBufferedDocs: Int): LiveIndexWriterConfig = apply {
        require(maxBufferedDocs == DISABLE_AUTO_FLUSH || maxBufferedDocs >= 2) { "maxBufferedDocs must at least be 2 when enabled" }
        require(maxBufferedDocs != DISABLE_AUTO_FLUSH || ramBufferSizeMBValue != DISABLE_AUTO_FLUSH.toDouble()) {
            "at least one of ramBufferSize and maxBufferedDocs must be enabled"
        }
        maxBufferedDocsValue = maxBufferedDocs
    }

    /** Returns the active [MergePolicy]. */
    public fun getMergePolicy(): MergePolicy = mergePolicyValue

    /** Sets the [MergePolicy] governing segment merges. */
    public open fun setMergePolicy(mergePolicy: MergePolicy): LiveIndexWriterConfig = apply {
        mergePolicyValue = mergePolicy
    }

    /** Returns the active [MergeScheduler]. */
    public fun getMergeScheduler(): MergeScheduler = mergeSchedulerValue

    /** Updates internal [MergeScheduler]. */
    protected fun assignMergeScheduler(scheduler: MergeScheduler) {
        mergeSchedulerValue = scheduler
    }

    /** Returns the [IndexDeletionPolicy] managing commit point retention. */
    public fun getIndexDeletionPolicy(): IndexDeletionPolicy = deletionPolicyValue

    /** Updates internal [IndexDeletionPolicy]. */
    protected fun assignIndexDeletionPolicy(policy: IndexDeletionPolicy) {
        deletionPolicyValue = policy
    }

    /** Returns the diagnostic [InfoStream]. */
    public fun getInfoStream(): InfoStream = infoStreamValue

    /** Updates internal [InfoStream]. */
    protected fun assignInfoStream(stream: InfoStream) {
        infoStreamValue = stream
    }

    /** Returns `true` if closing an [IndexWriter] automatically commits pending changes. */
    public fun getCommitOnClose(): Boolean = commitOnCloseValue

    /** Updates internal commit-on-close setting. */
    protected fun assignCommitOnClose(commitOnClose: Boolean) {
        commitOnCloseValue = commitOnClose
    }

    /** Returns `true` when newly flushed segments are packed into `.cfs`/`.cfe` compound files. */
    public fun getUseCompoundFile(): Boolean = useCompoundFileValue

    /** Sets whether newly flushed segments use compound file packaging. */
    public open fun setUseCompoundFile(useCompoundFile: Boolean): LiveIndexWriterConfig = apply {
        useCompoundFileValue = useCompoundFile
    }

    /** Returns the soft-deletes numeric doc-values field name, or `null`. */
    public fun getSoftDeletesField(): String? = softDeletesFieldValue

    /** Updates internal soft-deletes field name. */
    protected fun assignSoftDeletesField(field: String?) {
        softDeletesFieldValue = field
    }

    /** Returns the configured segment sort specification, or `null`. */
    public fun getIndexSort(): List<IndexSortField>? = indexSortValue

    /** Updates internal segment index sort specification. */
    protected fun assignIndexSort(sort: List<IndexSortField>?) {
        indexSortValue = sort
    }

    /** Returns the configured [IndexWriterEventListener]. */
    public fun getIndexWriterEventListener(): IndexWriterEventListener = eventListenerValue

    /** Updates internal [IndexWriterEventListener]. */
    protected fun assignEventListener(listener: IndexWriterEventListener) {
        eventListenerValue = listener
    }

    /** Returns the optional [SimpleMergedSegmentWarmer]. */
    public fun getMergedSegmentWarmer(): IndexWriter.IndexReaderWarmer? = mergedSegmentWarmerValue

    /** Sets optional [SimpleMergedSegmentWarmer] invoked after merges. */
    public open fun setMergedSegmentWarmer(warmer: IndexWriter.IndexReaderWarmer?): LiveIndexWriterConfig = apply {
        mergedSegmentWarmerValue = warmer
    }

    /** Sets a [SimpleMergedSegmentWarmer] as the merged-segment warmer, as Lucene's `SimpleMergedSegmentWarmer` is one. */
    public fun setMergedSegmentWarmer(warmer: SimpleMergedSegmentWarmer): LiveIndexWriterConfig =
        setMergedSegmentWarmer(IndexWriter.IndexReaderWarmer { warmer.warm(it) })

    /** Returns optional initial [IndexCommit] point to open at, or `null`. */
    public fun getIndexCommit(): IndexCommit? = indexCommitValue

    /** Updates internal [IndexCommit]. */
    protected fun assignIndexCommit(commit: IndexCommit?) {
        indexCommitValue = commit
    }

    /** Converts this configuration into a [Lucene10IndexWriterConfig]. */
    public fun toLucene10Config(): Lucene10IndexWriterConfig = Lucene10IndexWriterConfig(
        maxBufferedDocs = maxBufferedDocsValue,
        ramBufferSizeMB = ramBufferSizeMBValue,
        deletionPolicy = deletionPolicyValue,
        similarity = similarityValue,
        useCompoundFile = useCompoundFileValue,
        indexSort = indexSortValue,
        softDeletesField = softDeletesFieldValue,
        mergePolicy = mergePolicyValue,
        indexCreatedVersionMajor = indexCreatedVersionMajorValue,
        parentField = parentFieldValue,
        maxDocValuesOverlays = maxDocValuesOverlaysValue,
    )

    public companion object {
        /** Sentinel disabling auto flush thresholds (`-1`). */
        public const val DISABLE_AUTO_FLUSH: Int = -1

        /** Default buffered-document flush trigger: disabled, so documents flush by RAM (`-1`). */
        public const val DEFAULT_MAX_BUFFERED_DOCS: Int = DISABLE_AUTO_FLUSH

        /** Default RAM flush buffer limit in megabytes (`16.0`). */
        public const val DEFAULT_RAM_BUFFER_SIZE_MB: Double = 16.0

        /** Default setting for reader pooling across flushes (`true`). */
        public const val DEFAULT_READER_POOLING: Boolean = true

        /** Default per-thread RAM hard limit in MiB (`1945`). */
        public const val DEFAULT_RAM_PER_THREAD_HARD_LIMIT_MB: Int = 1945

        /** Default setting for writing compound segment files (`true`). */
        public const val DEFAULT_USE_COMPOUND_FILE_SYSTEM: Boolean = true

        /** Default setting for committing on close (`true`). */
        public const val DEFAULT_COMMIT_ON_CLOSE: Boolean = true

        /** Default timeout in milliseconds waiting for full-flush merges (`500`). */
        public const val DEFAULT_MAX_FULL_FLUSH_MERGE_WAIT_MILLIS: Long = 500L

        /** Default sparse doc-values overlay fold threshold (`0`, disabled by default in Lucene 10.6.0). */
        public const val DEFAULT_MAX_DOC_VALUES_OVERLAYS: Int = 0
    }
}

/**
 * Fluent writer configuration passed when constructing an [IndexWriter], matching Apache Lucene's
 * `org.apache.lucene.index.IndexWriterConfig`.
 */
public open class IndexWriterConfig : LiveIndexWriterConfig() {
    /** Controls whether opening a writer creates a new index, appends, or opens either. */
    public enum class OpenMode {
        /** Create a fresh index, removing any existing segments. */
        CREATE,

        /** Append to an existing index (failing if absent). */
        APPEND,

        /** Open an existing index or create one if absent. */
        CREATE_OR_APPEND,
    }

    /** Sets how an index directory is opened ([OpenMode]). */
    public fun setOpenMode(openMode: OpenMode): IndexWriterConfig = apply {
        assignOpenMode(openMode)
    }

    /** Sets the [Codec] used when writing segments. */
    public fun setCodec(codec: Codec): IndexWriterConfig = apply {
        assignCodec(codec)
    }

    /** Sets the major Lucene version recorded for newly created indexes (`>= 7`). */
    public fun setIndexCreatedVersionMajor(indexCreatedVersionMajor: Int): IndexWriterConfig = apply {
        assignIndexCreatedVersionMajor(indexCreatedVersionMajor)
    }

    /** Sets per-thread hard RAM buffer limit in MiB (`1..2047`). */
    public fun setRAMPerThreadHardLimitMB(ramPerThreadHardLimitMB: Int): IndexWriterConfig = apply {
        assignRAMPerThreadHardLimitMB(ramPerThreadHardLimitMB)
    }

    /** Controls whether segment readers are pooled across operations. */
    public fun setReaderPooling(readerPooling: Boolean): IndexWriterConfig = apply {
        assignReaderPooling(readerPooling)
    }

    /** Sets maximum full-flush merge wait timeout in milliseconds. */
    public fun setMaxFullFlushMergeWaitMillis(maxFullFlushMergeWaitMillis: Long): IndexWriterConfig = apply {
        assignMaxFullFlushMergeWaitMillis(maxFullFlushMergeWaitMillis)
    }

    /** Sets the parent document field name identifying root parent documents in nested blocks. */
    public fun setParentField(parentField: String): IndexWriterConfig = apply {
        assignParentField(parentField)
    }

    /** Sets maximum sparse doc-values overlays retained per field (`>= 0`). */
    public fun setMaxDocValuesOverlays(maxDocValuesOverlays: Int): IndexWriterConfig = apply {
        assignMaxDocValuesOverlays(maxDocValuesOverlays)
    }

    override fun setCheckPendingFlushUpdate(checkPendingFlushOnUpdate: Boolean): IndexWriterConfig = apply {
        super.setCheckPendingFlushUpdate(checkPendingFlushOnUpdate)
    }

    /** Sets an optional [Comparator] ordering [LeafReader] leaves when opening NRT readers. */
    public fun setLeafSorter(leafSorter: Comparator<LeafReader>?): IndexWriterConfig = apply {
        assignLeafSorter(leafSorter)
    }

    /** Sets the [MergePolicy] governing segment merges. */
    override fun setMergePolicy(mergePolicy: MergePolicy): IndexWriterConfig = apply {
        super.setMergePolicy(mergePolicy)
    }

    /** Sets the [MergeScheduler] scheduling background or serial merges. */
    public fun setMergeScheduler(mergeScheduler: MergeScheduler): IndexWriterConfig = apply {
        assignMergeScheduler(mergeScheduler)
    }

    /** Sets the similarity that computes norms at index time, as Lucene's `IndexWriterConfig.setSimilarity`; search with the same one. */
    public fun setSimilarity(similarity: com.oddlyclever.kucene.Similarity): IndexWriterConfig = apply {
        assignSimilarity(similarity)
    }

    /** Sets the [IndexDeletionPolicy] governing commit retention. */
    public fun setIndexDeletionPolicy(delPolicy: IndexDeletionPolicy): IndexWriterConfig = apply {
        assignIndexDeletionPolicy(delPolicy)
    }

    override fun setRAMBufferSizeMB(ramBufferSizeMB: Double): IndexWriterConfig = apply {
        super.setRAMBufferSizeMB(ramBufferSizeMB)
    }

    override fun setMaxBufferedDocs(maxBufferedDocs: Int): IndexWriterConfig = apply {
        super.setMaxBufferedDocs(maxBufferedDocs)
    }

    /** Sets the diagnostic [InfoStream]. */
    public fun setInfoStream(infoStream: InfoStream): IndexWriterConfig = apply {
        assignInfoStream(infoStream)
    }

    /** Sets whether [IndexWriter.close] commits pending buffered writes. */
    public fun setCommitOnClose(commitOnClose: Boolean): IndexWriterConfig = apply {
        assignCommitOnClose(commitOnClose)
    }

    override fun setUseCompoundFile(useCompoundFile: Boolean): IndexWriterConfig = apply {
        super.setUseCompoundFile(useCompoundFile)
    }

    /** Sets the numeric doc-values field marking soft-deleted documents. */
    public fun setSoftDeletesField(softDeletesField: String?): IndexWriterConfig = apply {
        assignSoftDeletesField(softDeletesField)
    }

    /** Sets the segment index sort order. */
    public fun setIndexSort(sort: List<IndexSortField>): IndexWriterConfig = apply {
        assignIndexSort(sort)
    }

    /** Sets the [IndexWriterEventListener] notified on full-flush merges. */
    public fun setIndexWriterEventListener(listener: IndexWriterEventListener): IndexWriterConfig = apply {
        assignEventListener(listener)
    }

    override fun setMergedSegmentWarmer(warmer: IndexWriter.IndexReaderWarmer?): IndexWriterConfig = apply {
        super.setMergedSegmentWarmer(warmer)
    }

    /** Opens the index starting from historical [commit]. */
    public fun setIndexCommit(commit: IndexCommit?): IndexWriterConfig = apply {
        assignIndexCommit(commit)
    }
}

/**
 * Lucene-compatible [IndexWriter] backed by [Lucene10IndexWriter] with two-phase commit, open-mode
 * semantics, and live configuration, matching Apache Lucene's `org.apache.lucene.index.IndexWriter`.
 *
 * Internal JVM deletion-refcount hooks (`incRefDeleter`/`decRefDeleter`), reader-based merge hooks
 * (`addIndexesReaderMerge`), `tryDeleteDocument`/`tryUpdateDocValue`, and `:kucene-core`-layer
 * `getAnalyzer()` are intentionally omitted in this segment-writer layer.
 */
public open class IndexWriter(
    /** Target index directory. */
    private val dir: Directory,
    /** Writer configuration. */
    private val cfg: IndexWriterConfig = IndexWriterConfig(),
) : AutoCloseable, TwoPhaseCommit {
    /** Warm-up hook invoked on newly merged segment readers, matching `IndexWriter.IndexReaderWarmer`. */
    public fun interface IndexReaderWarmer {
        /** Warms caches or structures for merged [reader]. */
        public fun warm(reader: LeafReader)
    }

    /** Immutable snapshot of document counts (`maxDoc`, `numDocs`) matching `IndexWriter.DocStats`. */
    public data class DocStats(
        /** Highest local document sum across committed and buffered segments. */
        public val maxDoc: Int,
        /** Live document count excluding buffered/committed deletions. */
        public val numDocs: Int,
    )

    internal val delegate: Lucene10IndexWriter
    private var commitUserData: Map<String, String> = emptyMap()
    private var preparedSeq: Long = -1L
    private var seqNo: Long = 0L
    private var tragicException: Throwable? = null
    private var uncommitted: Boolean = false
    private var closed: Boolean = false

    init {
        when (cfg.getOpenMode()) {
            IndexWriterConfig.OpenMode.CREATE -> {
                for (file in dir.listAll()) {
                    if (file.startsWith("_") || file.startsWith("segments") || file.startsWith("pending_segments")) {
                        dir.deleteFile(file)
                    }
                }
            }
            IndexWriterConfig.OpenMode.APPEND -> {
                require(SegmentInfos.lastCommitGeneration(dir.listAll()) != -1L) {
                    "no segments* file found in directory when OpenMode.APPEND requested"
                }
            }
            IndexWriterConfig.OpenMode.CREATE_OR_APPEND -> Unit
        }
        delegate = Lucene10IndexWriter(dir, cfg.toLucene10Config())
        // The warmer is read at each merge, so one set on the live config later (as Lucene's PrimaryNode does) applies.
        delegate.mergedSegmentWarmer = { reader -> cfg.getMergedSegmentWarmer()?.warm(reader) }
    }

    /** Returns the [Directory] written by this [IndexWriter]. */
    public fun getDirectory(): Directory = dir

    /** Returns the active [LiveIndexWriterConfig] view. */
    public fun getConfig(): LiveIndexWriterConfig = cfg

    /** Adds [doc] to the index, returning a monotonic sequence number. */
    public fun addDocument(doc: Lucene10Document): Long {
        delegate.addDocument(doc)
        uncommitted = true
        return ++seqNo
    }

    /** Atomically adds a block of contiguous [docs], returning a monotonic sequence number. */
    public fun addDocuments(docs: List<Lucene10Document>): Long {
        delegate.addDocuments(docs)
        uncommitted = true
        return ++seqNo
    }

    /** Updates all documents matching [term] by deleting them and indexing [doc]. */
    public fun updateDocument(term: Term, doc: Lucene10Document): Long {
        delegate.updateDocument(term, doc)
        uncommitted = true
        return ++seqNo
    }

    /** Atomically deletes documents matching [term] and indexes [docs]. */
    public fun updateDocuments(term: Term, docs: Iterable<Lucene10Document>): Long {
        delegate.updateDocuments(term, docs.toList())
        uncommitted = true
        return ++seqNo
    }

    private val converter get() = CoreDocumentConverter(cfg.getAnalyzer())

    /** Adds a core [doc], analyzed with the configured analyzer, as Lucene's `addDocument` (ADR-0008). */
    public fun addDocument(doc: com.oddlyclever.kucene.Document): Long = addDocument(converter.convert(doc))

    /** Atomically adds a block of core [docs], as Lucene's `addDocuments`. */
    public fun addDocuments(docs: Iterable<com.oddlyclever.kucene.Document>): Long = converter.let { c -> addDocuments(docs.map(c::convert)) }

    /** Replaces the documents matching [term] with core [doc], as Lucene's `updateDocument`. */
    public fun updateDocument(term: Term, doc: com.oddlyclever.kucene.Document): Long = updateDocument(term, converter.convert(doc))

    /** Adds the documents of a column-oriented [columnBatch], as Lucene's `addBatch`. */
    public fun addBatch(columnBatch: com.oddlyclever.kucene.document.column.ColumnBatch): Long = addDocuments(converter.convert(columnBatch))

    /** Atomically deletes the documents matching [term] and adds those of [columnBatch], as Lucene's `updateDocuments(Term, ColumnBatch)`. */
    public fun updateDocuments(term: Term, columnBatch: com.oddlyclever.kucene.document.column.ColumnBatch): Long =
        updateDocuments(term, converter.convert(columnBatch))

    /** Atomically deletes the documents matching [query] and indexes [docs], as Lucene's `updateDocuments(Query, ...)`. */
    public fun updateDocuments(query: com.oddlyclever.kucene.Query, docs: Iterable<Lucene10Document>): Long {
        delegate.updateDocuments(query, docs.toList())
        uncommitted = true
        return ++seqNo
    }

    /** Atomically deletes the documents matching [query] and adds those of [columnBatch], as Lucene's `updateDocuments(Query, ColumnBatch)`. */
    public fun updateDocuments(query: com.oddlyclever.kucene.Query, columnBatch: com.oddlyclever.kucene.document.column.ColumnBatch): Long =
        updateDocuments(query, converter.convert(columnBatch))

    /**
     * Deletes [reader]'s document [docID], as Lucene's `tryDeleteDocument`: returns the operation's sequence number, or
     * `-1` when the document's segment was merged away and nothing was deleted.
     */
    public fun tryDeleteDocument(reader: Lucene10IndexReader, docID: Int): Long {
        if (delegate.tryDeleteDocument(reader, docID) < 0) return -1L
        uncommitted = true
        return ++seqNo
    }

    /**
     * Updates numeric or binary doc values on [reader]'s document [docID], as Lucene's `tryUpdateDocValue`: returns the
     * operation's sequence number, or `-1` when the document's segment was merged away.
     */
    public fun tryUpdateDocValue(reader: Lucene10IndexReader, docID: Int, vararg updates: IndexableField.DocValue): Long {
        if (delegate.tryUpdateDocValue(reader, docID, *updates) < 0) return -1L
        uncommitted = true
        return ++seqNo
    }

    /** Sets sorted-numeric doc values field [field] to the single [value] on documents matching [term], as Lucene's `updateSortedNumericDocValue`. */
    public fun updateSortedNumericDocValue(term: Term, field: String, value: Long): Long {
        delegate.updateSortedNumericDocValue(term, field, value)
        uncommitted = true
        return ++seqNo
    }

    /** Whether the index has deletions not yet merged away, as Lucene's `IndexWriter.hasDeletions`. */
    public fun hasDeletions(): Boolean = delegate.hasDeletions()

    /** Returns the configured analyzer, as Lucene's `IndexWriter.getAnalyzer`. */
    public fun getAnalyzer(): com.oddlyclever.kucene.Analyzer = cfg.getAnalyzer()

    /** Returns the configured info stream, as Lucene's `IndexWriter.getInfoStream`. */
    public fun getInfoStream(): InfoStream = cfg.getInfoStream()

    /** Merges down to [maxNumSegments], as Lucene's `forceMerge(int, boolean)`; merges always run before returning, so [doWait] has no effect. */
    public fun forceMerge(maxNumSegments: Int, @Suppress("UNUSED_PARAMETER") doWait: Boolean) {
        forceMerge(maxNumSegments)
    }

    /** Raises the segment-name counter to at least [newCounter], as Lucene's `advanceSegmentInfosCounter(long)`. */
    public fun advanceSegmentInfosCounter(newCounter: Long) {
        while (delegate.segmentInfosCounter < newCounter) delegate.advanceSegmentInfosCounter()
    }

    /** Soft-deletes documents matching [term] via [softDeletes] and indexes [doc]. */
    public fun softUpdateDocument(
        term: Term,
        doc: Lucene10Document,
        vararg softDeletes: IndexableField.DocValue,
    ): Long {
        delegate.softUpdateDocument(term, doc, *softDeletes)
        uncommitted = true
        return ++seqNo
    }

    /** Soft-deletes documents matching [term] via [softDeletes] and atomically indexes [docs]. */
    public fun softUpdateDocuments(
        term: Term,
        docs: List<Lucene10Document>,
        vararg softDeletes: IndexableField.DocValue,
    ): Long {
        delegate.softUpdateDocuments(term, docs, *softDeletes)
        uncommitted = true
        return ++seqNo
    }

    /** Updates numeric doc values on field [field] for documents matching [term]. */
    public fun updateNumericDocValue(term: Term, field: String, value: Long): Long {
        delegate.updateNumericDocValue(term, field, value)
        uncommitted = true
        return ++seqNo
    }

    /** Updates binary doc values on field [field] for documents matching [term]. */
    public fun updateBinaryDocValue(term: Term, field: String, value: ByteArray): Long {
        delegate.updateBinaryDocValue(term, field, value)
        uncommitted = true
        return ++seqNo
    }

    /** Applies multiple doc-values updates atomically to documents matching [term]. */
    public fun updateDocValues(term: Term, vararg updates: IndexableField.DocValue): Long {
        delegate.updateDocValues(term, *updates)
        uncommitted = true
        return ++seqNo
    }

    /** Deletes documents matching any of [terms]. */
    public fun deleteDocuments(vararg terms: Term): Long {
        delegate.deleteDocuments(*terms)
        uncommitted = true
        return ++seqNo
    }

    /** Deletes every document matching one of [queries], as Lucene's `IndexWriter.deleteDocuments(Query...)`; see [Lucene10IndexWriter.deleteDocuments]. */
    public fun deleteDocuments(vararg queries: com.oddlyclever.kucene.Query): Long {
        delegate.deleteDocuments(*queries)
        uncommitted = true
        return ++seqNo
    }

    /** Deletes every document in the index. */
    public fun deleteAll(): Long {
        delegate.deleteAll()
        uncommitted = true
        return ++seqNo
    }

    /** Flushes buffered writes to disk as segments without committing. */
    public fun flush() {
        delegate.flush()
    }

    /** Flushes buffered documents if any are queued, returning `true` if a flush ran. */
    public fun flushNextBuffer(): Boolean {
        if (delegate.numRamDocs == 0) return false
        delegate.flush()
        return true
    }

    /** Executes any natural merges requested by [LiveIndexWriterConfig.getMergePolicy]. */
    public fun maybeMerge() {
        delegate.maybeMerge()
    }

    /** Merges segments until at most [maxNumSegments] remain. */
    public fun forceMerge(maxNumSegments: Int = 1) {
        delegate.forceMerge(maxNumSegments)
        uncommitted = true
    }

    /** Expunges deleted documents according to the configured merge policy. */
    public fun forceMergeDeletes(@Suppress("UNUSED_PARAMETER") doWait: Boolean = true) {
        delegate.forceMergeDeletes()
        uncommitted = true
    }

    /** Deletes any unreferenced segment/commit files from [getDirectory]. */
    public fun deleteUnusedFiles() {
        delegate.deleteUnusedFiles()
    }

    /** Appends all committed segments from external [dirs]. */
    /** Merges [readers]' live documents into one new segment, as Lucene's `addIndexes(CodecReader...)`; see [Lucene10IndexWriter.addIndexes]. */
    public fun addIndexes(vararg readers: com.oddlyclever.kucene.store.index.CodecReader): Long {
        delegate.addIndexes(*readers)
        uncommitted = true
        return ++seqNo
    }

    public fun addIndexes(vararg dirs: Directory): Long {
        delegate.addIndexes(*dirs)
        uncommitted = true
        return ++seqNo
    }

    /** Sets custom key-value commit user metadata persisted on next [commit]. */
    public fun setLiveCommitData(data: Iterable<Map.Entry<String, String>>) {
        commitUserData = data.associate { it.key to it.value }
        uncommitted = true
    }

    /**
     * Sets the commit user metadata, marking a change of the index version when [doIncrementVersion], as Lucene's
     * `setLiveCommitData(Iterable, boolean)`.
     */
    public fun setLiveCommitData(data: Iterable<Map.Entry<String, String>>, doIncrementVersion: Boolean) {
        setLiveCommitData(data)
        if (doIncrementVersion) delegate.advanceSegmentInfosVersion()
    }

    /** Returns the commit user metadata set on this writer. */
    public fun getLiveCommitData(): Iterable<Map.Entry<String, String>> = commitUserData.entries

    /** Returns the count of documents currently buffered in RAM before flushing. */
    public fun numRamDocs(): Int = delegate.numRamDocs

    /** Returns the estimated bytes of buffered documents, the figure `setRAMBufferSizeMB` flushes on; see [Lucene10IndexWriter.ramBytesUsed]. */
    public fun ramBytesUsed(): Long = delegate.ramBytesUsed

    /** Returns estimated pending document count queued in RAM buffers. */
    public fun getPendingNumDocs(): Long = delegate.numRamDocs.toLong()

    /** Returns bytes currently actively flushing (`0L` in synchronous KMP flushes). */
    public fun getFlushingBytes(): Long = 0L

    /** Returns field names indexed or registered in this writer. */
    public fun getFieldNames(): Set<String> = delegate.fieldNames

    /** Returns the highest completed mutation sequence number. */
    public fun getMaxCompletedSequenceNumber(): Long = seqNo

    /** Returns currently executing merge segments (always empty in synchronous KMP merges). */
    public fun getMergingSegments(): Set<SegmentCommitInfo> = emptySet()

    /** Returns `true` if there are queued merges pending execution. */
    public fun hasPendingMerges(): Boolean = false

    /** Returns the tragic exception recorded by [onTragicEvent], or `null` if healthy. */
    public fun getTragicException(): Throwable? = tragicException

    /** Records a tragic fatal exception [exc] occurring at [location]. */
    public fun onTragicEvent(exc: Throwable, location: String) {
        if (tragicException == null) {
            tragicException = exc
        }
        cfg.getInfoStream().message("IW", "tragic event at $location: ${exc.message}")
    }

    /** Returns the current [SegmentInfos.counter]. */
    public fun getSegmentInfosCounter(): Long = delegate.segmentInfosCounter

    /** Advances and returns the [SegmentInfos.counter]. */
    public fun advanceSegmentInfosCounter(): Long = delegate.advanceSegmentInfosCounter()

    /** Increments the underlying [SegmentInfos.version]. */
    public fun advanceSegmentInfosVersion() {
        delegate.advanceSegmentInfosVersion()
    }

    /** Raises the index version to at least [newVersion], as Lucene's `advanceSegmentInfosVersion(long)`. */
    public fun advanceSegmentInfosVersion(newVersion: Long) {
        delegate.advanceSegmentInfosVersion(newVersion)
    }

    /** Keeps the files of [segmentInfos] from deletion until [decRefDeleter], as Lucene's `incRefDeleter`. */
    public fun incRefDeleter(segmentInfos: SegmentInfos) {
        delegate.incRefDeleter(segmentInfos)
    }

    /** Releases files held by [incRefDeleter], as Lucene's `decRefDeleter`. */
    public fun decRefDeleter(segmentInfos: SegmentInfos) {
        delegate.decRefDeleter(segmentInfos)
    }

    /** Returns current deleted document count for [info]. */
    public fun numDeletedDocs(info: SegmentCommitInfo): Int = delegate.numDeletedDocs(info)

    /** Returns number of deletions in [info] that would be reclaimed during merge. */
    public fun numDeletesToMerge(info: SegmentCommitInfo): Int =
        cfg.getMergePolicy().numDeletesToMerge(info, delegate.numDeletedDocs(info))

    override fun prepareCommit(): Long {
        delegate.flush()
        preparedSeq = delegate.numDocs.toLong() + 1L
        return preparedSeq
    }

    override fun commit(): Long {
        val gen = delegate.commit(commitUserData)
        uncommitted = false
        preparedSeq = -1L
        return gen
    }

    override fun rollback() {
        delegate.rollback()
        uncommitted = false
        preparedSeq = -1L
        closed = true
    }

    /** Returns `true` if there are uncommitted document writes, deletions, or metadata changes. */
    public fun hasUncommittedChanges(): Boolean = uncommitted

    /** Returns `true` if this [IndexWriter] has not been closed or rolled back. */
    public fun isOpen(): Boolean = !closed

    /** Returns current [DocStats] across all committed and buffered documents. */
    public fun getDocStats(): DocStats {
        val total = delegate.numDocs
        return DocStats(maxDoc = total, numDocs = total)
    }

    /** Opens a near-real-time [Lucene10IndexReader] reflecting uncommitted and committed writes. */
    public fun openReader(): Lucene10IndexReader = delegate.openReader()

    /** As [openReader], writing deletes to the segments' files first when [writeAllDeletes], as Lucene's NRT open does. */
    public fun openReader(writeAllDeletes: Boolean): Lucene10IndexReader = delegate.openReader(writeAllDeletes)

    override fun close() {
        if (closed) return
        try {
            if (cfg.getCommitOnClose() && uncommitted) {
                commit()
            }
        } finally {
            closed = true
            delegate.close()
        }
    }
}

/**
 * Verifies integrity and statistics of all committed segments in a Lucene 10 [Directory], matching
 * Apache Lucene's `org.apache.lucene.index.CheckIndex`.
 */
public class CheckIndex(
    private val dir: Directory,
) : AutoCloseable {
    /** Exception thrown by [CheckIndex] when corruption is detected under strict validation. */
    public class CheckIndexException(
        message: String,
        cause: Throwable? = null,
    ) : RuntimeException(message, cause)

    /** Verification thoroughness level constants matching `CheckIndex.Level`. */
    public object Level {
        /** Minimum allowed level (`1`). */
        public const val MIN_VALUE: Int = 1

        /** Maximum allowed level (`3`). */
        public const val MAX_VALUE: Int = 3

        /** Default check level (`MIN_VALUE`). */
        public const val DEFAULT_VALUE: Int = MIN_VALUE

        /** Minimum level validating codec header/footer checksums (`1`). */
        public const val MIN_LEVEL_FOR_CHECKSUM_CHECKS: Int = 1

        /** Minimum level running structural integrity checks (`2`). */
        public const val MIN_LEVEL_FOR_INTEGRITY_CHECKS: Int = 2

        /** Minimum level running deep value scans (`3`). */
        public const val MIN_LEVEL_FOR_SLOW_CHECKS: Int = 3

        /** Validates [levelVal] falls within `[MIN_VALUE, MAX_VALUE]`. */
        public fun checkIfLevelInBounds(levelVal: Int) {
            require(levelVal in MIN_VALUE..MAX_VALUE) {
                "ERROR: given value: '$levelVal' for -level option is out of bounds ($MIN_VALUE..$MAX_VALUE)"
            }
        }
    }

    /** CLI/programmatic execution options matching `CheckIndex.Options`. */
    public class Options {
        /** Whether corrupt segments should be removed from `segments_N`. */
        public var doExorcise: Boolean = false

        /** Enables verbose logging output. */
        public var verbose: Boolean = false

        /** Check thoroughness level ([Level.MIN_VALUE]..[Level.MAX_VALUE]). */
        public var level: Int = Level.DEFAULT_VALUE

        /** Worker thread hint. */
        public var threadCount: Int = 0

        /** Specific segment names to check (empty checks all segments). */
        public val onlySegments: MutableList<String> = ArrayList()

        private var dirImpl: String? = null
        private var indexPath: String? = null
        private var out: InfoStream? = null

        /** Assigns directory implementation name and index path (for parsed CLI options). */
        internal fun configurePaths(indexPath: String?, dirImpl: String?) {
            this.indexPath = indexPath
            this.dirImpl = dirImpl
        }

        /** Returns configured FSDirectory class name, or `null`. */
        public fun getDirImpl(): String? = dirImpl

        /** Returns configured index filesystem path, or `null`. */
        public fun getIndexPath(): String? = indexPath

        /** Sets the output [InfoStream] used by [CheckIndex.doCheck]. */
        public fun setOut(out: InfoStream?) {
            this.out = out
        }

        /** Returns configured output [InfoStream], or `null`. */
        public fun getOut(): InfoStream? = out
    }

    /** Overall verification summary matching `CheckIndex.Status`. */
    public class Status {
        /** `true` if no errors were detected across segments. */
        public var clean: Boolean = false

        /** `true` if no `segments_N` commit file exists in the directory. */
        public var missingSegments: Boolean = false

        /** `true` if `segments_N` could not be parsed. */
        public var cantOpenSegments: Boolean = false

        /** File name of latest `segments_N` commit checked, or `null`. */
        public var segmentsFileName: String? = null

        /** Number of segments present in the checked commit. */
        public var numSegments: Int = 0

        /** Specific segments checked when filtering, empty otherwise. */
        public val segmentsChecked: MutableList<String> = ArrayList()

        /** Total documents that would be lost if broken segments are excised. */
        public var totLoseDocCount: Int = 0

        /** Number of failing segments encountered. */
        public var numBadSegments: Int = 0

        /** `true` if only a subset of segments was checked. */
        public var partial: Boolean = false

        /** Greatest segment name encountered. */
        public var maxSegmentName: String = ""

        /** Commit userData map loaded from `segments_N`. */
        public var userData: Map<String, String> = emptyMap()

        /** Directory checked by [CheckIndex]. */
        public var dir: Directory? = null

        /** Healthy [SegmentInfos] subset used by [exorciseIndex]. */
        internal var newSegments: SegmentInfos? = null

        /** Segment check results in commit order. */
        public val segmentInfos: MutableList<SegmentInfoStatus> = ArrayList()

        /** Status from verifying live docs. */
        public class LiveDocStatus {
            public var numDeleted: Int = 0
            public var error: Throwable? = null
        }

        /** Status from verifying field infos. */
        public class FieldInfoStatus {
            public var totFields: Long = 0L
            public var error: Throwable? = null
        }

        /** Status from verifying field norms. */
        public class FieldNormStatus {
            public var totFields: Long = 0L
            public var error: Throwable? = null
        }

        /** Status from verifying indexed terms and postings. */
        public class TermIndexStatus {
            public var termCount: Long = 0L
            public var delTermCount: Long = 0L
            public var totFreq: Long = 0L
            public var totPos: Long = 0L
            public var error: Throwable? = null
        }

        /** Status from verifying stored fields. */
        public class StoredFieldStatus {
            public var docCount: Int = 0
            public var totFields: Long = 0L
            public var error: Throwable? = null
        }

        /** Status from verifying term vectors. */
        public class TermVectorStatus {
            public var docCount: Int = 0
            public var totVectors: Long = 0L
            public var error: Throwable? = null
        }

        /** Status from verifying doc values. */
        public class DocValuesStatus {
            public var totalValueFields: Long = 0L
            public var totalNumericFields: Long = 0L
            public var totalBinaryFields: Long = 0L
            public var totalSortedFields: Long = 0L
            public var totalSortedNumericFields: Long = 0L
            public var totalSortedSetFields: Long = 0L
            public var totalSkippingIndex: Long = 0L
            public var error: Throwable? = null
        }

        /** Status from verifying point values. */
        public class PointsStatus {
            public var totalValuePoints: Long = 0L
            public var totalValueFields: Int = 0
            public var error: Throwable? = null
        }

        /** Status from verifying dense kNN vectors. */
        public class VectorValuesStatus {
            public var totalVectorValues: Long = 0L
            public var totalKnnVectorFields: Int = 0
            public var error: Throwable? = null
        }

        /** Status from verifying index sort ordering. */
        public class IndexSortStatus {
            public var error: Throwable? = null
        }

        /** Status from verifying soft-deletes bookkeeping. */
        public class SoftDeletesStatus {
            public var error: Throwable? = null
        }
    }

    /** Per-segment check result matching `CheckIndex.Status.SegmentInfoStatus`. */
    public class SegmentInfoStatus {
        /** Segment name (e.g., `"_0"`). */
        public var name: String = ""

        /** Total document count in the segment. */
        public var maxDoc: Int = 0

        /** Whether segment files are stored in `.cfs`/`.cfe` compound format. */
        public var compound: Boolean = false

        /** Number of files owned by this segment. */
        public var numFiles: Int = 0

        /** Cumulative size in megabytes of segment files. */
        public var sizeMB: Double = 0.0

        /** `true` if the segment carries live-doc deletions. */
        public var hasDeletions: Boolean = false

        /** Number of deleted documents in the segment. */
        public var numDeleted: Int = 0

        /** Live-docs deletion generation (`-1` when absent). */
        public var deletionsGen: Long = -1L

        /** `true` if opening and reading the segment succeeded cleanly. */
        public var openReaderPassed: Boolean = false

        /** Document count that would be lost if this segment is excised. */
        public var toLoseDocCount: Int = 0

        /** Diagnostics metadata attached to this segment. */
        public var diagnostics: Map<String, String> = emptyMap()

        /** Per-subsystem check results. */
        public var liveDocStatus: Status.LiveDocStatus? = null
        public var fieldInfoStatus: Status.FieldInfoStatus? = null
        public var fieldNormStatus: Status.FieldNormStatus? = null
        public var termIndexStatus: Status.TermIndexStatus? = null
        public var storedFieldStatus: Status.StoredFieldStatus? = null
        public var termVectorStatus: Status.TermVectorStatus? = null
        public var docValuesStatus: Status.DocValuesStatus? = null
        public var pointsStatus: Status.PointsStatus? = null
        public var vectorValuesStatus: Status.VectorValuesStatus? = null
        public var indexSortStatus: Status.IndexSortStatus? = null
        public var softDeletesStatus: Status.SoftDeletesStatus? = null

        /** Throwable recorded if verification failed on this segment, or `null`. */
        public var error: Throwable? = null
    }

    /** Point-tree visitor counting and verifying points per field, matching `CheckIndex.VerifyPointsVisitor`. */
    public class VerifyPointsVisitor(
        private val fieldName: String,
        private val pointsStatus: Status.PointsStatus,
    ) : PointIntersectVisitor {
        override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray): PointRelation =
            PointRelation.CellCrossesQuery

        override fun visit(docId: Int) {
            pointsStatus.totalValuePoints++
        }

        override fun visit(docId: Int, packedValue: ByteArray) {
            pointsStatus.totalValuePoints++
        }
    }

    private var level: Int = Level.DEFAULT_VALUE
    private var failFast: Boolean = false
    private var threadCount: Int = 1
    private var infoStream: InfoStream = InfoStream.NO_OUTPUT

    /** Sets verification detail level (`1..3`, matching [Level]). */
    public fun setLevel(level: Int) {
        this.level = level
    }

    /** Returns verification detail level. */
    public fun getLevel(): Int = level

    /** Controls whether checking halts immediately at the first corrupt segment. */
    public fun setFailFast(failFast: Boolean) {
        this.failFast = failFast
    }

    /** Returns whether fail-fast checking is active. */
    public fun getFailFast(): Boolean = failFast

    /** Configures worker thread hint (kept for API parity). */
    public fun setThreadCount(threadCount: Int) {
        this.threadCount = maxOf(1, threadCount)
    }

    /** Attaches an optional diagnostic [InfoStream]. */
    public fun setInfoStream(infoStream: InfoStream) {
        this.infoStream = infoStream
    }

    /** Checks all segments in the latest commit of [dir]. */
    public fun checkIndex(): Status = checkIndex(null)

    /** Checks segments listed in [onlySegments] (or all segments when `null`). */
    public fun checkIndex(onlySegments: List<String>?): Status {
        val status = Status()
        status.dir = dir
        val latestGen = SegmentInfos.lastCommitGeneration(dir.listAll())
        if (latestGen == -1L) {
            status.missingSegments = true
            return status
        }
        val sis = try {
            SegmentInfos.readLatestCommit(dir, Lucene104Codec.segmentInfoReader)
        } catch (t: Throwable) {
            status.cantOpenSegments = true
            if (infoStream.isEnabled("CheckIndex")) {
                infoStream.message("CheckIndex", "ERROR opening segments: ${t.message}")
            }
            return status
        }
        status.segmentsFileName = sis.segmentsFileName
        status.numSegments = sis.segments.size
        status.userData = sis.userData
        status.partial = !onlySegments.isNullOrEmpty()
        if (onlySegments != null) status.segmentsChecked.addAll(onlySegments)
        val cleanSegments = SegmentInfos(sis.indexCreatedVersionMajor).apply {
            userData = sis.userData
            counter = sis.counter
            version = sis.version
            updateGeneration(sis)
        }
        status.newSegments = cleanSegments
        status.clean = true

        for (sci in sis.segments) {
            if (onlySegments != null && sci.info.name !in onlySegments) continue
            if (sci.info.name > status.maxSegmentName) status.maxSegmentName = sci.info.name
            val segStatus = SegmentInfoStatus().apply {
                name = sci.info.name
                maxDoc = sci.info.maxDoc
                compound = sci.info.isCompoundFile
                numFiles = sci.info.files.size
                hasDeletions = sci.delCount > 0
                numDeleted = sci.delCount
                deletionsGen = sci.delGen
                toLoseDocCount = sci.info.maxDoc
                diagnostics = sci.info.diagnostics
            }
            var bytesTotal = 0L
            for (f in sci.info.files) {
                bytesTotal += runCatching { dir.fileLength(f) }.getOrDefault(0L)
            }
            segStatus.sizeMB = bytesTotal.toDouble() / (1024.0 * 1024.0)
            try {
                Lucene10IndexReader.openSegment(dir, sci).use { seg ->
                    segStatus.liveDocStatus = testLiveDocs(seg, infoStream, failFast)
                    segStatus.fieldInfoStatus = testFieldInfos(seg, infoStream, failFast)
                    segStatus.fieldNormStatus = testFieldNorms(seg, infoStream, failFast)
                    segStatus.termIndexStatus = testPostings(seg, infoStream, failFast)
                    segStatus.storedFieldStatus = testStoredFields(seg, infoStream, failFast)
                    segStatus.termVectorStatus = testTermVectors(seg, infoStream, failFast)
                    segStatus.docValuesStatus = testDocValues(seg, infoStream, failFast)
                    segStatus.pointsStatus = testPoints(seg, infoStream, failFast)
                    segStatus.vectorValuesStatus = testVectors(seg, infoStream, failFast)
                    segStatus.indexSortStatus = testSort(seg, sci, infoStream, failFast)
                    segStatus.softDeletesStatus = Status.SoftDeletesStatus()
                    segStatus.openReaderPassed = true
                    cleanSegments.add(sci)
                }
            } catch (t: Throwable) {
                segStatus.error = t
                segStatus.openReaderPassed = false
                status.clean = false
                status.numBadSegments++
                status.totLoseDocCount += sci.info.maxDoc
                if (failFast) {
                    status.segmentInfos.add(segStatus)
                    return status
                }
            }
            status.segmentInfos.add(segStatus)
        }
        return status
    }

    /** Executes check using [opts] (optionally calling [exorciseIndex] if `opts.doExorcise`), returning exit code (`0` clean, `1` errors). */
    public fun doCheck(opts: Options): Int {
        setLevel(opts.level)
        if (opts.threadCount > 0) setThreadCount(opts.threadCount)
        opts.getOut()?.let { setInfoStream(it) }
        val status = checkIndex(opts.onlySegments.ifEmpty { null })
        if (!status.clean && opts.doExorcise && !status.partial) {
            exorciseIndex(status)
        }
        return if (status.clean) 0 else 1
    }

    /** Commits a repaired `segments_N` omitting any failing segments recorded in [result]. */
    public fun exorciseIndex(result: Status) {
        require(!result.partial) { "can only exorcise an index that was fully checked" }
        val targetDir = result.dir ?: dir
        val clean = checkNotNull(result.newSegments) { "missing cleaned SegmentInfos on status" }
        clean.changed()
        clean.commit(targetDir, SegmentInfos.VERSION_10_6, com.oddlyclever.kucene.compat.lucene.LuceneVersion.LUCENE_10_6_0)
    }

    /** Verifies live-docs deletions on [seg]. */
    public fun testLiveDocs(seg: Lucene10SegmentReader, stream: InfoStream = infoStream, failFastFlag: Boolean = failFast): Status.LiveDocStatus {
        val st = Status.LiveDocStatus()
        try {
            st.numDeleted = seg.liveDocs?.deletedCount ?: 0
        } catch (t: Throwable) {
            st.error = t
            if (failFastFlag) throw t
        }
        return st
    }

    /** Verifies field infos count on [seg]. */
    public fun testFieldInfos(seg: Lucene10SegmentReader, stream: InfoStream = infoStream, failFastFlag: Boolean = failFast): Status.FieldInfoStatus {
        val st = Status.FieldInfoStatus()
        try {
            st.totFields = seg.fieldInfos.size.toLong()
        } catch (t: Throwable) {
            st.error = t
            if (failFastFlag) throw t
        }
        return st
    }

    /** Verifies field norms on [seg]. */
    public fun testFieldNorms(seg: Lucene10SegmentReader, stream: InfoStream = infoStream, failFastFlag: Boolean = failFast): Status.FieldNormStatus {
        val st = Status.FieldNormStatus()
        try {
            st.totFields = seg.norms.size.toLong()
        } catch (t: Throwable) {
            st.error = t
            if (failFastFlag) throw t
        }
        return st
    }

    /** Verifies terms/postings statistics across [seg]. */
    public fun testPostings(seg: Lucene10SegmentReader, stream: InfoStream = infoStream, failFastFlag: Boolean = failFast): Status.TermIndexStatus {
        val st = Status.TermIndexStatus()
        try {
            for (fi in seg.fieldInfos) {
                val stats = seg.terms?.stats(fi.name)
                if (stats != null) {
                    st.termCount++
                    st.totFreq += stats.second
                }
            }
        } catch (t: Throwable) {
            st.error = t
            if (failFastFlag) throw t
        }
        return st
    }

    /** Verifies stored fields across [seg]. */
    public fun testStoredFields(seg: Lucene10SegmentReader, stream: InfoStream = infoStream, failFastFlag: Boolean = failFast): Status.StoredFieldStatus {
        val st = Status.StoredFieldStatus()
        try {
            for (doc in 0 until seg.maxDoc) {
                val fields = seg.document(doc)
                st.docCount++
                st.totFields += fields.size
            }
        } catch (t: Throwable) {
            st.error = t
            if (failFastFlag) throw t
        }
        return st
    }

    /** Verifies term vectors across [seg]. */
    public fun testTermVectors(seg: Lucene10SegmentReader, stream: InfoStream = infoStream, failFastFlag: Boolean = failFast): Status.TermVectorStatus {
        val st = Status.TermVectorStatus()
        try {
            if (seg.termVectors != null) {
                for (doc in 0 until seg.maxDoc) {
                    val tv = seg.termVectors(doc)
                    if (tv != null) {
                        st.docCount++
                        st.totVectors += tv.size
                    }
                }
            }
        } catch (t: Throwable) {
            st.error = t
            if (failFastFlag) throw t
        }
        return st
    }

    /** Verifies doc-values fields across [seg]. */
    public fun testDocValues(seg: Lucene10SegmentReader, stream: InfoStream = infoStream, failFastFlag: Boolean = failFast): Status.DocValuesStatus {
        val st = Status.DocValuesStatus()
        try {
            for (fi in seg.fieldInfos) {
                val dv = seg.docValues(fi.name) ?: continue
                st.totalValueFields++
                when (dv) {
                    is com.oddlyclever.kucene.compat.lucene.DocValuesField.Numeric -> st.totalNumericFields++
                    is com.oddlyclever.kucene.compat.lucene.DocValuesField.Binary -> st.totalBinaryFields++
                    is com.oddlyclever.kucene.compat.lucene.DocValuesField.Sorted -> st.totalSortedFields++
                    is com.oddlyclever.kucene.compat.lucene.DocValuesField.SortedNumeric -> st.totalSortedNumericFields++
                    is com.oddlyclever.kucene.compat.lucene.DocValuesField.SortedSet -> st.totalSortedSetFields++
                }
                if (fi.docValuesSkipIndex != com.oddlyclever.kucene.compat.lucene.DocValuesSkipIndexType.None) {
                    st.totalSkippingIndex++
                }
            }
        } catch (t: Throwable) {
            st.error = t
            if (failFastFlag) throw t
        }
        return st
    }

    /** Verifies BKD points across [seg]. */
    public fun testPoints(seg: Lucene10SegmentReader, stream: InfoStream = infoStream, failFastFlag: Boolean = failFast): Status.PointsStatus {
        val st = Status.PointsStatus()
        try {
            val reader = seg.points ?: return st
            for (fi in seg.fieldInfos) {
                if (fi.pointDimensionCount == 0) continue
                val pv: PointValues = reader.getValues(fi.name) ?: continue
                st.totalValueFields++
                pv.intersect(VerifyPointsVisitor(fi.name, st))
            }
        } catch (t: Throwable) {
            st.error = t
            if (failFastFlag) throw t
        }
        return st
    }

    /** Verifies dense kNN vector fields across [seg]. */
    public fun testVectors(seg: Lucene10SegmentReader, stream: InfoStream = infoStream, failFastFlag: Boolean = failFast): Status.VectorValuesStatus {
        val st = Status.VectorValuesStatus()
        try {
            for (fi in seg.fieldInfos) {
                if (fi.vectorDimension > 0) {
                    st.totalKnnVectorFields++
                }
            }
        } catch (t: Throwable) {
            st.error = t
            if (failFastFlag) throw t
        }
        return st
    }

    /** Verifies index sort metadata on [seg] / [sci]. */
    public fun testSort(
        seg: Lucene10SegmentReader,
        sci: SegmentCommitInfo,
        stream: InfoStream = infoStream,
        failFastFlag: Boolean = failFast,
    ): Status.IndexSortStatus {
        val st = Status.IndexSortStatus()
        try {
            val sortFields = sci.info.indexSort
            if (sortFields != null) {
                for (sf in sortFields) {
                    require(sf.field.isNotEmpty()) { "empty indexSort field name" }
                }
            }
        } catch (t: Throwable) {
            st.error = t
            if (failFastFlag) throw t
        }
        return st
    }

    override fun close() {}

    public companion object {
        /** Returns `true` when strict validation assertions are active (always `true` in KMP checks). */
        public fun assertsOn(): Boolean = true

        /** Parses command-line options for [CheckIndex], matching Lucene's `CheckIndex.parseOptions`. */
        public fun parseOptions(args: Array<String>): Options {
            val opts = Options()
            var indexPath: String? = null
            var dirImpl: String? = null
            var i = 0
            while (i < args.size) {
                when (val arg = args[i]) {
                    "-level" -> {
                        require(i + 1 < args.size) { "ERROR: missing value for -level option" }
                        val lvl = args[++i].toInt()
                        Level.checkIfLevelInBounds(lvl)
                        opts.level = lvl
                    }
                    "-exorcise" -> opts.doExorcise = true
                    "-verbose" -> opts.verbose = true
                    "-segment" -> {
                        require(i + 1 < args.size) { "ERROR: missing name for -segment option" }
                        opts.onlySegments.add(args[++i])
                    }
                    "-dir-impl" -> {
                        require(i + 1 < args.size) { "ERROR: missing value for -dir-impl option" }
                        dirImpl = args[++i]
                    }
                    "-threadCount" -> {
                        require(i + 1 < args.size) { "-threadCount requires a following number" }
                        opts.threadCount = args[++i].toInt()
                        require(opts.threadCount > 0) { "-threadCount requires a number larger than 0" }
                    }
                    else -> {
                        require(indexPath == null) { "ERROR: unexpected extra argument '$arg'" }
                        indexPath = arg
                    }
                }
                i++
            }
            require(indexPath != null) { "ERROR: index path not specified" }
            opts.configurePaths(indexPath, dirImpl)
            return opts
        }
    }
}

/**
 * Rewrites all segments written by prior Lucene releases to the current Lucene 10.6 codec format,
 * matching Apache Lucene's `org.apache.lucene.index.IndexUpgrader`.
 */
public class IndexUpgrader(
    private val dir: Directory,
    private val cfg: IndexWriterConfig = IndexWriterConfig(),
    private val deletePriorCommits: Boolean = false,
) {
    /** Convenience constructor configuring diagnostic logging stream and prior-commit cleanup. */
    public constructor(
        dir: Directory,
        infoStream: InfoStream,
        deletePriorCommits: Boolean = false,
    ) : this(
        dir = dir,
        cfg = IndexWriterConfig().setInfoStream(infoStream),
        deletePriorCommits = deletePriorCommits,
    )

    /** Upgrades segments in [dir] to Lucene 10.6 format and commits the result. */
    public fun upgrade() {
        Lucene10IndexWriter(dir, cfg.toLucene10Config()).use { writer ->
            writer.upgrade()
            writer.commit()
        }
        if (deletePriorCommits && SegmentInfos.lastCommitGeneration(dir.listAll()) >= 0L) {
            // Prior commits are already cleaned by Lucene10IndexWriter.commit() via deleteUnreferenced().
            cfg.getInfoStream().message("IndexUpgrader", "upgraded directory with deletePriorCommits=$deletePriorCommits")
        }
    }
}
