package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.PostingsEnum
import kotlin.math.pow

/**
 * Scores an [IntervalQuery] match from its sloppy frequency, like Lucene's `IntervalScoreFunction`.
 */
public sealed class IntervalScoreFunction {
    /** `1 - pivot / (pivot + freq)`: half the maximum score at [pivot]. */
    public data class Saturation(public val pivot: Float) : IntervalScoreFunction() {
        init {
            require(pivot > 0 && pivot.isFinite()) { "pivot must be > 0, got: $pivot" }
        }
    }

    /** `freq^exp / (freq^exp + pivot^exp)`: an S-curve through half the maximum score at [pivot]. */
    public data class Sigmoid(public val pivot: Float, public val exp: Float) : IntervalScoreFunction() {
        init {
            require(pivot > 0 && pivot.isFinite()) { "pivot must be > 0, got: $pivot" }
            require(exp > 0 && exp.isFinite()) { "exp must be > 0, got: $exp" }
        }
    }
}

/**
 * Matches documents where [source] produces at least one interval in [field], like Lucene's `IntervalQuery`.
 *
 * A match scores [scoreFunction] of its sloppy frequency: the sum, over every interval, of
 * `1 / max(width - minExtent + 1, 1)`, where `minExtent` is the shortest interval [source] can produce.
 * The default is Lucene's: saturation with pivot `1`.
 */
public data class IntervalQuery(
    public val field: String,
    public val source: IntervalsSource,
    public val scoreFunction: IntervalScoreFunction = IntervalScoreFunction.Saturation(1f),
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        boostedLeafWeight(searcher, this, boost) { IntervalSearch.leafScores(it, this, boost) }
}

/**
 * A source of position intervals within a document, like Lucene's `IntervalsSource`. Build them with
 * [Intervals] or subclass [FilteredIntervalsSource].
 */
public abstract class IntervalsSource {
    /** The shortest interval this source can produce. */
    internal abstract val minExtent: Int

    /** The shortest interval length this source can produce. */
    public fun minExtent(): Int = minExtent

    /** The sources this one splits into when disjunctions are pulled up, as Lucene's `pullUpDisjunctions`. */
    internal open fun pullUpDisjunctions(): Collection<IntervalsSource> = listOf(this)

    /** Sub-sources, for collecting the terms a query needs. */
    internal abstract val children: List<IntervalsSource>

    /** This source's intervals in the document [doc] describes, or null when it is not positioned on it. */
    internal abstract fun iterator(doc: IntervalDoc, field: String): IntervalIt?

    /**
     * Returns a segment-level [IntervalIterator] over matching documents in [context] for [field],
     * or `null` when no indexed positions exist for this source in [context].
     */
    public open fun intervals(field: String, context: LeafReaderContext): IntervalIterator? =
        IntervalSearch.iterator(this, field, context)
}

/**
 * Builds [IntervalsSource]s, like Lucene's `Intervals` factory, with the same rewrites: nested disjunctions
 * are pulled up where Lucene pulls them up, and repeated sub-sources are deduplicated the same way.
 */
public object Intervals {
    /** Lucene's default limit on the terms a prefix, wildcard or fuzzy source expands to per segment. */
    public const val DEFAULT_MAX_EXPANSIONS: Int = 128

    /** Each position of [term]. */
    public fun term(term: String): IntervalsSource = TermSource(term)

    /** The [terms] at consecutive positions. */
    public fun phrase(vararg terms: String): IntervalsSource =
        if (terms.size == 1) term(terms[0]) else phrase(*terms.map { term(it) }.toTypedArray())

    /** The [subSources] one directly after another. */
    public fun phrase(vararg subSources: IntervalsSource): IntervalsSource = BlockSource.build(subSources.toList())

    /** Any of [subSources]. */
    public fun or(vararg subSources: IntervalsSource): IntervalsSource = or(true, subSources.toList())

    /** Any of [subSources]; with [rewrite], it is split into its alternatives when nested in other sources. */
    public fun or(rewrite: Boolean, subSources: List<IntervalsSource>): IntervalsSource = DisjunctionSource.create(subSources, rewrite)

    /** Each position of a term starting with [prefix]; throws when one segment has more than [maxExpansions]. */
    public fun prefix(prefix: String, maxExpansions: Int = DEFAULT_MAX_EXPANSIONS): IntervalsSource =
        MultiTermSource("$prefix*", maxExpansions) { it.startsWith(prefix) }

    /** Each position of a term matching wildcard [pattern] (`*`, `?`, `\` escapes). */
    public fun wildcard(pattern: String, maxExpansions: Int = DEFAULT_MAX_EXPANSIONS): IntervalsSource =
        MultiTermSource(pattern, maxExpansions) { matchesWildcardPattern(it, pattern) }

    /** Each position of a term within [maxEdits] edits of [term], like Lucene's `Intervals.fuzzyTerm`. */
    public fun fuzzyTerm(
        term: String,
        maxEdits: Int,
        prefixLength: Int = FuzzyQuery.DEFAULT_PREFIX_LENGTH,
        transpositions: Boolean = FuzzyQuery.DEFAULT_TRANSPOSITIONS,
        maxExpansions: Int = DEFAULT_MAX_EXPANSIONS,
    ): IntervalsSource {
        val cps = term.toCodePoints()
        return MultiTermSource("$term~$maxEdits", maxExpansions) { fuzzyEditDistance(cps, it, maxEdits, prefixLength, transpositions) >= 0 }
    }

    /**
     * Each position of [term] whose payload passes [payloadFilter] (null when the position has none), like
     * Lucene's `Intervals.term(term, payloadFilter)`.
     */
    public fun term(term: String, payloadFilter: (ByteArray?) -> Boolean): IntervalsSource = PayloadTermSource(term, payloadFilter)

    /**
     * Each position of a term [automaton] accepts, like Lucene's `Intervals.multiterm`; [pattern] names the source
     * in its description.
     */
    public fun multiterm(
        automaton: com.oddlyclever.kucene.store.automaton.Automaton,
        maxExpansions: Int = DEFAULT_MAX_EXPANSIONS,
        pattern: String,
    ): IntervalsSource {
        val q = AutomatonQuery("", automaton)
        return MultiTermSource(pattern, maxExpansions) { q.matches(it) }
    }

    /** Each position of a term matching Lucene regular expression [regexp]. */
    public fun regexp(regexp: String, maxExpansions: Int = DEFAULT_MAX_EXPANSIONS): IntervalsSource {
        val q = RegexpQuery("", regexp)
        return MultiTermSource(regexp, maxExpansions) { q.matches(it) }
    }

    /** Each position of a term between [lowerTerm] and [upperTerm] in UTF-8 byte order; null bounds are open. */
    public fun range(
        lowerTerm: String?,
        upperTerm: String?,
        includeLower: Boolean,
        includeUpper: Boolean,
        maxExpansions: Int = DEFAULT_MAX_EXPANSIONS,
    ): IntervalsSource = MultiTermSource("{${lowerTerm ?: "* "},${upperTerm ?: "*"}}", maxExpansions) { t ->
        (lowerTerm == null || compareStringsUtf8(t, lowerTerm).let { if (includeLower) it >= 0 else it > 0 }) &&
            (upperTerm == null || compareStringsUtf8(t, upperTerm).let { if (includeUpper) it <= 0 else it < 0 })
    }

