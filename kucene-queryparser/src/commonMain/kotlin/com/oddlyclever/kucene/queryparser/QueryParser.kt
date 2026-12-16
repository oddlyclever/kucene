package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MultiPhraseQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.DateTools
import com.oddlyclever.kucene.MultiTermRewrite
import com.oddlyclever.kucene.MultiTermScoringQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.SynonymQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.lowercaseLikeLucene

/** Thrown when a query string cannot be parsed by [QueryParser]. */
public class QueryParseException(message: String) : IllegalArgumentException(message)

/** Default boolean operator applied between adjacent clauses when `AND`/`OR` is omitted. */
public enum class DefaultOperator {
    /** Clauses are optional (`Occur.Should`) by default. */
    Or,

    /** Clauses are required (`Occur.Must`) by default. */
    And,
}

/**
 * Parses classic Lucene query syntax (`*:*`, terms, `field:value`, `"phrase"~slop`, `term~`, `term~N`,
 * `term~0.8`, `/regexp/`, `prefix*`, `*`/`?` wildcards, `[a TO b]` / `{a TO b}` ranges, `^boost`,
 * `+`, `-`, `AND`, `OR`, `NOT`, parentheses, and backslash escapes) into a Kucene [Query].
 *
 * As in Lucene's grammar, only space, tab, CR, LF and U+3000 separate clauses; a no-break space is
 * part of the term it sits in. Wildcard, prefix and range terms are lowercased one code point at a
 * time, as Lucene's `LowerCaseFilter` would.
 *
 * The settable properties mirror Lucene's `QueryParser` setters and defaults: [defaultOperator],
 * [allowLeadingWildcard], [phraseSlop], [fuzzyMinSim], [fuzzyPrefixLength],
 * [autoGeneratePhraseQueries] and [splitOnWhitespace]. Terms that analyze to several tokens at one
 * position become a [SynonymQuery], as Lucene's `QueryBuilder` does.
 */
