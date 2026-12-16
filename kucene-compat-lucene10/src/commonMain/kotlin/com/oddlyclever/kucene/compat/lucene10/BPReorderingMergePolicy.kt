package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.MergeInfo
import com.oddlyclever.kucene.store.SetOnce
import com.oddlyclever.kucene.store.index.BitSet
import com.oddlyclever.kucene.store.index.CodecReader
import com.oddlyclever.kucene.store.index.LeafReader

/**
 * Describes why a [MergePolicy] was consulted, matching Apache Lucene's
 * `org.apache.lucene.index.MergeTrigger`.
 */
public enum class MergeTrigger {
    /** Merge requested explicitly by caller or writer maintenance. */
    EXPLICIT,

    /** Triggered because a previous merge finished. */
    MERGE_FINISHED,

    /** Triggered while closing an index writer. */
    CLOSING,

    /** Triggered while committing an index. */
    COMMIT,

    /** Triggered during a full flush (e.g., NRT reader refresh). */
    FULL_FLUSH,

    /** Triggered after ingesting external indexes via `addIndexes`. */
    ADD_INDEXES,

    /** Triggered while opening a near-real-time reader. */
    GET_READER,
}

/**
 * Selects which segments should be merged and optionally customizes document ordering during merge,
 * matching Apache Lucene's `org.apache.lucene.index.MergePolicy`.
 */
public abstract class MergePolicy public constructor() {
    /** Exception thrown if there are problems committing or executing a merge. */
    public class MergeException : RuntimeException {
        /** Creates a [MergeException] with [message]. */
        public constructor(message: String) : super(message)

        /** Creates a [MergeException] wrapping [exc]. */
        public constructor(exc: Throwable) : super(exc)
    }

    /** Lifecycle observer notified when merges complete. */
    public fun interface MergeObserver {
        /** Called when a merge event finishes. */
        public fun onMergeFinished()
    }

    /** Context exposed by [IndexWriter] during merge selection. */
    public interface MergeContext {
        /** Returns total deleted documents in [info]. */
        public fun numDeletedDocs(info: SegmentCommitInfo): Int

        /** Returns deletions reclaimed when merging [info]. */
        public fun numDeletesToMerge(info: SegmentCommitInfo): Int

        /** Returns the diagnostic [InfoStream]. */
        public fun getInfoStream(): InfoStream

        /** Returns the set of currently merging segments. */
        public fun getMergingSegments(): Set<SegmentCommitInfo>
    }

    /** Tracks pause durations and abort state for an active [OneMerge]. */
    public class OneMergeProgress {
        /** Reasons why a merge paused during execution. */
        public enum class PauseReason { STOPPED, PAUSED, OTHER }

        private var aborted: Boolean = false
        private val pauseTimes: MutableMap<PauseReason, Long> = linkedMapOf(
            PauseReason.STOPPED to 0L,
            PauseReason.PAUSED to 0L,
            PauseReason.OTHER to 0L,
        )

        /** Marks this merge as aborted. */
        public fun abort() {
            aborted = true
        }

        /** Returns `true` if [abort] has been invoked. */
        public fun isAborted(): Boolean = aborted

        /** Records [pauseNanos] spent under [reason] while [condition] is false. */
        public fun pauseNanos(pauseNanos: Long, reason: PauseReason, condition: () -> Boolean = { false }) {
            if (pauseNanos > 0L && !condition()) {
                pauseTimes[reason] = (pauseTimes[reason] ?: 0L) + pauseNanos
            }
        }

        /** Returns accumulated pause nanoseconds per [PauseReason]. */
        public fun getPauseTimes(): Map<PauseReason, Long> = pauseTimes.toMap()
    }

    private var noCFSRatio: Double = DEFAULT_NO_CFS_RATIO
    private var maxCFSSegmentSizeBytes: Long = DEFAULT_MAX_CFS_SEGMENT_SIZE