    /** [source] evaluated against [field] whatever field the query names, like Lucene's `Intervals.fixField`. */
    public fun fixField(field: String, source: IntervalsSource): IntervalsSource = FixedFieldSource(field, source)

    /**
     * The terms [analyzer] produces for [text], like Lucene's `Intervals.analyzedText`: one term as itself; several
     * as a phrase when [maxGaps] is `0` and [ordered], otherwise ordered or unordered within [maxGaps] (`-1` for no
     * limit); stacked tokens as alternatives, with skipped positions kept as gaps. Multi-position synonyms
     * (`positionLength > 1`) are treated as stacked tokens rather than as a token graph.
     */
    public fun analyzedText(text: String, analyzer: Analyzer, field: String, maxGaps: Int, ordered: Boolean): IntervalsSource {
        val tokens = analyzer.tokenize(field, text)
        if (tokens.isEmpty()) return noIntervals("No terms in analyzed text")
        if (tokens.size == 1) return term(tokens[0].term)
        fun extend(source: IntervalsSource, spaces: Int) = if (spaces == 0) source else extend(source, spaces, 0)
        val terms = ArrayList<IntervalsSource>()
        val synonyms = ArrayList<IntervalsSource>()
        var spaces = 0
        var previous = -1
        val stacked = tokens.zipWithNext().any { (a, b) -> b.position == a.position }
        for (t in tokens) {
            val posInc = t.position - previous
            previous = t.position
            if (!stacked) {
                terms += extend(term(t.term), posInc - 1)
                continue
            }
            if (posInc > 0) {
                if (synonyms.size == 1) terms += extend(synonyms[0], spaces) else if (synonyms.size > 1) terms += extend(or(*synonyms.toTypedArray()), spaces)
                synonyms.clear()
                spaces = posInc - 1
            }
            synonyms += term(t.term)
        }
        if (stacked) terms += extend(if (synonyms.size == 1) synonyms[0] else or(*synonyms.toTypedArray()), spaces)
        if (terms.size == 1) return terms[0]
        val array = terms.toTypedArray()
        if (maxGaps == 0 && ordered) return phrase(*array)
        val inner = if (ordered) ordered(*array) else unordered(*array)
        return if (maxGaps == -1) inner else maxgaps(maxGaps, inner)
    }

    /** [subSource]'s intervals no wider than [width] positions. */
    public fun maxwidth(width: Int, subSource: IntervalsSource): IntervalsSource = MaxWidthSource(subSource, width)

    /** [subSource]'s intervals with at most [gaps] positions not covered by their sub-intervals. */
    public fun maxgaps(gaps: Int, subSource: IntervalsSource): IntervalsSource =
        or(true, subSource.pullUpDisjunctions().map { MaxGapsSource(it, gaps) })

    /** [source]'s intervals widened by [before] positions before and [after] after. */
    public fun extend(source: IntervalsSource, before: Int, after: Int): IntervalsSource = ExtendedSource(source, before, after)

    /** The [subSources] in order, minimized as Lucene does. */
    public fun ordered(vararg subSources: IntervalsSource): IntervalsSource = OrderedSource.build(subSources.toList())

    /** The [subSources] in any order, minimized as Lucene does. */
    public fun unordered(vararg subSources: IntervalsSource): IntervalsSource = UnorderedSource.build(subSources.toList())

    /** [a] and [b] in either order without overlapping. */
    public fun unorderedNoOverlaps(a: IntervalsSource, b: IntervalsSource): IntervalsSource = or(ordered(a, b), ordered(b, a))

    /** [minuend]'s intervals that do not overlap any of [subtrahend]'s. */
    public fun nonOverlapping(minuend: IntervalsSource, subtrahend: IntervalsSource): IntervalsSource = NonOverlappingSource(minuend, subtrahend)

    /** [source]'s intervals that overlap one of [reference]'s. */
    public fun overlapping(source: IntervalsSource, reference: IntervalsSource): IntervalsSource = OverlappingSource(source, reference)

    /** [minuend]'s intervals not within [positions] of any of [subtrahend]'s. */
    public fun notWithin(minuend: IntervalsSource, positions: Int, subtrahend: IntervalsSource): IntervalsSource =
        NonOverlappingSource(minuend, extend(subtrahend, positions, positions))

    /** [source]'s intervals within [positions] of one of [reference]'s. */
    public fun within(source: IntervalsSource, positions: Int, reference: IntervalsSource): IntervalsSource =
        containedBy(source, extend(reference, positions, positions))

    /** [minuend]'s intervals that contain none of [subtrahend]'s. */
    public fun notContaining(minuend: IntervalsSource, subtrahend: IntervalsSource): IntervalsSource =
        or(true, Disjunctions.pullUp(minuend) { NotContainingSource(it, subtrahend) })

    /** [big]'s intervals that contain one of [small]'s. */
    public fun containing(big: IntervalsSource, small: IntervalsSource): IntervalsSource =
        or(true, Disjunctions.pullUp(big) { ContainingSource(it, small) })

    /** [small]'s intervals contained by none of [big]'s. */
    public fun notContainedBy(small: IntervalsSource, big: IntervalsSource): IntervalsSource =
        or(true, Disjunctions.pullUp(big) { NotContainedBySource(small, it) })

    /** [small]'s intervals contained by one of [big]'s. */
    public fun containedBy(small: IntervalsSource, big: IntervalsSource): IntervalsSource =
        or(true, Disjunctions.pullUp(big) { ContainedBySource(small, it) })

    /** At least [minShouldMatch] of [sources], minimized as Lucene does. */
    public fun atLeast(minShouldMatch: Int, vararg sources: IntervalsSource): IntervalsSource = when {
        minShouldMatch == sources.size -> unordered(*sources)
        minShouldMatch > sources.size -> NoMatchSource("Too few sources to match minimum of [$minShouldMatch]: ${sources.toList()}")
        else -> MinShouldMatchSource(sources.toList(), minShouldMatch)
    }

    /** [source]'s intervals that come before one of [reference]'s. */
    public fun before(source: IntervalsSource, reference: IntervalsSource): IntervalsSource =
        containedBy(source, extend(OffsetSource(reference, true), Int.MAX_VALUE, 0))

    /** [source]'s intervals that come after one of [reference]'s. */
    public fun after(source: IntervalsSource, reference: IntervalsSource): IntervalsSource =
        containedBy(source, extend(OffsetSource(reference, false), 0, Int.MAX_VALUE))

    /** No intervals, for the reason given. */
    public fun noIntervals(reason: String): IntervalsSource = NoMatchSource(reason)
}

internal const val NO_MORE_INTERVALS: Int = Int.MAX_VALUE

/** One document's term positions per field, and the terms each multi-term source expands to in its segment. */
internal class IntervalDoc(
    private val positions: Map<Pair<String, String>, Map<Int, IntArray>>,
    private val payloadPositions: Map<Pair<String, PayloadTermSource>, Map<Int, IntArray>>,
    private val expansions: Map<Pair<String, MultiTermSource>, List<String>>,
) {
    var doc: Int = -1

    fun positions(field: String, term: String): IntArray? = positions[field to term]?.get(doc)

    fun positions(field: String, source: PayloadTermSource): IntArray? = payloadPositions[field to source]?.get(doc)

    fun expansion(field: String, source: MultiTermSource): List<String> = expansions[field to source] ?: emptyList()
}