public open class QueryParser internal constructor(
    internal val defaultField: String?,
    internal val analyzer: Analyzer,
    defaultOperator: DefaultOperator,
    internal val fieldAnalyzers: Map<String, Analyzer>,
    @Suppress("UNUSED_PARAMETER") allowNullField: Boolean,
) {
    /** The operator between clauses that have none, like Lucene's `setDefaultOperator`. */
    public var defaultOperator: DefaultOperator = defaultOperator

    /**
     * Whether `*` or `?` may start a wildcard term, like Lucene's `setAllowLeadingWildcard`. Off by
     * default, so `*eout` throws [QueryParseException]; a leading wildcard has to scan every term.
     */
    public var allowLeadingWildcard: Boolean = false

    /**
     * How prefix, wildcard, regexp and range queries score their matching terms, like Lucene's
     * `setMultiTermRewriteMethod`. `null`, the default, keeps Lucene's constant-score rewrite.
     */
    public var multiTermRewriteMethod: MultiTermRewrite? = null

    /**
     * The resolution range endpoints that read as dates are converted at, like Lucene's `setDateResolution`.
     * `null`, the default, leaves range endpoints as typed, as Lucene does when no resolution is set.
     */
    public var dateResolution: DateTools.Resolution? = null

    private val fieldDateResolutions = HashMap<String, DateTools.Resolution>()

    /** Sets the date resolution for [field] alone, like Lucene's `setDateResolution(String, Resolution)`. */
    public fun setDateResolution(field: String, resolution: DateTools.Resolution) {
        fieldDateResolutions[field] = resolution
    }

    /** The date resolution for [field], like Lucene's `getDateResolution`. */
    public fun getDateResolution(field: String): DateTools.Resolution? = fieldDateResolutions[field] ?: dateResolution

    /**
     * Offset of the local time zone from UTC, in milliseconds, used to place parsed dates, like Lucene's
     * `setTimeZone`. UTC by default; Lucene defaults to the JVM's zone, which common code cannot see.
     */
    public var timeZoneOffsetMillis: Long = 0L

    /**
     * Parses a range endpoint as a date, returning epoch milliseconds of its local midnight, or `null` when it is
     * not a date, like the `DateFormat` Lucene's parser takes from `setLocale`. The default reads US short dates
     * (`M/d/yy`, leniently), which is Lucene's behaviour for `Locale.US`.
     */
    public var dateParser: (String) -> Long? = { parseUsShortDate(it, timeZoneOffsetMillis) }

    /** [query] scored with [multiTermRewriteMethod], when one is set. */
    private fun withRewrite(query: Query): Query = multiTermRewriteMethod?.let { MultiTermScoringQuery(query, it) } ?: query

    /** Slop for quoted phrases that give none, like Lucene's `setPhraseSlop`. */
    public var phraseSlop: Int = 0

    /**
     * Similarity for `term~` without a number, like Lucene's `setFuzzyMinSim`: a whole number is an
     * edit distance, a fraction below 1 a similarity. Defaults to 2 edits.
     */
    public var fuzzyMinSim: Float = FuzzyQuery.DEFAULT_MAX_EDITS.toFloat()

    /** Leading characters a fuzzy term must match exactly, like Lucene's `setFuzzyPrefixLength`. */
    public var fuzzyPrefixLength: Int = FuzzyQuery.DEFAULT_PREFIX_LENGTH

    /**
     * Whether an unquoted term that analyzes to several positions becomes a phrase, like Lucene's
     * `setAutoGeneratePhraseQueries`. Throws [IllegalArgumentException] when set to `true` while
     * [splitOnWhitespace] is `false` (the default), as Lucene does: set [splitOnWhitespace] first.
     */
    public var autoGeneratePhraseQueries: Boolean = false
        set(value) {
            require(!(value && !splitOnWhitespace)) { "setAutoGeneratePhraseQueries(true) is disallowed when getSplitOnWhitespace() == false" }
            field = value
        }

    /**
     * Whether query text is split on whitespace before analysis, like Lucene's `setSplitOnWhitespace`.
     * Off by default, as in Lucene: consecutive plain terms are analyzed together, so multi-word
     * synonyms can apply. Throws [IllegalArgumentException] when set to `false` while
     * [autoGeneratePhraseQueries] is on.
     */
    public var splitOnWhitespace: Boolean = false
        set(value) {
            require(!(!value && autoGeneratePhraseQueries)) { "setSplitOnWhitespace(false) is disallowed when getAutoGeneratePhraseQueries() == true" }
            field = value
        }

    /** Creates a classic [QueryParser] targeting [defaultField]. */
    public constructor(
        defaultField: String,
        analyzer: Analyzer = StandardAnalyzer,
        defaultOperator: DefaultOperator = DefaultOperator.Or,
        fieldAnalyzers: Map<String, Analyzer> = emptyMap(),
    ) : this(defaultField, analyzer, defaultOperator, fieldAnalyzers, false)

    /**
     * Parses [queryText] into a [Query], throwing [QueryParseException] on invalid syntax, and also when
     * a boolean query would exceed [com.oddlyclever.kucene.IndexSearcher.maxClauseCount], as Lucene does.
     */
    public open fun parse(queryText: String): Query =
        try {
            parseUnchecked(queryText)
        } catch (e: com.oddlyclever.kucene.IndexSearcher.TooManyClauses) {
            throw QueryParseException("Cannot parse '$queryText': too many boolean clauses")
        }

    private fun parseUnchecked(queryText: String): Query {
        val tokens = tokenize(queryText)
        if (tokens.isEmpty()) {
            throw QueryParseException("Cannot parse empty query")
        }
        val parser = Parser(tokens)
        val query = parser.parseQuery(defaultField, requireClosingParen = false)
        if (!parser.isAtEnd()) {
            throw QueryParseException("Unexpected token at end of query: ${parser.peek()}")
        }
        return query ?: throw QueryParseException("Query produced no searchable clauses")
    }

    private fun analyzerFor(field: String): Analyzer = fieldAnalyzers[field] ?: analyzer

    private fun foldsCase(field: String): Boolean =
        analyzerFor(field).tokenize(field, "A").singleOrNull()?.term == "a"

    private enum class Conjunction { None, And, Or }
    private enum class Modifier { None, Req, Not }

    private sealed interface LexToken {
        data object LParen : LexToken
        data object RParen : LexToken
        data object Plus : LexToken
        data object Minus : LexToken
        data object Colon : LexToken
        data object And : LexToken
        data object Or : LexToken
        data object Not : LexToken
        data class Boost(val value: Float) : LexToken
        data class Phrase(val text: String, val slop: Int?) : LexToken
        data class Range(
            val lower: String?,
            val upper: String?,
            val includeLower: Boolean,
            val includeUpper: Boolean,
        ) : LexToken
        data class Term(
            val literal: String,
            val wildcardPattern: String?,
            val isSimplePrefix: Boolean,
        ) : LexToken
        data class Fuzzy(val term: String, val similarity: Float?) : LexToken
        data class Regexp(val pattern: String) : LexToken
    }

    private fun tokenize(input: String): List<LexToken> {
        val out = mutableListOf<LexToken>()
        var i = 0
        val n = input.length

        fun maybeReadBoost() {
            if (i < n && input[i] == '^') {
                i++
                val start = i
                while (i < n && !isQueryWhitespace(input[i]) && input[i] != ')' && input[i] != '(' && input[i] != '"') {
                    i++
                }
                val raw = input.substring(start, i)
                val boost = raw.toFloatOrNull()
                    ?: throw QueryParseException("Invalid boost value: '$raw'")
                if (!boost.isFinite() || boost < 0.0f) {
                    throw QueryParseException("Boost must be finite and non-negative: $boost")
                }
                out.add(LexToken.Boost(boost))
            }
        }

        while (i < n) {
            val ch = input[i]
            if (isQueryWhitespace(ch)) {
                i++
                continue
            }

            when (ch) {
                '(' -> {
                    out.add(LexToken.LParen)
                    i++
                }
                ')' -> {
                    out.add(LexToken.RParen)
                    i++
                    maybeReadBoost()
                }
                '+' -> {
                    out.add(LexToken.Plus)
                    i++
                }
                '-' -> {
                    out.add(LexToken.Minus)
                    i++
                }
                ':' -> {
                    out.add(LexToken.Colon)
                    i++
                }
                '"' -> {
                    val (phrase, nextIdx) = readQuoted(input, i)
                    i = nextIdx
                    var slop: Int? = null
                    if (i < n && input[i] == '~') {
                        i++
                        val numStart = i
                        while (i < n && !isQueryWhitespace(input[i]) && input[i] != ')' && input[i] != '(' && input[i] != '^') {
                            i++
                        }
                        val slopStr = input.substring(numStart, i)
                        val parsedSlop = slopStr.toIntOrNull()
                            ?: throw QueryParseException("Invalid phrase slop value: '$slopStr'")
                        slop = parsedSlop
                        if (parsedSlop < 0) {
                            throw QueryParseException("Phrase slop must be non-negative: $slop")
                        }
                    }
                    out.add(LexToken.Phrase(phrase, slop))
                    maybeReadBoost()
                }
                '[', '{' -> {
                    val (rangeToken, nextIdx) = readRange(input, i)
                    i = nextIdx
                    out.add(rangeToken)
                    maybeReadBoost()
                }
                '/' -> {
                    i++ // consume opening '/'
                    val sb = StringBuilder()
                    var closed = false
                    while (i < n) {
                        val c = input[i]
                        if (c == '\\') {
                            if (i + 1 >= n) throw QueryParseException("Unterminated regexp literal")
                            val escaped = input[i + 1]
                            if (escaped == '/') {
                                sb.append('/')
                            } else {
                                sb.append('\\').append(escaped)
                            }
                            i += 2
                        } else if (c == '/') {
                            i++
                            closed = true
                            break
                        } else {
                            sb.append(c)
                            i++
                        }
                    }
                    if (!closed) {
                        throw QueryParseException("Unterminated regexp literal")
                    }
                    out.add(LexToken.Regexp(sb.toString()))
                    maybeReadBoost()
                }
                else -> {
                    val literalSb = StringBuilder()
                    val patternSb = StringBuilder()
                    var hasUnescapedWildcard = false
                    var wildcardCount = 0
                    var lastWasTrailingStar = false
                    var sawEscapedChar = false

                    while (i < n) {
                        val c = input[i]
                        if (isQueryWhitespace(c) || c == '(' || c == ')' || c == ':' || c == '"' || c == '^' || c == '[' || c == '{' || c == '~') {
                            break
                        }
                        if (c == '\\') {
                            if (i + 1 >= n) throw QueryParseException("Trailing backslash in query")
                            val escaped = input[i + 1]
                            literalSb.append(escaped)
                            if (escaped == '*' || escaped == '?' || escaped == '\\') {
                                patternSb.append('\\').append(escaped)
                            } else {
                                patternSb.append(escaped)
                            }
                            sawEscapedChar = true
                            lastWasTrailingStar = false
                            i += 2
                        } else if (c == '*' || c == '?') {
                            hasUnescapedWildcard = true
                            wildcardCount++
                            patternSb.append(c)
                            literalSb.append(c)
                            val atEnd = (i + 1 >= n || isQueryWhitespace(input[i + 1]) || input[i + 1] == ')' || input[i + 1] == '^' || input[i + 1] == ':')
                            lastWasTrailingStar = (c == '*' && wildcardCount == 1 && atEnd)
                            i++
                        } else {
                            literalSb.append(c)
                            patternSb.append(c)
                            lastWasTrailingStar = false
                            i++
                        }
                    }

                    val literal = literalSb.toString()
                    if (i < n && input[i] == '~') {
                        if (hasUnescapedWildcard) {
                            throw QueryParseException("Wildcard pattern cannot have fuzzy modifier '~': $literal")
                        }
                        if (literal.isEmpty()) {
                            throw QueryParseException("Missing term before fuzzy modifier '~'")
                        }
                        i++ // consume '~'
                        val simStart = i
                        while (i < n && !isQueryWhitespace(input[i]) &&
                            input[i] != ')' && input[i] != '(' && input[i] != '"' &&
                            input[i] != '^' && input[i] != ':' && input[i] != '[' && input[i] != '{'
                        ) {
                            i++
                        }
                        val sim: Float? = if (i == simStart) {
                            null
                        } else {
                            val rawSim = input.substring(simStart, i)
                            val parsed = rawSim.toFloatOrNull()
                                ?: throw QueryParseException("Invalid fuzzy similarity '$rawSim'")
                            if (!parsed.isFinite() || parsed < 0.0f) {
                                throw QueryParseException("Fuzzy similarity must be non-negative: $parsed")
                            }
                            if (parsed >= 1.0f && parsed != parsed.toInt().toFloat()) {
                                throw QueryParseException("Fractional edit distance >= 1 is not supported: $rawSim")
                            }
                            parsed
                        }
                        out.add(LexToken.Fuzzy(literal, sim))
                    } else if (!hasUnescapedWildcard && !sawEscapedChar) {
                        when (literal) {
                            "AND" -> out.add(LexToken.And)
                            "OR" -> out.add(LexToken.Or)
                            "NOT" -> out.add(LexToken.Not)
                            else -> out.add(LexToken.Term(literal, wildcardPattern = null, isSimplePrefix = false))
                        }
                    } else if (hasUnescapedWildcard) {
                        val simplePrefix = lastWasTrailingStar && wildcardCount == 1 && !sawEscapedChar
                        out.add(
                            LexToken.Term(
                                literal = literal,
                                wildcardPattern = patternSb.toString(),
                                isSimplePrefix = simplePrefix,
                            ),
                        )
                    } else {
                        out.add(LexToken.Term(literal, wildcardPattern = null, isSimplePrefix = false))
                    }
                    maybeReadBoost()
                }
            }
        }
        return out
    }

    private fun readQuoted(input: String, quoteIndex: Int): Pair<String, Int> {
        var i = quoteIndex + 1
        val n = input.length
        val sb = StringBuilder()
        while (i < n) {
            val c = input[i]
            if (c == '\\') {
                if (i + 1 >= n) throw QueryParseException("Trailing backslash in quoted phrase")
                sb.append(input[i + 1])
                i += 2
            } else if (c == '"') {
                return sb.toString() to (i + 1)
            } else {
                sb.append(c)
                i++
            }
        }
        throw QueryParseException("Unterminated quoted phrase")
    }

    private fun readRange(input: String, openIndex: Int): Pair<LexToken.Range, Int> {
        val includeLower = input[openIndex] == '['
        var i = openIndex + 1
        val n = input.length

        fun skipWs() {
            while (i < n && isQueryWhitespace(input[i])) i++
        }

        fun readBound(): Pair<String, Boolean> {
            skipWs()
            if (i >= n) throw QueryParseException("Unterminated range query")
            if (input[i] == '"') {
                val (text, next) = readQuoted(input, i)
                i = next
                return text to true
            }
            val sb = StringBuilder()
            while (i < n && !isQueryWhitespace(input[i]) && input[i] != ']' && input[i] != '}') {
                val c = input[i]
                if (c == '\\') {
                    if (i + 1 >= n) throw QueryParseException("Trailing backslash in range bound")
                    sb.append(input[i + 1])
                    i += 2
                } else {
                    sb.append(c)
                    i++
                }
            }
            if (sb.isEmpty()) throw QueryParseException("Missing bound in range query")
            return sb.toString() to false
        }

        val (lowerRaw, lowerQuoted) = readBound()
        skipWs()
        if (i + 2 > n || input.substring(i, i + 2) != "TO") {
            throw QueryParseException("Expected 'TO' in range query")
        }
        i += 2
        if (i >= n || !isQueryWhitespace(input[i])) {
            throw QueryParseException("Expected whitespace after 'TO' in range query")
        }
        val (upperRaw, upperQuoted) = readBound()
        skipWs()
        if (i >= n || (input[i] != ']' && input[i] != '}')) {
            throw QueryParseException("Unterminated range query")
        }
        val includeUpper = input[i] == ']'
        i++

        val lower = if (!lowerQuoted && lowerRaw == "*") null else lowerRaw
        val upper = if (!upperQuoted && upperRaw == "*") null else upperRaw
        return LexToken.Range(lower, upper, includeLower, includeUpper) to i
    }

    private inner class Parser(
        private val tokens: List<LexToken>,
    ) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= tokens.size

        fun peek(offset: Int = 0): LexToken? = tokens.getOrNull(pos + offset)

        fun advance(): LexToken = tokens[pos++]

        private fun isPlainTerm(t: LexToken?): Boolean = t is LexToken.Term && t.wildcardPattern == null

        /**
         * A plain term that Lucene's grammar lets join a multi-term run: not followed by `:`, `^`, a lone
         * `*`, `AND` or `OR` (Lucene's `disallowedPostMultiTerm`; a fuzzy `~` is already its own token).
         */
        fun isMergeableTermAt(offset: Int): Boolean {
            if (!isPlainTerm(peek(offset))) return false
            val after = peek(offset + 1)
            return after !is LexToken.Colon && after !is LexToken.Boost && after !is LexToken.And && after !is LexToken.Or &&
                !(after is LexToken.Term && after.literal == "*" && after.wildcardPattern != null)
        }

        /** Two plain terms in a row, the second free to join, start Lucene's MultiTerm production. */
        fun isMultiTermStart(): Boolean = isPlainTerm(peek(0)) && peek(1) !is LexToken.Colon && isMergeableTermAt(1)

        fun parseQuery(field: String?, requireClosingParen: Boolean): Query? {
            val clauses = mutableListOf<BooleanClause>()

            while (!isAtEnd()) {
                val next = peek()
                if (next is LexToken.RParen) {
                    if (!requireClosingParen) {
                        throw QueryParseException("Unmatched closing parenthesis ')'")
                    }
                    advance()
                    return finishBooleanQuery(clauses)
                }

                val conj = if (clauses.isNotEmpty()) {
                    when (peek()) {
                        LexToken.And -> {
                            advance()
                            Conjunction.And
                        }
                        LexToken.Or -> {
                            advance()
                            Conjunction.Or
                        }
                        else -> Conjunction.None
                    }
                } else {
                    when (peek()) {
                        LexToken.And, LexToken.Or ->
                            throw QueryParseException("Unexpected binary operator ${peek()}")
                        else -> Conjunction.None
                    }
                }

                if (isAtEnd() || peek() is LexToken.RParen) {
                    if (conj != Conjunction.None) {
                        throw QueryParseException("Dangling boolean operator before end of expression")
                    }
                    continue
                }

                val mod = when (peek()) {
                    LexToken.Plus -> {
                        advance()
                        Modifier.Req
                    }
                    LexToken.Minus -> {
                        advance()
                        Modifier.Not
                    }
                    LexToken.Not -> {
                        advance()
                        Modifier.Not
                    }
                    else -> Modifier.None
                }

                if (isAtEnd() || peek() is LexToken.RParen || peek() is LexToken.And || peek() is LexToken.Or) {
                    throw QueryParseException("Expected clause after modifier")
                }

                if (!splitOnWhitespace && conj == Conjunction.None && mod == Modifier.None && isMultiTermStart()) {
                    // Lucene's MultiTerm production: consecutive plain terms are analyzed as one text.
                    val words = mutableListOf((advance() as LexToken.Term).literal)
                    while (isMergeableTermAt(0)) words.add((advance() as LexToken.Term).literal)
                    addClause(clauses, Conjunction.None, Modifier.None, getFieldQuery(field, words.joinToString(" "), quoted = false))
                    continue
                }

                val q = parseClause(field)
                addClause(clauses, conj, mod, q)
            }

            if (requireClosingParen) {
                throw QueryParseException("Missing closing parenthesis ')'")
            }
            return finishBooleanQuery(clauses)
        }

        private fun parseClause(currentField: String?): Query? {
            val first = peek()
            var targetField = currentField

            // Match *:* -> MatchAllDocsQuery (with optional boost)
            if (first is LexToken.Term && first.literal == "*" &&
                peek(1) is LexToken.Colon &&
                peek(2).let { it is LexToken.Term && it.literal == "*" }
            ) {
                advance() // *
                advance() // :
                advance() // *
                var q: Query = MatchAllDocsQuery
                val maybeBoost = peek()
                if (maybeBoost is LexToken.Boost) {
                    advance()
                    q = BoostQuery(q, maybeBoost.value)
                }
                return q
            }

            // Check for field:clause syntax.
            if (first is LexToken.Term && first.wildcardPattern == null && peek(1) is LexToken.Colon) {
                targetField = first.literal
                advance() // field name
                advance() // colon
                if (isAtEnd() || peek() is LexToken.RParen) {
                    throw QueryParseException("Expected value after '$targetField:'")
                }
            }

            var q: Query? = when (val tok = advance()) {
                LexToken.LParen -> parseQuery(targetField, requireClosingParen = true)
                is LexToken.Phrase -> getPhraseQuery(targetField, tok.text, tok.slop ?: phraseSlop)
                is LexToken.Range -> getRangeQuery(
                    targetField,
                    tok.lower,
                    tok.upper,
                    tok.includeLower,
                    tok.includeUpper,
                )
                is LexToken.Fuzzy -> getFuzzyQuery(targetField, tok.term, tok.similarity ?: fuzzyMinSim)
                is LexToken.Regexp -> getRegexpQuery(targetField, tok.pattern)
                is LexToken.Term -> {
                    val pattern = tok.wildcardPattern
                    if (pattern != null) {
                        if (tok.isSimplePrefix) {
                            getPrefixQuery(targetField, pattern.dropLast(1))
                        } else {
                            getWildcardQuery(targetField, pattern)
                        }
                    } else {
                        getFieldQuery(targetField, tok.literal, quoted = false)
                    }
                }
                else -> throw QueryParseException("Unexpected token in clause: $tok")
            }

            val maybeBoost = peek()
            if (maybeBoost is LexToken.Boost) {
                advance()
                if (q != null) {
                    q = BoostQuery(q, maybeBoost.value)
                }
            }
            return q
        }

        private fun addClause(
            clauses: MutableList<BooleanClause>,
            conj: Conjunction,
            mods: Modifier,
            q: Query?,
        ) {
            if (clauses.isNotEmpty() && conj == Conjunction.And) {
                val last = clauses.last()
                if (last.occur != Occur.MustNot) {
                    clauses[clauses.lastIndex] = last.copy(occur = Occur.Must)
                }
            }
            if (clauses.isNotEmpty() && defaultOperator == DefaultOperator.And && conj == Conjunction.Or) {
                val last = clauses.last()
                if (last.occur != Occur.MustNot) {
                    clauses[clauses.lastIndex] = last.copy(occur = Occur.Should)
                }
            }

            if (q == null) return

            val prohibited = mods == Modifier.Not
            val required = if (defaultOperator == DefaultOperator.Or) {
                mods == Modifier.Req || (conj == Conjunction.And && !prohibited)
            } else {
                !prohibited && conj != Conjunction.Or
            }

            val occur = when {
                prohibited -> Occur.MustNot
                required -> Occur.Must
                else -> Occur.Should
            }
            clauses.add(BooleanClause(q, occur))
        }

        private fun finishBooleanQuery(clauses: List<BooleanClause>): Query? {
            if (clauses.isEmpty()) return null
            if (clauses.size == 1 && clauses[0].occur != Occur.MustNot) {
                return clauses[0].query
            }
            return BooleanQuery(clauses)
        }
    }

    /**
     * Builds a query for an analyzed field value (quoted or unquoted). Subclasses such as
     * [MultiFieldQueryParser] override this to expand `field == null` across multiple fields.
     */
    protected open fun getFieldQuery(field: String?, queryText: String, quoted: Boolean): Query? {
        val target = requireNotNull(field) { "Field must not be null" }
        val occur = if (defaultOperator == DefaultOperator.And) Occur.Must else Occur.Should
        return buildAnalyzedFieldQuery(analyzerFor(target), target, queryText, quoted || autoGeneratePhraseQueries, occur, phraseSlop)
    }

    /** Builds a phrase query for [queryText] with [slop]. */
    protected open fun getPhraseQuery(field: String?, queryText: String, slop: Int): Query? {
        val base = getFieldQuery(field, queryText, quoted = true) ?: return null
        return when (base) {
            is PhraseQuery -> if (base.slop == slop) base else base.copy(slop = slop)
            is MultiPhraseQuery -> if (base.slop == slop) base else base.copy(slop = slop)
            else -> base
        }
    }

    /** Builds a prefix query for [termStr] (without the trailing `*`). */
    protected open fun getPrefixQuery(field: String?, termStr: String): Query? {
        val target = requireNotNull(field) { "Field must not be null" }
        if (!allowLeadingWildcard && termStr.startsWith("*")) {
            throw QueryParseException("'*' not allowed as first character in PrefixQuery")
        }
        val normalized = if (termStr.isEmpty()) {
            ""
        } else if (foldsCase(target)) {
            lowercaseLikeLucene(termStr)
        } else {
            termStr
        }
        return withRewrite(PrefixQuery(target, normalized))
    }

    /** Builds a wildcard query for [termStr]. */
    protected open fun getWildcardQuery(field: String?, termStr: String): Query? {
        val target = requireNotNull(field) { "Field must not be null" }
        if (!allowLeadingWildcard && (termStr.startsWith("*") || termStr.startsWith("?"))) {
            throw QueryParseException("'*' or '?' not allowed as first character in WildcardQuery")
        }
        val normalizedPattern = if (foldsCase(target)) lowercaseLikeLucene(termStr) else termStr
        return withRewrite(WildcardQuery(target, normalizedPattern))
    }

    /** Builds a fuzzy query for [termStr] with [minSimilarity]. */
    protected open fun getFuzzyQuery(field: String?, termStr: String, minSimilarity: Float): Query? {
        val target = requireNotNull(field) { "Field must not be null" }
        val normalized = if (foldsCase(target)) lowercaseLikeLucene(termStr) else termStr
        var cpCount = 0
        var idx = 0
        while (idx < normalized.length) {
            val c = normalized[idx++]
            if (c.isHighSurrogate() && idx < normalized.length && normalized[idx].isLowSurrogate()) {
                idx++
            }
            cpCount++
        }
        val edits = FuzzyQuery.floatToEdits(minSimilarity, cpCount)
        return FuzzyQuery(field = target, term = normalized, maxEdits = edits, prefixLength = fuzzyPrefixLength)
    }

    /** Builds a regular-expression query for [termStr]. */
    protected open fun getRegexpQuery(field: String?, termStr: String): Query? {
        val target = requireNotNull(field) { "Field must not be null" }
        val normalized = if (foldsCase(target)) lowercaseLikeLucene(termStr) else termStr
        return try {
            withRewrite(RegexpQuery(field = target, pattern = normalized))
        } catch (e: IllegalArgumentException) {
            throw QueryParseException(e.message ?: "Invalid regexp: '$termStr'")
        }
    }

    /** Builds a term range query between [part1] and [part2]. */
    protected open fun getRangeQuery(
        field: String?,
        part1: String?,
        part2: String?,
        startInclusive: Boolean,
        endInclusive: Boolean,
    ): Query? {
        val target = requireNotNull(field) { "Field must not be null" }
        // Lucene converts endpoints that parse as dates, the upper one to the end of its day when inclusive.
        val resolution = getDateResolution(target)
        var p1 = part1
        var p2 = part2
        if (resolution != null) {
            p1 = part1?.let { dateParser(it) }?.let { DateTools.timeToString(it, resolution) } ?: part1
            p2 = part2?.let { dateParser(it) }?.let { DateTools.timeToString(if (endInclusive) it + MILLIS_PER_DAY - 1 else it, resolution) } ?: part2
        }
        val fold = foldsCase(target)
        val lower = p1?.let { if (fold) lowercaseLikeLucene(it) else it }
        val upper = p2?.let { if (fold) lowercaseLikeLucene(it) else it }
        return withRewrite(
            TermRangeQuery(
                field = target,
                lowerTerm = lower,
                upperTerm = upper,
                includeLower = startInclusive,
                includeUpper = endInclusive,
            ),
        )
    }

    /** Returns the analyzer configured for [field]. */
    internal fun analyzerForField(field: String): Analyzer = analyzerFor(field)

    public companion object {
        /**
         * Returns a string where characters with special meaning in Lucene's query syntax are
         * escaped with a leading backslash, matching `QueryParserBase.escape(String)`.
         */
        public fun escape(s: String): String {
            val sb = StringBuilder(s.length)
            for (c in s) {
                if (c == '\\' || c == '+' || c == '-' || c == '!' || c == '(' || c == ')' ||
                    c == ':' || c == '^' || c == '[' || c == ']' || c == '\"' || c == '{' ||
                    c == '}' || c == '~' || c == '*' || c == '?' || c == '|' || c == '&' ||
                    c == '/'
                ) {
                    sb.append('\\')
                }
                sb.append(c)
            }
            return sb.toString()
        }
    }
}

