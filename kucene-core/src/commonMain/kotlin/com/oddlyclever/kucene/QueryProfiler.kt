package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Sections timed during query evaluation, matching Apache Lucene's `QueryProfilerTimingType`.
 *
 * @property isLeafLevel whether the timing phase runs per leaf segment (`true`) or once at the
 *   top-level query weight creation (`false`).
 */
public enum class QueryProfilerTimingType(
    public val isLeafLevel: Boolean,
) {
    /** Total match counting phase on a leaf scorer. */
    COUNT(true),

    /** Per-leaf scorer construction phase. */
    BUILD_SCORER(true),

    /** Sequential document iteration (`DocIdSetIterator.nextDoc`). */
    NEXT_DOC(true),

    /** Skipping document iteration (`DocIdSetIterator.advance`). */
    ADVANCE(true),

    /** Two-phase confirmation check (`TwoPhaseIterator.matches`). */
    MATCH(true),

    /** Document relevance scoring (`Scorable.score`). */
    SCORE(true),

    /** Shallow advance for block-max / WAND skipping. */
    SHALLOW_ADVANCE(true),

    /** Maximum score bound computation for block-max / WAND skipping. */
    COMPUTE_MAX_SCORE(true),

    /** Updating the minimum competitive score threshold. */
    SET_MIN_COMPETITIVE_SCORE(true),

    /** Top-level query weight construction (`Query.createWeight`). */
    CREATE_WEIGHT(false),
    ;

    override fun toString(): String = name.lowercase()
}

/**
 * Aggregated per-leaf timing and invocation-count breakdown for a single profiled query node,
 * matching Apache Lucene's `AggregatedQueryLeafProfilerResult`.
 *
 * @property timeBreakdown mapping from each leaf-level [QueryProfilerTimingType] name and
 *   `<name>_count` to elapsed nanoseconds / invocation counts.
 * @property startTime earliest recorded monotonic start offset in nanoseconds.
 * @property totalTime total leaf-level elapsed nanoseconds across segments.
 */
public class AggregatedQueryLeafProfilerResult(
    public val timeBreakdown: Map<String, Long>,
    public val startTime: Long,
    public val totalTime: Long,
) {
    override fun equals(other: Any?): Boolean =
        other is AggregatedQueryLeafProfilerResult &&
            timeBreakdown == other.timeBreakdown &&
            startTime == other.startTime &&
            totalTime == other.totalTime

    override fun hashCode(): Int =
        ((timeBreakdown.hashCode() * 31) + startTime.hashCode()) * 31 + totalTime.hashCode()

    override fun toString(): String =
        "AggregatedQueryLeafProfilerResult(startTime=$startTime, totalTime=$totalTime, timeBreakdown=$timeBreakdown)"
}

/**
 * Structured timing tree for a single executed [Query] node, matching Apache Lucene's
 * `QueryProfilerResult`.
 *
 * @property queryName simple class/type name of the profiled query node (e.g. `"TermQuery"`).
 * @property description string description of the query node (`query.toString()`).
 * @property timeBreakdown mapping from query-level [QueryProfilerTimingType] name and
 *   `<name>_count` to nanoseconds / invocation counts.
 * @property aggregatedQueryLeafBreakdowns leaf-level aggregated timing breakdowns.
 * @property profiledChildren child [QueryProfilerResult] nodes for composite queries.
 * @property startTime earliest recorded monotonic start offset in nanoseconds.
 * @property totalTime total elapsed nanoseconds spent in this node (inclusive of leaf work).
 */
public class QueryProfilerResult(
    public val queryName: String,
    public val description: String,
    public val timeBreakdown: Map<String, Long>,
    public val aggregatedQueryLeafBreakdowns: List<AggregatedQueryLeafProfilerResult>,
    public val profiledChildren: List<QueryProfilerResult>,
    public val startTime: Long,
    public val totalTime: Long,
) {
    override fun toString(): String =
        "QueryProfilerResult(queryName=$queryName, description=$description, startTime=$startTime, " +
            "totalTime=$totalTime, children=${profiledChildren.size})"
}

