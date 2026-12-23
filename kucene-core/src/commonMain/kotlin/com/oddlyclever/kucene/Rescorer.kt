package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.VectorSimilarityKind

/**
 * Re-scores and re-ranks first-pass [TopDocs] results, matching Apache Lucene's `Rescorer`.
 */
public abstract class Rescorer {
    /** Re-scores [firstPass] results using [searcher], keeping the top [topN] hits. */
    public abstract fun rescore(searcher: IndexSearcher, firstPass: TopDocs, topN: Int): TopDocs

    /**
     * Explains how [docId]'s rescored value was derived from its [firstPassExplanation], matching
     * Lucene's `Rescorer.explain`.
     */
    public abstract fun explain(searcher: IndexSearcher, firstPassExplanation: Explanation, docId: Int): Explanation
}

/**
 * Rescores first-pass hits with a second [query], like Lucene's `QueryRescorer`: each hit's new score is
 * [combine] of its first-pass score and, when the hit matches [query], its [query] score. Hits are then
 * re-ranked by the new score, ties by lower doc id.
 */
public abstract class QueryRescorer(public val query: Query) : Rescorer() {
    /** The new score from [firstPassScore] and, when [secondPassMatches], [secondPassScore] (otherwise `0`). */
    public abstract fun combine(firstPassScore: Float, secondPassMatches: Boolean, secondPassScore: Float): Float

    /** Rescores [firstPass]'s hits, keeping the best [topN]; `totalHits` is carried over unchanged. */
    override fun rescore(searcher: IndexSearcher, firstPass: TopDocs, topN: Int): TopDocs {
        val second = searcher.matchingScores(query)
        val rescored = firstPass.scoreDocs.sortedBy { it.docId }.map { hit ->
            val s = second[hit.docId]
            ScoreDoc(hit.docId, combine(hit.score.toFloat(), s != null, s?.toFloat() ?: 0f))
        }
        val ranked = rescored.sortedWith(compareByDescending<ScoreDoc> { it.score }.thenBy { it.docId }).take(topN)
        return TopDocs(firstPass.totalHits, ranked, firstPass.totalHitsRelation)
    }

    override fun explain(searcher: IndexSearcher, firstPassExplanation: Explanation, docId: Int): Explanation {
        val secondExpl = searcher.explain(query, docId)
        val combined = combine(
            firstPassExplanation.value.toFloat(),
            secondExpl.isMatch,
            if (secondExpl.isMatch) secondExpl.value.toFloat() else 0f,
        ).toDouble()
        val firstSub = Explanation.match(firstPassExplanation.value, "first pass score", listOf(firstPassExplanation))
        val secondSub = if (secondExpl.isMatch) {
            Explanation.match(secondExpl.value, "second pass score", listOf(secondExpl))
        } else {
            Explanation.noMatch("no second pass score")
        }
        return Explanation.match(
            combined,
            "combined first and second pass score using QueryRescorer",
            listOf(firstSub, secondSub),
        )
    }

    public companion object {
        /**
         * Rescores with Lucene's default combination, `firstPassScore + weight * secondPassScore` for hits that
         * match [query], like `QueryRescorer.rescore(searcher, topDocs, query, weight, topN)`.
         */
        public fun rescore(searcher: IndexSearcher, topDocs: TopDocs, query: Query, weight: Double, topN: Int): TopDocs =
            object : QueryRescorer(query) {
                override fun combine(firstPassScore: Float, secondPassMatches: Boolean, secondPassScore: Float): Float =
                    if (secondPassMatches) (firstPassScore + weight * secondPassScore).toFloat() else firstPassScore
            }.rescore(searcher, topDocs, topN)
    }
}

/**
 * Re-orders first-pass [TopDocs] hits according to [sort] while preserving each document's original
 * first-pass score, matching Apache Lucene's `SortRescorer`.
 */
public open class SortRescorer(public val sort: Sort) : Rescorer() {
    override fun rescore(searcher: IndexSearcher, firstPass: TopDocs, topN: Int): TopDocs {
        if (firstPass.scoreDocs.isEmpty() || topN <= 0) {
            return TopDocs(firstPass.scoreDocs.size, emptyList(), firstPass.totalHitsRelation)
        }
        val scoreByDoc = firstPass.scoreDocs.associate { it.docId to it.score.toDouble() }
        val sorted = sortTopDocsAcrossLeaves(searcher.leaves, scoreByDoc, topN, sort, searcher.functionValues)
        val rescored = sorted.scoreDocs.map { ScoreDoc(it.docId, scoreByDoc.getValue(it.docId).toFloat()) }
        return TopDocs(scoreByDoc.size, rescored, firstPass.totalHitsRelation)
    }

    override fun explain(searcher: IndexSearcher, firstPassExplanation: Explanation, docId: Int): Explanation {
        val subs = ArrayList<Explanation>(1 + sort.fields.size)
        subs += Explanation.match(firstPassExplanation.value, "first pass score", listOf(firstPassExplanation))
        for (sf in sort.fields) {
            subs += Explanation.match(0.0, "sort field $sf")
        }
        return Explanation.match(firstPassExplanation.value, "SortRescorer($sort)", subs)
    }
}

/**
 * Re-orders first-pass hits descending by evaluating compiled [expression] with [bindings],
 * matching Apache Lucene's `ExpressionRescorer`.
 */
