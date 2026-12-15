package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.PostingsEnum

/**
 * Lucene's `TermQuery` weight: statistics and the similarity scorer are fixed when the weight is created, with
 * [boost] folded into the score as Lucene's similarities fold it, and each segment is scored from its postings.
 */
internal class TermWeight(
    private val query: TermQuery,
    private val searcher: IndexSearcher,
    private val boost: Float,
    private val scoreMode: ScoreMode = ScoreMode.COMPLETE,
) : Weight(query) {
    private val scoring: ((Float, Byte) -> Float)? = searcher.termScoring(query.field, query.term, boost)

    override fun explain(context: LeafReaderContext, doc: Int): Explanation =
        searcher.explainTerm(query.field, query.term, context, doc, context.docBase + doc, boost)

    override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? {
        val score = scoring ?: return null
        val te = context.reader.terms(query.field)?.iterator() ?: return null
        if (!te.seekExact(query.term)) return null
        val docFreq = te.docFreq()
        return object : ScorerSupplier() {
            override fun get(leadCost: Long): Scorer {
                if (scoreMode == ScoreMode.TOP_SCORES) {
                    // Block impacts give each block's best possible score, so a top-scores search can skip blocks.
                    val simScorer = SimScorer { freq, norm -> score(freq, norm.toByte()) }
                    return TermScorer(te.impacts(PostingsEnum.FREQS), simScorer, context.reader.norms(query.field), topScores = true)
                }
                val postings = te.postings(PostingsEnum.FREQS)
                val norms = context.reader.norms(query.field)
                return object : Scorer() {
                    override fun docID(): Int = postings.docID()

                    override fun iterator(): DocIdSetIterator = postings

                    override fun score(): Float =
                        score(postings.freq().toFloat(), searcher.readNormByte(norms, postings.docID()))
                }
            }

            override fun cost(): Long = docFreq.toLong()
        }
    }

    override fun count(context: LeafReaderContext): Int {
        if (context.reader.liveDocs != null) return -1
        val te = context.reader.terms(query.field)?.iterator() ?: return 0
        return if (te.seekExact(query.term)) te.docFreq() else 0
    }

    override fun isCacheable(ctx: LeafReaderContext): Boolean = true
}

/** A weight scoring every document its [iteratorFor] yields with the constant [score], like Lucene's `ConstantScoreWeight`. */
internal open class ConstantIteratorWeight(
    query: Query,
    private val score: Float,
    private val description: String,
    private val iteratorFor: (LeafReaderContext) -> DocIdSetIterator?,
) : Weight(query) {
    override fun explain(context: LeafReaderContext, doc: Int): Explanation {
        val it = iteratorFor(context)
        return if (it != null && it.advance(doc) == doc) {
            Explanation.match(score.toDouble(), description)
        } else {
            Explanation.noMatch("$description doesn't match id $doc")
        }
    }

    override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? {
        val iterator = iteratorFor(context) ?: return null
        return object : ScorerSupplier() {
            override fun get(leadCost: Long): Scorer = constantScorer(iterator, score)

            override fun cost(): Long = iterator.cost()
        }
    }

    override fun isCacheable(ctx: LeafReaderContext): Boolean = true
}

/** Lucene's `ConstantScoreQuery` weight: the inner query's matches, each scored [boost]. */
internal class ConstantScoreQueryWeight(
    private val query: ConstantScoreQuery,
    private val inner: Weight,
    private val boost: Float,
) : Weight(query) {
    override fun explain(context: LeafReaderContext, doc: Int): Explanation {
        val e = inner.explain(context, doc)
        return if (e.isMatch) {
            Explanation.match(boost.toDouble(), "constant score $boost for:", e)
        } else {
            Explanation.noMatch("ConstantScoreQuery inner query did not match doc ${context.docBase + doc}", e)
        }
    }

    override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? {
        val supplier = inner.scorerSupplier(context) ?: return null
        return object : ScorerSupplier() {
            override fun get(leadCost: Long): Scorer {
                val s = supplier.get(leadCost)
                return object : Scorer() {
                    override fun docID(): Int = s.docID()

                    override fun iterator(): DocIdSetIterator = s.iterator()

                    override fun twoPhaseIterator() = s.twoPhaseIterator()

                    override fun score(): Float = boost

                    override fun getMaxScore(upTo: Int): Float = boost
                }
            }

            override fun cost(): Long = supplier.cost()
        }
    }

    override fun count(context: LeafReaderContext): Int = inner.count(context)

    override fun isCacheable(ctx: LeafReaderContext): Boolean = inner.isCacheable(ctx)
}

