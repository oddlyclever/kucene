package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.ReaderUtil
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues

/**
 * Describes what features a [Collector] requires from scorers during search, matching Apache Lucene's
 * `org.apache.lucene.search.ScoreMode`.
 */
public enum class ScoreMode(
    /** `true` if all matching documents must be visited without dynamic score-based pruning. */
    public val isExhaustive: Boolean,
    /** `true` if document scores must be computed. */
    public val needsScores: Boolean,
) {
    /** Exhaustive collection with scores computed for every hit. */
    COMPLETE(true, true),

    /** Exhaustive collection where scores are not needed. */
    COMPLETE_NO_SCORES(true, false),

    /** Top-score collection permitting dynamic score pruning (WAND). */
    TOP_SCORES(false, true),

    /** Non-exhaustive doc-only collection without scores. */
    TOP_DOCS(false, false),

    /** Non-exhaustive top-docs collection where scores are still needed. */
    TOP_DOCS_WITH_SCORES(false, true),
}

/**
 * Provides the score of the document currently being collected by a [LeafCollector], matching
 * Apache Lucene's `org.apache.lucene.search.Scorable`.
 */
public abstract class Scorable {
    /** Returns the score of the current document. */
    public abstract fun score(): Float

    /** Optional smoothing score for minimum-competitive-score optimizations (`0f` by default). */
    public open fun smoothingScore(docId: Int): Float = 0f

    /** Optional minimum competitive score hint set by collectors. */
    public open var minCompetitiveScore: Float = 0f
}

/**
 * Thrown by a [Collector] or [LeafCollector] to stop collecting the current leaf segment early,
 * matching Apache Lucene's `org.apache.lucene.search.CollectionTerminatedException`.
 */
public class CollectionTerminatedException : RuntimeException()

/**
 * Collects matching segment-local document IDs for one [LeafReaderContext], matching Apache Lucene's
 * `org.apache.lucene.search.LeafCollector`.
 */
public interface LeafCollector {
    /** Sets the [scorer] providing scores for subsequent [collect] calls. */
    public fun setScorer(scorer: Scorable)

    /** Collects segment-local document ID [doc]. */
    public fun collect(doc: Int)

    /** Called once collection for the current leaf finishes. */
    public fun finish() {}

    /**
     * Collects every document in `[min, max)`, like Lucene's `LeafCollector.collectRange`; a collector that can
     * count a range at once may override it.
     */
    public fun collectRange(min: Int, max: Int) {
        for (doc in min until max) collect(doc)
    }

    /**
     * An iterator over the documents still worth collecting, or `null` when every document is, like Lucene's
     * `LeafCollector.competitiveIterator`.
     */
    public fun competitiveIterator(): com.oddlyclever.kucene.store.index.DocIdSetIterator? = null
}

/**
 * Gathers raw search hits across index segments, matching Apache Lucene's
 * `org.apache.lucene.search.Collector`.
 */
public interface Collector {
    /** Creates or configures a [LeafCollector] for [context]. */
    public fun getLeafCollector(context: LeafReaderContext): LeafCollector

    /** Indicates whether scores and exhaustive iteration are required. */
    public fun scoreMode(): ScoreMode

    /** Receives the [weight] about to be searched, like Lucene's `Collector.setWeight`; ignored by default. */
    public fun setWeight(weight: Weight) {}
}

/**
 * Convenience base class implementing both [Collector] and [LeafCollector], matching Apache Lucene's
 * `org.apache.lucene.search.SimpleCollector`.
 */
public abstract class SimpleCollector : Collector, LeafCollector {
    override fun getLeafCollector(context: LeafReaderContext): LeafCollector {
        doSetNextReader(context)
        return this
    }

    /** Hook invoked before collecting documents in [context]. */
    protected open fun doSetNextReader(context: LeafReaderContext) {}

    override fun setScorer(scorer: Scorable) {}
}

/**
 * Forwards all [LeafCollector] calls to [delegate], matching Apache Lucene's `FilterLeafCollector`.
 */
public open class FilterLeafCollector(
    protected val delegate: LeafCollector,
) : LeafCollector {
    override fun setScorer(scorer: Scorable): Unit = delegate.setScorer(scorer)

    override fun collect(doc: Int): Unit = delegate.collect(doc)

    override fun finish(): Unit = delegate.finish()
}

/**
 * Forwards all [Collector] calls to [delegate], matching Apache Lucene's `FilterCollector`.
 */
public open class FilterCollector(
    protected val delegate: Collector,
) : Collector {
    override fun getLeafCollector(context: LeafReaderContext): LeafCollector = delegate.getLeafCollector(context)

    override fun scoreMode(): ScoreMode = delegate.scoreMode()
}

/**
 * Filter wrapper around a [Scorable] that intercepts calls and optionally alters their return
 * values, matching Apache Lucene's `org.apache.lucene.search.FilterScorable`.
 *
 * All methods delegate to the wrapped [Scorable] except [minCompetitiveScore], which defaults to a
 * non-propagating property on this wrapper.
 */
public open class FilterScorable(
    delegate: Scorable,
) : Scorable() {
    /** Wrapped [Scorable] instance. */
    protected val `in`: Scorable = delegate

    /** Returns the wrapped [Scorable] instance. */
    public fun getDelegate(): Scorable = `in`

    override fun score(): Float = `in`.score()

    override fun smoothingScore(docId: Int): Float = `in`.smoothingScore(docId)
}

/**
 * [Scorable] wrapper that lazily computes and caches the wrapped scorer's score per collected
 * document, matching Apache Lucene's `org.apache.lucene.search.ScoreCachingWrappingScorer`.
 */
