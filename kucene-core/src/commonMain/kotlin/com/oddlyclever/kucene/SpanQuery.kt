package com.oddlyclever.kucene

/**
 * Base sealed interface for position-aware queries matching Lucene's `SpanQuery` hierarchy.
 * All clauses combined inside a composite [SpanQuery] must operate on the same [field].
 */
public sealed interface SpanQuery : Query {
    /** Scores each segment's span matches with the span similarity, folding [boost] into its weight as Lucene does. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.withFoldedBoost(boost) {
            LeafScoresWeight(this, searcher.spanLeafScoring(this)) { ctx, doc ->
                searcher.withFoldedBoost(boost) { searcher.explainLeafDoc(this, ctx, doc) }
            }
        }

    /** Indexed field searched by this span query. */
    public val field: String
}

/** Matches single-token occurrences of [term] in [field], producing 1-token spans `[pos, pos + 1)`. */
public data class SpanTermQuery(
    override val field: String,
    public val term: String,
) : SpanQuery

/**
 * Matches spans from [clauses] occurring within [slop] intervening positions of one another,
 * either strictly ordered ([inOrder] = `true`) or in any order ([inOrder] = `false`).
 */
public data class SpanNearQuery(
    public val clauses: List<SpanQuery>,
    public val slop: Int = 0,
    public val inOrder: Boolean = true,
) : SpanQuery {
    init {
        require(clauses.isNotEmpty()) { "SpanNearQuery requires at least one clause" }
        require(slop >= 0) { "slop must be non-negative, got $slop" }
        val firstField = clauses[0].field
        require(clauses.all { it.field == firstField }) { "All SpanNearQuery clauses must share the same field" }
        require(clauses.none { it is SpanGapQuery } || inOrder) { "Gaps can only be added to ordered near queries" }
        require(clauses[0] !is SpanGapQuery) { "A near query cannot start with a gap" }
    }

    override val field: String get() = clauses[0].field

    /** Builds a [SpanNearQuery] clause by clause, like Lucene's `SpanNearQuery.Builder`. */
    public class Builder(private val field: String, private val ordered: Boolean) {
        private val clauses = ArrayList<SpanQuery>()
        private var slop = 0

        /** Adds [clause], which must be on this builder's field. */
        public fun addClause(clause: SpanQuery): Builder = apply {
            require(clause.field == field) { "Cannot add clause $clause to SpanNearQuery for field $field" }
            clauses += clause
        }

        /** Adds a gap of [width] positions, allowed only in an ordered query, like Lucene's `addGap`. */
        public fun addGap(width: Int): Builder = apply {
            require(ordered) { "Gaps can only be added to ordered near queries" }
            clauses += SpanGapQuery(field, width)
        }

        /** Sets the slop. */
        public fun setSlop(slop: Int): Builder = apply { this.slop = slop }

        /** The query built so far. */
        public fun build(): SpanNearQuery = SpanNearQuery(clauses.toList(), slop, ordered)
    }

    public companion object {
        /** A builder for an ordered near query on [field], like Lucene's `SpanNearQuery.newOrderedNearQuery`. */
        public fun newOrderedNearQuery(field: String): Builder = Builder(field, true)

        /** A builder for an unordered near query on [field], like Lucene's `SpanNearQuery.newUnorderedNearQuery`. */
        public fun newUnorderedNearQuery(field: String): Builder = Builder(field, false)
    }
}

/**
 * A gap of [width] positions inside an ordered [SpanNearQuery], like Lucene's `SpanNearQuery.SpanGapQuery`: the
 * next clause must start exactly [width] positions after the previous one ends. It matches nothing on its own.
 */
public data class SpanGapQuery(override val field: String, public val width: Int) : SpanQuery {
    init {
        require(width >= 0) { "width must be non-negative, got $width" }
    }
}

/** How a [SpanMultiTermQueryWrapper] turns matching terms into span terms, like Lucene's `SpanRewriteMethod`. */
public sealed interface SpanRewriteMethod {
    /** Every matching term, like Lucene's `SCORING_SPAN_QUERY_REWRITE`, the default. */
    public data object ScoringSpanQuery : SpanRewriteMethod