internal fun analyzerFoldsCase(analyzer: Analyzer, field: String): Boolean =
    analyzer.tokenize(field, "A").singleOrNull()?.term == "a"

internal fun buildAnalyzedFieldQuery(
    analyzer: Analyzer,
    field: String,
    queryText: String,
    quoted: Boolean,
    operator: Occur,
    slop: Int,
): Query? {
    val analyzed = analyzer.tokenize(field, queryText)
    if (analyzed.isEmpty()) return null
    if (analyzed.size == 1) {
        return TermQuery(field, analyzed[0].term)
    }
    val grouped = mutableListOf<MutableList<String>>()
    val positions = mutableListOf<Int>()
    for (tok in analyzed) {
        if (positions.isEmpty() || tok.position != positions.last()) {
            grouped.add(mutableListOf(tok.term))
            positions.add(tok.position)
        } else {
            grouped.last().add(tok.term)
        }
    }
    if (quoted) {
        if (grouped.size == 1) {
            val terms = grouped[0]
            return if (terms.size == 1) {
                TermQuery(field, terms[0])
            } else {
                synonymQuery(field, terms)
            }
        }
        return if (grouped.all { it.size == 1 }) {
            PhraseQuery(
                field = field,
                terms = analyzed.map { it.term },
                slop = slop,
                positions = analyzed.map { it.position },
            )
        } else {
            MultiPhraseQuery(
                field = field,
                termArrays = grouped,
                slop = slop,
                positions = positions,
            )
        }
    }
    if (grouped.size == 1) {
        val terms = grouped[0]
        return if (terms.size == 1) {
            TermQuery(field, terms[0])
        } else {
            synonymQuery(field, terms)
        }
    }
    val clauses = grouped.map { group ->
        val sub = if (group.size == 1) {
            TermQuery(field, group[0])
        } else {
            synonymQuery(field, group)
        }
        BooleanClause(sub, operator)
    }
    return BooleanQuery(clauses)
}