public class ScoreCachingWrappingScorer private constructor(
    private val delegate: Scorable,
) : Scorable() {
    internal var scoreIsCached: Boolean = false
    private var curScore: Float = 0f

    override fun score(): Float {
        if (!scoreIsCached) {
            curScore = delegate.score()
            scoreIsCached = true
        }
        return curScore
    }

    override fun smoothingScore(docId: Int): Float = delegate.smoothingScore(docId)

    override var minCompetitiveScore: Float
        get() = delegate.minCompetitiveScore
        set(value) {
            delegate.minCompetitiveScore = value
        }

    private class ScoreCachingWrappingLeafCollector(
        delegate: LeafCollector,
    ) : FilterLeafCollector(delegate) {
        private var scorer: ScoreCachingWrappingScorer? = null

        override fun setScorer(scorer: Scorable) {
            val wrapped = ScoreCachingWrappingScorer(scorer)
            this.scorer = wrapped
            super.setScorer(wrapped)
        }

        override fun collect(doc: Int) {
            scorer?.scoreIsCached = false
            super.collect(doc)
        }
    }

    public companion object {
        /**
         * Wraps [collector] so scores are computed lazily and cached across repeated `score()`
         * reads on the same document. If [collector] is already wrapped, it is returned directly.
         */
        public fun wrap(collector: LeafCollector): LeafCollector {
            if (collector is ScoreCachingWrappingLeafCollector) {
                return collector
            }
            return ScoreCachingWrappingLeafCollector(collector)
        }
    }
}

/**
 * Counts the total number of matching documents without scoring or retaining hits, matching
 * Apache Lucene's `org.apache.lucene.search.TotalHitCountCollector`.
 */
public class TotalHitCountCollector : SimpleCollector() {
    /** Number of collected documents. */
    public var totalHits: Int = 0
        private set

    override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE_NO_SCORES

    override fun collect(doc: Int) {
        totalHits++
    }
}

/**
 * Wraps another [Collector] and forwards only hits whose `scorer.score() > 0f`, matching Apache
 * Lucene's `org.apache.lucene.search.PositiveScoresOnlyCollector`.
 */
public class PositiveScoresOnlyCollector(
    delegate: Collector,
) : FilterCollector(delegate) {
    override fun scoreMode(): ScoreMode =
        if (delegate.scoreMode().needsScores) delegate.scoreMode() else ScoreMode.COMPLETE

    override fun getLeafCollector(context: LeafReaderContext): LeafCollector {
        val inner = delegate.getLeafCollector(context)
        return object : FilterLeafCollector(inner) {
            private var scorer: Scorable? = null

            override fun setScorer(scorer: Scorable) {
                this.scorer = scorer
                delegate.setScorer(scorer)
            }

            override fun collect(doc: Int) {
                if ((scorer?.score() ?: 0f) > 0f) {
                    delegate.collect(doc)
                }
            }
        }
    }
}

/**
 * Collects the top [numHits] highest-scoring documents, matching Apache Lucene's
 * `org.apache.lucene.search.TopScoreDocCollector`.
 */
public class TopScoreDocCollector(
    /** Maximum number of hits to retain. */
    public val numHits: Int,
    /** Minimum hit count before score-based pruning could apply. */
    public val totalHitsThreshold: Int = Int.MAX_VALUE,
    /** Optional hit cursor from a previous page for `searchAfter` pagination. */
    public val after: ScoreDoc? = null,
) : SimpleCollector() {
    init {
        require(numHits >= 0) { "numHits must be non-negative, got $numHits" }
        require(totalHitsThreshold >= 0) { "totalHitsThreshold must be non-negative, got $totalHitsThreshold" }
    }

    /** Total number of matching documents observed across all leaves. */
    public var totalHits: Int = 0
        private set

    private var earlyTerminated: Boolean = false

    /**
     * Returns whether collection terminated early before visiting every matching document,
     * matching Lucene's `TopFieldCollector.isEarlyTerminated`.
     */
    public fun isEarlyTerminated(): Boolean = earlyTerminated

    private var docBase: Int = 0
    private var scorer: Scorable? = null
    private val collected: ArrayList<ScoreDoc> = ArrayList()

    override fun scoreMode(): ScoreMode =
        if (totalHitsThreshold == Int.MAX_VALUE) ScoreMode.COMPLETE else ScoreMode.TOP_SCORES

    override fun doSetNextReader(context: LeafReaderContext) {
        docBase = context.docBase
    }

    override fun setScorer(scorer: Scorable) {
        this.scorer = scorer
    }

    override fun collect(doc: Int) {
        totalHits++
        val scoreFloat = scorer?.score() ?: 0f
        val globalDoc = docBase + doc
        if (after != null) {
            val afterScore = after.score.toFloat()
            if (scoreFloat > afterScore || (scoreFloat == afterScore && globalDoc <= after.docId)) {
                return
            }
        }
        collected.add(ScoreDoc(globalDoc, scoreFloat))
    }

    /** Returns up to [numHits] top-ranked [TopDocs]. */
    public fun topDocs(): TopDocs = topDocs(0, numHits)

    /** Returns up to [howMany] hits starting at zero-based offset [start]. */
    public fun topDocs(start: Int, howMany: Int = numHits): TopDocs {
        require(start >= 0) { "start must be non-negative, got $start" }
        require(howMany >= 0) { "howMany must be non-negative, got $howMany" }
        val sorted = collected.sortedWith(compareByDescending<ScoreDoc> { it.score.toFloat() }.thenBy { it.docId })
        val boundedNum = minOf(sorted.size, numHits)
        if (start >= boundedNum || howMany == 0) {
            return TopDocs(totalHits = totalHits, scoreDocs = emptyList())
        }
        val end = minOf(boundedNum, start + howMany)
        return TopDocs(totalHits = totalHits, scoreDocs = sorted.subList(start, end).toList())
    }
}