    /** At most [size] matching terms, the first in byte order, like Lucene's `TopTermsSpanBooleanQueryRewrite`. */
    public data class TopTerms(public val size: Int) : SpanRewriteMethod {
        init {
            require(size >= 1) { "size must be at least 1, got $size" }
        }
    }
}

/** Matches the union of all spans produced by [clauses]. */
public data class SpanOrQuery(
    public val clauses: List<SpanQuery>,
) : SpanQuery {
    init {
        require(clauses.isNotEmpty()) { "SpanOrQuery requires at least one clause" }
        val firstField = clauses[0].field
        require(clauses.all { it.field == firstField }) { "All SpanOrQuery clauses must share the same field" }
    }

    override val field: String get() = clauses[0].field
}

/**
 * Matches spans from [include] that do not overlap any span from [exclude] expanded by [pre]
 * tokens before and [post] tokens after [include]. Negative [pre]/[post] permit bounded overlap.
 */
public data class SpanNotQuery(
    public val include: SpanQuery,
    public val exclude: SpanQuery,
    public val pre: Int = 0,
    public val post: Int = 0,
) : SpanQuery {
    init {
        require(include.field == exclude.field) { "SpanNotQuery clauses must share the same field" }
    }

    override val field: String get() = include.field
}

/** Matches spans from [match] whose token span `[span.start, span.end)` lies within `[start, end]`. */
public data class SpanPositionRangeQuery(
    public val match: SpanQuery,
    public val start: Int,
    public val end: Int,
) : SpanQuery {
    init {
        require(start >= 0) { "start must be non-negative, got $start" }
        require(end >= start) { "end ($end) must be >= start ($start)" }
    }

    override val field: String get() = match.field
}

/** Matches spans from [match] ending at or before position [end] (`span.end <= end`). */
public data class SpanFirstQuery(
    public val match: SpanQuery,
    public val end: Int,
) : SpanQuery {
    init {
        require(end >= 0) { "end must be non-negative, got $end" }
    }

    override val field: String get() = match.field
}

/**
 * Matches spans of [big] that contain a span of [little], like Lucene's `SpanContainingQuery`. Each
 * [big] span is compared with the first [little] span that starts at or after it, as Lucene does, and
 * both queries' terms contribute to the score's idf.
 */
public data class SpanContainingQuery(
    public val big: SpanQuery,
    public val little: SpanQuery,
) : SpanQuery {
    init {
        require(big.field == little.field) { "big and little not same field" }
    }

    override val field: String get() = big.field
}

/**
 * Matches spans of [little] that lie inside a span of [big], like Lucene's `SpanWithinQuery`. Both
 * queries' terms contribute to the score's idf.
 */
public data class SpanWithinQuery(
    public val big: SpanQuery,
    public val little: SpanQuery,
) : SpanQuery {
    init {
        require(big.field == little.field) { "big and little not same field" }
    }

    override val field: String get() = little.field
}

/**
 * Presents [maskedQuery] as a span query on [maskedField], like Lucene's `FieldMaskingSpanQuery`, so
 * that spans from different fields can be combined in one [SpanNearQuery] or [SpanOrQuery]. Its spans
 * are [maskedQuery]'s, read from that query's own field. On its own it scores exactly as
 * [maskedQuery]; inside a composite span query the composite scores with [maskedField]'s norms and
 * document count, as Lucene does.
 */
public data class FieldMaskingSpanQuery(
    public val maskedQuery: SpanQuery,
    public val maskedField: String,
) : SpanQuery {
    override val field: String get() = maskedField
}

/**
 * Adapts a single-field multi-term [Query] ([PrefixQuery], [WildcardQuery], [FuzzyQuery],
 * [RegexpQuery], [AutomatonQuery], or [TermRangeQuery]) so it can participate in [SpanQuery] composition.
 */
