package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.PostingsEnum

/**
 * One match of a query in a field of a document, like a position of Lucene's `MatchesIterator`: the first and
 * last token positions it covers (inclusive) and the character offsets from the first token's start to the
 * last token's end. Offsets are `-1` when the field indexes none.
 */
public data class MatchSpan(
    public val startPosition: Int,
    public val endPosition: Int,
    public val startOffset: Int,
    public val endOffset: Int,
)

/**
 * Where a query matched a document, like Lucene's `Matches`: per field, the [MatchSpan]s in position order.
 * A query that matches without terms (a range or vector query, say) has no fields. [subMatches] are the
 * matches this one was combined from, and [name] is set for a [NamedQuery]'s matches.
 */
public class Matches internal constructor(
    private val own: Map<String, List<MatchSpan>>,
    public val subMatches: List<Matches> = emptyList(),
    public val name: String? = null,
) {
    /** The fields with matches. */
    public val fields: Set<String> get() = own.keys + subMatches.flatMap { it.fields }

    /** The matches in [field], ordered by start then end position, or null when there are none. */
    public fun getMatches(field: String): List<MatchSpan>? {
        val all = ArrayList<MatchSpan>()
        own[field]?.let { all += it }
        for (m in subMatches) m.getMatches(field)?.let { all += it }
        if (all.isEmpty()) return null
        return all.sortedWith(compareBy<MatchSpan>({ if (it.startPosition == -1) it.startOffset else it.startPosition }, { if (it.startPosition == -1) it.endOffset else it.endPosition }))
    }

    /** Every [NamedQuery] match within these matches, like Lucene's `NamedMatches.findNamedMatches`. */
    public fun findNamedMatches(): List<Matches> {
        val out = ArrayList<Matches>()
        fun walk(m: Matches) {
            if (m.name != null) out += m
            for (s in m.subMatches) walk(s)
        }
        walk(this)
        return out
    }

    internal companion object {
        /** Lucene's `MatchesUtils.MATCH_WITH_NO_TERMS`. */
        val NO_TERMS = Matches(emptyMap())

        /** Lucene's `MatchesUtils.fromSubMatches`. */
        fun of(sub: List<Matches>): Matches? {
            if (sub.isEmpty()) return null
            val withTerms = sub.filter { it !== NO_TERMS }
            if (withTerms.isEmpty()) return NO_TERMS
            if (withTerms.size == 1) return withTerms[0]
            return Matches(emptyMap(), withTerms)
        }
    }
}

/**
 * Wraps [query] under [name] so that its matches can be found again with [Matches.findNamedMatches], like
 * Lucene's `NamedMatches.wrapQuery`. It matches and scores exactly as [query].
 */
public data class NamedQuery(public val name: String, public val query: Query) : Query {
    /** Scores as the wrapped query; the name only labels its matches. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.createWeight(query, scoreMode, boost)
}

/**
 * Where [query] matches document [docId], like Lucene's `IndexSearcher.createWeight(...).matches(...)`, or
 * null when it does not match. Term, multi-term, exact phrase, boolean, disjunction-max and span queries
 * report their term positions and offsets; other matching queries report a match with no terms. Sloppy
 * phrases report each match's edges as Lucene's `SloppyPhraseMatcher` captures them.
 */
public fun IndexSearcher.matches(query: Query, docId: Int): Matches? {
    val ctx = leaves.lastOrNull { docId >= it.docBase && docId < it.docBase + it.reader.maxDoc } ?: return null
    val local = docId - ctx.docBase
    val live = ctx.reader.liveDocs
    if (live != null && !live.get(local)) return null
    return MatchesBuilder(this, ctx, local, docId).build(query)
}

private class MatchesBuilder(val searcher: IndexSearcher, val ctx: LeafReaderContext, val local: Int, val docId: Int) {
    class Occurrence(val position: Int, val startOffset: Int, val endOffset: Int, val payload: ByteArray?)

    private val cache = HashMap<Pair<String, String>, List<Occurrence>?>()

