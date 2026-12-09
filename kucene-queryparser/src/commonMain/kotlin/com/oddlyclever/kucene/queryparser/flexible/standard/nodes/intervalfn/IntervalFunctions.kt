package com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.Intervals
import com.oddlyclever.kucene.IntervalsSource

/**
 * Abstract AST representation for interval query functions (`fn:*`), matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.IntervalFunction`.
 */
public abstract class IntervalFunction {
    /** Converts this interval AST node into an executable [IntervalsSource] for [field] and [analyzer]. */
    public abstract fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource

    /** Formats this function back into canonical `fn:*` query syntax. */
    public abstract override fun toString(): String
}

/**
 * Interval function matching intervals of [source] occurring after intervals of [reference],
 * matching Apache Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.After`.
 */
public class After(
    private val source: IntervalFunction,
    private val reference: IntervalFunction,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.after(source.toIntervalSource(field, analyzer), reference.toIntervalSource(field, analyzer))

    override fun toString(): String = "fn:after($source $reference)"
}

/**
 * Interval function analyzing free [term] text using the active field [Analyzer], matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.AnalyzedText`.
 */
public class AnalyzedText(
    private val term: String,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.analyzedText(term, analyzer, field, 0, true)

    override fun toString(): String =
        if (requiresQuotes(term)) "\"$term\"" else term

    internal companion object {
        internal fun requiresQuotes(term: String): Boolean = term.any { it.isWhitespace() }
    }
}

/**
 * Interval function requiring at least [minShouldMatch] sub-sources in [sources] to match,
 * matching Apache Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.AtLeast`.
 */
public class AtLeast(
    private val minShouldMatch: Int,
    private val sources: List<IntervalFunction>,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.atLeast(minShouldMatch, *sources.map { it.toIntervalSource(field, analyzer) }.toTypedArray())

    override fun toString(): String =
        "fn:atLeast($minShouldMatch ${sources.joinToString(" ")})"
}

/**
 * Interval function matching intervals of [source] occurring before intervals of [reference],
 * matching Apache Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Before`.
 */
public class Before(
    private val source: IntervalFunction,
    private val reference: IntervalFunction,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.before(source.toIntervalSource(field, analyzer), reference.toIntervalSource(field, analyzer))

    override fun toString(): String = "fn:before($source $reference)"
}

/**
 * Interval function matching intervals of [small] contained by intervals of [big], matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.ContainedBy`.
 */
public class ContainedBy(
    private val small: IntervalFunction,
    private val big: IntervalFunction,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.containedBy(small.toIntervalSource(field, analyzer), big.toIntervalSource(field, analyzer))

    override fun toString(): String = "fn:containedBy($small $big)"
}

/**
 * Interval function matching intervals of [big] containing intervals of [small], matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Containing`.
 */
public class Containing(
    private val big: IntervalFunction,
    private val small: IntervalFunction,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.containing(big.toIntervalSource(field, analyzer), small.toIntervalSource(field, analyzer))

    override fun toString(): String = "fn:containing($big $small)"
}

/**
 * Interval function extending [source] intervals by [before] and [after] positions, matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Extend`.
 */
public class Extend(
    private val source: IntervalFunction,
    private val before: Int,
    private val after: Int,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.extend(source.toIntervalSource(field, analyzer), before, after)

    override fun toString(): String = "fn:extend($source $before $after)"
}

/**
 * Interval function expanding [term] within [maxEdits] edits (capped at [maxExpansions]), matching
 * Apache Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.FuzzyTerm`.
 */
public class FuzzyTerm(
    private val term: String,
    maxEdits: Int? = null,
    maxExpansions: Int? = null,
) : IntervalFunction() {
    private val resolvedMaxEdits: Int = maxEdits ?: FuzzyQuery.DEFAULT_MAX_EDITS
    private val resolvedMaxExpansions: Int = maxExpansions ?: Intervals.DEFAULT_MAX_EXPANSIONS

    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.fuzzyTerm(
            term = term,
            maxEdits = resolvedMaxEdits,
            prefixLength = FuzzyQuery.DEFAULT_PREFIX_LENGTH,
            transpositions = FuzzyQuery.DEFAULT_TRANSPOSITIONS,
            maxExpansions = resolvedMaxExpansions,
        )

    override fun toString(): String {
        val renderedTerm = if (AnalyzedText.requiresQuotes(term)) "\"$term\"" else term
        return "fn:fuzzyTerm($renderedTerm $resolvedMaxEdits$resolvedMaxExpansions)"
    }
}

/**
 * Interval function restricting [source] intervals to at most [maxGaps] internal gaps, matching
 * Apache Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.MaxGaps`.
 */
public class MaxGaps(
    private val maxGaps: Int,
    private val source: IntervalFunction,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.maxgaps(maxGaps, source.toIntervalSource(field, analyzer))

    override fun toString(): String = "fn:maxgaps($maxGaps $source)"
}

/**
 * Interval function restricting [source] intervals to maximum width [width], matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.MaxWidth`.
 */
public class MaxWidth(
    private val width: Int,
    private val source: IntervalFunction,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.maxwidth(width, source.toIntervalSource(field, analyzer))

    override fun toString(): String = "fn:maxwidth($width $source)"
}