/**
 * Fans collection out to multiple [Collector]s in a single search pass, matching Apache Lucene's
 * `org.apache.lucene.search.MultiCollector`.
 */
public class MultiCollector private constructor(
    private val collectors: List<Collector>,
) : Collector {
    private val cacheScores: Boolean = collectors.count { it.scoreMode().needsScores } >= 2

    /** The wrapped collectors, as Lucene's `MultiCollector.getCollectors`. */
    public fun getCollectors(): List<Collector> = collectors

    override fun scoreMode(): ScoreMode {
        var mode: ScoreMode? = null
        for (c in collectors) {
            val next = c.scoreMode()
            if (mode == null) {
                mode = next
            } else if (mode != next) {
                mode = if (mode.needsScores || next.needsScores) ScoreMode.COMPLETE else ScoreMode.COMPLETE_NO_SCORES
            }
        }
        return mode ?: ScoreMode.COMPLETE_NO_SCORES
    }

    override fun getLeafCollector(context: LeafReaderContext): LeafCollector {
        val active = ArrayList<LeafCollector>(collectors.size)
        for (c in collectors) {
            try {
                active.add(c.getLeafCollector(context))
            } catch (_: CollectionTerminatedException) {
                // This collector skipped the segment; keep remaining collectors active.
            }
        }
        if (active.isEmpty()) throw CollectionTerminatedException()

        return object : LeafCollector {
            private var upstreamScorer: Scorable? = null
            private var cachedScore: Float = 0f
            private var scoreValid: Boolean = false

            private val cachedScorer: Scorable = object : Scorable() {
                override fun score(): Float {
                    if (!scoreValid) {
                        cachedScore = upstreamScorer?.score() ?: 0f
                        scoreValid = true
                    }
                    return cachedScore
                }

                override fun smoothingScore(docId: Int): Float =
                    upstreamScorer?.smoothingScore(docId) ?: 0f
            }

            override fun setScorer(scorer: Scorable) {
                upstreamScorer = scorer
                scoreValid = false
                val targetScorer = if (cacheScores) cachedScorer else scorer
                for (lc in active) lc.setScorer(targetScorer)
            }

            override fun collect(doc: Int) {
                scoreValid = false
                val it = active.iterator()
                while (it.hasNext()) {
                    val lc = it.next()
                    try {
                        lc.collect(doc)
                    } catch (_: CollectionTerminatedException) {
                        lc.finish()
                        it.remove()
                    }
                }
                if (active.isEmpty()) throw CollectionTerminatedException()
            }

            override fun finish() {
                for (lc in active) lc.finish()
            }
        }
    }

    public companion object {
        /**
         * Wraps [collectors], dropping `null` entries, unwrapping when only one remains, and throwing
         * [IllegalArgumentException] when none are non-null.
         */
        public fun wrap(vararg collectors: Collector?): Collector = wrap(collectors.asList())

        /**
         * Wraps [collectors], dropping `null` entries, unwrapping when only one remains, and throwing
         * [IllegalArgumentException] when none are non-null.
         */
        public fun wrap(collectors: Iterable<Collector?>): Collector {
            val nonNull = collectors.filterNotNull()
            require(nonNull.isNotEmpty()) { "At least 1 collector must not be null" }
            return if (nonNull.size == 1) nonNull[0] else MultiCollector(nonNull)
        }
    }
}

/**
 * Caches collected document IDs (and optionally scores) up to a capacity limit so they can later be
 * replayed via [replay], matching Apache Lucene's `org.apache.lucene.search.CachingCollector`.
 */
public class CachingCollector private constructor(
    delegate: Collector,
    private val cacheScores: Boolean,
    private var maxDocsToCache: Int,
) : FilterCollector(delegate) {
    private class LeafCache(
        val context: LeafReaderContext,
        val docs: ArrayList<Int> = ArrayList(),
        val scores: ArrayList<Float>? = null,
    )

    private var cached: Boolean = true
    private var cachedLeaves: ArrayList<LeafCache>? = ArrayList()
    private var cachedCount: Int = 0

    /** Returns `true` if all hits remained within the cache limit and [replay] can run. */
    public fun isCached(): Boolean = cached

    override fun scoreMode(): ScoreMode =
        if (cacheScores && !delegate.scoreMode().needsScores) ScoreMode.COMPLETE else delegate.scoreMode()

    private fun invalidate() {
        cached = false
        maxDocsToCache = -1
        cachedLeaves = null
    }

    override fun getLeafCollector(context: LeafReaderContext): LeafCollector {
        val inner = delegate.getLeafCollector(context)
        if (!cached || maxDocsToCache < 0) {
            if (cached) invalidate()
            return inner
        }
        val leafCache = LeafCache(context, ArrayList(), if (cacheScores) ArrayList() else null)
        cachedLeaves?.add(leafCache)

        return object : FilterLeafCollector(inner) {
            private var scorer: Scorable? = null

            override fun setScorer(scorer: Scorable) {
                this.scorer = scorer
                delegate.setScorer(scorer)
            }

            override fun collect(doc: Int) {
                if (cached) {
                    if (cachedCount >= maxDocsToCache) {
                        invalidate()
                    } else {
                        cachedCount++
                        leafCache.docs.add(doc)
                        if (cacheScores) {
                            leafCache.scores?.add(scorer?.score() ?: 0f)
                        }
                    }
                }
                delegate.collect(doc)
            }
        }
    }

    /**
     * Replays cached documents (and scores, if [cacheScores] was enabled) to [other].
     *
     * @throws IllegalStateException if [isCached] is `false`.
     */
    public fun replay(other: Collector) {
        check(cached) { "cannot replay: cache was cleared because too much RAM was required" }
        val leaves = cachedLeaves.orEmpty()
        var currentScore = 0f
        val scorable = object : Scorable() {
            override fun score(): Float = currentScore
        }
        for (leaf in leaves) {
            val lc = try {
                other.getLeafCollector(leaf.context)
            } catch (_: CollectionTerminatedException) {
                continue
            }
            if (cacheScores) lc.setScorer(scorable)
            try {
                val scores = leaf.scores
                for (i in leaf.docs.indices) {
                    if (scores != null) currentScore = scores[i]
                    lc.collect(leaf.docs[i])
                }
                lc.finish()
            } catch (_: CollectionTerminatedException) {
                lc.finish()
            }
        }
    }

    public companion object {
        /** Creates a standalone [CachingCollector] not wrapping another collector. */
        public fun create(cacheScores: Boolean, maxRAMMB: Double): CachingCollector {
            val noop = object : SimpleCollector() {
                override fun collect(doc: Int) {}
                override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE
            }
            return create(noop, cacheScores, maxRAMMB)
        }

        /** Creates a [CachingCollector] wrapping [other] with a RAM budget of [maxRAMMB] MiB. */
        public fun create(other: Collector, cacheScores: Boolean, maxRAMMB: Double): CachingCollector {
            val bytesPerDoc = if (cacheScores) Int.SIZE_BYTES + Float.SIZE_BYTES else Int.SIZE_BYTES
            val maxDocs = ((maxRAMMB * 1024.0 * 1024.0) / bytesPerDoc).toInt()
            return create(other, cacheScores, maxDocs)
        }

        /** Creates a [CachingCollector] wrapping [other] caching at most [maxDocsToCache] documents. */
        public fun create(other: Collector, cacheScores: Boolean, maxDocsToCache: Int): CachingCollector =
            CachingCollector(other, cacheScores, maxDocsToCache)
    }
}

