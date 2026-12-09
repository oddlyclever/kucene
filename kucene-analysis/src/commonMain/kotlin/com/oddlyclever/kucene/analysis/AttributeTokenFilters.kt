package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.lowercaseLikeLucene

/**
 * Filters out tokens whose [AttributedToken.type] matches [stopTypes] (or retains only matching
 * types when [useWhiteList] is `true`), preserving original token positions, matching Apache
 * Lucene's `TypeTokenFilter`.
 */
public class TypeTokenFilter(
    public val stopTypes: Set<String>,
    public val useWhiteList: Boolean = false,
) : AttributedTokenFilter {
    override fun filter(tokens: List<AttributedToken>): List<AttributedToken> =
        tokens.filter { attr -> useWhiteList == (attr.type in stopTypes) }
}

/**
 * Emits each token's [AttributedToken.type] as a synonym at the same position (optionally
 * prefixed with [prefix]), unless its type is listed in [ignore], while masking the synonym's
 * [AttributedToken.flags] with [synFlagsMask], matching Apache Lucene's `TypeAsSynonymFilter`.
 */
public class TypeAsSynonymFilter(
    public val prefix: String? = null,
    public val ignore: Set<String>? = null,
    public val synFlagsMask: Int = -1,
) : AttributedTokenFilter {
    override fun filter(tokens: List<AttributedToken>): List<AttributedToken> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<AttributedToken>(tokens.size * 2)
        for (attr in tokens) {
            out.add(attr)
            if (ignore == null || attr.type !in ignore) {
                val synTerm = if (prefix != null) prefix + attr.type else attr.type
                out.add(
                    attr.copy(
                        token = attr.token.copy(term = synTerm, positionLength = 1),
                        flags = attr.flags and synFlagsMask,
                    ),
                )
            }
        }
        return out
    }
}

/**
 * Single pattern-matching rule for [PatternTypingFilter], matching Apache Lucene's
 * `PatternTypingFilter.PatternTypingRule`.
 *
 * @property pattern regular expression matched against each token's term via `find`.
 * @property flags bitmask written to [AttributedToken.flags] when [pattern] matches.
 * @property typeTemplate replacement template (supporting `$0`..`$n` group references) used to
 *   compute [AttributedToken.type].
 */
public data class PatternTypingRule(
    public val pattern: Regex,
    public val flags: Int,
    public val typeTemplate: String,
)

/**
 * Sets [AttributedToken.type] and [AttributedToken.flags] on tokens matched by the first matching
 * rule in [rules], expanding regex capture groups into [PatternTypingRule.typeTemplate], matching
 * Apache Lucene's `PatternTypingFilter`.
 */
public class PatternTypingFilter(
    public val rules: List<PatternTypingRule>,
) : AttributedTokenFilter {
    /** Creates a [PatternTypingFilter] from vararg [rules]. */
    public constructor(vararg rules: PatternTypingRule) : this(rules.toList())

    override fun filter(tokens: List<AttributedToken>): List<AttributedToken> = tokens.map { attr ->
        val term = attr.token.term
        var updated: AttributedToken? = null
        for (rule in rules) {
            val match = rule.pattern.find(term)
            if (match != null) {
                val newType = replaceFirstJavaStyle(term, match, rule.typeTemplate)
                updated = attr.copy(type = newType, flags = rule.flags)
                break
            }
        }
        updated ?: attr
    }

    private fun replaceFirstJavaStyle(
        input: String,
        match: MatchResult,
        template: String,
    ): String = buildString {
        append(input, 0, match.range.first)
        var i = 0
        while (i < template.length) {
            when (val ch = template[i]) {
                '\\' -> {
                    i++
                    if (i >= template.length) {
                        throw IllegalArgumentException("Trailing escape in replacement template")
                    }
                    append(template[i])
                    i++
                }
                '$' -> {
                    i++
                    if (i >= template.length || template[i] !in '0'..'9') {
                        throw IllegalArgumentException("Illegal group reference in replacement template")
                    }
                    var refNum = template[i] - '0'
                    i++
                    while (i < template.length) {
                        val nextCh = template[i]
                        if (nextCh !in '0'..'9') break
                        val nextRef = refNum * 10 + (nextCh - '0')
                        if (nextRef > match.groups.size - 1) break
                        refNum = nextRef
                        i++
                    }
                    append(match.groups[refNum]?.value ?: "")
                }
                else -> {
                    append(ch)
                    i++
                }
            }
        }
        append(input, match.range.last + 1, input.length)
    }
}

/**
 * Drops tokens whose [AttributedToken.flags] contain all bits of [dropFlags], matching Apache
 * Lucene's `DropIfFlaggedFilter`.
 */
