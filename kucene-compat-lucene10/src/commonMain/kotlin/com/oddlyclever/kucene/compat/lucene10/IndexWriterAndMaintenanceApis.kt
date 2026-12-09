package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.IndexSortField
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.IndexCommit
import com.oddlyclever.kucene.store.index.IndexDeletionPolicy
import com.oddlyclever.kucene.store.index.KeepOnlyLastCommitDeletionPolicy
import com.oddlyclever.kucene.store.index.SimpleMergedSegmentWarmer
import com.oddlyclever.kucene.store.index.TwoPhaseCommit

/**
 * Live mutable runtime settings inspected by an active [IndexWriter], matching Apache Lucene's
 * `org.apache.lucene.index.LiveIndexWriterConfig`.
 */
public open class LiveIndexWriterConfig {
    private var openModeValue: IndexWriterConfig.OpenMode = IndexWriterConfig.OpenMode.CREATE_OR_APPEND
    private var ramBufferSizeMBValue: Double = DEFAULT_RAM_BUFFER_SIZE_MB
    private var maxBufferedDocsValue: Int = 1_000
    private var mergePolicyValue: MergePolicy = TieredSegmentMergePolicy()
    private var mergeSchedulerValue: MergeScheduler = ConcurrentMergeScheduler()
    private var deletionPolicyValue: IndexDeletionPolicy = KeepOnlyLastCommitDeletionPolicy()
    private var infoStreamValue: InfoStream = InfoStream.getDefault()
    private var commitOnCloseValue: Boolean = true
    private var useCompoundFileValue: Boolean = true
    private var softDeletesFieldValue: String? = null
    private var indexSortValue: List<IndexSortField>? = null
    private var eventListenerValue: IndexWriterEventListener = IndexWriterEventListener.NO_OP_LISTENER
    private var mergedSegmentWarmerValue: SimpleMergedSegmentWarmer? = null
    private var indexCommitValue: IndexCommit? = null

    /** Returns the active [IndexWriterConfig.OpenMode]. */
    public fun getOpenMode(): IndexWriterConfig.OpenMode = openModeValue

    /** Updates internal open mode setting. */
    protected fun assignOpenMode(openMode: IndexWriterConfig.OpenMode) {
        openModeValue = openMode
    }

    /** Returns maximum buffered RAM threshold in megabytes before flushing. */
    public fun getRAMBufferSizeMB(): Double = ramBufferSizeMBValue

    /** Updates RAM buffer threshold in megabytes (`DISABLE_AUTO_FLUSH` disables). */
    public open fun setRAMBufferSizeMB(ramBufferSizeMB: Double): LiveIndexWriterConfig = apply {
        ramBufferSizeMBValue = ramBufferSizeMB
    }

    /** Returns maximum buffered documents per segment before flushing. */
    public fun getMaxBufferedDocs(): Int = maxBufferedDocsValue

