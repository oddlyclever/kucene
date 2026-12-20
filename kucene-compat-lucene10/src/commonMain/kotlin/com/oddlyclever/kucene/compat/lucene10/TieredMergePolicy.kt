package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Merges segments of roughly equal size, capped at a maximum merged size, preferring merges that reclaim deletes, as
 * Apache Lucene 10.6's `org.apache.lucene.index.TieredMergePolicy`, which is [Lucene10IndexWriterConfig]'s default
 * merge policy as it is Lucene's. Given the same segments (sizes, documents and deletes) it chooses the same merges,
 * in the same order, as Lucene.
 *
 * Segments below [getFloorSegmentMB] count as that size, so tiny flushed segments merge in batches; merges hold at
 * most [getMaxMergeAtOnce] segments, and an index may keep about [getSegmentsPerTier] segments a size tier before
 * natural merging starts.
 */
public open class TieredMergePolicy : MergePolicy() {
    private var maxMergeAtOnce = 10
    private var maxMergedSegmentBytes = 5L * 1024 * 1024 * 1024
    private var floorSegmentBytes = 16L * 1024 * 1024
    private var segsPerTier = 8.0
    private var forceMergeDeletesPctAllowed = 10.0
    private var deletesPctAllowed = 20.0
    private var targetSearchConcurrency = 1

    init {
        setNoCFSRatio(DEFAULT_NO_CFS_RATIO)
    }

    private enum class MergeType { Natural, ForceMerge, ForceMergeDeletes }

    /** Holds a candidate merge's score (lower is better) and its explanation, as Lucene's `MergeScore`. */
    public abstract class MergeScore protected constructor() {
        /** The score; lower is better. */
        public abstract fun getScore(): Double

        /** A human-readable explanation of the score. */
        public abstract fun getExplanation(): String
    }

    /**
     * Sets the most segments merged at once (`> 1`, default 10).
     *
     * @throws IllegalArgumentException if [v] is below 2.
     */
    public fun setMaxMergeAtOnce(v: Int): TieredMergePolicy = apply {
        require(v >= 2) { "maxMergeAtOnce must be > 1 (got $v)" }
        maxMergeAtOnce = v
    }

    /** The most segments merged at once. */
    public fun getMaxMergeAtOnce(): Int = maxMergeAtOnce

    /**
     * Sets the largest segment natural merges produce, in MiB (default 5 GiB).
     *
     * @throws IllegalArgumentException if [v] is negative.
     */
    public fun setMaxMergedSegmentMB(v: Double): TieredMergePolicy = apply {
        require(v >= 0.0) { "maxMergedSegmentMB must be >=0 (got $v)" }
        val bytes = v * 1024 * 1024
        maxMergedSegmentBytes = if (bytes > Long.MAX_VALUE.toDouble()) Long.MAX_VALUE else bytes.toLong()
    }

    /** The largest segment natural merges produce, in MiB. */
    public fun getMaxMergedSegmentMB(): Double = maxMergedSegmentBytes / 1024.0 / 1024.0

    /**
     * Sets the share of deleted documents the index may hold, in percent (`(0, 50]`, default 20).
     *
     * @throws IllegalArgumentException if [v] is out of range.
     */
    public fun setDeletesPctAllowed(v: Double): TieredMergePolicy = apply {
        require(v > 0 && v <= 50) { "indexPctDeletedTarget must be > 0 and <= 50 (got $v)" }
        deletesPctAllowed = v
    }

    /** The share of deleted documents the index may hold, in percent. */
    public fun getDeletesPctAllowed(): Double = deletesPctAllowed

    /**
     * Sets the size below which segments count as this size, in MiB (`> 0`, default 16).
     *
     * @throws IllegalArgumentException if [v] is not positive.
     */
    public fun setFloorSegmentMB(v: Double): TieredMergePolicy = apply {
        require(v > 0.0) { "floorSegmentMB must be > 0.0 (got $v)" }
        val bytes = v * 1024 * 1024
        floorSegmentBytes = if (bytes > Long.MAX_VALUE.toDouble()) Long.MAX_VALUE else bytes.toLong()
    }

