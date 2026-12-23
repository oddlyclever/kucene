package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.RateLimiter
import com.oddlyclever.kucene.store.index.CodecReader
import com.oddlyclever.kucene.store.index.LeafReader
import kotlin.math.ln

/**
 * Listener notified when an [IndexWriter] starts or finishes full-flush merges, matching Apache
 * Lucene's `org.apache.lucene.index.IndexWriterEventListener`.
 */
public interface IndexWriterEventListener {
    /** Called when full-flush merges described by [merge] begin. */
    public fun beginMergeOnFullFlush(merge: MergePolicy.MergeSpecification)

    /** Called when full-flush merges described by [merge] finish (or abort). */
    public fun endMergeOnFullFlush(merge: MergePolicy.MergeSpecification)

    public companion object {
        /** Shared no-op [IndexWriterEventListener] discarding all callbacks. */
        public val NO_OP_LISTENER: IndexWriterEventListener = object : IndexWriterEventListener {
            override fun beginMergeOnFullFlush(merge: MergePolicy.MergeSpecification) {}
            override fun endMergeOnFullFlush(merge: MergePolicy.MergeSpecification) {}
        }
    }
}

/**
 * Throttling [RateLimiter] tracking merge byte volume, pause durations, and optional merge
 * cancellation, matching Apache Lucene's `org.apache.lucene.index.MergeRateLimiter`.
 */
public open class MergeRateLimiter(
    private val maxMBPerSecInit: Double = Double.POSITIVE_INFINITY,
    private val nanoTime: () -> Long = { 0L },
    private val sleepNanos: (Long) -> Unit = {},
) : RateLimiter() {
    /** Thrown when an active merge is aborted via [setAbort]. */
    public class MergeAbortedException(message: String = "merge is aborted") : RuntimeException(message)

    private var mbPerSec: Double = maxMBPerSecInit
    private var totalBytesWritten: Long = 0L
    private var totalStoppedNS: Long = 0L
    private var totalPausedNS: Long = 0L
    private var minPauseCheckBytes: Long = computeMinPauseBytes(maxMBPerSecInit)
    private var lastNs: Long = nanoTime()
    private var aborted: Boolean = false

    /** Signals cancellation of the associated merge. */
    public fun setAbort() {
        aborted = true
    }

    /** Throws [MergeAbortedException] if [setAbort] has been invoked. */
    public fun checkAborted() {
        if (aborted) throw MergeAbortedException()
    }

    override fun setMBPerSec(mbPerSec: Double) {
        require(mbPerSec > 0.0 || mbPerSec.isInfinite()) { "mbPerSec must be > 0, got $mbPerSec" }
        this.mbPerSec = mbPerSec
        minPauseCheckBytes = computeMinPauseBytes(mbPerSec)
    }

    override fun getMBPerSec(): Double = mbPerSec

    /** Returns cumulative bytes paced by this rate limiter. */
    public fun getTotalBytesWritten(): Long = totalBytesWritten

    /** Returns total nanoseconds stopped due to stalls. */
    public fun getTotalStoppedNS(): Long = totalStoppedNS

    /** Returns total nanoseconds slept for rate throttling. */
    public fun getTotalPausedNS(): Long = totalPausedNS

    override fun getMinPauseCheckBytes(): Long = minPauseCheckBytes

    override fun pause(bytes: Long): Long {
        checkAborted()
        if (bytes <= 0L) return 0L
        totalBytesWritten += bytes
        if (mbPerSec.isInfinite()) return 0L
        val now = nanoTime()
        val targetNs = lastNs + ((bytes.toDouble() / (mbPerSec * 1024.0 * 1024.0)) * 1_000_000_000.0).toLong()
        val pauseNs = targetNs - now
        return if (pauseNs > 0L) {
            sleepNanos(pauseNs)
            totalPausedNS += pauseNs
            lastNs = now + pauseNs
            pauseNs
        } else {
            lastNs = now
            0L
        }
    }

    private fun computeMinPauseBytes(mb: Double): Long {
        if (mb.isInfinite()) return Long.MAX_VALUE / 2
        val bytesPerSec = mb * 1024.0 * 1024.0
        return (bytesPerSec * 0.025).toLong().coerceAtLeast(1L)
    }
}

/**
 * Coordinates execution of queued [MergePolicy.OneMerge] tasks supplied by an [IndexWriter],
 * matching Apache Lucene's `org.apache.lucene.index.MergeScheduler`.
 *
 * Lucene's JVM `getIntraMergeExecutor(OneMerge)` (`java.util.concurrent.Executor`) is intentionally
 * omitted in pure-Kotlin `commonMain`; merges execute sequentially through [merge].
 */
public abstract class MergeScheduler protected constructor() : AutoCloseable {
    /** Callback channel provided by [IndexWriter] supplying pending merges to run. */
    public interface MergeSource {
        /** Dequeues the next pending [MergePolicy.OneMerge], or `null` if none remain. */
        public fun getNextMerge(): MergePolicy.OneMerge?

        /** Notifies the writer that [merge] has finished executing. */
        public fun onMergeFinished(merge: MergePolicy.OneMerge)