/** A per-document interval iterator, positioned on its document when built, like Lucene's `IntervalIterator`. */
internal abstract class IntervalIt {
    abstract fun start(): Int

    abstract fun end(): Int

    abstract fun gaps(): Int

    open fun width(): Int = end() - start() + 1

    abstract fun nextInterval(): Int
}

/**
 * Document and interval iterator yielding matching `[start, end]` position spans inside each
 * matching document, matching Apache Lucene's `org.apache.lucene.queries.intervals.IntervalIterator`.
 */
public abstract class IntervalIterator : DocIdSetIterator() {
    /** Start position of the current interval (inclusive). */
    public abstract fun start(): Int

    /** End position of the current interval (inclusive). */
    public abstract fun end(): Int

    /** Number of internal gaps inside the current interval. */
    public abstract fun gaps(): Int

    /** Number of positions spanned by the current interval (`end() - start() + 1`). */
    public open fun width(): Int = end() - start() + 1

    /** Advances to the next interval in the current document, or returns [NO_MORE_INTERVALS]. */
    public abstract fun nextInterval(): Int

    /** Estimated cost of iterating intervals within a candidate document. */
    public abstract fun matchCost(): Float

    public companion object {
        /** Sentinel returned by [nextInterval] and [start]/[end] when no more intervals remain. */
        public const val NO_MORE_INTERVALS: Int = Int.MAX_VALUE
    }
}

/**
 * Wraps an [IntervalIterator] and yields only intervals accepted by [accept], matching Apache
 * Lucene's `org.apache.lucene.queries.intervals.IntervalFilter`.
 */
public abstract class IntervalFilter(
    protected val input: IntervalIterator,
) : IntervalIterator() {
    override fun docID(): Int = input.docID()

    override fun nextDoc(): Int = input.nextDoc()

    override fun advance(target: Int): Int = input.advance(target)

    override fun cost(): Long = input.cost()

    override fun start(): Int = input.start()

    override fun end(): Int = input.end()

    override fun gaps(): Int = input.gaps()

    override fun matchCost(): Float = input.matchCost()

    /** Returns `true` if the current interval of [input] should be emitted. */
    protected abstract fun accept(): Boolean

    final override fun nextInterval(): Int {
        var next = input.nextInterval()
        while (next != NO_MORE_INTERVALS) {
            if (accept()) return next
            next = input.nextInterval()
        }
        return NO_MORE_INTERVALS
    }
}

/**
 * Matches iterator contract exposing interval gap and width metrics alongside positions/offsets,
 * matching Apache Lucene's `org.apache.lucene.queries.intervals.IntervalMatchesIterator`.
 */
public interface IntervalMatchesIterator {
    /** Advances to the next match, returning `false` when exhausted. */
    public fun next(): Boolean

    /** Start position of the current match (inclusive). */
    public fun startPosition(): Int

    /** End position of the current match (inclusive). */
    public fun endPosition(): Int

    /** Starting character offset of the current match, or `-1` if unavailable. */
    public fun startOffset(): Int

    /** Ending character offset of the current match, or `-1` if unavailable. */
    public fun endOffset(): Int

    /** Number of gaps inside the current interval. */
    public fun gaps(): Int

    /** Width of the current interval (`endPosition() - startPosition() + 1`). */
    public fun width(): Int

    /** Returns an iterator over sub-matches contributing to this interval, or `null`. */
    public fun getSubMatches(): IntervalMatchesIterator?

    /** Returns the [Query] responsible for the current match. */
    public fun getQuery(): Query
}

/**
 * Base [IntervalsSource] wrapping [input] and filtering intervals via [accept], matching Apache
 * Lucene's `org.apache.lucene.queries.intervals.FilteredIntervalsSource`.
 */
public abstract class FilteredIntervalsSource(
    public val name: String,
    public val input: IntervalsSource,
) : IntervalsSource() {
    /** Returns `true` to accept the current interval on [it]. */
    protected abstract fun accept(it: IntervalIterator): Boolean

    /** Returns the underlying sub-sources wrapped by this filter. */
    public open fun getSubSources(): Collection<IntervalsSource> = listOf(input)

    override val minExtent: Int
        get() = input.minExtent

    override val children: List<IntervalsSource>
        get() = listOf(input)

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? {
        val inner = input.iterator(doc, field) ?: return null
        val adapter = object : IntervalIterator() {
            override fun docID(): Int = doc.doc
            override fun nextDoc(): Int = NO_MORE_DOCS
            override fun advance(target: Int): Int = NO_MORE_DOCS
            override fun cost(): Long = 1L
            override fun start(): Int = inner.start()
            override fun end(): Int = inner.end()
            override fun gaps(): Int = inner.gaps()
            override fun nextInterval(): Int = inner.nextInterval()
            override fun matchCost(): Float = 1f
        }
        return object : IntervalIt() {
            override fun start(): Int = inner.start()
            override fun end(): Int = inner.end()
            override fun gaps(): Int = inner.gaps()
            override fun nextInterval(): Int {
                while (true) {
                    val next = inner.nextInterval()
                    if (next == IntervalIterator.NO_MORE_INTERVALS) return IntervalIterator.NO_MORE_INTERVALS
                    if (accept(adapter)) return next
                }
            }
        }
    }

    override fun toString(): String = "$name($input)"

    public companion object {
        /** Filters [source] to intervals having at most [maxGaps] internal gaps. */
        public fun maxGaps(source: IntervalsSource, maxGaps: Int): IntervalsSource =
            Intervals.maxgaps(maxGaps, source)

        /** Filters [source] to intervals having width at most [maxWidth]. */
        public fun maxWidth(source: IntervalsSource, maxWidth: Int): IntervalsSource =
            Intervals.maxwidth(maxWidth, source)
    }
}

internal object Disjunctions {
    fun pullUp(sources: List<IntervalsSource>, function: (List<IntervalsSource>) -> IntervalsSource): List<IntervalsSource> {
        var rewritten: List<List<IntervalsSource>> = listOf(emptyList())
        for (source in sources) {
            val disjuncts = split(source)
            rewritten = if (disjuncts.size == 1) {
                rewritten.map { it + disjuncts[0] }
            } else {
                require(rewritten.size * disjuncts.size <= 1024) { "Too many disjunctions to expand" }
                disjuncts.flatMap { d -> rewritten.map { it + d } }
            }
        }
        return rewritten.map(function)
    }

    fun pullUp(source: IntervalsSource, function: (IntervalsSource) -> IntervalsSource): List<IntervalsSource> = split(source).map(function)

    private fun split(source: IntervalsSource): List<IntervalsSource> {
        val singletons = ArrayList<IntervalsSource>()
        val others = ArrayList<IntervalsSource>()
        for (d in source.pullUpDisjunctions()) if (d.minExtent == 1) singletons += d else others += d
        val out = ArrayList<IntervalsSource>()
        if (singletons.isNotEmpty()) out += Intervals.or(*singletons.toTypedArray())
        out += others
        return out
    }
}

