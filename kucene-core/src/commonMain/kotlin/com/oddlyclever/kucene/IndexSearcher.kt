package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.math.ln
import kotlin.math.pow

/**
 * Evaluates Kucene [Query] trees against any [IndexReader] (whether backed by [InMemoryIndex.asReader], an
 * Apache Lucene codec, or Kucene's native segment format).
 *
 * Scoring is BM25 with [k1] and [b] unless a [similarity] is given, like Lucene's
 * `IndexSearcher.setSimilarity`: term, phrase, multi-phrase, fuzzy, span and combined-field queries then score
 * with it, and Block-Max WAND pruning (which relies on BM25's score bounds) is not used. A [BM25Similarity]
 * replaces [k1] and [b] with its own.
 */
public class IndexSearcher(
    public val reader: IndexReader,
    k1: Double = 1.2,
    b: Double = 0.75,
    similarity: Similarity? = null,
) {
    /**
     * Thrown when a query has more clauses than [maxClauseCount], like Lucene's
     * `IndexSearcher.TooManyClauses`.
     */
    public open class TooManyClauses(message: String = "maxClauseCount is set to $maxClauseCount") : RuntimeException(message) {
        /** The value of [maxClauseCount] when this exception was created. */
        public val maxClauseCount: Int = IndexSearcher.maxClauseCount
    }

    /**
     * Thrown when a query and its nested queries together have more leaf clauses than
     * [maxClauseCount], like Lucene's `IndexSearcher.TooManyNestedClauses`.
     */
    public class TooManyNestedClauses :
        TooManyClauses("Query contains too many nested clauses; maxClauseCount is set to $maxClauseCount")

    public companion object {
        /**
         * The most clauses a query may have, like Lucene's `IndexSearcher.setMaxClauseCount`; 1024 by
         * default. A [BooleanQuery] with more clauses throws [TooManyClauses] when built, and searching a
         * query whose nested leaf clauses exceed it throws [TooManyNestedClauses]. Global, as in Lucene.
         */
        public var maxClauseCount: Int = 1024
            set(value) {
                require(value >= 1) { "maxClauseCount must be >= 1" }
                field = value
            }
    }

    /** Whether [q] has only `Should` clauses and needs at most one of them, like Lucene's `isPureDisjunction`. */
    private fun isPureDisjunction(q: BooleanQuery): Boolean =
        q.minimumNumberShouldMatch <= 1 && q.clauses.all { it.occur == Occur.Should }

    /** Clauses a boolean query has once Lucene's rewrite inlines its nested pure disjunctions. */
    private fun flattenedSize(q: BooleanQuery): Int {
        if (q.minimumNumberShouldMatch > 1) return q.clauses.size
        return q.clauses.sumOf { c ->
            val inner = c.query
            if (c.occur == Occur.Should && inner is BooleanQuery && isPureDisjunction(inner)) flattenedSize(inner) else 1
        }
    }

    /**
     * Lucene's `BooleanQuery.rewrite` inlines nested pure disjunctions through a builder, which throws
     * [TooManyClauses] once the flattened query passes [maxClauseCount]; this applies that check to
     * every boolean query in [query].
     */
    private fun checkFlattenedDisjunctions(query: Query) {
        when (query) {
            is BooleanQuery -> {
                query.clauses.forEach { checkFlattenedDisjunctions(it.query) }
                if (flattenedSize(query) > maxClauseCount) throw TooManyClauses()
            }
            is BoostQuery -> checkFlattenedDisjunctions(query.query)
            is ConstantScoreQuery -> checkFlattenedDisjunctions(query.query)
            is DisjunctionMaxQuery -> query.disjuncts.forEach(::checkFlattenedDisjunctions)
            else -> Unit
        }
    }

    /**
     * Counts [query]'s leaf clauses the way Lucene's clause-count visitor does — a term, phrase, synonym
     * or multi-term query is one clause, a multi-phrase query one per position, and duplicate `Filter`
     * and `MustNot` clauses once — and throws [TooManyNestedClauses] past [maxClauseCount]. Any other query
     * is walked with its own [Query.visit], where each reported leaf or term group counts once.
     */
    private fun checkClauseCount(query: Query) {
        checkFlattenedDisjunctions(query)
        var numClauses = 0
        fun leaf() {
            if (numClauses > maxClauseCount) throw TooManyNestedClauses()
            numClauses++
        }
        // Any other query reports its own leaves through Query.visit, each call counting once, as in Lucene.
        val counter = object : QueryVisitor() {
            override fun consumeTerms(query: Query, vararg terms: QueryTerm) = leaf()

            override fun visitLeaf(query: Query) = leaf()

            override fun getSubVisitor(occur: Occur, parent: Query): QueryVisitor = this
        }
        fun visit(q: Query) {
            when (q) {
                is BooleanQuery -> {
                    for (occur in listOf(Occur.Must, Occur.Should, Occur.MustNot, Occur.Filter)) {
                        val group = q.clauses.filter { it.occur == occur }.map { it.query }
                        val distinct = if (occur == Occur.MustNot || occur == Occur.Filter) group.distinct() else group
                        distinct.forEach(::visit)
                    }
                }
                is BoostQuery -> visit(q.query)
                is ConstantScoreQuery -> visit(q.query)
                is DisjunctionMaxQuery -> q.disjuncts.forEach(::visit)
                is MultiPhraseQuery -> repeat(q.termArrays.size) { leaf() }
                else -> q.visit(counter)
            }
        }
        visit(query)
    }

    private val k1: Double = (similarity as? BM25Similarity)?.k1?.toDouble() ?: k1
    private val b: Double = (similarity as? BM25Similarity)?.b?.toDouble() ?: b

    /** The similarity in use; BM25 with the searcher's `k1` and `b` unless another was given. */
    public val similarity: Similarity = similarity ?: BM25Similarity(k1.toFloat(), b.toFloat())

    /** The non-BM25 similarity to score with, or null for the BM25 code paths. */
    private val generic: Similarity? = similarity?.takeIf { it !is BM25Similarity }

    internal val leaves: List<LeafReaderContext> = reader.leaves()

    internal val functionValues: FunctionEvaluator = FunctionEvaluator(leaves, this.similarity, this) { scoreQuery(it) }

    /** Optional timeout checked during search execution (`setTimeout` equivalent). */
    public var timeout: QueryTimeout? = null

    private var lastTimedOut: Boolean = false

    /** Returns `true` if the most recent search terminated early due to [timeout]. */
    public fun timedOut(): Boolean = lastTimedOut

    /** Optional filter query cache used for non-scoring [Collector] searches and [count]. */
    public var queryCache: LRUQueryCache? = null

    /** Policy governing which queries are admitted to [queryCache]. */
    public var queryCachingPolicy: QueryCachingPolicy = UsageTrackingQueryCachingPolicy()

    private fun unwrapForCache(query: Query): Query {
        var q = query
        while (true) {
            q = when (q) {
                is BoostQuery -> q.query
                is ConstantScoreQuery -> q.query
                else -> return q
            }
        }
    }

    /** Returns the stored [Document] for global [docId]. */
    public fun storedDocument(docId: Int): Document {
        val storedDoc = reader.storedFields().document(docId)
        val fields = storedDoc.fields.mapNotNull { entry ->
            when (val v = entry.value) {
                is StoredValue.Text -> StoredField(entry.name, v.value)
                is StoredValue.IntVal -> StoredField(entry.name, v.value.toString())
                is StoredValue.LongVal -> StoredField(entry.name, v.value.toString())
                is StoredValue.FloatVal -> StoredField(entry.name, v.value.toString())
                is StoredValue.DoubleVal -> StoredField(entry.name, v.value.toString())
                is StoredValue.Binary -> null
            }
        }
        return Document(fields)
    }

    /**
     * Searches [reader] for [query] and returns up to [topN] hits ranked by BM25 score.
     *
     * Once at least [topN] hits have been collected and more than [totalHitsThreshold] matching
     * documents have been visited, eligible BM25 queries (`TermQuery`, boosted `TermQuery`, and
     * pure `Occur.Should` boolean disjunctions) use Block-Max WAND to skip non-competitive blocks
     * and documents; when pruning skips candidates, [TopDocs.totalHitsRelation] is
     * [TotalHitsRelation.GreaterThanOrEqualTo].
     */
    public fun search(
        query: Query,
        topN: Int = 10,
        totalHitsThreshold: Int = 1_000,
    ): TopDocs {
        checkClauseCount(query)
        require(topN >= 0) { "topN must be non-negative" }
        require(totalHitsThreshold >= 0) { "totalHitsThreshold must be non-negative" }
        lastTimedOut = false
        if (timeout?.shouldExit() == true) {
            lastTimedOut = true
            return TopDocs(totalHits = 0, scoreDocs = emptyList())
        }
        if (topN > 0 && generic == null) {
            searchBlockMaxWand(leaves, query, topN, totalHitsThreshold, k1, b)?.let { return it }
        }
        val scores = executeScores(query)
        val ranked = scores.entries
            .sortedWith(compareByDescending<Map.Entry<Int, Double>> { it.value }.thenBy { it.key })
            .take(topN)
            .map { ScoreDoc(it.key, it.value.toFloat()) }
        return TopDocs(totalHits = scores.size, scoreDocs = ranked)
    }

    /** Searches [reader] for [query] and returns up to [topN] hits ordered by [sort]. */
    public fun search(query: Query, topN: Int = 10, sort: Sort): TopDocs {
        checkClauseCount(query)
        require(topN >= 0) { "topN must be non-negative" }
        lastTimedOut = false
        if (timeout?.shouldExit() == true) {
            lastTimedOut = true
            return TopDocs(totalHits = 0, scoreDocs = emptyList())
        }
        return sortTopDocsAcrossLeaves(leaves, executeScores(query), topN, sort, functionValues)
    }

    /**
     * Searches [reader] for [query] and returns up to [topN] [FieldDoc] hits ordered by [sort]
     * with each hit's extracted sort field values populated, matching Apache Lucene's
     * `IndexSearcher.search(query, n, sort)` returning `TopFieldDocs`.
     */
    public fun searchFieldDocs(query: Query, topN: Int = 10, sort: Sort): TopFieldDocs {
        checkClauseCount(query)
        require(topN >= 0) { "topN must be non-negative" }
        lastTimedOut = false
        if (timeout?.shouldExit() == true) {
            lastTimedOut = true
            return TopFieldDocs(totalHits = 0, fieldDocs = emptyList(), fields = sort.fields)
        }
        return sortTopFieldDocsAcrossLeaves(leaves, executeScores(query), topN, sort, functionValues)
    }

    /**
     * Counts the total number of live documents matching [query], matching Apache Lucene's
     * `IndexSearcher.count`.
     */
    public fun count(query: Query): Int {
        checkClauseCount(query)
        lastTimedOut = false
        if (timeout?.shouldExit() == true) {
            lastTimedOut = true
            return 0
        }
        val cache = queryCache
        if (cache != null) {
            val unwrapped = unwrapForCache(query)
            queryCachingPolicy.onUse(unwrapped)
            val cachedPerLeaf = leaves.map { ctx -> cache.get(unwrapped, ctx.reader) }
            if (cachedPerLeaf.all { it != null }) {
                return cachedPerLeaf.sumOf { it!!.size }
            }
            val shouldCache = queryCachingPolicy.shouldCache(unwrapped)
            val scores = executeScores(query)
            if (shouldCache) {
                for (leafIdx in leaves.indices) {
                    if (cachedPerLeaf[leafIdx] == null) {
                        val ctx = leaves[leafIdx]
                        val start = ctx.docBase
                        val end = start + ctx.reader.maxDoc
                        val localDocs = scores.keys.filter { it in start until end }.map { it - start }.sorted()
                        cache.putIfAbsent(unwrapped, ctx.reader, localDocs.toIntArray())
                    }
                }
            }
            return scores.size
        }
        return executeScores(query).size
    }

    /**
     * Searches [reader] for [query] using [collectorManager] to create a collector and reduce the
     * collected results, matching Apache Lucene's `IndexSearcher.search(Query, CollectorManager)`.
     */
    public fun <C : Collector, T> search(query: Query, collectorManager: CollectorManager<C, T>): T {
        val collector = collectorManager.newCollector()
        search(query, collector)
        return collectorManager.reduce(listOf(collector))
    }

    private fun dispatchLeafDocs(
        ctx: LeafReaderContext,
        collector: Collector,
        localDocs: IntArray,
        scores: DoubleArray?,
        activeTimeout: QueryTimeout?,
    ): Boolean {
        if (activeTimeout?.shouldExit() == true) {
            lastTimedOut = true
            return false
        }
        val leafCollector = try {
            collector.getLeafCollector(ctx)
        } catch (_: CollectionTerminatedException) {
            return true
        }
        var currentScore = 0f
        val scorable = object : Scorable() {
            override fun score(): Float = currentScore
        }
        leafCollector.setScorer(scorable)
        try {
            for (i in localDocs.indices) {
                if (activeTimeout?.shouldExit() == true) {
                    lastTimedOut = true
                    break
                }
                if (scores != null) currentScore = scores[i].toFloat()
                leafCollector.collect(localDocs[i])
            }
            leafCollector.finish()
        } catch (_: CollectionTerminatedException) {
            leafCollector.finish()
        }
        return !lastTimedOut
    }

    /**
     * Searches [reader] for [query] and feeds all matching segment-local document IDs (in ascending
     * doc ID order within each leaf) and their scores to [collector], matching Apache Lucene's
     * `IndexSearcher.search(Query, Collector)`.
     */
    public fun search(query: Query, collector: Collector) {
        checkClauseCount(query)
        lastTimedOut = false
        val activeTimeout = timeout
        val cache = queryCache
        val useCache = cache != null && !collector.scoreMode().needsScores
        if (useCache) {
            val unwrapped = unwrapForCache(query)
            queryCachingPolicy.onUse(unwrapped)
            val cachedPerLeaf = leaves.map { ctx -> cache.get(unwrapped, ctx.reader) }
            if (cachedPerLeaf.all { it != null }) {
                for (leafIdx in leaves.indices) {
                    if (!dispatchLeafDocs(leaves[leafIdx], collector, cachedPerLeaf[leafIdx]!!, null, activeTimeout)) {
                        return
                    }
                }
                return
            }

            val shouldCache = queryCachingPolicy.shouldCache(unwrapped)
            val scores = executeScores(query)
            for (leafIdx in leaves.indices) {
                val ctx = leaves[leafIdx]
                val start = ctx.docBase
                val end = start + ctx.reader.maxDoc
                val leafDocs = ArrayList<Pair<Int, Double>>()
                for ((docId, s) in scores) {
                    if (docId in start until end) leafDocs.add((docId - start) to s)
                }
                leafDocs.sortBy { it.first }
                val localIds = IntArray(leafDocs.size) { leafDocs[it].first }
                val localScores = DoubleArray(leafDocs.size) { leafDocs[it].second }
                if (shouldCache && cachedPerLeaf[leafIdx] == null) {
                    cache.putIfAbsent(unwrapped, ctx.reader, localIds)
                }
                if (!dispatchLeafDocs(ctx, collector, localIds, localScores, activeTimeout)) {
                    return
                }
            }
            return
        }

        val scores = executeScores(query)
        for (ctx in leaves) {
            val start = ctx.docBase
            val end = start + ctx.reader.maxDoc
            val leafDocs = ArrayList<Pair<Int, Double>>()
            for ((docId, s) in scores) {
                if (docId in start until end) leafDocs.add((docId - start) to s)
            }
            leafDocs.sortBy { it.first }
            val localIds = IntArray(leafDocs.size) { leafDocs[it].first }
            val localScores = DoubleArray(leafDocs.size) { leafDocs[it].second }
            if (!dispatchLeafDocs(ctx, collector, localIds, localScores, activeTimeout)) {
                return
            }
        }
    }

    /**
     * Returns up to [topN] hits ranked after [after] by score, like Lucene's `IndexSearcher.searchAfter`: hits
     * scoring lower than [after], or equal with a higher doc id. `totalHits` counts every match.
     */
    public fun searchAfter(after: ScoreDoc, query: Query, topN: Int = 10): TopDocs {
        checkClauseCount(query)
        require(topN >= 0) { "topN must be non-negative" }
        val scores = executeScores(query)
        val afterScore = after.score.toFloat()
        val ranked = scores.entries
            .filter { (doc, score) -> score.toFloat() < afterScore || (score.toFloat() == afterScore && doc > after.docId) }
            .sortedWith(compareByDescending<Map.Entry<Int, Double>> { it.value }.thenBy { it.key })
            .take(topN)
            .map { ScoreDoc(it.key, it.value.toFloat()) }
        return TopDocs(totalHits = scores.size, scoreDocs = ranked)
    }

    /**
     * Returns up to [topN] hits that come after [after] in [sort] order, like Lucene's
     * `IndexSearcher.searchAfter` with a `FieldDoc`. [after]'s sort values are read from the index by its doc id,
     * so it must be a hit from the same, unchanged index. `totalHits` counts every match.
     */
    public fun searchAfter(after: ScoreDoc, query: Query, topN: Int = 10, sort: Sort): TopDocs {
        checkClauseCount(query)
        require(topN >= 0) { "topN must be non-negative" }
        val scores = executeScores(query)
        val withAfter = LinkedHashMap(scores).apply { put(after.docId, after.score.toDouble()) }
        val all = sortTopDocsAcrossLeaves(leaves, withAfter, withAfter.size, sort, functionValues).scoreDocs
        val at = all.indexOfFirst { it.docId == after.docId }
        return TopDocs(totalHits = scores.size, scoreDocs = all.drop(at + 1).take(topN))
    }

    /**
     * Returns up to [topN] [FieldDoc] hits that come after [after] in [sort] order, comparing against
     * `after.fields` directly without requiring [after] to still exist in the index, matching Apache
     * Lucene's `IndexSearcher.searchAfter(FieldDoc, Query, int, Sort)`.
     */
    public fun searchAfterFieldDocs(after: FieldDoc, query: Query, topN: Int = 10, sort: Sort): TopFieldDocs {
        checkClauseCount(query)
        require(topN >= 0) { "topN must be non-negative" }
        require(after.fields.size == sort.fields.size) {
            "after.fields size (${after.fields.size}) must match sort.fields size (${sort.fields.size})"
        }
        val scores = executeScores(query)
        val all = sortTopFieldDocsAcrossLeaves(leaves, scores, scores.size, sort, functionValues).fieldDocs
        val filtered = all.filter { fd ->
            var cmp = 0
            for (i in sort.fields.indices) {
                cmp = compareSortValues(sort.fields[i], fd.fields[i], after.fields[i])
                if (cmp != 0) break
            }
            cmp > 0 || (cmp == 0 && fd.docId > after.docId)
        }.take(topN)
        return TopFieldDocs(totalHits = scores.size, fieldDocs = filtered, fields = sort.fields)
    }

    /**
     * Explains how global [docId] is matched and scored against [query].
     *
     * For every live document, `isMatch` and `value` match the hit membership and score returned by
     * [search].
     */
    public fun explain(query: Query, docId: Int): Explanation {
        checkClauseCount(query)
        if (docId < 0 || docId >= reader.maxDoc) {
            return Explanation.noMatch("docId $docId is out of range [0, ${reader.maxDoc})")
        }
        val ctx = locateLeaf(docId) ?: return Explanation.noMatch("docId $docId has no leaf reader")
        val localDoc = docId - ctx.docBase
        val live = ctx.reader.liveDocs
        if (live != null && !live.get(localDoc)) {
            return Explanation.noMatch("document $docId is deleted")
        }
        return createWeight(rewrite(query), ScoreMode.COMPLETE, 1f).explain(ctx, localDoc)
    }

    /**
     * Runs [query] through the execution contract of ADR-0004: [rewrite], then [createWeight], then each
     * segment's scorer. Returns every live match, keyed by global doc id.
     */
    private fun executeScores(query: Query): Map<Int, Double> =
        collectScores(createWeight(rewrite(query), ScoreMode.COMPLETE, 1f))

    /** Every live matching document's score, keyed by index-wide doc id; used by [GroupingSearch]. */
    internal fun matchingScores(query: Query): Map<Int, Double> = scoreQuery(query)

    internal fun scoreQuery(query: Query): Map<Int, Double> = when (query) {
        is MatchAllDocsQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is TermQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, foldBoost))
        is PrefixQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is WildcardQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is TermRangeQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        // The phrase weight reads the boost already folded in by an enclosing withFoldedBoost.
        is PhraseQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is MultiPhraseQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is BoostQuery -> scoreBoost(query)
        is ConstantScoreQuery -> scoreQuery(query.query).keys.associateWith { 1.0 }
        is BooleanQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is FuzzyQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is DisjunctionMaxQuery -> disjunctionMaxScores(query.disjuncts.map { scoreQuery(it) }, query.tieBreakerMultiplier)
        is LongRangeQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is DoubleRangeQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is LatLonQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is KnnFloatVectorQuery -> scoreKnn(query, query.k, query.filter)
        is KnnByteVectorQuery -> scoreKnn(query, query.k, query.filter)
        is KnnFloat16VectorQuery -> scoreKnn(query, query.k, query.filter)
        is DiversifyingChildrenFloatKnnVectorQuery -> scoreKnn(query, query.k, query.childFilter, query.parentsFilter)
        is DiversifyingChildrenByteKnnVectorQuery -> scoreKnn(query, query.k, query.childFilter, query.parentsFilter)
        is DiversifyingChildrenFloat16KnnVectorQuery -> scoreKnn(query, query.k, query.childFilter, query.parentsFilter)
        is JoinQuery -> JoinSearch.termJoin(leaves, query, scoreQuery(query.fromQuery))
        is ToParentBlockJoinQuery -> JoinSearch.toParent(leaves, query, scoreQuery(query.childQuery), scoreQuery(query.parentsFilter).keys)
        is ToChildBlockJoinQuery -> JoinSearch.toChild(leaves, scoreQuery(query.parentQuery), scoreQuery(query.parentsFilter).keys)
        is IntervalQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is MatchNoDocsQuery -> emptyMap()
        is FeatureQuery -> scoreFeature(query, query.weight)
        is LatLonShapeQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is XYShapeQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is RangeFieldQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is PhraseWildcardQuery -> scorePhraseWildcard(query)
        is NumericDocValuesMultiRangeQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is SortedDocValuesMultiRangeQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is SortedNumericDocValuesMultiRangeQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is SortedSetDocValuesMultiRangeQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is MultiRangeQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is XYPointQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is CommonTermsQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is CoveringQuery -> scoreCovering(query)
        is LongMultiRangeQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is DoubleMultiRangeQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is TermInSetQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is FieldExistsQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is DocValuesRangeQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is SortedDocValuesRangeQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is CombinedFieldQuery -> scoreCombinedField(query)
        is FunctionQuery -> functionValues.functionQuery(query)
        is FunctionScoreQuery -> functionValues.functionScores(query)
        is FunctionMatchQuery -> functionValues.functionMatch(query)
        is FunctionRangeQuery -> functionValues.functionRange(query)
        is TermAutomatonQuery -> scoreTermAutomaton(query)
        is DrillDownQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is RegexpQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is AutomatonQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is SpanQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is SynonymQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is BlendedTermQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is LongDistanceFeatureQuery -> scoreLongDistanceFeature(query, query.weight)
        is LatLonPointDistanceFeatureQuery -> scoreLatLonDistanceFeature(query, query.weight)
        is PointInSetQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is LatLonDocValuesQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is IndexOrDocValuesQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is MultiTermScoringQuery -> scoreQuery(multiTermRewrite(query))
        is NGramPhraseQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is RescoreTopNQuery -> scoreRescoreTopN(query)
        is BayesianScoreQuery -> scoreBayesian(query, boost = 1.0f)
        is LogOddsFusionQuery -> scoreLogOddsFusion(query, boost = 1.0f)
        is FloatVectorSimilarityQuery -> scoreVectorSimilarity(query, query.filter)
        is ByteVectorSimilarityQuery -> scoreVectorSimilarity(query, query.filter)
        is Float16VectorSimilarityQuery -> scoreVectorSimilarity(query, query.filter)
        is SeededKnnVectorQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is PatienceKnnVectorQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is NamedQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is HumanReadableQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is NumericJoinQuery -> JoinSearch.numericJoin(leaves, query, scoreQuery(query.fromQuery))
        is TermsIncludingScoreQuery -> JoinSearch.scoreTermsIncludingScore(leaves, query)
        is PointInSetIncludingScoreQuery -> JoinSearch.scorePointInSetIncludingScore(leaves, query)
        is ParentChildrenBlockJoinQuery -> JoinSearch.parentChildren(leaves, query, scoreQuery(query.childQuery), scoreQuery(query.parentFilter).keys)
        is ParentsChildrenBlockJoinQuery -> scoreParentsChildren(query, boost = 1.0f)
        is PointPredicateQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is XYDocValuesQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is XYDocValuesPointInGeometryQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is IndriAndQuery -> scoreIndriAnd(query)
        is DocAndScoreQuery -> scoreDocAndScore(query)
        is IndexSortSortedNumericDocValuesRangeQuery -> scoreIndexSortNumericRange(query)
        is FuzzyLikeThisQuery -> scoreQuery(query.rewrite(this))
        is MoreLikeThisQuery -> scoreQuery(query.rewrite(this))
        is SortedNumericDocValuesSetQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is SortedDocValuesSetQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is BinaryRangeFieldRangeQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is LatLonShapeDocValuesQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        is XYShapeDocValuesQuery -> collectScores(createWeight(query, ScoreMode.COMPLETE, 1f))
        else -> scoreThroughWeight(query)
    }

    /**
     * Scores a query that is not one of Kucene's own types, such as an application's query nested in a
     * [BooleanQuery], through its [Query.rewrite] and [Query.createWeight].
     */
    private fun scoreThroughWeight(query: Query): Map<Int, Double> {
        val rewritten = rewrite(query)
        if (rewritten != query) return scoreQuery(rewritten)
        val weight = createWeight(query, ScoreMode.COMPLETE, 1f)
        if (weight is LegacyQueryWeight) {
            throw UnsupportedOperationException(
                "${query::class.simpleName ?: "Query"} must override Query.createWeight to be searched",
            )
        }
        return collectScores(weight)
    }

    /** Every live match of [weight] across all segments, keyed by global doc id. */
    private fun collectScores(weight: Weight): Map<Int, Double> {
        if (weight is LegacyQueryWeight) return weight.scores
        val out = LinkedHashMap<Int, Double>()
        for (ctx in leaves) {
            val scorer = weight.scorer(ctx) ?: continue
            val live = ctx.reader.liveDocs
            val it = scorer.iterator()
            val twoPhase = scorer.twoPhaseIterator()
            var doc = it.nextDoc()
            while (doc != DocIdSetIterator.NO_MORE_DOCS) {
                if ((live == null || live.get(doc)) && (twoPhase == null || twoPhase.matches())) {
                    out[ctx.docBase + doc] = scorer.score().toDouble()
                }
                doc = it.nextDoc()
            }
        }
        return out
    }

    /**
     * Rewrites [query] until it stops changing, matching Lucene's `IndexSearcher.rewrite`: each step calls
     * [Query.rewrite], so an application's query can simplify into other queries before it is scored.
     */
    public fun rewrite(query: Query): Query {
        var current = query
        while (true) {
            val next = current.rewrite(this)
            if (next == current) return current
            current = next
        }
    }

    /**
     * Creates the [Weight] for [query], matching Lucene's `IndexSearcher.createWeight`. An application's query
     * calls this for each child query it wraps, so built-in and application queries nest in either direction.
     */
    public fun createWeight(query: Query, scoreMode: ScoreMode, boost: Float): Weight =
        query.createWeight(this, scoreMode, boost)

    /** Every doc of every leaf with numeric doc values in [field] (sorted-numeric or single), scored by [score] or skipped on null. */
    private class LeafIndriClause(
        val boost: Float,
        val docs: Set<Int>,
        val scoreAt: (Int) -> Double,
        val smoothAt: (Int) -> Double,
    )

    private fun scoreIndriAnd(query: IndriAndQuery): Map<Int, Double> {
        if (query.clauses.isEmpty()) return emptyMap()
        val result = HashMap<Int, Double>()
        for (ctx in leaves) {
            val active = collectLeafIndriClauses(ctx, query)
            if (active.isEmpty()) continue
            if (active.size == 1) {
                val only = active[0]
                for (d in only.docs) {
                    val s = if (only.boost == 1.0f) {
                        only.scoreAt(d)
                    } else {
                        (only.scoreAt(d).toFloat() * only.boost).toDouble()
                    }
                    result[ctx.docBase + d] = s
                }
            } else {
                val union = HashSet<Int>()
                for (c in active) union.addAll(c.docs)
                for (d in union) {
                    result[ctx.docBase + d] = evaluateIndriAverage(active, d)
                }
            }
        }
        return result
    }

    private fun collectLeafIndriClauses(ctx: LeafReaderContext, query: IndriAndQuery): List<LeafIndriClause> {
        val active = ArrayList<LeafIndriClause>(query.clauses.size)
        for (clause in query.clauses) {
            var inner = clause.query
            var clauseBoost = 1.0f
            while (inner is BoostQuery) {
                clauseBoost *= inner.boost
                inner = inner.query
            }
            when (inner) {
                is TermQuery -> {
                    val stats = fieldStats(inner.field) ?: continue
                    val df = globalDocFreq(inner.field, inner.term)
                    if (df <= 0) continue
                    val terms = ctx.reader.terms(inner.field) ?: continue
                    val te = terms.iterator()
                    if (!te.seekExact(inner.term)) continue
                    val postings = te.postings(PostingsEnum.FREQS)
                    val live = ctx.reader.liveDocs
                    val freqs = HashMap<Int, Int>()
                    while (true) {
                        val localDoc = postings.nextDoc()
                        if (localDoc == DocIdSetIterator.NO_MORE_DOCS) break
                        if (live != null && !live.get(localDoc)) continue
                        freqs[localDoc] = postings.freq()
                    }
                    if (freqs.isEmpty()) continue
                    val normBytes = cacheLeafNormBytes(ctx.reader, inner.field)
                    val gen = genericScorer(inner.field, listOf(inner.term), boost = 1f)
                    if (gen != null) {
                        active += LeafIndriClause(
                            boost = clauseBoost,
                            docs = freqs.keys,
                            scoreAt = { d ->
                                val nb = normBytes[d].toLong()
                                gen.score(freqs.getValue(d).toFloat(), nb).toDouble()
                            },
                            smoothAt = { d ->
                                val nb = normBytes[d].toLong()
                                gen.score(0f, nb).toDouble()
                            },
                        )
                    } else {
                        val idf = bm25Idf(df, stats.docCount)
                        val avgdl = stats.avgdl
                        val k1f = k1.toFloat()
                        val bf = b.toFloat()
                        active += LeafIndriClause(
                            boost = clauseBoost,
                            docs = freqs.keys,
                            scoreAt = { d -> bm25Score(idf, freqs.getValue(d).toFloat(), normBytes[d], avgdl, k1f, bf) },
                            smoothAt = { d -> bm25Score(idf, 0f, normBytes[d], avgdl, k1f, bf) },
                        )
                    }
                }
                is IndriAndQuery -> {
                    val subActive = collectLeafIndriClauses(ctx, inner)
                    if (subActive.isEmpty()) continue
                    if (subActive.size == 1) {
                        val only = subActive[0]
                        active += LeafIndriClause(
                            boost = clauseBoost,
                            docs = only.docs,
                            scoreAt = { d ->
                                if (only.boost == 1.0f) only.scoreAt(d)
                                else (only.scoreAt(d).toFloat() * only.boost).toDouble()
                            },
                            smoothAt = { d ->
                                if (only.boost == 1.0f) only.smoothAt(d)
                                else (only.smoothAt(d).toFloat() * only.boost).toDouble()
                            },
                        )
                    } else {
                        val subUnion = HashSet<Int>()
                        for (c in subActive) subUnion.addAll(c.docs)
                        active += LeafIndriClause(
                            boost = clauseBoost,
                            docs = subUnion,
                            scoreAt = { d -> evaluateIndriAverage(subActive, d) },
                            smoothAt = { d -> evaluateIndriAverage(subActive, d) },
                        )
                    }
                }
                else -> {
                    val localScores = HashMap<Int, Double>()
                    val leafStart = ctx.docBase
                    val leafEnd = leafStart + ctx.reader.maxDoc
                    for ((globalDoc, score) in scoreQuery(inner)) {
                        if (globalDoc in leafStart until leafEnd) {
                            localScores[globalDoc - leafStart] = score
                        }
                    }
                    if (localScores.isEmpty()) continue
                    active += LeafIndriClause(
                        boost = clauseBoost,
                        docs = localScores.keys,
                        scoreAt = { d -> localScores.getValue(d) },
                        smoothAt = { 0.0 },
                    )
                }
            }
        }
        return active
    }

    private fun evaluateIndriAverage(clauses: List<LeafIndriClause>, localDoc: Int): Double {
        var scoreSum = 0.0
        var boostSum = 0.0
        for (c in clauses) {
            val s = if (localDoc in c.docs) c.scoreAt(localDoc) else c.smoothAt(localDoc)
            scoreSum += s * c.boost.toDouble()
            boostSum += c.boost.toDouble()
        }
        return if (boostSum == 0.0) 0.0 else (scoreSum / boostSum).toFloat().toDouble()
    }

    private fun cacheLeafNormBytes(leaf: LeafReader, field: String): ByteArray {
        val defaultNorm = SmallFloat.intToByte4(1)
        val arr = ByteArray(leaf.maxDoc) { defaultNorm }
        val norms = leaf.norms(field) ?: return arr
        while (true) {
            val d = norms.nextDoc()
            if (d == DocIdSetIterator.NO_MORE_DOCS) break
            arr[d] = norms.longValue().toByte()
        }
        return arr
    }

    private fun scoreDocAndScore(query: DocAndScoreQuery): Map<Int, Double> {
        if (reader !== query.contextIdentity) {
            throw IllegalStateException("This DocAndScore query was created by a different reader")
        }
        val result = HashMap<Int, Double>(query.size * 2)
        val docs = query.internalDocs
        val scores = query.internalScores
        for (ctx in leaves) {
            val start = query.segmentStarts[ctx.ord]
            val end = query.segmentStarts[ctx.ord + 1]
            for (i in start until end) {
                result[docs[i]] = scores[i].toDouble()
            }
        }
        return result
    }

    private fun scoreIndexSortNumericRange(query: IndexSortSortedNumericDocValuesRangeQuery): Map<Int, Double> {
        val rewritten = query.rewrite()
        if (rewritten !== query) return scoreQuery(rewritten)
        if (query.lowerValue > query.upperValue) return emptyMap()

        val result = HashMap<Int, Double>()
        var lazyFallback: Map<Int, Double>? = null
        fun fallbackScores(): Map<Int, Double> =
            lazyFallback ?: scoreQuery(query.fallbackQuery).also { lazyFallback = it }

        for (ctx in leaves) {
            val leaf = ctx.reader
            if (query.canUseIndexSort(leaf)) {
                val primarySort = leaf.primaryNumericIndexSort!!
                val maxDoc = leaf.maxDoc
                if (maxDoc <= 0) continue

                var curDv = leaf.singleValuedNumericDocValues(query.field) ?: continue
                var lastDoc = -1
                fun sortKey(doc: Int): Long {
                    if (doc <= lastDoc) {
                        curDv = leaf.singleValuedNumericDocValues(query.field)!!
                    }
                    lastDoc = doc
                    return if (curDv.advanceExact(doc)) curDv.longValue() else primarySort.missingValue
                }

                val firstDocIdInclusive: Int
                val lastDocIdExclusive: Int
                if (!primarySort.reverse) {
                    var lo = 0
                    var hi = maxDoc - 1
                    while (lo <= hi) {
                        val mid = (lo + hi) ushr 1
                        if (sortKey(mid) >= query.lowerValue) {
                            hi = mid - 1
                        } else {
                            lo = mid + 1
                        }
                    }
                    firstDocIdInclusive = hi + 1

                    lo = firstDocIdInclusive
                    hi = maxDoc - 1
                    while (lo <= hi) {
                        val mid = (lo + hi) ushr 1
                        if (sortKey(mid) > query.upperValue) {
                            hi = mid - 1
                        } else {
                            lo = mid + 1
                        }
                    }
                    lastDocIdExclusive = hi + 1
                } else {
                    var lo = 0
                    var hi = maxDoc - 1
                    while (lo <= hi) {
                        val mid = (lo + hi) ushr 1
                        if (sortKey(mid) <= query.upperValue) {
                            hi = mid - 1
                        } else {
                            lo = mid + 1
                        }
                    }
                    firstDocIdInclusive = hi + 1

                    lo = firstDocIdInclusive
                    hi = maxDoc - 1
                    while (lo <= hi) {
                        val mid = (lo + hi) ushr 1
                        if (sortKey(mid) < query.lowerValue) {
                            hi = mid - 1
                        } else {
                            lo = mid + 1
                        }
                    }
                    lastDocIdExclusive = hi + 1
                }

                if (firstDocIdInclusive < lastDocIdExclusive) {
                    val live = leaf.liveDocs
                    val dv = leaf.singleValuedNumericDocValues(query.field)!!
                    var d = dv.advance(firstDocIdInclusive)
                    while (d != DocIdSetIterator.NO_MORE_DOCS && d < lastDocIdExclusive) {
                        if (live == null || live.get(d)) {
                            result[ctx.docBase + d] = 1.0
                        }
                        d = dv.nextDoc()
                    }
                }
            } else {
                val leafStart = ctx.docBase
                val leafEnd = leafStart + leaf.maxDoc
                for ((globalDoc, score) in fallbackScores()) {
                    if (globalDoc in leafStart until leafEnd) {
                        result[globalDoc] = score
                    }
                }
            }
        }
        return result
    }

    /** The documents of one segment whose numeric doc values in [field] satisfy [test]. */
    internal fun docValuesLeafDocs(field: String, test: (LongArray) -> Boolean): (LeafReaderContext) -> Sequence<Int> = leafDocs@{ ctx ->
        val multi = ctx.reader.sortedNumericDocValues(field)
        val single = if (multi == null) ctx.reader.numericDocValues(field) ?: return@leafDocs emptySequence() else null
        val out = ArrayList<Int>()
        while (true) {
            val d = (multi ?: single!!).nextDoc()
            if (d == DocIdSetIterator.NO_MORE_DOCS) break
            val values = multi?.longValues() ?: longArrayOf(single!!.longValue())
            if (values.isNotEmpty() && test(values)) out.add(d)
        }
        out.asSequence()
    }

    private fun scoreDocValues(field: String, score: (LongArray) -> Double?): Map<Int, Double> {
        val result = HashMap<Int, Double>()
        for (ctx in leaves) {
            val live = ctx.reader.liveDocs
            val multi = ctx.reader.sortedNumericDocValues(field)
            val single = if (multi == null) ctx.reader.numericDocValues(field) ?: continue else null
            while (true) {
                val d = (multi ?: single!!).nextDoc()
                if (d == DocIdSetIterator.NO_MORE_DOCS) break
                if (live != null && !live.get(d)) continue
                val values = multi?.longValues() ?: longArrayOf(single!!.longValue())
                if (values.isEmpty()) continue
                score(values)?.let { result[ctx.docBase + d] = it }
            }
        }
        return result
    }

    private fun scoreLongDistanceFeature(query: LongDistanceFeatureQuery, boost: Float): Map<Int, Double> =
        scoreDocValues(query.field) { query.score(query.select(it), boost) }

    private fun scoreRescoreTopN(query: RescoreTopNQuery): Map<Int, Double> {
        val inner = scoreQuery(query.query)
        if (inner.isEmpty()) return emptyMap()
        val sortedDocs = inner.keys.sorted()
        val rescored = functionValues.values(query.valuesSource, sortedDocs, inner)
        val ranked = sortedDocs
            .map { docId -> docId to (rescored[docId] ?: 0.0).toFloat().toDouble() }
            .sortedWith(compareByDescending<Pair<Int, Double>> { it.second }.thenBy { it.first })
            .take(query.n)
        val out = HashMap<Int, Double>(ranked.size * 2)
        for ((docId, score) in ranked) out[docId] = score
        return out
    }

    private fun scoreLatLonDistanceFeature(query: LatLonPointDistanceFeatureQuery, boost: Float): Map<Int, Double> =
        scoreDocValues(query.field) { query.score(it, boost) }

    internal fun pointInSetLeafDocs(query: PointInSetQuery): (LeafReaderContext) -> Sequence<Int> = leafDocs@{ ctx ->
        val docs = HashSet<Int>()
        ctx.reader.visitPoints(query.field) { d, packed -> if (query.contains(packed)) docs.add(d) }
        docs.sorted().asSequence()
    }

    /** Lucene's scoring rewrites of a multi-term query: the field's live matching terms, in UTF-8 order, as term clauses. */
    private fun multiTermRewrite(query: MultiTermScoringQuery): Query {
        val field = query.field
        val matching = HashSet<String>()
        for (ctx in leaves) {
            val te = ctx.reader.terms(field)?.iterator() ?: continue
            while (true) {
                val t = te.next() ?: break
                if (te.docFreq() > 0 && matchesMultiTermQuery(query.query, t)) matching.add(t)
            }
        }
        val terms = matching.sortedWith { a, b -> compareStringsUtf8(a, b) }
        return when (val r = query.rewrite) {
            MultiTermRewrite.ScoringBoolean -> BooleanQuery(terms.map { BooleanClause(TermQuery(field, it), Occur.Should) })
            is MultiTermRewrite.TopTermsScoringBoolean -> BooleanQuery(terms.take(r.size).map { BooleanClause(TermQuery(field, it), Occur.Should) })
            is MultiTermRewrite.TopTermsBlendedFreqScoring -> if (terms.isEmpty()) MatchNoDocsQuery else BlendedTermQuery(terms.take(r.size).map { TermQuery(field, it) to 1f }, BlendedRewrite.Boolean)
        }
    }

    /** Artificial (docFreq, totalTermFreq) per (field, term), set while scoring a [BlendedTermQuery]'s rewrite. */
    private var statsOverride: Map<Pair<String, String>, Pair<Int, Long>> = emptyMap()

    private fun blendedRewrite(query: BlendedTermQuery): Query {
        val subs = query.terms.map { (q, boost) -> if (boost != 1f) BoostQuery(q, boost) else q }
        return when (val r = query.rewrite) {
            BlendedRewrite.Boolean -> BooleanQuery(subs.map { BooleanClause(it, Occur.Should) })
            is BlendedRewrite.DisjunctionMax -> DisjunctionMaxQuery(subs, r.tieBreakerMultiplier)
        }
    }

    private fun blendedStats(query: BlendedTermQuery): Map<Pair<String, String>, Pair<Int, Long>> {
        var df = 0
        var ttf = 0L
        for ((q, _) in query.terms) {
            df = maxOf(df, globalDocFreq(q.field, q.term))
            ttf += globalTotalTermFreq(q.field, q.term)
        }
        return query.terms.associate { (q, _) -> (q.field to q.term) to (df to ttf) }
    }

    private fun <T> withBlendedStats(query: BlendedTermQuery, block: () -> T): T {
        val saved = statsOverride
        statsOverride = blendedStats(query)
        try {
            return block()
        } finally {
            statsOverride = saved
        }
    }

    /**
     * [BlendedTermQuery]'s weight: the rewritten boolean or dis-max query's weight, created while every term
     * reports the blended statistics, so each term weight fixes them as Lucene's blended `TermStates` do.
     */
    internal fun blendedWeight(query: BlendedTermQuery, scoreMode: ScoreMode, boost: Float): Weight {
        if (query.terms.isEmpty()) return createWeight(MatchNoDocsQuery, scoreMode, boost)
        val stats = blendedStats(query)
        return StatsOverrideWeight(query, this, stats, withStatsOverride(stats) { createWeight(blendedRewrite(query), scoreMode, boost) })
    }

    /**
     * [FuzzyQuery]'s weight, as Lucene's `TopTermsBlendedFreqScoringRewrite` builds it: a disjunction of the top
     * expansions, each a term query boosted by its similarity and scored with the highest document frequency and the
     * summed total term frequency of all expansions.
     */
    internal fun fuzzyWeight(query: FuzzyQuery, scoreMode: ScoreMode, boost: Float): Weight {
        if (query.maxEdits == 0) return createWeight(TermQuery(query.field, query.term), scoreMode, boost)
        val globalTerms = mutableMapOf<String, Int>()
        for (ctx in leaves) {
            val te = ctx.reader.terms(query.field)?.iterator() ?: continue
            while (true) {
                val t = te.next() ?: break
                val df = te.docFreq()
                if (df > 0) globalTerms[t] = (globalTerms[t] ?: 0) + df
            }
        }
        val topTerms = selectTopFuzzyTerms(globalTerms.entries.asSequence().map { (t, df) -> t to df }, query)
        if (topTerms.isEmpty() || fieldStats(query.field) == null) return createWeight(MatchNoDocsQuery, scoreMode, boost)
        val maxDf = topTerms.maxOf { it.docFreq }
        val sumTtf = topTerms.sumOf { globalTotalTermFreq(query.field, it.term) }
        val stats = topTerms.associate { (query.field to it.term) to (maxDf to sumTtf) }
        val disjunction = BooleanQuery(topTerms.map { BooleanClause(BoostQuery(TermQuery(query.field, it.term), it.boost), Occur.Should) })
        return StatsOverrideWeight(query, this, stats, withStatsOverride(stats) { createWeight(disjunction, scoreMode, boost) })
    }

    /** Runs [block] with [stats] standing in for the index's document and total term frequencies of their terms. */
    internal fun <T> withStatsOverride(stats: Map<Pair<String, String>, Pair<Int, Long>>, block: () -> T): T {
        val saved = statsOverride
        statsOverride = saved + stats
        try {
            return block()
        } finally {
            statsOverride = saved
        }
    }

    /** Per-segment scoring for [SynonymQuery]'s weight: one pseudo-term with the highest document frequency, as in Lucene. */
    internal fun synonymLeafScoring(query: SynonymQuery): ((LeafReaderContext) -> Map<Int, Float>)? {
        val field = query.field
        if (query.terms.isEmpty()) return null
        val stats = fieldStats(field) ?: return null
        var df = 0
        var ttf = 0L
        for (t in query.terms.keys) {
            val d = globalDocFreq(field, t)
            if (d > 0) {
                df = maxOf(df, d)
                ttf += globalTotalTermFreq(field, t)
            }
        }
        if (df == 0) return null
        val weight = foldBoost * bm25Idf(df, stats.docCount)
        val gen = generic?.scorer(foldBoost, collectionStatistics(field), listOf(TermStatistics("synonym pseudo-term", df.toLong(), ttf)))
        val k1f = k1.toFloat()
        val bf = b.toFloat()
        val avgdl = stats.avgdl
        return leaf@{ ctx ->
            val leaf = ctx.reader
            val te = leaf.terms(field)?.iterator() ?: return@leaf emptyMap()
            val freqs = HashMap<Int, Float>()
            for ((t, boost) in query.terms) {
                if (!te.seekExact(t)) continue
                val pe = te.postings(PostingsEnum.FREQS)
                while (true) {
                    val d = pe.nextDoc()
                    if (d == DocIdSetIterator.NO_MORE_DOCS) break
                    val f = if (boost == 1f) pe.freq().toFloat() else boost * pe.freq()
                    freqs[d] = (freqs[d] ?: 0f) + f
                }
            }
            val norms = leaf.norms(field)
            val out = HashMap<Int, Float>()
            for ((d, f) in freqs) {
                val normByte = readNormByte(norms, d)
                out[d] = gen?.score(f, normByte.toLong()) ?: run {
                    val dl = SmallFloat.LENGTH_TABLE[normByte.toInt() and 0xFF]
                    val normInverse = 1.0f / (k1f * ((1.0f - bf) + bf * dl / avgdl))
                    weight - weight / (1.0f + f * normInverse)
                }
            }
            out
        }
    }

    /**
     * Per-segment scoring of [query] for [PhraseQuery]'s weight: statistics, the similarity and the folded boost
     * are fixed now, and each call scores one segment, keyed by segment-local doc id. Returns `null` when the
     * phrase cannot match anywhere.
     */
    internal fun phraseLeafScoring(query: PhraseQuery): ((LeafReaderContext) -> Map<Int, Float>)? {
        if (query.terms.isEmpty()) return null
        val stats = fieldStats(query.field) ?: return null
        var idfSum = 0.0
        for (term in query.terms) {
            val df = globalDocFreq(query.field, term)
            if (df == 0) return null
            idfSum += bm25Idf(df, stats.docCount).toDouble()
        }
        val weight = foldBoost * idfSum.toFloat()
        val avgdl = stats.avgdl
        val k1f = k1.toFloat()
        val bf = b.toFloat()
        val gen = genericScorer(query.field, query.terms)
        val baseQueryPos = query.positions[0]
        val relOffsets = IntArray(query.positions.size) { query.positions[it] - baseQueryPos }
        return leaf@{ ctx ->
            val leaf = ctx.reader
            val terms = leaf.terms(query.field) ?: return@leaf emptyMap()
            val postingsEnums = ArrayList<PostingsEnum>(query.terms.size)
            for (term in query.terms) {
                val te = terms.iterator()
                if (!te.seekExact(term)) return@leaf emptyMap()
                postingsEnums.add(te.postings(PostingsEnum.POSITIONS))
            }
            val norms = leaf.norms(query.field)
            val out = HashMap<Int, Float>()
            forEachCommonDoc(postingsEnums, leaf.liveDocs) { localDoc ->
                val posLists = postingsEnums.map { readPositions(it) }
                val freq = if (query.slop == 0) {
                    exactPhraseFreq(posLists, relOffsets)
                } else {
                    sloppyPhraseFreq(query.terms, posLists, relOffsets, query.slop)
                }
                if (freq > 0.0f) {
                    val normByte = readNormByte(norms, localDoc)
                    out[localDoc] = gen?.score(freq, normByte.toLong()) ?: run {
                        val dl = SmallFloat.LENGTH_TABLE[normByte.toInt() and 0xFF]
                        val normInverse = 1.0f / (k1f * ((1.0f - bf) + bf * dl / avgdl))
                        weight - weight / (1.0f + freq * normInverse)
                    }
                }
            }
            out
        }
    }

    /** Per-segment scoring for [MultiPhraseQuery]'s weight, as [phraseLeafScoring] does for [PhraseQuery]. */
    internal fun multiPhraseLeafScoring(query: MultiPhraseQuery): ((LeafReaderContext) -> Map<Int, Float>)? {
        if (query.termArrays.isEmpty() || query.termArrays.any { it.isEmpty() }) return null
        val stats = fieldStats(query.field) ?: return null
        var idfSum = 0.0
        for (slotTerms in query.termArrays) {
            var slotHasGlobalTerm = false
            for (term in slotTerms) {
                val df = globalDocFreq(query.field, term)
                if (df > 0) {
                    slotHasGlobalTerm = true
                    idfSum += bm25Idf(df, stats.docCount).toDouble()
                }
            }
            if (!slotHasGlobalTerm) return null
        }
        val weight = foldBoost * idfSum.toFloat()
        val avgdl = stats.avgdl
        val k1f = k1.toFloat()
        val bf = b.toFloat()
        val gen = genericScorer(query.field, query.termArrays.flatten().filter { globalDocFreq(query.field, it) > 0 })
        val baseQueryPos = query.positions[0]
        val relOffsets = IntArray(query.positions.size) { query.positions[it] - baseQueryPos }
        val slotKeys = multiPhraseSlotKeys(query.termArrays)

        return leaf@{ ctx ->
            val leaf = ctx.reader
            val terms = leaf.terms(query.field) ?: return@leaf emptyMap()
            val slotEnums = ArrayList<PostingsEnum>(query.termArrays.size)
            var allSlotsPresent = true
            for (slotTerms in query.termArrays) {
                val subs = ArrayList<PostingsEnum>(slotTerms.size)
                for (term in slotTerms) {
                    val te = terms.iterator()
                    if (te.seekExact(term)) {
                        subs.add(te.postings(PostingsEnum.POSITIONS))
                    }
                }
                if (subs.isEmpty()) {
                    allSlotsPresent = false
                    break
                }
                slotEnums.add(if (subs.size == 1) subs[0] else SlotUnionEnum(subs))
            }
            if (!allSlotsPresent) return@leaf emptyMap()
            val out = HashMap<Int, Float>()

            val norms = leaf.norms(query.field)
            val live = leaf.liveDocs
            forEachCommonDoc(slotEnums, live) { localDoc ->
                val posLists = slotEnums.map { readPositions(it) }
                val freq = if (query.slop == 0) {
                    exactPhraseFreq(posLists, relOffsets)
                } else {
                    sloppyPhraseFreq(slotKeys, posLists, relOffsets, query.slop)
                }
                if (freq > 0.0f) {
                    val normByte = readNormByte(norms, localDoc)
                    out[localDoc] = gen?.score(freq, normByte.toLong()) ?: run {
                        val dl = SmallFloat.LENGTH_TABLE[normByte.toInt() and 0xFF]
                        val normInverse = 1.0f / (k1f * ((1.0f - bf) + bf * dl / avgdl))
                        weight - weight / (1.0f + freq * normInverse)
                    }
                }
            }
            out
        }
    }

    /**
     * Searches every segment for its top `k` neighbours and keeps the global top `k`, as Lucene's
     * `TopDocs.merge` does (higher score first, lower doc on ties).
     */
    private fun scoreKnn(query: Query, k: Int, filter: Query?, parentsFilter: Query? = null): Map<Int, Double> {
        val filterDocs = filter?.let { scoreQuery(it).keys }
        val parentDocs = parentsFilter?.let { scoreQuery(it).keys.sorted() }
        val merged = ArrayList<Pair<Int, Float>>()
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            val accepted = filterDocs?.let { all ->
                all.filter { it >= ctx.docBase && it < end }.map { it - ctx.docBase }.toHashSet()
            }
            val parents = parentDocs?.let { all -> all.filter { it >= ctx.docBase && it < end }.map { it - ctx.docBase }.toIntArray() }
            for ((doc, score) in KnnSearch.searchLeaf(ctx.reader, query, accepted, parents)) merged += (ctx.docBase + doc) to score
        }
        val top = merged.sortedWith(compareByDescending<Pair<Int, Float>> { it.second }.thenBy { it.first }).take(k)
        return LinkedHashMap<Int, Double>().apply { for ((doc, score) in top) put(doc, score.toDouble()) }
    }

    private fun scoreVectorSimilarity(query: Query, filter: Query?): Map<Int, Double> {
        val filterDocs = filter?.let { scoreQuery(it).keys }
        val merged = ArrayList<Pair<Int, Float>>()
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            val accepted = filterDocs?.let { all ->
                all.filter { it >= ctx.docBase && it < end }.map { it - ctx.docBase }.toHashSet()
            }
            for ((doc, score) in KnnSearch.searchThresholdLeaf(ctx.reader, query, accepted)) {
                merged += (ctx.docBase + doc) to score
            }
        }
        merged.sortWith(compareByDescending<Pair<Int, Float>> { it.second }.thenBy { it.first })
        return LinkedHashMap<Int, Double>(merged.size * 2).apply {
            for ((doc, score) in merged) put(doc, score.toDouble())
        }
    }

    private fun scoreBayesian(query: BayesianScoreQuery, boost: Float): Map<Int, Double> {
        val inner = if (boost == 1.0f) scoreQuery(query.query) else scoreQuery(BoostQuery(query.query, boost))
        if (inner.isEmpty()) return emptyMap()
        return inner.mapValues { (_, s) -> query.transform(s.toFloat()).toDouble() }
    }

    private fun scoreLogOddsFusion(query: LogOddsFusionQuery, boost: Float): Map<Int, Double> {
        if (query.clauses.isEmpty()) return emptyMap()
        if (query.clauses.size == 1) {
            val single = query.clauses[0]
            return if (boost == 1.0f) scoreQuery(single) else scoreQuery(BoostQuery(single, boost))
        }
        val origWeights = query.weights
        val origMin = query.logitMin
        val origMax = query.logitMax
        val keptIndices = ArrayList<Int>(query.clauses.size)
        for (i in query.clauses.indices) {
            if (query.clauses[i] !is MatchNoDocsQuery) keptIndices.add(i)
        }
        if (keptIndices.isEmpty()) return emptyMap()
        if (keptIndices.size == 1) {
            val single = query.clauses[keptIndices[0]]
            return if (boost == 1.0f) scoreQuery(single) else scoreQuery(BoostQuery(single, boost))
        }
        val filteredWeights = if (origWeights != null) {
            val w = FloatArray(keptIndices.size) { idx -> origWeights[keptIndices[idx]] }
            var sum = 0f
            for (v in w) sum = Float.fromBits((sum + v).toRawBits())
            if (sum > 0f) {
                for (i in w.indices) w[i] = Float.fromBits((w[i] / sum).toRawBits())
            }
            w
        } else {
            null
        }
        val clauseScores = ArrayList<Map<Int, Double>>(keptIndices.size)
        val activeSlotIndices = ArrayList<Int>(keptIndices.size)
        for (slot in keptIndices.indices) {
            val sub = query.clauses[keptIndices[slot]]
            val scores = if (boost == 1.0f) scoreQuery(sub) else scoreQuery(BoostQuery(sub, boost))
            clauseScores.add(scores)
            if (scores.isNotEmpty()) activeSlotIndices.add(slot)
        }
        if (activeSlotIndices.isEmpty()) return emptyMap()
        if (activeSlotIndices.size == 1) {
            return clauseScores[activeSlotIndices[0]]
        }
        val totalClauses = keptIndices.size
        val scalingFactor = Float.fromBits(totalClauses.toDouble().pow(query.alpha.toDouble()).toFloat().toRawBits())
        val allDocs = HashSet<Int>()
        for (slot in activeSlotIndices) allDocs.addAll(clauseScores[slot].keys)
        val out = HashMap<Int, Double>(allDocs.size * 2)
        for (docId in allDocs) {
            var logitSum = 0.0
            for (slot in activeSlotIndices) {
                val subScore = clauseScores[slot][docId] ?: continue
                val origIdx = keptIndices[slot]
                val rawLogit = logOddsLogit(subScore.toFloat())
                val gated = if (origMin != null && origMax != null) {
                    val range = Float.fromBits((origMax[origIdx] - origMin[origIdx]).toRawBits())
                    if (range > 0f) {
                        Float.fromBits(((rawLogit - origMin[origIdx]) / range).toRawBits()).coerceIn(0f, 1f)
                    } else {
                        0.5f
                    }
                } else {
                    logOddsSoftplus(rawLogit)
                }
                logitSum += if (filteredWeights != null) {
                    filteredWeights[slot].toDouble() * gated.toDouble()
                } else {
                    gated.toDouble()
                }
            }
            val scaledLogit = if (filteredWeights != null) {
                val sumF = Float.fromBits(logitSum.toFloat().toRawBits())
                Float.fromBits((sumF * scalingFactor).toRawBits())
            } else {
                val meanF = Float.fromBits((logitSum / totalClauses.toDouble()).toFloat().toRawBits())
                Float.fromBits((meanF * scalingFactor).toRawBits())
            }
            out[docId] = bayesianSigmoid(scaledLogit).toDouble()
        }
        return out
    }

    /** Statistics shared by span scoring and explanation: Lucene's `SpanWeight` sim weight over its (field, term) pairs. */
    private class SpanScoring(
        val field: String,
        val stats: FieldStatsSnapshot,
        val idf: Float,
        val idfDetails: List<Explanation>,
        val allTerms: Set<Pair<String, String>>,
        val gen: SimScorer?,
    )

    private fun spanScoring(query: SpanQuery): SpanScoring? {
        val field = spanScoringField(query)
        val stats = fieldStats(field) ?: return null
        val termCache = HashMap<String, Set<String>>()
        val termsOf = { f: String ->
            termCache.getOrPut(f) {
                val out = HashSet<String>()
                for (ctx in leaves) {
                    val te = ctx.reader.terms(f)?.iterator() ?: continue
                    while (true) {
                        val t = te.next() ?: break
                        if (te.docFreq() > 0) out.add(t)
                    }
                }
                out
            }
        }
        // Lucene keeps the term states in a TreeMap, so the idf sum runs in (field, term) order.
        val scoring = collectSpanFieldTerms(query, termsOf, includeExcludeTerms = false)
            .sortedWith(compareBy<Pair<String, String>> { it.first }.thenBy { it.second })
            .map { Triple(it.first, it.second, globalDocFreq(it.first, it.second)) }
            .filter { it.third > 0 }
        if (scoring.isEmpty()) return null
        var combinedIdf = 0.0
        val details = ArrayList<Explanation>()
        for ((f, t, df) in scoring) {
            combinedIdf += bm25Idf(df, stats.docCount).toDouble()
            details.add(explainIdf("$f:$t", df, stats.docCount))
        }
        val gen = generic?.scorer(
            foldBoost,
            collectionStatistics(field),
            scoring.map { (f, t, df) -> TermStatistics(t, df.toLong(), globalTotalTermFreq(f, t)) },
        )
        return SpanScoring(field, stats, combinedIdf.toFloat(), details, collectSpanFieldTerms(query, termsOf, includeExcludeTerms = true), gen)
    }

    /** The span matches of [query] per local doc of [ctx] (only [onlyDoc] when given), read with payloads when [forcePayloads] or the query needs them. */
    private fun leafSpans(
        query: SpanQuery,
        sc: SpanScoring,
        ctx: LeafReaderContext,
        onlyDoc: Int? = null,
        forcePayloads: Boolean = false,
    ): Map<Int, List<SpanMatch>> {
        val leaf = ctx.reader
        val live = leaf.liveDocs
        val withPayloads = forcePayloads || spanNeedsPayloads(query)
        val docPositions = HashMap<Int, HashMap<Pair<String, String>, List<Int>>>()
        val docPayloads = HashMap<Int, HashMap<Pair<String, String>, List<ByteArray?>>>()
        val enums = HashMap<String, TermsEnum?>()
        fun read(localDoc: Int, ft: Pair<String, String>, postings: PostingsEnum) {
            val freq = postings.freq()
            val pos = ArrayList<Int>(freq)
            val pls = if (withPayloads) ArrayList<ByteArray?>(freq) else null
            repeat(freq) {
                pos.add(postings.nextPosition())
                pls?.add(postings.payload())
            }
            docPositions.getOrPut(localDoc) { HashMap() }[ft] = pos
            if (pls != null) docPayloads.getOrPut(localDoc) { HashMap() }[ft] = pls
        }
        for (ft in sc.allTerms) {
            val te = enums.getOrPut(ft.first) { leaf.terms(ft.first)?.iterator() } ?: continue
            if (!te.seekExact(ft.second)) continue
            val postings = te.postings(if (withPayloads) PostingsEnum.ALL else PostingsEnum.POSITIONS)
            if (onlyDoc != null) {
                if (postings.advance(onlyDoc) == onlyDoc) read(onlyDoc, ft, postings)
                continue
            }
            while (true) {
                val localDoc = postings.nextDoc()
                if (localDoc == DocIdSetIterator.NO_MORE_DOCS) break
                if (live != null && !live.get(localDoc)) continue
                read(localDoc, ft, postings)
            }
        }
        val out = HashMap<Int, List<SpanMatch>>()
        for ((localDoc, positionsMap) in docPositions) {
            val docTerms = HashMap<String, MutableList<String>>()
            for (k in positionsMap.keys) docTerms.getOrPut(k.first) { ArrayList() }.add(k.second)
            val payloadMap = docPayloads[localDoc]
            val spans = evaluateSpans(query, { f, t -> positionsMap[f to t] }, { f -> docTerms[f] ?: emptyList() }, { f, t -> payloadMap?.get(f to t) })
            if (spans.isNotEmpty()) out[localDoc] = spans
        }
        return out
    }

    /** Collects payloads for every span match of [query] across all live documents, in doc and span order. */
    internal fun collectSpanPayloads(query: SpanQuery): List<ByteArray> {
        val collector = PayloadSpanCollector()
        collectSpanPayloads(query, collector)
        return collector.getPayloads()
    }

    /** Feeds every span-leaf posting matching [query] into [collector] across live documents. */
    internal fun collectSpanPayloads(query: SpanQuery, collector: SpanCollector) {
        val sc = spanScoring(query) ?: return
        for (ctx in leaves) {
            val spansByDoc = leafSpans(query, sc, ctx, forcePayloads = true)
            for (localDoc in spansByDoc.keys.sorted()) {
                for (span in spansByDoc.getValue(localDoc)) {
                    for (leaf in span.leaves) {
                        val pl = leaf.payload
                        val singlePosting = object : PostingsEnum() {
                            override fun docID(): Int = localDoc
                            override fun nextDoc(): Int = DocIdSetIterator.NO_MORE_DOCS
                            override fun advance(target: Int): Int = DocIdSetIterator.NO_MORE_DOCS
                            override fun cost(): Long = 1L
                            override fun freq(): Int = 1
                            override fun nextPosition(): Int = leaf.position
                            override fun startOffset(): Int = -1
                            override fun endOffset(): Int = -1
                            override fun payload(): ByteArray? = pl
                        }
                        collector.collectLeaf(singlePosting, leaf.position, leaf.field, leaf.term)
                    }
                }
            }
        }
    }

    /** The score of one document's [spans] for [query]: BM25 (or the configured similarity) over the sloppy frequency, with payload scoring for a [PayloadScoreQuery]. */
    private fun spanDocScore(query: SpanQuery, sc: SpanScoring, spans: List<SpanMatch>, normByte: Byte, boost: Float = foldBoost): Double? {
        val freq = spanSloppyFreq(spans)
        if (freq <= 0.0f) return null
        val spanScore = sc.gen?.score(freq, normByte.toLong()) ?: run {
            val weight = boost * sc.idf
            val dl = SmallFloat.LENGTH_TABLE[normByte.toInt() and 0xFF]
            val normInverse = 1.0f / (k1.toFloat() * ((1.0f - b.toFloat()) + b.toFloat() * dl / sc.stats.avgdl))
            weight - weight / (1.0f + freq * normInverse)
        }
        if (query !is PayloadScoreQuery) return spanScore.toDouble()
        val payload = query.payloadScore(spans)
        return (if (query.includeSpanScore) spanScore * payload else payload).toDouble()
    }

    /** Per-segment scoring for a span query's weight, with statistics and the folded boost fixed now. */
    internal fun spanLeafScoring(query: SpanQuery): ((LeafReaderContext) -> Map<Int, Float>)? {
        val sc = spanScoring(query) ?: return null
        val boost = foldBoost
        return { ctx ->
            val out = HashMap<Int, Float>()
            val docs = leafSpans(query, sc, ctx)
            if (docs.isNotEmpty()) {
                val norms = ctx.reader.norms(sc.field)
                for ((localDoc, spans) in docs) {
                    spanDocScore(query, sc, spans, readNormByte(norms, localDoc), boost)?.let { out[localDoc] = it.toFloat() }
                }
            }
            out
        }
    }

    private fun scoreBoost(query: BoostQuery): Map<Int, Double> {
        // Lucene applies the boost before rounding a function score to float.
        (query.query as? FunctionQuery)?.let { return functionValues.functionQuery(it, query.boost) }
        (query.query as? FunctionScoreQuery)?.let { return functionValues.functionScores(it, query.boost) }
        (query.query as? BayesianScoreQuery)?.let { return scoreBayesian(it, query.boost) }
        (query.query as? LogOddsFusionQuery)?.let { return scoreLogOddsFusion(it, query.boost) }
        (query.query as? ParentsChildrenBlockJoinQuery)?.let { return scoreParentsChildren(it, query.boost) }
        (query.query as? FeatureQuery)?.let { return scoreFeature(it, it.weight * query.boost) }
        (query.query as? LongDistanceFeatureQuery)?.let { return scoreLongDistanceFeature(it, it.weight * query.boost) }
        (query.query as? LatLonPointDistanceFeatureQuery)?.let { return scoreLatLonDistanceFeature(it, it.weight * query.boost) }
        // A query with its own weight takes the boost into its weight, as Lucene's BoostQuery passes it to createWeight.
        val weight = createWeight(rewrite(query.query), ScoreMode.COMPLETE, query.boost)
        if (weight !is LegacyQueryWeight || weight.folds) return collectScores(weight)
        val inner = scoreQuery(query.query)
        if (inner.isEmpty()) return emptyMap()
        val boost = query.boost.toDouble()
        return inner.mapValues { (_, score) -> score * boost }
    }

    private fun scoreParentsChildren(query: ParentsChildrenBlockJoinQuery, boost: Float): Map<Int, Double> {
        val pQ = if (boost == 1.0f) query.parentQuery else BoostQuery(query.parentQuery, boost)
        val cQ = if (boost == 1.0f) query.childQuery else BoostQuery(query.childQuery, boost)
        return JoinSearch.parentsChildren(
            leaves = leaves,
            query = query,
            parentScores = scoreQuery(pQ),
            childScores = scoreQuery(cQ),
            parents = scoreQuery(query.parentsFilter).keys,
        )
    }

    /** Lucene's sandbox `TermAutomatonQuery`: rewrites linear automata or executes multi-term DFA over positions. */
    private fun scoreTermAutomaton(query: TermAutomatonQuery): Map<Int, Double> {
        val rewritten = query.rewrite()
        if (rewritten !== query) return scoreQuery(rewritten)

        val det = query.requireFinished()
        if (det.numStates == 0) return emptyMap()
        val stats = fieldStats(query.field) ?: return emptyMap()

        val presentTerms = ArrayList<Pair<Int, String>>()
        var combinedIdf = 0.0
        for ((termId, term) in query.idToTerm.withIndex()) {
            if (term == null) continue
            val df = globalDocFreq(query.field, term)
            if (df > 0) {
                presentTerms.add(termId to term)
                combinedIdf += bm25Idf(df, stats.docCount).toDouble()
            }
        }
        if (presentTerms.isEmpty()) return emptyMap()

        val idf = combinedIdf.toFloat()
        val avgdl = stats.avgdl
        val k1f = k1.toFloat()
        val bf = b.toFloat()
        val gen = genericScorer(query.field, presentTerms.map { it.second })

        val result = mutableMapOf<Int, Double>()
        for (ctx in leaves) {
            val leaf = ctx.reader
            val terms = leaf.terms(query.field) ?: continue
            val te = terms.iterator()
            val live = leaf.liveDocs
            val docOccurrences = HashMap<Int, MutableList<Pair<Int, Int>>>()

            for ((termId, term) in presentTerms) {
                if (!te.seekExact(term)) continue
                val postings = te.postings(PostingsEnum.POSITIONS)
                while (true) {
                    val localDoc = postings.nextDoc()
                    if (localDoc == DocIdSetIterator.NO_MORE_DOCS) break
                    if (live != null && !live.get(localDoc)) continue
                    val list = docOccurrences.getOrPut(localDoc) { ArrayList() }
                    val freq = postings.freq()
                    for (p in 0 until freq) {
                        list.add(postings.nextPosition() to termId)
                    }
                }
            }
            if (docOccurrences.isEmpty()) continue

            val norms = leaf.norms(query.field)
            for ((localDoc, occurrences) in docOccurrences) {
                val freq = countAutomatonMatches(det, query.anyTermId, occurrences)
                if (freq > 0) {
                    val normByte = readNormByte(norms, localDoc)
                    result[ctx.docBase + localDoc] = gen?.score(freq.toFloat(), normByte.toLong())?.toDouble()
                        ?: bm25Score(idf, freq.toFloat(), normByte, avgdl, k1f, bf)
                }
            }
        }
        return result
    }

    /** Lucene's sandbox `PhraseWildcardQuery`: per-segment term collection with a shared expansion budget. */
    private fun scorePhraseWildcard(query: PhraseWildcardQuery): Map<Int, Double> {
        val field = query.field
        if (query.terms.isEmpty()) return emptyMap()
        if (query.terms.size == 1) {
            return when (val t = query.terms[0]) {
                is PhraseWildcardTerm.Single -> scoreQuery(TermQuery(field, t.term))
                is PhraseWildcardTerm.Multi -> scoreQuery(t.query)
            }
        }
        val segments = leaves.sortedBy { it.reader.terms(field)?.size() ?: 0L }.toMutableList()
        val perSegment = List(query.terms.size) { HashMap<LeafReaderContext, List<String>>() }
        val allTerms = List(query.terms.size) { LinkedHashSet<String>() }
        val termStats = ArrayList<TermStatistics>()
        for ((pos, t) in query.terms.withIndex()) {
            if (t !is PhraseWildcardTerm.Single) continue
            allTerms[pos] += t.term
            var matches = 0
            val it = segments.iterator()
            while (it.hasNext()) {
                val ctx = it.next()
                val found = ctx.reader.terms(field)?.iterator()?.seekExact(t.term) == true
                if (found) {
                    matches++
                    perSegment[pos][ctx] = listOf(t.term)
                } else if (query.segmentOptimizationEnabled) {
                    it.remove()
                }
            }
            val df = globalDocFreq(field, t.term)
            if (df > 0) termStats += TermStatistics(t.term, df.toLong(), globalTotalTermFreq(field, t.term))
            if (matches == 0) return emptyMap()
        }
        var remainingExpansions = query.maxMultiTermExpansions
        var remainingMulti = query.terms.count { it is PhraseWildcardTerm.Multi }
        for ((pos, t) in query.terms.withIndex()) {
            if (t !is PhraseWildcardTerm.Multi) continue
            val maxForTerm = remainingExpansions / remainingMulti
            val stats = LinkedHashMap<String, LongArray>()
            var expansions = 0
            val it = segments.iterator()
            var stop = false
            while (it.hasNext() && !stop) {
                val ctx = it.next()
                var remaining = maxForTerm - expansions
                val collected = ArrayList<String>()
                val te = ctx.reader.terms(field)?.iterator()
                if (te != null) {
                    while (true) {
                        val term = te.next() ?: break
                        if (!matchesMultiTermQuery(t.query, term)) continue
                        if (remaining <= 0) break
                        val st = stats.getOrPut(term) { LongArray(2) }
                        st[0] += te.docFreq().toLong()
                        st[1] += te.totalTermFreq()
                        collected += term
                        remaining--
                    }
                    stop = remaining == 0
                }
                if (collected.isNotEmpty()) {
                    expansions += collected.size
                    perSegment[pos][ctx] = collected
                } else if (query.segmentOptimizationEnabled) {
                    it.remove()
                }
            }
            for ((term, st) in stats) {
                allTerms[pos] += term
                if (st[0] > 0) termStats += TermStatistics(term, st[0], st[1])
            }
            if (expansions == 0) return emptyMap()
            remainingExpansions -= expansions
            remainingMulti--
        }
        val fstats = fieldStats(field) ?: return emptyMap()
        var idfSum = 0.0
        for (ts in termStats) idfSum += bm25Idf(ts.docFreq.toInt(), fstats.docCount).toDouble()
        val phraseIdf = idfSum.toFloat()
        val gen = generic?.scorer(1f, collectionStatistics(field), termStats)
        val k1f = k1.toFloat()
        val bf = b.toFloat()
        val relOffsets = IntArray(query.terms.size) { it }
        val slotKeys = multiPhraseSlotKeys(allTerms.map { it.toList() })
        val result = HashMap<Int, Double>()
        for (ctx in leaves) {
            val leafTerms = perSegment.map { it[ctx] ?: return@map null }
            if (leafTerms.any { it == null }) continue
            val terms = ctx.reader.terms(field) ?: continue
            val slotEnums = leafTerms.map { slot ->
                val subs = slot!!.map { term -> terms.iterator().also { it.seekExact(term) }.postings(PostingsEnum.POSITIONS) }
                if (subs.size == 1) subs[0] else SlotUnionEnum(subs)
            }
            val norms = ctx.reader.norms(field)
            forEachCommonDoc(slotEnums, ctx.reader.liveDocs) { localDoc ->
                val posLists = slotEnums.map { readPositions(it) }
                val freq = if (query.slop == 0) exactPhraseFreq(posLists, relOffsets) else sloppyPhraseFreq(slotKeys, posLists, relOffsets, query.slop)
                if (freq > 0.0f) {
                    val normByte = readNormByte(norms, localDoc)
                    result[ctx.docBase + localDoc] = gen?.score(freq, normByte.toLong())?.toDouble()
                        ?: bm25Score(phraseIdf, freq, normByte, fstats.avgdl, k1f, bf)
                }
            }
        }
        return result
    }

    /** Lucene's `RangeFieldQuery`: documents with any indexed range matching. */
    internal fun rangeFieldLeafDocs(query: RangeFieldQuery): (LeafReaderContext) -> Sequence<Int> = { ctx ->
        val matched = HashSet<Int>()
        ctx.reader.visitPoints(query.field) { doc, packed ->
            if (packed.size == query.packedRange.size && doc !in matched && query.matches(packed)) matched += doc
        }
        matched.asSequence()
    }

    /** Lucene's shape queries: each document's triangles in [field] tested by [match]. */
    internal fun shapeLeafDocs(field: String, match: (Map<Int, List<DecodedTriangle>>) -> Set<Int>): (LeafReaderContext) -> Sequence<Int> = { ctx ->
        val byDoc = HashMap<Int, MutableList<DecodedTriangle>>()
        val found = ctx.reader.visitPoints(field) { doc, packed ->
            if (packed.size == 28) byDoc.getOrPut(doc) { ArrayList() } += DecodedTriangle.decode(packed)
        }
        if (found) match(byDoc).asSequence() else emptySequence()
    }

    /** Lucene's sandbox `CoveringQuery`: at least a per-document number of [CoveringQuery.queries] must match. */
    private fun scoreCovering(query: CoveringQuery): Map<Int, Double> {
        val subs = query.queries.map { scoreQuery(it) }
        val candidates = subs.flatMap { it.keys }.distinct().sorted()
        val minMatch = HashMap<Int, Long>()
        when (val m = query.minimumNumberMatch) {
            is LongValuesSource.Constant -> for (d in candidates) minMatch[d] = maxOf(1L, m.value)
            is LongValuesSource.Field -> {
                var i = 0
                for (ctx in leaves) {
                    val end = ctx.docBase + ctx.reader.maxDoc
                    val dv = ctx.reader.numericDocValues(m.field)
                    while (i < candidates.size && candidates[i] < end) {
                        val d = candidates[i++]
                        if (dv != null && dv.advanceExact(d - ctx.docBase)) minMatch[d] = maxOf(1L, dv.longValue())
                    }
                }
            }
            is LongValuesSource.SumTotalTermFreq -> {
                var total = 0L
                for (ctx in leaves) {
                    val sum = ctx.reader.terms(m.field)?.sumTotalTermFreq() ?: -1L
                    if (sum > 0L) total += sum
                }
                val required = maxOf(1L, total)
                for (d in candidates) minMatch[d] = required
            }
            is LongValuesSource.FromValueSource -> {
                val context = ValueSource.newContext(this)
                m.valueSource.createWeight(context, this)
                var i = 0
                for (ctx in leaves) {
                    val end = ctx.docBase + ctx.reader.maxDoc
                    while (i < candidates.size && candidates[i] < ctx.docBase) i++
                    if (i >= candidates.size || candidates[i] >= end) continue
                    val fv = m.valueSource.getValues(context, ctx)
                    while (i < candidates.size && candidates[i] < end) {
                        val d = candidates[i++]
                        val local = d - ctx.docBase
                        if (fv.exists(local)) minMatch[d] = maxOf(1L, fv.longVal(local))
                    }
                }
            }
        }
        val result = HashMap<Int, Double>()
        for (d in candidates) {
            val required = minMatch[d] ?: continue
            var count = 0
            var score = 0.0
            for (sub in subs) sub[d]?.let { count++; score += it.toFloat() }
            if (count >= required) result[d] = score.toFloat().toDouble()
        }
        return result
    }

    /** Lucene's `FeatureQuery`: [query]'s function of the feature value each document's term frequency encodes. */
    private fun scoreFeature(query: FeatureQuery, weight: Float): Map<Int, Double> {
        val pivot = (query.function as? FeatureFunction.Saturation)?.pivot
            ?: FeatureScoring.pivot(globalDocFreq(query.field, query.feature), globalTotalTermFreq(query.field, query.feature))
        val result = HashMap<Int, Double>()
        for (ctx in leaves) {
            val te = ctx.reader.terms(query.field)?.iterator() ?: continue
            if (!te.seekExact(query.feature)) continue
            val pe = te.postings(PostingsEnum.FREQS)
            val live = ctx.reader.liveDocs
            while (true) {
                val d = pe.nextDoc()
                if (d == DocIdSetIterator.NO_MORE_DOCS) break
                if (live != null && !live.get(d)) continue
                result[ctx.docBase + d] = FeatureScoring.score(query.function, weight, pe.freq(), pivot).toDouble()
            }
        }
        return result
    }

    private fun DocIdSetIterator.docs(): Sequence<Int> = generateSequence { nextDoc().takeIf { it != DocIdSetIterator.NO_MORE_DOCS } }

    internal fun termInSetLeafDocs(query: TermInSetQuery): (LeafReaderContext) -> Sequence<Int> = leafDocs@{ ctx ->
        val te = ctx.reader.terms(query.field)?.iterator() ?: return@leafDocs emptySequence()
        val docs = HashSet<Int>()
        for (t in query.terms) if (te.seekExact(t)) docs.addAll(te.postings(PostingsEnum.NONE).docs())
        docs.sorted().asSequence()
    }

    internal fun fieldExistsLeafDocs(field: String): (LeafReaderContext) -> Sequence<Int> = leafDocs@{ ctx ->
        val r = ctx.reader
        val info = r.fieldInfos.fieldInfo(field) ?: return@leafDocs emptySequence()
        when {
            info.hasNorms -> r.norms(field)?.docs() ?: emptySequence()
            info.vectorDimension > 0 -> r.floatVectorValues(field)?.let { v -> (0 until v.size()).asSequence().map { v.ordToDoc(it) } }
                ?: r.byteVectorValues(field)?.let { v -> (0 until v.size()).asSequence().map { v.ordToDoc(it) } }
                ?: emptySequence()
            info.docValuesType != com.oddlyclever.kucene.store.index.DocValuesType.NONE ->
                (r.sortedNumericDocValues(field) ?: r.numericDocValues(field) ?: r.sortedSetDocValues(field) ?: r.sortedDocValues(field))?.docs()
                    ?: emptySequence()
            else -> throw IllegalStateException("FieldExistsQuery requires that the field indexes norms or doc values")
        }
    }

    internal fun docValuesRangeLeafDocs(query: DocValuesRangeQuery): (LeafReaderContext) -> Sequence<Int> = leafDocs@{ ctx ->
        val multi = ctx.reader.sortedNumericDocValues(query.field)
        if (multi != null) {
            multi.docs().filter { multi.longValues().any { v -> v in query.minValue..query.maxValue } }
        } else {
            val single = ctx.reader.numericDocValues(query.field) ?: return@leafDocs emptySequence()
            single.docs().filter { single.longValue() in query.minValue..query.maxValue }
        }
    }

    internal fun sortedDocValuesRangeLeafDocs(query: SortedDocValuesRangeQuery): (LeafReaderContext) -> Sequence<Int> {
        fun inRange(v: String): Boolean =
            (query.lowerValue == null || compareStringsUtf8(v, query.lowerValue).let { if (query.lowerInclusive) it >= 0 else it > 0 }) &&
                (query.upperValue == null || compareStringsUtf8(v, query.upperValue).let { if (query.upperInclusive) it <= 0 else it < 0 })
        return leafDocs@{ ctx ->
            val multi = ctx.reader.sortedSetDocValues(query.field)
            if (multi != null) {
                multi.docs().filter { multi.stringValues().any(::inRange) }
            } else {
                val single = ctx.reader.sortedDocValues(query.field) ?: return@leafDocs emptySequence()
                single.docs().filter { inRange(single.stringValue()) }
            }
        }
    }

    internal fun sortedNumericDocValuesSetLeafDocs(query: SortedNumericDocValuesSetQuery): (LeafReaderContext) -> Sequence<Int> = leafDocs@{ ctx ->
        if (query.numbers.isEmpty()) return@leafDocs emptySequence()
        val multi = ctx.reader.sortedNumericDocValues(query.field)
        if (multi != null) {
            multi.docs().filter { multi.longValues().any { it in query.numberSet } }
        } else {
            val single = ctx.reader.numericDocValues(query.field) ?: return@leafDocs emptySequence()
            single.docs().filter { single.longValue() in query.numberSet }
        }
    }

    internal fun sortedDocValuesSetLeafDocs(query: SortedDocValuesSetQuery): (LeafReaderContext) -> Sequence<Int> = leafDocs@{ ctx ->
        if (query.values.isEmpty()) return@leafDocs emptySequence()
        val multi = ctx.reader.sortedSetDocValues(query.field)
        if (multi != null) {
            multi.docs().filter { multi.stringValues().any { it in query.valueSet } }
        } else {
            val single = ctx.reader.sortedDocValues(query.field) ?: return@leafDocs emptySequence()
            single.docs().filter { single.stringValue() in query.valueSet }
        }
    }

    internal fun binaryRangeFieldRangeLeafDocs(query: BinaryRangeFieldRangeQuery): (LeafReaderContext) -> Sequence<Int> = leafDocs@{ ctx ->
        val dv = ctx.reader.binaryDocValues(query.field) ?: return@leafDocs emptySequence()
        dv.docs().filter { query.matches(dv.binaryValue()) }
    }

    internal fun shapeDocValuesLeafDocs(
        field: String,
        matches: (ByteArray) -> Boolean,
    ): (LeafReaderContext) -> Sequence<Int> = leafDocs@{ ctx ->
        val dv = ctx.reader.binaryDocValues(field) ?: return@leafDocs emptySequence()
        dv.docs().filter { matches(dv.binaryValue()) }
    }

    /** Lucene's sandbox `CombinedFieldQuery`: BM25 over pseudo statistics and weighted, merged norms. */
    private fun scoreCombinedField(query: CombinedFieldQuery): Map<Int, Double> {
        if (query.terms.isEmpty() || query.fields.isEmpty()) return emptyMap()
        val fields = query.fields.entries.sortedBy { it.key }.associate { it.key to it.value }
        val terms = query.terms.sortedWith { a, b -> compareStringsUtf8(a, b) }
        var withNorms = true
        var withoutNorms = true
        for (ctx in leaves) for (f in fields.keys) {
            val info = ctx.reader.fieldInfos.fieldInfo(f) ?: continue
            withNorms = withNorms && info.hasNorms
            withoutNorms = withoutNorms && !info.hasNorms
        }
        require(withNorms || withoutNorms) {
            "CombinedFieldQuery requires norms to be consistent across fields: some fields cannot  have norms enabled, while others have norms disabled"
        }
        var docFreq = 0
        for (f in fields.keys) for (t in terms) docFreq = maxOf(docFreq, globalDocFreq(f, t))
        if (docFreq == 0) return emptyMap()
        var docCount = 0
        var sumTotalTermFreq = 0L
        for ((f, weight) in fields) {
            var fieldDocs = 0
            var fieldTtf = 0L
            for (ctx in leaves) {
                val t = ctx.reader.terms(f) ?: continue
                fieldDocs += t.docCount()
                fieldTtf += t.sumTotalTermFreq().coerceAtLeast(0L)
            }
            if (fieldDocs == 0 && fieldTtf == 0L) continue
            docCount = maxOf(docCount, fieldDocs)
            sumTotalTermFreq = (sumTotalTermFreq + weight.toDouble() * fieldTtf).toLong()
        }
        val avgdl = (sumTotalTermFreq / docCount.toDouble()).toFloat()
        val idf = bm25Idf(docFreq, docCount)
        var maxDoc = 0L
        var weightedTtf = 0L
        for ((f, weight) in fields) for (t in terms) {
            val ttf = globalTotalTermFreq(f, t)
            if (globalDocFreq(f, t) > 0) weightedTtf = (weightedTtf + weight.toDouble() * ttf).toLong()
        }
        for (f in fields.keys) if (leaves.any { it.reader.terms(f) != null }) maxDoc = maxOf(maxDoc, reader.maxDoc.toLong())
        val gen = generic?.scorer(
            1f,
            CollectionStatistics("pseudo_field", maxDoc, docCount.toLong(), sumTotalTermFreq, -1),
            listOf(TermStatistics("pseudo_term", docFreq.toLong(), maxOf(1L, weightedTtf))),
        )
        val k1f = k1.toFloat()
        val bf = b.toFloat()
        val result = HashMap<Int, Double>()
        for (ctx in leaves) {
            val freqs = HashMap<Int, Float>()
            for ((f, weight) in fields) {
                val te = ctx.reader.terms(f)?.iterator() ?: continue
                for (t in terms) {
                    if (!te.seekExact(t)) continue
                    val pe = te.postings(PostingsEnum.FREQS)
                    while (true) {
                        val d = pe.nextDoc()
                        if (d == DocIdSetIterator.NO_MORE_DOCS) break
                        freqs[d] = (freqs[d] ?: 0f) + weight * pe.freq()
                    }
                }
            }
            if (freqs.isEmpty()) continue
            val norms = fields.mapNotNull { (f, w) -> ctx.reader.norms(f)?.let { it to w } }
            val live = ctx.reader.liveDocs
            for (d in freqs.keys.sorted()) {
                if (live != null && !live.get(d)) continue
                val normByte = if (norms.isEmpty()) SmallFloat.intToByte4(1) else {
                    var normValue = 0f
                    for ((n, w) in norms) if (n.advanceExact(d)) normValue += w * SmallFloat.LENGTH_TABLE[n.longValue().toInt() and 0xFF]
                    SmallFloat.intToByte4(kotlin.math.floor(normValue + 0.5f).toInt())
                }
                result[ctx.docBase + d] = gen?.score(freqs.getValue(d), normByte.toLong())?.toDouble()
                    ?: bm25Score(idf, freqs.getValue(d), normByte, avgdl, k1f, bf).toFloat().toDouble()
            }
        }
        return result
    }

    /** Index-wide statistics for [field], as Lucene's `IndexSearcher.collectionStatistics`. */
    private fun collectionStatistics(field: String): CollectionStatistics {
        var docCount = 0L
        var sumTotalTermFreq = 0L
        for (ctx in leaves) {
            val terms = ctx.reader.terms(field) ?: continue
            docCount += terms.docCount()
            sumTotalTermFreq += terms.sumTotalTermFreq()
        }
        return CollectionStatistics(field, reader.maxDoc.toLong(), docCount, sumTotalTermFreq, -1)
    }

    private fun globalTotalTermFreq(field: String, term: String): Long {
        statsOverride[field to term]?.let { return it.second }
        var ttf = 0L
        for (ctx in leaves) {
            val te = ctx.reader.terms(field)?.iterator() ?: continue
            if (te.seekExact(term)) ttf += te.totalTermFreq()
        }
        return ttf
    }

    /** A scorer for [terms] in [field] from the non-BM25 [similarity], or null when scoring with BM25. */
    private fun genericScorer(field: String, terms: List<String>, boost: Float = foldBoost): SimScorer? {
        val sim = generic ?: return null
        return sim.scorer(boost, collectionStatistics(field), terms.map { TermStatistics(it, globalDocFreq(field, it).toLong(), globalTotalTermFreq(field, it)) })
    }

    private data class FieldStatsSnapshot(val docCount: Int, val avgdl: Float)

    private fun fieldStats(field: String): FieldStatsSnapshot? {
        var docCount = 0
        var totalTermFreq = 0L
        for (ctx in leaves) {
            val terms = ctx.reader.terms(field) ?: continue
            val leafDocs = terms.docCount()
            if (leafDocs > 0) {
                docCount += leafDocs
                totalTermFreq += terms.sumTotalTermFreq().coerceAtLeast(0L)
            }
        }
        if (docCount <= 0) return null
        val avgdl = (totalTermFreq / docCount.toDouble()).toFloat().coerceAtLeast(1.0f)
        return FieldStatsSnapshot(docCount, avgdl)
    }

    /** Documents containing [term] in [field], deleted ones included (Lucene's `IndexReader.docFreq`). */
    internal fun docFreq(field: String, term: String): Int = globalDocFreq(field, term)

    /** Documents with at least one term in [field] (Lucene's `IndexReader.getDocCount`). */
    internal fun docCount(field: String): Int = fieldStats(field)?.docCount ?: 0

    internal fun globalDocFreq(field: String, term: String): Int {
        statsOverride[field to term]?.let { return it.first }
        var df = 0
        for (ctx in leaves) {
            val terms = ctx.reader.terms(field) ?: continue
            val te = terms.iterator()
            if (te.seekExact(term)) {
                df += te.docFreq()
            }
        }
        return df
    }

    private fun bm25Idf(docFreq: Int, docCount: Int): Float =
        ln(1.0 + (docCount - docFreq + 0.5) / (docFreq + 0.5)).toFloat()

    private fun bm25Score(
        idf: Float,
        freq: Float,
        normByte: Byte,
        avgdl: Float,
        k1f: Float,
        bf: Float,
    ): Double {
        val dl = SmallFloat.LENGTH_TABLE[normByte.toInt() and 0xFF]
        val normInverse = 1.0f / (k1f * ((1.0f - bf) + bf * dl / avgdl))
        val weight = foldBoost * idf
        return (weight - weight / (1.0f + freq * normInverse)).toDouble()
    }

    /**
     * The boost that similarity-scored queries evaluated by the old evaluator fold into their weight, as Lucene's
     * similarities fold `boost * idf`; set by [withFoldedBoost] and otherwise `1`.
     */
    private var foldBoost: Float = 1f

    /** Runs [block] with [boost] folded into every similarity weight it computes, then restores the previous boost. */
    internal fun <T> withFoldedBoost(boost: Float, block: () -> T): T {
        val saved = foldBoost
        foldBoost = saved * boost
        try {
            return block()
        } finally {
            foldBoost = saved
        }
    }

    internal fun readNormByte(norms: com.oddlyclever.kucene.store.index.NumericDocValues?, docId: Int): Byte {
        if (norms == null) return SmallFloat.intToByte4(1)
        return if (norms.advanceExact(docId)) norms.longValue().toByte() else SmallFloat.intToByte4(1)
    }

    private fun readPositions(pe: PostingsEnum): List<Int> {
        val freq = pe.freq()
        val list = ArrayList<Int>(freq)
        repeat(freq) {
            list.add(pe.nextPosition())
        }
        return list
    }

    private inline fun forEachCommonDoc(
        enums: List<PostingsEnum>,
        live: com.oddlyclever.kucene.store.index.Bits?,
        onDoc: (Int) -> Unit,
    ) {
        val lead = enums[0]
        var doc = lead.nextDoc()
        outer@ while (doc != DocIdSetIterator.NO_MORE_DOCS) {
            for (i in 1 until enums.size) {
                val other = enums[i]
                val d = if (other.docID() < doc) other.advance(doc) else other.docID()
                if (d == DocIdSetIterator.NO_MORE_DOCS) return
                if (d > doc) {
                    doc = lead.advance(d)
                    continue@outer
                }
            }
            if (live == null || live.get(doc)) {
                onDoc(doc)
            }
            doc = lead.nextDoc()
        }
    }

    internal fun extractWildcardPrefix(pattern: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < pattern.length) {
            when (val ch = pattern[i]) {
                '*', '?' -> return sb.toString()
                '\\' -> {
                    if (i + 1 < pattern.length) {
                        sb.append(pattern[i + 1])
                        i += 2
                    } else {
                        return sb.toString()
                    }
                }
                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        return sb.toString()
    }

    private fun locateLeaf(docId: Int): LeafReaderContext? {
        for (i in leaves.indices.reversed()) {
            val ctx = leaves[i]
            if (docId >= ctx.docBase && docId - ctx.docBase < ctx.reader.maxDoc) {
                return ctx
            }
        }
        return null
    }

    private fun explainLiveDoc(
        query: Query,
        ctx: LeafReaderContext,
        localDoc: Int,
        docId: Int,
    ): Explanation = if (generic != null && (query is TermQuery || query is PhraseQuery || query is MultiPhraseQuery || query is FuzzyQuery || query is SpanQuery)) {
        val score = scoreQuery(query)[docId]
        if (score == null) Explanation.noMatch("$query does not match doc $docId")
        else Explanation.match(score, "score($query) with ${generic::class.simpleName}")
    } else when (query) {
        is MatchAllDocsQuery -> Explanation.match(1.0, "MatchAllDocsQuery")
        is TermQuery -> explainTerm(query.field, query.term, ctx, localDoc, docId, foldBoost)
        is PrefixQuery -> explainMatchingTerms(
            field = query.field,
            ctx = ctx,
            localDoc = localDoc,
            label = "PrefixQuery(${query.field}:${query.prefix}*)",
            seekStart = query.prefix,
            stopAt = { !it.startsWith(query.prefix) },
            matches = { it.startsWith(query.prefix) },
        )
        is WildcardQuery -> {
            val prefix = extractWildcardPrefix(query.pattern)
            explainMatchingTerms(
                field = query.field,
                ctx = ctx,
                localDoc = localDoc,
                label = "WildcardQuery(${query.field}:${query.pattern})",
                seekStart = prefix.takeIf { it.isNotEmpty() },
                stopAt = { prefix.isNotEmpty() && !it.startsWith(prefix) },
                matches = { matchesWildcardPattern(it, query.pattern) },
            )
        }
        is TermRangeQuery -> explainMatchingTerms(
            field = query.field,
            ctx = ctx,
            localDoc = localDoc,
            label = "TermRangeQuery(${query.field}:[${query.lowerTerm ?: "*"} TO ${query.upperTerm ?: "*"}])",
            seekStart = query.lowerTerm,
            stopAt = { term ->
                val upper = query.upperTerm
                upper != null && term.compareTo(upper).let { cmp -> if (query.includeUpper) cmp > 0 else cmp >= 0 }
            },
            matches = { matchesTermRange(it, query.lowerTerm, query.upperTerm, query.includeLower, query.includeUpper) },
        )
        is RegexpQuery -> explainMatchingTerms(
            field = query.field,
            ctx = ctx,
            localDoc = localDoc,
            label = "RegexpQuery(${query.field}:/${query.pattern}/)",
            seekStart = null,
            stopAt = { false },
            matches = { query.matches(it) },
        )
        is AutomatonQuery -> explainMatchingTerms(
            field = query.field,
            ctx = ctx,
            localDoc = localDoc,
            label = query.toString(),
            seekStart = null,
            stopAt = { false },
            matches = { query.matches(it) },
        )
        is LongRangeQuery -> explainPointIterator(
            label = "LongRangeQuery(${query.field}:[${query.minValue}..${query.maxValue}])",
            it = ctx.reader.longPointRange(query.field, query.minValue, query.maxValue),
            localDoc = localDoc,
            docId = docId,
        )
        is DoubleRangeQuery -> explainPointIterator(
            label = "DoubleRangeQuery(${query.field}:[${query.minValue}..${query.maxValue}])",
            it = ctx.reader.doublePointRange(query.field, query.minValue, query.maxValue),
            localDoc = localDoc,
            docId = docId,
        )
        is KnnFloatVectorQuery, is KnnByteVectorQuery, is KnnFloat16VectorQuery,
        is DiversifyingChildrenFloatKnnVectorQuery, is DiversifyingChildrenByteKnnVectorQuery, is DiversifyingChildrenFloat16KnnVectorQuery,
        is SeededKnnVectorQuery, is PatienceKnnVectorQuery -> {
            val score = scoreQuery(query)[docId]
            if (score == null) Explanation.noMatch("$query: doc $docId is not among the nearest neighbours")
            else Explanation.match(score, "$query: vector similarity of doc $docId")
        }
        is FloatVectorSimilarityQuery, is ByteVectorSimilarityQuery, is Float16VectorSimilarityQuery -> {
            val score = scoreQuery(query)[docId]
            if (score == null) Explanation.noMatch("$query: doc $docId does not meet similarity threshold")
            else Explanation.match(score, "$query: vector similarity of doc $docId")
        }
        is BayesianScoreQuery -> {
            val inner = explainLiveDoc(query.query, ctx, localDoc, docId)
            if (!inner.isMatch) {
                inner
            } else {
                val transformed = query.transform(inner.value.toFloat()).toDouble()
                val details = ArrayList<Explanation>(4).apply {
                    add(inner)
                    add(Explanation.match(query.alpha.toDouble(), "alpha, sigmoid steepness"))
                    add(Explanation.match(query.beta.toDouble(), "beta, sigmoid midpoint"))
                    if (query.baseRate > 0f) {
                        add(Explanation.match(query.baseRate.toDouble(), "baseRate, corpus-level relevance prior"))
                    }
                }
                val desc = if (query.baseRate > 0f) {
                    "sigmoid calibration with base rate, computed as sigmoid(alpha * (score - beta) + logit(baseRate)) from:"
                } else {
                    "sigmoid calibration, computed as sigmoid(alpha * (score - beta)) from:"
                }
                Explanation.match(transformed, desc, details)
            }
        }
        is LogOddsFusionQuery -> {
            val subs = query.clauses.map { explainLiveDoc(it, ctx, localDoc, docId) }
            val matchingSubs = subs.filter { it.isMatch }
            if (matchingSubs.isEmpty()) {
                Explanation.noMatch("No matching clause", subs)
            } else {
                val score = scoreQuery(query)[docId]
                if (score == null) {
                    Explanation.noMatch("No matching clause", subs)
                } else {
                    val desc = if (query.weights != null) {
                        "weighted log-odds fusion, computed as sigmoid(weightedLogit * n^alpha) from:"
                    } else {
                        "log-odds fusion, computed as sigmoid(meanLogit * n^alpha) from:"
                    }
                    Explanation.match(score, desc, matchingSubs)
                }
            }
        }
        is MatchNoDocsQuery -> Explanation.noMatch("MatchNoDocsQuery matches no documents")
        is PhraseWildcardQuery -> scoreQuery(query)[docId]?.let { Explanation.match(it, "$query: phrase score of doc $docId") }
            ?: Explanation.noMatch("$query does not match doc $docId")
        is LatLonShapeQuery, is XYShapeQuery, is RangeFieldQuery -> if (docId in scoreQuery(query)) Explanation.match(1.0, "$query") else Explanation.noMatch("$query does not match doc $docId")
        is XYPointQuery -> if (docId in scoreQuery(query)) Explanation.match(1.0, "$query") else Explanation.noMatch("$query does not match doc $docId")
        is CommonTermsQuery -> explainLiveDoc(query.rewrite({ globalDocFreq(query.field, it) }, reader.maxDoc), ctx, localDoc, docId)
        is CoveringQuery, is LongMultiRangeQuery, is DoubleMultiRangeQuery -> scoreQuery(query)[docId]?.let { Explanation.match(it, "$query") }
            ?: Explanation.noMatch("$query does not match doc $docId")
        is FeatureQuery -> scoreQuery(query)[docId]?.let { Explanation.match(it, "$query: feature score of doc $docId") }
            ?: Explanation.noMatch("$query: doc $docId has no feature ${query.feature}")
        is TermInSetQuery, is FieldExistsQuery, is DocValuesRangeQuery, is SortedDocValuesRangeQuery,
        is NumericDocValuesMultiRangeQuery, is SortedDocValuesMultiRangeQuery,
        is SortedNumericDocValuesMultiRangeQuery, is SortedSetDocValuesMultiRangeQuery,
        is MultiRangeQuery,
        is SortedNumericDocValuesSetQuery, is SortedDocValuesSetQuery, is BinaryRangeFieldRangeQuery,
        is LatLonShapeDocValuesQuery, is XYShapeDocValuesQuery ->
            if (docId in scoreQuery(query)) Explanation.match(1.0, "$query") else Explanation.noMatch("$query does not match doc $docId")
        is CombinedFieldQuery -> {
            val score = scoreQuery(query)[docId]
            if (score == null) Explanation.noMatch("$query: no matching term in doc $docId")
            else Explanation.match(score, "$query: BM25F score of doc $docId")
        }
        is IntervalQuery -> {
            val score = scoreQuery(query)[docId]
            if (score == null) Explanation.noMatch("$query: no intervals in doc $docId")
            else Explanation.match(score, "$query: interval score of doc $docId")
        }
        is FunctionQuery ->
            functionValues.functionQuery(query)[docId]?.let { Explanation.match(it, "$query") }
                ?: Explanation.noMatch("$query: doc $docId is not live")
        is FunctionScoreQuery -> {
            val inner = explainLiveDoc(query.query, ctx, localDoc, docId)
            if (!inner.isMatch) inner
            else Explanation.match(functionValues.functionScores(query).getValue(docId), "$query, computed from:", inner)
        }
        is FunctionMatchQuery ->
            if (docId in functionValues.functionMatch(query)) Explanation.match(1.0, "$query")
            else Explanation.noMatch("$query: doc $docId has no value passing the filter")
        is FunctionRangeQuery ->
            functionValues.functionRange(query)[docId]?.let { Explanation.match(it, "$query") }
                ?: Explanation.noMatch("$query: doc $docId is outside range or has no value")
        is TermAutomatonQuery -> {
            val rewritten = query.rewrite()
            if (rewritten !== query) {
                explainLiveDoc(rewritten, ctx, localDoc, docId)
            } else {
                scoreTermAutomaton(query)[docId]?.let {
                    Explanation.match(it, "$query: automaton match score of doc $docId")
                } ?: Explanation.noMatch("$query: No matching terms in the document")
            }
        }
        is DrillDownQuery -> explainLiveDoc(query.toQuery(), ctx, localDoc, docId)
        is JoinQuery, is ToParentBlockJoinQuery, is ToChildBlockJoinQuery -> {
            val score = scoreQuery(query)[docId]
            if (score == null) Explanation.noMatch("$query: doc $docId is not joined")
            else Explanation.match(score, "$query: joined score of doc $docId")
        }
        is LatLonQuery -> query.matcher().let { m ->
            explainPointIterator(
                label = "LatLonQuery(${query.field}:${query.shape})",
                it = ctx.reader.latLonPoints(query.field, m.boxes, m.test),
                localDoc = localDoc,
                docId = docId,
            )
        }
        is PhraseQuery -> explainPhrase(query, ctx, localDoc, docId)
        is MultiPhraseQuery -> explainMultiPhrase(query, ctx, localDoc, docId)
        is BoostQuery -> {
            val weight = createWeight(rewrite(query.query), ScoreMode.COMPLETE, query.boost)
            if (weight !is LegacyQueryWeight || weight.folds) {
                weight.explain(ctx, localDoc)
            } else {
                val inner = explainLiveDoc(query.query, ctx, localDoc, docId)
                if (!inner.isMatch) {
                    Explanation.noMatch("boosted query did not match doc $docId", inner)
                } else {
                    Explanation.match(
                        // Lucene multiplies a boost in float, matching the hit's float score.
                        (inner.value.toFloat() * query.boost).toDouble(),
                        "product of:",
                        inner,
                        Explanation.match(query.boost.toDouble(), "boost"),
                    )
                }
            }
        }
        is ConstantScoreQuery -> {
            val inner = explainLiveDoc(query.query, ctx, localDoc, docId)
            if (inner.isMatch) {
                Explanation.match(1.0, "constant score 1.0 for:", inner)
            } else {
                Explanation.noMatch("ConstantScoreQuery inner query did not match doc $docId", inner)
            }
        }
        is FuzzyQuery -> explainFuzzy(query, ctx, localDoc, docId)
        is SpanQuery -> explainSpan(query, ctx, localDoc, docId)
        is SynonymQuery -> scoreQuery(query)[docId]?.let { Explanation.match(it, "weight($query in $docId) [synonym pseudo-term statistics]") }
            ?: Explanation.noMatch("$query: no synonym term in doc $docId")
        is LongDistanceFeatureQuery, is LatLonPointDistanceFeatureQuery -> scoreQuery(query)[docId]?.let { Explanation.match(it, "$query: distance score of doc $docId") }
            ?: Explanation.noMatch("$query: doc $docId has no value in the field")
        is PointInSetQuery, is LatLonDocValuesQuery, is XYDocValuesQuery, is XYDocValuesPointInGeometryQuery -> if (docId in scoreQuery(query)) Explanation.match(1.0, "$query") else Explanation.noMatch("$query does not match doc $docId")
        is IndexOrDocValuesQuery -> explainLiveDoc(query.indexQuery, ctx, localDoc, docId)
        is MultiTermScoringQuery -> explainLiveDoc(multiTermRewrite(query), ctx, localDoc, docId)
        is NGramPhraseQuery -> explainLiveDoc(query.rewrite(), ctx, localDoc, docId)
        is RescoreTopNQuery -> {
            val top = scoreRescoreTopN(query)
            val score = top[docId]
            if (score != null) {
                Explanation.match(score, "RescoreTopNQuery(${query.query}, n=${query.n})")
            } else {
                Explanation.noMatch("doc $docId not in top ${query.n} of RescoreTopNQuery")
            }
        }
        is NamedQuery -> explainLiveDoc(query.query, ctx, localDoc, docId)
        is HumanReadableQuery -> explainLiveDoc(query.wrappedQuery, ctx, localDoc, docId)
        is NumericJoinQuery, is TermsIncludingScoreQuery, is PointInSetIncludingScoreQuery, is ParentChildrenBlockJoinQuery, is ParentsChildrenBlockJoinQuery -> scoreQuery(query)[docId]?.let { Explanation.match(it, "$query: joined score of doc $docId") }
            ?: Explanation.noMatch("$query: doc $docId is not joined")
        is PointPredicateQuery -> if (docId in scoreQuery(query)) Explanation.match(1.0, "$query") else Explanation.noMatch("$query does not match doc $docId")
        is BlendedTermQuery -> withBlendedStats(query) { explainLiveDoc(blendedRewrite(query), ctx, localDoc, docId) }
        is FuzzyLikeThisQuery -> explainLiveDoc(query.rewrite(this), ctx, localDoc, docId)
        is BooleanQuery -> explainBoolean(query, ctx, localDoc, docId)
        is DisjunctionMaxQuery -> explainDisjunctionMax(query, ctx, localDoc, docId)
        is IndriAndQuery -> {
            val subs = ArrayList<Explanation>()
            var fail = false
            for (c in query.clauses) {
                val e = explainLiveDoc(c.query, ctx, localDoc, docId)
                if (e.isMatch) {
                    subs.add(e)
                } else if (c.occur == Occur.Must) {
                    subs.add(Explanation.noMatch("no match on required clause (${c.query})", e))
                    fail = true
                }
            }
            if (fail) {
                Explanation.noMatch("Failure to meet condition(s) of required/prohibited clause(s)", subs)
            } else {
                val score = scoreQuery(query)[docId]
                if (score != null) {
                    Explanation.match(score, "sum of:", subs)
                } else {
                    Explanation.noMatch("Failure to meet condition(s) of required/prohibited clause(s)", subs)
                }
            }
        }
        is DocAndScoreQuery -> {
            if (reader !== query.contextIdentity) {
                throw IllegalStateException("This DocAndScore query was created by a different reader")
            }
            val found = binarySearchInt(query.internalDocs, 0, query.internalDocs.size, docId)
            if (found < 0) {
                query.noMatchExplainer?.explain(ctx, localDoc, query.size)
                    ?: Explanation.noMatch("Not in top ${query.size} doc(s)")
            } else {
                Explanation.match(query.internalScores[found].toDouble(), "Within top ${query.size} doc(s)")
            }
        }
        is IndexSortSortedNumericDocValuesRangeQuery -> {
            val rewritten = query.rewrite()
            if (rewritten !== query) {
                explainLiveDoc(rewritten, ctx, localDoc, docId)
            } else if (docId in scoreQuery(query)) {
                Explanation.match(1.0, "$query")
            } else {
                Explanation.noMatch("$query does not match doc $docId")
            }
        }
        is MoreLikeThisQuery -> explainLiveDoc(query.rewrite(this), ctx, localDoc, docId)
        else -> explainThroughWeight(query, ctx, localDoc)
    }

    /** Explains a query that is not one of Kucene's own types through its [Query.rewrite] and [Weight.explain]. */
    private fun explainThroughWeight(query: Query, ctx: LeafReaderContext, localDoc: Int): Explanation {
        val rewritten = rewrite(query)
        if (rewritten != query) return explainLiveDoc(rewritten, ctx, localDoc, ctx.docBase + localDoc)
        val weight = createWeight(query, ScoreMode.COMPLETE, 1f)
        if (weight is LegacyQueryWeight) {
            throw UnsupportedOperationException(
                "${query::class.simpleName ?: "Query"} must override Query.createWeight to be searched",
            )
        }
        return weight.explain(ctx, localDoc)
    }

    /** Explains segment-local [localDoc] of [ctx] against one of Kucene's own query types; used by [LegacyQueryWeight]. */
    internal fun explainLeafDoc(query: Query, ctx: LeafReaderContext, localDoc: Int): Explanation =
        explainLiveDoc(query, ctx, localDoc, ctx.docBase + localDoc)

    private fun explainIdf(label: String, docFreq: Int, docCount: Int): Explanation =
        Explanation.match(
            bm25Idf(docFreq, docCount).toDouble(),
            "idf, computed as ln(1 + (N - n + 0.5) / (n + 0.5)) from:",
            Explanation.match(docFreq.toDouble(), "n, number of documents containing $label"),
            Explanation.match(docCount.toDouble(), "N, total number of documents with field"),
        )

    private fun explainBm25Score(
        description: String,
        idf: Float,
        freq: Float,
        normByte: Byte,
        stats: FieldStatsSnapshot,
        idfDetails: List<Explanation>,
        boost: Float = foldBoost,
    ): Explanation {
        val k1f = k1.toFloat()
        val bf = b.toFloat()
        val dl = SmallFloat.LENGTH_TABLE[normByte.toInt() and 0xFF]
        val normInverse = 1.0f / (k1f * ((1.0f - bf) + bf * dl / stats.avgdl))
        val weight = boost * idf
        val score = (weight - weight / (1.0f + freq * normInverse)).toDouble()
        val tf = (1.0f - 1.0f / (1.0f + freq * normInverse)).toDouble()
        val tfExpl = Explanation.match(
            tf,
            "tf, computed as freq / (freq + k1 * (1 - b + b * dl / avgdl)) from:",
            Explanation.match(freq.toDouble(), "freq, occurrences of term within document"),
            Explanation.match(k1f.toDouble(), "k1, term saturation parameter"),
            Explanation.match(bf.toDouble(), "b, length normalization parameter"),
            Explanation.match(dl.toDouble(), "dl, length of field"),
            Explanation.match(stats.avgdl.toDouble(), "avgdl, average length of field"),
        )
        val boostExpl = if (boost == 1f) emptyList() else listOf(Explanation.match(boost.toDouble(), "boost"))
        return Explanation.match(score, description, boostExpl + idfDetails + tfExpl)
    }

    internal fun explainTerm(
        field: String,
        term: String,
        ctx: LeafReaderContext,
        localDoc: Int,
        docId: Int,
        boost: Float,
    ): Explanation {
        if (generic != null) {
            val scoring = termScoring(field, term, boost) ?: return Explanation.noMatch("term($field:$term) not found in index")
            val te = ctx.reader.terms(field)?.iterator()
            if (te == null || !te.seekExact(term)) return Explanation.noMatch("no matching term($field:$term) in doc $docId")
            val postings = te.postings(PostingsEnum.FREQS)
            if (postings.advance(localDoc) != localDoc) return Explanation.noMatch("no matching term($field:$term) in doc $docId")
            val score = scoring(postings.freq().toFloat(), readNormByte(ctx.reader.norms(field), localDoc))
            return Explanation.match(score.toDouble(), "score(${TermQuery(field, term)}) with ${generic::class.simpleName}")
        }
        val stats = fieldStats(field) ?: return Explanation.noMatch("field \"$field\" has no indexed terms")
        val df = globalDocFreq(field, term)
        if (df == 0) return Explanation.noMatch("term($field:$term) not found in index")
        val terms = ctx.reader.terms(field) ?: return Explanation.noMatch("no terms in field \"$field\" for doc $docId")
        val te = terms.iterator()
        if (!te.seekExact(term)) return Explanation.noMatch("no matching term($field:$term) in doc $docId")
        val postings = te.postings(PostingsEnum.FREQS)
        if (postings.advance(localDoc) != localDoc) {
            return Explanation.noMatch("no matching term($field:$term) in doc $docId")
        }
        val normByte = readNormByte(ctx.reader.norms(field), localDoc)
        return explainBm25Score(
            description = "weight($field:$term in $docId)",
            idf = bm25Idf(df, stats.docCount),
            freq = postings.freq().toFloat(),
            normByte = normByte,
            stats = stats,
            idfDetails = listOf(explainIdf("$field:$term", df, stats.docCount)),
            boost = boost,
        )
    }

    /**
     * The per-document score of [term] in [field] with [boost] folded into the weight, as Lucene's similarity
     * scorers do, or `null` when the term does not occur. Statistics are read now, as Lucene's `TermWeight`
     * reads them when it is created.
     */
    internal fun termScoring(field: String, term: String, boost: Float): ((Float, Byte) -> Float)? {
        val stats = fieldStats(field) ?: return null
        val df = globalDocFreq(field, term)
        if (df == 0) return null
        val gen = genericScorer(field, listOf(term), boost)
        if (gen != null) return { freq, norm -> gen.score(freq, norm.toLong()) }
        val weight = boost * bm25Idf(df, stats.docCount)
        val k1f = k1.toFloat()
        val bf = b.toFloat()
        val avgdl = stats.avgdl
        return { freq, norm ->
            val dl = SmallFloat.LENGTH_TABLE[norm.toInt() and 0xFF]
            val normInverse = 1.0f / (k1f * ((1.0f - bf) + bf * dl / avgdl))
            weight - weight / (1.0f + freq * normInverse)
        }
    }

    private fun explainMatchingTerms(
        field: String,
        ctx: LeafReaderContext,
        localDoc: Int,
        label: String,
        seekStart: String?,
        stopAt: (String) -> Boolean,
        matches: (String) -> Boolean,
    ): Explanation {
        val terms = ctx.reader.terms(field) ?: return Explanation.noMatch("$label: field \"$field\" absent in doc ${ctx.docBase + localDoc}")
        val te = terms.iterator()
        if (seekStart != null) {
            if (te.seekCeil(seekStart) == SeekStatus.END) return Explanation.noMatch("$label: no match in doc ${ctx.docBase + localDoc}")
        } else {
            if (te.next() == null) return Explanation.noMatch("$label: no match in doc ${ctx.docBase + localDoc}")
        }
        val matched = ArrayList<String>()
        while (true) {
            val current = te.term()
            if (stopAt(current)) break
            if (matches(current)) {
                val postings = te.postings(PostingsEnum.NONE)
                if (postings.advance(localDoc) == localDoc) matched.add(current)
            }
            if (te.next() == null) break
        }
        return if (matched.isEmpty()) {
            Explanation.noMatch("$label: no matching term in doc ${ctx.docBase + localDoc}")
        } else {
            Explanation.match(1.0, "$label, matched=${matched.joinToString(",")}")
        }
    }

    private fun explainPointIterator(
        label: String,
        it: DocIdSetIterator?,
        localDoc: Int,
        docId: Int,
    ): Explanation {
        if (it == null || it.advance(localDoc) != localDoc) {
            return Explanation.noMatch("$label: doc $docId outside range")
        }
        return Explanation.match(1.0, "$label matched doc $docId")
    }

    private fun explainPhrase(
        query: PhraseQuery,
        ctx: LeafReaderContext,
        localDoc: Int,
        docId: Int,
    ): Explanation {
        if (query.terms.isEmpty()) return Explanation.noMatch("empty PhraseQuery")
        if (query.terms.size == 1) return explainTerm(query.field, query.terms[0], ctx, localDoc, docId, foldBoost)
        val stats = fieldStats(query.field) ?: return Explanation.noMatch("field \"${query.field}\" has no indexed terms")
        var idfSum = 0.0
        val idfDetails = ArrayList<Explanation>(query.terms.size)
        for (term in query.terms) {
            val df = globalDocFreq(query.field, term)
            if (df == 0) return Explanation.noMatch("phrase term(${query.field}:$term) missing from index")
            idfSum += bm25Idf(df, stats.docCount).toDouble()
            idfDetails.add(explainIdf("${query.field}:$term", df, stats.docCount))
        }
        val terms = ctx.reader.terms(query.field) ?: return Explanation.noMatch("no field \"${query.field}\" in segment")
        val posLists = ArrayList<List<Int>>(query.terms.size)
        for (term in query.terms) {
            val te = terms.iterator()
            if (!te.seekExact(term)) return Explanation.noMatch("phrase term(${query.field}:$term) absent in doc $docId")
            val pe = te.postings(PostingsEnum.POSITIONS)
            if (pe.advance(localDoc) != localDoc) return Explanation.noMatch("phrase term(${query.field}:$term) absent in doc $docId")
            posLists.add(readPositions(pe))
        }
        val baseQueryPos = query.positions[0]
        val relOffsets = IntArray(query.positions.size) { query.positions[it] - baseQueryPos }
        val freq = if (query.slop == 0) {
            exactPhraseFreq(posLists, relOffsets)
        } else {
            sloppyPhraseFreq(query.terms, posLists, relOffsets, query.slop)
        }
        if (freq <= 0.0f) return Explanation.noMatch("phrase positions did not match in doc $docId")
        val normByte = readNormByte(ctx.reader.norms(query.field), localDoc)
        return explainBm25Score("weight($query in $docId)", idfSum.toFloat(), freq, normByte, stats, idfDetails)
    }

    private fun explainMultiPhrase(
        query: MultiPhraseQuery,
        ctx: LeafReaderContext,
        localDoc: Int,
        docId: Int,
    ): Explanation {
        if (query.termArrays.isEmpty() || query.termArrays.any { it.isEmpty() }) {
            return Explanation.noMatch("empty MultiPhraseQuery")
        }
        if (query.termArrays.size == 1) {
            return explainBoolean(
                BooleanQuery(query.termArrays[0].map { BooleanClause(TermQuery(query.field, it), Occur.Should) }),
                ctx,
                localDoc,
                docId,
            )
        }
        val stats = fieldStats(query.field) ?: return Explanation.noMatch("field \"${query.field}\" has no indexed terms")
        var idfSum = 0.0
        val idfDetails = ArrayList<Explanation>()
        for (slotTerms in query.termArrays) {
            var slotHasGlobalTerm = false
            for (term in slotTerms) {
                val df = globalDocFreq(query.field, term)
                if (df > 0) {
                    slotHasGlobalTerm = true
                    idfSum += bm25Idf(df, stats.docCount).toDouble()
                    idfDetails.add(explainIdf("${query.field}:$term", df, stats.docCount))
                }
            }
            if (!slotHasGlobalTerm) return Explanation.noMatch("multi-phrase slot $slotTerms has no indexed terms")
        }
        val terms = ctx.reader.terms(query.field) ?: return Explanation.noMatch("no field \"${query.field}\" in segment")
        val posLists = ArrayList<List<Int>>(query.termArrays.size)
        for (slotTerms in query.termArrays) {
            val merged = ArrayList<Int>()
            var hitCount = 0
            for (term in slotTerms) {
                val te = terms.iterator()
                if (!te.seekExact(term)) continue
                val pe = te.postings(PostingsEnum.POSITIONS)
                if (pe.advance(localDoc) == localDoc) {
                    hitCount++
                    repeat(pe.freq()) { merged.add(pe.nextPosition()) }
                }
            }
            if (hitCount == 0) return Explanation.noMatch("multi-phrase slot $slotTerms did not match doc $docId")
            if (hitCount > 1 && merged.size > 1) merged.sort()
            posLists.add(merged)
        }
        val baseQueryPos = query.positions[0]
        val relOffsets = IntArray(query.positions.size) { query.positions[it] - baseQueryPos }
        val freq = if (query.slop == 0) {
            exactPhraseFreq(posLists, relOffsets)
        } else {
            sloppyPhraseFreq(multiPhraseSlotKeys(query.termArrays), posLists, relOffsets, query.slop)
        }
        if (freq <= 0.0f) return Explanation.noMatch("multi-phrase positions did not match doc $docId")
        val normByte = readNormByte(ctx.reader.norms(query.field), localDoc)
        return explainBm25Score("weight($query in $docId)", idfSum.toFloat(), freq, normByte, stats, idfDetails)
    }

    private fun explainFuzzy(
        query: FuzzyQuery,
        ctx: LeafReaderContext,
        localDoc: Int,
        docId: Int,
    ): Explanation {
        if (query.maxEdits == 0) return explainTerm(query.field, query.term, ctx, localDoc, docId, foldBoost)
        val stats = fieldStats(query.field) ?: return Explanation.noMatch("field \"${query.field}\" has no indexed terms")
        val globalTerms = mutableMapOf<String, Int>()
        for (leafCtx in leaves) {
            val te = leafCtx.reader.terms(query.field)?.iterator() ?: continue
            while (true) {
                val t = te.next() ?: break
                val df = te.docFreq()
                if (df > 0) globalTerms[t] = (globalTerms[t] ?: 0) + df
            }
        }
        val topTerms = selectTopFuzzyTerms(globalTerms.entries.asSequence().map { (t, df) -> t to df }, query)
        if (topTerms.isEmpty()) return Explanation.noMatch("no fuzzy candidate terms matched")
        val maxDf = topTerms.maxOf { it.docFreq }
        val blendedIdf = bm25Idf(maxDf, stats.docCount)
        val terms = ctx.reader.terms(query.field) ?: return Explanation.noMatch("no field \"${query.field}\" in doc $docId")
        val normByte = readNormByte(ctx.reader.norms(query.field), localDoc)
        val matches = ArrayList<Explanation>()
        for (cand in topTerms) {
            val te = terms.iterator()
            if (!te.seekExact(cand.term)) continue
            val pe = te.postings(PostingsEnum.FREQS)
            if (pe.advance(localDoc) != localDoc) continue
            val boostDetail = Explanation.match(cand.boost.toDouble(), "fuzzy similarity boost for ${cand.term}")
            matches.add(
                explainBm25Score(
                    description = "weight(${query.field}:${cand.term} in $docId)",
                    idf = blendedIdf * cand.boost,
                    freq = pe.freq().toFloat(),
                    normByte = normByte,
                    stats = stats,
                    idfDetails = listOf(explainIdf("blended(${cand.term})", maxDf, stats.docCount), boostDetail),
                ),
            )
        }
        if (matches.isEmpty()) return Explanation.noMatch("no expanded fuzzy term matched doc $docId")
        val total = matches.sumOf { it.value }.toFloat().toDouble()
        return Explanation.match(total, "sum of:", matches)
    }

    private fun explainSpan(
        query: SpanQuery,
        ctx: LeafReaderContext,
        localDoc: Int,
        docId: Int,
    ): Explanation {
        val sc = spanScoring(query) ?: return Explanation.noMatch("no scoring span terms found in index")
        val spans = leafSpans(query, sc, ctx, localDoc)[localDoc] ?: return Explanation.noMatch("no span match in doc $docId")
        val sloppyFreq = spanSloppyFreq(spans)
        if (sloppyFreq <= 0.0f) return Explanation.noMatch("non-positive span freq in doc $docId")
        val normByte = readNormByte(ctx.reader.norms(sc.field), localDoc)
        val spanExpl = explainBm25Score("weight($query in $docId)", sc.idf, sloppyFreq, normByte, sc.stats, sc.idfDetails)
        if (query !is PayloadScoreQuery) return spanExpl
        val score = spanDocScore(query, sc, spans, normByte) ?: return Explanation.noMatch("no span match in doc $docId")
        val payloadExpl = Explanation.match(query.payloadScore(spans).toDouble(), "${query.function} payload score")
        return if (query.includeSpanScore) Explanation.match(score, "PayloadSpanQuery, product of:", spanExpl, payloadExpl) else payloadExpl
    }

    private fun explainBoolean(
        query: BooleanQuery,
        ctx: LeafReaderContext,
        localDoc: Int,
        docId: Int,
    ): Explanation {
        if (query.clauses.isEmpty()) return Explanation.noMatch("empty BooleanQuery")
        if (query.minimumNumberShouldMatch > 0) {
            val matched = query.clauses.count { it.occur == Occur.Should && explainLiveDoc(it.query, ctx, localDoc, docId).isMatch }
            if (matched < query.minimumNumberShouldMatch) {
                return Explanation.noMatch("$matched SHOULD clauses matched, fewer than minimumNumberShouldMatch ${query.minimumNumberShouldMatch}")
            }
        }
        val mustNots = query.clauses.filter { it.occur == Occur.MustNot }
        for (clause in mustNots) {
            val ex = explainLiveDoc(clause.query, ctx, localDoc, docId)
            if (ex.isMatch) {
                return Explanation.noMatch("match on excluded MUST_NOT clause", ex)
            }
        }
        val musts = query.clauses.filter { it.occur == Occur.Must }
        val filters = query.clauses.filter { it.occur == Occur.Filter }
        val shoulds = query.clauses.filter { it.occur == Occur.Should }
        if (musts.isEmpty() && filters.isEmpty() && shoulds.isEmpty()) {
            return Explanation.noMatch("no positive or filter clauses")
        }

        val subDetails = ArrayList<Explanation>()
        var sum = 0.0
        for (clause in musts) {
            val ex = explainLiveDoc(clause.query, ctx, localDoc, docId)
            if (!ex.isMatch) return Explanation.noMatch("failure to match required MUST clause", ex)
            sum += ex.value
            subDetails.add(ex)
        }
        for (clause in filters) {
            val ex = explainLiveDoc(clause.query, ctx, localDoc, docId)
            if (!ex.isMatch) return Explanation.noMatch("failure to match required FILTER clause", ex)
            subDetails.add(Explanation.match(0.0, "match on filter clause:", ex))
        }
        var shouldMatches = 0
        val shouldDetails = HashSet<Explanation>()
        for (clause in shoulds) {
            val ex = explainLiveDoc(clause.query, ctx, localDoc, docId)
            if (ex.isMatch) {
                shouldMatches++
                sum += ex.value
                subDetails.add(ex)
                shouldDetails.add(ex)
            }
        }
        if (musts.isEmpty() && filters.isEmpty() && shouldMatches == 0) {
            return Explanation.noMatch("no matching SHOULD clauses")
        }
        // Match the search score's float rounding: required clauses and optional SHOULD clauses each score as a
        // float before they are added, as in Lucene's ReqOptSumScorer, unless every SHOULD clause is required.
        if ((musts.isNotEmpty() || filters.isNotEmpty()) && shouldMatches > 0) {
            var required = 0.0
            var optional = 0.0
            for (ex in subDetails) if (ex in shouldDetails) optional += ex.value else required += ex.value
            val msm = query.minimumNumberShouldMatch
            sum = when {
                msm > 0 && msm >= shoulds.size -> required + optional
                msm > 0 -> required + optional.toFloat().toDouble()
                else -> (required.toFloat().toDouble() + optional.toFloat().toDouble()).toFloat().toDouble()
            }
        }
        // A boolean scorer's score is a float, as is Lucene's explanation of it.
        return Explanation.match(sum.toFloat().toDouble(), "sum of:", subDetails)
    }

    private fun explainDisjunctionMax(
        query: DisjunctionMaxQuery,
        ctx: LeafReaderContext,
        localDoc: Int,
        docId: Int,
    ): Explanation {
        val all = query.disjuncts.map { explainLiveDoc(it, ctx, localDoc, docId) }
        val matches = all.filter { it.isMatch }
        if (matches.isEmpty()) return Explanation.noMatch("no matching disjunct", all)
        var maxScore = 0.0
        var sumScores = 0.0
        for (m in matches) {
            sumScores += m.value
            if (m.value > maxScore) maxScore = m.value
        }
        val tie = query.tieBreakerMultiplier.toDouble()
        val combined = (maxScore + (sumScores - maxScore) * tie).toFloat().toDouble()
        return Explanation.match(combined, "max plus ${query.tieBreakerMultiplier} times others of:", matches)
    }

    private class SlotUnionEnum(
        private val subs: List<PostingsEnum>,
    ) : PostingsEnum() {
        private var curDoc = -1
        private val mergedPositions = ArrayList<Int>(16)
        private var posDoc = -2
        private var posIdx = 0

        override fun docID(): Int = curDoc

        override fun nextDoc(): Int {
            if (curDoc == NO_MORE_DOCS) return NO_MORE_DOCS
            var minDoc = NO_MORE_DOCS
            for (sub in subs) {
                val d = if (sub.docID() == curDoc) sub.nextDoc() else sub.docID()
                if (d < minDoc) minDoc = d
            }
            curDoc = minDoc
            return curDoc
        }

        override fun advance(target: Int): Int {
            if (curDoc == NO_MORE_DOCS || target <= curDoc) return curDoc
            var minDoc = NO_MORE_DOCS
            for (sub in subs) {
                val d = if (sub.docID() < target) sub.advance(target) else sub.docID()
                if (d < minDoc) minDoc = d
            }
            curDoc = minDoc
            return curDoc
        }

        override fun freq(): Int {
            if (posDoc != curDoc) {
                mergedPositions.clear()
                posIdx = 0
                for (sub in subs) {
                    if (sub.docID() == curDoc) {
                        repeat(sub.freq()) { mergedPositions.add(sub.nextPosition()) }
                    }
                }
                if (mergedPositions.size > 1) mergedPositions.sort()
                posDoc = curDoc
            }
            return mergedPositions.size
        }

        override fun nextPosition(): Int = mergedPositions[posIdx++]
        override fun startOffset(): Int = -1
        override fun endOffset(): Int = -1
        override fun cost(): Long = subs.sumOf { it.cost() }
    }
}