    /** The term's occurrences in this document, or null when it has none. */
    fun occurrences(field: String, term: String): List<Occurrence>? = cache.getOrPut(field to term) {
        val te = ctx.reader.terms(field)?.iterator() ?: return@getOrPut null
        if (!te.seekExact(term)) return@getOrPut null
        val pe = te.postings(PostingsEnum.ALL)
        if (pe.advance(local) != local) return@getOrPut null
        List(pe.freq()) { val p = pe.nextPosition(); Occurrence(p, pe.startOffset(), pe.endOffset(), pe.payload()) }
    }

    private fun docTerms(field: String, accept: (String) -> Boolean): List<String> {
        val te = ctx.reader.terms(field)?.iterator() ?: return emptyList()
        val out = ArrayList<String>()
        while (true) {
            val t = te.next() ?: break
            if (accept(t) && occurrences(field, t) != null) out += t
        }
        return out
    }

    private fun termMatches(field: String, terms: List<String>): Matches? {
        val spans = terms.flatMap { t -> occurrences(field, t).orEmpty().map { MatchSpan(it.position, it.position, it.startOffset, it.endOffset) } }
        return if (spans.isEmpty()) null else Matches(mapOf(field to spans))
    }

    private fun matchesDoc(query: Query): Boolean = docId in searcher.matchingScores(query)

    fun build(query: Query): Matches? = when (query) {
        is TermQuery -> termMatches(query.field, listOf(query.term))
        is PrefixQuery, is WildcardQuery, is RegexpQuery, is AutomatonQuery, is TermRangeQuery ->
            if (!matchesDoc(query)) null else {
                val field = SpanMultiTermQueryWrapper(query).field
                termMatches(field, docTerms(field) { matchesMultiTermQuery(query, it) }) ?: Matches.NO_TERMS
            }
        is PhraseQuery -> phraseMatches(query)
        is NGramPhraseQuery -> build(query.rewrite())
        is RescoreTopNQuery -> build(query.query)
        is BayesianScoreQuery -> build(query.query)
        is LogOddsFusionQuery -> Matches.of(query.clauses.mapNotNull { build(it) })
        is IndriAndQuery -> Matches.of(query.clauses.mapNotNull { build(it.query) })
        is DocAndScoreQuery -> null
        is IndexSortSortedNumericDocValuesRangeQuery -> build(query.fallbackQuery)
        is MoreLikeThisQuery -> build(query.rewrite(searcher))
        is FuzzyLikeThisQuery -> build(query.rewrite(searcher))
        is ParentsChildrenBlockJoinQuery -> Matches.of(listOfNotNull(build(query.parentQuery), build(query.childQuery)))
        is BooleanQuery -> booleanMatches(query)
        is DisjunctionMaxQuery -> Matches.of(query.disjuncts.mapNotNull { build(it) })
        is BoostQuery -> build(query.query)
        is ConstantScoreQuery -> build(query.query)
        is NamedQuery -> build(query.query)?.let { Matches(emptyMap(), listOf(it), query.name) }
        is HumanReadableQuery -> build(query.wrappedQuery)
        is SpanQuery -> spanMatches(query)
        else -> if (matchesDoc(query)) Matches.NO_TERMS else null
    }

    private fun booleanMatches(query: BooleanQuery): Matches? {
        val sub = ArrayList<Matches>()
        var shouldMatched = 0
        for (c in query.clauses) {
            val m = build(c.query)
            when (c.occur) {
                Occur.MustNot -> if (m != null) return null
                Occur.Must, Occur.Filter -> if (m == null) return null else sub += m
                Occur.Should -> if (m != null) {
                    sub += m
                    shouldMatched++
                }
            }
        }
        if (shouldMatched < query.minimumNumberShouldMatch) return null
        if (query.clauses.none { it.occur == Occur.Must || it.occur == Occur.Filter } && shouldMatched == 0) return null
        return Matches.of(sub)
    }