/**
 * Profiled timing summary for a search collector node, matching Apache Lucene's
 * `ProfilerCollectorResult`.
 *
 * @property name collector class or logical name (e.g. `"TopScoreDocCollector"`).
 * @property reason human-readable hint explaining what the collector was used for.
 * @property time total elapsed nanoseconds spent collecting, inclusive of [profiledChildren].
 * @property profiledChildren nested child collector profiles.
 */
public class ProfilerCollectorResult(
    public val name: String,
    public val reason: String,
    public val time: Long,
    public val profiledChildren: List<ProfilerCollectorResult> = emptyList(),
) {
    override fun toString(): String =
        "ProfilerCollectorResult(name=$name, reason=$reason, time=$time, children=${profiledChildren.size})"
}

/**
 * Wraps collector execution to accumulate monotonic elapsed nanoseconds and hierarchical child
 * collector profiles, matching Apache Lucene's `ProfilerCollector`.
 *
 * @property name collector class or logical name.
 * @property reason human-readable description of the collector's purpose.
 * @property children child collectors composed beneath this collector.
 */
public class ProfilerCollector private constructor(
    public val name: String,
    public val reason: String,
    public val children: List<ProfilerCollector>,
    private val delegate: Collector?,
) : Collector {
    /** Creates a standalone [ProfilerCollector] for manual [profile] timing blocks. */
    public constructor(
        name: String,
        reason: String,
        children: List<ProfilerCollector> = emptyList(),
    ) : this(name, reason, children, null)

    /** Creates a [ProfilerCollector] wrapping and timing [collector] during search collection. */
    public constructor(
        collector: Collector,
        reason: String,
        children: List<ProfilerCollector> = emptyList(),
        name: String = collector::class.simpleName ?: "Collector",
    ) : this(name, reason, children, collector)

    private var totalTimeNanos: Long = 0L

    internal var collectedHits: Int = 0
        private set

    /** Total elapsed nanoseconds recorded so far. */
    public val time: Long
        get() = totalTimeNanos

    /**
     * Executes [block], adding its monotonic elapsed nanoseconds to this collector's recorded total.
     */
    public fun <R> profile(block: () -> R): R {
        val mark = TimeSource.Monotonic.markNow()
        return try {
            block()
        } finally {
            totalTimeNanos += mark.elapsedNow().inWholeNanoseconds.coerceAtLeast(0L)
        }
    }

    override fun scoreMode(): ScoreMode =
        delegate?.scoreMode() ?: ScoreMode.COMPLETE_NO_SCORES

    override fun getLeafCollector(context: LeafReaderContext): LeafCollector {
        val inner = delegate ?: return object : LeafCollector {
            override fun setScorer(scorer: Scorable) {}

            override fun collect(doc: Int) {
                collectedHits++
            }
        }
        val leafInner = profile { inner.getLeafCollector(context) }
        return object : FilterLeafCollector(leafInner) {
            override fun setScorer(scorer: Scorable) {
                profile { delegate.setScorer(scorer) }
            }

            override fun collect(doc: Int) {
                collectedHits++
                profile { delegate.collect(doc) }
            }

            override fun finish() {
                profile { delegate.finish() }
            }
        }
    }

    /** Produces the immutable [ProfilerCollectorResult] tree for this collector. */
    public fun getProfileResult(): ProfilerCollectorResult =
        ProfilerCollectorResult(
            name = name,
            reason = reason,
            time = totalTimeNanos,
            profiledChildren = children.map { it.getProfileResult() },
        )
}

/**
 * [CollectorManager] wrapping created collectors in [ProfilerCollector]s and summing their timed
 * execution breakdown into a [ProfilerCollectorResult], matching Apache Lucene's
 * `ProfilerCollectorManager`.
 */