    /**
     * Single merge operation combining [segments] into a new segment.
     *
     * @property segments Segments selected for this merge.
     * @property isPartitioned Whether this merge writes partitioned outputs whose order must be preserved.
     */
    public open class OneMerge(
        public val segments: List<SegmentCommitInfo>,
        public val isPartitioned: Boolean = false,
    ) {
        private var mergeInfoValue: SegmentCommitInfo? = null
        private val mergeProgress: OneMergeProgress = OneMergeProgress()

        /** Total estimated input bytes across [segments]. */
        public var estimatedMergeBytes: Long = segments.sumOf {
            it.info.diagnostics["sizeInBytes"]?.toLongOrNull() ?: (it.info.maxDoc.toLong() * 512L)
        }

        /** Returns estimated total byte size across [segments]. */
        public open fun totalBytesSize(): Long = estimatedMergeBytes

        /** Returns total document count across [segments]. */
        public open fun totalNumDocs(): Int = segments.sumOf { it.info.maxDoc }

        /** Requests cancellation of this merge. */
        public open fun setAborted() {
            mergeProgress.abort()
        }

        /** Returns `true` if [setAborted] was called. */
        public open fun isAborted(): Boolean = mergeProgress.isAborted()

        /** Throws [MergeRateLimiter.MergeAbortedException] if [isAborted] is `true`. */
        public open fun checkAborted() {
            if (isAborted()) throw MergeRateLimiter.MergeAbortedException("merge is aborted: ${segString()}")
        }

        /** Assigns the target [SegmentCommitInfo] created by this merge. */
        public open fun setMergeInfo(info: SegmentCommitInfo) {
            mergeInfoValue = info
        }

        /** Returns the target [SegmentCommitInfo], or `null` if unassigned. */
        public open fun getMergeInfo(): SegmentCommitInfo? = mergeInfoValue

        /** Returns store-level [MergeInfo] summarizing this merge. */
        public open fun getStoreMergeInfo(): MergeInfo =
            MergeInfo(totalMaxDoc = totalNumDocs(), estimatedMergeBytes = totalBytesSize(), isExternal = false, mergeMaxNumSegments = -1)

        /** Returns the [OneMergeProgress] tracker for this merge. */
        public open fun getMergeProgress(): OneMergeProgress = mergeProgress

        /** Lifecycle callback invoked before executing the merge. */
        public open fun mergeInit() {}

        /** Lifecycle callback invoked after executing the merge ([success], [segmentDropped]). */
        public open fun mergeFinished(success: Boolean, segmentDropped: Boolean) {}

        /** Wraps [reader] before merging (default returns [reader] unchanged). */
        public open fun wrapForMerge(reader: CodecReader): CodecReader = reader

        /** Returns a human-readable summary of [segments]. */
        public open fun segString(): String = buildString {
            for ((i, sci) in segments.withIndex()) {
                if (i > 0) append(' ')
                append(sci.info.name).append('(').append(sci.info.maxDoc)
                if (sci.delCount > 0) append('/').append(sci.delCount)
                append(')')
            }
            if (mergeInfoValue != null) {
                append(" into ").append(mergeInfoValue!!.info.name)
            }
        }

        /**
         * Optional hook computing a [BPIndexReorderer.DocMap] to reorder documents in the merged
         * segment represented by [reader], or `null` to keep natural order.
         */
        public open fun reorder(reader: LeafReader, dir: Directory): BPIndexReorderer.DocMap? = null

        /** Returns extra segment diagnostics entries recorded onto the resulting [SegmentCommitInfo]. */
        public open fun diagnostics(): Map<String, String> = emptyMap()
    }

    /**
     * Delegating wrapper around [inMerge], matching Lucene's `MergePolicy.FilterOneMerge`.
     */
    public open class FilterOneMerge(
        protected val inMerge: OneMerge,
    ) : OneMerge(inMerge.segments, inMerge.isPartitioned) {
        override fun reorder(reader: LeafReader, dir: Directory): BPIndexReorderer.DocMap? =
            inMerge.reorder(reader, dir)

        override fun diagnostics(): Map<String, String> = inMerge.diagnostics()
    }