// ---- Sources ----

internal data class TermSource(val term: String) : IntervalsSource() {
    override val minExtent: Int get() = 1
    override val children: List<IntervalsSource> get() = emptyList()

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? = doc.positions(field, term)?.let { TermIt(it) }

    override fun toString(): String = term
}

internal class PayloadTermSource(val term: String, val filter: (ByteArray?) -> Boolean) : IntervalsSource() {
    override val minExtent: Int get() = 1
    override val children: List<IntervalsSource> get() = emptyList()

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? = doc.positions(field, this)?.let { TermIt(it) }

    override fun toString(): String = "PAYLOAD_FILTERED($term)"
}

internal data class FixedFieldSource(val fixedField: String, val source: IntervalsSource) : IntervalsSource() {
    override val minExtent: Int get() = source.minExtent
    override val children: List<IntervalsSource> get() = listOf(source)

    override fun pullUpDisjunctions(): Collection<IntervalsSource> {
        val inner = source.pullUpDisjunctions()
        return if (inner.size == 1) listOf(this) else inner.map { FixedFieldSource(fixedField, it) }.toSet()
    }

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? = source.iterator(doc, fixedField)
}

internal class MultiTermSource(val pattern: String, val maxExpansions: Int, val matches: (String) -> Boolean) : IntervalsSource() {
    override val minExtent: Int get() = 1
    override val children: List<IntervalsSource> get() = emptyList()

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? {
        val subs = doc.expansion(field, this).mapNotNull { t -> doc.positions(field, t)?.let { TermIt(it) } }
        return if (subs.isEmpty()) null else DisjunctionIt(subs)
    }

    override fun equals(other: Any?): Boolean = other is MultiTermSource && pattern == other.pattern && maxExpansions == other.maxExpansions

    override fun hashCode(): Int = pattern.hashCode() * 31 + maxExpansions

    override fun toString(): String = "MultiTerm($pattern)"
}

internal class BlockSource private constructor(sources: List<IntervalsSource>) : IntervalsSource() {
    val subSources: List<IntervalsSource> = sources.flatMap { if (it is BlockSource) it.subSources else listOf(it) }
    override val minExtent: Int get() = subSources.sumOf { it.minExtent }
    override val children: List<IntervalsSource> get() = subSources

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? = conjunction(subSources, doc, field)?.let { BlockIt(it) }

    override fun equals(other: Any?): Boolean = other is BlockSource && subSources == other.subSources

    override fun hashCode(): Int = subSources.hashCode()

    companion object {
        fun build(sources: List<IntervalsSource>): IntervalsSource =
            if (sources.size == 1) sources[0] else Intervals.or(true, Disjunctions.pullUp(sources) { BlockSource(it) })
    }
}

internal data class OrderedSource(val subSources: List<IntervalsSource>) : IntervalsSource() {
    override val minExtent: Int get() = subSources.sumOf { it.minExtent }
    override val children: List<IntervalsSource> get() = subSources

    override fun pullUpDisjunctions(): Collection<IntervalsSource> = Disjunctions.pullUp(subSources) { OrderedSource(it) }

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? = conjunction(subSources, doc, field)?.let { OrderedIt(it) }

    companion object {
        fun build(sources: List<IntervalsSource>): IntervalsSource {
            if (sources.size == 1) return sources[0]
            val deduplicated = ArrayList<IntervalsSource>()
            var current = ArrayList<IntervalsSource>()
            for (s in sources) {
                if (current.isEmpty() || current[0] == s) {
                    current += s
                } else {
                    deduplicated += RepeatingSource.build(current[0], current.size)
                    current = arrayListOf(s)
                }
            }
            deduplicated += RepeatingSource.build(current[0], current.size)
            return if (deduplicated.size == 1) deduplicated[0] else OrderedSource(deduplicated)
        }
    }
}

internal data class UnorderedSource(val subSources: List<IntervalsSource>) : IntervalsSource() {
    override val minExtent: Int get() = subSources.sumOf { it.minExtent }
    override val children: List<IntervalsSource> get() = subSources

    override fun pullUpDisjunctions(): Collection<IntervalsSource> = Disjunctions.pullUp(subSources) { UnorderedSource(it) }

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? = conjunction(subSources, doc, field)?.let { UnorderedIt(it) }

    companion object {
        fun build(sources: List<IntervalsSource>): IntervalsSource {
            if (sources.size == 1) return sources[0]
            val counts = LinkedHashMap<IntervalsSource, Int>()
            for (s in sources) counts[s] = (counts[s] ?: 0) + 1
            val deduplicated = counts.map { (s, n) -> RepeatingSource.build(s, n) }
            return if (deduplicated.size == 1) deduplicated[0] else UnorderedSource(deduplicated)
        }
    }
}

internal data class RepeatingSource(val source: IntervalsSource, val childCount: Int) : IntervalsSource() {
    override val minExtent: Int get() = source.minExtent
    override val children: List<IntervalsSource> get() = listOf(source)

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? = source.iterator(doc, field)?.let { DuplicateIt(it, childCount) }

    companion object {
        fun build(source: IntervalsSource, childCount: Int): IntervalsSource = if (childCount == 1) source else RepeatingSource(source, childCount)
    }
}

internal class DisjunctionSource private constructor(val subSources: Set<IntervalsSource>, val pullUp: Boolean) : IntervalsSource() {
    override val minExtent: Int get() = subSources.minOf { it.minExtent }
    override val children: List<IntervalsSource> get() = subSources.toList()

    override fun pullUpDisjunctions(): Collection<IntervalsSource> = if (pullUp) subSources else listOf(this)

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? {
        val subs = subSources.mapNotNull { it.iterator(doc, field) }
        return if (subs.isEmpty()) null else DisjunctionIt(subs)
    }

    override fun equals(other: Any?): Boolean = other is DisjunctionSource && subSources == other.subSources

    override fun hashCode(): Int = subSources.hashCode()

    override fun toString(): String = subSources.map { it.toString() }.sorted().joinToString(",", "or(", ")")

    companion object {
        private fun simplify(sources: Collection<IntervalsSource>): Set<IntervalsSource> {
            val out = LinkedHashSet<IntervalsSource>()
            for (s in sources) if (s is DisjunctionSource) out += s.pullUpDisjunctions() else out += s
            return out
        }

        fun create(sources: Collection<IntervalsSource>, pullUp: Boolean): IntervalsSource {
            val simplified = simplify(sources)
            return if (simplified.size == 1) simplified.first() else DisjunctionSource(simplify(simplified), pullUp)
        }
    }
}

internal data class MaxGapsSource(val source: IntervalsSource, val maxGaps: Int) : IntervalsSource() {
    override val minExtent: Int get() = source.minExtent
    override val children: List<IntervalsSource> get() = listOf(source)

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? = source.iterator(doc, field)?.let { inner -> FilterIt(inner) { inner.gaps() <= maxGaps } }
}

internal data class MaxWidthSource(val source: IntervalsSource, val maxWidth: Int) : IntervalsSource() {
    override val minExtent: Int get() = source.minExtent
    override val children: List<IntervalsSource> get() = listOf(source)