/**
 * Manages per-search-slice [Collector] creation and final reduction, matching Apache Lucene's
 * `org.apache.lucene.search.CollectorManager`.
 */
public interface CollectorManager<C : Collector, T> {
    /** Creates a new [Collector] instance for collecting a set of leaves. */
    public fun newCollector(): C

    /** Reduces the results collected across [collectors] into the final result [T]. */
    public fun reduce(collectors: Collection<C>): T
}

/**
 * [CollectorManager] creating [TopScoreDocCollector] instances and merging their [TopDocs],
 * matching Apache Lucene's `org.apache.lucene.search.TopScoreDocCollectorManager`.
 */
public class TopScoreDocCollectorManager(
    public val numHits: Int,
    public val after: ScoreDoc? = null,
    public val totalHitsThreshold: Int = 1_000,
) : CollectorManager<TopScoreDocCollector, TopDocs> {
    /** Convenience constructor matching `TopScoreDocCollectorManager(numHits, totalHitsThreshold)`. */
    public constructor(numHits: Int, totalHitsThreshold: Int) : this(numHits, null, totalHitsThreshold)

    override fun newCollector(): TopScoreDocCollector =
        TopScoreDocCollector(numHits = numHits, totalHitsThreshold = totalHitsThreshold, after = after)

    override fun reduce(collectors: Collection<TopScoreDocCollector>): TopDocs =
        TopDocs.merge(numHits, collectors.map { it.topDocs() })
}

/**
 * Collects the top [numHits] documents ordered by a [Sort], populating each hit's [FieldDoc.fields],
 * matching Apache Lucene's `org.apache.lucene.search.TopFieldCollector`.
 */