    /**
     * Collection of [OneMerge] specifications returned by a [MergePolicy].
     */
    public class MergeSpecification {
        /** Ordered list of pending merges. */
        public val merges: MutableList<OneMerge> = mutableListOf()

        /** Appends [merge] to [merges]. */
        public fun add(merge: OneMerge) {
            merges.add(merge)
        }

        /** Returns a diagnostic summary of every merge in [merges]. */
        public fun segString(dir: Directory? = null): String =
            if (merges.isEmpty()) "none" else merges.joinToString(", ") { it.segString() }
    }

    /** Determines natural merges to run given [mergeTrigger] and committed [segmentInfos]. */
    public open fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergeSpecification? = null

    /** Determines merges required to reduce live segments to at most [maxSegmentCount]. */
    public open fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
    ): MergeSpecification? = null

    /** Determines merges required to expunge deleted documents from [segmentInfos]. */
    public open fun findForcedDeletesMerges(segmentInfos: SegmentInfos): MergeSpecification? = null

    /** Determines merges triggered on full flush. */
    public open fun findFullFlushMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergeSpecification? = null

    /** Returns maximum compound-file size ratio relative to total index size (`0.0..1.0`). */
    public open fun getNoCFSRatio(): Double = noCFSRatio

    /** Sets compound-file size ratio threshold (`0.0..1.0`). */
    public open fun setNoCFSRatio(noCFSRatio: Double) {
        require(noCFSRatio in 0.0..1.0) { "noCFSRatio must be 0.0 .. 1.0 inclusive; got $noCFSRatio" }
        this.noCFSRatio = noCFSRatio
    }

    /** Returns maximum merged segment size in MiB eligible for compound file packaging. */
    public open fun getMaxCFSSegmentSizeMB(): Double =
        if (maxCFSSegmentSizeBytes == Long.MAX_VALUE) Double.POSITIVE_INFINITY else maxCFSSegmentSizeBytes / (1024.0 * 1024.0)

    /** Sets maximum merged segment size in MiB eligible for compound file packaging. */
    public open fun setMaxCFSSegmentSizeMB(v: Double) {
        require(v >= 0.0) { "maxCFSSegmentSizeMB must be >= 0 (got $v)" }
        val bytes = v * 1024.0 * 1024.0
        maxCFSSegmentSizeBytes = if (bytes >= Long.MAX_VALUE.toDouble()) Long.MAX_VALUE else bytes.toLong()
    }

    /** Returns `true` if merged segment [mergedInfo] should use a `.cfs`/`.cfe` compound file. */
    public open fun useCompoundFile(
        infos: SegmentInfos,
        mergedInfo: SegmentCommitInfo,
        dir: Directory? = null,
    ): Boolean {
        val ratio = getNoCFSRatio()
        if (ratio == 0.0) return false
        val mergedSize = estimatedCommitBytes(mergedInfo, dir)
        if (mergedSize > maxCFSSegmentSizeBytes) return false
        if (ratio >= 1.0) return true
        var totalSize = 0L
        for (sci in infos.segments) {
            totalSize += estimatedCommitBytes(sci, dir)
        }
        return totalSize <= 0L || mergedSize <= ratio * totalSize
    }

    /** Overload accepting [SegmentInfo] directly. */
    public open fun useCompoundFile(infos: SegmentInfos, mergedInfo: SegmentInfo, dir: Directory? = null): Boolean =
        useCompoundFile(infos, SegmentCommitInfo(mergedInfo), dir)

    /** Returns deleted document count in [info] eligible for reclamation during merge. */
    public open fun numDeletesToMerge(info: SegmentCommitInfo, delCount: Int): Int = delCount

    /** Returns `true` if a fully deleted segment from [readerSupplier] should be kept. */
    public open fun keepFullyDeletedSegment(readerSupplier: () -> CodecReader): Boolean = false

    private fun estimatedCommitBytes(sci: SegmentCommitInfo, dir: Directory?): Long {
        if (dir != null && sci.info.files.isNotEmpty()) {
            return runCatching { sci.sizeInBytes(dir) }.getOrElse {
                sci.info.diagnostics["sizeInBytes"]?.toLongOrNull() ?: (sci.info.maxDoc.toLong() * 512L)
            }
        }
        return sci.info.diagnostics["sizeInBytes"]?.toLongOrNull() ?: (sci.info.maxDoc.toLong() * 512L)
    }

    public companion object {
        /** Default threshold ratio below which merged segments use compound files (`1.0`). */
        public const val DEFAULT_NO_CFS_RATIO: Double = 1.0

        /** Default maximum merged segment size in bytes for compound files (`Long.MAX_VALUE`). */
        public const val DEFAULT_MAX_CFS_SEGMENT_SIZE: Long = Long.MAX_VALUE
    }
}