public class DropIfFlaggedFilter(
    public val dropFlags: Int,
) : AttributedTokenFilter {
    override fun filter(tokens: List<AttributedToken>): List<AttributedToken> =
        tokens.filter { attr -> (attr.flags and dropFlags) != dropFlags }
}

/**
 * Parses an inline integer term frequency following [delimiter] (for example `"foo|5"`) into
 * [AttributedToken.termFrequency] while stripping the delimiter suffix from [Token.term], matching
 * Apache Lucene's `DelimitedTermFrequencyTokenFilter`.
 */
public class DelimitedTermFrequencyTokenFilter(
    public val delimiter: Char = DEFAULT_DELIMITER,
) : AttributedTokenFilter {
    override fun filter(tokens: List<AttributedToken>): List<AttributedToken> = tokens.map { attr ->
        val term = attr.token.term
        val delimIdx = term.indexOf(delimiter)
        if (delimIdx < 0) {
            attr
        } else {
            val cleanTerm = term.substring(0, delimIdx)
            val tf = term.substring(delimIdx + 1).toInt()
            attr.copy(
                token = attr.token.copy(term = cleanTerm),
                termFrequency = tf,
            )
        }
    }

    public companion object {
        /** Default term-frequency delimiter (`'|'`). */
        public const val DEFAULT_DELIMITER: Char = '|'
    }
}

/**
 * Emits each incoming token twice at the same position—once marked [AttributedToken.keyword] `=`
 * `true` and once marked `false`—so keyword-aware stemmers index both unstemmed and stemmed forms,
 * matching Apache Lucene's `KeywordRepeatFilter`.
 */
public object KeywordRepeatFilter : AttributedTokenFilter {
    override fun filter(tokens: List<AttributedToken>): List<AttributedToken> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<AttributedToken>(tokens.size * 2)
        for (attr in tokens) {
            out.add(attr.copy(keyword = true))
            out.add(attr.copy(keyword = false))
        }
        return out
    }
}

/**
 * Abstract base class marking terms as keywords (`keyword = true`) so keyword-aware filters leave
 * them unchanged, matching Apache Lucene's
 * `org.apache.lucene.analysis.miscellaneous.KeywordMarkerFilter`.
 */
public abstract class KeywordMarkerFilter : AttributedTokenFilter {
    /** Returns `true` if [term] should be marked as a protected keyword. */
    protected abstract fun isKeyword(term: String): Boolean

    final override fun filter(tokens: List<AttributedToken>): List<AttributedToken> = tokens.map { attr ->
        if (attr.keyword || !isKeyword(attr.token.term)) attr else attr.copy(keyword = true)
    }
}

/**
 * Marks tokens matching [keywordSet] (optionally ignoring ASCII/Unicode casing via [ignoreCase])
 * as keywords (`keyword = true`) so keyword-aware filters leave them unchanged, matching Apache
 * Lucene's `SetKeywordMarkerFilter`.
 */
public class SetKeywordMarkerFilter(
    public val keywordSet: Set<String>,
    public val ignoreCase: Boolean = false,
) : KeywordMarkerFilter() {
    private val normalized: Set<String> = if (ignoreCase) {
        keywordSet.mapTo(HashSet(keywordSet.size)) { lowercaseLikeLucene(it) }
    } else {
        keywordSet
    }

    override fun isKeyword(term: String): Boolean {
        val probe = if (ignoreCase) lowercaseLikeLucene(term) else term
        return probe in normalized
    }
}

/**
 * Marks tokens whose full term matches [pattern] as keywords (`keyword = true`) so keyword-aware
 * filters leave them unchanged, matching Apache Lucene's `PatternKeywordMarkerFilter`.
 */
public class PatternKeywordMarkerFilter(
    public val pattern: Regex,
) : KeywordMarkerFilter() {
    override fun isKeyword(term: String): Boolean = pattern.matches(term)
}

/**
 * Parses an inline float query boost following [delimiter] (for example `"foo|0.7"`) into
 * [AttributedToken.boost] while stripping the delimiter suffix from [Token.term], matching Apache
 * Lucene's `DelimitedBoostTokenFilter`.
 */
public class DelimitedBoostTokenFilter(
    public val delimiter: Char = DEFAULT_DELIMITER,
) : AttributedTokenFilter {
    override fun filter(tokens: List<AttributedToken>): List<AttributedToken> = tokens.map { attr ->
        val term = attr.token.term
        val delimIdx = term.indexOf(delimiter)
        if (delimIdx < 0) {
            attr
        } else {
            val cleanTerm = term.substring(0, delimIdx)
            val parsedBoost = term.substring(delimIdx + 1).toFloat()
            attr.copy(
                token = attr.token.copy(term = cleanTerm),
                boost = parsedBoost,
            )
        }
    }

    public companion object {
        /** Default boost delimiter (`'|'`). */
        public const val DEFAULT_DELIMITER: Char = '|'
    }
}