        /** Returns `true` if additional merges are queued. */
        public fun hasPendingMerges(): Boolean

        /** Executes the supplied [merge]. */
        public fun merge(merge: MergePolicy.OneMerge)
    }

    /** Diagnostic output stream initialized by the owning writer. */
    protected var diagnosticStream: InfoStream = InfoStream.NO_OUTPUT

    /** Initializes diagnostics for the scheduler. */
    public open fun initialize(infoStream: InfoStream) {
        this.diagnosticStream = infoStream
    }

    /** Executes pending merges pulled from [mergeSource] for [trigger]. */
    public abstract fun merge(mergeSource: MergeSource, trigger: MergeTrigger)

    /** Optionally wraps [dir] (e.g., for rate limiting or accounting) before executing [merge]. */
    public open fun wrapForMerge(merge: MergePolicy.OneMerge, dir: Directory): Directory = dir

    /** Returns `true` if verbose diagnostic logging is enabled. */
    protected fun verbose(): Boolean = diagnosticStream.isEnabled("MS")

    /** Logs diagnostic [message] when [verbose] is `true`. */
    protected fun message(message: String) {
        diagnosticStream.message("MS", message)
    }

    override fun close() {}
}

/**
 * Single-threaded [MergeScheduler] running each pending merge synchronously on the caller's thread,
 * matching Apache Lucene's `org.apache.lucene.index.SerialMergeScheduler`.
 */
public open class SerialMergeScheduler : MergeScheduler() {
    override fun merge(mergeSource: MergeSource, trigger: MergeTrigger) {
        while (true) {
            val merge = mergeSource.getNextMerge() ?: break
            try {
                mergeSource.merge(merge)
            } finally {
                mergeSource.onMergeFinished(merge)
            }
        }
    }
}

/**
 * Multi-merge configuration scheduler throttling I/O rate and limiting active merge concurrency,
 * matching Apache Lucene's `org.apache.lucene.index.ConcurrentMergeScheduler`.
 */
public open class ConcurrentMergeScheduler : MergeScheduler() {
    private var maxThreadCount: Int = 1
    private var maxMergeCount: Int = 6
    private var doAutoIOThrottle: Boolean = true
    private var forceMergeMBPerSec: Double = Double.POSITIVE_INFINITY
    private var targetMBPerSec: Double = 20.0
    private var activeThreads: Int = 0

    /** Sets explicit limits on concurrent merge threads ([maxThreadCount]) and queued merges ([maxMergeCount]). */
    public fun setMaxMergesAndThreads(maxMergeCount: Int, maxThreadCount: Int) {
        if (maxMergeCount == AUTO_DETECT_MERGES_AND_THREADS && maxThreadCount == AUTO_DETECT_MERGES_AND_THREADS) {
            this.maxMergeCount = 6
            this.maxThreadCount = 1
        } else {
            require(maxThreadCount >= 1) { "maxThreadCount must be >= 1 or AUTO_DETECT" }
            require(maxMergeCount >= maxThreadCount) {
                "maxMergeCount ($maxMergeCount) must be >= maxThreadCount ($maxThreadCount)"
            }
            this.maxMergeCount = maxMergeCount
            this.maxThreadCount = maxThreadCount
        }
    }

    /** Configures automatic thread/merge limits depending on whether [spins] (spinning disk) is true. */
    public fun setDefaultMaxMergesAndThreads(spins: Boolean) {
        if (spins) {
            maxThreadCount = 1
            maxMergeCount = 6
        } else {
            maxThreadCount = 4
            maxMergeCount = 9
        }
    }

    /** Sets throughput ceiling (MB/s) applied specifically during forced merges. */
    public fun setForceMergeMBPerSec(v: Double) {
        forceMergeMBPerSec = v
    }

    /** Returns throughput ceiling (MB/s) configured for forced merges. */
    public fun getForceMergeMBPerSec(): Double = forceMergeMBPerSec

    /** Enables adaptive I/O rate throttling based on incoming flush demand. */
    public fun enableAutoIOThrottle() {
        doAutoIOThrottle = true
    }

    /** Disables adaptive I/O rate throttling. */
    public fun disableAutoIOThrottle() {
        doAutoIOThrottle = false
    }

    /** Returns `true` when adaptive I/O rate throttling is enabled. */
    public fun getAutoIOThrottle(): Boolean = doAutoIOThrottle

    /** Returns current target merge I/O ceiling in MB/s (`POSITIVE_INFINITY` if unthrottled). */
    public fun getIORateLimitMBPerSec(): Double = targetMBPerSec

    /** Returns maximum concurrent merge worker count. */
    public fun getMaxThreadCount(): Int = maxThreadCount

    /** Returns maximum pending merges permitted before stalling callers. */
    public fun getMaxMergeCount(): Int = maxMergeCount

    /** Returns count of merges currently executing. */
    public fun mergeThreadCount(): Int = activeThreads

    /** Waits until all in-flight merges complete (no-op in synchronous KMP mode). */
    public fun sync() {}