public class TopFieldCollector(
    /** Sort criteria applied to matching hits. */
    public val sort: Sort,
    /** Maximum number of hits to retain. */
    public val numHits: Int,
    /** Optional hit cursor from a previous page for `searchAfter` pagination. */
    public val after: FieldDoc? = null,
    /** Minimum hit count before dynamic pruning could apply. */
    public val totalHitsThreshold: Int = Int.MAX_VALUE,
) : SimpleCollector() {
    init {
        require(numHits > 0) { "numHits must be > 0, got $numHits" }
        require(totalHitsThreshold >= 0) { "totalHitsThreshold must be >= 0, got $totalHitsThreshold" }
        if (after != null) {
            require(after.fields.size == sort.fields.size) {
                "after.fields has ${after.fields.size} values but sort has ${sort.fields.size}"
            }
        }
    }

    /** Total number of matching documents observed across all leaves. */
    public var totalHits: Int = 0
        private set

    private var earlyTerminated: Boolean = false

    /**
     * Returns whether collection terminated early before visiting every matching document,
     * matching Lucene's `TopFieldCollector.isEarlyTerminated`.
     */
    public fun isEarlyTerminated(): Boolean = earlyTerminated

    private val requiresScores: Boolean = sort.fields.any { sf ->
        val base = sf.unwrapPruning()
        base is SortField.Score || base is SortField.Custom || (base is SortField.Values && base.source.needsScores())
    }

    private var docBase: Int = 0
    private var scorer: Scorable? = null
    private var leafFunctionValues: FunctionEvaluator? = null
    private val numericReaders: HashMap<String, NumericDocValues?> = HashMap()
    private val sortedNumericReaders: HashMap<String, SortedNumericDocValues?> = HashMap()
    private val sortedReaders: HashMap<String, SortedDocValues?> = HashMap()
    private val sortedSetReaders: HashMap<String, SortedSetDocValues?> = HashMap()
    private val binaryReaders: HashMap<String, BinaryDocValues?> = HashMap()
    private val customComparators: HashMap<SortField.Custom, FieldComparator<*>> = HashMap()
    private val customLeafComparators: HashMap<SortField.Custom, LeafFieldComparator> = HashMap()
    private val collected: ArrayList<FieldDoc> = ArrayList()

    override fun scoreMode(): ScoreMode = if (requiresScores) {
        if (totalHitsThreshold == Int.MAX_VALUE) ScoreMode.COMPLETE else ScoreMode.TOP_SCORES
    } else {
        if (totalHitsThreshold == Int.MAX_VALUE) ScoreMode.COMPLETE_NO_SCORES else ScoreMode.TOP_DOCS
    }

    override fun doSetNextReader(context: LeafReaderContext) {
        docBase = context.docBase
        numericReaders.clear()
        sortedNumericReaders.clear()
        sortedReaders.clear()
        sortedSetReaders.clear()
        binaryReaders.clear()
        customLeafComparators.clear()
        var needsFuncValues = false
        for (sf in sort.fields) {
            when (val base = sf.unwrapPruning()) {
                is SortField.Numeric ->
                    numericReaders.getOrPut(base.field) { context.reader.numericDocValues(base.field) }
                is SortField.DoubleField ->
                    numericReaders.getOrPut(base.field) { context.reader.numericDocValues(base.field) }
                is SortField.LatLonDistance ->
                    numericReaders.getOrPut(base.field) { context.reader.numericDocValues(base.field) }
                is SortField.XYDistance, is SortField.SortedNumeric, is SortField.DocValuesKey -> {
                    val field = when (base) {
                        is SortField.XYDistance -> base.field
                        is SortField.SortedNumeric -> base.field
                        is SortField.DocValuesKey -> base.field
                    }
                    sortedNumericReaders.getOrPut(field) { context.reader.sortedNumericDocValues(field) }
                    numericReaders.getOrPut(field) { context.reader.numericDocValues(field) }
                }
                is SortField.SortedSet -> {
                    sortedSetReaders.getOrPut(base.field) { context.reader.sortedSetDocValues(base.field) }
                    sortedReaders.getOrPut(base.field) { context.reader.sortedDocValues(base.field) }
                }
                is SortField.StringField ->
                    sortedReaders.getOrPut(base.field) { context.reader.sortedDocValues(base.field) }
                is SortField.Binary ->
                    binaryReaders.getOrPut(base.field) { context.reader.binaryDocValues(base.field) }
                is SortField.Values -> needsFuncValues = true
                is SortField.ToParentBlockJoin ->
                    throw UnsupportedOperationException(
                        "SortField.ToParentBlockJoin requires IndexSearcher.searchFieldDocs across the full index",
                    )
                is SortField.Custom -> {
                    val comp = customComparators.getOrPut(base) {
                        base.comparatorSource.newComparator(base.field, maxOf(1, numHits), Pruning.NONE, base.reverse)
                    }
                    val leaf = comp.getLeafComparator(context)
                    customLeafComparators[base] = leaf
                    scorer?.let { leaf.setScorer(it) }
                }
                is SortField.Score, is SortField.Doc, is NonPruningSortField -> Unit
            }
        }
        leafFunctionValues = if (needsFuncValues) {
            FunctionEvaluator(listOf(context), BM25Similarity()) { emptyMap() }
        } else {
            null
        }
    }

    override fun setScorer(scorer: Scorable) {
        this.scorer = scorer
        for (leaf in customLeafComparators.values) {
            leaf.setScorer(scorer)
        }
    }

    private fun readNumericLongs(field: String, localDoc: Int): LongArray? {
        val multi = sortedNumericReaders[field]
        if (multi != null) {
            return if (multi.advanceExact(localDoc)) multi.longValues() else null
        }
        val single = numericReaders[field] ?: return null
        return if (single.advanceExact(localDoc)) longArrayOf(single.longValue()) else null
    }

    override fun collect(doc: Int) {
        totalHits++
        val scoreDouble = if (requiresScores || scorer != null) (scorer?.score() ?: 0f).toDouble() else 0.0
        val globalDoc = docBase + doc
        val values = List(sort.fields.size) { idx ->
            extractSortValue(
                sf = sort.fields[idx],
                docId = globalDoc,
                score = scoreDouble,
                numericLookup = { field, _ ->
                    val ndv = numericReaders[field]
                    if (ndv != null && ndv.advanceExact(doc)) ndv.longValue() else null
                },
                stringLookup = { field, _ ->
                    val sdv = sortedReaders[field]
                    if (sdv != null && sdv.advanceExact(doc)) sdv.stringValue() else null
                },
                valueLookup = { sf, dId ->
                    val fv = leafFunctionValues
                    if (fv == null) {
                        null
                    } else {
                        fv.values(sf.source, listOf(dId), mapOf(dId to scoreDouble))[dId]
                    }
                },
                xyLookup = { sf, _ ->
                    xyDistanceSortKey(readNumericLongs(sf.field, doc), sf.x, sf.y)
                },
                selectedLookup = { sf, _ ->
                    when (val base = sf.unwrapPruning()) {
                        is SortField.DocValuesKey ->
                            readNumericLongs(base.field, doc)?.takeIf { it.isNotEmpty() }?.let { base.key(it) }
                        is SortField.SortedNumeric ->
                            readNumericLongs(base.field, doc)?.takeIf { it.isNotEmpty() }?.let { selectNumeric(it, base) }
                        is SortField.SortedSet -> {
                            val multi = sortedSetReaders[base.field]
                            val strings = when {
                                multi != null -> if (multi.advanceExact(doc)) multi.stringValues() else null
                                else -> {
                                    val single = sortedReaders[base.field]
                                    if (single != null && single.advanceExact(doc)) listOf(single.stringValue()) else null
                                }
                            }
                            if (strings.isNullOrEmpty()) {
                                null
                            } else {
                                when (base.selector) {
                                    SortedSetSelector.Min -> strings.first()
                                    SortedSetSelector.Max -> strings.last()
                                    SortedSetSelector.MiddleMin -> strings[(strings.size - 1) / 2]
                                    SortedSetSelector.MiddleMax -> strings[strings.size / 2]
                                }
                            }
                        }
                        is SortField.Custom -> {
                            val comp = customComparators[base]
                            val leaf = customLeafComparators[base]
                            if (comp != null && leaf != null) {
                                leaf.copy(0, doc)
                                comp.value(0)
                            } else {
                                null
                            }
                        }
                        else -> null
                    }
                },
                binaryLookup = { field, _ ->
                    val bdv = binaryReaders[field]
                    if (bdv != null && bdv.advanceExact(doc)) bdv.binaryValue().copyOf() else null
                },
            )
        }
        val candidate = FieldDoc(docId = globalDoc, score = scoreDouble.toFloat(), fields = values)
        if (after != null && compareFieldDocs(sort, candidate, after) <= 0) {
            return
        }
        collected.add(candidate)
    }

    /** Returns up to [numHits] top-ranked [TopFieldDocs]. */
    public fun topDocs(): TopFieldDocs = topDocs(0, numHits)

    /** Returns up to [howMany] [FieldDoc] hits starting at zero-based offset [start]. */
    public fun topDocs(start: Int, howMany: Int = numHits): TopFieldDocs {
        require(start >= 0) { "start must be non-negative, got $start" }
        require(howMany >= 0) { "howMany must be non-negative, got $howMany" }
        val sorted = collected.sortedWith { a, b -> compareFieldDocs(sort, a, b) }
        val boundedNum = minOf(sorted.size, numHits)
        if (start >= boundedNum || howMany == 0) {
            return TopFieldDocs(totalHits = totalHits, fieldDocs = emptyList(), fields = sort.fields)
        }
        val end = minOf(boundedNum, start + howMany)
        return TopFieldDocs(
            totalHits = totalHits,
            fieldDocs = sorted.subList(start, end).toList(),
            fields = sort.fields,
        )
    }

    public companion object {
        /**
         * Populates relevance scores on [topDocs] by evaluating [query] through [searcher],
         * updating elements in-place and returning [topDocs], matching Lucene's
         * `TopFieldCollector.populateScores`.
         */
        public fun populateScores(
            topDocs: Array<ScoreDoc>,
            searcher: IndexSearcher,
            query: Query,
        ): Array<ScoreDoc> {
            if (topDocs.isEmpty()) return topDocs
            val order = topDocs.indices.sortedBy { topDocs[it].docId }
            val weight = searcher.createWeight(searcher.rewrite(query), ScoreMode.COMPLETE, 1f)
            val contexts = searcher.reader.leaves()
            var currentContext: LeafReaderContext? = null
            var currentScorer: Scorer? = null
            for (origIdx in order) {
                val sd = topDocs[origIdx]
                if (currentContext == null || sd.docId >= currentContext.docBase + currentContext.reader.maxDoc) {
                    require(sd.docId in 0 until searcher.reader.maxDoc) {
                        "Doc id ${sd.docId} out of bounds for maxDoc=${searcher.reader.maxDoc}"
                    }
                    val leafIdx = ReaderUtil.subIndex(sd.docId, contexts)
                    currentContext = contexts[leafIdx]
                    val supplier = weight.scorerSupplier(currentContext)
                        ?: throw IllegalArgumentException("Doc id ${sd.docId} doesn't match the query")
                    currentScorer = supplier.get(1L)
                }
                val leafDoc = sd.docId - currentContext.docBase
                require(leafDoc >= 0) { "Doc id ${sd.docId} out of order" }
                val advanced = currentScorer!!.iterator().advance(leafDoc)
                if (advanced != leafDoc) {
                    throw IllegalArgumentException("Doc id ${sd.docId} doesn't match the query")
                }
                topDocs[origIdx] = sd.copy(score = currentScorer.score())
            }
            return topDocs
        }

        /**
         * Returns a copy of [fieldDocs] with each hit's relevance score computed for [query] using
         * [searcher], matching Lucene's `TopFieldCollector.populateScores`.
         */
        public fun populateScores(
            fieldDocs: List<FieldDoc>,
            searcher: IndexSearcher,
            query: Query,
        ): List<FieldDoc> {
            if (fieldDocs.isEmpty()) return fieldDocs
            val arr = Array(fieldDocs.size) { i ->
                val fd = fieldDocs[i]
                ScoreDoc(fd.docId, fd.score, fd.shardIndex)
            }
            populateScores(arr, searcher, query)
            return List(fieldDocs.size) { i -> fieldDocs[i].copy(score = arr[i].score) }
        }
    }
}

