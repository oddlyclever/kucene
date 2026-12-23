package com.oddlyclever.kucene.nativeformat

import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import kotlin.math.ln

/**
 * Describes a single merge operation over an ordered list of committed [segmentNames].
 */
public data class MergeSpec(
    public val segmentNames: List<String>,
)

/**
 * Logarithmic-by-size tiered merge policy modeled on Apache Lucene's `TieredMergePolicy`.
 *
 * Groups segments by live document count into logarithmic tiers, triggers background/commit-time
 * merges when total segment count exceeds the allowed tier budget, and prioritizes merges that
 * reclaim deleted documents while keeping segment sizes balanced.
 */
public class TieredMergePolicy(
    public val maxMergeAtOnce: Int = 10,
    public val segmentsPerTier: Int = 10,
    public val floorSegmentDocs: Int = 200,
    public val maxMergedSegmentDocs: Int = 500_000,
    public val reclaimDeletesWeight: Double = 2.0,
) {
    init {
        require(maxMergeAtOnce >= 2) { "maxMergeAtOnce must be >= 2: $maxMergeAtOnce" }
        require(segmentsPerTier >= 2) { "segmentsPerTier must be >= 2: $segmentsPerTier" }
        require(floorSegmentDocs >= 1) { "floorSegmentDocs must be >= 1: $floorSegmentDocs" }
        require(maxMergedSegmentDocs >= floorSegmentDocs) { "maxMergedSegmentDocs must be >= floorSegmentDocs" }
        require(reclaimDeletesWeight >= 0.0) { "reclaimDeletesWeight must be >= 0: $reclaimDeletesWeight" }
    }

    /**
     * Evaluates [segments] and returns natural [MergeSpec]s needed to stay within the configured
     * tier budget.
     */
    public fun findMerges(segments: List<SegmentCommitInfo>): List<MergeSpec> {
        if (segments.size < 2) return emptyList()

        val sorted = segments.sortedByDescending { liveDocs(it) }
        val totalLive = sorted.sumOf { liveDocs(it).toLong() }
        val minLive = maxOf(floorSegmentDocs, sorted.minOf { liveDocs(it) }.coerceAtLeast(1))

        // Allowed number of segments scales logarithmically by tier base = segmentsPerTier.
        var allowed = 0
        var remaining = totalLive.toDouble()
        var tierMax = minLive.toDouble()
        while (remaining > 0.0) {
            val segsInTier = remaining / tierMax
            if (segsInTier < segmentsPerTier.toDouble()) {
                allowed += kotlin.math.ceil(segsInTier).toInt().coerceAtLeast(1)
                break
            }
            allowed += segmentsPerTier
            remaining -= segmentsPerTier * tierMax
            tierMax = minOf(maxMergedSegmentDocs.toDouble(), tierMax * segmentsPerTier)
        }
        val minBudget = segmentsPerTier.coerceAtMost(maxMergeAtOnce)
        val targetMaxSegments = maxOf(allowed, minBudget)

        val eligible = sorted.filter { liveDocs(it) < maxMergedSegmentDocs / 2 }
        if (sorted.size <= targetMaxSegments || eligible.size < 2) {
            return emptyList()
        }

        // Score sliding windows up to maxMergeAtOnce, picking best balanced size + delete reclamation.
        val desiredMergeSize = maxOf(2, minOf(maxMergeAtOnce, sorted.size - targetMaxSegments + 1))
        var bestScore = Double.POSITIVE_INFINITY
        var bestWindow: List<SegmentCommitInfo>? = null

        val maxEnd = eligible.size
        for (start in 0 until maxEnd) {
            val endLimit = minOf(maxEnd, start + maxMergeAtOnce)
            for (end in (start + 2)..endLimit) {
                val candidate = eligible.subList(start, end)
                val sumLive = candidate.sumOf { liveDocs(it).toLong() }
                if (sumLive > maxMergedSegmentDocs) break
                val score = scoreCandidate(candidate, desiredMergeSize)
                if (score < bestScore) {
                    bestScore = score
                    bestWindow = candidate
                }
            }
        }

        if (bestWindow == null && eligible.size >= 2) {
            bestWindow = eligible.takeLast(minOf(desiredMergeSize, eligible.size))
        }
        return if (bestWindow != null && bestWindow.size >= 2) {
            listOf(MergeSpec(bestWindow.map { it.info.name }))
        } else {
            emptyList()
        }
    }

    /**
     * Computes forced merges to reduce [segments] down to at most [maxSegmentCount] segments
     * (or compacts segments carrying deletions when already at/below [maxSegmentCount]).
     */
    public fun findForcedMerges(segments: List<SegmentCommitInfo>, maxSegmentCount: Int): List<MergeSpec> {
        require(maxSegmentCount >= 1) { "maxSegmentCount must be >= 1: $maxSegmentCount" }
        if (segments.isEmpty()) return emptyList()

        if (segments.size <= maxSegmentCount) {
            val withDeletes = segments.filter { it.delCount > 0 }
            if (withDeletes.isEmpty()) return emptyList()
            // Rewrite segments carrying deletions (or merge everything if maxSegmentCount == 1 and > 1 segment).
            return withDeletes.map { MergeSpec(listOf(it.info.name)) }
        }

        val specs = ArrayList<MergeSpec>()
        val remaining = segments.sortedBy { liveDocs(it) }.toMutableList()
        while (remaining.size > maxSegmentCount) {
            val batchSize = minOf(maxMergeAtOnce, remaining.size - maxSegmentCount + 1).coerceAtLeast(2)
            val batch = remaining.subList(0, batchSize).toList()
            specs += MergeSpec(batch.map { it.info.name })
            val mergedLive = batch.sumOf { liveDocs(it) }
            repeat(batchSize) { remaining.removeAt(0) }
            remaining += SegmentCommitInfo(batch.first().info.copy(maxDoc = mergedLive))
            remaining.sortBy { liveDocs(it) }
        }
        return specs
    }

    private fun scoreCandidate(candidate: List<SegmentCommitInfo>, desiredCount: Int): Double {
        val totalMax = candidate.sumOf { it.info.maxDoc.toDouble() }.coerceAtLeast(1.0)
        val totalLive = candidate.sumOf { liveDocs(it).toDouble() }.coerceAtLeast(1.0)
        val skew = liveDocs(candidate.first()).toDouble() / totalLive
        val sizeRatio = ln(totalLive.coerceAtLeast(1.0)) / ln(candidate.size.toDouble().coerceAtLeast(2.0))
        val nonDelPct = totalLive / totalMax
        val countPenalty = if (candidate.size < desiredCount) 1.25 else 1.0
        var finalScore = skew * sizeRatio * countPenalty
        if (nonDelPct < 1.0) {
            var liveRatio = nonDelPct
            repeat(1) { liveRatio *= liveRatio }
            finalScore *= (1.0 - reclaimDeletesWeight * (1.0 - nonDelPct)).coerceAtLeast(0.05) * nonDelPct.coerceAtLeast(0.05)
        }
        return finalScore
    }

    private fun liveDocs(commit: SegmentCommitInfo): Int =
        (commit.info.maxDoc - commit.delCount - commit.softDelCount).coerceAtLeast(0)
}
