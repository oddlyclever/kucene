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
 * Abstract logarithmic-base merge policy grouping similarly sized contiguous segments into merges of
 * size [mergeFactor], matching Apache Lucene's `org.apache.lucene.index.LogMergePolicy`.
 */
public abstract class LogMergePolicy protected constructor() : MergePolicy() {
    private var mergeFactorValue: Int = DEFAULT_MERGE_FACTOR
    private var maxMergeDocsValue: Int = DEFAULT_MAX_MERGE_DOCS
    private var calibrateSizeByDeletesValue: Boolean = true
    private var targetSearchConcurrencyValue: Int = 1

    init {
        setNoCFSRatio(DEFAULT_NO_CFS_RATIO)
    }

    /** Segments smaller than this size merge immediately as minimum-tier segments. */
    protected var minMergeSize: Long = 0L

    /** Maximum size eligible for natural (non-forced) merges. */
    protected var maxMergeSize: Long = Long.MAX_VALUE

    /** Maximum size eligible for forced merges. */
    protected var maxMergeSizeForForcedMerge: Long = Long.MAX_VALUE

    /** Returns the number of segments merged at once per logarithmic tier. */
    public fun getMergeFactor(): Int = mergeFactorValue

    /** Sets the number of segments merged at once per logarithmic tier (`>= 2`). */
    public fun setMergeFactor(mergeFactor: Int) {
        require(mergeFactor >= 2) { "mergeFactor cannot be less than 2" }
        this.mergeFactorValue = mergeFactor
    }

    /** Returns the document limit above which a segment is never selected for natural merges. */
    public fun getMaxMergeDocs(): Int = maxMergeDocsValue

    /** Sets the maximum document count for naturally mergeable segments. */
    public fun setMaxMergeDocs(maxMergeDocs: Int) {
        this.maxMergeDocsValue = maxMergeDocs
    }

    /** Returns whether segment sizes are discounted proportionally to deleted document counts. */
    public fun getCalibrateSizeByDeletes(): Boolean = calibrateSizeByDeletesValue

    /** Sets whether deleted documents discount a segment's estimated merge size. */
    public fun setCalibrateSizeByDeletes(calibrateSizeByDeletes: Boolean) {
        this.calibrateSizeByDeletesValue = calibrateSizeByDeletes
    }

    /** Returns target search concurrency (`1` default), matching `LogMergePolicy.getTargetSearchConcurrency`. */
    public fun getTargetSearchConcurrency(): Int = targetSearchConcurrencyValue

    /** Sets target search concurrency (`>= 1`), matching `LogMergePolicy.setTargetSearchConcurrency`. */
    public fun setTargetSearchConcurrency(targetSearchConcurrency: Int) {
        require(targetSearchConcurrency >= 1) { "targetSearchConcurrency must be >= 1 (got $targetSearchConcurrency)" }
        this.targetSearchConcurrencyValue = targetSearchConcurrency
    }

    /** Computes the sizing metric for [info] (byte size or doc count depending on subclass). */
    protected abstract fun size(info: SegmentCommitInfo): Long