public data class SpanMultiTermQueryWrapper(
    public val query: Query,
    /** How the matching terms become span terms, like Lucene's `SpanMultiTermQueryWrapper.setRewriteMethod`. */
    public val rewriteMethod: SpanRewriteMethod = SpanRewriteMethod.ScoringSpanQuery,
) : SpanQuery {
    /** The wrapped multi-term query, like Lucene's `SpanMultiTermQueryWrapper.getWrappedQuery`. */
    public fun getWrappedQuery(): Query = query

    /** The matching terms of [terms] this wrapper expands to, after its [rewriteMethod]. */
    internal fun expand(terms: Iterable<String>): List<String> {
        val matching = terms.filter { matchesMultiTermQuery(query, it) }
        return when (val m = rewriteMethod) {
            SpanRewriteMethod.ScoringSpanQuery -> matching
            // Lucene's TopTermsRewrite keeps, at equal boosts, the smallest terms in byte order.
            is SpanRewriteMethod.TopTerms -> matching.sortedWith(::compareStringsUtf8).take(m.size)
        }
    }

    init {
        require(
            query is PrefixQuery ||
                query is WildcardQuery ||
                query is FuzzyQuery ||
                query is RegexpQuery ||
                query is AutomatonQuery ||
                query is TermRangeQuery,
        ) {
            "Unsupported query in SpanMultiTermQueryWrapper: $query"
        }
    }

    override val field: String
        get() = when (query) {
            is PrefixQuery -> query.field
            is WildcardQuery -> query.field
            is FuzzyQuery -> query.field
            is RegexpQuery -> query.field
            is AutomatonQuery -> query.field
            is TermRangeQuery -> query.field
            else -> error("Unreachable query type: $query")
        }
}

/**
 * One matched positional interval `[start, end)` with Lucene sloppy [width] (`0` for exact terms
 * and adjacent spans).
 */
public data class SpanMatch(
    public val start: Int,
    public val end: Int,
    public val width: Int,
) : Comparable<SpanMatch> {
    /**
     * The term positions this span is made of, in the order Lucene's `Spans.collect` visits them, with
     * their payloads when the evaluation read payloads. Not part of equality.
     */
    internal var leaves: List<SpanLeaf> = emptyList()

    internal fun withLeaves(leaves: List<SpanLeaf>): SpanMatch = also { it.leaves = leaves }

    override fun compareTo(other: SpanMatch): Int {
        val startCmp = start.compareTo(other.start)
        return if (startCmp != 0) startCmp else end.compareTo(other.end)
    }
}

/** One term occurrence inside a [SpanMatch]: its field, term, position and payload. */
internal class SpanLeaf(val field: String, val term: String, val position: Int, val payload: ByteArray?)

/**
 * Evaluates all [SpanMatch] intervals for [query] in a single document given its per-term sorted
 * position lists [positionsByTerm] and candidate terms [allTermsInDoc]. The positions are those of
 * one field: a [FieldMaskingSpanQuery] reads them as if its masked query searched the same field.
 */
public fun evaluateDocumentSpans(
    query: SpanQuery,
    positionsByTerm: Map<String, List<Int>>,
    allTermsInDoc: Iterable<String> = positionsByTerm.keys,
): List<SpanMatch> = evaluateSpans(query, { _, term -> positionsByTerm[term] }, { allTermsInDoc })

/**
 * Evaluates all [SpanMatch] intervals for [query] in one document, reading a term's sorted positions
 * from [positions] by field and term, and the document's candidate terms of a field from [termsOf].
 */
internal fun evaluateSpans(
    query: SpanQuery,
    positions: (field: String, term: String) -> List<Int>?,
    termsOf: (field: String) -> Iterable<String>,
    payloads: (field: String, term: String) -> List<ByteArray?>? = { _, _ -> null },
): List<SpanMatch> = evalSpans(query, positions, termsOf, payloads)

