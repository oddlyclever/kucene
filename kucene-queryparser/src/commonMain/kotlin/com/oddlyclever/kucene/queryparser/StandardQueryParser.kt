package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.DateTools
import io.github.aughtone.types.locale.Locale
import kotlinx.datetime.TimeZone
import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.DoubleRangeQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.IntervalQuery
import com.oddlyclever.kucene.Intervals
import com.oddlyclever.kucene.IntervalsSource
import com.oddlyclever.kucene.LongRangeQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MatchNoDocsQuery
import com.oddlyclever.kucene.MultiPhraseQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.MultiTermRewrite
import com.oddlyclever.kucene.MultiTermScoringQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.lowercaseLikeLucene
import kotlin.math.nextDown
import kotlin.math.nextUp

/** Numeric point representation used by [PointsConfig] in [StandardQueryParser]. */
public enum class PointsType {
    /** 32-bit integer points mapped to [LongRangeQuery]. */
    Int,

    /** 64-bit integer points mapped to [LongRangeQuery]. */
    Long,

    /** 32-bit IEEE float points mapped to [DoubleRangeQuery]. */
    Float,

    /** 64-bit IEEE double points mapped to [DoubleRangeQuery]. */
    Double,
}

/** Per-field numeric points configuration for [StandardQueryParser], matching Lucene's `PointsConfig`. */
public data class PointsConfig(
    /** Numeric type used to parse query terms and bounds on this field. */
    public val type: PointsType,
)

/**
 * Flexible query parser supporting Apache Lucene 10.6.0's `StandardQueryParser` syntax:
 * terms, phrases (`"a b"~slop`), prefixes and wildcards (`allowLeadingWildcard`), fuzzy terms
 * (`term~2`), regular expressions (`/pattern/`), bracket and relational ranges (`[a TO b]`,
 * `{a TO b}`, `<`, `<=`, `>`, `>=`), [PointsConfig] numeric point queries, boolean operators
 * (`+`, `-`, `AND`, `OR`, `NOT`), grouped `@minShouldMatch` clauses (`(a b c)@2`), `fn:*` interval
 * functions, `multiFields`, and `fieldsBoost`.
 *
 * Like Lucene's `StandardQueryParser`, nested `AND`/`OR` operators at the same grouping level are
 * flattened without operator precedence. Use [PrecedenceQueryParser] for `NOT > AND > OR`
 * precedence.
 */