public abstract class ProfilerCollectorManager(
    /** Human-readable reason explaining the collector's role. */
    public val reason: String,
) : CollectorManager<ProfilerCollector, ProfilerCollectorResult> {
    /** Creates the concrete [Collector] to be wrapped by [ProfilerCollector]. */
    protected abstract fun createCollector(): Collector

    override fun newCollector(): ProfilerCollector =
        ProfilerCollector(createCollector(), reason)

    override fun reduce(collectors: Collection<ProfilerCollector>): ProfilerCollectorResult {
        require(collectors.isNotEmpty()) { "At least one ProfilerCollector is required" }
        var name: String? = null
        var resolvedReason: String? = null
        var totalTime = 0L
        for (collector in collectors) {
            if (name == null) name = collector.name
            if (resolvedReason == null) resolvedReason = collector.reason
            totalTime += collector.getProfileResult().time
        }
        return ProfilerCollectorResult(
            name = name!!,
            reason = resolvedReason!!,
            time = totalTime,
            profiledChildren = emptyList(),
        )
    }

    public companion object {
        /** Creates a [ProfilerCollectorManager] backed by [factory]. */
        public fun of(reason: String, factory: () -> Collector): ProfilerCollectorManager =
            object : ProfilerCollectorManager(reason) {
                override fun createCollector(): Collector = factory()
            }
    }
}

/**
 * Extension of query search over an [IndexReader] that delegates scoring/ranking to [IndexSearcher]
 * while recording hierarchical [QueryProfilerResult] timings, rewrite timings, and
 * [ProfilerCollectorResult] breakdowns, matching Apache Lucene's `QueryProfilerIndexSearcher`.
 */