    override fun pullUpDisjunctions(): Collection<IntervalsSource> = Disjunctions.pullUp(source) { MaxWidthSource(it, maxWidth) }

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? =
        source.iterator(doc, field)?.let { inner -> FilterIt(inner) { (inner.end() - inner.start()) + 1 <= maxWidth } }
}

internal data class ExtendedSource(val source: IntervalsSource, val before: Int, val after: Int) : IntervalsSource() {
    override val minExtent: Int get() = (before + source.minExtent + after).let { if (it < 0) Int.MAX_VALUE else it }
    override val children: List<IntervalsSource> get() = listOf(source)

    override fun pullUpDisjunctions(): Collection<IntervalsSource> {
        val inner = source.pullUpDisjunctions()
        return if (inner.isEmpty()) listOf(this) else inner.map { ExtendedSource(it, before, after) }.toSet()
    }

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? = source.iterator(doc, field)?.let { ExtendedIt(it, before, after) }
}

internal data class ContainingSource(val big: IntervalsSource, val small: IntervalsSource) : IntervalsSource() {
    override val minExtent: Int get() = big.minExtent
    override val children: List<IntervalsSource> get() = listOf(big, small)

    override fun pullUpDisjunctions(): Collection<IntervalsSource> = Disjunctions.pullUp(big) { ContainingSource(it, small) }

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? = conjunction(listOf(big, small), doc, field)?.let { (a, b) ->
        FilteringIt(a, b) {
            var result = NO_MORE_INTERVALS
            if (bpos) {
                outer@ while (a.nextInterval() != NO_MORE_INTERVALS) {
                    while (b.start() < a.start() && b.end() < a.end()) {
                        if (b.nextInterval() == NO_MORE_INTERVALS) {
                            bpos = false
                            break@outer
                        }
                    }
                    if (a.start() <= b.start() && a.end() >= b.end()) {
                        result = a.start()
                        break
                    }
                }
            }
            result
        }
    }
}

internal data class ContainedBySource(val small: IntervalsSource, val big: IntervalsSource) : IntervalsSource() {
    override val minExtent: Int get() = small.minExtent
    override val children: List<IntervalsSource> get() = listOf(small, big)

    override fun pullUpDisjunctions(): Collection<IntervalsSource> = Disjunctions.pullUp(big) { ContainedBySource(small, it) }

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? = conjunction(listOf(small, big), doc, field)?.let { (a, b) ->
        FilteringIt(a, b) {
            if (!bpos) return@FilteringIt NO_MORE_INTERVALS
            while (a.nextInterval() != NO_MORE_INTERVALS) {
                while (b.end() < a.end()) {
                    if (b.nextInterval() == NO_MORE_INTERVALS) {
                        bpos = false
                        return@FilteringIt NO_MORE_INTERVALS
                    }
                }
                if (b.start() <= a.start()) return@FilteringIt a.start()
            }
            bpos = false
            NO_MORE_INTERVALS
        }
    }
}

internal data class OverlappingSource(val source: IntervalsSource, val reference: IntervalsSource) : IntervalsSource() {
    override val minExtent: Int get() = source.minExtent
    override val children: List<IntervalsSource> get() = listOf(source, reference)

    override fun pullUpDisjunctions(): Collection<IntervalsSource> =
        Disjunctions.pullUp(listOf(source, reference)) { OverlappingSource(it[0], it[1]) }

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? = conjunction(listOf(source, reference), doc, field)?.let { (a, b) ->
        FilteringIt(a, b) {
            if (!bpos) return@FilteringIt NO_MORE_INTERVALS
            while (a.nextInterval() != NO_MORE_INTERVALS) {
                while (b.end() < a.start()) {
                    if (b.nextInterval() == NO_MORE_INTERVALS) {
                        bpos = false
                        return@FilteringIt NO_MORE_INTERVALS
                    }
                }
                if (b.start() <= a.end()) return@FilteringIt a.start()
            }
            bpos = false
            NO_MORE_INTERVALS
        }
    }
}

/** Lucene's `DifferenceIntervalsSource`: [minuend]'s iterator, filtered by [subtrahend]'s when it is on the document. */
internal sealed class DifferenceSource : IntervalsSource() {
    abstract val minuend: IntervalsSource
    abstract val subtrahend: IntervalsSource
    override val minExtent: Int get() = minuend.minExtent
    override val children: List<IntervalsSource> get() = listOf(minuend, subtrahend)

    abstract fun next(it: RelativeIt): Int

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? {
        val a = minuend.iterator(doc, field) ?: return null
        val b = subtrahend.iterator(doc, field)
        return RelativeIt(a, b) { next(this) }
    }
}

internal data class NotContainingSource(override val minuend: IntervalsSource, override val subtrahend: IntervalsSource) : DifferenceSource() {
    override fun next(it: RelativeIt): Int = with(it) {
        if (!bpos) return a.nextInterval()
        val b = b!!
        while (a.nextInterval() != NO_MORE_INTERVALS) {
            while (b.start() < a.start() && b.end() < a.end()) {
                if (b.nextInterval() == NO_MORE_INTERVALS) {
                    bpos = false
                    return a.start()
                }
            }
            if (b.start() > a.end()) return a.start()
        }
        NO_MORE_INTERVALS
    }
}

internal data class NotContainedBySource(override val minuend: IntervalsSource, override val subtrahend: IntervalsSource) : DifferenceSource() {
    override fun next(it: RelativeIt): Int = with(it) {
        if (!bpos) return a.nextInterval()
        val b = b!!
        while (a.nextInterval() != NO_MORE_INTERVALS) {
            while (b.end() < a.end()) {
                if (b.nextInterval() == NO_MORE_INTERVALS) return a.start()
            }
            if (a.start() < b.start()) return a.start()
        }
        NO_MORE_INTERVALS
    }
}

internal data class NonOverlappingSource(override val minuend: IntervalsSource, override val subtrahend: IntervalsSource) : DifferenceSource() {
    override fun next(it: RelativeIt): Int = with(it) {
        if (!bpos) return a.nextInterval()
        val b = b!!
        while (a.nextInterval() != NO_MORE_INTERVALS) {
            while (b.end() < a.start()) {
                if (b.nextInterval() == NO_MORE_INTERVALS) {
                    bpos = false
                    return a.start()
                }
            }
            if (b.start() > a.end()) return a.start()
        }
        NO_MORE_INTERVALS
    }
}

internal data class OffsetSource(val source: IntervalsSource, val before: Boolean) : IntervalsSource() {
    override val minExtent: Int get() = 1
    override val children: List<IntervalsSource> get() = listOf(source)

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? = source.iterator(doc, field)?.let { OffsetIt(it, before) }
}

internal data class MinShouldMatchSource(val sources: List<IntervalsSource>, val minShouldMatch: Int) : IntervalsSource() {
    override val minExtent: Int get() = sources.map { it.minExtent }.sorted().take(minShouldMatch).sum()
    override val children: List<IntervalsSource> get() = sources

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? {
        val subs = sources.mapNotNull { it.iterator(doc, field) }
        return if (subs.isEmpty()) null else MinShouldMatchIt(subs, minShouldMatch)
    }
}

