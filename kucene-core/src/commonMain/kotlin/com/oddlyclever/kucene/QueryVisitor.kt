package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.automaton.CompiledAutomaton


/**
 * Lightweight `(field, term)` pair passed to [QueryVisitor.consumeTerms], corresponding to a
 * term reference without requiring a separate index-writer term type.
 */
public data class QueryTerm(
    public val field: String,
    public val text: String,
)

/**
 * Allows recursive traversal of a [Query] tree, matching Apache Lucene's
 * `org.apache.lucene.search.QueryVisitor`.
 */
public open class QueryVisitor {
    /** Called by leaf queries matching explicit [terms]. */
    public open fun consumeTerms(query: Query, vararg terms: QueryTerm) {}

    /** Called by leaf queries that do not match explicit terms. */
    public open fun visitLeaf(query: Query) {}

    /**
     * Called by a multi-term [query] on [field] with [matcher], which accepts the terms it expands to, like
     * Lucene's `QueryVisitor.consumeTermsMatching`. By default the query is reported as a leaf.
     */
    public open fun consumeTermsMatching(query: Query, field: String, matcher: (String) -> Boolean) {
        visitLeaf(query)
    }

    /** Returns `true` if this visitor is interested in clauses targeting [field]. */
    public open fun acceptField(field: String): Boolean = true

    /**
     * Returns the visitor to use for sub-clauses appearing under [occur] beneath [parent]. By default,
     * [Occur.MustNot] returns [EMPTY_VISITOR] and other occurrences return `this`.
     */
    public open fun getSubVisitor(occur: Occur, parent: Query): QueryVisitor =
        if (occur == Occur.MustNot) EMPTY_VISITOR else this

    public companion object {
        /** A [QueryVisitor] that rejects all fields and performs no actions. */
        public val EMPTY_VISITOR: QueryVisitor = object : QueryVisitor() {
            override fun acceptField(field: String): Boolean = false
        }

        /** Returns a [QueryVisitor] collecting all visited terms into [termSet]. */
        public fun termCollector(termSet: MutableSet<QueryTerm>): QueryVisitor = object : QueryVisitor() {
            override fun consumeTerms(query: Query, vararg terms: QueryTerm) {
                termSet.addAll(terms)
            }
        }
    }
}

/**
 * Visits a [CompiledAutomaton] on [field] for [parent] using [visitor], matching Apache Lucene's
 * `CompiledAutomaton.visit(QueryVisitor, Query, String)`.
 */
public fun CompiledAutomaton.visit(visitor: QueryVisitor, parent: Query, field: String) {
    if (!visitor.acceptField(field)) return
    when (type) {
        CompiledAutomaton.AUTOMATON_TYPE.NONE -> Unit
        CompiledAutomaton.AUTOMATON_TYPE.SINGLE -> {
            val singleBytes = term
            if (singleBytes != null) {
                visitor.consumeTerms(parent, QueryTerm(field, singleBytes.decodeToString()))
            }
        }
        CompiledAutomaton.AUTOMATON_TYPE.ALL -> {
            visitor.consumeTermsMatching(parent, field) { true }
        }
        CompiledAutomaton.AUTOMATON_TYPE.NORMAL -> {
            val runnable = getByteRunnable()
            if (runnable == null) {
                visitor.visitLeaf(parent)
            } else {
                visitor.consumeTermsMatching(parent, field) { text ->
                    var state = 0
                    val bytes = text.encodeToByteArray()
                    for (b in bytes) {
                        state = runnable.step(state, b.toInt() and 0xFF)
                        if (state == -1) return@consumeTermsMatching false
                    }
                    runnable.isAccept(state)
                }
            }
        }
    }
}

private fun Query.visitFieldLeaf(field: String, visitor: QueryVisitor) {
    if (visitor.acceptField(field)) visitor.visitLeaf(this)
}

/**
 * [Query.visit] for Kucene's own query types, which route compound clauses through
 * [QueryVisitor.getSubVisitor] and report leaves through [QueryVisitor.consumeTerms] or
 * [QueryVisitor.visitLeaf]. Any other query is reported as a leaf. Each type moves into its own
 * [Query.visit] override as it moves onto the execution contract of ADR-0004.
 */
