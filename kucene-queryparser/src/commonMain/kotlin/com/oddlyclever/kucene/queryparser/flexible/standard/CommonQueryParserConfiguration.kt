package com.oddlyclever.kucene.queryparser.flexible.standard

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.DateTools

/**
 * Common query-parser configuration options shared by classic and flexible query parsers, matching
 * Apache Lucene's `org.apache.lucene.queryparser.flexible.standard.CommonQueryParserConfiguration`.
 */
public interface CommonQueryParserConfiguration {
    /** Controls whether leading `*` and `?` wildcards are allowed (`false` by default). */
    public fun setAllowLeadingWildcard(allowLeadingWildcard: Boolean)

    /** Returns whether leading `*` and `?` wildcards are allowed. */
    public fun getAllowLeadingWildcard(): Boolean

    /** Enables or disables position-increment gap handling in phrase queries. */
    public fun setEnablePositionIncrements(enabled: Boolean)

    /** Returns `true` if position increments are enabled. */
    public fun getEnablePositionIncrements(): Boolean

    /** Sets the required exact prefix length for fuzzy queries. */
    public fun setFuzzyPrefixLength(fuzzyPrefixLength: Int)

    /** Returns the required exact prefix length for fuzzy queries. */
    public fun getFuzzyPrefixLength(): Int

    /** Sets minimum similarity / edit distance for fuzzy queries. */
    public fun setFuzzyMinSim(fuzzyMinSim: Float)

    /** Returns minimum similarity / edit distance for fuzzy queries. */
    public fun getFuzzyMinSim(): Float

    /** Sets default slop for multi-term phrase queries. */
    public fun setPhraseSlop(defaultPhraseSlop: Int)

    /** Returns default slop for multi-term phrase queries. */
    public fun getPhraseSlop(): Int

    /** Configures the [Analyzer] used to analyze query terms. */
    public fun setAnalyzer(analyzer: Analyzer)

    /** Returns the active [Analyzer]. */
    public fun getAnalyzer(): Analyzer?

    /** Sets default [DateTools.Resolution] used when parsing date range bounds. */
    public fun setDateResolution(dateResolution: DateTools.Resolution)
}