internal data class NoMatchSource(val reason: String) : IntervalsSource() {
    override val minExtent: Int get() = 0
    override val children: List<IntervalsSource> get() = emptyList()

    override fun iterator(doc: IntervalDoc, field: String): IntervalIt? = null
}

/** Iterators for every source in [sources], or null when one of them is not on the document. */
private fun conjunction(sources: List<IntervalsSource>, doc: IntervalDoc, field: String): List<IntervalIt>? {
    val out = ArrayList<IntervalIt>(sources.size)
    for (s in sources) out += s.iterator(doc, field) ?: return null
    return out
}

// ---- Iterators: ports of Lucene's, each constructed already reset on its document ----

internal class TermIt(private val positions: IntArray) : IntervalIt() {
    private var pos = -1
    private var upto = 0

    override fun start(): Int = pos

    override fun end(): Int = pos

    override fun gaps(): Int = 0

    override fun nextInterval(): Int {
        if (upto >= positions.size) {
            pos = NO_MORE_INTERVALS
            return pos
        }
        pos = positions[upto++]
        return pos
    }
}

internal class BlockIt(private val subs: List<IntervalIt>) : IntervalIt() {
    private var start = -1
    private var end = -1

    override fun start(): Int = start

    override fun end(): Int = end

    override fun gaps(): Int = 0

    override fun nextInterval(): Int {
        if (subs[0].nextInterval() == NO_MORE_INTERVALS) return exhausted()
        var i = 1
        while (i < subs.size) {
            while (subs[i].start() <= subs[i - 1].end()) {
                if (subs[i].nextInterval() == NO_MORE_INTERVALS) return exhausted()
            }
            if (subs[i].start() == subs[i - 1].end() + 1) {
                i++
            } else {
                if (subs[0].nextInterval() == NO_MORE_INTERVALS) return exhausted()
                i = 1
            }
        }
        start = subs[0].start()
        end = subs[subs.size - 1].end()
        return start
    }

    private fun exhausted(): Int {
        start = NO_MORE_INTERVALS
        end = NO_MORE_INTERVALS
        return NO_MORE_INTERVALS
    }
}

internal class OrderedIt(private val subs: List<IntervalIt>) : IntervalIt() {
    private var start = -1
    private var end = -1
    private var slop = -1
    private var i = 1

    init {
        subs[0].nextInterval()
    }

    override fun start(): Int = start

    override fun end(): Int = end

    override fun gaps(): Int = slop

    override fun nextInterval(): Int {
        start = NO_MORE_INTERVALS
        end = NO_MORE_INTERVALS
        slop = NO_MORE_INTERVALS
        var lastStart = Int.MAX_VALUE
        var minimizing = false
        var currentIndex = i
        while (true) {
            var prevEnd = subs[currentIndex - 1].end()
            while (true) {
                if (prevEnd >= lastStart) {
                    i = currentIndex
                    return start
                }
                if (currentIndex == subs.size) break
                val current = subs[currentIndex]
                if (minimizing && current.start() > prevEnd) break
                var currentStart: Int
                do {
                    if (current.end() >= lastStart) {
                        i = currentIndex
                        return start
                    }
                    currentStart = current.nextInterval()
                    if (currentStart == NO_MORE_INTERVALS) {
                        i = currentIndex
                        return start
                    }
                } while (currentStart <= prevEnd)
                currentIndex++
                prevEnd = current.end()
            }
            val first = subs[0]
            val s = first.start()
            start = s
            if (s == NO_MORE_INTERVALS) {
                i = currentIndex
                end = NO_MORE_INTERVALS
                return end
            }
            val last = subs[subs.size - 1]
            val e = last.end()
            end = e
            var sl = e - s + 1
            for (sub in subs) sl -= sub.width()
            slop = sl
            currentIndex = 1
            if (first.nextInterval() == NO_MORE_INTERVALS) {
                i = currentIndex
                return start
            }
            lastStart = last.start()
            minimizing = true
        }
    }
}

internal class UnorderedIt(private val subs: List<IntervalIt>) : IntervalIt() {
    private val queue = LucenePriorityQueue<IntervalIt>(subs.size) { a, b -> a.start() < b.start() || (a.start() == b.start() && a.end() >= b.end()) }
    private var start = -1
    private var end = -1
    private var slop = 0
    private var queueEnd = -1

    init {
        for (it in subs) {
            if (it.nextInterval() == NO_MORE_INTERVALS) break
            queue.add(it)
            updateRightExtreme(it)
        }
    }

    private fun updateRightExtreme(it: IntervalIt) {
        if (it.end() > queueEnd) queueEnd = it.end()
    }

    override fun start(): Int = start

    override fun end(): Int = end

    override fun gaps(): Int = slop

    override fun nextInterval(): Int {
        while (queue.size == subs.size && queue.top()!!.start() == start) {
            val it = queue.pop()
            if (it != null && it.nextInterval() != NO_MORE_INTERVALS) {
                queue.add(it)
                updateRightExtreme(it)
            }
        }
        if (queue.size < subs.size) {
            start = NO_MORE_INTERVALS
            end = NO_MORE_INTERVALS
            return start
        }
        do {
            start = queue.top()!!.start()
            end = queueEnd
            var sl = width()
            for (it in subs) sl -= it.width()
            slop = sl
            if (queue.top()!!.end() == end) return start
            val it = queue.pop()
            if (it != null && it.nextInterval() != NO_MORE_INTERVALS) {
                queue.add(it)
                updateRightExtreme(it)
            }
        } while (queue.size == subs.size && end == queueEnd)
        return start
    }
}

internal class DuplicateIt(private val inner: IntervalIt, private val copies: Int) : IntervalIt() {
    private val cache = IntArray(copies * 2) { -1 }
    private var cacheBase = 0
    private var started = false
    private var exhausted = false

    override fun start(): Int = if (exhausted) NO_MORE_INTERVALS else cache[(cacheBase % copies) * 2]

    override fun end(): Int = if (exhausted) NO_MORE_INTERVALS else cache[(((cacheBase + copies - 1) % copies) * 2) + 1]

    // Mirrors Lucene's DuplicateIntervalIterator.width(), including its start - end arithmetic.
    override fun width(): Int {
        var w = 0
        for (i in 0 until copies) {
            val p = (cacheBase + i) % copies
            w += cache[p * 2] - cache[p * 2 + 1] + 1
        }
        return w
    }

    override fun gaps(): Int = (end() - start() + 1) - width()

    override fun nextInterval(): Int {
        if (exhausted) return NO_MORE_INTERVALS
        if (!started) {
            for (i in 0 until copies) if (cacheNext(i) == NO_MORE_INTERVALS) return NO_MORE_INTERVALS
            cacheBase = 0
            started = true
            return start()
        }
        val insert = (cacheBase + copies) % copies
        cacheBase = (cacheBase + 1) % copies
        return cacheNext(insert)
    }

    private fun cacheNext(linePos: Int): Int {
        if (inner.nextInterval() == NO_MORE_INTERVALS) {
            exhausted = true
            return NO_MORE_INTERVALS
        }
        cache[linePos * 2] = inner.start()
        cache[linePos * 2 + 1] = inner.end()
        return start()
    }
}