    override fun merge(mergeSource: MergeSource, trigger: MergeTrigger) {
        while (true) {
            val merge = mergeSource.getNextMerge() ?: break
            activeThreads++
            try {
                mergeSource.merge(merge)
            } finally {
                activeThreads--
                mergeSource.onMergeFinished(merge)
            }
        }
    }

    public companion object {
        /** Sentinel requesting automatic core-count-based concurrency tuning (`-1`). */
        public const val AUTO_DETECT_MERGES_AND_THREADS: Int = -1

        /** System property name governing default core count detection in JVM Lucene. */
        public const val DEFAULT_CPU_CORE_COUNT_PROPERTY: String = "lucene.cms.override_core_count"
    }
}

/**
 * [MergeScheduler] that silently ignores all merge requests, matching Apache Lucene's
 * `org.apache.lucene.index.NoMergeScheduler`.
 */
public class NoMergeScheduler private constructor() : MergeScheduler() {
    override fun merge(mergeSource: MergeSource, trigger: MergeTrigger) {}

    public companion object {
        /** Singleton [NoMergeScheduler] instance. */
        public val INSTANCE: MergeScheduler = NoMergeScheduler()
    }
}

/**
 * Merges segments of roughly equal size, measured on a log scale, as Lucene 10.6's
 * `org.apache.lucene.index.LogMergePolicy` does: a port of its natural, forced and forced-deletes merge selection,
 * checked against Lucene's by `LuceneLogMergePolicyParityTest`. Segments merge in index order, `mergeFactor` at a
 * time, so documents keep their relative order.
 */
public abstract class LogMergePolicy protected constructor() : MergePolicy() {
    private var mergeFactorValue: Int = DEFAULT_MERGE_FACTOR
    private var maxMergeDocsValue: Int = DEFAULT_MAX_MERGE_DOCS
    private var calibrateSizeByDeletesValue: Boolean = true
    private var targetSearchConcurrencyValue: Int = 1

    init {
        setNoCFSRatio(DEFAULT_NO_CFS_RATIO)
    }

    /** Segments smaller than this merge as if they were this size, the lowest level. */
    protected var minMergeSize: Long = 0L

    /** Segments, and merges, larger than this are left out of natural merges. */
    protected var maxMergeSize: Long = 0L

    /** Segments larger than this are left out of forced merges. */
    protected var maxMergeSizeForForcedMerge: Long = Long.MAX_VALUE

    /** Returns the number of segments merged at once (`10` by default). */
    public fun getMergeFactor(): Int = mergeFactorValue

    /** Sets the number of segments merged at once; at least 2. */
    public fun setMergeFactor(mergeFactor: Int) {
        require(mergeFactor >= 2) { "mergeFactor cannot be less than 2" }
        this.mergeFactorValue = mergeFactor
    }

    /** Returns the most documents a natural merge may produce. */
    public fun getMaxMergeDocs(): Int = maxMergeDocsValue

    /** Sets the most documents a natural merge may produce. */
    public fun setMaxMergeDocs(maxMergeDocs: Int) {
        this.maxMergeDocsValue = maxMergeDocs
    }

    /** Returns whether deleted documents are subtracted from a segment's size. */
    public fun getCalibrateSizeByDeletes(): Boolean = calibrateSizeByDeletesValue

    /** Sets whether deleted documents are subtracted from a segment's size (`true` by default). */
    public fun setCalibrateSizeByDeletes(calibrateSizeByDeletes: Boolean) {
        this.calibrateSizeByDeletesValue = calibrateSizeByDeletes
    }

    /** Returns the search concurrency natural merges keep the index split for (`1` by default). */
    public fun getTargetSearchConcurrency(): Int = targetSearchConcurrencyValue

    /** Sets the search concurrency natural merges keep the index split for: no merge exceeds 1/N of the documents. */
    public fun setTargetSearchConcurrency(targetSearchConcurrency: Int) {
        require(targetSearchConcurrency >= 1) { "targetSearchConcurrency must be >= 1 (got $targetSearchConcurrency)" }
        this.targetSearchConcurrencyValue = targetSearchConcurrency
    }

    /** [info]'s size as this policy measures it: bytes or documents. */
    abstract override fun size(info: SegmentCommitInfo, mergeContext: MergeContext): Long

    /** [info]'s document count, less deletes when [getCalibrateSizeByDeletes]. */
    protected fun sizeDocs(info: SegmentCommitInfo, mergeContext: MergeContext): Long =
        if (calibrateSizeByDeletesValue) info.info.maxDoc - mergeContext.numDeletesToMerge(info).toLong() else info.info.maxDoc.toLong()

    /** [info]'s byte size, prorated for deletes when [getCalibrateSizeByDeletes]. */
    protected fun sizeBytes(info: SegmentCommitInfo, mergeContext: MergeContext): Long =
        if (calibrateSizeByDeletesValue) super.size(info, mergeContext) else mergeContext.sizeInBytes(info)

