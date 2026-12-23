package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.Lucene50CompoundFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90CompoundFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90PointsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene94FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene.NumericPointUtils
import com.oddlyclever.kucene.compat.lucene.PointsSource
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x.Lucene60FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x.Lucene60PointsFormat
import com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x.Lucene86PointsFormat
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.StoreException
import kotlin.math.ceil
import kotlin.time.Clock

/**
 * A merge policy that groups segments by time windows and merges segments within the same window,
 * matching Apache Lucene 10.6's `org.apache.lucene.index.TemporalMergePolicy`.
 *
 * Designed for time-series data where documents contain a timestamp field indexed as a `LongPoint`
 * (in seconds, milliseconds, or microseconds, auto-detected from value magnitude). Each segment is
 * assigned to a bucket based on its maximum timestamp; recent data goes into smaller windows
 * (`baseTimeSeconds`), while older data grows exponentially (`baseTimeSeconds * minThreshold^k`,
 * capped at `maxWindowSizeSeconds`) unless [disableExponentialBuckets] is called.
 *
 * Segments from different time windows are never merged together, even during forced merges.
 * Segments older than `maxAgeSeconds` are placed in the `-1` sentinel bucket and skipped by
 * [findMerges] and [findForcedMerges] (though not by [findForcedDeletesMerges]).
 */
public open class TemporalMergePolicy public constructor() : MergePolicy() {
    private var temporalField: String = ""
    private var baseTimeSeconds: Long = 3600L
    private var minThreshold: Int = 4
    private var useExponentialBuckets: Boolean = true
    private var maxWindowSizeSeconds: Long = 365L * 86_400L
    private var maxAgeSeconds: Long = Long.MAX_VALUE
    private var maxThreshold: Int = 8
    private var compactionRatio: Double = 1.2
    private var forceMergeDeletesPctAllowed: Double = 10.0
    private var segmentDateRangeOverrides: Map<SegmentCommitInfo, SegmentDateRange>? = null