internal class DisjunctionIt(subs: List<IntervalIt>) : IntervalIt() {
    private val queue = LucenePriorityQueue<IntervalIt>(subs.size) { a, b -> a.end() < b.end() || (a.end() == b.end() && a.start() >= b.start()) }
    private var current: IntervalIt = EMPTY

    init {
        for (it in subs) {
            it.nextInterval()
            queue.add(it)
        }
    }

    override fun start(): Int = current.start()

    override fun end(): Int = current.end()

    override fun gaps(): Int = current.gaps()

    override fun nextInterval(): Int {
        if (current === EMPTY || current === EXHAUSTED) {
            if (queue.size > 0) current = queue.top()!!
            return current.start()
        }
        val start = current.start()
        val end = current.end()
        while (queue.size > 0 && contains(queue.top()!!, start, end)) {
            val it = queue.pop()
            if (it != null && it.nextInterval() != NO_MORE_INTERVALS) queue.add(it)
        }
        if (queue.size == 0) {
            current = EXHAUSTED
            return NO_MORE_INTERVALS
        }
        current = queue.top()!!
        return current.start()
    }

    private fun contains(it: IntervalIt, start: Int, end: Int): Boolean =
        start >= it.start() && start <= it.end() && end >= it.start() && end <= it.end()

    private companion object {
        val EMPTY: IntervalIt = Sentinel(-1)
        val EXHAUSTED: IntervalIt = Sentinel(NO_MORE_INTERVALS)
    }

    private class Sentinel(private val position: Int) : IntervalIt() {
        override fun start(): Int = position

        override fun end(): Int = position

        override fun gaps(): Int = throw UnsupportedOperationException()

        override fun nextInterval(): Int = NO_MORE_INTERVALS
    }
}

internal class FilterIt(private val inner: IntervalIt, private val accept: () -> Boolean) : IntervalIt() {
    override fun start(): Int = inner.start()

    override fun end(): Int = inner.end()

    override fun gaps(): Int = inner.gaps()

    override fun nextInterval(): Int {
        var next: Int
        do {
            next = inner.nextInterval()
        } while (next != NO_MORE_INTERVALS && !accept())
        return next
    }
}

internal class ExtendedIt(private val inner: IntervalIt, private val before: Int, private val after: Int) : IntervalIt() {
    private var positioned = false

    override fun start(): Int {
        if (!positioned) return -1
        val s = inner.start()
        if (s == NO_MORE_INTERVALS) return NO_MORE_INTERVALS
        return maxOf(0, s - before)
    }

    override fun end(): Int {
        if (!positioned) return -1
        var e = inner.end()
        if (e == NO_MORE_INTERVALS) return NO_MORE_INTERVALS
        e += after
        if (e < 0 || e == NO_MORE_INTERVALS) e = NO_MORE_INTERVALS - 1
        return e
    }

    override fun gaps(): Int = inner.gaps()

    override fun nextInterval(): Int {
        positioned = true
        inner.nextInterval()
        return start()
    }
}

/** Lucene's `FilteringIntervalIterator`: [a]'s intervals filtered against [b], with [b] advanced first. */
internal class FilteringIt(val a: IntervalIt, val b: IntervalIt, private val next: FilteringIt.() -> Int) : IntervalIt() {
    var bpos: Boolean = b.nextInterval() != NO_MORE_INTERVALS

    override fun start(): Int = if (!bpos) NO_MORE_INTERVALS else a.start()

    override fun end(): Int = if (!bpos) NO_MORE_INTERVALS else a.end()

    override fun gaps(): Int = a.gaps()

    override fun nextInterval(): Int = next()
}

/** Lucene's `RelativeIterator`: [a]'s intervals, filtered by [b] when [b] is on the document. */
internal class RelativeIt(val a: IntervalIt, val b: IntervalIt?, private val next: RelativeIt.() -> Int) : IntervalIt() {
    var bpos: Boolean = b != null

    override fun start(): Int = a.start()

    override fun end(): Int = a.end()

    override fun gaps(): Int = a.gaps()

    override fun nextInterval(): Int = next()
}

internal class OffsetIt(private val inner: IntervalIt, private val before: Boolean) : IntervalIt() {
    override fun start(): Int = if (before) {
        val pos = inner.start()
        when (pos) {
            -1 -> -1
            NO_MORE_INTERVALS -> NO_MORE_INTERVALS
            else -> maxOf(0, pos - 1)
        }
    } else {
        val pos = inner.end() + 1
        when {
            pos == 0 -> -1
            pos < 0 -> Int.MAX_VALUE
            pos == Int.MAX_VALUE -> Int.MAX_VALUE - 1
            else -> pos
        }
    }

    override fun end(): Int = start()

    override fun gaps(): Int = 0

    override fun nextInterval(): Int {
        inner.nextInterval()
        return start()
    }
}

internal class MinShouldMatchIt(subs: List<IntervalIt>, private val minShouldMatch: Int) : IntervalIt() {
    private val proximityQueue = LucenePriorityQueue<IntervalIt>(minShouldMatch) { a, b -> a.start() < b.start() || (a.start() == b.start() && a.end() >= b.end()) }
    private val backgroundQueue = LucenePriorityQueue<IntervalIt>(subs.size) { a, b -> a.end() < b.end() || (a.end() == b.end() && a.start() >= b.start()) }
    private var start = -1
    private var end = -1
    private var queueEnd = -1
    private var slop = 0

    init {
        for (it in subs) if (it.nextInterval() != NO_MORE_INTERVALS) backgroundQueue.add(it)
        for (i in 0 until minShouldMatch) {
            val it = backgroundQueue.pop() ?: break
            proximityQueue.add(it)
            updateRightExtreme(it)
        }
    }

    private fun updateRightExtreme(it: IntervalIt) {
        if (it.end() > queueEnd) queueEnd = it.end()
    }

    override fun start(): Int = start

    override fun end(): Int = end

    override fun gaps(): Int = slop

    override fun nextInterval(): Int {
        while (proximityQueue.size == minShouldMatch && proximityQueue.top()!!.start() == start) {
            val it = proximityQueue.pop()
            if (it != null && it.nextInterval() != NO_MORE_INTERVALS) {
                backgroundQueue.add(it)
                val next = backgroundQueue.pop()!!
                proximityQueue.add(next)
                updateRightExtreme(next)
            }
        }
        if (proximityQueue.size < minShouldMatch) {
            start = NO_MORE_INTERVALS
            end = NO_MORE_INTERVALS
            return start
        }
        do {
            start = proximityQueue.top()!!.start()
            end = queueEnd
            var sl = width()
            for (it in proximityQueue.elements()) sl -= it.width()
            slop = sl
            if (proximityQueue.top()!!.end() == end) return start
            val lead = proximityQueue.pop()
            if (lead != null) {
                if (lead.nextInterval() != NO_MORE_INTERVALS) backgroundQueue.add(lead)
                val next = backgroundQueue.pop()
                if (next != null) {
                    proximityQueue.add(next)
                    updateRightExtreme(next)
                }
            }
        } while (proximityQueue.size == minShouldMatch && end == queueEnd)
        return start
    }
}