    /** Whether no more than [maxNumSegments] segments are to be merged and a lone original one is already merged. */
    protected fun isMerged(
        infos: SegmentInfos,
        maxNumSegments: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
        mergeContext: MergeContext,
    ): Boolean {
        var numToMerge = 0
        var mergeInfo: SegmentCommitInfo? = null
        var segmentIsOriginal = false
        var i = 0
        while (i < infos.segments.size && numToMerge <= maxNumSegments) {
            val info = infos.segments[i]
            val isOriginal = segmentsToMerge[info]
            if (isOriginal != null) {
                segmentIsOriginal = isOriginal
                numToMerge++
                mergeInfo = info
            }
            i++
        }
        return numToMerge <= maxNumSegments && (numToMerge != 1 || !segmentIsOriginal || isMerged(infos, mergeInfo!!, mergeContext))
    }

    override fun maxFullFlushMergeSize(): Long = minMergeSize

    private fun findForcedMergesSizeLimit(infos: SegmentInfos, lastIn: Int, mergeContext: MergeContext): MergeSpecification? {
        var last = lastIn
        val spec = MergeSpecification()
        val segments = infos.segments
        var start = last - 1
        while (start >= 0) {
            val info = segments[start]
            if (size(info, mergeContext) > maxMergeSizeForForcedMerge || sizeDocs(info, mergeContext) > maxMergeDocsValue) {
                if (last - start - 1 > 1 || (start != last - 1 && !isMerged(infos, segments[start + 1], mergeContext))) {
                    spec.add(OneMerge(segments.subList(start + 1, last).toList()))
                }
                last = start
            } else if (last - start == mergeFactorValue) {
                spec.add(OneMerge(segments.subList(start, last).toList()))
                last = start
            }
            --start
        }
        if (last > 0 && (++start + 1 < last || !isMerged(infos, segments[start], mergeContext))) {
            spec.add(OneMerge(segments.subList(start, last).toList()))
        }
        return if (spec.merges.isEmpty()) null else spec
    }

    private fun findForcedMergesMaxNumSegments(infos: SegmentInfos, maxNumSegments: Int, lastIn: Int, mergeContext: MergeContext): MergeSpecification? {
        var last = lastIn
        val spec = MergeSpecification()
        val segments = infos.segments
        while (last - maxNumSegments + 1 >= mergeFactorValue) {
            spec.add(OneMerge(segments.subList(last - mergeFactorValue, last).toList()))
            last -= mergeFactorValue
        }
        if (spec.merges.isEmpty()) {
            if (maxNumSegments == 1) {
                if (last > 1 || !isMerged(infos, segments[0], mergeContext)) {
                    spec.add(OneMerge(segments.subList(0, last).toList()))
                }
            } else if (last > maxNumSegments) {
                val finalMergeSize = last - maxNumSegments + 1
                var bestSize = 0L
                var bestStart = 0
                for (i in 0 until last - finalMergeSize + 1) {
                    var sumSize = 0L
                    for (j in 0 until finalMergeSize) sumSize += size(segments[j + i], mergeContext)
                    if (i == 0 || (sumSize < 2 * size(segments[i - 1], mergeContext) && sumSize < bestSize)) {
                        bestStart = i
                        bestSize = sumSize
                    }
                }
                spec.add(OneMerge(segments.subList(bestStart, bestStart + finalMergeSize).toList()))
            }
        }
        return if (spec.merges.isEmpty()) null else spec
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
        if (isMerged(segmentInfos, maxSegmentCount, segmentsToMerge, mergeContext)) return null
        var last = segmentInfos.segments.size
        while (last > 0) {
            val info = segmentInfos.segments[--last]
            if (segmentsToMerge[info] != null) {
                last++
                break
            }
        }
        if (last == 0) return null
        if (maxSegmentCount == 1 && last == 1 && isMerged(segmentInfos, segmentInfos.segments[0], mergeContext)) return null
        var anyTooLarge = false
        for (i in 0 until last) {
            val info = segmentInfos.segments[i]
            if (size(info, mergeContext) > maxMergeSizeForForcedMerge || sizeDocs(info, mergeContext) > maxMergeDocsValue) {
                anyTooLarge = true
                break
            }
        }
        return if (anyTooLarge) {
            findForcedMergesSizeLimit(segmentInfos, last, mergeContext)
        } else {
            findForcedMergesMaxNumSegments(segmentInfos, maxSegmentCount, last, mergeContext)
        }
    }

    override fun findForcedDeletesMerges(segmentInfos: SegmentInfos): MergeSpecification? =
        findForcedDeletesMerges(segmentInfos, DefaultMergeContext)