/**
 * Abstract delegating [MergePolicy], matching Apache Lucene's
 * `org.apache.lucene.index.FilterMergePolicy`.
 */
public open class FilterMergePolicy(
    protected val delegate: MergePolicy,
) : MergePolicy() {
    /** Returns the wrapped [MergePolicy], matching `FilterMergePolicy.unwrap`. */
    public open fun unwrap(): MergePolicy = delegate

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? =
        delegate.findMerges(mergeTrigger, segmentInfos)

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
    ): MergePolicy.MergeSpecification? =
        delegate.findForcedMerges(segmentInfos, maxSegmentCount, segmentsToMerge)

    override fun findForcedDeletesMerges(segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? =
        delegate.findForcedDeletesMerges(segmentInfos)

    override fun findFullFlushMerges(
        mergeTrigger: MergeTrigger,
        segmentInfos: SegmentInfos,
    ): MergePolicy.MergeSpecification? =
        delegate.findFullFlushMerges(mergeTrigger, segmentInfos)

    override fun getNoCFSRatio(): Double = delegate.getNoCFSRatio()

    override fun setNoCFSRatio(noCFSRatio: Double) {
        delegate.setNoCFSRatio(noCFSRatio)
    }

    override fun getMaxCFSSegmentSizeMB(): Double = delegate.getMaxCFSSegmentSizeMB()

    override fun setMaxCFSSegmentSizeMB(v: Double) {
        delegate.setMaxCFSSegmentSizeMB(v)
    }

    override fun useCompoundFile(infos: SegmentInfos, mergedInfo: SegmentCommitInfo, dir: Directory?): Boolean =
        delegate.useCompoundFile(infos, mergedInfo, dir)

    override fun numDeletesToMerge(info: SegmentCommitInfo, delCount: Int): Int =
        delegate.numDeletesToMerge(info, delCount)

    override fun keepFullyDeletedSegment(readerSupplier: () -> CodecReader): Boolean =
        delegate.keepFullyDeletedSegment(readerSupplier)
}

/** Lucene-named typealias for [TieredSegmentMergePolicy]. */
public typealias TieredMergePolicy = TieredSegmentMergePolicy

/**
 * Default logarithmic-by-doc-count tiered [MergePolicy] matching [Lucene10IndexWriter]'s built-in
 * tiering rules and Lucene 10.6 `TieredMergePolicy` configuration knobs, suitable for wrapping with
 * [BPReorderingMergePolicy].
 */