/** A [Scorer] returning [score] for every document of [iterator]. */
internal fun constantScorer(iterator: DocIdSetIterator, score: Float): Scorer = object : Scorer() {
    override fun docID(): Int = iterator.docID()

    override fun iterator(): DocIdSetIterator = iterator

    override fun score(): Float = score

    override fun getMaxScore(upTo: Int): Float = score
}

/**
 * Lucene's `BooleanWeight`: each segment combines its clauses' scorers. Required (`Must`, `Filter`) clauses are
 * intersected, `MustNot` clauses excluded, and `Should` clauses either form the match (a pure disjunction) or
 * add to it. Scores add as Lucene's scorers add them: a conjunction or disjunction sums its clauses in double
 * and rounds to float, and required and optional parts are each rounded to float before they are added, as in
 * `ReqOptSumScorer`, unless every `Should` clause is required by `minimumNumberShouldMatch`.
 */
internal class BooleanWeight(
    private val query: BooleanQuery,
    private val searcher: IndexSearcher,
    scoreMode: ScoreMode,
    boost: Float,
) : Weight(query) {
    private val musts = query.clauses.filter { it.occur == Occur.Must }.map { searcher.createWeight(it.query, scoreMode, boost) }
    private val filters = query.clauses.filter { it.occur == Occur.Filter }.map { searcher.createWeight(it.query, ScoreMode.COMPLETE_NO_SCORES, 1f) }
    private val shoulds = query.clauses.filter { it.occur == Occur.Should }.map { searcher.createWeight(it.query, scoreMode, boost) }
    private val mustNots = query.clauses.filter { it.occur == Occur.MustNot }.map { searcher.createWeight(it.query, ScoreMode.COMPLETE_NO_SCORES, 1f) }
    private val minShould = query.minimumNumberShouldMatch

    /** The same query with [boost] passed to each scoring clause, as Lucene's `BooleanWeight` passes it, for [explain]. */
    private val explained: BooleanQuery = if (boost == 1f) query else query.copy(
        clauses = query.clauses.map {
            if (it.occur == Occur.Must || it.occur == Occur.Should) it.copy(query = BoostQuery(it.query, boost)) else it
        },
    )

    override fun explain(context: LeafReaderContext, doc: Int): Explanation =
        searcher.explainLeafDoc(explained, context, doc)

    override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? {
        val required = (musts + filters).map { it.scorer(context) ?: return null }
        val requiredScoring = required.size - filters.size
        val optional = shoulds.mapNotNull { it.scorer(context) }
        val excluded = mustNots.mapNotNull { it.scorer(context) }
        if (required.isEmpty()) {
            if (optional.isEmpty() || optional.size < minShould) return null
        }
        if (minShould > optional.size) return null
        val cost = if (required.isNotEmpty()) required.minOf { it.iterator().cost() } else optional.sumOf { it.iterator().cost() }
        return object : ScorerSupplier() {
            override fun get(leadCost: Long): Scorer = BooleanScorer(required, requiredScoring, optional, excluded, minShould, shoulds.size)

            override fun cost(): Long = cost
        }
    }

    override fun isCacheable(ctx: LeafReaderContext): Boolean =
        (musts + filters + shoulds + mustNots).all { it.isCacheable(ctx) }
}

/** Whether [scorer] matches [doc], advancing it there; [doc] must not be behind the scorer. */
private fun Scorer.matchesAt(doc: Int): Boolean {
    val it = iterator()
    if (it.docID() < doc) it.advance(doc)
    if (it.docID() != doc) return false
    val tp = twoPhaseIterator() ?: return true
    return tp.matches()
}