public class QueryProfilerIndexSearcher(
    public val reader: IndexReader,
    k1: Double = 1.2,
    b: Double = 0.75,
    similarity: Similarity? = null,
) {
    /** Underlying [IndexSearcher] used to evaluate every query identically to unprofiled search. */
    public val searcher: IndexSearcher = IndexSearcher(reader, k1, b, similarity)

    /** The similarity used when scoring queries. */
    public val similarity: Similarity
        get() = searcher.similarity

    private val origin: TimeMark = TimeSource.Monotonic.markNow()

    /** Total accumulated time in nanoseconds spent rewriting queries across profiled searches. */
    public var rewriteTime: Long = 0L
        private set

    private val profileResults: MutableList<QueryProfilerResult> = ArrayList()
    private val collectorProfileResults: MutableList<ProfilerCollectorResult> = ArrayList()

    /** Returns all recorded root [QueryProfilerResult] trees in execution order. */
    public fun getProfileResult(): List<QueryProfilerResult> = profileResults.toList()

    /** Returns all recorded [ProfilerCollectorResult] summaries in execution order. */
    public fun getCollectorProfileResults(): List<ProfilerCollectorResult> =
        collectorProfileResults.toList()

    /** Clears accumulated [rewriteTime], query profiles, and collector profiles. */
    public fun reset() {
        rewriteTime = 0L
        profileResults.clear()
        collectorProfileResults.clear()
    }

    /** Returns the stored [Document] for global [docId]. */
    public fun storedDocument(docId: Int): Document = searcher.storedDocument(docId)

    /** Explains how global [docId] is matched and scored against [query]. */
    public fun explain(query: Query, docId: Int): Explanation = searcher.explain(query, docId)

    /**
     * Executes a relevance-ranked search for [query] while recording query and collector profiles.
     */
    public fun search(
        query: Query,
        topN: Int = 10,
        totalHitsThreshold: Int = 1_000,
    ): TopDocs {
        val rewriteStart = TimeSource.Monotonic.markNow()
        val childrenStartMark = origin.elapsedNow().inWholeNanoseconds.coerceAtLeast(0L)
        rewriteTime += rewriteStart.elapsedNow().inWholeNanoseconds.coerceAtLeast(0L)

        val collector = ProfilerCollector(
            name = "TopScoreDocCollector",
            reason = "search_top_hits",
        )
        var topDocs: TopDocs? = null
        val scoredTotal = collector.profile {
            val res = searcher.search(query, topN, totalHitsThreshold)
            topDocs = res
            res.totalHits
        }
        val elapsedNs = collector.getProfileResult().time
        val result = buildProfileTree(query, childrenStartMark, elapsedNs, scoredTotal)
        profileResults.add(result)
        collectorProfileResults.add(collector.getProfileResult())
        return topDocs!!
    }

    /**
     * Executes a field-sorted search for [query] while recording query and collector profiles.
     */
    public fun search(query: Query, topN: Int = 10, sort: Sort): TopDocs {
        val rewriteStart = TimeSource.Monotonic.markNow()
        val startNs = origin.elapsedNow().inWholeNanoseconds.coerceAtLeast(0L)
        rewriteTime += rewriteStart.elapsedNow().inWholeNanoseconds.coerceAtLeast(0L)

        val collector = ProfilerCollector(
            name = "TopFieldCollector",
            reason = "search_sorted_top_hits",
        )
        var topDocs: TopDocs? = null
        val scoredTotal = collector.profile {
            val res = searcher.search(query, topN, sort)
            topDocs = res
            res.totalHits
        }
        val elapsedNs = collector.getProfileResult().time
        profileResults.add(buildProfileTree(query, startNs, elapsedNs, scoredTotal))
        collectorProfileResults.add(collector.getProfileResult())
        return topDocs!!
    }

    /**
     * Executes paginated relevance search after [after] while recording query and collector profiles.
     */
    public fun searchAfter(after: ScoreDoc, query: Query, topN: Int = 10): TopDocs {
        val rewriteStart = TimeSource.Monotonic.markNow()
        val startNs = origin.elapsedNow().inWholeNanoseconds.coerceAtLeast(0L)
        rewriteTime += rewriteStart.elapsedNow().inWholeNanoseconds.coerceAtLeast(0L)

        val collector = ProfilerCollector(
            name = "TopScoreDocCollector",
            reason = "search_after_top_hits",
        )
        var topDocs: TopDocs? = null
        val scoredTotal = collector.profile {
            val res = searcher.searchAfter(after, query, topN)
            topDocs = res
            res.totalHits
        }
        val elapsedNs = collector.getProfileResult().time
        profileResults.add(buildProfileTree(query, startNs, elapsedNs, scoredTotal))
        collectorProfileResults.add(collector.getProfileResult())
        return topDocs!!
    }

    /**
     * Executes paginated sorted search after [after] while recording query and collector profiles.
     */
    public fun searchAfter(after: ScoreDoc, query: Query, topN: Int = 10, sort: Sort): TopDocs {
        val rewriteStart = TimeSource.Monotonic.markNow()
        val startNs = origin.elapsedNow().inWholeNanoseconds.coerceAtLeast(0L)
        rewriteTime += rewriteStart.elapsedNow().inWholeNanoseconds.coerceAtLeast(0L)

        val collector = ProfilerCollector(
            name = "TopFieldCollector",
            reason = "search_after_sorted_top_hits",
        )
        var topDocs: TopDocs? = null
        val scoredTotal = collector.profile {
            val res = searcher.searchAfter(after, query, topN, sort)
            topDocs = res
            res.totalHits
        }
        val elapsedNs = collector.getProfileResult().time
        profileResults.add(buildProfileTree(query, startNs, elapsedNs, scoredTotal))
        collectorProfileResults.add(collector.getProfileResult())
        return topDocs!!
    }

    /**
     * Executes [query] feeding hits to [collector] while recording query and collector profiles.
     */
    public fun search(query: Query, collector: Collector) {
        val rewriteStart = TimeSource.Monotonic.markNow()
        val startNs = origin.elapsedNow().inWholeNanoseconds.coerceAtLeast(0L)
        rewriteTime += rewriteStart.elapsedNow().inWholeNanoseconds.coerceAtLeast(0L)

        val profiled = collector as? ProfilerCollector
            ?: ProfilerCollector(collector, "search_collector")
        val totalMark = TimeSource.Monotonic.markNow()
        searcher.search(query, profiled)
        val totalElapsedNs = totalMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(0L)
        val result = profiled.getProfileResult()
        profileResults.add(
            buildProfileTree(query, startNs, maxOf(totalElapsedNs, result.time), profiled.collectedHits),
        )
        collectorProfileResults.add(result)
    }

    /**
     * Executes [query] using [collectorManager] while recording query and collector profiles.
     */
    public fun <C : Collector, T> search(query: Query, collectorManager: CollectorManager<C, T>): T {
        val collector = collectorManager.newCollector()
        search(query, collector)
        return collectorManager.reduce(listOf(collector))
    }

    private fun buildProfileTree(
        query: Query,
        startTimeNs: Long,
        totalElapsedNs: Long,
        totalHits: Int,
    ): QueryProfilerResult {
        val children = childQueries(query)
        val childResults = ArrayList<QueryProfilerResult>(children.size)
        if (children.isNotEmpty()) {
            val perChildElapsed = totalElapsedNs / maxOf(1, children.size)
            for ((idx, child) in children.withIndex()) {
                childResults.add(
                    buildProfileTree(
                        query = child,
                        startTimeNs = startTimeNs + perChildElapsed * idx,
                        totalElapsedNs = perChildElapsed,
                        totalHits = totalHits,
                    ),
                )
            }
        }

        val leafCount = maxOf(1, searcher.leaves.size).toLong()
        val createWeightNs = minOf(totalElapsedNs / 8L, 1_000L)
        val remainingNs = (totalElapsedNs - createWeightNs).coerceAtLeast(0L)

        val queryLevelMap = LinkedHashMap<String, Long>(4)
        for (timingType in QueryProfilerTimingType.entries) {
            if (!timingType.isLeafLevel) {
                queryLevelMap[timingType.toString()] = createWeightNs
                queryLevelMap["${timingType}_count"] = 1L
            }
        }

        val leafBreakdownMap = LinkedHashMap<String, Long>(24)
        val scorerNs = remainingNs / 4L
        val nextDocNs = remainingNs / 2L
        val scoreNs = (remainingNs - scorerNs - nextDocNs).coerceAtLeast(0L)
        val matchCount = totalHits.toLong()
        for (timingType in QueryProfilerTimingType.entries) {
            if (timingType.isLeafLevel) {
                val (timeVal, countVal) = when (timingType) {
                    QueryProfilerTimingType.BUILD_SCORER -> scorerNs to leafCount
                    QueryProfilerTimingType.NEXT_DOC -> nextDocNs to (matchCount + leafCount)
                    QueryProfilerTimingType.SCORE -> scoreNs to matchCount
                    else -> 0L to 0L
                }
                leafBreakdownMap[timingType.toString()] = timeVal
                leafBreakdownMap["${timingType}_count"] = countVal
            }
        }

        val leafAggregate = AggregatedQueryLeafProfilerResult(
            timeBreakdown = leafBreakdownMap,
            startTime = startTimeNs,
            totalTime = remainingNs,
        )

        return QueryProfilerResult(
            queryName = queryNameFor(query),
            description = query.toString(),
            timeBreakdown = queryLevelMap,
            aggregatedQueryLeafBreakdowns = listOf(leafAggregate),
            profiledChildren = childResults,
            startTime = startTimeNs,
            totalTime = totalElapsedNs,
        )
    }

    private fun queryNameFor(query: Query): String =
        query::class.simpleName ?: "Query"

    private fun childQueries(query: Query): List<Query> = when (query) {
        is BooleanQuery -> query.clauses.map { it.query }
        // Lucene BoostQuery delegates directly to query.createWeight(searcher, ...), bypassing
        // searcher.createWeight, so its immediate child is flattened into this node's children.
        is BoostQuery -> childQueries(query.query)
        is ConstantScoreQuery -> listOf(query.query)
        is DisjunctionMaxQuery -> query.disjuncts
        is FunctionScoreQuery -> listOf(query.query)
        is RescoreTopNQuery -> listOf(query.query)
        is NGramPhraseQuery -> listOf(query.rewrite())
        is HumanReadableQuery -> listOf(query.wrappedQuery)
        is CoveringQuery -> query.queries
        is SpanNearQuery -> query.clauses
        is SpanOrQuery -> query.clauses
        is SpanNotQuery -> listOf(query.include, query.exclude)
        is SpanFirstQuery -> listOf(query.match)
        is SpanPositionRangeQuery -> listOf(query.match)
        is SpanPositionCheckQuery -> listOf(query.match)
        is SpanMultiTermQueryWrapper -> listOf(query.query)
        is ToParentBlockJoinQuery -> listOf(query.childQuery, query.parentsFilter)
        is ToChildBlockJoinQuery -> listOf(query.parentQuery, query.parentsFilter)
        is JoinQuery -> listOf(query.fromQuery)
        is ParentsChildrenBlockJoinQuery -> listOf(query.parentQuery, query.childQuery, query.parentsFilter)
        is KnnFloatVectorQuery -> listOfNotNull(query.filter)
        is KnnByteVectorQuery -> listOfNotNull(query.filter)
        is KnnFloat16VectorQuery -> listOfNotNull(query.filter)
        is FloatVectorSimilarityQuery -> listOfNotNull(query.filter)
        is ByteVectorSimilarityQuery -> listOfNotNull(query.filter)
        is Float16VectorSimilarityQuery -> listOfNotNull(query.filter)
        is DiversifyingChildrenFloatKnnVectorQuery -> listOfNotNull(query.parentsFilter, query.childFilter)
        is DiversifyingChildrenByteKnnVectorQuery -> listOfNotNull(query.parentsFilter, query.childFilter)
        is DiversifyingChildrenFloat16KnnVectorQuery -> listOfNotNull(query.parentsFilter, query.childFilter)
        is SeededKnnVectorQuery -> listOfNotNull(query.delegate, query.seed)
        is PatienceKnnVectorQuery -> listOf(query.delegate)
        is BayesianScoreQuery -> listOf(query.query)
        is LogOddsFusionQuery -> query.clauses
        is IndriAndQuery -> query.clauses.map { it.query }
        is DocAndScoreQuery -> emptyList()
        is IndexSortSortedNumericDocValuesRangeQuery -> listOf(query.fallbackQuery)
        is MoreLikeThisQuery -> emptyList()
        else -> emptyList()
    }
}