    private fun phraseMatches(query: PhraseQuery): Matches? {
        if (!matchesDoc(query)) return null
        val occ = query.terms.map { occurrences(query.field, it) ?: return null }
        val order = query.terms.indices.sortedWith(compareBy({ query.positions[it] }, { query.terms[it] }))
        val first = order.first()
        val last = order.last()
        val out = ArrayList<MatchSpan>()
        if (query.slop == 0) {
            val sets = occ.map { o -> o.associateBy { it.position } }
            for (lead in occ[first]) {
                val base = lead.position - query.positions[first]
                if (query.terms.indices.all { i -> sets[i].containsKey(base + query.positions[i]) }) {
                    val a = sets[first].getValue(base + query.positions[first])
                    val b = sets[last].getValue(base + query.positions[last])
                    out += MatchSpan(a.position, b.position, a.startOffset, b.endOffset)
                }
            }
        } else {
            out += SloppyMatcher(query, occ).matches()
        }
        return if (out.isEmpty()) Matches.NO_TERMS else Matches(mapOf(query.field to out))
    }

    private fun spanMatches(query: SpanQuery): Matches? {
        val termsOf = { f: String -> docTerms(f) { true } }
        val needed = collectSpanFieldTerms(query, termsOf, includeExcludeTerms = true)
        val spans = evaluateSpans(
            query,
            { f, t -> if ((f to t) in needed) occurrences(f, t)?.map { it.position } else null },
            { f -> needed.filter { it.first == f }.map { it.second } },
            { f, t -> occurrences(f, t)?.map { it.payload } },
        )
        if (spans.isEmpty()) return null
        val field = spanScoringField(query)
        val out = spans.map { s ->
            val offs = s.leaves.mapNotNull { leaf -> occurrences(leaf.field, leaf.term)?.firstOrNull { it.position == leaf.position } }
            MatchSpan(s.start, s.end - 1, offs.minOfOrNull { it.startOffset } ?: -1, offs.maxOfOrNull { it.endOffset } ?: -1)
        }
        return Matches(mapOf(field to out))
    }
}

/** One phrase term's cursor over its occurrences in a document, like Lucene's `PhrasePositions`. */
private class SloppyPP(val ord: Int, val offset: Int, val term: String, val occ: List<MatchesBuilder.Occurrence>) {
    var idx = -1
    var position = 0
    var rptGroup = -1
    var rptInd = 0

    fun first(): Boolean {
        idx = -1
        return next()
    }

    fun next(): Boolean {
        if (idx + 1 >= occ.size) return false
        idx++
        position = occ[idx].position - offset
        return true
    }

    val tpPos: Int get() = position + offset
    val cur: MatchesBuilder.Occurrence get() = occ[idx]
}

/**
 * Lucene's `SloppyPhraseMatcher` over one document, for single-term phrase positions, with lead-match capture
 * on: each [matches] entry is one sloppy match's start and end positions and offsets.
 */
private class SloppyMatcher(val query: PhraseQuery, occ: List<List<MatchesBuilder.Occurrence>>) {
    private val pps = query.terms.indices.map { SloppyPP(it, query.positions[it], query.terms[it], occ[it]) }
    private val pq = LucenePriorityQueue<SloppyPP>(pps.size) { a, b ->
        if (a.position == b.position) {
            if (a.offset == b.offset) a.ord < b.ord else a.offset < b.offset
        } else {
            a.position < b.position
        }
    }
    private var end = Int.MIN_VALUE
    private var hasRpts = false
    private var rptGroups: List<List<SloppyPP>> = emptyList()
    private var positioned = false
    private var matchLength = Int.MAX_VALUE
    private var leadPosition = Int.MAX_VALUE
    private var leadOffset = 0
    private var leadEndOffset = 0
    private var leadOrd = 0

    fun matches(): List<MatchSpan> {
        positioned = init()
        val out = ArrayList<MatchSpan>()
        while (nextMatch()) out += MatchSpan(startPosition(), endPosition(), startOffset(), endOffset())
        return out
    }