private fun evalSpans(
    query: SpanQuery,
    positions: (field: String, term: String) -> List<Int>?,
    termsOf: (field: String) -> Iterable<String>,
    payloads: (field: String, term: String) -> List<ByteArray?>?,
): List<SpanMatch> = when (query) {
    is SpanTermQuery -> {
        val list = positions(query.field, query.term) ?: return emptyList()
        val pl = payloads(query.field, query.term)
        list.mapIndexed { i, p -> SpanMatch(p, p + 1, width = 0).withLeaves(listOf(SpanLeaf(query.field, query.term, p, pl?.getOrNull(i)))) }
    }
    is SpanMultiTermQueryWrapper -> {
        val out = ArrayList<SpanMatch>()
        val field = query.field
        for (term in query.expand(termsOf(field))) {
            val list = positions(field, term) ?: continue
            val pl = payloads(field, term)
            for ((i, p) in list.withIndex()) {
                out.add(SpanMatch(p, p + 1, width = 0).withLeaves(listOf(SpanLeaf(field, term, p, pl?.getOrNull(i)))))
            }
        }
        out.sort()
        out
    }
    is SpanOrQuery -> {
        val out = ArrayList<SpanMatch>()
        for (clause in query.clauses) {
            out.addAll(evalSpans(clause, positions, termsOf, payloads))
        }
        out.sort()
        out
    }
    is SpanNearQuery -> {
        // A gap clause has no spans of its own: the ordered evaluation places it at the previous clause's end.
        val subSpans: List<List<SpanMatch>?> = query.clauses.map { clause ->
            if (clause is SpanGapQuery) null else evalSpans(clause, positions, termsOf, payloads).ifEmpty { return emptyList() }
        }
        if (subSpans.size == 1) {
            subSpans[0]!!
        } else if (query.inOrder) {
            evaluateNearOrdered(subSpans, query.clauses.map { (it as? SpanGapQuery)?.width ?: 0 }, query.slop)
        } else {
            evaluateNearUnordered(subSpans.map { it!! }, query.slop)
        }
    }
    is SpanGapQuery -> emptyList()
    is SpanNotQuery -> {
        val includeSpans = evalSpans(query.include, positions, termsOf, payloads)
        if (includeSpans.isEmpty()) return emptyList()
        val excludeSpans = evalSpans(query.exclude, positions, termsOf, payloads)
        if (excludeSpans.isEmpty()) return includeSpans
        val out = ArrayList<SpanMatch>(includeSpans.size)
        var exIdx = 0
        for (cand in includeSpans) {
            while (exIdx < excludeSpans.size && excludeSpans[exIdx].end <= cand.start - query.pre) {
                exIdx++
            }
            if (exIdx >= excludeSpans.size || excludeSpans[exIdx].start - query.post >= cand.end) {
                out.add(cand)
            }
        }
        out
    }
    is SpanPositionRangeQuery -> {
        evalSpans(query.match, positions, termsOf, payloads)
            .filter { it.start >= query.start && it.end <= query.end }
    }
    is SpanFirstQuery -> {
        evalSpans(query.match, positions, termsOf, payloads)
            .filter { it.end <= query.end }
    }
    is SpanContainingQuery -> {
        val big = evalSpans(query.big, positions, termsOf, payloads)
        val little = if (big.isEmpty()) emptyList() else evalSpans(query.little, positions, termsOf, payloads)
        val out = ArrayList<SpanMatch>()
        var li = 0
        for (b in big) {
            // Lucene advances the little spans monotonically and tests only the first one starting at or after b.
            while (li < little.size && little[li].start < b.start) li++
            if (li >= little.size) break
            if (b.end >= little[li].end) out.add(SpanMatch(b.start, b.end, b.width).withLeaves(b.leaves + little[li].leaves))
        }
        out
    }
    is SpanWithinQuery -> {
        val big = evalSpans(query.big, positions, termsOf, payloads)
        val little = if (big.isEmpty()) emptyList() else evalSpans(query.little, positions, termsOf, payloads)
        val out = ArrayList<SpanMatch>()
        var bi = 0
        for (l in little) {
            // Lucene advances the big spans monotonically until one ends at or after l, then tests its start.
            while (bi < big.size && big[bi].end < l.end) bi++
            if (bi >= big.size) break
            if (big[bi].start <= l.start) out.add(SpanMatch(l.start, l.end, l.width).withLeaves(big[bi].leaves + l.leaves))
        }
        out
    }
    is FieldMaskingSpanQuery -> evalSpans(query.maskedQuery, positions, termsOf, payloads)
    is PayloadScoreQuery -> evalSpans(query.wrappedQuery, positions, termsOf, payloads)
    is SpanPayloadCheckQuery -> evalSpans(query.match, positions, termsOf, payloads).filter { query.accepts(it.leaves) }
    is SpanPositionCheckQuery -> filterByPositionCheck(query, evalSpans(query.match, positions, termsOf, payloads))
}