/** Several terms at one position, scored as one term like Lucene's `QueryBuilder.newSynonymQuery`. */
internal fun synonymQuery(field: String, terms: List<String>): Query = SynonymQuery(field, terms.associateWith { 1f })

/**
 * Whitespace as Lucene's classic query grammar defines it: space, tab, CR, LF and the ideographic
 * space U+3000. Anything else, including no-break spaces, is part of a term.
 */
private fun isQueryWhitespace(ch: Char): Boolean =
    ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' || ch == '\u3000'

/**
 * A US short date (`M/d/yy`) as epoch milliseconds of its local midnight, with [offsetMillis] the zone's offset
 * from UTC, read leniently as `java.text.SimpleDateFormat` reads it: surrounding spaces and trailing text are
 * ignored, out-of-range months and days roll over, and a year of exactly two digits falls within 80 years before
 * and 20 after the current year (decided by year, where Java decides by the exact instant).
 */
@OptIn(kotlin.time.ExperimentalTime::class)
internal fun parseUsShortDate(text: String, offsetMillis: Long): Long? {
    val m = Regex("""^[ \t]*(\d{1,9})/[ \t]*(\d{1,9})/[ \t]*(\d{1,9})""").find(text) ?: return null
    val month = m.groupValues[1].toLong()
    val day = m.groupValues[2].toLong()
    val yearText = m.groupValues[3]
    var year = yearText.toLong()
    if (yearText.length == 2) {
        val currentYear = civilYear(kotlin.time.Clock.System.now().toEpochMilliseconds().floorDiv(MILLIS_PER_DAY))
        val start = currentYear - 80
        year += start / 100 * 100
        if (year < start) year += 100
    }
    val monthIndex = month - 1
    val epochDay = daysFromCivil(year + monthIndex.floorDiv(12L), monthIndex.mod(12L) + 1, 1) + (day - 1)
    return epochDay * MILLIS_PER_DAY - offsetMillis
}

private const val MILLIS_PER_DAY = 86_400_000L

/** Days since 1970-01-01 of a proleptic Gregorian date. */
private fun daysFromCivil(year: Long, month: Long, day: Long): Long {
    val y = if (month <= 2) year - 1 else year
    val era = y.floorDiv(400L)
    val yoe = y - era * 400
    val doy = (153 * ((month + 9) % 12) + 2) / 5 + day - 1
    return era * 146_097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719_468
}

/** The proleptic Gregorian year of [epochDay]. */
private fun civilYear(epochDay: Long): Long {
    val z = epochDay + 719_468
    val era = z.floorDiv(146_097L)
    val doe = z - era * 146_097
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    return yoe + era * 400 + if (mp >= 10) 1 else 0
}
