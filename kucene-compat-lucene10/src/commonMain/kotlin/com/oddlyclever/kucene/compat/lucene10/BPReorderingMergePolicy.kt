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
    /** Triggered after a segment is flushed. */
    SEGMENT_FLUSH,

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

        /**
         * The bytes [info]'s files take on disk, like Lucene's `SegmentCommitInfo.sizeInBytes()`. Kucene's segment
         * infos do not carry their directory, so the writer supplies sizes through its context; the default estimates
         * from a `sizeInBytes` diagnostic, or 512 bytes a document.
         */
        public fun sizeInBytes(info: SegmentCommitInfo): Long =
            info.info.diagnostics["sizeInBytes"]?.toLongOrNull() ?: (info.info.maxDoc.toLong() * 512L)

        /**
         * The [Directory] holding segment files for merge policies that read codec metadata directly (such as
         * [TemporalMergePolicy]), or `null` when no directory is available. Kucene's segment infos do not carry
         * their directory, so writers supply it through their context.
         */
        public fun directory(): Directory? = null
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

    /**
     * Natural merges for [segmentInfos], with [mergeContext] supplying deletes and sizes, as Lucene's
     * `findMerges(MergeTrigger, SegmentInfos, MergeContext)`. Defaults to the context-free overload.
     */
    public open fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos, mergeContext: MergeContext): MergeSpecification? =
        findMerges(mergeTrigger, segmentInfos)

    /** Forced merges to at most [maxSegmentCount] segments, as Lucene's context-taking `findForcedMerges`. */
    public open fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
        mergeContext: MergeContext,
    ): MergeSpecification? = findForcedMerges(segmentInfos, maxSegmentCount, segmentsToMerge)

    /** Merges that expunge deletes, as Lucene's context-taking `findForcedDeletesMerges`. */
    public open fun findForcedDeletesMerges(segmentInfos: SegmentInfos, mergeContext: MergeContext): MergeSpecification? =
        findForcedDeletesMerges(segmentInfos)

    /**
     * Merges to run on a full flush (commit or near-real-time reader), as Lucene's context-taking
     * `findFullFlushMerges`: the context-free overload's answer if it gives one, else the natural merges whose every
     * segment is smaller than [maxFullFlushMergeSize].
     */
    public open fun findFullFlushMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos, mergeContext: MergeContext): MergeSpecification? {
        findFullFlushMerges(mergeTrigger, segmentInfos)?.let { return it }
        val mergeSpec = findMerges(mergeTrigger, segmentInfos, mergeContext) ?: return null
        var newMergeSpec: MergeSpecification? = null
        for (oneMerge in mergeSpec.merges) {
            if (oneMerge.segments.all { size(it, mergeContext) < maxFullFlushMergeSize() }) {
                (newMergeSpec ?: MergeSpecification().also { newMergeSpec = it }).add(oneMerge)
            }
        }
        return newMergeSpec
    }

    /** The largest segment full-flush merges include, as Lucene's `maxFullFlushMergeSize` (`0`: none). */
    protected open fun maxFullFlushMergeSize(): Long = 0L

    /**
     * Whether [mergedInfo] should be a compound file, as Lucene's `useCompoundFile(SegmentInfos, SegmentCommitInfo,
     * MergeContext)`: never at a no-CFS ratio of 0, never above the maximum CFS segment size, always at a ratio of 1,
     * and otherwise only when it is at most that ratio of the index's total size.
     */
    public open fun useCompoundFile(infos: SegmentInfos, mergedInfo: SegmentCommitInfo, mergeContext: MergeContext): Boolean {
        if (getNoCFSRatio() == 0.0) return false
        val mergedInfoSize = size(mergedInfo, mergeContext)
        if (mergedInfoSize > maxCFSSegmentSizeBytes) return false
        if (getNoCFSRatio() >= 1.0) return true
        var totalSize = 0L
        for (info in infos.segments) totalSize += size(info, mergeContext)
        return mergedInfoSize <= getNoCFSRatio() * totalSize
    }

    /** [info]'s size in bytes, prorated by its share of live documents, as Lucene's `MergePolicy.size`. */
    protected open fun size(info: SegmentCommitInfo, mergeContext: MergeContext): Long {
        val byteSize = mergeContext.sizeInBytes(info)
        val delCount = mergeContext.numDeletesToMerge(info)
        val maxDoc = info.info.maxDoc
        val delRatio = if (maxDoc <= 0) 0.0 else delCount.toDouble() / maxDoc.toDouble()
        return if (maxDoc <= 0) byteSize else (byteSize * (1.0 - delRatio)).toLong()
    }

    /** Whether [info] needs no forced merge: no deletes and already in the compound format the policy wants. */
    protected fun isMerged(infos: SegmentInfos, info: SegmentCommitInfo, mergeContext: MergeContext): Boolean =
        mergeContext.numDeletesToMerge(info) == 0 && useCompoundFile(infos, info, mergeContext) == info.info.isCompoundFile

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

    /**
     * How many of [info]'s [delCount] deleted documents (hard and soft) a merge would drop, as Lucene's
     * `MergePolicy.numDeletesToMerge(SegmentCommitInfo, int, IOSupplier)`; [readerSupplier] gives the segment as a
     * merge sees it. The writer's [MergeContext.numDeletesToMerge] calls this.
     */
    public open fun numDeletesToMerge(info: SegmentCommitInfo, delCount: Int, readerSupplier: () -> CodecReader): Int =
        numDeletesToMerge(info, delCount)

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

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos, mergeContext: MergeContext): MergePolicy.MergeSpecification? =
        delegate.findMerges(mergeTrigger, segmentInfos, mergeContext)

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
        mergeContext: MergeContext,
    ): MergePolicy.MergeSpecification? = delegate.findForcedMerges(segmentInfos, maxSegmentCount, segmentsToMerge, mergeContext)

    override fun findForcedDeletesMerges(segmentInfos: SegmentInfos, mergeContext: MergeContext): MergePolicy.MergeSpecification? =
        delegate.findForcedDeletesMerges(segmentInfos, mergeContext)

    override fun findFullFlushMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos, mergeContext: MergeContext): MergePolicy.MergeSpecification? =
        delegate.findFullFlushMerges(mergeTrigger, segmentInfos, mergeContext)

    override fun useCompoundFile(infos: SegmentInfos, mergedInfo: SegmentCommitInfo, mergeContext: MergeContext): Boolean =
        delegate.useCompoundFile(infos, mergedInfo, mergeContext)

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

    override fun numDeletesToMerge(info: SegmentCommitInfo, delCount: Int, readerSupplier: () -> CodecReader): Int =
        delegate.numDeletesToMerge(info, delCount, readerSupplier)

    override fun keepFullyDeletedSegment(readerSupplier: () -> CodecReader): Boolean =
        delegate.keepFullyDeletedSegment(readerSupplier)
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

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos, mergeContext: MergeContext): MergePolicy.MergeSpecification? =
        maybeReorder(super.findMerges(mergeTrigger, segmentInfos, mergeContext), forced = false, segmentInfos = segmentInfos)

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
        mergeContext: MergeContext,
    ): MergePolicy.MergeSpecification? =
        maybeReorder(super.findForcedMerges(segmentInfos, maxSegmentCount, segmentsToMerge, mergeContext), forced = true, segmentInfos = segmentInfos)

    override fun findForcedDeletesMerges(segmentInfos: SegmentInfos, mergeContext: MergeContext): MergePolicy.MergeSpecification? =
        maybeReorder(super.findForcedDeletesMerges(segmentInfos, mergeContext), forced = true, segmentInfos = segmentInfos)

    override fun findFullFlushMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos, mergeContext: MergeContext): MergePolicy.MergeSpecification? =
        maybeReorder(super.findFullFlushMerges(mergeTrigger, segmentInfos, mergeContext), forced = false, segmentInfos = segmentInfos)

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

    override fun findFullFlushMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos, mergeContext: MergeContext): MergePolicy.MergeSpecification? =
        findFullFlushMerges(mergeTrigger, segmentInfos)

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

/**
 * The [MergePolicy.MergeContext] a policy's context-free `find*` overloads use: deletes from each segment's own delete
 * count, sizes from [MergePolicy.MergeContext.sizeInBytes]'s estimate, and no segments merging.
 */
internal object DefaultMergeContext : MergePolicy.MergeContext {
    override fun numDeletedDocs(info: SegmentCommitInfo): Int = info.delCount

    override fun numDeletesToMerge(info: SegmentCommitInfo): Int = info.delCount

    override fun getInfoStream(): com.oddlyclever.kucene.store.InfoStream = com.oddlyclever.kucene.store.InfoStream.NO_OUTPUT

    override fun getMergingSegments(): Set<SegmentCommitInfo> = emptySet()
}