private fun filterByPositionCheck(
    query: SpanPositionCheckQuery,
    candidates: List<SpanMatch>,
): List<SpanMatch> {
    if (candidates.isEmpty()) return emptyList()
    val out = ArrayList<SpanMatch>(candidates.size)
    var curIdx = 0
    val adapter = object : Spans() {
        override fun docID(): Int = 0
        override fun nextDoc(): Int = NO_MORE_DOCS
        override fun advance(target: Int): Int = NO_MORE_DOCS
        override fun cost(): Long = candidates.size.toLong()
        override fun nextStartPosition(): Int = NO_MORE_POSITIONS
        override fun startPosition(): Int = candidates[curIdx].start
        override fun endPosition(): Int = candidates[curIdx].end
        override fun width(): Int = candidates[curIdx].width
        override fun collect(collector: SpanCollector) {}
        override fun positionsCost(): Float = 1f
    }
    for (i in candidates.indices) {
        curIdx = i
        when (query.acceptPosition(adapter)) {
            FilterSpans.AcceptStatus.YES -> out.add(candidates[i])
            FilterSpans.AcceptStatus.NO -> continue
            FilterSpans.AcceptStatus.NO_MORE_IN_CURRENT_DOC -> break
        }
    }
    return out
}

private fun evaluateNearOrdered(subSpans: List<List<SpanMatch>?>, gapWidths: List<Int>, allowedSlop: Int): List<SpanMatch> {
    val out = ArrayList<SpanMatch>()
    val indices = IntArray(subSpans.size)
    val chosenSpans = arrayOfNulls<SpanMatch>(subSpans.size)
    for (first in subSpans[0]!!) {
        chosenSpans[0] = first
        var prevEnd = first.end
        var matchWidth = 0
        var exhausted = false
        for (i in 1 until subSpans.size) {
            val list = subSpans[i]
            if (list == null) {
                // Lucene's GapSpans: a span of the gap's width starting where the previous clause ended.
                val gap = SpanMatch(prevEnd, prevEnd + gapWidths[i], width = 0).withLeaves(emptyList())
                chosenSpans[i] = gap
                prevEnd = gap.end
                continue
            }
            var idx = indices[i]
            while (idx < list.size && list[idx].start < prevEnd) {
                idx++
            }
            indices[i] = idx
            if (idx >= list.size) {
                exhausted = true
                break
            }
            val chosen = list[idx]
            chosenSpans[i] = chosen
            matchWidth += chosen.start - prevEnd
            prevEnd = chosen.end
        }
        if (exhausted) break
        if (matchWidth <= allowedSlop) {
            out.add(SpanMatch(start = first.start, end = prevEnd, width = matchWidth).withLeaves(chosenSpans.flatMap { it!!.leaves }))
        }
    }
    return out
}

private class SpanCursor(val spans: List<SpanMatch>) {
    var idx = 0
    val cur: SpanMatch get() = spans[idx]
}

/**
 * Lucene's `NearSpansUnordered`: a priority queue of the clauses' current spans, ordered by start then
 * end, whose top advances until the window fits [allowedSlop]. Ties keep Lucene's heap order, which
 * decides the matches when clauses share positions (as masked fields can).
 */
private fun evaluateNearUnordered(subSpans: List<List<SpanMatch>>, allowedSlop: Int): List<SpanMatch> {
    val cursors = ArrayList<SpanCursor>(subSpans.size)
    val window = LucenePriorityQueue<SpanCursor>(subSpans.size) { a, b ->
        if (a.cur.start == b.cur.start) a.cur.end < b.cur.end else a.cur.start < b.cur.start
    }
    var maxEnd = -1
    var totalSpanLength = 0
    for (list in subSpans) {
        val c = SpanCursor(list)
        cursors.add(c)
        window.add(c)
        if (c.cur.end > maxEnd) maxEnd = c.cur.end
        totalSpanLength += c.cur.end - c.cur.start
    }
    val out = ArrayList<SpanMatch>()
    while (true) {
        val top = window.top()!!
        if (maxEnd - top.cur.start - totalSpanLength <= allowedSlop) {
            out.add(SpanMatch(start = top.cur.start, end = maxEnd, width = maxEnd - top.cur.start).withLeaves(cursors.flatMap { it.cur.leaves }))
        }
        if (top.idx + 1 >= top.spans.size) break
        totalSpanLength -= top.cur.end - top.cur.start
        top.idx++
        totalSpanLength += top.cur.end - top.cur.start
        if (top.cur.end > maxEnd) maxEnd = top.cur.end
        window.updateTop()
    }
    return out
}