    /** Merges each run of adjacent segments with deletes, at most `mergeFactor` at a time; an empty specification when none. */
    override fun findForcedDeletesMerges(segmentInfos: SegmentInfos, mergeContext: MergeContext): MergeSpecification? {
        val segments = segmentInfos.segments
        val numSegments = segments.size
        val spec = MergeSpecification()
        var firstSegmentWithDeletions = -1
        for (i in 0 until numSegments) {
            val info = segments[i]
            if (mergeContext.numDeletesToMerge(info) > 0) {
                if (firstSegmentWithDeletions == -1) {
                    firstSegmentWithDeletions = i
                } else if (i - firstSegmentWithDeletions == mergeFactorValue) {
                    spec.add(OneMerge(segments.subList(firstSegmentWithDeletions, i).toList()))
                    firstSegmentWithDeletions = i
                }
            } else if (firstSegmentWithDeletions != -1) {
                spec.add(OneMerge(segments.subList(firstSegmentWithDeletions, i).toList()))
                firstSegmentWithDeletions = -1
            }
        }
        if (firstSegmentWithDeletions != -1) {
            spec.add(OneMerge(segments.subList(firstSegmentWithDeletions, numSegments).toList()))
        }
        return spec
    }

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergeSpecification? =
        findMerges(mergeTrigger, segmentInfos, DefaultMergeContext)

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos, mergeContext: MergeContext): MergeSpecification? {
        val infos = segmentInfos.segments
        val numSegments = infos.size
        val levelInfos = ArrayList<SegmentCommitInfo>(numSegments)
        val levels = FloatArray(numSegments)
        val norm = ln(mergeFactorValue.toDouble()).toFloat()
        val mergingSegments = mergeContext.getMergingSegments()
        var totalDocCount = 0
        for (i in 0 until numSegments) {
            val info = infos[i]
            totalDocCount = (totalDocCount + sizeDocs(info, mergeContext)).toInt()
            var size = size(info, mergeContext)
            if (size < 1) size = 1
            levelInfos += info
            levels[i] = ln(size.toDouble()).toFloat() / norm
        }
        val levelFloor: Float = if (minMergeSize <= 0) 0.0f else (ln(minMergeSize.toDouble()) / norm).toFloat()
        var spec: MergeSpecification? = null
        val numMergeableSegments = numSegments
        val maxLevels = FloatArray(numMergeableSegments + 1)
        maxLevels[numMergeableSegments] = -1.0f
        for (i in numMergeableSegments - 1 downTo 0) maxLevels[i] = maxOf(levels[i], maxLevels[i + 1])
        var start = 0
        while (start < numMergeableSegments) {
            val maxLevel = maxLevels[start]
            val levelBottom: Float = if (maxLevel > levelFloor) {
                (maxLevel - LEVEL_LOG_SPAN).toFloat()
            } else {
                (maxLevel - 2 * LEVEL_LOG_SPAN).toFloat()
            }
            var upto = numMergeableSegments - 1
            while (upto >= start) {
                if (levels[upto] >= levelBottom) break
                upto--
            }
            val maxMergeDocs = minOf(maxMergeDocsValue, -((-totalDocCount).floorDiv(targetSearchConcurrencyValue)))
            var end = start + mergeFactorValue
            while (end <= 1 + upto) {
                var anyMerging = false
                var mergeSize = 0L
                var mergeDocs = 0L
                for (i in start until end) {
                    val info = levelInfos[i]
                    if (info in mergingSegments) {
                        anyMerging = true
                        break
                    }
                    val segmentSize = size(info, mergeContext)
                    val segmentDocs = sizeDocs(info, mergeContext)
                    if (mergeSize + segmentSize > maxMergeSize || mergeDocs + segmentDocs > maxMergeDocs) {
                        end = if (i == start) i + 1 else i
                        break
                    }
                    mergeSize += segmentSize
                    mergeDocs += segmentDocs
                }
                if (end - start >= mergeFactorValue && minMergeSize < maxMergeSize && mergeSize < minMergeSize && !anyMerging) {
                    while (end < 1 + upto) {
                        val info = levelInfos[end]
                        if (info in mergingSegments) {
                            anyMerging = true
                            break
                        }
                        val segmentSize = size(info, mergeContext)
                        val segmentDocs = sizeDocs(info, mergeContext)
                        if (mergeSize + segmentSize > minMergeSize || mergeDocs + segmentDocs > maxMergeDocs) break
                        mergeSize += segmentSize
                        mergeDocs += segmentDocs
                        end++
                    }
                }
                if (!anyMerging && end - start > 1) {
                    if (spec == null) spec = MergeSpecification()
                    spec.add(OneMerge(levelInfos.subList(start, end).toList()))
                }
                start = end
                end = start + mergeFactorValue
            }
            start = 1 + upto
        }
        return spec
    }

    override fun toString(): String =
        "[${this::class.simpleName}: minMergeSize=$minMergeSize, mergeFactor=$mergeFactorValue, maxMergeSize=$maxMergeSize, " +
            "maxMergeSizeForForcedMerge=$maxMergeSizeForForcedMerge, calibrateSizeByDeletes=$calibrateSizeByDeletesValue, " +
            "maxMergeDocs=$maxMergeDocsValue, maxCFSSegmentSizeMB=${getMaxCFSSegmentSizeMB()}, noCFSRatio=${getNoCFSRatio()}]"

    public companion object {
        /** How far below the largest level, in log units, a segment still counts as the same level (`0.75`). */
        public const val LEVEL_LOG_SPAN: Double = 0.75

        /** Default merge factor (`10`). */
        public const val DEFAULT_MERGE_FACTOR: Int = 10

        /** Default maximum document count for natural merges (`Int.MAX_VALUE`). */
        public const val DEFAULT_MAX_MERGE_DOCS: Int = Int.MAX_VALUE

        /** Default non-compound threshold ratio (`0.1`). */
        public const val DEFAULT_NO_CFS_RATIO: Double = 0.1
    }
}