    /** Wall-clock millisecond source used for bucket assignment; overridable in tests. */
    internal var clockMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() }

    /**
     * Sets the name of the timestamp field used for temporal bucketing. This field must be indexed
     * as a `LongPoint` and contain timestamp values in seconds, milliseconds, or microseconds
     * (auto-detected based on value magnitude).
     *
     * @throws IllegalArgumentException if [temporalField] is blank.
     */
    public fun setTemporalField(temporalField: String): TemporalMergePolicy {
        if (temporalField.isBlank()) {
            throw IllegalArgumentException("temporalField cannot be blank")
        }
        this.temporalField = temporalField
        return this
    }

    /** Returns the current temporal field name. */
    public fun getTemporalField(): String = temporalField

    /**
     * Sets the base time window size in seconds (default `3600`).
     *
     * @throws IllegalArgumentException if [baseTimeInSeconds] is not positive.
     */
    public fun setBaseTimeInSeconds(baseTimeInSeconds: Long): TemporalMergePolicy {
        if (baseTimeInSeconds <= 0L) {
            throw IllegalArgumentException("baseTimeSeconds must be positive")
        }
        this.baseTimeSeconds = baseTimeInSeconds
        return this
    }

    /** Returns the current base time window size in seconds. */
    public fun getBaseTimeInSeconds(): Long = baseTimeSeconds

    /**
     * Sets the minimum number of segments required in a time window to trigger a merge (default `4`).
     * Also serves as the growth factor when exponential bucketing is enabled.
     *
     * @throws IllegalArgumentException if [minThreshold] is less than `2` or exceeds [getMaxThreshold].
     */
    public fun setMinThreshold(minThreshold: Int): TemporalMergePolicy {
        if (minThreshold < 2) {
            throw IllegalArgumentException("minThreshold must be at least 2")
        }
        if (minThreshold > maxThreshold) {
            throw IllegalArgumentException("minThreshold cannot exceed maxThreshold ($maxThreshold)")
        }
        this.minThreshold = minThreshold
        return this
    }

    /** Returns the current minimum threshold for merging. */
    public fun getMinThreshold(): Int = minThreshold

    /**
     * Disables exponentially growing time windows so all windows have fixed size [getBaseTimeInSeconds].
     */
    public fun disableExponentialBuckets(): TemporalMergePolicy {
        this.useExponentialBuckets = false
        return this
    }

    /** Returns whether exponential bucketing is enabled. */
    public fun getUseExponentialBuckets(): Boolean = useExponentialBuckets

    /**
     * Sets the maximum number of segments to merge at once within a time window (default `8`).
     *
     * @throws IllegalArgumentException if [maxThreshold] is less than [getMinThreshold].
     */
    public fun setMaxThreshold(maxThreshold: Int): TemporalMergePolicy {
        if (maxThreshold < minThreshold) {
            throw IllegalArgumentException("maxThreshold must be >= minThreshold ($minThreshold)")
        }
        this.maxThreshold = maxThreshold
        return this
    }

    /** Returns the current maximum threshold for merging. */
    public fun getMaxThreshold(): Int = maxThreshold

    /**
     * Sets the compaction ratio controlling when merges trigger based on segment size distribution
     * (default `1.2`). Setting this to `1.0` enables aggressive merging whenever [getMinThreshold] is met.
     *
     * @throws IllegalArgumentException if [compactionRatio] is less than `1.0`.
     */
    public fun setCompactionRatio(compactionRatio: Double): TemporalMergePolicy {
        if (compactionRatio < 1.0) {
            throw IllegalArgumentException("compactionRatio must be >= 1.0")
        }
        this.compactionRatio = compactionRatio
        return this
    }

    /** Returns the current compaction ratio. */
    public fun getCompactionRatio(): Double = compactionRatio

    /**
     * Sets the maximum size for exponentially growing time windows in seconds (default 365 days).
     *
     * @throws IllegalArgumentException if [maxWindowSizeSeconds] is not positive.
     */
    public fun setMaxWindowSizeSeconds(maxWindowSizeSeconds: Long): TemporalMergePolicy {
        if (maxWindowSizeSeconds <= 0L) {
            throw IllegalArgumentException("maxWindowSizeSeconds must be positive")
        }
        this.maxWindowSizeSeconds = maxWindowSizeSeconds
        return this
    }

    /** Returns the current maximum window size in seconds. */
    public fun getMaxWindowSizeSeconds(): Long = maxWindowSizeSeconds

    /**
     * Sets the maximum age threshold in seconds for merging segments (default `Long.MAX_VALUE`).
     *
     * @throws IllegalArgumentException if [maxAgeSeconds] is not positive.
     */
    public fun setMaxAgeSeconds(maxAgeSeconds: Long): TemporalMergePolicy {
        if (maxAgeSeconds <= 0L) {
            throw IllegalArgumentException("maxAgeSeconds must be positive")
        }
        this.maxAgeSeconds = maxAgeSeconds
        return this
    }

    /** Returns the current maximum age threshold in seconds. */
    public fun getMaxAgeSeconds(): Long = maxAgeSeconds

    /**
     * Sets the delete percentage threshold above which `forceMergeDeletes` merges a segment
     * (default `10.0`).
     *
     * @throws IllegalArgumentException if [pct] is negative.
     */
    public fun setForceMergeDeletesPctAllowed(pct: Double): TemporalMergePolicy {
        if (pct < 0.0) {
            throw IllegalArgumentException("forceMergeDeletesPctAllowed must be >= 0")
        }
        this.forceMergeDeletesPctAllowed = pct
        return this
    }

    /** Returns the current force merge deletes percentage threshold. */
    public fun getForceMergeDeletesPctAllowed(): Double = forceMergeDeletesPctAllowed

    /** Overrides extracted segment date ranges (used by tests without segment files). */
    internal fun setSegmentDateRangeOverrides(overrides: Map<SegmentCommitInfo, SegmentDateRange>?) {
        this.segmentDateRangeOverrides = overrides
    }

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergeSpecification? =
        findMergesImpl(segmentInfos, null)

    override fun findMerges(
        mergeTrigger: MergeTrigger,
        segmentInfos: SegmentInfos,
        mergeContext: MergeContext,
    ): MergeSpecification? = findMergesImpl(segmentInfos, mergeContext)

    private fun findMergesImpl(segments: SegmentInfos, context: MergeContext?): MergeSpecification? {
        if (temporalField.isBlank() || segments.segments.isEmpty()) {
            return null
        }

        val alreadyMerging = context?.getMergingSegments() ?: emptySet()
        val allRanges = resolveSegmentDateRanges(segments, context?.directory())
        if (allRanges.isEmpty()) {
            return null
        }

        val windowBuckets = HashMap<Long, MutableList<SegmentCommitInfo>>()
        val now = clockMillis()

        for (info in segments.segments) {
            if (info in alreadyMerging) {
                continue
            }
            val range = allRanges[info]
            if (range != null) {
                assignToBucket(windowBuckets, now, info, range)
            }
        }

        if (windowBuckets.isEmpty()) {
            return null
        }

        return findMergeCandidates(windowBuckets, allRanges)
    }

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
    ): MergeSpecification? = findForcedMergesImpl(segmentInfos, maxSegmentCount, segmentsToMerge, null)

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
        mergeContext: MergeContext,
    ): MergeSpecification? = findForcedMergesImpl(segmentInfos, maxSegmentCount, segmentsToMerge, mergeContext)

    private fun findForcedMergesImpl(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
        mergeContext: MergeContext?,
    ): MergeSpecification? {
        if (maxSegmentCount < 1) {
            throw IllegalArgumentException("maxSegmentCount must be >= 1")
        }

        val segmentDateRanges = resolveSegmentDateRanges(segmentInfos, mergeContext?.directory())
        if (segmentDateRanges.isEmpty()) {
            return null
        }

        val mergeAll = segmentsToMerge.isEmpty()
        val merging = mergeContext?.getMergingSegments() ?: emptySet()

        val eligibleRanges = HashMap<SegmentCommitInfo, SegmentDateRange>()
        var forceMergeRunning = false
        for (info in segmentInfos.segments) {
            val include = mergeAll || segmentsToMerge.containsKey(info)
            if (include) {
                if (info in merging) {
                    forceMergeRunning = true
                    break
                }
                val range = segmentDateRanges[info]
                if (range != null) {
                    eligibleRanges[info] = range
                }
            }
        }

        if (forceMergeRunning || eligibleRanges.isEmpty()) {
            return null
        }

        val windowBuckets = groupSegmentsByTimeWindow(eligibleRanges)
        val windowCount = windowBuckets.size
        if (windowCount == 0) {
            return null
        }

        // Never merge across time buckets, even in forceMerge.
        // Count all windows (including -1 sentinel) matching Lucene 10.6.
        var segmentsPerWindow = maxOf(1, maxSegmentCount / windowCount)
        segmentsPerWindow = minOf(segmentsPerWindow, maxThreshold)

        var spec: MergeSpecification? = null
        for ((windowStart, bucketSegments) in windowBuckets.entries.sortedBy { it.key }) {
            if (windowStart == -1L || bucketSegments.size < 2) {
                continue
            }
            val bucketSpec = buildForcedMerges(bucketSegments, segmentsPerWindow) ?: continue
            val target = spec ?: MergeSpecification().also { spec = it }
            for (merge in bucketSpec.merges) {
                target.add(merge)
            }
        }

        return spec
    }

    override fun findForcedDeletesMerges(segmentInfos: SegmentInfos): MergeSpecification? = null

    override fun findForcedDeletesMerges(
        segmentInfos: SegmentInfos,
        mergeContext: MergeContext,
    ): MergeSpecification? {
        val segmentDateRanges = resolveSegmentDateRanges(segmentInfos, mergeContext.directory())
        if (segmentDateRanges.isEmpty()) {
            return null
        }

        val merging = mergeContext.getMergingSegments()
        val candidateRanges = HashMap<SegmentCommitInfo, SegmentDateRange>()
        val deleteRatios = HashMap<SegmentCommitInfo, Double>()

        for (info in segmentInfos.segments) {
            if (info in merging) {
                continue
            }
            val delCount = mergeContext.numDeletesToMerge(info)
            if (delCount <= 0) {
                continue
            }
            val maxDoc = maxOf(1, info.info.maxDoc)
            val pctDeletes = (100.0 * delCount) / maxDoc
            if (pctDeletes > forceMergeDeletesPctAllowed) {
                val range = segmentDateRanges[info]
                if (range != null) {
                    candidateRanges[info] = range
                    deleteRatios[info] = pctDeletes
                }
            }
        }

        if (candidateRanges.isEmpty()) {
            return null
        }

        val windowBuckets = groupSegmentsByTimeWindow(candidateRanges)
        var spec: MergeSpecification? = null

        for ((_, bucketSegments) in windowBuckets.entries.sortedBy { it.key }) {
            if (bucketSegments.size < 2) {
                continue
            }
            val ordered = bucketSegments.sortedByDescending { deleteRatios[it] ?: 0.0 }
            val bucketSpec = buildSequentialMerges(ordered) ?: continue
            val target = spec ?: MergeSpecification().also { spec = it }
            for (merge in bucketSpec.merges) {
                target.add(merge)
            }
        }

        return spec
    }

    override fun toString(): String {
        val name = this::class.simpleName ?: "TemporalMergePolicy"
        return "[$name: " +
            "temporalField=$temporalField, " +
            "baseTimeSeconds=$baseTimeSeconds, " +
            "minThreshold=$minThreshold, " +
            "maxThreshold=$maxThreshold, " +
            "useExponentialBuckets=$useExponentialBuckets, " +
            "maxWindowSizeSeconds=$maxWindowSizeSeconds, " +
            "maxAgeSeconds=$maxAgeSeconds, " +
            "compactionRatio=$compactionRatio, " +
            "forceMergeDeletesPctAllowed=$forceMergeDeletesPctAllowed]"
    }

    private fun resolveSegmentDateRanges(
        segments: SegmentInfos,
        dir: Directory?,
    ): Map<SegmentCommitInfo, SegmentDateRange> {
        segmentDateRangeOverrides?.let { return it }
        if (dir == null) return emptyMap()
        return extractSegmentDateRanges(dir, segments)
    }

    private fun extractSegmentDateRanges(
        dir: Directory,
        segments: SegmentInfos,
    ): Map<SegmentCommitInfo, SegmentDateRange> {
        val ranges = HashMap<SegmentCommitInfo, SegmentDateRange>()
        if (segments.segments.isEmpty()) {
            return ranges
        }
        for (segmentInfo in segments.segments) {
            try {
                val range = extractDateRangeFromSegment(dir, segmentInfo)
                if (range != null) {
                    ranges[segmentInfo] = range
                }
            } catch (_: StoreException) {
                // Skip unreadable segments, matching Lucene's warning-and-skip on IOException.
            }
        }
        return ranges
    }

    private fun extractDateRangeFromSegment(
        dir: Directory,
        segmentInfo: SegmentCommitInfo,
    ): SegmentDateRange? {
        val si = segmentInfo.info
        val isLucene8 = si.codecName in Lucene104Codec.LUCENE8_READABLE
        var compoundDir: Directory? = null
        try {
            val readerDir = if (si.isCompoundFile) {
                val opened = if (isLucene8) {
                    Lucene50CompoundFormat.open(dir, si)
                } else {
                    Lucene90CompoundFormat.open(dir, si)
                }
                compoundDir = opened
                opened
            } else {
                dir
            }

            val fieldInfos = readFieldInfos(dir, readerDir, segmentInfo, si, isLucene8)
            val fieldInfo = fieldInfos[temporalField] ?: return null
            if (fieldInfo.pointDimensionCount == 0) {
                return null
            }

            val pointsReader = openPointsReader(readerDir, si, fieldInfos, isLucene8)
            pointsReader.use { reader ->
                val pointValues = reader.getValues(temporalField) ?: return null
                val minPackedValue = pointValues.minPackedValue
                val maxPackedValue = pointValues.maxPackedValue
                if (minPackedValue.size < Long.SIZE_BYTES || maxPackedValue.size < Long.SIZE_BYTES) {
                    return null
                }

                val minDate = NumericPointUtils.sortableBytesToLong(minPackedValue, 0)
                val maxDate = NumericPointUtils.sortableBytesToLong(maxPackedValue, 0)
                val divisor = getTemporalFieldDivisor(maxDate)
                val minDateMillis: Long
                val maxDateMillis: Long
                if (divisor < 0L) {
                    val multiplier = -divisor
                    minDateMillis = minDate * multiplier
                    maxDateMillis = maxDate * multiplier
                } else {
                    minDateMillis = minDate / divisor
                    maxDateMillis = maxDate / divisor
                }
                return SegmentDateRange(minDateMillis, maxDateMillis)
            }
        } finally {
            compoundDir?.close()
        }
    }

    private fun readFieldInfos(
        dir: Directory,
        readerDir: Directory,
        sci: SegmentCommitInfo,
        si: SegmentInfo,
        isLucene8: Boolean,
    ): FieldInfos {
        if (isLucene8) {
            return if (sci.fieldInfosGen != -1L) {
                Lucene60FieldInfosFormat.read(dir, si, sci.fieldInfosGen.toString(36))
            } else {
                Lucene60FieldInfosFormat.read(readerDir, si)
            }
        }
        val lucene90FieldInfos = si.codecName == "Lucene90" || si.codecName == "Lucene91" || si.codecName == "Lucene92"
        return if (sci.fieldInfosGen != -1L) {
            val gen = sci.fieldInfosGen.toString(36)
            if (lucene90FieldInfos) {
                com.oddlyclever.kucene.compat.lucene9.Lucene90FieldInfosFormat.read(dir, si, gen)
            } else {
                Lucene94FieldInfosFormat.read(dir, si, gen)
            }
        } else {
            if (lucene90FieldInfos) {
                com.oddlyclever.kucene.compat.lucene9.Lucene90FieldInfosFormat.read(readerDir, si)
            } else {
                Lucene94FieldInfosFormat.read(readerDir, si)
            }
        }
    }

    private fun openPointsReader(
        readerDir: Directory,
        si: SegmentInfo,
        fieldInfos: FieldInfos,
        isLucene8: Boolean,
    ): PointsSource = if (isLucene8) {
        if (si.codecName == "Lucene80" || si.codecName == "Lucene84") {
            Lucene60PointsFormat.open(readerDir, si, fieldInfos)
        } else {
            Lucene86PointsFormat.open(readerDir, si, fieldInfos)
        }
    } else {
        Lucene90PointsFormat.open(readerDir, si, fieldInfos)
    }

    private fun getTemporalFieldDivisor(maxValue: Long): Long = when {
        maxValue > 100_000_000_000_000L -> 1_000L // microseconds -> milliseconds
        maxValue > 100_000_000_000L -> 1L // milliseconds
        else -> -1_000L // seconds -> milliseconds (negative signals multiplier)
    }

    private fun groupSegmentsByTimeWindow(
        segmentDateRanges: Map<SegmentCommitInfo, SegmentDateRange>,
    ): Map<Long, MutableList<SegmentCommitInfo>> {
        val buckets = HashMap<Long, MutableList<SegmentCommitInfo>>()
        val now = clockMillis()
        for ((segment, dateRange) in segmentDateRanges) {
            assignToBucket(buckets, now, segment, dateRange)
        }
        return buckets
    }

    private fun assignToBucket(
        buckets: MutableMap<Long, MutableList<SegmentCommitInfo>>,
        now: Long,
        segment: SegmentCommitInfo,
        dateRange: SegmentDateRange,
    ) {
        val maxDateSeconds = dateRange.maxDate / 1000L
        val bucket = getBucketForTimestamp(maxDateSeconds, now / 1000L)
        buckets.getOrPut(bucket) { mutableListOf() }.add(segment)
    }

    private fun getBucketForTimestamp(timestampSeconds: Long, nowSeconds: Long): Long {
        var ageSeconds = nowSeconds - timestampSeconds
        if (ageSeconds < 0L) {
            ageSeconds = 0L
        }
        if (ageSeconds > maxAgeSeconds) {
            return -1L
        }
        if (!useExponentialBuckets) {
            return (timestampSeconds / baseTimeSeconds) * baseTimeSeconds
        }

        var bucketSizeSeconds = baseTimeSeconds
        while (ageSeconds >= bucketSizeSeconds * minThreshold && bucketSizeSeconds < maxWindowSizeSeconds) {
            bucketSizeSeconds *= minThreshold
        }
        if (bucketSizeSeconds > maxWindowSizeSeconds) {
            bucketSizeSeconds = maxWindowSizeSeconds
        }
        return (timestampSeconds / bucketSizeSeconds) * bucketSizeSeconds
    }

    internal fun findMergeCandidates(
        buckets: Map<Long, List<SegmentCommitInfo>>,
        segmentDateRanges: Map<SegmentCommitInfo, SegmentDateRange>,
    ): MergeSpecification? {
        var spec: MergeSpecification? = null
        for ((windowStart, segmentsInWindow) in buckets.entries.sortedBy { it.key }) {
            if (windowStart == -1L || segmentsInWindow.size < minThreshold) {
                continue
            }
            val mergesForWindow = planWindowMerges(segmentsInWindow, segmentDateRanges)
            if (mergesForWindow.isEmpty()) {
                continue
            }
            val target = spec ?: MergeSpecification().also { spec = it }
            for (mergeSegments in mergesForWindow) {
                target.add(OneMerge(mergeSegments))
            }
        }
        return spec
    }

    private fun planWindowMerges(
        segmentsInWindow: List<SegmentCommitInfo>,
        segmentDateRanges: Map<SegmentCommitInfo, SegmentDateRange>,
    ): List<List<SegmentCommitInfo>> {
        val ordered = segmentsInWindow.sortedByDescending { segmentDateRanges.getValue(it).maxDate }
        val planned = mutableListOf<List<SegmentCommitInfo>>()
        var cursor = 0

        while (ordered.size - cursor >= minThreshold) {
            var totalDocs = 0L
            var largestDocs = 0L
            var end = cursor
            var emittedMerge = false

            while (end < ordered.size && end - cursor < maxThreshold) {
                val candidate = ordered[end]
                val docCount = candidate.info.maxDoc.toLong()
                totalDocs += docCount
                largestDocs = maxOf(largestDocs, docCount)
                end++

                val candidateSize = end - cursor
                if (candidateSize < minThreshold) {
                    continue
                }

                val reachedMax = candidateSize == maxThreshold
                val exhaustedSegments = end == ordered.size

                if (compactionRatio <= 1.0) {
                    if (reachedMax || exhaustedSegments) {
                        planned.add(ordered.subList(cursor, end).toList())
                        cursor = end
                        emittedMerge = true
                        break
                    }
                } else {
                    val ratioSatisfied = totalDocs >= ceil(largestDocs * compactionRatio)
                    if (ratioSatisfied || reachedMax) {
                        planned.add(ordered.subList(cursor, end).toList())
                        cursor = end
                        emittedMerge = true
                        break
                    }
                }
            }

            if (!emittedMerge) {
                break
            }
        }

        return planned
    }

    private fun buildForcedMerges(
        candidates: List<SegmentCommitInfo>,
        maxSegmentCount: Int,
    ): MergeSpecification? {
        if (candidates.size < 2) {
            return null
        }

        var spec: MergeSpecification? = null
        var remaining = candidates.size
        var offset = 0

        while (remaining > maxSegmentCount && (candidates.size - offset) >= 2) {
            val neededReduction = remaining - maxSegmentCount
            var mergeInputs = minOf(maxThreshold, maxOf(2, neededReduction + 1))
            mergeInputs = minOf(mergeInputs, candidates.size - offset)

            val batch = candidates.subList(offset, offset + mergeInputs).toList()
            val target = spec ?: MergeSpecification().also { spec = it }
            target.add(OneMerge(batch))
            offset += mergeInputs
            remaining -= (mergeInputs - 1)
        }

        return spec
    }

    private fun buildSequentialMerges(candidates: List<SegmentCommitInfo>): MergeSpecification? {
        if (candidates.size < 2) {
            return null
        }

        var spec: MergeSpecification? = null
        val batch = ArrayList<SegmentCommitInfo>(maxThreshold)

        for (info in candidates) {
            batch.add(info)
            if (batch.size == maxThreshold) {
                val target = spec ?: MergeSpecification().also { spec = it }
                target.add(OneMerge(batch.toList()))
                batch.clear()
            }
        }

        if (batch.size > 1) {
            val target = spec ?: MergeSpecification().also { spec = it }
            target.add(OneMerge(batch.toList()))
        }

        return spec
    }

    /** Minimum and maximum timestamps (in milliseconds) observed in a segment. */
    internal data class SegmentDateRange(val minDate: Long, val maxDate: Long)
}