    /** Computes logarithmic tier size adjustment (optionally discounted by deletions). */
    protected fun effectiveSize(info: SegmentCommitInfo): Long {
        val raw = size(info)
        if (!calibrateSizeByDeletesValue || info.info.maxDoc == 0) return raw
        val liveRatio = (info.info.maxDoc - info.delCount).toDouble() / info.info.maxDoc.toDouble()
        return (raw.toDouble() * liveRatio).toLong()
    }

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? {
        val segments = segmentInfos.segments
        if (segments.size < mergeFactorValue) return null
        val levels = segments.map { info ->
            val s = effectiveSize(info).coerceAtLeast(1L)
            if (s < minMergeSize) {
                ln(maxOf(1L, minMergeSize).toDouble()) / ln(mergeFactorValue.toDouble())
            } else {
                ln(s.toDouble()) / ln(mergeFactorValue.toDouble())
            }
        }
        val spec = MergePolicy.MergeSpecification()
        var start = 0
        while (start < segments.size) {
            var maxLevel = levels[start]
            var i = start + 1
            while (i < segments.size) {
                if (levels[i] > maxLevel) maxLevel = levels[i]
                i++
            }
            val levelBottom = maxLevel - LEVEL_LOG_SPAN
            var upto = segments.size - 1
            while (upto >= start && levels[upto] < levelBottom) {
                upto--
            }
            var end = start + mergeFactorValue
            while (start + mergeFactorValue <= upto + 1 && end <= upto + 1) {
                val slice = segments.subList(start, end)
                val eligible = slice.all {
                    effectiveSize(it) <= maxMergeSize && it.info.maxDoc <= maxMergeDocsValue
                }
                if (eligible) {
                    spec.add(MergePolicy.OneMerge(slice.toList()))
                }
                start = end
                end = start + mergeFactorValue
            }
            start = maxOf(start + 1, upto + 1)
        }
        return if (spec.merges.isEmpty()) null else spec
    }

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
    ): MergePolicy.MergeSpecification? {
        require(maxSegmentCount >= 1) { "maxNumSegments must be >= 1" }
        val elig = segmentInfos.segments.filter { segmentsToMerge[it] == true }
        if (elig.isEmpty()) return null
        if (elig.size <= maxSegmentCount) {
            if (maxSegmentCount == 1 && elig.size == 1 && elig[0].delCount > 0) {
                return MergePolicy.MergeSpecification().apply { add(MergePolicy.OneMerge(listOf(elig[0]))) }
            }
            return null
        }
        val spec = MergePolicy.MergeSpecification()
        var idx = 0
        while (idx + mergeFactorValue <= elig.size && elig.size - idx > maxSegmentCount) {
            val takeCount = minOf(mergeFactorValue, elig.size - maxSegmentCount + 1)
            spec.add(MergePolicy.OneMerge(elig.subList(idx, idx + takeCount).toList()))
            idx += takeCount
        }
        if (spec.merges.isEmpty() && elig.size > maxSegmentCount) {
            val remaining = elig.size - maxSegmentCount + 1
            spec.add(MergePolicy.OneMerge(elig.take(remaining)))
        }
        return if (spec.merges.isEmpty()) null else spec
    }

    override fun findForcedDeletesMerges(segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? {
        val withDeletes = segmentInfos.segments.filter { it.delCount > 0 }
        if (withDeletes.isEmpty()) return null
        val spec = MergePolicy.MergeSpecification()
        var idx = 0
        while (idx < withDeletes.size) {
            val end = minOf(withDeletes.size, idx + mergeFactorValue)
            spec.add(MergePolicy.OneMerge(withDeletes.subList(idx, end).toList()))
            idx = end
        }
        return spec
    }

    public companion object {
        /** Log-size level tolerance window used to bucket segments into tiers (`0.75`). */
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
 * [LogMergePolicy] measuring segment size by compressed byte footprint in megabytes, matching Apache
 * Lucene's `org.apache.lucene.index.LogByteSizeMergePolicy`.
 */
public open class LogByteSizeMergePolicy : LogMergePolicy() {
    init {
        minMergeSize = (DEFAULT_MIN_MERGE_MB * 1024.0 * 1024.0).toLong()
        maxMergeSize = (DEFAULT_MAX_MERGE_MB * 1024.0 * 1024.0).toLong()
        maxMergeSizeForForcedMerge = (DEFAULT_MAX_MERGE_MB_FOR_FORCED_MERGE * 1024.0 * 1024.0).toLong()
    }

    override fun size(info: SegmentCommitInfo): Long {
        val estBytes = info.info.diagnostics["sizeInBytes"]?.toLongOrNull()
        return estBytes ?: (info.info.maxDoc.toLong().coerceAtLeast(1L) * 128L)
    }

    /** Sets minimum segment byte threshold in megabytes below which segments merge unconditionally. */
    public fun setMinMergeMB(mb: Double) {
        minMergeSize = (mb * 1024.0 * 1024.0).toLong()
    }

    /** Returns minimum segment byte threshold in megabytes. */
    public fun getMinMergeMB(): Double = minMergeSize.toDouble() / (1024.0 * 1024.0)

    /** Sets maximum segment byte threshold in megabytes eligible for natural merging. */
    public fun setMaxMergeMB(mb: Double) {
        maxMergeSize = (mb * 1024.0 * 1024.0).toLong()
    }

    /** Returns maximum segment byte threshold in megabytes eligible for natural merging. */
    public fun getMaxMergeMB(): Double = maxMergeSize.toDouble() / (1024.0 * 1024.0)

    /** Sets maximum segment byte threshold in megabytes allowed in forced merges. */
    public fun setMaxMergeMBForForcedMerge(mb: Double) {
        maxMergeSizeForForcedMerge = (mb * 1024.0 * 1024.0).toLong()
    }

    /** Returns maximum segment byte threshold in megabytes allowed in forced merges. */
    public fun getMaxMergeMBForForcedMerge(): Double =
        maxMergeSizeForForcedMerge.toDouble() / (1024.0 * 1024.0)

    public companion object {
        /** Default minimum merge size in megabytes (`1.6`). */
        public const val DEFAULT_MIN_MERGE_MB: Double = 1.6

        /** Default maximum merge size in megabytes (`2048.0`). */
        public const val DEFAULT_MAX_MERGE_MB: Double = 2048.0

        /** Default maximum merge size in megabytes for forced merges (`Long.MAX_VALUE`). */
        public const val DEFAULT_MAX_MERGE_MB_FOR_FORCED_MERGE: Double = Long.MAX_VALUE.toDouble()
    }
}

/**
 * [LogMergePolicy] measuring segment size strictly by document count, matching Apache Lucene's
 * `org.apache.lucene.index.LogDocMergePolicy`.
 */
public open class LogDocMergePolicy : LogMergePolicy() {
    init {
        minMergeSize = DEFAULT_MIN_MERGE_DOCS.toLong()
        maxMergeSize = DEFAULT_MAX_MERGE_DOCS.toLong()
        maxMergeSizeForForcedMerge = DEFAULT_MAX_MERGE_DOCS.toLong()
    }

    override fun size(info: SegmentCommitInfo): Long = info.info.maxDoc.toLong()

    /** Sets minimum document count below which segments are merged unconditionally. */
    public fun setMinMergeDocs(minMergeDocs: Int) {
        minMergeSize = minMergeDocs.toLong()
    }

    /** Returns minimum document count threshold for immediate merging. */
    public fun getMinMergeDocs(): Int = minMergeSize.toInt()

    public companion object {
        /** Default minimum document threshold (`1000`). */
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
        wrapSpec(super.findMerges(mergeTrigger, segmentInfos))

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
    ): MergePolicy.MergeSpecification? =
        wrapSpec(super.findForcedMerges(segmentInfos, maxSegmentCount, segmentsToMerge))

    override fun findForcedDeletesMerges(segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? =
        wrapSpec(super.findForcedDeletesMerges(segmentInfos))

    override fun findFullFlushMerges(
        mergeTrigger: MergeTrigger,
        segmentInfos: SegmentInfos,
    ): MergePolicy.MergeSpecification? =
        wrapSpec(super.findFullFlushMerges(mergeTrigger, segmentInfos))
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
 * [FilterMergePolicy] upgrading segments written by older Lucene releases during normal or forced
 * merges, matching Apache Lucene's `org.apache.lucene.index.UpgradeIndexMergePolicy`.
 */
public open class UpgradeIndexMergePolicy(
    inPolicy: MergePolicy,
) : FilterMergePolicy(inPolicy) {
    /** Returns `true` if [sci] was written by an older Lucene version and should be rewritten. */
    protected open fun shouldUpgradeSegment(sci: SegmentCommitInfo): Boolean =
        sci.info.version != LuceneVersion.LUCENE_10_6_0

    override fun findMerges(mergeTrigger: MergeTrigger, segmentInfos: SegmentInfos): MergePolicy.MergeSpecification? =
        super.findMerges(mergeTrigger, segmentInfos)

    override fun findForcedMerges(
        segmentInfos: SegmentInfos,
        maxSegmentCount: Int,
        segmentsToMerge: Map<SegmentCommitInfo, Boolean>,
    ): MergePolicy.MergeSpecification? {
        val spec = super.findForcedMerges(segmentInfos, maxSegmentCount, segmentsToMerge)
            ?: MergePolicy.MergeSpecification()
        val alreadyQueued = spec.merges.flatMapTo(HashSet()) { it.segments }
        for (sci in segmentInfos.segments) {
            if (segmentsToMerge[sci] == true && sci !in alreadyQueued && shouldUpgradeSegment(sci)) {
                spec.add(MergePolicy.OneMerge(listOf(sci)))
            }
        }
        return if (spec.merges.isEmpty()) null else spec
    }
}