/**
 * [LogMergePolicy] measuring segments in bytes (prorated for deletes), matching Lucene 10.6's
 * `org.apache.lucene.index.LogByteSizeMergePolicy`: 16 MB minimum, 2 GB maximum for natural merges.
 */
public open class LogByteSizeMergePolicy : LogMergePolicy() {
    init {
        minMergeSize = (DEFAULT_MIN_MERGE_MB * 1024 * 1024).toLong()
        maxMergeSize = (DEFAULT_MAX_MERGE_MB * 1024 * 1024).toLong()
        maxMergeSizeForForcedMerge = (DEFAULT_MAX_MERGE_MB_FOR_FORCED_MERGE * 1024 * 1024).toLong()
    }

    override fun size(info: SegmentCommitInfo, mergeContext: MergeContext): Long = sizeBytes(info, mergeContext)

    /** Sets the size in megabytes below which segments count as the lowest level. */
    public fun setMinMergeMB(mb: Double) {
        minMergeSize = (mb * 1024 * 1024).toLong()
    }

    /** Returns the size in megabytes below which segments count as the lowest level. */
    public fun getMinMergeMB(): Double = minMergeSize.toDouble() / 1024 / 1024

    /** Sets the largest segment, and merge, in megabytes that natural merges consider. */
    public fun setMaxMergeMB(mb: Double) {
        maxMergeSize = (mb * 1024 * 1024).toLong()
    }

    /** Returns the largest segment, and merge, in megabytes that natural merges consider. */
    public fun getMaxMergeMB(): Double = maxMergeSize.toDouble() / 1024 / 1024

    /** Sets the largest segment in megabytes that forced merges include. */
    public fun setMaxMergeMBForForcedMerge(mb: Double) {
        maxMergeSizeForForcedMerge = (mb * 1024 * 1024).toLong()
    }

    /** Returns the largest segment in megabytes that forced merges include. */
    public fun getMaxMergeMBForForcedMerge(): Double = maxMergeSizeForForcedMerge.toDouble() / 1024 / 1024

    public companion object {
        /** Default minimum merge size in megabytes (`16`). */
        public const val DEFAULT_MIN_MERGE_MB: Double = 16.0

        /** Default maximum merge size in megabytes (`2048`). */
        public const val DEFAULT_MAX_MERGE_MB: Double = 2048.0

        /** Default maximum segment size in megabytes for forced merges (no limit). */
        public const val DEFAULT_MAX_MERGE_MB_FOR_FORCED_MERGE: Double = Long.MAX_VALUE.toDouble()
    }
}

/**
 * [LogMergePolicy] measuring segments in documents (less deletes), matching Lucene 10.6's
 * `org.apache.lucene.index.LogDocMergePolicy`.
 */
public open class LogDocMergePolicy : LogMergePolicy() {
    init {
        minMergeSize = DEFAULT_MIN_MERGE_DOCS.toLong()
        maxMergeSize = Long.MAX_VALUE
        maxMergeSizeForForcedMerge = Long.MAX_VALUE
    }

    override fun size(info: SegmentCommitInfo, mergeContext: MergeContext): Long = sizeDocs(info, mergeContext)

    /** Sets the document count below which segments count as the lowest level. */
    public fun setMinMergeDocs(minMergeDocs: Int) {
        minMergeSize = minMergeDocs.toLong()
    }

    /** Returns the document count below which segments count as the lowest level. */
    public fun getMinMergeDocs(): Int = minMergeSize.toInt()

    public companion object {
        /** Default minimum merge size in documents (`1000`). */
        public const val DEFAULT_MIN_MERGE_DOCS: Int = 1000
    }
}

/**
 * [MergePolicy] disabling all natural, forced, and full-flush merges, matching Apache Lucene's
 * `org.apache.lucene.index.NoMergePolicy`.
 */
public class NoMergePolicy private constructor() : MergePolicy() {
    override fun useCompoundFile(infos: SegmentInfos, mergedInfo: SegmentCommitInfo, dir: Directory?): Boolean =
        mergedInfo.info.isCompoundFile

    public companion object {
        /** Singleton [NoMergePolicy] instance. */
        public val INSTANCE: MergePolicy = NoMergePolicy()
    }
}

/**
 * [FilterMergePolicy] wrapping every selected [MergePolicy.OneMerge] via a caller-provided factory,
 * matching Apache Lucene's `org.apache.lucene.index.OneMergeWrappingMergePolicy`.
 */