public open class TieredSegmentMergePolicy(
    public var segmentsPerTier: Int = 10,
    public var maxMergeAtOnce: Int = 10,
    public var floorSegmentDocs: Int = 1_000,
) : MergePolicy() {
    /** Holds score and explanation for one candidate merge, matching `TieredMergePolicy.MergeScore`. */
    public abstract class MergeScore protected constructor() {
        /** Returns the candidate score (lower is preferred). */
        public abstract fun getScore(): Double

        /** Returns a human-readable explanation of the score. */
        public abstract fun getExplanation(): String
    }

    private var maxMergedSegmentBytes: Long = 5L * 1024L * 1024L * 1024L
    private var floorSegmentBytes: Long = 16L * 1024L * 1024L
    private var deletesPctAllowed: Double = 20.0
    private var forceMergeDeletesPctAllowed: Double = 10.0
    private var targetSearchConcurrency: Int = 1

    init {
        require(segmentsPerTier >= 2) { "segmentsPerTier must be >= 2 (got $segmentsPerTier)" }
        require(maxMergeAtOnce >= 2) { "maxMergeAtOnce must be >= 2 (got $maxMergeAtOnce)" }
        require(floorSegmentDocs >= 1) { "floorSegmentDocs must be >= 1 (got $floorSegmentDocs)" }
        setNoCFSRatio(DEFAULT_NO_CFS_RATIO)
    }

    /** Sets maximum target merged segment size in MiB (`>= 0`). */
    public fun setMaxMergedSegmentMB(v: Double): TieredSegmentMergePolicy = apply {
        require(v >= 0.0) { "maxMergedSegmentMB must be >= 0 (got $v)" }
        val bytes = v * 1024.0 * 1024.0
        maxMergedSegmentBytes = if (bytes >= Long.MAX_VALUE.toDouble()) Long.MAX_VALUE else bytes.toLong()
    }

    /** Returns maximum target merged segment size in MiB. */
    public fun getMaxMergedSegmentMB(): Double = maxMergedSegmentBytes.toDouble() / (1024.0 * 1024.0)

    /** Sets maximum allowed deleted-doc percentage (`(0, 50]`). */
    public fun setDeletesPctAllowed(v: Double): TieredSegmentMergePolicy = apply {
        require(v > 0.0 && v <= 50.0) { "deletesPctAllowed must be in (0, 50] (got $v)" }
        deletesPctAllowed = v
    }

    /** Returns maximum allowed deleted-doc percentage (`20.0` default). */
    public fun getDeletesPctAllowed(): Double = deletesPctAllowed

    /** Sets floor segment size threshold in MiB (`> 0`). */
    public fun setFloorSegmentMB(v: Double): TieredSegmentMergePolicy = apply {
        require(v > 0.0) { "floorSegmentMB must be > 0 (got $v)" }
        val bytes = v * 1024.0 * 1024.0
        floorSegmentBytes = if (bytes >= Long.MAX_VALUE.toDouble()) Long.MAX_VALUE else bytes.toLong()
    }

    /** Returns floor segment size threshold in MiB. */
    public fun getFloorSegmentMB(): Double = floorSegmentBytes.toDouble() / (1024.0 * 1024.0)

    /** Sets delete percentage threshold for `findForcedDeletesMerges` (`[0, 100]`). */
    public fun setForceMergeDeletesPctAllowed(v: Double): TieredSegmentMergePolicy = apply {
        require(v in 0.0..100.0) { "forceMergeDeletesPctAllowed must be in [0, 100] (got $v)" }
        forceMergeDeletesPctAllowed = v
    }

    /** Returns delete percentage threshold for `findForcedDeletesMerges` (`10.0` default). */
    public fun getForceMergeDeletesPctAllowed(): Double = forceMergeDeletesPctAllowed

    /** Sets target search concurrency segment budget (`>= 1`). */
    public fun setTargetSearchConcurrency(concurrency: Int): TieredSegmentMergePolicy = apply {
        require(concurrency >= 1) { "targetSearchConcurrency must be >= 1 (got $concurrency)" }
        targetSearchConcurrency = concurrency
    }

    /** Returns configured target search concurrency (`1` default). */
    public fun getTargetSearchConcurrency(): Int = targetSearchConcurrency

    private fun liveDocsCount(sci: SegmentCommitInfo): Int = sci.info.maxDoc - sci.delCount

    private fun segmentBytesEstimate(sci: SegmentCommitInfo): Long =
        sci.info.diagnostics["sizeInBytes"]?.toLongOrNull() ?: (sci.info.maxDoc.toLong() * 512L)

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? {
        val segments = segmentInfos.segments
        if (segments.size < 2) return null
        val eligible = segments.filter { segmentBytesEstimate(it) <= maxMergedSegmentBytes / 2 || it.delCount > 0 }
        val pool = if (eligible.size >= 2) eligible else segments
        val byTier = pool.groupBy { sci ->
            var size = maxOf(floorSegmentDocs, liveDocsCount(sci)).toDouble()
            var tier = 0
            while (size >= floorSegmentDocs.toDouble() * segmentsPerTier) {
                size /= segmentsPerTier
                tier++
            }
            tier
        }
        val full = byTier.entries.sortedBy { it.key }.firstOrNull { it.value.size > segmentsPerTier } ?: return null
        val selected = full.value.sortedBy { liveDocsCount(it) }.take(maxMergeAtOnce)
        if (selected.isEmpty()) return null
        return MergePolicy.MergeSpecification().apply { add(MergePolicy.OneMerge(selected)) }
    }

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
    ): MergePolicy.MergeSpecification? {
        require(maxSegmentCount >= 1) { "maxSegmentCount must be >= 1 (got $maxSegmentCount)" }
        val segments = segmentInfos.segments
        val elig = segments.filter { segmentsToMerge[it] == true }
        if (elig.isEmpty()) return null
        if (elig.size <= maxSegmentCount) {
            if (maxSegmentCount == 1 && elig.size == 1 && elig[0].delCount > 0) {
                return MergePolicy.MergeSpecification().apply { add(MergePolicy.OneMerge(listOf(elig[0]))) }
            }
            return null
        }
        val smallest = elig.sortedBy { liveDocsCount(it) }
        val takeCount = minOf(maxMergeAtOnce, elig.size - maxSegmentCount + 1).coerceAtLeast(2)
        val batch = smallest.take(takeCount)
        return MergePolicy.MergeSpecification().apply { add(MergePolicy.OneMerge(batch)) }
    }

    override fun findForcedDeletesMerges(segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? {
        val withDeletes = segmentInfos.segments.filter { sci ->
            sci.info.maxDoc > 0 && (sci.delCount * 100.0 / sci.info.maxDoc) > forceMergeDeletesPctAllowed
        }
        if (withDeletes.isEmpty()) return null
        return MergePolicy.MergeSpecification().apply {
            add(MergePolicy.OneMerge(withDeletes.take(maxMergeAtOnce)))
        }
    }

    public companion object {
        /** Default maximum total index fraction eligible for compound files (`0.1`). */
        public const val DEFAULT_NO_CFS_RATIO: Double = 0.1
    }
}