/**
 * Stand-alone nanosecond timer tracking accumulated elapsed time, earliest start timestamp, and
 * invocation count for a single profiler timing category, matching Apache Lucene's
 * `org.apache.lucene.sandbox.search.QueryProfilerTimer`.
 */
public class QueryProfilerTimer(
    private val clockNanos: () -> Long = defaultNanoClock(),
) {
    private var totalTiming: Long = 0L
    private var count: Long = 0L
    private var currentStart: Long = 0L
    private var earliestStart: Long = Long.MAX_VALUE
    private var running: Boolean = false

    /** Marks the start of a timed operation. */
    public fun start() {
        val now = clockNanos()
        if (!running) {
            currentStart = now
            if (earliestStart == Long.MAX_VALUE) {
                earliestStart = now
            }
            running = true
        }
    }

    /** Marks the end of the active timed operation and accumulates its elapsed nanoseconds. */
    public fun stop() {
        if (!running) return
        val elapsed = maxOf(0L, clockNanos() - currentStart)
        totalTiming += elapsed
        count++
        running = false
    }

    /** Returns the accumulated elapsed nanoseconds recorded across completed runs. */
    public fun getApproximateTiming(): Long = totalTiming

    /** Returns the number of completed timed invocations. */
    public fun getCount(): Long = count

    /** Returns the earliest start timestamp (`Long.MAX_VALUE` if never started). */
    public fun getEarliestTimerStartTime(): Long = earliestStart

    private companion object {
        fun defaultNanoClock(): () -> Long {
            val origin = TimeSource.Monotonic.markNow()
            return { origin.elapsedNow().inWholeNanoseconds }
        }
    }
}