internal fun matchesMultiTermQuery(query: Query, term: String): Boolean = when (query) {
    is PrefixQuery -> term.startsWith(query.prefix)
    is WildcardQuery -> matchesWildcardPattern(term, query.pattern)
    is FuzzyQuery -> query.matches(term)
    is RegexpQuery -> query.matches(term)
    is AutomatonQuery -> query.matches(term)
    is TermRangeQuery -> matchesTermRange(term, query.lowerTerm, query.upperTerm, query.includeLower, query.includeUpper)
    else -> false
}

/**
 * Collects all terms contributing IDF statistics for [query] in Lucene `SpanWeight` order
 * (`include` only for [SpanNotQuery]), treating every clause as searching one field.
 */
internal fun collectSpanScoringTerms(query: SpanQuery, availableTerms: Iterable<String>): Set<String> =
    collectSpanFieldTerms(query, { availableTerms }, includeExcludeTerms = false).mapTo(LinkedHashSet()) { it.second }

/**
 * Collects all terms whose postings/positions must be fetched to evaluate [query] spans
 * (including [SpanNotQuery.exclude] terms), treating every clause as searching one field.
 */
internal fun collectAllSpanTerms(query: SpanQuery, availableTerms: Iterable<String>): Set<String> =
    collectSpanFieldTerms(query, { availableTerms }, includeExcludeTerms = true).mapTo(LinkedHashSet()) { it.second }

/**
 * Collects the (field, term) pairs of [query]: those contributing IDF statistics, or with
 * [includeExcludeTerms] all whose positions are needed. [termsOf] lists a field's indexed terms for
 * multi-term clauses. [FieldMaskingSpanQuery] clauses contribute their masked query's real field.
 */
internal fun collectSpanFieldTerms(
    query: SpanQuery,
    termsOf: (field: String) -> Iterable<String>,
    includeExcludeTerms: Boolean,
): Set<Pair<String, String>> {
    val out = LinkedHashSet<Pair<String, String>>()
    collectSpanTermsRec(query, termsOf, includeExcludeTerms, out)
    return out
}

/** The field whose norms and statistics score [query] on its own: a [FieldMaskingSpanQuery] scores as its masked query. */
internal fun spanScoringField(query: SpanQuery): String =
    if (query is FieldMaskingSpanQuery) spanScoringField(query.maskedQuery) else query.field

private fun collectSpanTermsRec(
    query: SpanQuery,
    termsOf: (field: String) -> Iterable<String>,
    includeExcludeTerms: Boolean,
    out: MutableSet<Pair<String, String>>,
) {
    when (query) {
        is SpanGapQuery -> Unit
        is SpanTermQuery -> out.add(query.field to query.term)
        is SpanNearQuery -> query.clauses.forEach { collectSpanTermsRec(it, termsOf, includeExcludeTerms, out) }
        is SpanOrQuery -> query.clauses.forEach { collectSpanTermsRec(it, termsOf, includeExcludeTerms, out) }
        is SpanPositionRangeQuery -> collectSpanTermsRec(query.match, termsOf, includeExcludeTerms, out)
        is SpanFirstQuery -> collectSpanTermsRec(query.match, termsOf, includeExcludeTerms, out)
        is SpanPositionCheckQuery -> collectSpanTermsRec(query.match, termsOf, includeExcludeTerms, out)
        is SpanNotQuery -> {
            collectSpanTermsRec(query.include, termsOf, includeExcludeTerms, out)
            if (includeExcludeTerms) {
                collectSpanTermsRec(query.exclude, termsOf, true, out)
            }
        }
        is SpanContainingQuery -> {
            collectSpanTermsRec(query.big, termsOf, includeExcludeTerms, out)
            collectSpanTermsRec(query.little, termsOf, includeExcludeTerms, out)
        }
        is SpanWithinQuery -> {
            collectSpanTermsRec(query.big, termsOf, includeExcludeTerms, out)
            collectSpanTermsRec(query.little, termsOf, includeExcludeTerms, out)
        }
        is FieldMaskingSpanQuery -> collectSpanTermsRec(query.maskedQuery, termsOf, includeExcludeTerms, out)
        is PayloadScoreQuery -> collectSpanTermsRec(query.wrappedQuery, termsOf, includeExcludeTerms, out)
        is SpanPayloadCheckQuery -> collectSpanTermsRec(query.match, termsOf, includeExcludeTerms, out)
        is SpanMultiTermQueryWrapper -> {
            val field = query.field
            for (term in query.expand(termsOf(field))) out.add(field to term)
        }
    }
}