public class ExpressionRescorer(
    public val expression: Expression,
    public val bindings: Bindings,
) : SortRescorer(Sort(listOf(expression.getSortField(bindings, true)))) {

    override fun explain(searcher: IndexSearcher, firstPassExplanation: Explanation, docId: Int): Explanation {
        val docs = listOf(docId)
        val scores = mapOf(docId to firstPassExplanation.value)
        val exprValue = searcher.functionValues.values(expression.getDoubleValuesSource(bindings), docs, scores)[docId] ?: 0.0
        val details = ArrayList<Explanation>(expression.variables.size + 1)
        for (variable in expression.variables) {
            val vVal = searcher.functionValues.values(bindings.getDoubleValuesSource(variable), docs, scores)[docId] ?: 0.0
            details += Explanation.match(vVal, "$variable = $vVal")
        }
        details += Explanation.match(firstPassExplanation.value, "first pass score", listOf(firstPassExplanation))
        return Explanation.match(exprValue, "$expression, computed from:", details)
    }
}

/**
 * Re-scores first-pass [TopDocs] hits using a [DoubleValuesSource], delegating score combination to
 * [combine], matching Apache Lucene's `DoubleValuesSourceRescorer`.
 */
public abstract class DoubleValuesSourceRescorer(
    public val valuesSource: DoubleValuesSource,
) : Rescorer() {
    /**
     * Combines the [firstPassScore] with [sourceValue] (when [valuePresent] is `true`, otherwise `0.0`).
     */
    protected abstract fun combine(
        firstPassScore: Float,
        valuePresent: Boolean,
        sourceValue: Double,
    ): Float

    override fun rescore(searcher: IndexSearcher, firstPass: TopDocs, topN: Int): TopDocs {
        if (firstPass.scoreDocs.isEmpty() || topN <= 0) {
            return TopDocs(firstPass.totalHits, emptyList(), firstPass.totalHitsRelation)
        }
        val docs = firstPass.scoreDocs.map { it.docId }.distinct().sorted()
        val values = searcher.functionValues.values(valuesSource, docs, scores = null)
        val rescored = firstPass.scoreDocs.map { hit ->
            val present = hit.docId in values
            val v = values[hit.docId] ?: 0.0
            ScoreDoc(
                docId = hit.docId,
                score = combine(hit.score.toFloat(), present, v),
                shardIndex = hit.shardIndex,
            )
        }
        val ranked = rescored
            .sortedWith(compareByDescending<ScoreDoc> { it.score.toFloat() }.thenBy { it.docId })
            .take(topN)
        return TopDocs(firstPass.totalHits, ranked, firstPass.totalHitsRelation)
    }

    override fun explain(searcher: IndexSearcher, firstPassExplanation: Explanation, docId: Int): Explanation {
        val values = searcher.functionValues.values(valuesSource, listOf(docId), scores = null)
        val present = docId in values
        val v = values[docId] ?: 0.0
        val first = Explanation.match(firstPassExplanation.value, "first pass score", listOf(firstPassExplanation))
        val second = if (present) {
            Explanation.match(v, "value from DoubleValuesSource")
        } else {
            Explanation.noMatch("no value in DoubleValuesSource")
        }
        val score = combine(firstPassExplanation.value.toFloat(), present, v).toDouble()
        return Explanation.match(
            score,
            "combined score from firstPass and DoubleValuesSource=$valuesSource",
            listOf(first, second),
        )
    }
}

/**
 * Re-scores every match of [query] with [valuesSource] and retains only the top [n] documents,
 * matching Apache Lucene's `RescoreTopNQuery`.
 */
public data class RescoreTopNQuery(
    public val query: Query,
    public val valuesSource: DoubleValuesSource,
    public val n: Int,
) : Query {
    init {
        require(n >= 1) { "n must be >= 1" }
    }

    /** Rescores the wrapped query's hits and keeps the top [n] when the weight is created, as Lucene's `RescoreTopNQuery` does. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, searcher.scoreRescoreTopN(this))

    public companion object {
        /**
         * Creates a [RescoreTopNQuery] scoring matches using full-precision float vectors in
         * [field], matching Lucene's `RescoreTopNQuery.createFullPrecisionRescorerQuery`.
         */
        public fun createFullPrecisionRescorerQuery(
            inQuery: Query,
            targetVector: FloatArray,
            field: String,
            n: Int,
        ): RescoreTopNQuery =
            RescoreTopNQuery(inQuery, FullPrecisionFloatVectorSimilarityValuesSource(targetVector, field), n)

        /**
         * Creates a [RescoreTopNQuery] scoring matches using full-precision float16 vectors in
         * [field], matching Lucene's `RescoreTopNQuery.createFullPrecisionRescorerQuery`.
         */
        public fun createFullPrecisionRescorerQuery(
            inQuery: Query,
            targetVector: ShortArray,
            field: String,
            n: Int,
        ): RescoreTopNQuery =
            RescoreTopNQuery(inQuery, FullPrecisionFloat16VectorSimilarityValuesSource(targetVector, field), n)

        /**
         * Creates a [RescoreTopNQuery] scoring matches with a [DoubleValuesSource.LateInteraction]
         * field, matching Lucene's `RescoreTopNQuery.createLateInteractionQuery`.
         */
        public fun createLateInteractionQuery(
            query: Query,
            n: Int,
            fieldName: String,
            queryVector: Array<FloatArray>,
            similarity: VectorSimilarityKind = VectorSimilarityKind.COSINE,
        ): RescoreTopNQuery =
            RescoreTopNQuery(query, DoubleValuesSource.LateInteraction(fieldName, queryVector, similarity), n)
    }
}