/**
 * Interval function filtering out [minuend] intervals overlapping [subtrahend], matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.NonOverlapping`.
 */
public class NonOverlapping(
    private val minuend: IntervalFunction,
    private val subtrahend: IntervalFunction,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.nonOverlapping(minuend.toIntervalSource(field, analyzer), subtrahend.toIntervalSource(field, analyzer))

    override fun toString(): String = "fn:nonOverlapping($minuend $subtrahend)"
}

/**
 * Interval function keeping [small] intervals not contained by [big], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.NotContainedBy`.
 */
public class NotContainedBy(
    private val small: IntervalFunction,
    private val big: IntervalFunction,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.notContainedBy(small.toIntervalSource(field, analyzer), big.toIntervalSource(field, analyzer))

    override fun toString(): String = "fn:notContainedBy($small $big)"
}

/**
 * Interval function keeping [minuend] intervals not containing [subtrahend], matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.NotContaining`.
 */
public class NotContaining(
    private val minuend: IntervalFunction,
    private val subtrahend: IntervalFunction,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.notContaining(minuend.toIntervalSource(field, analyzer), subtrahend.toIntervalSource(field, analyzer))

    override fun toString(): String = "fn:notContaining($minuend $subtrahend)"
}

/**
 * Interval function keeping [minuend] intervals not within [positions] of [subtrahend], matching
 * Apache Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.NotWithin`.
 */
public class NotWithin(
    private val minuend: IntervalFunction,
    private val positions: Int,
    private val subtrahend: IntervalFunction,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.notWithin(minuend.toIntervalSource(field, analyzer), positions, subtrahend.toIntervalSource(field, analyzer))

    override fun toString(): String = "fn:notWithin($minuend $positions $subtrahend)"
}

/**
 * Interval function forming a disjunction across [sources], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Or`.
 */
public class Or(
    private val sources: List<IntervalFunction>,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.or(*sources.map { it.toIntervalSource(field, analyzer) }.toTypedArray())

    override fun toString(): String = "fn:or(${sources.joinToString(" ")})"
}

/**
 * Interval function matching [sources] in ascending position order, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Ordered`.
 */
public class Ordered(
    private val sources: List<IntervalFunction>,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.ordered(*sources.map { it.toIntervalSource(field, analyzer) }.toTypedArray())

    override fun toString(): String = "fn:ordered(${sources.joinToString(" ")})"
}

/**
 * Interval function matching [source] intervals overlapping [reference], matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Overlapping`.
 */
public class Overlapping(
    private val source: IntervalFunction,
    private val reference: IntervalFunction,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.overlapping(source.toIntervalSource(field, analyzer), reference.toIntervalSource(field, analyzer))

    override fun toString(): String = "fn:overlapping($source $reference)"
}

/**
 * Interval function matching [sources] as an exact consecutive phrase, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Phrase`.
 */
public class Phrase(
    private val sources: List<IntervalFunction>,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.phrase(*sources.map { it.toIntervalSource(field, analyzer) }.toTypedArray())

    override fun toString(): String = "fn:phrase(${sources.joinToString(" ")})"
}

/**
 * Interval function matching [sources] in any order, matching Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Unordered`.
 */
public class Unordered(
    private val sources: List<IntervalFunction>,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.unordered(*sources.map { it.toIntervalSource(field, analyzer) }.toTypedArray())

    override fun toString(): String = "fn:unordered(${sources.joinToString(" ")})"
}

/**
 * Interval function matching non-overlapping occurrences of [a] and [b] in either order, matching
 * Apache Lucene's
 * `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.UnorderedNoOverlaps`.
 */
public class UnorderedNoOverlaps(
    private val a: IntervalFunction,
    private val b: IntervalFunction,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.unorderedNoOverlaps(a.toIntervalSource(field, analyzer), b.toIntervalSource(field, analyzer))

    override fun toString(): String = "fn:unorderedNoOverlaps($a $b)"
}

/**
 * Interval function expanding wildcard pattern [wildcard] (up to [maxExpansions] when non-zero),
 * matching Apache Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Wildcard`.
 */
public class Wildcard(
    private val wildcard: String,
    private val maxExpansions: Int = 0,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        if (maxExpansions == 0) {
            Intervals.wildcard(wildcard)
        } else {
            Intervals.wildcard(wildcard, maxExpansions)
        }

    override fun toString(): String =
        "fn:wildcard($wildcard${if (maxExpansions == 0) "" else " maxExpansions:$maxExpansions"})"
}

/**
 * Interval function keeping [source] intervals within [positions] of [reference], matching Apache
 * Lucene's `org.apache.lucene.queryparser.flexible.standard.nodes.intervalfn.Within`.
 */
public class Within(
    private val source: IntervalFunction,
    private val positions: Int,
    private val reference: IntervalFunction,
) : IntervalFunction() {
    override fun toIntervalSource(field: String, analyzer: Analyzer): IntervalsSource =
        Intervals.within(source.toIntervalSource(field, analyzer), positions, reference.toIntervalSource(field, analyzer))

    override fun toString(): String = "fn:within($source $positions $reference)"
}