/**
 * [FilterMergePolicy] that reorders merged segments using a [BPIndexReorderer] when the merged
 * segment satisfies the configured document count thresholds (`minNaturalMergeNumDocs` and
 * `minNaturalMergeRatioFromBiggestSegment`), matching Apache Lucene's
 * `org.apache.lucene.misc.index.BPReorderingMergePolicy`.
 *
 * When reordering lacks RAM ([BPIndexReorderer.NotEnoughRAMException]), reordering is skipped and
 * `"bp.reordered"` is recorded as `"false"` in segment diagnostics instead of failing the merge.
 */
public class BPReorderingMergePolicy(
    delegate: MergePolicy,
    private val reorderer: BPIndexReorderer,
    private val parentField: String? = null,
) : FilterMergePolicy(delegate) {
    private var minNaturalMergeNumDocs: Int = 1
    private var minNaturalMergeRatioFromBiggestSegment: Float = 0f

    /**
     * Sets the minimum number of documents a natural merge must contain for BP reordering to run
     * (default `1`). Forced merges ignore this threshold and always reorder eligible segments.
     */
    public fun setMinNaturalMergeNumDocs(minNaturalMergeNumDocs: Int) {
        require(minNaturalMergeNumDocs >= 1) {
            "minNaturalMergeNumDocs must be at least 1, got $minNaturalMergeNumDocs"
        }
        this.minNaturalMergeNumDocs = minNaturalMergeNumDocs
    }

    /** Returns the minimum document count threshold for natural merges. */
    public fun getMinNaturalMergeNumDocs(): Int = minNaturalMergeNumDocs

    /**
     * Sets the minimum size ratio in `[0, 1)` relative to the biggest segment in the index before
     * BP reordering runs on natural merges (default `0f`).
     */
    public fun setMinNaturalMergeRatioFromBiggestSegment(minNaturalMergeRatioFromBiggestSegment: Float) {
        require(minNaturalMergeRatioFromBiggestSegment >= 0f && minNaturalMergeRatioFromBiggestSegment < 1f) {
            "minNaturalMergeRatioFromBiggestSegment must be in [0, 1), got $minNaturalMergeRatioFromBiggestSegment"
        }
        this.minNaturalMergeRatioFromBiggestSegment = minNaturalMergeRatioFromBiggestSegment
    }

    /** Returns the minimum segment-size ratio threshold for natural merges. */
    public fun getMinNaturalMergeRatioFromBiggestSegment(): Float = minNaturalMergeRatioFromBiggestSegment

    private fun maybeReorder(
        spec: MergePolicy.MergeSpecification?,
        forced: Boolean,
        segmentInfos: SegmentInfos?,
    ): MergePolicy.MergeSpecification? {
        if (spec == null) return null

        val minNumDocs: Int = if (forced) {
            1
        } else {
            var maxMaxDoc = 0
            if (segmentInfos != null) {
                for (sci in segmentInfos.segments) {
                    maxMaxDoc = maxOf(maxMaxDoc, sci.info.maxDoc)
                }
            }
            maxOf(
                minNaturalMergeNumDocs,
                (minNaturalMergeRatioFromBiggestSegment.toDouble() * maxMaxDoc).toInt(),
            )
        }

        val wrapped = MergePolicy.MergeSpecification()
        for (oneMerge in spec.merges) {
            wrapped.add(
                object : MergePolicy.FilterOneMerge(oneMerge) {
                    private val reordered = SetOnce<Boolean>()

                    override fun reorder(reader: LeafReader, dir: Directory): BPIndexReorderer.DocMap? {
                        var docMap: BPIndexReorderer.DocMap? = null
                        if (!isPartitioned && reader.numDocs >= minNumDocs) {
                            val parents = parentField?.let { field ->
                                reader.numericDocValues(field)?.let { ndv -> BitSet.of(ndv, reader.maxDoc) }
                            }
                            try {
                                docMap = reorderer.computeDocMap(reader, parents)
                            } catch (_: BPIndexReorderer.NotEnoughRAMException) {
                                // Skip reordering cleanly when the configured RAM budget is exceeded.
                            }
                        }
                        reordered.set(docMap != null)
                        return docMap
                    }

                    override fun diagnostics(): Map<String, String> =
                        inMerge.diagnostics() + mapOf(REORDERED to (reordered.get() ?: false).toString())
                },
            )
        }
        return wrapped
    }

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? =
        maybeReorder(super.findMerges(mergeTrigger, segmentInfos), forced = false, segmentInfos = segmentInfos)

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
    ): MergePolicy.MergeSpecification? =
        maybeReorder(
            super.findForcedMerges(segmentInfos, maxSegmentCount, segmentsToMerge),
            forced = true,
            segmentInfos = segmentInfos,
        )

    override fun findForcedDeletesMerges(segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? =
        maybeReorder(super.findForcedDeletesMerges(segmentInfos), forced = true, segmentInfos = segmentInfos)

    override fun findFullFlushMerges(
        mergeTrigger: MergeTrigger,
        segmentInfos: SegmentInfos,
    ): MergePolicy.MergeSpecification? =
        maybeReorder(super.findFullFlushMerges(mergeTrigger, segmentInfos), forced = false, segmentInfos = segmentInfos)

    public companion object {
        /** Diagnostic key added to merged segment infos indicating whether BP reordering ran. */
        public const val REORDERED: String = "bp.reordered"
    }
}