/** Evaluates [IntervalQuery] over a searcher's leaves. */
internal object IntervalSearch {
    private class Needs {
        val terms = LinkedHashSet<Pair<String, String>>()
        val payloadTerms = LinkedHashSet<Pair<String, PayloadTermSource>>()
        val multi = LinkedHashSet<Pair<String, MultiTermSource>>()
    }

    private fun collect(source: IntervalsSource, field: String, needs: Needs) {
        when (source) {
            is TermSource -> needs.terms += field to source.term
            is PayloadTermSource -> needs.payloadTerms += field to source
            is MultiTermSource -> needs.multi += field to source
            is FixedFieldSource -> collect(source.source, source.fixedField, needs)
            else -> for (c in source.children) collect(c, field, needs)
        }
    }

    private fun readPositions(ctx: LeafReaderContext, field: String, term: String, filter: ((ByteArray?) -> Boolean)?): Map<Int, IntArray>? {
        val te = ctx.reader.terms(field)?.iterator() ?: return null
        if (!te.seekExact(term)) return null
        val pe = te.postings(PostingsEnum.ALL)
        val byDoc = HashMap<Int, IntArray>()
        while (true) {
            val d = pe.nextDoc()
            if (d == DocIdSetIterator.NO_MORE_DOCS) break
            val positions = ArrayList<Int>(pe.freq())
            repeat(pe.freq()) {
                val p = pe.nextPosition()
                if (filter == null || filter(pe.payload())) positions += p
            }
            byDoc[d] = positions.toIntArray()
        }
        return byDoc
    }

    private fun prepareContext(
        source: IntervalsSource,
        field: String,
        ctx: LeafReaderContext,
    ): Pair<List<Int>, IntervalDoc> {
        val needs = Needs()
        collect(source, field, needs)
        val expansions = HashMap<Pair<String, MultiTermSource>, List<String>>()
        for ((f, m) in needs.multi) {
            val te = ctx.reader.terms(f)?.iterator() ?: continue
            val matched = ArrayList<String>()
            while (true) {
                val t = te.next() ?: break
                if (m.matches(t)) {
                    matched += t
                    check(matched.size <= m.maxExpansions) { "Automaton [${m.pattern}] expanded to too many terms (limit ${m.maxExpansions})" }
                }
            }
            expansions[f to m] = matched
        }
        val positions = HashMap<Pair<String, String>, Map<Int, IntArray>>()
        for (key in needs.terms + expansions.flatMap { (k, terms) -> terms.map { k.first to it } }) {
            if (key in positions) continue
            readPositions(ctx, key.first, key.second, null)?.let { positions[key] = it }
        }
        val payloadPositions = HashMap<Pair<String, PayloadTermSource>, Map<Int, IntArray>>()
        for (key in needs.payloadTerms) readPositions(ctx, key.first, key.second.term, key.second.filter)?.let { payloadPositions[key] = it }
        val candidates = (positions.values + payloadPositions.values).flatMap { it.keys }.distinct().sorted()
        val doc = IntervalDoc(positions, payloadPositions, expansions)
        return candidates to doc
    }

    fun iterator(source: IntervalsSource, field: String, ctx: LeafReaderContext): IntervalIterator? {
        val (candidates, intervalDoc) = prepareContext(source, field, ctx)
        if (candidates.isEmpty()) return null
        val live = ctx.reader.liveDocs
        return object : IntervalIterator() {
            private var idx = -1
            private var curDoc = -1
            private var curIt: IntervalIt? = null
            private var hasBufferedFirst = false

            override fun docID(): Int = curDoc

            override fun nextDoc(): Int = advanceFromIndex(idx + 1)

            override fun advance(target: Int): Int {
                if (target <= curDoc) return curDoc
                var nextIdx = idx + 1
                while (nextIdx < candidates.size && candidates[nextIdx] < target) {
                    nextIdx++
                }
                return advanceFromIndex(nextIdx)
            }

            private fun advanceFromIndex(startIdx: Int): Int {
                hasBufferedFirst = false
                curIt = null
                var i = startIdx
                while (i < candidates.size) {
                    val d = candidates[i]
                    if (live == null || live.get(d)) {
                        intervalDoc.doc = d
                        val it = source.iterator(intervalDoc, field)
                        if (it != null && it.nextInterval() != NO_MORE_INTERVALS) {
                            idx = i
                            curDoc = d
                            curIt = it
                            hasBufferedFirst = true
                            return d
                        }
                    }
                    i++
                }
                idx = candidates.size
                curDoc = NO_MORE_DOCS
                return NO_MORE_DOCS
            }

            override fun start(): Int = curIt?.start() ?: NO_MORE_INTERVALS

            override fun end(): Int = curIt?.end() ?: NO_MORE_INTERVALS

            override fun gaps(): Int = curIt?.gaps() ?: 0

            override fun nextInterval(): Int {
                val it = curIt ?: return NO_MORE_INTERVALS
                if (hasBufferedFirst) {
                    hasBufferedFirst = false
                    return it.start()
                }
                return it.nextInterval()
            }

            override fun cost(): Long = candidates.size.toLong()

            override fun matchCost(): Float = 1f
        }
    }

    /** Every match of [query] in one segment, keyed by segment-local doc id, scored with [boost] as Lucene's weight. */
    fun leafScores(ctx: LeafReaderContext, query: IntervalQuery, boost: Float): Map<Int, Float> {
        val minExtent = query.source.minExtent
        val result = HashMap<Int, Float>()
        val (candidates, doc) = prepareContext(query.source, query.field, ctx)
        for (d in candidates) {
            doc.doc = d
            val it = query.source.iterator(doc, query.field) ?: continue
            if (it.nextInterval() == NO_MORE_INTERVALS) continue
            var freq = 0f
            do {
                val length = it.end() - it.start() + 1
                freq = (freq + 1.0 / maxOf(length - minExtent + 1, 1)).toFloat()
            } while (it.nextInterval() != NO_MORE_INTERVALS)
            result[d] = scoreOf(query.scoreFunction, freq, boost)
        }
        return result
    }

    fun score(leaves: List<LeafReaderContext>, query: IntervalQuery): Map<Int, Double> {
        val result = HashMap<Int, Double>()
        for (ctx in leaves) {
            val live = ctx.reader.liveDocs
            for ((d, sc) in leafScores(ctx, query, 1f)) if (live == null || live.get(d)) result[ctx.docBase + d] = sc.toDouble()
        }
        return result
    }

    /** The score for sloppy frequency [freq], with [weight] (the boost) applied where Lucene's score functions apply it. */
    fun scoreOf(function: IntervalScoreFunction, freq: Float, weight: Float = 1f): Float = when (function) {
        is IntervalScoreFunction.Saturation -> f32(weight * f32(1.0f - f32(function.pivot / f32(function.pivot + freq))))
        is IntervalScoreFunction.Sigmoid -> {
            val pivotPa = function.pivot.toDouble().pow(function.exp.toDouble())
            (weight * (1.0 - pivotPa / (freq.toDouble().pow(function.exp.toDouble()) + pivotPa))).toFloat()
        }
    }

    /** Rounds to float32: a no-op except on Kotlin/JS, where `Float` arithmetic runs in double precision. */
    private fun f32(x: Float): Float = Float.fromBits(x.toRawBits())
}