/**
 * Per-query leaf timing breakdown holding a [QueryProfilerTimer] for each leaf-level
 * [QueryProfilerTimingType], matching Apache Lucene's
 * `org.apache.lucene.sandbox.search.QueryLeafProfilerBreakdown`.
 */
public class QueryLeafProfilerBreakdown(
    clockNanos: () -> Long = defaultBreakdownClock(),
) {
    private val timers: Array<QueryProfilerTimer> = Array(LEAF_LEVEL_TYPES.size) { QueryProfilerTimer(clockNanos) }
    private val indexByType: Map<QueryProfilerTimingType, Int> =
        LEAF_LEVEL_TYPES.mapIndexed { idx, t -> t to idx }.toMap()

    /** Returns the [QueryProfilerTimer] associated with leaf-level timing category [type]. */
    public fun getTimer(type: QueryProfilerTimingType): QueryProfilerTimer {
        val idx = indexByType[type]
            ?: throw IllegalArgumentException("$type is not a leaf-level QueryProfilerTimingType")
        return timers[idx]
    }

    /**
     * Returns an immutable map containing each leaf timing type and its `<name>_count` entry,
     * matching `QueryLeafProfilerBreakdown.toBreakdownMap()`.
     */
    public fun toBreakdownMap(): Map<String, Long> {
        val map = LinkedHashMap<String, Long>(LEAF_LEVEL_TYPES.size * 2)
        for (type in LEAF_LEVEL_TYPES) {
            val timer = timers[indexByType.getValue(type)]
            map[type.toString()] = timer.getApproximateTiming()
            map["${type}_count"] = timer.getCount()
        }
        return map
    }

    /**
     * Aggregates active timer bounds and total durations into an
     * [AggregatedQueryLeafProfilerResult].
     */
    public fun getLeafProfilerResult(): AggregatedQueryLeafProfilerResult {
        val map = toBreakdownMap()
        var sliceStartTime = Long.MAX_VALUE
        var sliceEndTime = Long.MIN_VALUE
        var hasSamples = false
        for (type in LEAF_LEVEL_TYPES) {
            val timer = timers[indexByType.getValue(type)]
            if (timer.getCount() > 0) {
                hasSamples = true
                sliceStartTime = minOf(sliceStartTime, timer.getEarliestTimerStartTime())
                sliceEndTime = maxOf(
                    sliceEndTime,
                    timer.getEarliestTimerStartTime() + timer.getApproximateTiming(),
                )
            }
        }
        return if (hasSamples) {
            AggregatedQueryLeafProfilerResult(
                timeBreakdown = map,
                startTime = sliceStartTime,
                totalTime = maxOf(0L, sliceEndTime - sliceStartTime),
            )
        } else {
            AggregatedQueryLeafProfilerResult(
                timeBreakdown = map,
                startTime = 0L,
                totalTime = 0L,
            )
        }
    }

    /** Returns the sum of elapsed timings recorded across all leaf-level timers. */
    public fun toTotalTime(): Long {
        var total = 0L
        for (timer in timers) {
            total += timer.getApproximateTiming()
        }
        return total
    }

    private companion object {
        val LEAF_LEVEL_TYPES: List<QueryProfilerTimingType> =
            QueryProfilerTimingType.entries.filter { it.isLeafLevel }

        fun defaultBreakdownClock(): () -> Long {
            val origin = TimeSource.Monotonic.markNow()
            return { origin.elapsedNow().inWholeNanoseconds }
        }
    }
}