private class BooleanScorer(
    private val required: List<Scorer>,
    /** The first [requiredScoring] of [required] are `Must` clauses; the rest are `Filter` clauses. */
    private val requiredScoring: Int,
    private val optional: List<Scorer>,
    private val excluded: List<Scorer>,
    private val minShould: Int,
    private val shouldCount: Int,
) : Scorer() {
    private var doc = -1

    private val iterator = object : DocIdSetIterator() {
        override fun docID(): Int = doc

        override fun nextDoc(): Int = advance(doc + 1)

        override fun advance(target: Int): Int {
            var t = target
            while (true) {
                val candidate = nextCandidate(t)
                if (candidate == NO_MORE_DOCS) {
                    doc = NO_MORE_DOCS
                    return doc
                }
                if (accepts(candidate)) {
                    doc = candidate
                    return doc
                }
                t = candidate + 1
            }
        }

        override fun cost(): Long =
            if (required.isNotEmpty()) required.minOf { it.iterator().cost() } else optional.sumOf { it.iterator().cost() }
    }

    /** The collector's minimum competitive score, used to prune a pure disjunction; `0` disables pruning. */
    private var minCompetitive = 0f

    /** Pure disjunctions prune with Lucene's MaxScore: clauses whose block maxima cannot reach [minScore] alone stop leading. */
    override fun setMinCompetitiveScoreValue(minScore: Float) {
        if (required.isEmpty() && minShould == 0) minCompetitive = minScore
    }

    override fun advanceShallow(target: Int): Int =
        if (optional.isEmpty() || required.isNotEmpty()) DocIdSetIterator.NO_MORE_DOCS else optional.minOf { it.advanceShallow(target) }

    override fun getMaxScore(upTo: Int): Float {
        if (required.isNotEmpty() || optional.isEmpty()) return Float.POSITIVE_INFINITY
        var sum = 0.0
        for (s in optional) sum += s.getMaxScore(upTo)
        return sum.toFloat()
    }

    /** The next candidate of a pure disjunction under [minCompetitive], skipping windows no document can win. */
    private fun nextPrunedCandidate(target: Int): Int {
        var t = target
        while (true) {
            if (t == DocIdSetIterator.NO_MORE_DOCS) return t
            var windowEnd = DocIdSetIterator.NO_MORE_DOCS
            val maxima = DoubleArray(optional.size)
            for ((i, s) in optional.withIndex()) {
                val upTo = s.advanceShallow(t)
                if (upTo < windowEnd) windowEnd = upTo
            }
            for ((i, s) in optional.withIndex()) maxima[i] = s.getMaxScore(windowEnd).toDouble()
            val order = optional.indices.sortedBy { maxima[it] }
            var sum = 0.0
            val essential = ArrayList<Scorer>()
            for (i in order) {
                sum += maxima[i]
                // A small slack keeps float rounding from pruning a document that ties the threshold.
                if (sum * (1 + 1e-6) >= minCompetitive) essential.add(optional[i])
            }
            if (essential.isEmpty()) {
                if (windowEnd == DocIdSetIterator.NO_MORE_DOCS) return windowEnd
                t = windowEnd + 1
                continue
            }
            var min = DocIdSetIterator.NO_MORE_DOCS
            for (s in essential) {
                val it = s.iterator()
                val d = if (it.docID() < t) it.advance(t) else it.docID()
                if (d < min) min = d
            }
            if (min <= windowEnd || min == DocIdSetIterator.NO_MORE_DOCS) return min
            t = min
        }
    }

    /** The smallest document at or after [target] that the leading clauses may match. */
    private fun nextCandidate(target: Int): Int {
        if (minCompetitive > 0f && required.isEmpty() && minShould == 0) return nextPrunedCandidate(target)
        if (required.isNotEmpty()) {
            var t = target
            while (true) {
                val lead = required[0].iterator()
                val d = if (lead.docID() < t) lead.advance(t) else lead.docID()
                if (d == DocIdSetIterator.NO_MORE_DOCS) return d
                var agreed = true
                for (i in 1 until required.size) {
                    val it = required[i].iterator()
                    val o = if (it.docID() < d) it.advance(d) else it.docID()
                    if (o != d) {
                        t = o
                        agreed = false
                        break
                    }
                }
                if (agreed) return d
            }
        }
        var min = DocIdSetIterator.NO_MORE_DOCS
        for (s in optional) {
            val it = s.iterator()
            val d = if (it.docID() < target) it.advance(target) else it.docID()
            if (d < min) min = d
        }
        return min
    }

    private fun accepts(candidate: Int): Boolean {
        for (s in required) {
            val tp = s.twoPhaseIterator()
            if (tp != null && !tp.matches()) return false
        }
        if (minShould > 0 || required.isEmpty()) {
            var matched = 0
            for (s in optional) if (s.matchesAt(candidate)) matched++
            if (matched == 0 || matched < minShould) return false
        }
        for (s in excluded) if (s.matchesAt(candidate)) return false
        return true
    }

    override fun docID(): Int = doc

    override fun iterator(): DocIdSetIterator = iterator

    override fun score(): Float {
        var opt = 0.0
        var anyOptional = false
        for (s in optional) {
            if (s.matchesAt(doc)) {
                opt += s.score()
                anyOptional = true
            }
        }
        if (required.isEmpty()) return opt.toFloat()
        var req = 0.0
        for (i in 0 until requiredScoring) req += required[i].score()
        if (!anyOptional) return req.toFloat()
        return when {
            // Every SHOULD clause is required: Lucene scores one conjunction over all of them.
            minShould > 0 && minShould >= shouldCount -> (req + opt).toFloat()
            // A min-should-match scorer joins the conjunction as one float clause.
            minShould > 0 -> (req + opt.toFloat()).toFloat()
            // ReqOptSumScorer adds the required and optional floats.
            else -> req.toFloat() + opt.toFloat()
        }
    }
}

