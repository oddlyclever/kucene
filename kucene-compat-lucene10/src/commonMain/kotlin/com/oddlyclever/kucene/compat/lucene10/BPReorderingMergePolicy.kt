package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.SetOnce
import com.oddlyclever.kucene.store.index.BitSet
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
public interface MergePolicy {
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
    }

    /** Determines natural merges to run given [mergeTrigger] and committed [segmentInfos]. */
    public fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergeSpecification? = null

    /** Determines merges required to reduce live segments to at most [maxSegmentCount]. */
    public fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
    ): MergeSpecification? = null

    /** Determines merges required to expunge deleted documents from [segmentInfos]. */
    public fun findForcedDeletesMerges(segmentInfos: SegmentInfos): MergeSpecification? = null

    /** Determines merges triggered on full flush. */
    public fun findFullFlushMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergeSpecification? = null
}

/**
 * Abstract delegating [MergePolicy], matching Apache Lucene's
 * `org.apache.lucene.index.FilterMergePolicy`.
 */
public open class FilterMergePolicy(
    protected val delegate: MergePolicy,
) : MergePolicy {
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
}

/**
 * Default logarithmic-by-doc-count tiered [MergePolicy] matching [Lucene10IndexWriter]'s built-in
 * tiering rules, suitable for wrapping with [BPReorderingMergePolicy].
 */
public open class TieredSegmentMergePolicy(
    public val segmentsPerTier: Int = 10,
    public val maxMergeAtOnce: Int = 10,
    public val floorSegmentDocs: Int = 1_000,
) : MergePolicy {
    init {
        require(segmentsPerTier >= 2) { "segmentsPerTier must be >= 2 (got $segmentsPerTier)" }
        require(maxMergeAtOnce >= 2) { "maxMergeAtOnce must be >= 2 (got $maxMergeAtOnce)" }
        require(floorSegmentDocs >= 1) { "floorSegmentDocs must be >= 1 (got $floorSegmentDocs)" }
    }

    private fun liveDocsCount(sci: SegmentCommitInfo): Int = sci.info.maxDoc - sci.delCount

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? {
        val segments = segmentInfos.segments
        if (segments.size < 2) return null
        val byTier = segments.groupBy { sci ->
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
        val withDeletes = segmentInfos.segments.filter { it.delCount > 0 }
        if (withDeletes.isEmpty()) return null
        return MergePolicy.MergeSpecification().apply {
            add(MergePolicy.OneMerge(withDeletes.take(maxMergeAtOnce)))
        }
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