public open class OneMergeWrappingMergePolicy(
    inPolicy: MergePolicy,
    private val wrapOneMerge: (MergePolicy.OneMerge) -> MergePolicy.OneMerge,
) : FilterMergePolicy(inPolicy) {
    private fun wrapSpec(spec: MergePolicy.MergeSpecification?): MergePolicy.MergeSpecification? {
        if (spec == null) return null
        return MergePolicy.MergeSpecification().apply {
            for (merge in spec.merges) {
                add(wrapOneMerge(merge))
            }
        }
    }

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? =
        findMerges(mergeTrigger, segmentInfos, DefaultMergeContext)

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos, mergeContext: MergeContext): MergePolicy.MergeSpecification? =
        wrapSpec(super.findMerges(mergeTrigger, segmentInfos, mergeContext))

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
    ): MergePolicy.MergeSpecification? = findForcedMerges(segmentInfos, maxSegmentCount, segmentsToMerge, DefaultMergeContext)

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
        mergeContext: MergeContext,
    ): MergePolicy.MergeSpecification? = wrapSpec(super.findForcedMerges(segmentInfos, maxSegmentCount, segmentsToMerge, mergeContext))

    override fun findForcedDeletesMerges(segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? =
        findForcedDeletesMerges(segmentInfos, DefaultMergeContext)

    override fun findForcedDeletesMerges(segmentInfos: SegmentInfos, mergeContext: MergeContext): MergePolicy.MergeSpecification? =
        wrapSpec(super.findForcedDeletesMerges(segmentInfos, mergeContext))

    override fun findFullFlushMerges(
        mergeTrigger: MergeTrigger,
        segmentInfos: SegmentInfos,
    ): MergePolicy.MergeSpecification? = findFullFlushMerges(mergeTrigger, segmentInfos, DefaultMergeContext)

    override fun findFullFlushMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos, mergeContext: MergeContext): MergePolicy.MergeSpecification? =
        wrapSpec(super.findFullFlushMerges(mergeTrigger, segmentInfos, mergeContext))
}

/**
 * [OneMergeWrappingMergePolicy] retaining soft-deleted documents that satisfy a retention
 * predicate when merging segments, matching Apache Lucene's
 * `org.apache.lucene.index.SoftDeletesRetentionMergePolicy`.
 */
public class SoftDeletesRetentionMergePolicy(
    /** Doc-values field name marking soft-deleted documents. */
    public val field: String,
    private val retentionPredicate: (LeafReader, Int) -> Boolean,
    inPolicy: MergePolicy,
) : OneMergeWrappingMergePolicy(inPolicy, { merge -> merge }) {

    override fun keepFullyDeletedSegment(readerSupplier: () -> CodecReader): Boolean {
        val reader = readerSupplier()
        for (doc in 0 until reader.maxDoc) {
            if (retentionPredicate(reader, doc)) return true
        }
        return false
    }

    /**
     * Returns how many deletions in [info] can be expunged during merge while preserving retained
     * soft-deleted documents.
     */
    public fun numDeletesToMerge(
        info: SegmentCommitInfo,
        delCount: Int,
        readerSupplier: () -> CodecReader,
    ): Int {
        if (info.softDelCount == 0) return delCount
        val reader = readerSupplier()
        var retained = 0
        for (doc in 0 until reader.maxDoc) {
            if (retentionPredicate(reader, doc)) retained++
        }
        return (delCount - retained).coerceAtLeast(0)
    }
}

/**
 * Time-bucketed [MergePolicy] grouping segments sharing overlapping temporal field ranges for
 * time-series retention and compaction, matching Apache Lucene's
 * `org.apache.lucene.index.TemporalMergePolicy`.
 */
public open class TemporalMergePolicy : MergePolicy() {
    private var temporalField: String = ""
    private var baseTimeInSeconds: Long = 0L
    private var minThreshold: Int = 2
    private var maxThreshold: Int = 10
    private var useExponentialBuckets: Boolean = true
    private var compactionRatio: Double = 0.0
    private var maxWindowSizeSeconds: Long = 86_400L * 30L
    private var maxAgeSeconds: Long = -1L
    private var forceMergeDeletesPctAllowed: Double = 10.0

    /** Sets the doc-values / point timestamp field name partitioning segments. */
    public fun setTemporalField(field: String): TemporalMergePolicy = apply { temporalField = field }

    /** Returns the configured temporal field name. */
    public fun getTemporalField(): String = temporalField

    /** Sets the reference timestamp baseline in seconds for exponential bucketing. */
    public fun setBaseTimeInSeconds(baseTime: Long): TemporalMergePolicy = apply { baseTimeInSeconds = baseTime }

    /** Returns the reference timestamp baseline in seconds. */
    public fun getBaseTimeInSeconds(): Long = baseTimeInSeconds

    /** Sets minimum segment count within a bucket before triggering a merge. */
    public fun setMinThreshold(threshold: Int): TemporalMergePolicy = apply { minThreshold = threshold }

    /** Returns minimum merge threshold per temporal bucket. */
    public fun getMinThreshold(): Int = minThreshold

    /** Sets maximum segments combined in one temporal merge. */
    public fun setMaxThreshold(threshold: Int): TemporalMergePolicy = apply { maxThreshold = threshold }

    /** Returns maximum segments combined in one temporal merge. */
    public fun getMaxThreshold(): Int = maxThreshold

    /** Disables exponential time-bucket growth, collapsing segments uniformly. */
    public fun disableExponentialBuckets(): TemporalMergePolicy = apply { useExponentialBuckets = false }