/**
 * [CollectorManager] creating [TopFieldCollector] instances and merging their [TopFieldDocs],
 * matching Apache Lucene's `org.apache.lucene.search.TopFieldCollectorManager`.
 */
public class TopFieldCollectorManager(
    /** Sort criteria applied to matching hits. */
    public val sort: Sort,
    /** Maximum number of hits to retain. */
    public val numHits: Int,
    /** Optional hit cursor from a previous page for `searchAfter` pagination. */
    public val after: FieldDoc? = null,
    /** Minimum hit count before dynamic pruning could apply. */
    public val totalHitsThreshold: Int = 1_000,
) : CollectorManager<TopFieldCollector, TopFieldDocs> {
    /** Convenience constructor matching `TopFieldCollectorManager(sort, numHits, totalHitsThreshold)`. */
    public constructor(sort: Sort, numHits: Int, totalHitsThreshold: Int) : this(sort, numHits, null, totalHitsThreshold)

    init {
        require(numHits > 0) { "numHits must be > 0, got $numHits" }
        require(totalHitsThreshold >= 0) { "totalHitsThreshold must be >= 0, got $totalHitsThreshold" }
        if (after != null) {
            require(after.fields.size == sort.fields.size) {
                "after.fields has ${after.fields.size} values but sort has ${sort.fields.size}"
            }
        }
    }

    override fun newCollector(): TopFieldCollector =
        TopFieldCollector(sort = sort, numHits = numHits, after = after, totalHitsThreshold = totalHitsThreshold)

    override fun reduce(collectors: Collection<TopFieldCollector>): TopFieldDocs {
        if (collectors.isEmpty()) {
            return TopFieldDocs(totalHits = 0, fieldDocs = emptyList(), fields = sort.fields)
        }
        if (collectors.size == 1) {
            return collectors.single().topDocs()
        }
        return TopDocs.merge(sort, numHits, collectors.map { it.topDocs() })
    }
}