/**
 * A weight whose segments are scored by [leafScores], keyed by segment-local doc id, with statistics fixed when
 * the weight was created; [explainer] explains one segment-local document.
 */
internal class LeafScoresWeight(
    query: Query,
    private val leafScores: ((LeafReaderContext) -> Map<Int, Float>)?,
    private val explainer: (LeafReaderContext, Int) -> Explanation,
) : Weight(query) {
    override fun explain(context: LeafReaderContext, doc: Int): Explanation = explainer(context, doc)

    override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? {
        val scores = leafScores?.invoke(context) ?: return null
        if (scores.isEmpty()) return null
        val docs = scores.keys.sorted().toIntArray()
        val values = DoubleArray(docs.size) { scores.getValue(docs[it]).toDouble() }
        return object : ScorerSupplier() {
            override fun get(leadCost: Long): Scorer = ArrayScorer(docs, values)

            override fun cost(): Long = docs.size.toLong()
        }
    }

    override fun isCacheable(ctx: LeafReaderContext): Boolean = true
}

/** Ascending doc ids as a [DocIdSetIterator]. */
internal fun sortedDocsIterator(docs: IntArray): DocIdSetIterator = object : DocIdSetIterator() {
    private var i = -1

    override fun docID(): Int = if (i < 0) -1 else if (i >= docs.size) NO_MORE_DOCS else docs[i]

    override fun nextDoc(): Int {
        if (i < docs.size) i++
        return docID()
    }

    override fun advance(target: Int): Int {
        while (docID() < target) nextDoc()
        return docID()
    }

    override fun cost(): Long = docs.size.toLong()
}

/**
 * The documents of one segment holding a term of [field] that [matches], enumerating terms from [seekStart] (or
 * the first term) until [stopAt], as Lucene's constant-score multi-term rewrite collects them.
 */
internal fun matchingTermDocs(
    context: LeafReaderContext,
    field: String,
    seekStart: String?,
    stopAt: (String) -> Boolean,
    matches: (String) -> Boolean,
): DocIdSetIterator? {
    val te = context.reader.terms(field)?.iterator() ?: return null
    if (seekStart != null && seekStart.isNotEmpty()) {
        if (te.seekCeil(seekStart) == com.oddlyclever.kucene.store.index.SeekStatus.END) return null
    } else if (te.next() == null) {
        return null
    }
    val hit = BooleanArray(context.reader.maxDoc)
    var any = false
    while (true) {
        val term = te.term()
        if (stopAt(term)) break
        if (matches(term)) {
            val postings = te.postings(PostingsEnum.NONE)
            while (true) {
                val d = postings.nextDoc()
                if (d == DocIdSetIterator.NO_MORE_DOCS) break
                hit[d] = true
                any = true
            }
        }
        if (te.next() == null) break
    }
    if (!any) return null
    return sortedDocsIterator(hit.indices.filter { hit[it] }.toIntArray())
}

/** A constant-score multi-term weight over the terms of [field] selected by [seekStart], [stopAt] and [matches]. */
internal fun multiTermConstantWeight(
    query: Query,
    boost: Float,
    field: String,
    seekStart: String?,
    stopAt: (String) -> Boolean,
    matches: (String) -> Boolean,
): Weight = ConstantIteratorWeight(query, boost, query.toString()) { ctx ->
    matchingTermDocs(ctx, field, seekStart, stopAt, matches)
}