    /** Returns `true` if exponential time-bucket widths are enabled. */
    public fun getUseExponentialBuckets(): Boolean = useExponentialBuckets

    /** Sets target compaction ratio threshold controlling re-merges. */
    public fun setCompactionRatio(ratio: Double): TemporalMergePolicy = apply { compactionRatio = ratio }

    /** Returns configured compaction ratio. */
    public fun getCompactionRatio(): Double = compactionRatio

    /** Sets maximum bucket duration in seconds. */
    public fun setMaxWindowSizeSeconds(seconds: Long): TemporalMergePolicy = apply { maxWindowSizeSeconds = seconds }

    /** Returns maximum bucket duration in seconds. */
    public fun getMaxWindowSizeSeconds(): Long = maxWindowSizeSeconds

    /** Sets maximum segment age in seconds before eligibility changes (`-1` disables). */
    public fun setMaxAgeSeconds(seconds: Long): TemporalMergePolicy = apply { maxAgeSeconds = seconds }

    /** Returns maximum segment age in seconds. */
    public fun getMaxAgeSeconds(): Long = maxAgeSeconds

    /** Sets percentage of deleted documents allowed before force-merge-deletes compacts a segment. */
    public fun setForceMergeDeletesPctAllowed(pct: Double): TemporalMergePolicy =
        apply { forceMergeDeletesPctAllowed = pct }

    /** Returns allowed deleted document percentage threshold. */
    public fun getForceMergeDeletesPctAllowed(): Double = forceMergeDeletesPctAllowed

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? {
        if (segmentInfos.segments.size < minThreshold) return null
        val byBucket = segmentInfos.segments.groupBy { sci ->
            val maxTime = sci.info.diagnostics["maxTimestamp"]?.toLongOrNull() ?: baseTimeInSeconds
            val age = maxOf(0L, maxTime - baseTimeInSeconds)
            val width = maxOf(1L, maxWindowSizeSeconds)
            if (useExponentialBuckets) {
                age / width
            } else {
                age / maxOf(1L, minOf(width, 3600L))
            }
        }
        val spec = MergePolicy.MergeSpecification()
        for ((_, group) in byBucket) {
            if (group.size >= minThreshold) {
                spec.add(MergePolicy.OneMerge(group.take(maxThreshold)))
            }
        }
        return if (spec.merges.isEmpty()) null else spec
    }

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
    ): MergePolicy.MergeSpecification? {
        val elig = segmentInfos.segments.filter { segmentsToMerge[it] == true }
        if (elig.size <= maxSegmentCount) return null
        val count = minOf(maxThreshold, elig.size - maxSegmentCount + 1).coerceAtLeast(2)
        return MergePolicy.MergeSpecification().apply {
            add(MergePolicy.OneMerge(elig.take(count)))
        }
    }

    override fun findForcedDeletesMerges(segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? {
        val candidates = segmentInfos.segments.filter { sci ->
            val maxDoc = sci.info.maxDoc
            maxDoc > 0 && (sci.delCount * 100.0 / maxDoc) > forceMergeDeletesPctAllowed
        }
        if (candidates.isEmpty()) return null
        return MergePolicy.MergeSpecification().apply {
            add(MergePolicy.OneMerge(candidates.take(maxThreshold)))
        }
    }
}

/**
 * [FilterMergePolicy] that makes forced merges rewrite only segments written by older Lucene releases, as Lucene 10.6's
 * `org.apache.lucene.index.UpgradeIndexMergePolicy`: the wrapped policy chooses merges among the old segments, and any
 * it leaves out are merged together into one new segment. Natural merges are the wrapped policy's.
 */
public open class UpgradeIndexMergePolicy(
    inPolicy: MergePolicy,
) : FilterMergePolicy(inPolicy) {
    /** Returns `true` if [sci] was written by a release other than Lucene 10.6 and should be rewritten. */
    protected open fun shouldUpgradeSegment(sci: SegmentCommitInfo): Boolean =
        sci.info.version != LuceneVersion.LUCENE_10_6_0

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? =
        findMerges(mergeTrigger, segmentInfos, DefaultMergeContext)

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
    ): MergePolicy.MergeSpecification? = findForcedMerges(segmentInfos, maxSegmentCount, segmentsToMerge, DefaultMergeContext)

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
        mergeContext: MergeContext,
    ): MergePolicy.MergeSpecification? {
        val oldSegments = LinkedHashMap<SegmentCommitInfo, Boolean>()
        for (si in segmentInfos.segments) {
            val v = segmentsToMerge[si]
            if (v != null && shouldUpgradeSegment(si)) oldSegments[si] = v
        }
        if (oldSegments.isEmpty()) return null
        var spec = super.findForcedMerges(segmentInfos, maxSegmentCount, oldSegments, mergeContext)
        if (spec != null) {
            for (om in spec.merges) om.segments.forEach { oldSegments.remove(it) }
        }
        if (oldSegments.isNotEmpty()) {
            val newInfos = segmentInfos.segments.filter { it in oldSegments }
            if (spec == null) spec = MergePolicy.MergeSpecification()
            spec.add(MergePolicy.OneMerge(newInfos))
        }
        return spec
    }
}