    /** The size below which segments count as this size, in MiB. */
    public fun getFloorSegmentMB(): Double = floorSegmentBytes / (1024 * 1024.0)

    override fun maxFullFlushMergeSize(): Long = floorSegmentBytes

    /**
     * Sets the share of deletes a segment may keep through `forceMergeDeletes`, in percent (`[0, 100]`, default 10).
     *
     * @throws IllegalArgumentException if [v] is out of range.
     */
    public fun setForceMergeDeletesPctAllowed(v: Double): TieredMergePolicy = apply {
        require(v in 0.0..100.0) { "forceMergeDeletesPctAllowed must be between 0.0 and 100.0 inclusive (got $v)" }
        forceMergeDeletesPctAllowed = v
    }

    /** The share of deletes a segment may keep through `forceMergeDeletes`, in percent. */
    public fun getForceMergeDeletesPctAllowed(): Double = forceMergeDeletesPctAllowed

    /**
     * Sets how many segments a size tier may hold (`>= 2`, default 8).
     *
     * @throws IllegalArgumentException if [v] is below 2.
     */
    public fun setSegmentsPerTier(v: Double): TieredMergePolicy = apply {
        require(v >= 2.0) { "segmentsPerTier must be >= 2.0 (got $v)" }
        segsPerTier = v
    }

    /** How many segments a size tier may hold. */
    public fun getSegmentsPerTier(): Double = segsPerTier

    /**
     * Sets the number of segments searches should be able to run over in parallel (`>= 1`, default 1).
     *
     * @throws IllegalArgumentException if [targetSearchConcurrency] is below 1.
     */
    public fun setTargetSearchConcurrency(targetSearchConcurrency: Int): TieredMergePolicy = apply {
        require(targetSearchConcurrency >= 1) { "targetSearchConcurrency must be >= 1 (got $targetSearchConcurrency)" }
        this.targetSearchConcurrency = targetSearchConcurrency
    }

    /** The number of segments searches should be able to run over in parallel. */
    public fun getTargetSearchConcurrency(): Int = targetSearchConcurrency

    private class SegmentSizeAndDocs(val segInfo: SegmentCommitInfo, val sizeInBytes: Long, val delCount: Int) {
        val maxDoc: Int = segInfo.info.maxDoc
        val name: String = segInfo.info.name
    }

