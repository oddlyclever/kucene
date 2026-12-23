package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.LeafReader

/**
 * Policy deciding which filter [Query] instances should be cached, matching Apache Lucene's
 * `org.apache.lucene.search.QueryCachingPolicy`.
 */
public interface QueryCachingPolicy {
    /** Records one evaluation of [query]. */
    public fun onUse(query: Query)

    /** Returns `true` when [query] is eligible to be cached. */
    public fun shouldCache(query: Query): Boolean

    public companion object {
        /** Policy that caches every query on first use. */
        public val ALWAYS_CACHE: QueryCachingPolicy = object : QueryCachingPolicy {
            override fun onUse(query: Query) {}
            override fun shouldCache(query: Query): Boolean = true
        }
    }
}

/**
 * Tracks recent filter usage statistics in a bounded ring buffer to cache frequently used or
 * expensive queries, matching Apache Lucene's `org.apache.lucene.search.UsageTrackingQueryCachingPolicy`.
 */
public open class UsageTrackingQueryCachingPolicy(
    /** Number of recent query hashes remembered in the ring buffer. */
    public val historySize: Int = 256,
) : QueryCachingPolicy {
    init {
        require(historySize >= 1) { "historySize must be at least 1, got $historySize" }
    }

    private val ringBuffer: IntArray = IntArray(historySize) { SENTINEL }
    private var nextIndex: Int = 0

    private fun isCostly(query: Query): Boolean = when (query) {
        is PrefixQuery,
        is WildcardQuery,
        is RegexpQuery,
        is AutomatonQuery,
        is FuzzyQuery,
        is TermRangeQuery,
        is MultiTermScoringQuery,
        is TermInSetQuery,
        is LongRangeQuery,
        is DoubleRangeQuery,
        is LongMultiRangeQuery,
        is DoubleMultiRangeQuery,
        is PointInSetQuery,
        is PointPredicateQuery,
        is RangeFieldQuery,
        is LatLonQuery,
        is XYPointQuery,
        is LatLonShapeQuery,
        is XYShapeQuery -> true
        else -> false
    }

    private fun shouldNeverCache(query: Query): Boolean = when (query) {
        is TermQuery,
        is FieldExistsQuery,
        is MatchAllDocsQuery,
        is MatchNoDocsQuery -> true
        is BooleanQuery -> query.clauses.isEmpty()
        is DisjunctionMaxQuery -> query.disjuncts.isEmpty()
        else -> false
    }

    /**
     * Minimum number of appearances in the history buffer before [query] is cached (`2` for costly
     * queries, `4` for boolean/disjunction-max queries, `5` otherwise).
     */
    protected open fun minFrequencyToCache(query: Query): Int {
        if (isCostly(query)) return 2
        var minFrequency = 5
        if (query is BooleanQuery || query is DisjunctionMaxQuery) {
            minFrequency--
        }
        return minFrequency
    }

    override fun onUse(query: Query) {
        require(query !is BoostQuery) { "BoostQuery should be unwrapped before onUse" }
        require(query !is ConstantScoreQuery) { "ConstantScoreQuery should be unwrapped before onUse" }
        if (shouldNeverCache(query)) return
        ringBuffer[nextIndex] = query.hashCode()
        nextIndex = (nextIndex + 1) % ringBuffer.size
    }

    override fun shouldCache(query: Query): Boolean {
        if (shouldNeverCache(query)) return false
        val target = query.hashCode()
        val threshold = minFrequencyToCache(query)
        var count = 0
        for (entry in ringBuffer) {
            if (entry == target) {
                count++
                if (count >= threshold) return true
            }
        }
        return false
    }

    private companion object {
        private const val SENTINEL: Int = Int.MIN_VALUE
    }
}

/**
 * Least-recently-used per-segment filter doc-ID cache bounded by entry count [maxSize] and byte
 * budget [maxRamBytesUsed], matching Apache Lucene's `org.apache.lucene.search.LRUQueryCache`.
 */