/** Whether [query] reads positions from a field other than its own, through a [FieldMaskingSpanQuery]. */
internal fun spanCrossesFields(query: SpanQuery): Boolean =
    collectSpanFieldTerms(query, { emptyList() }, includeExcludeTerms = true).any { it.first != query.field } ||
        hasMaskedMultiTerm(query, query.field)

private fun hasMaskedMultiTerm(query: SpanQuery, field: String): Boolean = when (query) {
    is SpanMultiTermQueryWrapper -> query.field != field
    is SpanTermQuery, is SpanGapQuery -> false
    is SpanNearQuery -> query.clauses.any { hasMaskedMultiTerm(it, field) }
    is SpanOrQuery -> query.clauses.any { hasMaskedMultiTerm(it, field) }
    is SpanPositionRangeQuery -> hasMaskedMultiTerm(query.match, field)
    is SpanFirstQuery -> hasMaskedMultiTerm(query.match, field)
    is SpanPositionCheckQuery -> hasMaskedMultiTerm(query.match, field)
    is SpanNotQuery -> hasMaskedMultiTerm(query.include, field) || hasMaskedMultiTerm(query.exclude, field)
    is SpanContainingQuery -> hasMaskedMultiTerm(query.big, field) || hasMaskedMultiTerm(query.little, field)
    is SpanWithinQuery -> hasMaskedMultiTerm(query.big, field) || hasMaskedMultiTerm(query.little, field)
    is FieldMaskingSpanQuery -> hasMaskedMultiTerm(query.maskedQuery, field)
    is PayloadScoreQuery -> hasMaskedMultiTerm(query.wrappedQuery, field)
    is SpanPayloadCheckQuery -> hasMaskedMultiTerm(query.match, field)
}

/** Whether evaluating or scoring [query] reads payloads. */
internal fun spanNeedsPayloads(query: SpanQuery): Boolean = when (query) {
    is PayloadScoreQuery, is SpanPayloadCheckQuery -> true
    is SpanTermQuery, is SpanMultiTermQueryWrapper, is SpanGapQuery -> false
    is SpanNearQuery -> query.clauses.any { spanNeedsPayloads(it) }
    is SpanOrQuery -> query.clauses.any { spanNeedsPayloads(it) }
    is SpanPositionRangeQuery -> spanNeedsPayloads(query.match)
    is SpanFirstQuery -> spanNeedsPayloads(query.match)
    is SpanPositionCheckQuery -> spanNeedsPayloads(query.match)
    is SpanNotQuery -> spanNeedsPayloads(query.include) || spanNeedsPayloads(query.exclude)
    is SpanContainingQuery -> spanNeedsPayloads(query.big) || spanNeedsPayloads(query.little)
    is SpanWithinQuery -> spanNeedsPayloads(query.big) || spanNeedsPayloads(query.little)
    is FieldMaskingSpanQuery -> spanNeedsPayloads(query.maskedQuery)
}

/** Lucene `SpanScorer` sloppy frequency: `sum(1.0 / (1.0 + width))`, rounded to float after each addition as Lucene does. */
internal fun spanSloppyFreq(spans: List<SpanMatch>): Float {
    var freq = 0f
    for (s in spans) {
        freq = (freq + 1.0 / (1.0 + s.width)).toFloat()
    }
    return freq
}