/**
 * [CollectorManager] counting total matching documents, matching Apache Lucene's
 * `org.apache.lucene.search.TotalHitCountCollectorManager`.
 */
public class TotalHitCountCollectorManager : CollectorManager<TotalHitCountCollector, Int> {
    override fun newCollector(): TotalHitCountCollector = TotalHitCountCollector()

    override fun reduce(collectors: Collection<TotalHitCountCollector>): Int =
        collectors.sumOf { it.totalHits }
}

/**
 * Combines multiple [CollectorManager]s into a single search pass returning each manager's reduced
 * result in order, matching Apache Lucene's `org.apache.lucene.search.MultiCollectorManager`.
 */
public class MultiCollectorManager(
    public val managers: List<CollectorManager<out Collector, *>>,
) : CollectorManager<Collector, List<Any?>> {
    /** Creates a [MultiCollectorManager] from vararg [managers]. */
    public constructor(vararg managers: CollectorManager<out Collector, *>) : this(managers.toList())

    init {
        require(managers.isNotEmpty()) { "At least 1 CollectorManager must be provided" }
    }

    internal class ManagedMultiCollector(
        val children: List<Collector>,
    ) : FilterCollector(MultiCollector.wrap(children))

    override fun newCollector(): Collector {
        val created = managers.map { it.newCollector() }
        return ManagedMultiCollector(created)
    }

    @Suppress("UNCHECKED_CAST")
    override fun reduce(collectors: Collection<Collector>): List<Any?> {
        val managed = collectors.map {
            it as? ManagedMultiCollector
                ?: throw IllegalArgumentException("Expected collector created by MultiCollectorManager.newCollector()")
        }
        return managers.mapIndexed { i, manager ->
            val slice = managed.map { it.children[i] }
            (manager as CollectorManager<Collector, Any?>).reduce(slice)
        }
    }
}

/**
 * [CollectorManager] producing a standalone [CachingCollector], matching Apache Lucene's
 * `org.apache.lucene.search.CachingCollectorManager`.
 */
public class CachingCollectorManager(
    private val cacheScores: Boolean,
    private val maxDocsToCache: Int,
) : CollectorManager<CachingCollector, CachingCollector> {
    /** Creates a [CachingCollectorManager] using a MiB budget. */
    public constructor(cacheScores: Boolean, maxRAMMB: Double) : this(
        cacheScores = cacheScores,
        maxDocsToCache = ((maxRAMMB * 1024.0 * 1024.0) / (if (cacheScores) Int.SIZE_BYTES + Float.SIZE_BYTES else Int.SIZE_BYTES)).toInt(),
    )

    override fun newCollector(): CachingCollector {
        val noop = object : SimpleCollector() {
            override fun collect(doc: Int) {}
            override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE
        }
        return CachingCollector.create(noop, cacheScores, maxDocsToCache)
    }

    override fun reduce(collectors: Collection<CachingCollector>): CachingCollector {
        require(collectors.size == 1) { "CachingCollectorManager expects exactly 1 collector, got ${collectors.size}" }
        return collectors.single()
    }
}

/**
 * Collects per-segment matching document IDs (and optionally float scores when [keepScores] is
 * `true`) for downstream facet counting, matching Apache Lucene's `org.apache.lucene.facet.FacetsCollector`.
 */
public class FacetsCollector(
    /** Whether hit scores should also be recorded in [MatchingDocs.scores]. */
    public val keepScores: Boolean = false,
) : SimpleCollector() {
    /** Matching segment-local document IDs (and optional scores) collected for one leaf segment. */
    public class MatchingDocs(
        public val context: LeafReaderContext,
        docs: IntArray,
        public val totalHits: Int,
        scores: FloatArray? = null,
    ) {
        /** Segment-local matching document IDs in collection order. */
        public val docs: IntArray = docs.copyOf()

        /** Per-match float scores parallel to [docs], or `null` when [keepScores] was `false`. */
        public val scores: FloatArray? = scores?.copyOf()

        /** Bitset of segment-local matching doc IDs, matching Lucene's `MatchingDocs.bits`. */
        public val bits: FixedBitSet = FixedBitSet(context.reader.maxDoc).also { bs ->
            for (d in this.docs) {
                if (d in 0 until bs.length) bs.set(d)
            }
        }
    }

    private class PendingLeaf(
        val context: LeafReaderContext,
        val docs: ArrayList<Int> = ArrayList(),
        val scores: ArrayList<Float>? = null,
    )

    private val finalized: ArrayList<MatchingDocs> = ArrayList()
    private var currentLeaf: PendingLeaf? = null
    private var scorer: Scorable? = null

    /** Total number of matching documents collected across all leaves. */
    public var totalHits: Int = 0
        private set

    override fun scoreMode(): ScoreMode =
        if (keepScores) ScoreMode.COMPLETE else ScoreMode.COMPLETE_NO_SCORES

    override fun doSetNextReader(context: LeafReaderContext) {
        commitCurrentLeaf()
        currentLeaf = PendingLeaf(context, ArrayList(), if (keepScores) ArrayList() else null)
    }

    override fun setScorer(scorer: Scorable) {
        this.scorer = scorer
    }

    override fun collect(doc: Int) {
        val leaf = checkNotNull(currentLeaf) { "collect() called before getLeafCollector()" }
        totalHits++
        leaf.docs.add(doc)
        if (keepScores) {
            leaf.scores?.add(scorer?.score() ?: 0f)
        }
    }

    override fun finish() {
        commitCurrentLeaf()
    }

    private fun commitCurrentLeaf() {
        val leaf = currentLeaf ?: return
        currentLeaf = null
        if (leaf.docs.isNotEmpty()) {
            finalized.add(
                MatchingDocs(
                    context = leaf.context,
                    docs = leaf.docs.toIntArray(),
                    totalHits = leaf.docs.size,
                    scores = leaf.scores?.toFloatArray(),
                ),
            )
        }
    }

    internal fun mergeFrom(other: FacetsCollector) {
        other.commitCurrentLeaf()
        finalized.addAll(other.finalized)
        totalHits += other.totalHits
    }

    /** Returns all non-empty per-leaf [MatchingDocs] recorded during collection. */
    public fun getMatchingDocs(): List<MatchingDocs> {
        commitCurrentLeaf()
        return finalized.toList()
    }
}