    /** Sets maximum buffered documents per segment before flushing. */
    public open fun setMaxBufferedDocs(maxBufferedDocs: Int): LiveIndexWriterConfig = apply {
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
    public fun getMergedSegmentWarmer(): SimpleMergedSegmentWarmer? = mergedSegmentWarmerValue

    /** Sets optional [SimpleMergedSegmentWarmer] invoked after merges. */
    public open fun setMergedSegmentWarmer(warmer: SimpleMergedSegmentWarmer?): LiveIndexWriterConfig = apply {
        mergedSegmentWarmerValue = warmer
    }

    /** Returns optional initial [IndexCommit] point to open at, or `null`. */
    public fun getIndexCommit(): IndexCommit? = indexCommitValue

    /** Updates internal [IndexCommit]. */
    protected fun assignIndexCommit(commit: IndexCommit?) {
        indexCommitValue = commit
    }

    /** Converts this configuration into a [Lucene10IndexWriterConfig]. */
    public fun toLucene10Config(): Lucene10IndexWriterConfig = Lucene10IndexWriterConfig(
        maxBufferedDocs = maxBufferedDocsValue.coerceAtLeast(1),
        useCompoundFile = useCompoundFileValue,
        indexSort = indexSortValue,
        softDeletesField = softDeletesFieldValue,
        mergePolicy = mergePolicyValue,
    )

    public companion object {
        /** Sentinel disabling auto flush thresholds (`-1`). */
        public const val DISABLE_AUTO_FLUSH: Int = -1

        /** Default RAM flush buffer limit in megabytes (`16.0`). */
        public const val DEFAULT_RAM_BUFFER_SIZE_MB: Double = 16.0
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

    /** Sets the [MergePolicy] governing segment merges. */
    override fun setMergePolicy(mergePolicy: MergePolicy): IndexWriterConfig = apply {
        super.setMergePolicy(mergePolicy)
    }

    /** Sets the [MergeScheduler] scheduling background or serial merges. */
    public fun setMergeScheduler(mergeScheduler: MergeScheduler): IndexWriterConfig = apply {
        assignMergeScheduler(mergeScheduler)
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

    override fun setMergedSegmentWarmer(warmer: SimpleMergedSegmentWarmer?): IndexWriterConfig = apply {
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
 */
public open class IndexWriter(
    /** Target index directory. */
    private val dir: Directory,
    /** Writer configuration. */
    private val cfg: IndexWriterConfig = IndexWriterConfig(),
) : AutoCloseable, TwoPhaseCommit {
    /** Immutable snapshot of document counts (`maxDoc`, `numDocs`) matching `IndexWriter.DocStats`. */
    public data class DocStats(
        /** Highest local document sum across committed and buffered segments. */
        public val maxDoc: Int,
        /** Live document count excluding buffered/committed deletions. */
        public val numDocs: Int,
    )

    private val delegate: Lucene10IndexWriter
    private var commitUserData: Map<String, String> = emptyMap()
    private var preparedSeq: Long = -1L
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
    }

    /** Returns the [Directory] written by this [IndexWriter]. */
    public fun getDirectory(): Directory = dir

    /** Returns the active [LiveIndexWriterConfig] view. */
    public fun getConfig(): LiveIndexWriterConfig = cfg

    /** Adds [doc] to the index. */
    public fun addDocument(doc: Lucene10Document): Long {
        delegate.addDocument(doc)
        uncommitted = true
        return delegate.numDocs.toLong()
    }

    /** Atomically adds a block of contiguous [docs]. */
    public fun addDocuments(docs: List<Lucene10Document>): Long {
        delegate.addDocuments(docs)
        uncommitted = true
        return delegate.numDocs.toLong()
    }

    /** Updates all documents matching [term] by deleting them and indexing [doc]. */
    public fun updateDocument(term: Term, doc: Lucene10Document): Long {
        delegate.updateDocument(term, doc)
        uncommitted = true
        return delegate.numDocs.toLong()
    }

    /** Deletes documents matching any of [terms]. */
    public fun deleteDocuments(vararg terms: Term): Long {
        delegate.deleteDocuments(*terms)
        uncommitted = true
        return delegate.numDocs.toLong()
    }

    /** Deletes every document in the index. */
    public fun deleteAll(): Long {
        delegate.deleteAll()
        uncommitted = true
        return 0L
    }

    /** Flushes buffered writes to disk as segments without committing. */
    public fun flush() {
        delegate.flush()
    }

    /** Merges segments until at most [maxNumSegments] remain. */
    public fun forceMerge(maxNumSegments: Int = 1) {
        delegate.forceMerge(maxNumSegments)
        uncommitted = true
    }

    /** Appends all committed segments from external [dirs]. */
    public fun addIndexes(vararg dirs: Directory): Long {
        delegate.addIndexes(*dirs)
        uncommitted = true
        return delegate.numDocs.toLong()
    }

    /** Sets custom key-value commit user metadata persisted on next [commit]. */
    public fun setLiveCommitData(data: Iterable<Map.Entry<String, String>>) {
        commitUserData = data.associate { it.key to it.value }
        uncommitted = true
    }

    /** Returns the commit user metadata set on this writer. */
    public fun getLiveCommitData(): Iterable<Map.Entry<String, String>> = commitUserData.entries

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
    /** Overall verification summary matching `CheckIndex.Status`. */
    public class Status {
        /** `true` if no errors were detected across segments. */
        public var clean: Boolean = false

        /** `true` if no `segments_N` commit file exists in the directory. */
        public var missingSegments: Boolean = false

        /** `true` if `segments_N` could not be parsed. */
        public var cantOpenSegments: Boolean = false

        /** Number of segments present in the checked commit. */
        public var numSegments: Int = 0

        /** Total documents that would be lost if broken segments are excised. */
        public var totLoseDocCount: Int = 0

        /** Number of failing segments encountered. */
        public var numBadSegments: Int = 0

        /** Commit generation checked. */
        public var maxSegmentName: String = ""

        /** Segment check results in commit order. */
        public val segmentInfos: MutableList<SegmentInfoStatus> = ArrayList()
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

        /** `true` if opening and reading the segment succeeded cleanly. */
        public var openReaderPassed: Boolean = false

        /** Throwable recorded if verification failed on this segment, or `null`. */
        public var error: Throwable? = null
    }

    private var level: Int = 0
    private var failFast: Boolean = false
    private var threadCount: Int = 1
    private var infoStream: InfoStream = InfoStream.NO_OUTPUT

    /** Sets verification detail level (`0` = basic, higher checks more structures). */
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
        status.numSegments = sis.segments.size
        status.clean = true
        for (sci in sis.segments) {
            if (onlySegments != null && sci.info.name !in onlySegments) continue
            val segStatus = SegmentInfoStatus().apply {
                name = sci.info.name
                maxDoc = sci.info.maxDoc
                compound = sci.info.isCompoundFile
                numFiles = sci.info.files.size
                hasDeletions = sci.delCount > 0
                numDeleted = sci.delCount
            }
            var bytesTotal = 0L
            for (f in sci.info.files) {
                bytesTotal += runCatching { dir.fileLength(f) }.getOrDefault(0L)
            }
            segStatus.sizeMB = bytesTotal.toDouble() / (1024.0 * 1024.0)
            try {
                Lucene10IndexReader.openSegment(dir, sci).use { seg ->
                    for (fi in seg.fieldInfos) {
                        seg.docValues(fi.name)
                    }
                    if (seg.maxDoc > 0) {
                        seg.document(0)
                    }
                    segStatus.openReaderPassed = true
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

    override fun close() {}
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