/**
 * [FilterMergePolicy] that merges small segments (below [setSmallSegmentThresholdMB]) into a single
 * segment during commit/full-flush, matching Apache Lucene's
 * `org.apache.lucene.sandbox.index.MergeOnFlushMergePolicy`.
 */
public open class MergeOnFlushMergePolicy(
    delegate: MergePolicy,
    private val sizeBytesOf: ((SegmentCommitInfo) -> Long)? = null,
) : FilterMergePolicy(delegate) {
    /** Creates a [MergeOnFlushMergePolicy] reading segment file sizes from [dir]. */
    public constructor(
        delegate: MergePolicy,
        dir: Directory,
    ) : this(delegate, { sci -> segmentDiskBytes(dir, sci) })

    internal var attachedDir: Directory? = null

    private var smallSegmentThresholdBytes: Long = Units.mbToBytes(100.0)

    /** Returns the small-segment merge threshold in MiB (defaults to `100.0`). */
    public fun getSmallSegmentThresholdMB(): Double = Units.bytesToMB(smallSegmentThresholdBytes)

    /**
     * Sets the threshold in MiB below which segments are merged together during [findFullFlushMerges].
     */
    public fun setSmallSegmentThresholdMB(smallSegmentThresholdMB: Double) {
        require(smallSegmentThresholdMB >= 0.0 && smallSegmentThresholdMB.isFinite()) {
            "smallSegmentThresholdMB must be >= 0 and finite, got $smallSegmentThresholdMB"
        }
        smallSegmentThresholdBytes = Units.mbToBytes(smallSegmentThresholdMB)
    }

    override fun findFullFlushMerges(
        mergeTrigger: MergeTrigger,
        segmentInfos: SegmentInfos,
    ): MergePolicy.MergeSpecification? {
        val smallSegments = ArrayList<SegmentCommitInfo>()
        for (sci in segmentInfos.segments) {
            if (computeSizeBytes(sci) < smallSegmentThresholdBytes) {
                smallSegments.add(sci)
            }
        }
        if (smallSegments.size > 1) {
            return MergePolicy.MergeSpecification().apply {
                add(MergePolicy.OneMerge(smallSegments))
            }
        }
        return null
    }

    private fun computeSizeBytes(sci: SegmentCommitInfo): Long {
        if (sizeBytesOf != null) return sizeBytesOf.invoke(sci)
        val dir = attachedDir
        if (dir != null) return segmentDiskBytes(dir, sci)
        return sci.info.maxDoc.toLong() * 512L
    }

    internal object Units {
        fun bytesToMB(bytes: Long): Double = bytes / 1024.0 / 1024.0

        fun mbToBytes(megabytes: Double): Long = (megabytes * 1024.0 * 1024.0).toLong()
    }

    private companion object {
        private fun segmentDiskBytes(dir: Directory, sci: SegmentCommitInfo): Long {
            var total = 0L
            for (file in sci.info.files) {
                total += runCatching { dir.fileLength(file) }.getOrDefault(0L)
            }
            for (file in sci.fieldInfosFiles) {
                total += runCatching { dir.fileLength(file) }.getOrDefault(0L)
            }
            for (files in sci.docValuesUpdatesFiles.values) {
                for (file in files) {
                    total += runCatching { dir.fileLength(file) }.getOrDefault(0L)
                }
            }
            return total
        }
    }
}