public class LRUQueryCache(
    /** Maximum number of distinct queries held concurrently. */
    public val maxSize: Int,
    /** Approximate RAM ceiling in bytes across cached doc-ID arrays. */
    public val maxRamBytesUsed: Long,
) : QueryCache {
    init {
        require(maxSize >= 0) { "maxSize must be non-negative, got $maxSize" }
        require(maxRamBytesUsed >= 0L) { "maxRamBytesUsed must be non-negative, got $maxRamBytesUsed" }
    }

    private class CachedEntry(
        val docs: IntArray,
        val bytes: Long,
    )

    private val cache: LinkedHashMap<Query, MutableMap<LeafReader, CachedEntry>> = LinkedHashMap()

    private var skipCacheFactor: Float = DEFAULT_SKIP_CACHE_FACTOR

    /**
     * Returns the relative cost threshold above which expensive clauses skip caching, matching
     * Lucene's `LRUQueryCache.getSkipCacheFactor`.
     */
    public fun getSkipCacheFactor(): Float = skipCacheFactor

    /**
     * Updates the skip-cache cost multiplier (`>= 1.0f` and finite), matching Lucene's
     * `LRUQueryCache.setSkipCacheFactor`.
     */
    public fun setSkipCacheFactor(skipCacheFactor: Float) {
        require(skipCacheFactor.isFinite() && skipCacheFactor >= 1.0f) {
            "skipCacheFactor must be >= 1.0f, got $skipCacheFactor"
        }
        this.skipCacheFactor = skipCacheFactor
    }

    /** Estimated RAM bytes currently used by cached doc-ID arrays. */
    public var ramBytesUsed: Long = 0L
        private set

    /** Total number of cache hits. */
    public var hitCount: Long = 0L
        private set

    /** Total number of cache misses. */
    public var missCount: Long = 0L
        private set

    /** Cumulative count of segment-level cache insertions. */
    public var cacheCount: Long = 0L
        private set

    /** Current number of segment-level entries stored in the cache. */
    public var cacheSize: Long = 0L
        private set

    /** Total number of evicted segment-level entries. */
    public var evictionCount: Long = 0L
        private set

    /** Total number of lookups ([hitCount] + [missCount]). */
    public val totalCount: Long
        get() = hitCount + missCount

    /** Looks up cached sorted doc IDs for [query] on [leaf], updating LRU order and hit/miss counters. */
    public fun get(query: Query, leaf: LeafReader): IntArray? {
        val leafMap = cache.remove(query)
        if (leafMap == null) {
            missCount++
            return null
        }
        // Re-insert at tail to preserve LRU recency.
        cache[query] = leafMap
        val entry = leafMap[leaf]
        return if (entry == null) {
            missCount++
            null
        } else {
            hitCount++
            entry.docs.copyOf()
        }
    }

    /** Inserts [docIds] for [query] on [leaf] if absent, evicting oldest entries until budgets hold. */
    public fun putIfAbsent(query: Query, leaf: LeafReader, docIds: IntArray) {
        if (maxSize == 0) return
        val bytes = docIds.size.toLong() * Int.SIZE_BYTES + 64L
        if (bytes > maxRamBytesUsed) return
        val existingMap = cache.remove(query) ?: LinkedHashMap()
        if (leaf !in existingMap) {
            existingMap[leaf] = CachedEntry(docIds.copyOf(), bytes)
            ramBytesUsed += bytes
            cacheCount++
            cacheSize++
        }
        cache[query] = existingMap
        evictIfNeeded()
    }

    /**
     * Records usage on [policy], returns cached doc IDs on hit, or computes via [compute] on miss
     * and caches the result when [policy.shouldCache] returns `true`.
     */
    public fun getOrCache(
        query: Query,
        leaf: LeafReader,
        policy: QueryCachingPolicy,
        compute: () -> IntArray,
    ): IntArray {
        policy.onUse(query)
        get(query, leaf)?.let { return it }
        val computed = compute()
        if (policy.shouldCache(query)) {
            putIfAbsent(query, leaf, computed)
        }
        return computed
    }

    private fun evictIfNeeded() {
        val it = cache.entries.iterator()
        while (it.hasNext() && (cache.size > maxSize || ramBytesUsed > maxRamBytesUsed)) {
            val (_, leafMap) = it.next()
            it.remove()
            for (entry in leafMap.values) {
                ramBytesUsed -= entry.bytes
                cacheSize--
                evictionCount++
            }
        }
    }

    /** Removes all cached entries for [query]. */
    public fun clearQuery(query: Query) {
        val removed = cache.remove(query) ?: return
        for (entry in removed.values) {
            ramBytesUsed -= entry.bytes
            cacheSize--
        }
    }

    /** Removes all cached entries associated with [leaf]. */
    public fun clearCoreCacheKey(leaf: LeafReader) {
        val it = cache.entries.iterator()
        while (it.hasNext()) {
            val (_, leafMap) = it.next()
            val removed = leafMap.remove(leaf)
            if (removed != null) {
                ramBytesUsed -= removed.bytes
                cacheSize--
            }
            if (leafMap.isEmpty()) it.remove()
        }
    }

    /** Clears all cached entries while leaving hit/miss history counters intact. */
    public fun clear() {
        cache.clear()
        ramBytesUsed = 0L
        cacheSize = 0L
    }

    override fun doCache(weight: Weight, policy: QueryCachingPolicy): Weight {
        policy.onUse(weight.getQuery())
        if (!policy.shouldCache(weight.getQuery())) {
            return weight
        }
        return object : FilterWeight(weight) {
            override fun scorerSupplier(context: com.oddlyclever.kucene.store.index.LeafReaderContext): ScorerSupplier? {
                val cached = get(weight.getQuery(), context.reader)
                if (cached != null) {
                    val it = IntArrayDocIdSetIterator(cached)
                    return ConstantScoreScorerSupplier.fromIterator(it, 1.0f, ScoreMode.COMPLETE_NO_SCORES, context.reader.maxDoc)
                }
                val upstream = delegate.scorerSupplier(context) ?: return null
                return object : ScorerSupplier() {
                    override fun get(leadCost: Long): Scorer {
                        val s = upstream.get(leadCost)
                        val it = s.iterator()
                        val docs = ArrayList<Int>()
                        while (true) {
                            val d = it.nextDoc()
                            if (d == com.oddlyclever.kucene.store.index.DocIdSetIterator.NO_MORE_DOCS) break
                            docs.add(d)
                        }
                        val arr = docs.toIntArray()
                        putIfAbsent(weight.getQuery(), context.reader, arr)
                        val replayed = IntArrayDocIdSetIterator(arr)
                        return ConstantScoreScorer(1.0f, ScoreMode.COMPLETE_NO_SCORES, replayed)
                    }

                    override fun cost(): Long = upstream.cost()
                }
            }
        }
    }

    public companion object {
        /** Default relative cost factor (`10f`) beyond which clauses are not cached. */
        public const val DEFAULT_SKIP_CACHE_FACTOR: Float = 10f
    }
}