    private fun init(): Boolean {
        for (pp in pps) pp.first()
        val counts = pps.groupingBy { it.term }.eachCount()
        val rpp = pps.filter { (counts[it.term] ?: 0) >= 2 }
        hasRpts = rpp.isNotEmpty()
        if (hasRpts) {
            val groups = ArrayList<ArrayList<SloppyPP>>()
            for (i in rpp.indices) {
                val pp = rpp[i]
                if (pp.rptGroup >= 0) continue
                for (j in i + 1 until rpp.size) {
                    val pp2 = rpp[j]
                    if (pp2.rptGroup >= 0 || pp2.offset == pp.offset || pp2.tpPos != pp.tpPos) continue
                    var g = pp.rptGroup
                    if (g < 0) {
                        g = groups.size
                        pp.rptGroup = g
                        groups += arrayListOf(pp)
                    }
                    pp2.rptGroup = g
                    groups[g] += pp2
                }
            }
            rptGroups = groups.map { rg -> rg.sortedBy { it.offset }.also { sorted -> sorted.forEachIndexed { j, pp -> pp.rptInd = j } } }
            for (rg in rptGroups) for (j in 1 until rg.size) for (k in 0 until j) if (!rg[j].next()) return false
        }
        pq.clear()
        for (pp in pps) {
            if (pp.position > end) end = pp.position
            pq.add(pp)
        }
        return true
    }

    private fun nextMatch(): Boolean {
        if (!positioned) return false
        var pp = pq.pop()!!
        captureLead(pp)
        matchLength = end - pp.position
        var next = pq.top()!!.position
        while (advancePP(pp)) {
            if (hasRpts && !advanceRpts(pp)) break
            if (pp.position > next) {
                pq.add(pp)
                if (matchLength <= query.slop) return true
                pp = pq.pop()!!
                next = pq.top()!!.position
                matchLength = end - pp.position
            } else {
                val m2 = end - pp.position
                if (m2 < matchLength) matchLength = m2
            }
            captureLead(pp)
        }
        positioned = false
        return matchLength <= query.slop
    }

    private fun captureLead(pp: SloppyPP) {
        leadOrd = pp.ord
        leadPosition = pp.position + pp.offset
        leadOffset = pp.cur.startOffset
        leadEndOffset = pp.cur.endOffset
    }

    private fun startPosition(): Int = pps.fold(leadPosition) { m, pp -> minOf(m, pp.position + pp.offset) }

    private fun endPosition(): Int = pps.filter { it.ord != leadOrd }.fold(leadPosition) { m, pp -> maxOf(m, pp.position + pp.offset) }

    private fun startOffset(): Int = pps.fold(leadOffset) { m, pp -> minOf(m, pp.cur.startOffset) }

    private fun endOffset(): Int = pps.filter { it.ord != leadOrd }.fold(leadEndOffset) { m, pp -> maxOf(m, pp.cur.endOffset) }

    private fun advancePP(pp: SloppyPP): Boolean {
        if (!pp.next()) return false
        if (pp.position > end) end = pp.position
        return true
    }

    private fun lesser(a: SloppyPP, b: SloppyPP): SloppyPP =
        if (a.position < b.position || (a.position == b.position && a.offset < b.offset)) a else b

    private fun collide(pp: SloppyPP): Int {
        for (pp2 in rptGroups[pp.rptGroup]) if (pp2 !== pp && pp2.tpPos == pp.tpPos) return pp2.rptInd
        return -1
    }

    private fun advanceRpts(start: SloppyPP): Boolean {
        if (start.rptGroup < 0) return true
        val rg = rptGroups[start.rptGroup]
        val bits = HashSet<Int>()
        val k0 = start.rptInd
        var pp = start
        while (true) {
            val k = collide(pp)
            if (k < 0) break
            pp = lesser(pp, rg[k])
            if (!advancePP(pp)) return false
            if (k != k0) bits += k
        }
        val stack = ArrayList<SloppyPP>()
        while (bits.isNotEmpty()) {
            val pp2 = pq.pop()!!
            stack += pp2
            if (pp2.rptGroup >= 0) bits.remove(pp2.rptInd)
        }
        for (i in stack.indices.reversed()) pq.add(stack[i])
        return true
    }
}