/**
 * [CollectorManager] creating and reducing [FacetsCollector] instances, matching Apache Lucene's
 * `org.apache.lucene.facet.FacetsCollectorManager`.
 */
public class FacetsCollectorManager(
    /** Whether hit scores should be retained in [FacetsCollector.MatchingDocs]. */
    public val keepScores: Boolean = false,
) : CollectorManager<FacetsCollector, FacetsCollector> {
    /**
     * Combined top-hits and facet-collection result returned by [search] and [searchAfter],
     * matching Apache Lucene's `FacetsCollectorManager.FacetsResult`.
     */
    public data class FacetsResult(
        public val topDocs: TopDocs,
        public val facetsCollector: FacetsCollector,
    )

    override fun newCollector(): FacetsCollector = FacetsCollector(keepScores)

    override fun reduce(collectors: Collection<FacetsCollector>): FacetsCollector {
        if (collectors.size == 1) return collectors.single()
        val merged = FacetsCollector(keepScores)
        for (c in collectors) merged.mergeFrom(c)
        return merged
    }

    public companion object {
        /** Runs [q] for top [n] hits while populating a [FacetsCollector] via [fcm]. */
        public fun search(
            searcher: IndexSearcher,
            q: Query,
            n: Int,
            fcm: FacetsCollectorManager = FacetsCollectorManager(),
        ): FacetsResult = doSearch(searcher, null, q, n, null, false, fcm)

        /** Runs [q] for top [n] sorted hits while populating a [FacetsCollector] via [fcm]. */
        public fun search(
            searcher: IndexSearcher,
            q: Query,
            n: Int,
            sort: Sort,
            fcm: FacetsCollectorManager = FacetsCollectorManager(),
        ): FacetsResult = doSearch(searcher, null, q, n, sort, false, fcm)

        /** Runs [q] for top [n] sorted hits (with optional doc scores) while populating facets via [fcm]. */
        public fun search(
            searcher: IndexSearcher,
            q: Query,
            n: Int,
            sort: Sort,
            doDocScores: Boolean,
            fcm: FacetsCollectorManager = FacetsCollectorManager(),
        ): FacetsResult = doSearch(searcher, null, q, n, sort, doDocScores, fcm)

        /** Runs paginated [q] after [after] for top [n] hits while populating facets via [fcm]. */
        public fun searchAfter(
            searcher: IndexSearcher,
            after: ScoreDoc?,
            q: Query,
            n: Int,
            fcm: FacetsCollectorManager = FacetsCollectorManager(),
        ): FacetsResult = doSearch(searcher, after, q, n, null, false, fcm)

        /** Runs paginated [q] after [after] for top [n] sorted hits while populating facets via [fcm]. */
        public fun searchAfter(
            searcher: IndexSearcher,
            after: ScoreDoc?,
            q: Query,
            n: Int,
            sort: Sort,
            fcm: FacetsCollectorManager = FacetsCollectorManager(),
        ): FacetsResult = doSearch(searcher, after, q, n, sort, false, fcm)

        /** Runs paginated sorted [q] after [after] (with optional doc scores) while populating facets via [fcm]. */
        public fun searchAfter(
            searcher: IndexSearcher,
            after: ScoreDoc?,
            q: Query,
            n: Int,
            sort: Sort,
            doDocScores: Boolean,
            fcm: FacetsCollectorManager = FacetsCollectorManager(),
        ): FacetsResult = doSearch(searcher, after, q, n, sort, doDocScores, fcm)

        private fun doSearch(
            searcher: IndexSearcher,
            after: ScoreDoc?,
            q: Query,
            n: Int,
            sort: Sort?,
            doDocScores: Boolean,
            fcm: FacetsCollectorManager,
        ): FacetsResult {
            require(n >= 0) { "n must be non-negative (got: $n)" }
            val fc = searcher.search(q, fcm)
            val topDocs = if (n == 0) {
                TopDocs(fc.totalHits, emptyList())
            } else if (sort != null) {
                val raw = if (after == null) searcher.search(q, n, sort) else searcher.searchAfter(after, q, n, sort)
                if (!doDocScores && !sort.needsScores()) {
                    TopDocs(raw.totalHits, raw.scoreDocs.map { ScoreDoc(it.docId, Float.NaN) })
                } else {
                    raw
                }
            } else {
                if (after == null) searcher.search(q, n) else searcher.searchAfter(after, q, n)
            }
            return FacetsResult(topDocs, fc)
        }
    }
}