    private fun getSortedBySegmentSize(infos: SegmentInfos, mergeContext: MergeContext): MutableList<SegmentSizeAndDocs> {
        val sortedBySize = ArrayList<SegmentSizeAndDocs>()
        for (info in infos.segments) sortedBySize += SegmentSizeAndDocs(info, size(info, mergeContext), mergeContext.numDeletesToMerge(info))
        sortedBySize.sortWith { o1, o2 ->
            val cmp = o2.sizeInBytes.compareTo(o1.sizeInBytes)
            if (cmp != 0) cmp else o1.name.compareTo(o2.name)
        }
        return sortedBySize
    }

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergeSpecification? =
        findMerges(mergeTrigger, segmentInfos, DefaultMergeContext)

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos, mergeContext: MergeContext): MergeSpecification? {
        val merging = mergeContext.getMergingSegments()
        var totIndexBytes = 0L
        var minSegmentBytes = Long.MAX_VALUE
        var totalDelDocs = 0
        var totalMaxDoc = 0
        var mergingBytes = 0L
        val sortedInfos = getSortedBySegmentSize(segmentInfos, mergeContext)
        var iter = sortedInfos.iterator()
        while (iter.hasNext()) {
            val segSizeDocs = iter.next()
            val segBytes = segSizeDocs.sizeInBytes
            if (segSizeDocs.segInfo in merging) {
                mergingBytes += segSizeDocs.sizeInBytes
                iter.remove()
                totalMaxDoc += segSizeDocs.maxDoc - segSizeDocs.delCount
            } else {
                totalDelDocs += segSizeDocs.delCount
                totalMaxDoc += segSizeDocs.maxDoc
            }
            minSegmentBytes = min(segBytes, minSegmentBytes)
            totIndexBytes += segBytes
        }
        val totalDelPct = 100 * totalDelDocs.toDouble() / totalMaxDoc
        var allowedDelCount = (deletesPctAllowed * totalMaxDoc / 100).toInt()
        var tooBigCount = 0
        var concurrencyCount = 0
        iter = sortedInfos.iterator()
        var allowedSegCount = 0.0
        while (iter.hasNext()) {
            val segSizeDocs = iter.next()
            val segDelPct = 100 * segSizeDocs.delCount.toDouble() / segSizeDocs.maxDoc.toDouble()
            if (segSizeDocs.sizeInBytes > maxMergedSegmentBytes / 2 && (totalDelPct <= deletesPctAllowed || segDelPct <= deletesPctAllowed)) {
                iter.remove()
                tooBigCount++
                totIndexBytes -= segSizeDocs.sizeInBytes
                allowedDelCount -= segSizeDocs.delCount
            } else if (concurrencyCount + tooBigCount < targetSearchConcurrency - 1) {
                concurrencyCount++
                allowedSegCount++
                totIndexBytes -= segSizeDocs.sizeInBytes
            }
        }
        allowedDelCount = max(0, allowedDelCount)
        val mergeFactor = min(maxMergeAtOnce.toDouble(), segsPerTier).toInt()
        var levelSize = max(minSegmentBytes, floorSegmentBytes)
        var bytesLeft = totIndexBytes
        while (true) {
            val segCountLevel = bytesLeft / levelSize.toDouble()
            if (segCountLevel < segsPerTier || levelSize == maxMergedSegmentBytes) {
                allowedSegCount += ceil(segCountLevel)
                break
            }
            allowedSegCount += segsPerTier
            bytesLeft = (bytesLeft - segsPerTier * levelSize).toLong()
            levelSize = min(maxMergedSegmentBytes, levelSize * mergeFactor)
        }
        allowedSegCount = max(allowedSegCount, segsPerTier)
        allowedSegCount = max(allowedSegCount, (targetSearchConcurrency - tooBigCount).toDouble())
        val allowedDocCount = getMaxAllowedDocs(totalMaxDoc, totalDelDocs)
        return doFindMerges(
            sortedInfos, maxMergedSegmentBytes, mergeFactor, allowedSegCount.toInt(), allowedDelCount, allowedDocCount,
            MergeType.Natural, mergeContext, mergingBytes >= maxMergedSegmentBytes,
        )
    }

    private fun doFindMerges(
        sortedEligibleInfos: List<SegmentSizeAndDocs>,
        maxMergedSegmentBytes: Long,
        mergeFactor: Int,
        allowedSegCount: Int,
        allowedDelCount: Int,
        allowedDocCount: Int,
        mergeType: MergeType,
        mergeContext: MergeContext,
        maxMergeIsRunning: Boolean,
    ): MergeSpecification? {
        val sortedEligible = ArrayList(sortedEligibleInfos)
        val segInfosSizes = HashMap<SegmentCommitInfo, SegmentSizeAndDocs>()
        for (segSizeDocs in sortedEligible) segInfosSizes[segSizeDocs.segInfo] = segSizeDocs
        if (sortedEligible.isEmpty()) return null
        val toBeMerged = HashSet<SegmentCommitInfo>()
        var spec: MergeSpecification? = null
        var haveOneLargeMerge = false
        while (true) {
            sortedEligible.removeAll { it.segInfo in toBeMerged }
            if (sortedEligible.isEmpty()) return spec
            val remainingDelCount = sortedEligible.sumOf { it.delCount }
            if (mergeType == MergeType.Natural && sortedEligible.size <= allowedSegCount && remainingDelCount <= allowedDelCount) return spec
            var bestScore: MergeScore? = null
            var best: List<SegmentCommitInfo>? = null
            var bestTooLarge = false
            for (startIdx in sortedEligible.indices) {
                val candidate = ArrayList<SegmentCommitInfo>()
                var hitTooLarge = false
                var bytesThisMerge = 0L
                var docCountThisMerge = 0L
                var idx = startIdx
                while (idx < sortedEligible.size &&
                    candidate.size < maxMergeAtOnce &&
                    (candidate.size < mergeFactor || bytesThisMerge < floorSegmentBytes) &&
                    bytesThisMerge < maxMergedSegmentBytes &&
                    (bytesThisMerge < floorSegmentBytes || docCountThisMerge <= allowedDocCount)
                ) {
                    val segSizeDocs = sortedEligible[idx]
                    val segBytes = segSizeDocs.sizeInBytes
                    val segDocCount = segSizeDocs.maxDoc - segSizeDocs.delCount
                    if (bytesThisMerge + segBytes > maxMergedSegmentBytes ||
                        (bytesThisMerge > floorSegmentBytes && docCountThisMerge + segDocCount > allowedDocCount)
                    ) {
                        hitTooLarge = hitTooLarge || bytesThisMerge + segBytes > maxMergedSegmentBytes
                        if (candidate.size > 0) {
                            idx++
                            continue
                        }
                    }
                    candidate += segSizeDocs.segInfo
                    bytesThisMerge += segBytes
                    docCountThisMerge += segDocCount
                    idx++
                }
                val maxCandidateSegmentSize = segInfosSizes.getValue(candidate[0])
                if (!hitTooLarge && mergeType == MergeType.Natural &&
                    bytesThisMerge < maxCandidateSegmentSize.sizeInBytes * 1.5 &&
                    maxCandidateSegmentSize.delCount < maxCandidateSegmentSize.maxDoc * deletesPctAllowed / 100
                ) {
                    continue
                }
                if (candidate.size == 1 && maxCandidateSegmentSize.delCount == 0) continue
                if (bestScore != null && !hitTooLarge && candidate.size < mergeFactor) break
                val score = score(candidate, hitTooLarge, segInfosSizes, mergeContext)
                if ((bestScore == null || score.getScore() < bestScore.getScore()) && (!hitTooLarge || !maxMergeIsRunning)) {
                    best = candidate
                    bestScore = score
                    bestTooLarge = hitTooLarge
                }
            }
            if (best == null) return spec
            if (!haveOneLargeMerge || !bestTooLarge || mergeType == MergeType.ForceMergeDeletes) {
                haveOneLargeMerge = haveOneLargeMerge || bestTooLarge
                (spec ?: MergeSpecification().also { spec = it }).add(OneMerge(best))
            }
            toBeMerged.addAll(best)
        }
    }

    private fun score(
        candidate: List<SegmentCommitInfo>,
        hitTooLarge: Boolean,
        segmentsSizes: Map<SegmentCommitInfo, SegmentSizeAndDocs>,
        mergeContext: MergeContext,
    ): MergeScore {
        var totBeforeMergeBytes = 0L
        var totAfterMergeBytes = 0L
        var totAfterMergeBytesFloored = 0L
        for (info in candidate) {
            val segBytes = segmentsSizes.getValue(info).sizeInBytes
            totAfterMergeBytes += segBytes
            totAfterMergeBytesFloored += floorSize(segBytes)
            totBeforeMergeBytes += mergeContext.sizeInBytes(info)
        }
        val skew = if (hitTooLarge) {
            1.0 / min(maxMergeAtOnce.toDouble(), segsPerTier).toInt()
        } else {
            floorSize(segmentsSizes.getValue(candidate[0]).sizeInBytes).toDouble() / totAfterMergeBytesFloored
        }
        var mergeScore = skew
        mergeScore *= totAfterMergeBytes.toDouble().pow(0.05)
        val nonDelRatio = totAfterMergeBytes.toDouble() / totBeforeMergeBytes
        mergeScore *= nonDelRatio.pow(2)
        val finalMergeScore = mergeScore
        return object : MergeScore() {
            override fun getScore(): Double = finalMergeScore

            override fun getExplanation(): String = "skew=$skew nonDelRatio=$nonDelRatio"
        }
    }

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
    ): MergeSpecification? = findForcedMerges(segmentInfos, maxSegmentCount, segmentsToMerge, DefaultMergeContext)

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
        mergeContext: MergeContext,
    ): MergeSpecification? {
        val sortedSizeAndDocs = getSortedBySegmentSize(segmentInfos, mergeContext)
        var totalMergeBytes = 0L
        val merging = mergeContext.getMergingSegments()
        var iter = sortedSizeAndDocs.iterator()
        var forceMergeRunning = false
        while (iter.hasNext()) {
            val segSizeDocs = iter.next()
            val isOriginal = segmentsToMerge[segSizeDocs.segInfo]
            if (isOriginal == null) {
                iter.remove()
            } else if (segSizeDocs.segInfo in merging) {
                forceMergeRunning = true
                iter.remove()
            } else {
                totalMergeBytes += segSizeDocs.sizeInBytes
            }
        }
        var maxMergeBytes = maxMergedSegmentBytes
        if (maxSegmentCount == 1) {
            maxMergeBytes = Long.MAX_VALUE
        } else if (maxSegmentCount != Int.MAX_VALUE) {
            maxMergeBytes = max((totalMergeBytes.toDouble() / maxSegmentCount.toDouble()).toLong(), maxMergedSegmentBytes)
            maxMergeBytes = (maxMergeBytes.toDouble() * 1.25).toLong()
        }
        iter = sortedSizeAndDocs.iterator()
        var foundDeletes = false
        while (iter.hasNext()) {
            val segSizeDocs = iter.next()
            val isOriginal = segmentsToMerge[segSizeDocs.segInfo]
            if (segSizeDocs.delCount != 0) {
                if (isOriginal == true) foundDeletes = true
                continue
            }
            var removed = false
            if (maxSegmentCount == Int.MAX_VALUE && isOriginal == false) {
                iter.remove()
                removed = true
            }
            if (!removed && maxSegmentCount != Int.MAX_VALUE && segSizeDocs.sizeInBytes >= maxMergeBytes) iter.remove()
        }
        if (sortedSizeAndDocs.isEmpty()) return null
        if (!foundDeletes) {
            val infoZero = sortedSizeAndDocs[0].segInfo
            if ((maxSegmentCount != Int.MAX_VALUE && maxSegmentCount > 1 && sortedSizeAndDocs.size <= maxSegmentCount) ||
                (maxSegmentCount == 1 && sortedSizeAndDocs.size == 1 && (segmentsToMerge[infoZero] != null || isMerged(segmentInfos, infoZero, mergeContext)))
            ) {
                return null
            }
        }
        val startingSegmentCount = sortedSizeAndDocs.size
        if (forceMergeRunning) return null
        if (maxSegmentCount == 1 && totalMergeBytes < maxMergeBytes) {
            return MergeSpecification().apply { add(OneMerge(sortedSizeAndDocs.map { it.segInfo })) }
        }
        var spec: MergeSpecification? = null
        var index = startingSegmentCount - 1
        var resultingSegments = startingSegmentCount
        while (true) {
            val candidate = ArrayList<SegmentCommitInfo>()
            var currentCandidateBytes = 0L
            while (index >= 0 && resultingSegments > maxSegmentCount) {
                val current = sortedSizeAndDocs[index].segInfo
                val initialCandidateSize = candidate.size
                val currentSegmentSize = mergeContext.sizeInBytes(current)
                if (currentCandidateBytes + currentSegmentSize <= maxMergeBytes || initialCandidateSize < 2) {
                    candidate += current
                    --index
                    currentCandidateBytes += currentSegmentSize
                    if (initialCandidateSize > 0) --resultingSegments
                } else {
                    break
                }
            }
            if (candidate.size > 1 && (!forceMergeRunning || currentCandidateBytes > 0.7 * maxMergeBytes)) {
                (spec ?: MergeSpecification().also { spec = it }).add(OneMerge(candidate))
            } else {
                return spec
            }
        }
    }

    override fun findForcedDeletesMerges(segmentInfos: SegmentInfos): MergeSpecification? =
        findForcedDeletesMerges(segmentInfos, DefaultMergeContext)

    override fun findForcedDeletesMerges(segmentInfos: SegmentInfos, mergeContext: MergeContext): MergeSpecification? {
        val merging = mergeContext.getMergingSegments()
        var haveWork = false
        var totalDelCount = 0
        for (info in segmentInfos.segments) {
            val delCount = mergeContext.numDeletesToMerge(info)
            totalDelCount += delCount
            val pctDeletes = 100.0 * delCount.toDouble() / info.info.maxDoc
            haveWork = haveWork || (pctDeletes > forceMergeDeletesPctAllowed && info !in merging)
        }
        if (!haveWork) return null
        val sortedInfos = getSortedBySegmentSize(segmentInfos, mergeContext)
        sortedInfos.removeAll { seg ->
            val pctDeletes = 100.0 * (seg.delCount.toDouble() / seg.maxDoc.toDouble())
            seg.segInfo in merging || pctDeletes <= forceMergeDeletesPctAllowed
        }
        return doFindMerges(
            sortedInfos, maxMergedSegmentBytes, Int.MAX_VALUE, Int.MAX_VALUE, 0,
            getMaxAllowedDocs(segmentInfos.segments.sumOf { it.info.maxDoc }, totalDelCount),
            MergeType.ForceMergeDeletes, mergeContext, false,
        )
    }

    // Math.ceilDiv(totalMaxDoc - totalDelDocs, targetSearchConcurrency).
    private fun getMaxAllowedDocs(totalMaxDoc: Int, totalDelDocs: Int): Int =
        -(-(totalMaxDoc - totalDelDocs)).floorDiv(targetSearchConcurrency)

    private fun floorSize(bytes: Long): Long = max(floorSegmentBytes, bytes)

    override fun toString(): String =
        "[TieredMergePolicy: maxMergeAtOnce=$maxMergeAtOnce, maxMergedSegmentMB=${maxMergedSegmentBytes / 1024.0 / 1024.0}, " +
            "floorSegmentMB=${floorSegmentBytes / 1024.0 / 1024.0}, forceMergeDeletesPctAllowed=$forceMergeDeletesPctAllowed, " +
            "segmentsPerTier=$segsPerTier, maxCFSSegmentSizeMB=${getMaxCFSSegmentSizeMB()}, noCFSRatio=${getNoCFSRatio()}, " +
            "deletesPctAllowed=$deletesPctAllowed, targetSearchConcurrency=$targetSearchConcurrency"

    public companion object {
        /** Default no-CFS ratio: merged segments use compound files only up to 10% of the index (`0.1`). */
        public const val DEFAULT_NO_CFS_RATIO: Double = 0.1
    }

    /** Context for callers that pass none: no segments merging, deletes from the commit, sizes estimated. */
    private object DefaultMergeContext : MergeContext {
        override fun numDeletedDocs(info: SegmentCommitInfo): Int = info.delCount

        override fun numDeletesToMerge(info: SegmentCommitInfo): Int = info.delCount

        override fun getInfoStream(): com.oddlyclever.kucene.store.InfoStream = com.oddlyclever.kucene.store.InfoStream.NO_OUTPUT

        override fun getMergingSegments(): Set<SegmentCommitInfo> = emptySet()
    }
}