public open class StandardQueryParser(
    /** Analyzer applied to indexed term, phrase, and text clauses. */
    public var analyzer: Analyzer = StandardAnalyzer,
) {
    /** Default boolean operator applied when explicit `AND`/`OR` is omitted between clauses. */
    public var defaultOperator: DefaultOperator = DefaultOperator.Or

    /** Whether `*` or `?` is allowed as the first character of a wildcard/prefix query. */
    public var allowLeadingWildcard: Boolean = false

    /** Default phrase slop applied when a quoted phrase omits `~slop`. */
    public var phraseSlop: Int = 0

    /** Default minimum similarity / edit distance for `term~` when no number follows `~`. */
    public var fuzzyMinSim: Float = FuzzyQuery.DEFAULT_MAX_EDITS.toFloat()

    /** Prefix length required to match before edits in generated [FuzzyQuery] instances. */
    public var fuzzyPrefixLength: Int = FuzzyQuery.DEFAULT_PREFIX_LENGTH

    /** Whether position increments (such as gaps left by stop-word removal) are preserved in phrases. */
    public var enablePositionIncrements: Boolean = false

    /** Fallback fields expanded as a disjunction when a clause specifies no field and none is given. */
    public var multiFields: List<String> = emptyList()

    /** Optional per-field boost multipliers applied to generated leaf queries. */
    public var fieldsBoost: Map<String, Float> = emptyMap()

    /** Optional per-field numeric point types converting terms and ranges into point range queries. */
    public var pointsConfigMap: Map<String, PointsConfig> = emptyMap()

    /**
     * How prefix, wildcard, regexp and term-range queries score their matching terms, like Lucene's
     * `StandardQueryParser.setMultiTermRewriteMethod`. `null`, the default, keeps Lucene's constant-score rewrite.
     */
    public var multiTermRewriteMethod: MultiTermRewrite? = null

    /**
     * The resolution term-range bounds that read as dates in [locale]'s short format are converted at, like
     * Lucene's `StandardQueryParser.setDateResolution`. `null`, the default, leaves bounds as typed.
     */
    public var dateResolution: DateTools.Resolution? = null

    /** Per-field date resolutions, overriding [dateResolution], like Lucene's `setDateResolutionMap`. */
    public var dateResolutionMap: Map<String, DateTools.Resolution> = emptyMap()

    /**
     * The locale whose short date format range bounds are read in, like Lucene's `setLocale`; the current locale by
     * default, or `en-US` where the platform reports none (a Web Worker or Node).
     */
    public var locale: Locale = defaultLocale()

    /**
     * The time zone an inclusive upper date bound runs to the end of its day in, like Lucene's `setTimeZone`; the
     * system zone by default. Dates are read in the system zone, as Lucene's `DateFormat` reads them.
     */
    public var timeZone: TimeZone = TimeZone.currentSystemDefault()

    /** [query] scored with [multiTermRewriteMethod], when one is set. */
    private fun withRewrite(query: Query): Query = multiTermRewriteMethod?.let { MultiTermScoringQuery(query, it) } ?: query

    /** Whether boolean `AND` binds tighter than `OR` (`false` in `StandardQueryParser`, `true` in `PrecedenceQueryParser`). */
    protected open val respectPrecedence: Boolean
        get() = false

    /**
     * Parses [query] using [defaultField] for unqualified clauses (or [multiFields] when
     * configured), throwing [QueryParseException] on syntax or configuration errors.
     */
    public open fun parse(query: String, defaultField: String?): Query {
        val tokens = tokenize(query)
        if (tokens.isEmpty()) {
            throw QueryParseException("Cannot parse empty query")
        }
        val parser = Parser(tokens)
        val ast = parser.parseTopLevel(defaultField)
        if (!parser.isAtEnd()) {
            throw QueryParseException("Unexpected token at end of query: ${parser.peek()}")
        }
        val transformed = transformBooleans(ast)
        return buildQuery(transformed) ?: MatchNoDocsQuery
    }

    // ---- Tokens ----

    private sealed interface Tok {
        data object LParen : Tok
        data object RParen : Tok
        data object Plus : Tok
        data object Minus : Tok
        data object Colon : Tok
        data object Equals : Tok
        data object Lt : Tok
        data object Le : Tok
        data object Gt : Tok
        data object Ge : Tok
        data object And : Tok
        data object Or : Tok
        data object Not : Tok
        data class Boost(val value: Float) : Tok
        data class MinShouldMatch(val value: Int) : Tok
        data class Tilde(val value: Float?) : Tok
        data class Quoted(val text: String) : Tok
        data class Regexp(val pattern: String) : Tok
        data class Range(
            val lower: String?,
            val upper: String?,
            val includeLower: Boolean,
            val includeUpper: Boolean,
        ) : Tok
        data class Term(
            val literal: String,
            val wildcardPattern: String?,
            val isSimplePrefix: Boolean,
            val wasEscaped: Boolean,
        ) : Tok
    }

    // ---- Internal AST ----

    private enum class BoolKind { Default, Or, And }
    private enum class NodeMod { None, Req, Not }

    private sealed interface QNode
    private data class BooleanNode(val kind: BoolKind, val children: List<QNode>) : QNode
    private data class ModifierNode(val child: QNode, val mod: NodeMod) : QNode
    private data class GroupNode(val child: QNode, val boost: Float?, val minShouldMatch: Int?) : QNode
    private data class BoostNode(val child: QNode, val boost: Float) : QNode
    private data object MatchAllNode : QNode
    private data class TermLeafNode(
        val field: String?,
        val literal: String,
        val wildcardPattern: String?,
        val isSimplePrefix: Boolean,
    ) : QNode
    private data class QuotedLeafNode(val field: String?, val text: String, val slop: Int) : QNode
    private data class FuzzyLeafNode(val field: String?, val term: String, val similarity: Float) : QNode
    private data class RegexpLeafNode(val field: String?, val pattern: String) : QNode
    private data class RangeLeafNode(
        val field: String?,
        val lower: String?,
        val upper: String?,
        val includeLower: Boolean,
        val includeUpper: Boolean,
    ) : QNode
    private data class IntervalLeafNode(val field: String?, val factory: (String) -> IntervalsSource) : QNode

    // ---- Tokenizer ----

    private fun tokenize(input: String): List<Tok> {
        val out = ArrayList<Tok>()
        var i = 0
        val n = input.length

        fun readBoostIfPresent() {
            if (i < n && input[i] == '^') {
                i++
                val start = i
                while (i < n && !isQueryWs(input[i]) && input[i] != ')' && input[i] != '(' && input[i] != '"' && input[i] != '@') {
                    i++
                }
                val raw = input.substring(start, i)
                val v = raw.toFloatOrNull() ?: throw QueryParseException("Invalid boost value: '$raw'")
                if (!v.isFinite() || v < 0.0f) {
                    throw QueryParseException("Boost must be finite and non-negative: $v")
                }
                out.add(Tok.Boost(v))
            }
        }

        fun readGroupModifiers() {
            // StandardSyntaxParser grammar: ('^' number)? ('@' number)? — allow either order flexibly.
            readBoostIfPresent()
            if (i < n && input[i] == '@') {
                i++
                val start = i
                while (i < n && input[i] in '0'..'9') i++
                val raw = input.substring(start, i)
                val v = raw.toIntOrNull()
                    ?: throw QueryParseException("Invalid minimumShouldMatch after '@': '$raw'")
                out.add(Tok.MinShouldMatch(v))
                readBoostIfPresent()
            }
        }

        while (i < n) {
            val c = input[i]
            if (isQueryWs(c)) {
                i++
                continue
            }
            when (c) {
                '(' -> {
                    out.add(Tok.LParen)
                    i++
                }
                ')' -> {
                    out.add(Tok.RParen)
                    i++
                    readGroupModifiers()
                }
                '+' -> {
                    out.add(Tok.Plus)
                    i++
                }
                '-' -> {
                    out.add(Tok.Minus)
                    i++
                }
                ':' -> {
                    out.add(Tok.Colon)
                    i++
                }
                '=' -> {
                    out.add(Tok.Equals)
                    i++
                }
                '<' -> {
                    if (i + 1 < n && input[i + 1] == '=') {
                        out.add(Tok.Le)
                        i += 2
                    } else {
                        out.add(Tok.Lt)
                        i++
                    }
                }
                '>' -> {
                    if (i + 1 < n && input[i + 1] == '=') {
                        out.add(Tok.Ge)
                        i += 2
                    } else {
                        out.add(Tok.Gt)
                        i++
                    }
                }
                '~' -> {
                    i++
                    val numStart = i
                    while (i < n && (input[i] in '0'..'9' || input[i] == '.')) i++
                    val v = if (i == numStart) {
                        null
                    } else {
                        val raw = input.substring(numStart, i)
                        val parsed = raw.toFloatOrNull()
                            ?: throw QueryParseException("Invalid modifier number after '~': '$raw'")
                        if (!parsed.isFinite() || parsed < 0.0f) {
                            throw QueryParseException("Modifier after '~' must be non-negative: $parsed")
                        }
                        parsed
                    }
                    out.add(Tok.Tilde(v))
                    readBoostIfPresent()
                }
                '^' -> readBoostIfPresent()
                '"' -> {
                    val (text, next) = readQuoted(input, i)
                    i = next
                    out.add(Tok.Quoted(text))
                    readBoostIfPresent()
                }
                '[', '{' -> {
                    val (rangeTok, next) = readRange(input, i)
                    i = next
                    out.add(rangeTok)
                    readBoostIfPresent()
                }
                '/' -> {
                    val (pattern, next) = readRegexp(input, i)
                    i = next
                    out.add(Tok.Regexp(pattern))
                    readBoostIfPresent()
                }
                else -> {
                    val literalSb = StringBuilder()
                    val patternSb = StringBuilder()
                    var hasWildcard = false
                    var wildcardCount = 0
                    var lastWasTrailingStar = false
                    var sawEscaped = false

                    while (i < n) {
                        val ch = input[i]
                        if (isQueryWs(ch) || ch == '(' || ch == ')' || ch == ':' || ch == '=' ||
                            ch == '<' || ch == '>' || ch == '"' || ch == '^' || ch == '~' ||
                            ch == '[' || ch == '{'
                        ) {
                            break
                        }
                        if (ch == '\\') {
                            if (i + 1 >= n) throw QueryParseException("Trailing backslash in query")
                            val esc = input[i + 1]
                            literalSb.append(esc)
                            if (esc == '*' || esc == '?' || esc == '\\') {
                                patternSb.append('\\').append(esc)
                            } else {
                                patternSb.append(esc)
                            }
                            sawEscaped = true
                            lastWasTrailingStar = false
                            i += 2
                        } else if (ch == '*' || ch == '?') {
                            hasWildcard = true
                            wildcardCount++
                            literalSb.append(ch)
                            patternSb.append(ch)
                            val atEnd = i + 1 >= n || isQueryWs(input[i + 1]) ||
                                input[i + 1] == ')' || input[i + 1] == '^' || input[i + 1] == ':' ||
                                input[i + 1] == '~'
                            lastWasTrailingStar = ch == '*' && wildcardCount == 1 && atEnd
                            i++
                        } else {
                            literalSb.append(ch)
                            patternSb.append(ch)
                            lastWasTrailingStar = false
                            i++
                        }
                    }

                    val lit = literalSb.toString()
                    if (!hasWildcard && !sawEscaped) {
                        when (lit) {
                            "AND" -> out.add(Tok.And)
                            "OR" -> out.add(Tok.Or)
                            "NOT" -> out.add(Tok.Not)
                            else -> out.add(Tok.Term(lit, null, false, wasEscaped = false))
                        }
                    } else if (hasWildcard) {
                        val simplePrefix = lastWasTrailingStar && wildcardCount == 1 && !sawEscaped
                        out.add(Tok.Term(lit, patternSb.toString(), simplePrefix, sawEscaped))
                    } else {
                        out.add(Tok.Term(lit, null, false, wasEscaped = true))
                    }
                    readBoostIfPresent()
                }
            }
        }
        return out
    }

    private fun readQuoted(input: String, quoteIdx: Int): Pair<String, Int> {
        var i = quoteIdx + 1
        val n = input.length
        val sb = StringBuilder()
        while (i < n) {
            val c = input[i]
            if (c == '\\') {
                if (i + 1 >= n) throw QueryParseException("Trailing backslash in quoted text")
                sb.append(input[i + 1])
                i += 2
            } else if (c == '"') {
                return sb.toString() to (i + 1)
            } else {
                sb.append(c)
                i++
            }
        }
        throw QueryParseException("Unterminated quoted string")
    }

    private fun readRegexp(input: String, slashIdx: Int): Pair<String, Int> {
        var i = slashIdx + 1
        val n = input.length
        val sb = StringBuilder()
        while (i < n) {
            val c = input[i]
            if (c == '\\') {
                if (i + 1 >= n) throw QueryParseException("Unterminated regexp literal")
                val esc = input[i + 1]
                if (esc == '/') sb.append('/') else sb.append('\\').append(esc)
                i += 2
            } else if (c == '/') {
                return sb.toString() to (i + 1)
            } else {
                sb.append(c)
                i++
            }
        }
        throw QueryParseException("Unterminated regexp literal")
    }

    private fun readRange(input: String, openIdx: Int): Pair<Tok.Range, Int> {
        val includeLower = input[openIdx] == '['
        var i = openIdx + 1
        val n = input.length
        fun skipWs() {
            while (i < n && isQueryWs(input[i])) i++
        }
        fun readBound(): Pair<String, Boolean> {
            skipWs()
            if (i >= n) throw QueryParseException("Unterminated range query")
            if (input[i] == '"') {
                val start = i
                val (txt, next) = readQuoted(input, i)
                i = next
                // An unescaped `*`, quoted or not, is an open bound, as Lucene's OpenRangeQueryNodeProcessor reads it.
                return txt to (input.substring(start, next) == "\"*\"")
            }
            val start = i
            val sb = StringBuilder()
            while (i < n && !isQueryWs(input[i]) && input[i] != ']' && input[i] != '}') {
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
            return sb.toString() to (input.substring(start, i) == "*")
        }

        val (loRaw, loOpen) = readBound()
        skipWs()
        if (i + 2 > n || input.substring(i, i + 2) != "TO") {
            throw QueryParseException("Expected 'TO' in range query")
        }
        i += 2
        if (i >= n || !isQueryWs(input[i])) {
            throw QueryParseException("Expected whitespace after 'TO' in range query")
        }
        val (hiRaw, hiOpen) = readBound()
        skipWs()
        if (i >= n || (input[i] != ']' && input[i] != '}')) {
            throw QueryParseException("Unterminated range query")
        }
        val includeUpper = input[i] == ']'
        i++
        val lower = if (loOpen) null else loRaw
        val upper = if (hiOpen) null else hiRaw
        return Tok.Range(lower, upper, includeLower, includeUpper) to i
    }

    // ---- Recursive Descent Parser (StandardSyntaxParser.jj) ----

    private inner class Parser(private val tokens: List<Tok>) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= tokens.size
        fun peek(offset: Int = 0): Tok? = tokens.getOrNull(pos + offset)
        fun advance(): Tok = tokens[pos++]

        fun parseTopLevel(defaultField: String?): QNode = parseQuery(defaultField, requireRParen = false)

        private fun parseQuery(field: String?, requireRParen: Boolean): QNode {
            val clauses = ArrayList<QNode>()
            while (!isAtEnd()) {
                val next = peek()
                if (next == Tok.RParen) {
                    if (!requireRParen) throw QueryParseException("Unexpected ')' in query")
                    advance()
                    return finishTopClauses(clauses)
                }
                clauses.add(parseDisjQuery(field))
            }
            if (requireRParen) throw QueryParseException("Missing closing ')'")
            return finishTopClauses(clauses)
        }

        private fun finishTopClauses(clauses: MutableList<QNode>): QNode {
            if (clauses.isEmpty()) throw QueryParseException("Expected clause in query or group")
            if (clauses.size == 1) {
                val first = clauses[0]
                if (first is ModifierNode && first.mod == NodeMod.Not) {
                    return BooleanNode(BoolKind.Default, listOf(first))
                }
                return first
            }
            return BooleanNode(BoolKind.Default, clauses)
        }

        private fun parseDisjQuery(field: String?): QNode {
            val clauses = ArrayList<QNode>()
            clauses.add(parseConjQuery(field))
            while (peek() == Tok.Or) {
                advance()
                clauses.add(parseConjQuery(field))
            }
            return if (clauses.size == 1) clauses[0] else BooleanNode(BoolKind.Or, clauses)
        }

        private fun parseConjQuery(field: String?): QNode {
            val clauses = ArrayList<QNode>()
            clauses.add(parseModClause(field))
            while (peek() == Tok.And) {
                advance()
                clauses.add(parseModClause(field))
            }
            return if (clauses.size == 1) clauses[0] else BooleanNode(BoolKind.And, clauses)
        }

        private fun parseModClause(field: String?): QNode {
            val mod = when (peek()) {
                Tok.Plus -> {
                    advance()
                    NodeMod.Req
                }
                Tok.Minus, Tok.Not -> {
                    advance()
                    NodeMod.Not
                }
                else -> NodeMod.None
            }
            if (isAtEnd() || peek() == Tok.RParen || peek() == Tok.And || peek() == Tok.Or) {
                throw QueryParseException("Expected clause after modifier")
            }
            val clause = parseClause(field)
            return if (mod != NodeMod.None) ModifierNode(clause, mod) else clause
        }

        private fun parseClause(currentField: String?): QNode {
            val first = peek() ?: throw QueryParseException("Unexpected end of query")

            // Match *:* -> MatchAllDocsQuery
            if (first is Tok.Term && first.literal == "*" && !first.wasEscaped &&
                peek(1) == Tok.Colon &&
                peek(2).let { it is Tok.Term && it.literal == "*" && !it.wasEscaped }
            ) {
                advance()
                advance()
                advance()
                var node: QNode = MatchAllNode
                val boost = (peek() as? Tok.Boost)?.also { advance() }
                if (boost != null) node = BoostNode(node, boost.value)
                return node
            }

            // Relational FieldRangeExpr: FieldName ('<' | '<=' | '>' | '>=') (Term | Quoted | Number)
            if (first is Tok.Term && first.wildcardPattern == null &&
                peek(1).let { it == Tok.Lt || it == Tok.Le || it == Tok.Gt || it == Tok.Ge }
            ) {
                val targetField = (advance() as Tok.Term).literal
                val op = advance()
                val boundTok = peek() ?: throw QueryParseException("Expected range bound after operator")
                val bound = when (boundTok) {
                    is Tok.Term -> {
                        advance()
                        boundTok.literal
                    }
                    is Tok.Quoted -> {
                        advance()
                        boundTok.text
                    }
                    else -> throw QueryParseException("Unexpected range bound token: $boundTok")
                }
                val rangeNode: QNode = when (op) {
                    Tok.Lt -> RangeLeafNode(targetField, null, bound, includeLower = true, includeUpper = false)
                    Tok.Le -> RangeLeafNode(targetField, null, bound, includeLower = true, includeUpper = true)
                    Tok.Gt -> RangeLeafNode(targetField, bound, null, includeLower = false, includeUpper = true)
                    Tok.Ge -> RangeLeafNode(targetField, bound, null, includeLower = true, includeUpper = true)
                    else -> error("Unexpected op $op")
                }
                val boost = (peek() as? Tok.Boost)?.also { advance() }
                return if (boost != null) BoostNode(rangeNode, boost.value) else rangeNode
            }

            var targetField = currentField
            if (isFieldPrefix()) {
                targetField = (advance() as Tok.Term).literal
                advance() // ':' or '='
                if (isAtEnd() || peek() == Tok.RParen) {
                    throw QueryParseException("Expected value after field '$targetField'")
                }
            }

            if (isIntervalStart()) {
                return parseIntervalExpr(targetField)
            }

            if (peek() == Tok.LParen) {
                advance()
                val inner = parseQuery(targetField, requireRParen = true)
                var boost: Float? = null
                var minShould: Int? = null
                while (true) {
                    when (val m = peek()) {
                        is Tok.Boost -> {
                            advance()
                            boost = m.value
                        }
                        is Tok.MinShouldMatch -> {
                            advance()
                            minShould = m.value
                        }
                        else -> break
                    }
                }
                return GroupNode(inner, boost, minShould)
            }

            return parseTerm(targetField)
        }

        private fun isFieldPrefix(): Boolean {
            val first = peek() as? Tok.Term ?: return false
            if (first.wildcardPattern != null) return false
            val sep = peek(1) ?: return false
            if (sep != Tok.Colon && sep != Tok.Equals) return false
            // Don't consume `fn:` as a field name if it introduces a known interval function `fn:name(`.
            if (sep == Tok.Colon && !first.wasEscaped && first.literal == "fn" && isIntervalStart(offset = 0)) {
                return false
            }
            return true
        }

        private fun isIntervalStart(offset: Int = 0): Boolean {
            val fnTok = peek(offset) as? Tok.Term ?: return false
            if (fnTok.wasEscaped || fnTok.literal != "fn") return false
            if (peek(offset + 1) != Tok.Colon) return false
            val nameTok = peek(offset + 2) as? Tok.Term ?: return false
            if (peek(offset + 3) != Tok.LParen) return false
            return nameTok.literal in INTERVAL_FUNCTIONS
        }

        private fun parseTerm(field: String?): QNode {
            val tok = advance()
            var node: QNode = when (tok) {
                is Tok.Regexp -> RegexpLeafNode(field, tok.pattern)
                is Tok.Range -> RangeLeafNode(field, tok.lower, tok.upper, tok.includeLower, tok.includeUpper)
                is Tok.Quoted -> {
                    var slop = phraseSlop
                    val tilde = peek()
                    if (tilde is Tok.Tilde) {
                        advance()
                        val rawSlop = tilde.value ?: throw QueryParseException("Expected integer phrase slop after '~'")
                        val intSlop = rawSlop.toInt()
                        if (rawSlop != intSlop.toFloat() || intSlop < 0) {
                            throw QueryParseException("Phrase slop must be a non-negative integer: $rawSlop")
                        }
                        slop = intSlop
                    }
                    QuotedLeafNode(field, tok.text, slop)
                }
                is Tok.Term -> {
                    val tilde = peek()
                    if (tilde is Tok.Tilde) {
                        if (tok.wildcardPattern != null) {
                            throw QueryParseException("Wildcard pattern cannot have fuzzy modifier '~': ${tok.literal}")
                        }
                        advance()
                        val sim = tilde.value ?: fuzzyMinSim
                        if (sim >= 1.0f && sim != sim.toInt().toFloat()) {
                            throw QueryParseException("Fractional edit distance >= 1 is not supported: $sim")
                        }
                        FuzzyLeafNode(field, tok.literal, sim)
                    } else {
                        TermLeafNode(field, tok.literal, tok.wildcardPattern, tok.isSimplePrefix)
                    }
                }
                else -> throw QueryParseException("Unexpected token in clause: $tok")
            }

            val boost = (peek() as? Tok.Boost)?.also { advance() }
            if (boost != null) {
                node = BoostNode(node, boost.value)
            }
            return node
        }

        private fun parseIntervalExpr(field: String?): QNode {
            val fnFactory = parseIntervalFun()
            var node: QNode = IntervalLeafNode(field, fnFactory)
            val boost = (peek() as? Tok.Boost)?.also { advance() }
            if (boost != null) {
                node = BoostNode(node, boost.value)
            }
            return node
        }

        private fun parseIntervalFun(): (String) -> IntervalsSource {
            if (isIntervalStart()) {
                advance() // fn
                advance() // :
                val name = (advance() as Tok.Term).literal
                expect(Tok.LParen)
                fun factory(block: (String) -> IntervalsSource): (String) -> IntervalsSource = block
                val source: (String) -> IntervalsSource = when (name) {
                    "atleast", "atLeast" -> {
                        val n = parseIntArg()
                        val subs = parseOneOrMoreIntervalFuns()
                        factory { f -> Intervals.atLeast(n, *subs.map { it(f) }.toTypedArray()) }
                    }
                    "maxwidth", "maxWidth" -> {
                        val w = parseIntArg()
                        val sub = parseIntervalFun()
                        factory { f -> Intervals.maxwidth(w, sub(f)) }
                    }
                    "maxgaps", "maxGaps" -> {
                        val g = parseIntArg()
                        val sub = parseIntervalFun()
                        factory { f -> Intervals.maxgaps(g, sub(f)) }
                    }
                    "ordered" -> {
                        val subs = parseOneOrMoreIntervalFuns()
                        factory { f -> Intervals.ordered(*subs.map { it(f) }.toTypedArray()) }
                    }
                    "unordered" -> {
                        val subs = parseOneOrMoreIntervalFuns()
                        factory { f -> Intervals.unordered(*subs.map { it(f) }.toTypedArray()) }
                    }
                    "unorderedNoOverlaps", "unorderednooverlaps" -> {
                        val a = parseIntervalFun()
                        val b = parseIntervalFun()
                        factory { f -> Intervals.unorderedNoOverlaps(a(f), b(f)) }
                    }
                    "or" -> {
                        val subs = parseOneOrMoreIntervalFuns()
                        factory { f -> Intervals.or(*subs.map { it(f) }.toTypedArray()) }
                    }
                    "phrase" -> {
                        val subs = parseOneOrMoreIntervalFuns()
                        factory { f -> Intervals.phrase(*subs.map { it(f) }.toTypedArray()) }
                    }
                    "before" -> {
                        val src = parseIntervalFun()
                        val ref = parseIntervalFun()
                        factory { f -> Intervals.before(src(f), ref(f)) }
                    }
                    "after" -> {
                        val src = parseIntervalFun()
                        val ref = parseIntervalFun()
                        factory { f -> Intervals.after(src(f), ref(f)) }
                    }
                    "containing" -> {
                        val big = parseIntervalFun()
                        val small = parseIntervalFun()
                        factory { f -> Intervals.containing(big(f), small(f)) }
                    }
                    "notContaining", "notcontaining" -> {
                        val minuend = parseIntervalFun()
                        val sub = parseIntervalFun()
                        factory { f -> Intervals.notContaining(minuend(f), sub(f)) }
                    }
                    "containedBy", "containedby" -> {
                        val small = parseIntervalFun()
                        val big = parseIntervalFun()
                        factory { f -> Intervals.containedBy(small(f), big(f)) }
                    }
                    "notContainedBy", "notcontainedby" -> {
                        val small = parseIntervalFun()
                        val big = parseIntervalFun()
                        factory { f -> Intervals.notContainedBy(small(f), big(f)) }
                    }
                    "within" -> {
                        val src = parseIntervalFun()
                        val posCount = parseIntArg()
                        val ref = parseIntervalFun()
                        factory { f -> Intervals.within(src(f), posCount, ref(f)) }
                    }
                    "notWithin", "notwithin" -> {
                        val minuend = parseIntervalFun()
                        val posCount = parseIntArg()
                        val sub = parseIntervalFun()
                        factory { f -> Intervals.notWithin(minuend(f), posCount, sub(f)) }
                    }
                    "overlapping" -> {
                        val src = parseIntervalFun()
                        val ref = parseIntervalFun()
                        factory { f -> Intervals.overlapping(src(f), ref(f)) }
                    }
                    "nonOverlapping", "nonoverlapping" -> {
                        val minuend = parseIntervalFun()
                        val sub = parseIntervalFun()
                        factory { f -> Intervals.nonOverlapping(minuend(f), sub(f)) }
                    }
                    "extend" -> {
                        val src = parseIntervalFun()
                        val before = parseIntArg()
                        val after = parseIntArg()
                        factory { f -> Intervals.extend(src(f), before, after) }
                    }
                    "wildcard" -> {
                        val pattern = parseStringArg()
                        val maxExp = parseOptionalIntArg()
                        factory { _ ->
                            if (maxExp == null || maxExp == 0) Intervals.wildcard(pattern)
                            else Intervals.wildcard(pattern, maxExp)
                        }
                    }
                    "fuzzyterm", "fuzzyTerm" -> {
                        val term = parseStringArg()
                        val maxEdits = parseOptionalIntArg()
                        val maxExp = parseOptionalIntArg()
                        factory { _ ->
                            Intervals.fuzzyTerm(
                                term = term,
                                maxEdits = maxEdits ?: FuzzyQuery.DEFAULT_MAX_EDITS,
                                prefixLength = FuzzyQuery.DEFAULT_PREFIX_LENGTH,
                                transpositions = FuzzyQuery.DEFAULT_TRANSPOSITIONS,
                                maxExpansions = maxExp ?: Intervals.DEFAULT_MAX_EXPANSIONS,
                            )
                        }
                    }
                    else -> throw QueryParseException("Unknown interval function: fn:$name")
                }
                expect(Tok.RParen)
                return source
            }

            val text = parseStringArg()
            return { f: String -> Intervals.analyzedText(text, analyzer, f, maxGaps = 0, ordered = true) }
        }

        private fun parseOneOrMoreIntervalFuns(): List<(String) -> IntervalsSource> {
            val out = ArrayList<(String) -> IntervalsSource>()
            while (!isAtEnd() && peek() != Tok.RParen) {
                out.add(parseIntervalFun())
            }
            if (out.isEmpty()) throw QueryParseException("Interval function expected at least one sub-expression")
            return out
        }

        private fun parseIntArg(): Int {
            val tok = peek() as? Tok.Term
                ?: throw QueryParseException("Expected integer argument in interval function, got ${peek()}")
            val parsed = tok.literal.toIntOrNull()
                ?: throw QueryParseException("Expected integer argument in interval function, got '${tok.literal}'")
            advance()
            return parsed
        }

        private fun parseOptionalIntArg(): Int? {
            val tok = peek() as? Tok.Term ?: return null
            val parsed = tok.literal.toIntOrNull() ?: return null
            advance()
            return parsed
        }

        private fun parseStringArg(): String {
            return when (val tok = peek()) {
                is Tok.Quoted -> {
                    advance()
                    tok.text
                }
                is Tok.Term -> {
                    advance()
                    tok.literal
                }
                else -> throw QueryParseException("Expected term or quoted string in interval function, got $tok")
            }
        }

        private fun expect(expected: Tok) {
            if (isAtEnd() || peek() != expected) {
                throw QueryParseException("Expected '$expected', got ${peek()}")
            }
            advance()
        }
    }

    // ---- Boolean Precedence & Flattening Transformation ----

    private fun transformBooleans(node: QNode): QNode {
        return if (respectPrecedence) {
            applyPrecedenceModifiers(node, parentKind = null)
        } else {
            flattenAndApplyModifiers(node, insideBooleanRoot = false)
        }
    }

    /** Matches Lucene's `BooleanModifiersQueryNodeProcessor` (true precedence). */
    private fun applyPrecedenceModifiers(node: QNode, parentKind: BoolKind?): QNode {
        fun wrapIfNeeded(built: QNode): QNode =
            if (shouldRequire(parentKind)) ModifierNode(built, NodeMod.Req) else built

        return when (node) {
            is BooleanNode -> {
                val transformed = node.children.map { applyPrecedenceModifiers(it, node.kind) }
                wrapIfNeeded(BooleanNode(node.kind, transformed))
            }
            is GroupNode -> wrapIfNeeded(node.copy(child = applyPrecedenceModifiers(node.child, null)))
            is BoostNode -> wrapIfNeeded(node.copy(child = applyPrecedenceModifiers(node.child, null)))
            is ModifierNode -> {
                val inner = applyPrecedenceModifiers(node.child, null)
                val effectiveMod = if (node.mod == NodeMod.None && shouldRequire(parentKind)) NodeMod.Req else node.mod
                ModifierNode(inner, effectiveMod)
            }
            else -> wrapIfNeeded(node)
        }
    }

    /** Matches Lucene's `BooleanQuery2ModifierNodeProcessor` (flattens nested booleans at the same level). */
    private fun flattenAndApplyModifiers(node: QNode, insideBooleanRoot: Boolean): QNode {
        return when (node) {
            is BooleanNode -> {
                val flat = ArrayList<QNode>()
                collectFlatChildren(node, flat)
                if (insideBooleanRoot) {
                    // Already inside a root flatten call cleanly handled by collectFlatChildren.
                    BooleanNode(BoolKind.Default, flat)
                } else {
                    BooleanNode(BoolKind.Default, flat)
                }
            }
            is GroupNode -> node.copy(child = flattenAndApplyModifiers(node.child, insideBooleanRoot = false))
            is BoostNode -> node.copy(child = flattenAndApplyModifiers(node.child, insideBooleanRoot = false))
            is ModifierNode -> node.copy(child = flattenAndApplyModifiers(node.child, insideBooleanRoot = false))
            else -> node
        }
    }

    private fun collectFlatChildren(boolNode: BooleanNode, out: MutableList<QNode>) {
        val requireDefault = shouldRequire(boolNode.kind)
        for (child in boolNode.children) {
            when (child) {
                is BooleanNode -> collectFlatChildren(child, out)
                is ModifierNode -> {
                    val transformedChild = flattenAndApplyModifiers(child.child, insideBooleanRoot = false)
                    val mod = if (child.mod == NodeMod.None && requireDefault) NodeMod.Req else child.mod
                    out.add(ModifierNode(transformedChild, mod))
                }
                else -> {
                    val transformedChild = flattenAndApplyModifiers(child, insideBooleanRoot = false)
                    if (requireDefault) {
                        out.add(ModifierNode(transformedChild, NodeMod.Req))
                    } else {
                        out.add(transformedChild)
                    }
                }
            }
        }
    }

    private fun shouldRequire(kind: BoolKind?): Boolean = when (kind) {
        BoolKind.And -> true
        BoolKind.Default -> defaultOperator == DefaultOperator.And
        BoolKind.Or, null -> false
    }

    // ---- Query Building ----

    private fun buildQuery(node: QNode): Query? = when (node) {
        is BooleanNode -> {
            val clauses = ArrayList<BooleanClause>(node.children.size)
            for (child in node.children) {
                val mod = (child as? ModifierNode)?.mod ?: NodeMod.None
                val q = buildQuery(if (child is ModifierNode) child.child else child) ?: continue
                val occur = when (mod) {
                    NodeMod.Req -> Occur.Must
                    NodeMod.Not -> Occur.MustNot
                    NodeMod.None -> Occur.Should
                }
                clauses.add(BooleanClause(q, occur))
            }
            when {
                clauses.isEmpty() -> null
                clauses.size == 1 && clauses[0].occur != Occur.MustNot -> clauses[0].query
                else -> BooleanQuery(clauses)
            }
        }
        is ModifierNode -> buildQuery(node.child)
        is GroupNode -> {
            var q = buildQuery(node.child) ?: return null
            val boosted = node.boost
            val minShould = node.minShouldMatch
            if (minShould != null) {
                q = when (q) {
                    is BooleanQuery -> q.copy(minimumNumberShouldMatch = minShould)
                    else -> BooleanQuery(listOf(BooleanClause(q, Occur.Should)), minimumNumberShouldMatch = minShould)
                }
            }
            if (boosted != null) BoostQuery(q, boosted) else q
        }
        is BoostNode -> {
            val inner = buildQuery(node.child) ?: return null
            BoostQuery(inner, node.boost)
        }
        MatchAllNode -> MatchAllDocsQuery
        is TermLeafNode -> expandFields(node.field) { f -> buildTermLeaf(f, node) }
        is QuotedLeafNode -> expandFields(node.field) { f -> buildPhraseLeaf(f, node) }
        is FuzzyLeafNode -> expandFields(node.field) { f -> buildFuzzyLeaf(f, node) }
        is RegexpLeafNode -> expandFields(node.field) { f -> buildRegexpLeaf(f, node) }
        is RangeLeafNode -> expandFields(node.field) { f -> buildRangeLeaf(f, node) }
        is IntervalLeafNode -> expandFields(node.field) { f -> IntervalQuery(f, node.factory(f)) }
    }

    private fun expandFields(field: String?, buildForField: (String) -> Query?): Query? {
        if (field != null) {
            return applyFieldBoost(field, buildForField(field))
        }
        if (multiFields.isNotEmpty()) {
            val parts = multiFields.mapNotNull { f -> applyFieldBoost(f, buildForField(f)) }
            return when {
                parts.isEmpty() -> null
                parts.size == 1 -> parts[0]
                else -> BooleanQuery(parts.map { BooleanClause(it, Occur.Should) })
            }
        }
        throw QueryParseException("No default field or multiFields configured for unqualified query clause")
    }

    private fun applyFieldBoost(field: String, q: Query?): Query? {
        if (q == null) return null
        val boost = fieldsBoost[field] ?: return q
        return if (boost == 1.0f) q else BoostQuery(q, boost)
    }

    private fun buildTermLeaf(field: String, node: TermLeafNode): Query? {
        val pattern = node.wildcardPattern
        if (pattern != null) {
            val rawPattern = pattern
            if (!allowLeadingWildcard) {
                val first = rawPattern.firstOrNull()
                if (first == '*' || first == '?') {
                    throw QueryParseException("'*' or '?' not allowed as first character in WildcardQuery")
                }
            }
            val norm = if (analyzerFoldsCase(analyzer, field)) lowercaseLikeLucene(rawPattern) else rawPattern
            return withRewrite(if (node.isSimplePrefix) PrefixQuery(field, norm.dropLast(1)) else WildcardQuery(field, norm))
        }

        val pts = pointsConfigMap[field]
        if (pts != null) {
            return buildExactPointQuery(field, node.literal, pts.type)
        }

        val occ = if (defaultOperator == DefaultOperator.And) Occur.Must else Occur.Should
        return buildAnalyzedFieldQuery(analyzer, field, node.literal, quoted = false, occ, slop = 0)
    }

    private fun buildPhraseLeaf(field: String, node: QuotedLeafNode): Query? {
        val analyzed = analyzer.tokenize(field, node.text)
        if (analyzed.isEmpty()) return null
        if (analyzed.size == 1) return TermQuery(field, analyzed[0].term)

        val grouped = ArrayList<MutableList<String>>()
        val positions = ArrayList<Int>()
        var lastRawPos = -1
        var effectivePos = -1
        for (tok in analyzed) {
            if (positions.isEmpty() || tok.position != lastRawPos) {
                val inc = if (enablePositionIncrements) {
                    if (lastRawPos == -1) tok.position.coerceAtLeast(0) else (tok.position - lastRawPos)
                } else {
                    1
                }
                effectivePos = if (positions.isEmpty()) {
                    if (enablePositionIncrements) tok.position.coerceAtLeast(0) else 0
                } else {
                    effectivePos + inc
                }
                lastRawPos = tok.position
                grouped.add(mutableListOf(tok.term))
                positions.add(effectivePos)
            } else {
                grouped.last().add(tok.term)
            }
        }

        if (grouped.size == 1) {
            val terms = grouped[0]
            return if (terms.size == 1) {
                TermQuery(field, terms[0])
            } else {
                BooleanQuery(terms.map { BooleanClause(TermQuery(field, it), Occur.Should) })
            }
        }
        return if (grouped.all { it.size == 1 }) {
            PhraseQuery(
                field = field,
                terms = grouped.map { it[0] },
                slop = node.slop,
                positions = positions,
            )
        } else {
            MultiPhraseQuery(
                field = field,
                termArrays = grouped,
                slop = node.slop,
                positions = positions,
            )
        }
    }

    private fun buildFuzzyLeaf(field: String, node: FuzzyLeafNode): Query {
        val normalized = if (analyzerFoldsCase(analyzer, field)) lowercaseLikeLucene(node.term) else node.term
        var cpCount = 0
        var i = 0
        while (i < normalized.length) {
            val c = normalized[i++]
            if (c.isHighSurrogate() && i < normalized.length && normalized[i].isLowSurrogate()) i++
            cpCount++
        }
        val edits = FuzzyQuery.floatToEdits(node.similarity, cpCount)
        return FuzzyQuery(
            field = field,
            term = normalized,
            maxEdits = edits,
            prefixLength = fuzzyPrefixLength,
        )
    }

    private fun buildRegexpLeaf(field: String, node: RegexpLeafNode): Query {
        val normalized = if (analyzerFoldsCase(analyzer, field)) lowercaseLikeLucene(node.pattern) else node.pattern
        return try {
            withRewrite(RegexpQuery(field = field, pattern = normalized))
        } catch (e: IllegalArgumentException) {
            throw QueryParseException(e.message ?: "Invalid regexp: '${node.pattern}'")
        }
    }

    private fun buildRangeLeaf(field: String, node: RangeLeafNode): Query {
        val pts = pointsConfigMap[field]
        if (pts != null) {
            return buildPointRangeQuery(field, node, pts.type)
        }
        // As Lucene's TermRangeQueryNodeProcessor: both bounds convert as dates, or, from the first that is not a
        // date (or with no resolution), both bounds as they then stand are normalized instead.
        var lo = node.lower
        var hi = node.upper
        val resolution = dateResolutionMap[field] ?: dateResolution
        val converted = run {
            if (resolution == null) return@run false
            lo?.takeIf { it.isNotEmpty() }?.let {
                lo = DateTools.timeToString((parseShortDate(it, locale) ?: return@run false).toEpochMilliseconds(), resolution)
            }
            hi?.takeIf { it.isNotEmpty() }?.let {
                val d = parseShortDate(it, locale) ?: return@run false
                hi = DateTools.timeToString((if (node.includeUpper) endOfDay(d, timeZone) else d).toEpochMilliseconds(), resolution)
            }
            true
        }
        if (!converted && analyzerFoldsCase(analyzer, field)) {
            lo = lo?.let(::lowercaseLikeLucene)
            hi = hi?.let(::lowercaseLikeLucene)
        }
        return withRewrite(TermRangeQuery(field, lo, hi, node.includeLower, node.includeUpper))
    }

    private fun buildExactPointQuery(field: String, raw: String, type: PointsType): Query {
        return when (type) {
            PointsType.Int -> {
                val v = raw.toIntOrNull()
                    ?: throw QueryParseException("Invalid integer point value '$raw' for field '$field'")
                LongRangeQuery(field, v.toLong(), v.toLong())
            }
            PointsType.Long -> {
                val v = raw.toLongOrNull()
                    ?: throw QueryParseException("Invalid long point value '$raw' for field '$field'")
                LongRangeQuery(field, v, v)
            }
            PointsType.Float -> {
                val v = raw.toFloatOrNull()
                    ?: throw QueryParseException("Invalid float point value '$raw' for field '$field'")
                DoubleRangeQuery(field, v.toDouble(), v.toDouble())
            }
            PointsType.Double -> {
                val v = raw.toDoubleOrNull()
                    ?: throw QueryParseException("Invalid double point value '$raw' for field '$field'")
                DoubleRangeQuery(field, v, v)
            }
        }
    }

    private fun buildPointRangeQuery(field: String, node: RangeLeafNode, type: PointsType): Query {
        return when (type) {
            PointsType.Int -> {
                val loRaw = node.lower?.let {
                    it.toIntOrNull() ?: throw QueryParseException("Invalid integer point bound '$it' for field '$field'")
                }
                val hiRaw = node.upper?.let {
                    it.toIntOrNull() ?: throw QueryParseException("Invalid integer point bound '$it' for field '$field'")
                }
                val lo = when {
                    loRaw == null -> kotlin.Int.MIN_VALUE
                    node.includeLower -> loRaw
                    loRaw == kotlin.Int.MAX_VALUE -> return MatchNoDocsQuery
                    else -> loRaw + 1
                }
                val hi = when {
                    hiRaw == null -> kotlin.Int.MAX_VALUE
                    node.includeUpper -> hiRaw
                    hiRaw == kotlin.Int.MIN_VALUE -> return MatchNoDocsQuery
                    else -> hiRaw - 1
                }
                if (lo > hi) MatchNoDocsQuery else LongRangeQuery(field, lo.toLong(), hi.toLong())
            }
            PointsType.Long -> {
                val loRaw = node.lower?.let {
                    it.toLongOrNull() ?: throw QueryParseException("Invalid long point bound '$it' for field '$field'")
                }
                val hiRaw = node.upper?.let {
                    it.toLongOrNull() ?: throw QueryParseException("Invalid long point bound '$it' for field '$field'")
                }
                val lo = when {
                    loRaw == null -> kotlin.Long.MIN_VALUE
                    node.includeLower -> loRaw
                    loRaw == kotlin.Long.MAX_VALUE -> return MatchNoDocsQuery
                    else -> loRaw + 1L
                }
                val hi = when {
                    hiRaw == null -> kotlin.Long.MAX_VALUE
                    node.includeUpper -> hiRaw
                    hiRaw == kotlin.Long.MIN_VALUE -> return MatchNoDocsQuery
                    else -> hiRaw - 1L
                }
                if (lo > hi) MatchNoDocsQuery else LongRangeQuery(field, lo, hi)
            }
            PointsType.Float -> {
                val loRaw = node.lower?.let {
                    it.toFloatOrNull() ?: throw QueryParseException("Invalid float point bound '$it' for field '$field'")
                }
                val hiRaw = node.upper?.let {
                    it.toFloatOrNull() ?: throw QueryParseException("Invalid float point bound '$it' for field '$field'")
                }
                val lo: kotlin.Float = when {
                    loRaw == null -> kotlin.Float.NEGATIVE_INFINITY
                    node.includeLower -> loRaw
                    else -> floatNextUp(loRaw)
                }
                val hi: kotlin.Float = when {
                    hiRaw == null -> kotlin.Float.POSITIVE_INFINITY
                    node.includeUpper -> hiRaw
                    else -> floatNextDown(hiRaw)
                }
                if (lo > hi) MatchNoDocsQuery else DoubleRangeQuery(field, lo.toDouble(), hi.toDouble())
            }
            PointsType.Double -> {
                val loRaw = node.lower?.let {
                    it.toDoubleOrNull() ?: throw QueryParseException("Invalid double point bound '$it' for field '$field'")
                }
                val hiRaw = node.upper?.let {
                    it.toDoubleOrNull() ?: throw QueryParseException("Invalid double point bound '$it' for field '$field'")
                }
                val lo = when {
                    loRaw == null -> kotlin.Double.NEGATIVE_INFINITY
                    node.includeLower -> loRaw
                    else -> loRaw.nextUp()
                }
                val hi = when {
                    hiRaw == null -> kotlin.Double.POSITIVE_INFINITY
                    node.includeUpper -> hiRaw
                    else -> hiRaw.nextDown()
                }
                if (lo > hi) MatchNoDocsQuery else DoubleRangeQuery(field, lo, hi)
            }
        }
    }

    private companion object {
        private val INTERVAL_FUNCTIONS = setOf(
            "atleast", "atLeast",
            "after",
            "before",
            "containedBy", "containedby",
            "containing",
            "extend",
            "or",
            "fuzzyterm", "fuzzyTerm",
            "maxgaps", "maxGaps",
            "maxwidth", "maxWidth",
            "nonOverlapping", "nonoverlapping",
            "notContainedBy", "notcontainedby",
            "notContaining", "notcontaining",
            "notWithin", "notwithin",
            "ordered",
            "overlapping",
            "phrase",
            "unordered",
            "unorderedNoOverlaps", "unorderednooverlaps",
            "wildcard",
            "within",
        )

        private fun floatNextUp(v: Float): Float = when {
            v.isNaN() || v == Float.POSITIVE_INFINITY -> v
            v == 0.0f -> Float.fromBits(1)
            else -> Float.fromBits(if (v > 0.0f) v.toBits() + 1 else v.toBits() - 1)
        }

        private fun floatNextDown(v: Float): Float = -floatNextUp(-v)

        private fun isQueryWs(c: Char): Boolean =
            c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u3000'
    }
}

/**
 * Query parser behaving like [StandardQueryParser] while preserving true boolean operator
 * precedence (`NOT > AND > OR`), matching Apache Lucene's `PrecedenceQueryParser`.
 *
 * For example, `a AND b OR c AND d` parses as `(+a +b) OR (+c +d)` rather than `+a +b +c +d`.
 */
public open class PrecedenceQueryParser(
    analyzer: Analyzer = StandardAnalyzer,
) : StandardQueryParser(analyzer) {
    override val respectPrecedence: Boolean
        get() = true
}