/** A constant-score weight over the documents [leafDocs] yields for each segment, as Lucene's `ConstantScoreWeight`. */
internal fun constantLeafWeight(query: Query, boost: Float, leafDocs: (LeafReaderContext) -> Sequence<Int>): Weight =
    ConstantIteratorWeight(query, boost, query.toString()) { ctx ->
        val docs = leafDocs(ctx).toList().distinct().sorted().toIntArray()
        if (docs.isEmpty()) null else sortedDocsIterator(docs)
    }

/**
 * [inner] presented as [query]'s weight. Explanations and scorers run inside [stats] again, because they can read
 * statistics after the weight was created: an explanation reads them anew, and a query still on the old evaluator
 * scores lazily.
 */
internal class StatsOverrideWeight(
    query: Query,
    private val searcher: IndexSearcher,
    private val stats: Map<Pair<String, String>, Pair<Int, Long>>,
    private val inner: Weight,
) : Weight(query) {
    override fun explain(context: LeafReaderContext, doc: Int): Explanation =
        searcher.withStatsOverride(stats) { inner.explain(context, doc) }

    override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? =
        searcher.withStatsOverride(stats) { inner.scorerSupplier(context) }

    override fun count(context: LeafReaderContext): Int = inner.count(context)

    override fun isCacheable(ctx: LeafReaderContext): Boolean = inner.isCacheable(ctx)
}

/**
 * A weight scoring each segment with [leafScores], which already applies [boost] as Lucene's weight applies it. An
 * explanation is the searcher's unboosted explanation of [query], with the boosted score as its value.
 */
internal fun boostedLeafWeight(
    searcher: IndexSearcher,
    query: Query,
    boost: Float,
    leafScores: (LeafReaderContext) -> Map<Int, Float>,
): Weight = LeafScoresWeight(query, leafScores) { ctx, doc ->
    val e = searcher.explainLeafDoc(query, ctx, doc)
    if (!e.isMatch || boost == 1f) {
        e
    } else {
        val value = leafScores(ctx)[doc]?.toDouble() ?: e.value * boost
        Explanation.match(value, "product of:", e, Explanation.match(boost.toDouble(), "boost"))
    }
}

/**
 * A weight over [scores] computed for the whole index when the weight was created, as Lucene computes a top-N
 * query's hits in `createWeight`, each segment serving its share; [boost] multiplies each score in float.
 */
internal fun precomputedWeight(searcher: IndexSearcher, query: Query, boost: Float, scores: Map<Int, Double>): Weight =
    boostedLeafWeight(searcher, query, boost) { ctx ->
        val out = HashMap<Int, Float>()
        val end = ctx.docBase + ctx.reader.maxDoc
        for ((doc, score) in scores) {
            if (doc >= ctx.docBase && doc < end) out[doc - ctx.docBase] = if (boost == 1f) score.toFloat() else score.toFloat() * boost
        }
        out
    }

/** Every match of [weight] in [ctx]'s segment and its score, keyed by segment-local doc id. */
internal fun leafScoresOf(weight: Weight, ctx: LeafReaderContext): Map<Int, Double> {
    val scorer = weight.scorer(ctx) ?: return emptyMap()
    val out = LinkedHashMap<Int, Double>()
    val it = scorer.iterator()
    val twoPhase = scorer.twoPhaseIterator()
    while (true) {
        val d = it.nextDoc()
        if (d == DocIdSetIterator.NO_MORE_DOCS) break
        if (twoPhase == null || twoPhase.matches()) out[d] = scorer.score().toDouble()
    }
    return out
}

/** Lucene's `DisjunctionMaxQuery` weight: the best disjunct's score plus the others' times the tie-breaker, per segment. */
internal fun disjunctionMaxWeight(searcher: IndexSearcher, query: DisjunctionMaxQuery, scoreMode: ScoreMode, boost: Float): Weight {
    val disjuncts = query.disjuncts.map { searcher.createWeight(it, scoreMode, boost) }
    return boostedLeafWeight(searcher, query, boost) { ctx ->
        disjunctionMaxScores(disjuncts.map { leafScoresOf(it, ctx) }, query.tieBreakerMultiplier).mapValues { it.value.toFloat() }
    }
}