internal fun Query.visitBuiltIn(visitor: QueryVisitor): Unit = when (this) {
    is TermQuery -> if (visitor.acceptField(field)) visitor.consumeTerms(this, QueryTerm(field, term)) else Unit
    is PhraseQuery -> if (visitor.acceptField(field) && terms.isNotEmpty()) {
        visitor.consumeTerms(this, *terms.map { QueryTerm(field, it) }.toTypedArray())
    } else Unit
    is MultiPhraseQuery -> if (visitor.acceptField(field)) {
        val expanded = termArrays.flatten().map { QueryTerm(field, it) }
        if (expanded.isNotEmpty()) visitor.consumeTerms(this, *expanded.toTypedArray()) else Unit
    } else Unit
    is PhraseWildcardQuery -> if (visitor.acceptField(field)) {
        val singleTerms = terms.mapNotNull { (it as? PhraseWildcardTerm.Single)?.let { s -> QueryTerm(field, s.term) } }
        if (singleTerms.isNotEmpty()) visitor.consumeTerms(this, *singleTerms.toTypedArray())
        for (part in terms) {
            if (part is PhraseWildcardTerm.Multi) part.query.visit(visitor)
        }
    } else Unit
    is NGramPhraseQuery -> rewrite().visit(visitor)
    is TermInSetQuery -> {
        if (visitor.acceptField(field)) {
            if (terms.size == 1) visitor.consumeTerms(this, QueryTerm(field, terms.single()))
            else if (terms.size > 1) visitor.visitLeaf(this)
        }
        Unit
    }
    is SynonymQuery -> if (visitor.acceptField(field) && terms.isNotEmpty()) {
        visitor.consumeTerms(this, *terms.keys.map { QueryTerm(field, it) }.toTypedArray())
    } else Unit
    is BlendedTermQuery -> {
        val accepted = terms.mapNotNull { (tq, _) ->
            if (visitor.acceptField(tq.field)) QueryTerm(tq.field, tq.term) else null
        }
        if (accepted.isNotEmpty()) visitor.consumeTerms(this, *accepted.toTypedArray()) else Unit
    }
    is CommonTermsQuery -> if (visitor.acceptField(field) && terms.isNotEmpty()) {
        visitor.consumeTerms(this, *terms.map { QueryTerm(field, it) }.toTypedArray())
    } else Unit
    is CombinedFieldQuery -> if (fields.keys.any { visitor.acceptField(it) } && terms.isNotEmpty()) {
        val collected = ArrayList<QueryTerm>()
        for (f in fields.keys) {
            if (visitor.acceptField(f)) {
                for (t in terms) collected.add(QueryTerm(f, t))
            }
        }
        if (collected.isNotEmpty()) visitor.consumeTerms(this, *collected.toTypedArray()) else Unit
    } else Unit
    is BooleanQuery -> {
        for (clause in clauses) {
            clause.query.visit(visitor.getSubVisitor(clause.occur, this))
        }
    }
    is DisjunctionMaxQuery -> {
        val sub = visitor.getSubVisitor(Occur.Should, this)
        for (d in disjuncts) d.visit(sub)
    }
    is BoostQuery -> query.visit(visitor)
    is ConstantScoreQuery -> query.visit(visitor.getSubVisitor(Occur.Filter, this))
    is FunctionScoreQuery -> query.visit(visitor)
    is RescoreTopNQuery -> query.visit(visitor)
    is BayesianScoreQuery -> query.visit(visitor)
    is LogOddsFusionQuery -> {
        val sub = visitor.getSubVisitor(Occur.Should, this)
        for (c in clauses) c.visit(sub)
    }
    is IndriQuery -> {
        for (clause in clauses) clause.query.visit(visitor.getSubVisitor(clause.occur, this))
    }
    is NamedQuery -> query.visit(visitor)
    is HumanReadableQuery -> wrappedQuery.visit(visitor)
    is MultiTermScoringQuery -> query.visit(visitor)
    is IndexOrDocValuesQuery -> {
        indexQuery.visit(visitor)
        dvQuery.visit(visitor)
    }
    is IndexSortSortedNumericDocValuesRangeQuery -> fallbackQuery.visit(visitor)
    is DrillDownQuery -> toQuery().visit(visitor)
    is CoveringQuery -> {
        val sub = visitor.getSubVisitor(Occur.Should, this)
        for (q in queries) q.visit(sub)
    }
    is SpanTermQuery -> if (visitor.acceptField(field)) visitor.consumeTerms(this, QueryTerm(field, term)) else Unit
    is SpanNearQuery -> for (c in clauses) c.visit(visitor)
    is SpanOrQuery -> {
        val sub = visitor.getSubVisitor(Occur.Should, this)
        for (c in clauses) c.visit(sub)
    }
    is SpanNotQuery -> {
        include.visit(visitor)
        exclude.visit(visitor.getSubVisitor(Occur.MustNot, this))
    }
    is SpanFirstQuery -> match.visit(visitor)
    is SpanPositionRangeQuery -> match.visit(visitor)
    is SpanPositionCheckQuery -> match.visit(visitor)
    is SpanContainingQuery -> {
        big.visit(visitor)
        little.visit(visitor)
    }
    is SpanWithinQuery -> {
        big.visit(visitor)
        little.visit(visitor)
    }
    is FieldMaskingSpanQuery -> maskedQuery.visit(visitor)
    is SpanMultiTermQueryWrapper -> query.visit(visitor)
    is PayloadScoreQuery -> wrappedQuery.visit(visitor)
    is SpanPayloadCheckQuery -> match.visit(visitor)
    is JoinQuery -> fromQuery.visit(visitor.getSubVisitor(Occur.Filter, this))
    is NumericJoinQuery -> fromQuery.visit(visitor.getSubVisitor(Occur.Filter, this))
    is TermsIncludingScoreQuery -> visitor.visitLeaf(this)
    is PointInSetIncludingScoreQuery -> visitor.visitLeaf(this)
    is ToParentBlockJoinQuery -> {
        childQuery.visit(visitor)
        parentsFilter.visit(visitor.getSubVisitor(Occur.Filter, this))
    }
    is ToChildBlockJoinQuery -> {
        parentQuery.visit(visitor)
        parentsFilter.visit(visitor.getSubVisitor(Occur.Filter, this))
    }
    is ParentChildrenBlockJoinQuery -> {
        childQuery.visit(visitor)
        parentFilter.visit(visitor.getSubVisitor(Occur.Filter, this))
    }
    is ParentsChildrenBlockJoinQuery -> {
        parentQuery.visit(visitor)
        childQuery.visit(visitor)
        parentsFilter.visit(visitor.getSubVisitor(Occur.Filter, this))
    }
    is KnnFloatVectorQuery -> {
        filter?.visit(visitor.getSubVisitor(Occur.Filter, this))
        visitFieldLeaf(field, visitor)
    }
    is KnnByteVectorQuery -> {
        filter?.visit(visitor.getSubVisitor(Occur.Filter, this))
        visitFieldLeaf(field, visitor)
    }
    is KnnFloat16VectorQuery -> {
        filter?.visit(visitor.getSubVisitor(Occur.Filter, this))
        visitFieldLeaf(field, visitor)
    }
    is FloatVectorSimilarityQuery -> {
        filter?.visit(visitor.getSubVisitor(Occur.Filter, this))
        visitFieldLeaf(field, visitor)
    }
    is ByteVectorSimilarityQuery -> {
        filter?.visit(visitor.getSubVisitor(Occur.Filter, this))
        visitFieldLeaf(field, visitor)
    }
    is Float16VectorSimilarityQuery -> {
        filter?.visit(visitor.getSubVisitor(Occur.Filter, this))
        visitFieldLeaf(field, visitor)
    }
    is SeededKnnVectorQuery -> {
        delegate.visit(visitor)
        seed?.visit(visitor.getSubVisitor(Occur.Should, this)) ?: Unit
    }
    is PatienceKnnVectorQuery -> delegate.visit(visitor)
    is DiversifyingChildrenFloatKnnVectorQuery -> {
        parentsFilter.visit(visitor.getSubVisitor(Occur.Filter, this))
        childFilter?.visit(visitor.getSubVisitor(Occur.Filter, this))
        visitFieldLeaf(field, visitor)
    }
    is DiversifyingChildrenByteKnnVectorQuery -> {
        parentsFilter.visit(visitor.getSubVisitor(Occur.Filter, this))
        childFilter?.visit(visitor.getSubVisitor(Occur.Filter, this))
        visitFieldLeaf(field, visitor)
    }
    is DiversifyingChildrenFloat16KnnVectorQuery -> {
        parentsFilter.visit(visitor.getSubVisitor(Occur.Filter, this))
        childFilter?.visit(visitor.getSubVisitor(Occur.Filter, this))
        visitFieldLeaf(field, visitor)
    }
    is PrefixQuery -> if (visitor.acceptField(field)) visitor.consumeTermsMatching(this, field) { it.startsWith(prefix) } else Unit
    is WildcardQuery -> if (visitor.acceptField(field)) visitor.consumeTermsMatching(this, field) { matchesWildcardPattern(it, pattern) } else Unit
    is RegexpQuery -> if (visitor.acceptField(field)) visitor.consumeTermsMatching(this, field, ::matches) else Unit
    is AutomatonQuery -> compiled.visit(visitor, this, field)
    is FuzzyQuery -> visitFieldLeaf(field, visitor)
    is TermRangeQuery -> if (visitor.acceptField(field)) {
        visitor.consumeTermsMatching(this, field) { matchesTermRange(it, lowerTerm, upperTerm, includeLower, includeUpper) }
    } else Unit
    is LongRangeQuery -> visitFieldLeaf(field, visitor)
    is DoubleRangeQuery -> visitFieldLeaf(field, visitor)
    is FieldExistsQuery -> visitFieldLeaf(field, visitor)
    is FeatureQuery -> visitFieldLeaf(field, visitor)
    is DocValuesRangeQuery -> visitFieldLeaf(field, visitor)
    is SortedDocValuesRangeQuery -> visitFieldLeaf(field, visitor)
    is NumericDocValuesMultiRangeQuery -> visitFieldLeaf(field, visitor)
    is SortedDocValuesMultiRangeQuery -> visitFieldLeaf(field, visitor)
    is SortedNumericDocValuesMultiRangeQuery -> visitFieldLeaf(fieldName, visitor)
    is SortedSetDocValuesMultiRangeQuery -> visitFieldLeaf(fieldName, visitor)
    is MultiRangeQuery -> visitFieldLeaf(field, visitor)
    is SortedNumericDocValuesSetQuery -> visitFieldLeaf(field, visitor)
    is SortedDocValuesSetQuery -> visitFieldLeaf(field, visitor)
    is BinaryRangeFieldRangeQuery -> visitFieldLeaf(field, visitor)
    is PointInSetQuery -> visitFieldLeaf(field, visitor)
    is PointRangeQuery -> visitFieldLeaf(field, visitor)
    is PointPredicateQuery -> visitFieldLeaf(field, visitor)
    is RangeFieldQuery -> visitFieldLeaf(field, visitor)
    is LongMultiRangeQuery -> visitFieldLeaf(field, visitor)
    is DoubleMultiRangeQuery -> visitFieldLeaf(field, visitor)
    is LongDistanceFeatureQuery -> visitFieldLeaf(field, visitor)
    is LatLonPointDistanceFeatureQuery -> visitFieldLeaf(field, visitor)
    is LatLonQuery -> visitFieldLeaf(field, visitor)
    is LatLonDocValuesQuery -> visitFieldLeaf(field, visitor)
    is XYPointQuery -> visitFieldLeaf(field, visitor)
    is XYDocValuesQuery -> visitFieldLeaf(field, visitor)
    is XYDocValuesPointInGeometryQuery -> visitFieldLeaf(field, visitor)
    is LatLonShapeQuery -> visitFieldLeaf(field, visitor)
    is XYShapeQuery -> visitFieldLeaf(field, visitor)
    is LatLonShapeDocValuesQuery -> visitFieldLeaf(field, visitor)
    is XYShapeDocValuesQuery -> visitFieldLeaf(field, visitor)
    is TermAutomatonQuery -> visitFieldLeaf(field, visitor)
    is IntervalQuery -> visitFieldLeaf(field, visitor)
    is MatchAllDocsQuery,
    is MatchNoDocsQuery,
    is FunctionQuery,
    is FunctionMatchQuery,
    is FunctionRangeQuery,
    is DocAndScoreQuery,
    is MoreLikeThisQuery,
    is FuzzyLikeThisQuery -> visitor.visitLeaf(this)
    else -> visitor.visitLeaf(this)
}
