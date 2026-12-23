package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.charCount
import com.oddlyclever.kucene.codePointAt
import com.oddlyclever.kucene.isLetterCodePoint
import com.oddlyclever.kucene.store.automaton.Automaton
import com.oddlyclever.kucene.store.automaton.Operations
import com.oddlyclever.kucene.store.automaton.Transition

/**
 * Tokenizes input text into Unicode code-point n-grams of length [minGram]..[maxGram], optionally
 * pre-filtering by [tokenCharPredicate], matching Apache Lucene's `NGramTokenizer`.
 *
 * Unlike [NGramTokenFilter], offsets reflect the exact substring `[startOffset, endOffset)` of
 * each n-gram in the original input, and surrogate pairs count as single code points.
 *
 * @property minGram minimum code points per emitted n-gram (at least 1).
 * @property maxGram maximum code points per emitted n-gram (at least [minGram]).
 * @throws IllegalArgumentException if [minGram] < 1 or [maxGram] < [minGram].
 */
public open class NGramTokenizer internal constructor(
    public val minGram: Int,
    public val maxGram: Int,
    private val edgesOnly: Boolean,
    private val tokenCharPredicate: (Int) -> Boolean,
) : Analyzer {
    /**
     * Creates an [NGramTokenizer] emitting n-grams of [minGram]..[maxGram] code points.
     *
     * @param minGram minimum code points per emitted n-gram (defaults to [DEFAULT_MIN_NGRAM_SIZE]).
     * @param maxGram maximum code points per emitted n-gram (defaults to [DEFAULT_MAX_NGRAM_SIZE]).
     * @param isTokenChar predicate returning whether a Unicode code point belongs inside tokens.
     */
    public constructor(
        minGram: Int = DEFAULT_MIN_NGRAM_SIZE,
        maxGram: Int = DEFAULT_MAX_NGRAM_SIZE,
        isTokenChar: (Int) -> Boolean = { true },
    ) : this(minGram, maxGram, false, isTokenChar)

    init {
        require(minGram >= 1) { "minGram must be greater than zero" }
        require(maxGram >= minGram) { "minGram must not be greater than maxGram" }
    }

    /** Returns `true` if Unicode code point [codePoint] should be collected inside n-gram tokens. */
    protected open fun isTokenChar(codePoint: Int): Boolean = tokenCharPredicate(codePoint)

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val bounds = codePointBounds(text)
        val cpCount = bounds.size - 1
        if (cpCount < minGram) return emptyList()
        val cps = IntArray(cpCount) { idx -> codePointAt(text, bounds[idx]) }

        val out = ArrayList<Token>()
        var bufferStart = 0
        var gramSize = minGram
        var lastCheckedChar = -1
        var lastNonTokenChar = -1
        var position = 0

        while (true) {
            if (gramSize > maxGram || bufferStart + gramSize > cpCount) {
                if (bufferStart + 1 + minGram > cpCount) {
                    return out
                }
                bufferStart++
                gramSize = minGram
            }

            val termEnd = bufferStart + gramSize - 1
            if (termEnd > lastCheckedChar) {
                var i = termEnd
                while (i > lastCheckedChar) {
                    if (!isTokenChar(cps[i])) {
                        lastNonTokenChar = i
                        break
                    }
                    i--
                }
                lastCheckedChar = termEnd
            }

            val termContainsNonTokenChar =
                lastNonTokenChar >= bufferStart && lastNonTokenChar < bufferStart + gramSize
            val isEdgeAndPreviousCharIsTokenChar =
                edgesOnly && lastNonTokenChar != bufferStart - 1
            if (termContainsNonTokenChar || isEdgeAndPreviousCharIsTokenChar) {
                bufferStart++
                gramSize = minGram
                continue
            }

            val startOffset = bounds[bufferStart]
            val endOffset = bounds[bufferStart + gramSize]
            out.add(
                Token(
                    term = text.substring(startOffset, endOffset),
                    position = position++,
                    startOffset = startOffset,
                    endOffset = endOffset,
                    positionLength = 1,
                ),
            )
            gramSize++
        }
    }

    public companion object {
        /** Default minimum gram size (`1`), matching Lucene's `NGramTokenizer.DEFAULT_MIN_NGRAM_SIZE`. */
        public const val DEFAULT_MIN_NGRAM_SIZE: Int = 1

        /** Default maximum gram size (`2`), matching Lucene's `NGramTokenizer.DEFAULT_MAX_NGRAM_SIZE`. */
        public const val DEFAULT_MAX_NGRAM_SIZE: Int = 2
    }
}

/**
 * Tokenizes input text from the leading edge of each token run into n-grams of [minGram]..[maxGram]
 * code points, matching Apache Lucene's `EdgeNGramTokenizer`.
 *
 * @throws IllegalArgumentException if [minGram] < 1 or [maxGram] < [minGram].
 */
public open class EdgeNGramTokenizer(
    minGram: Int = DEFAULT_MIN_GRAM_SIZE,
    maxGram: Int = DEFAULT_MAX_GRAM_SIZE,
    isTokenChar: (Int) -> Boolean = { true },
) : NGramTokenizer(minGram, maxGram, edgesOnly = true, tokenCharPredicate = isTokenChar) {
    public companion object {
        /** Default minimum gram size (`1`), matching Lucene's `EdgeNGramTokenizer.DEFAULT_MIN_GRAM_SIZE`. */
        public const val DEFAULT_MIN_GRAM_SIZE: Int = 1

        /** Default maximum gram size (`1`), matching Lucene's `EdgeNGramTokenizer.DEFAULT_MAX_GRAM_SIZE`. */
        public const val DEFAULT_MAX_GRAM_SIZE: Int = 1
    }
}

/**
 * Splits text into maximal runs of Unicode letters up to [maxTokenLen] UTF-16 chars, matching
 * Apache Lucene's `LetterTokenizer`.
 *
 * @property maxTokenLen maximum UTF-16 token length (`1` until [MAX_TOKEN_LENGTH_LIMIT]).
 * @throws IllegalArgumentException if [maxTokenLen] is outside `1 until MAX_TOKEN_LENGTH_LIMIT`.
 */
public class LetterTokenizer(
    public val maxTokenLen: Int = DEFAULT_MAX_WORD_LEN,
) : Analyzer {
    init {
        require(maxTokenLen in 1 until MAX_TOKEN_LENGTH_LIMIT) {
            "maxTokenLen must be greater than 0 and less than MAX_TOKEN_LENGTH_LIMIT ($MAX_TOKEN_LENGTH_LIMIT)"
        }
    }

    override fun tokenize(fieldName: String, text: String): List<Token> =
        tokenizeCharPredicate(text, maxTokenLen, ::isLetterCodePoint)

    public companion object : Analyzer by LetterTokenizer() {
        /** Default maximum token length (`255`), matching Lucene's `CharTokenizer.DEFAULT_MAX_WORD_LEN`. */
        public const val DEFAULT_MAX_WORD_LEN: Int = 255

        /** Exclusive upper bound (`1024 * 1024`) on [maxTokenLen]. */
        public const val MAX_TOKEN_LENGTH_LIMIT: Int = 1024 * 1024
    }
}

/**
 * Splits text at characters having Unicode's `WHITESPACE` property (including no-break spaces
 * U+00A0, U+2007, U+202F and ideographic space U+3000), matching Apache Lucene's
 * `UnicodeWhitespaceTokenizer`.
 *
 * @property maxTokenLen maximum UTF-16 token length (`1` until [LetterTokenizer.MAX_TOKEN_LENGTH_LIMIT]).
 * @throws IllegalArgumentException if [maxTokenLen] is outside `1 until MAX_TOKEN_LENGTH_LIMIT`.
 */
public class UnicodeWhitespaceTokenizer(
    public val maxTokenLen: Int = LetterTokenizer.DEFAULT_MAX_WORD_LEN,
) : Analyzer {
    init {
        require(maxTokenLen in 1 until LetterTokenizer.MAX_TOKEN_LENGTH_LIMIT) {
            "maxTokenLen must be greater than 0 and less than MAX_TOKEN_LENGTH_LIMIT"
        }
    }

    override fun tokenize(fieldName: String, text: String): List<Token> =
        tokenizeCharPredicate(text, maxTokenLen) { cp -> !isUnicodeWhitespaceCodePoint(cp) }

    public companion object : Analyzer by UnicodeWhitespaceTokenizer() {
        internal fun isUnicodeWhitespaceCodePoint(cp: Int): Boolean = when (cp) {
            0x0009, 0x000A, 0x000B, 0x000C, 0x000D, 0x0020,
            0x0085, 0x00A0, 0x1680,
            in 0x2000..0x200A,
            0x2028, 0x2029, 0x202F, 0x205F, 0x3000,
            -> true
            else -> false
        }
    }
}

/**
 * Analyzer that tokenizes text with [UnicodeWhitespaceTokenizer], matching Apache Lucene's
 * `UnicodeWhitespaceAnalyzer`.
 */
public object UnicodeWhitespaceAnalyzer : Analyzer by UnicodeWhitespaceTokenizer

/**
 * Filters [LetterTokenizer] through [LowerCaseFilter] and [StopFilter], matching Apache Lucene's
 * `StopAnalyzer`.
 *
 * @property stopWords set of lowercased stop words to remove.
 */
public class StopAnalyzer(
    public val stopWords: Set<String> = EnglishStopWords,
) : Analyzer {
    private val chain = AnalyzerChain(LetterTokenizer, LowerCaseFilter, StopFilter(stopWords))

    override fun tokenize(fieldName: String, text: String): List<Token> =
        chain.tokenize(fieldName, text)

    public companion object : Analyzer by StopAnalyzer()
}

/**
 * Uppercases every token's term one Unicode code point at a time while preserving positions,
 * position lengths, and character offsets, matching Apache Lucene's `UpperCaseFilter`.
 */
public object UpperCaseFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> =
        tokens.map { token ->
            val upper = uppercaseLikeLucene(token.term)
            if (upper == token.term) token else token.copy(term = upper)
        }
}

/**
 * Corrects illegally backwards or inverted character offsets (`startOffset < lastStartOffset` or
 * `endOffset < startOffset`), matching Apache Lucene's `FixBrokenOffsetsFilter`.
 */
public object FixBrokenOffsetsFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size)
        var lastStartOffset = 0
        for (token in tokens) {
            var start = token.startOffset
            var end = token.endOffset
            if (start < lastStartOffset) {
                start = lastStartOffset
            }
            if (end < start) {
                end = start
            }
            lastStartOffset = start
            out.add(
                if (start == token.startOffset && end == token.endOffset) {
                    token
                } else {
                    token.copy(startOffset = start, endOffset = end)
                },
            )
        }
        return out
    }
}

/**
 * Applies [delegate] selectively to tokens matching [shouldFilter], leaving non-matching tokens
 * untouched, matching Apache Lucene's `ConditionalTokenFilter`.
 *
 * Contiguous runs of matching tokens are passed to [delegate] with zero-based relative positions so
 * multi-token filters (such as [ShingleFilter], [WordDelimiterGraphFilter], or [StopFilter])
 * operate over the matching slice while non-matching tokens keep their surrounding spacing.
 */
public class ConditionalTokenFilter(
    private val delegate: TokenFilter,
    private val shouldFilter: (Token) -> Boolean,
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size)
        var posShift = 0
        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            if (!shouldFilter(tok)) {
                out.add(if (posShift == 0) tok else tok.copy(position = tok.position + posShift))
                i++
                continue
            }

            var j = i + 1
            while (j < tokens.size && shouldFilter(tokens[j])) {
                j++
            }
            val run = tokens.subList(i, j)
            val basePos = run[0].position
            val origSpan = run.last().position - basePos
            val rebased = run.map { it.copy(position = it.position - basePos) }
            val filtered = delegate.filter(rebased)
            if (filtered.isNotEmpty()) {
                var maxFilteredPos = 0
                for (t in filtered) {
                    if (t.position > maxFilteredPos) maxFilteredPos = t.position
                    out.add(t.copy(position = t.position + basePos + posShift))
                }
                if (maxFilteredPos > origSpan) {
                    posShift += (maxFilteredPos - origSpan)
                }
            }
            i = j
        }
        return out
    }
}

/**
 * Concatenates every path through the incoming token graph into one token per path separated by
 * [tokenSeparator], matching Apache Lucene's `ConcatenateGraphFilter`.
 *
 * Paths are emitted at position `0` spanning offsets `[0, maxEndOffset]` in UTF-8 unsigned byte
 * order (matching Lucene's `Operations.determinize` + `LimitedFiniteStringsIterator`). When
 * [tokenSeparator] is non-null, occurrences of [tokenSeparator] within input terms are doubled to
 * escape them, matching `EscapingTokenStreamToAutomaton`.
 *
 * Lucene's `BytesRefBuilderTermAttribute` and `BytesRefBuilderTermAttributeImpl` are intentionally
 * omitted because Kucene operates on list-based [Token] streams (RAD-0002).
 *
 * @property tokenSeparator separator character inserted between adjacent graph tokens, or `null`
 *   to concatenate directly without separators.
 * @property preservePositionIncrements whether missing positions (`posInc > 1`) emit a hole
 *   producing an extra [tokenSeparator].
 * @property maxGraphExpansions maximum number of finite graph paths allowed before throwing
 *   [IllegalStateException].
 * @throws IllegalArgumentException if [maxGraphExpansions] <= 0.
 * @throws IllegalStateException if the expanded graph exceeds [maxGraphExpansions] paths.
 */
public class ConcatenateGraphFilter(
    public val tokenSeparator: Char? = DEFAULT_TOKEN_SEPARATOR,
    public val preservePositionIncrements: Boolean = DEFAULT_PRESERVE_POSITION_INCREMENTS,
    public val maxGraphExpansions: Int = DEFAULT_MAX_GRAPH_EXPANSIONS,
) : TokenFilter {
    /**
     * Convenience constructor matching Lucene's `(boolean preserveSep, boolean preservePositionIncrements, int maxGraphExpansions)`.
     */
    public constructor(
        preserveSep: Boolean,
        preservePositionIncrements: Boolean = DEFAULT_PRESERVE_POSITION_INCREMENTS,
        maxGraphExpansions: Int = DEFAULT_MAX_GRAPH_EXPANSIONS,
    ) : this(
        tokenSeparator = if (preserveSep) DEFAULT_TOKEN_SEPARATOR else null,
        preservePositionIncrements = preservePositionIncrements,
        maxGraphExpansions = maxGraphExpansions,
    )

    init {
        require(maxGraphExpansions > 0) { "maxGraphExpansions must be > 0" }
    }

    private data class Edge(val dest: Int, val label: String)

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()

        val maxEndOffset = tokens.maxOf { it.endOffset }
        val edgesByStart = HashMap<Int, MutableList<Edge>>()
        val hasIncoming = HashSet<Int>()
        val hasOutgoing = HashSet<Int>()

        var prevOrigPos = -1
        var effPos = -1
        var maxNode = 0

        for (token in tokens) {
            var posInc = token.position - prevOrigPos
            if (!preservePositionIncrements && posInc > 1) {
                posInc = 1
            }
            if (posInc > 0) {
                effPos += posInc
            }
            prevOrigPos = token.position

            val startPos = maxOf(0, effPos)
            val endPos = startPos + maxOf(1, token.positionLength)
            if (endPos > maxNode) maxNode = endPos

            val label = escapeSeparator(token.term)
            edgesByStart.getOrPut(startPos) { ArrayList(1) }.add(Edge(endPos, label))
            hasOutgoing.add(startPos)
            hasIncoming.add(endPos)
        }

        val lastStartPos = maxOf(0, effPos)

        // Fill holes matching TokenStreamToAutomaton.addHoles:
        // any gap node p in 1..lastStartPos with outgoing edges (or needed to bridge an earlier
        // missing node) gets a hole edge (p - 1) -> p labeled "".
        val holeAdded = HashSet<Pair<Int, Int>>()
        for (p in 1..lastStartPos) {
            if (hasOutgoing.contains(p) && !hasIncoming.contains(p)) {
                var cur = p
                while (cur > 0) {
                    val prev = cur - 1
                    val edgeKey = prev to cur
                    if (holeAdded.add(edgeKey)) {
                        edgesByStart.getOrPut(prev) { ArrayList(1) }.add(Edge(cur, ""))
                        hasOutgoing.add(prev)
                        hasIncoming.add(cur)
                    }
                    if (hasIncoming.contains(prev)) break
                    cur = prev
                }
            }
        }

        val acceptNodes = HashSet<Int>()
        for (node in (lastStartPos + 1)..maxNode) {
            if (hasIncoming.contains(node)) {
                acceptNodes.add(node)
            }
        }
        if (acceptNodes.isEmpty()) {
            acceptNodes.add(maxNode)
        }

        val results = LinkedHashSet<String>()
        val sepStr = tokenSeparator?.toString() ?: ""
        val path = ArrayList<String>()
        var expandedPaths = 0

        fun dfs(node: Int) {
            if (acceptNodes.contains(node)) {
                expandedPaths++
                if (expandedPaths > maxGraphExpansions) {
                    throw IllegalStateException(
                        "Token graph exceeded maxGraphExpansions ($maxGraphExpansions)",
                    )
                }
                val joined = path.joinToString(sepStr)
                results.add(joined)
                if (results.size > maxGraphExpansions) {
                    throw IllegalStateException(
                        "Token graph exceeded maxGraphExpansions ($maxGraphExpansions)",
                    )
                }
            }
            val outgoing = edgesByStart[node] ?: return
            for (edge in outgoing) {
                path.add(edge.label)
                dfs(edge.dest)
                path.removeAt(path.lastIndex)
            }
        }

        dfs(0)

        val sorted = results.sortedWith(::compareUtf8Bytes)
        return sorted.map { term ->
            Token(
                term = term,
                position = 0,
                startOffset = 0,
                endOffset = maxEndOffset,
                positionLength = 1,
            )
        }
    }

    private fun escapeSeparator(term: String): String {
        val sep = tokenSeparator ?: return term
        if (!term.contains(sep)) return term
        val sb = StringBuilder(term.length + 2)
        for (ch in term) {
            if (ch == sep) sb.append(sep)
            sb.append(ch)
        }
        return sb.toString()
    }

    /**
     * Converts [tokens] into a determinized [Automaton] representing all graph paths separated by
     * [tokenSeparator], matching Apache Lucene's `ConcatenateGraphFilter.toAutomaton`.
     */
    public fun toAutomaton(tokens: List<Token>, unicodeAware: Boolean = false): Automaton {
        val sepCodePoint = tokenSeparator?.code
        val tsta = if (sepCodePoint != null) {
            require(sepCodePoint <= Byte.MAX_VALUE.toInt()) {
                "tokenSeparator must fit in signed byte (<= 127), got $tokenSeparator"
            }
            val sepByte = sepCodePoint.toByte()
            object : TokenStreamToAutomaton() {
                override fun changeToken(tokenBytes: ByteArray): ByteArray {
                    var count = 0
                    for (b in tokenBytes) {
                        if (b == sepByte) count++
                    }
                    if (count == 0) return tokenBytes
                    val escaped = ByteArray(tokenBytes.size + count)
                    var j = 0
                    for (b in tokenBytes) {
                        if (b == sepByte) escaped[j++] = sepByte
                        escaped[j++] = b
                    }
                    return escaped
                }
            }
        } else {
            TokenStreamToAutomaton()
        }
        tsta.setPreservePositionIncrements(preservePositionIncrements)
        tsta.setUnicodeArcs(unicodeAware)
        val rawAutomaton = tsta.toAutomaton(tokens)
        val replaced = replaceSep(rawAutomaton, sepCodePoint)
        return Operations.determinize(replaced, maxGraphExpansions)
    }

    private fun replaceSep(a: Automaton, sepCodePoint: Int?): Automaton {
        val result = Automaton()
        val numStates = a.getNumStates()
        for (s in 0 until numStates) {
            result.createState()
            result.setAccept(s, a.isAccept(s))
        }
        val t = Transition()
        val topo = Operations.topoSortStates(a)
        for (i in topo.indices.reversed()) {
            val state = topo[i]
            val count = a.initTransition(state, t)
            for (j in 0 until count) {
                a.getNextTransition(t)
                when (t.min) {
                    TokenStreamToAutomaton.POS_SEP -> {
                        if (sepCodePoint != null) {
                            result.addTransition(state, t.dest, sepCodePoint)
                        } else {
                            result.addEpsilon(state, t.dest)
                        }
                    }
                    TokenStreamToAutomaton.HOLE -> {
                        result.addEpsilon(state, t.dest)
                    }
                    else -> {
                        result.addTransition(state, t.dest, t.min, t.max)
                    }
                }
            }
        }
        result.finishState()
        return result
    }

    public companion object {
        /** Default separator code point (`0x001F`), matching Lucene's `TokenStreamToAutomaton.POS_SEP`. */
        public const val SEP_LABEL: Int = 0x001F

        /** Default separator character (`\u001F`). */
        public const val DEFAULT_TOKEN_SEPARATOR: Char = '\u001F'

        /** Default `preserveSep` flag (`true`). */
        public const val DEFAULT_PRESERVE_SEP: Boolean = true

        /** Default `preservePositionIncrements` flag (`true`). */
        public const val DEFAULT_PRESERVE_POSITION_INCREMENTS: Boolean = true

        /** Default maximum number of finite paths expanded before throwing. */
        public const val DEFAULT_MAX_GRAPH_EXPANSIONS: Int = 10_000
    }
}

/**
 * Locates tokens greedily using a Lucene `RegExp` pattern describing valid token characters
 * (unlike [PatternTokenizer], which matches separators when `group < 0`), matching Apache Lucene's
 * `SimplePatternTokenizer`. Empty-string tokens are never emitted.
 *
 * @property pattern Lucene `RegExp` expression matching valid token sequences.
 * @throws IllegalArgumentException if [pattern] contains invalid Lucene `RegExp` syntax.
 */
public class SimplePatternTokenizer(
    public val pattern: String,
) : Analyzer {
    private val matcher = SimpleRegExpMatcher.compile(pattern)

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<Token>()
        var i = 0
        var pos = 0
        while (i < text.length) {
            val matchEnd = matcher.longestMatchEnd(text, i)
            if (matchEnd > i) {
                out.add(
                    Token(
                        term = text.substring(i, matchEnd),
                        position = pos++,
                        startOffset = i,
                        endOffset = matchEnd,
                        positionLength = 1,
                    ),
                )
                i = matchEnd
            } else {
                i += charCount(codePointAt(text, i))
            }
        }
        return out
    }
}

/**
 * Splits text greedily on separator sequences matched by a Lucene `RegExp` [pattern], matching
 * Apache Lucene's `SimplePatternSplitTokenizer`. Empty-string tokens are never emitted.
 *
 * @property pattern Lucene `RegExp` expression matching token separator sequences.
 * @throws IllegalArgumentException if [pattern] contains invalid Lucene `RegExp` syntax.
 */
public class SimplePatternSplitTokenizer(
    public val pattern: String,
) : Analyzer {
    private val matcher = SimpleRegExpMatcher.compile(pattern)

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<Token>()
        var i = 0
        var tokenStart = 0
        var pos = 0
        while (i < text.length) {
            val sepEnd = matcher.longestMatchEnd(text, i)
            if (sepEnd > i) {
                if (i > tokenStart) {
                    out.add(
                        Token(
                            term = text.substring(tokenStart, i),
                            position = pos++,
                            startOffset = tokenStart,
                            endOffset = i,
                            positionLength = 1,
                        ),
                    )
                }
                i = sepEnd
                tokenStart = sepEnd
            } else {
                i += charCount(codePointAt(text, i))
            }
        }
        if (tokenStart < text.length) {
            out.add(
                Token(
                    term = text.substring(tokenStart),
                    position = pos,
                    startOffset = tokenStart,
                    endOffset = text.length,
                    positionLength = 1,
                ),
            )
        }
        return out
    }
}

private inline fun tokenizeCharPredicate(
    text: String,
    maxTokenLen: Int,
    isTokenChar: (Int) -> Boolean,
): List<Token> {
    if (text.isEmpty()) return emptyList()
    val out = ArrayList<Token>()
    val buf = StringBuilder()
    var start = -1
    var position = 0
    var i = 0
    while (i < text.length) {
        val cp = codePointAt(text, i)
        val width = charCount(cp)
        if (isTokenChar(cp)) {
            if (buf.isEmpty()) {
                start = i
            }
            if (cp < 0x10000) {
                buf.append(cp.toChar())
            } else {
                buf.append(text[i])
                buf.append(text[i + 1])
            }
            val end = i + width
            if (buf.length >= maxTokenLen) {
                out.add(Token(buf.toString(), position++, start, end, 1))
                buf.clear()
                start = -1
            }
        } else if (buf.isNotEmpty()) {
            out.add(Token(buf.toString(), position++, start, i, 1))
            buf.clear()
            start = -1
        }
        i += width
    }
    if (buf.isNotEmpty()) {
        out.add(Token(buf.toString(), position, start, text.length, 1))
    }
    return out
}

private fun uppercaseLikeLucene(text: String): String {
    var changed = false
    val sb = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        if (ch.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
            val pair = text.substring(i, i + 2)
            val upper = pair.uppercase()
            val kept = if (upper.length == 2) upper else pair
            if (kept != pair) changed = true
            sb.append(kept)
            i += 2
        } else {
            val upper = ch.uppercaseChar()
            if (upper != ch) changed = true
            sb.append(upper)
            i++
        }
    }
    return if (changed) sb.toString() else text
}

private fun compareUtf8Bytes(a: String, b: String): Int {
    if (a == b) return 0
    val ab = a.encodeToByteArray()
    val bb = b.encodeToByteArray()
    val len = minOf(ab.size, bb.size)
    for (i in 0 until len) {
        val cmp = (ab[i].toInt() and 0xFF) - (bb[i].toInt() and 0xFF)
        if (cmp != 0) return cmp
    }
    return ab.size - bb.size
}

/**
 * Pure Kotlin Multiplatform compiler and Thompson NFA simulator for Apache Lucene `RegExp` syntax.
 */
internal class SimpleRegExpMatcher private constructor(
    private val states: List<NfaState>,
    private val startState: Int,
    private val acceptState: Int,
) {
    private sealed interface Matcher {
        fun matches(cp: Int): Boolean
    }

    private class CharMatcher(private val ch: Int) : Matcher {
        override fun matches(cp: Int): Boolean = cp == ch
    }

    private data object AnyCharMatcher : Matcher {
        override fun matches(cp: Int): Boolean = true
    }

    private class RangesMatcher(
        private val starts: IntArray,
        private val ends: IntArray,
        private val negate: Boolean,
    ) : Matcher {
        override fun matches(cp: Int): Boolean {
            var hit = false
            for (i in starts.indices) {
                if (cp >= starts[i] && cp <= ends[i]) {
                    hit = true
                    break
                }
            }
            return if (negate) !hit else hit
        }
    }

    private class NfaState {
        val epsilons = ArrayList<Int>(2)
        var matcher: Matcher? = null
        var nextState: Int = -1
    }

    private class Fragment(val start: Int, val end: Int)

    fun longestMatchEnd(text: String, startOffset: Int): Int {
        var current = epsilonClosure(listOf(startState))
        var i = startOffset
        var lastAccept = -1
        while (i < text.length && current.isNotEmpty()) {
            val cp = codePointAt(text, i)
            val width = charCount(cp)
            val stepped = ArrayList<Int>()
            for (s in current) {
                val st = states[s]
                val m = st.matcher
                if (m != null && st.nextState >= 0 && m.matches(cp)) {
                    stepped.add(st.nextState)
                }
            }
            if (stepped.isEmpty()) break
            current = epsilonClosure(stepped)
            i += width
            if (current.contains(acceptState)) {
                lastAccept = i
            }
        }
        return lastAccept
    }

    private fun epsilonClosure(seeds: List<Int>): IntArray {
        val seen = BooleanArray(states.size)
        val stack = ArrayList<Int>(seeds.size * 2)
        val out = ArrayList<Int>(seeds.size * 2)
        for (s in seeds) {
            if (!seen[s]) {
                seen[s] = true
                stack.add(s)
            }
        }
        while (stack.isNotEmpty()) {
            val s = stack.removeAt(stack.lastIndex)
            out.add(s)
            for (nxt in states[s].epsilons) {
                if (!seen[nxt]) {
                    seen[nxt] = true
                    stack.add(nxt)
                }
            }
        }
        return out.toIntArray()
    }

    private class Builder(private val pattern: String) {
        private var pos = 0
        val states = ArrayList<NfaState>()

        fun newState(): Int {
            states.add(NfaState())
            return states.size - 1
        }

        fun build(): SimpleRegExpMatcher {
            if (pattern.isEmpty()) {
                val s = newState()
                val a = newState()
                states[s].epsilons.add(a)
                return SimpleRegExpMatcher(states, s, a)
            }
            val frag = parseUnion()
            if (pos < pattern.length) {
                throw IllegalArgumentException("Unexpected character at position $pos in regex '$pattern'")
            }
            return SimpleRegExpMatcher(states, frag.start, frag.end)
        }

        private fun more(): Boolean = pos < pattern.length

        private fun peek(): Int = codePointAt(pattern, pos)

        private fun next(): Int {
            if (!more()) throw IllegalArgumentException("Unexpected end of pattern '$pattern'")
            val cp = codePointAt(pattern, pos)
            pos += charCount(cp)
            return cp
        }

        private fun match(ch: Char): Boolean {
            if (pos >= pattern.length) return false
            val cp = peek()
            if (cp == ch.code) {
                pos += charCount(cp)
                return true
            }
            return false
        }

        private fun parseUnion(): Fragment {
            var left = parseConcat()
            while (match('|')) {
                val right = if (!more() || peek() == ')'.code || peek() == '|'.code) {
                    emptyFrag()
                } else {
                    parseConcat()
                }
                val s = newState()
                val e = newState()
                states[s].epsilons.add(left.start)
                states[s].epsilons.add(right.start)
                states[left.end].epsilons.add(e)
                states[right.end].epsilons.add(e)
                left = Fragment(s, e)
            }
            return left
        }

        private fun parseConcat(): Fragment {
            if (!more() || peek() == ')'.code || peek() == '|'.code) {
                return emptyFrag()
            }
            var acc = parseRepeat()
            while (more() && peek() != ')'.code && peek() != '|'.code) {
                val nextFrag = parseRepeat()
                states[acc.end].epsilons.add(nextFrag.start)
                acc = Fragment(acc.start, nextFrag.end)
            }
            return acc
        }

        private fun parseRepeat(): Fragment {
            var expr = parseAtom()
            while (more()) {
                when (peek()) {
                    '?'.code -> {
                        next()
                        expr = wrapOptional(expr)
                    }
                    '*'.code -> {
                        next()
                        expr = wrapStar(expr)
                    }
                    '+'.code -> {
                        next()
                        expr = wrapPlus(expr)
                    }
                    '{'.code -> {
                        next()
                        val minStart = pos
                        while (more() && peek() in '0'.code..'9'.code) next()
                        if (minStart == pos) {
                            throw IllegalArgumentException("Expected integer at position $pos in '$pattern'")
                        }
                        val min = pattern.substring(minStart, pos).toInt()
                        val max: Int?
                        if (match(',')) {
                            val maxStart = pos
                            while (more() && peek() in '0'.code..'9'.code) next()
                            max = if (maxStart == pos) null else pattern.substring(maxStart, pos).toInt()
                        } else {
                            max = min
                        }
                        if (!match('}')) {
                            throw IllegalArgumentException("Expected '}' at position $pos in '$pattern'")
                        }
                        if (max != null && min > max) {
                            throw IllegalArgumentException("Invalid repetition range $min..$max in '$pattern'")
                        }
                        expr = applyRepeatBounds(expr, min, max)
                    }
                    else -> break
                }
            }
            return expr
        }

        private fun parseAtom(): Fragment {
            if (match('.')) return singleMatcher(AnyCharMatcher)
            if (match('#')) {
                val s = newState()
                val e = newState()
                return Fragment(s, e)
            }
            if (match('@')) {
                return wrapStar(singleMatcher(AnyCharMatcher))
            }
            if (match('"')) {
                val start = pos
                while (more() && peek() != '"'.code) next()
                if (!match('"')) throw IllegalArgumentException("Expected '\"' at position $pos in '$pattern'")
                return literalString(pattern.substring(start, pos - 1))
            }
            if (match('(')) {
                if (match(')')) return emptyFrag()
                val inner = parseUnion()
                if (!match(')')) throw IllegalArgumentException("Expected ')' at position $pos in '$pattern'")
                return inner
            }
            if (match('[')) {
                return parseCharClass()
            }
            if (match('<')) {
                return parseInterval()
            }
            if (match('\\')) {
                if (!more()) throw IllegalArgumentException("Trailing backslash in '$pattern'")
                val nextCp = peek()
                if (isPredefinedEscape(nextCp)) {
                    val starts = ArrayList<Int>()
                    val ends = ArrayList<Int>()
                    expandPredefined(starts, ends)
                    return singleMatcher(RangesMatcher(starts.toIntArray(), ends.toIntArray(), false))
                }
                val ch = next()
                return singleMatcher(CharMatcher(ch))
            }
            val cp = next()
            if (cp == '*'.code || cp == '+'.code || cp == '?'.code || cp == '{'.code || cp == ']'.code) {
                throw IllegalArgumentException("Unexpected quantifier or bracket '${cp.toChar()}' in '$pattern'")
            }
            return singleMatcher(CharMatcher(cp))
        }

        private fun parseCharClass(): Fragment {
            val negate = match('^')
            val starts = ArrayList<Int>()
            val ends = ArrayList<Int>()
            if (!more()) throw IllegalArgumentException("Unterminated character class in '$pattern'")
            do {
                if (match('\\')) {
                    if (!more()) throw IllegalArgumentException("Trailing backslash in character class in '$pattern'")
                    val nextCp = peek()
                    if (isPredefinedEscape(nextCp)) {
                        expandPredefined(starts, ends)
                    } else {
                        val c = next()
                        starts.add(c)
                        ends.add(c)
                    }
                } else {
                    val c = next()
                    if (match('-')) {
                        if (more() && peek() == ']'.code) {
                            starts.add(c)
                            ends.add(c)
                            starts.add('-'.code)
                            ends.add('-'.code)
                        } else {
                            if (match('\\')) {
                                val hi = next()
                                require(c <= hi) { "Invalid range in '$pattern'" }
                                starts.add(c)
                                ends.add(hi)
                            } else {
                                val hi = next()
                                require(c <= hi) { "Invalid range in '$pattern'" }
                                starts.add(c)
                                ends.add(hi)
                            }
                        }
                    } else {
                        starts.add(c)
                        ends.add(c)
                    }
                }
            } while (more() && peek() != ']'.code)
            if (!match(']')) throw IllegalArgumentException("Expected ']' at position $pos in '$pattern'")
            return singleMatcher(RangesMatcher(starts.toIntArray(), ends.toIntArray(), negate))
        }

        private fun parseInterval(): Fragment {
            val start = pos
            while (more() && peek() != '>'.code) next()
            if (!match('>')) throw IllegalArgumentException("Expected '>' at position $pos in '$pattern'")
            val body = pattern.substring(start, pos - 1)
            val dash = body.indexOf('-')
            if (dash <= 0 || dash >= body.length - 1 || dash != body.lastIndexOf('-')) {
                throw IllegalArgumentException("Invalid interval '<$body>' in '$pattern'")
            }
            val sMin = body.substring(0, dash)
            val sMax = body.substring(dash + 1)
            val iMin = sMin.toIntOrNull() ?: throw IllegalArgumentException("Invalid interval '<$body>'")
            val iMax = sMax.toIntOrNull() ?: throw IllegalArgumentException("Invalid interval '<$body>'")
            val lo = minOf(iMin, iMax)
            val hi = maxOf(iMin, iMax)
            val fixedDigits = if (sMin.length == sMax.length) sMin.length else 0
            val s = newState()
            val e = newState()
            for (v in lo..hi) {
                val str = if (fixedDigits > 0) v.toString().padStart(fixedDigits, '0') else v.toString()
                val lit = literalString(str)
                states[s].epsilons.add(lit.start)
                states[lit.end].epsilons.add(e)
            }
            return Fragment(s, e)
        }

        private fun isPredefinedEscape(cp: Int): Boolean =
            cp == '\\'.code || cp in 'A'.code..'Z'.code || cp in 'a'.code..'z'.code

        private fun expandPredefined(starts: MutableList<Int>, ends: MutableList<Int>) {
            when (val cp = next()) {
                '\\'.code -> {
                    starts.add('\\'.code)
                    ends.add('\\'.code)
                }
                'd'.code -> {
                    starts.add('0'.code)
                    ends.add('9'.code)
                }
                'D'.code -> {
                    starts.add(0)
                    ends.add('0'.code - 1)
                    starts.add('9'.code + 1)
                    ends.add(0x10FFFF)
                }
                's'.code -> {
                    starts.add('\t'.code)
                    ends.add('\n'.code)
                    starts.add('\r'.code)
                    ends.add('\r'.code)
                    starts.add(' '.code)
                    ends.add(' '.code)
                }
                'S'.code -> {
                    starts.add(0)
                    ends.add('\t'.code - 1)
                    starts.add('\n'.code + 1)
                    ends.add('\r'.code - 1)
                    starts.add('\r'.code + 1)
                    ends.add(' '.code - 1)
                    starts.add(' '.code + 1)
                    ends.add(0x10FFFF)
                }
                'w'.code -> {
                    starts.add('0'.code)
                    ends.add('9'.code)
                    starts.add('A'.code)
                    ends.add('Z'.code)
                    starts.add('_'.code)
                    ends.add('_'.code)
                    starts.add('a'.code)
                    ends.add('z'.code)
                }
                'W'.code -> {
                    starts.add(0)
                    ends.add('0'.code - 1)
                    starts.add('9'.code + 1)
                    ends.add('A'.code - 1)
                    starts.add('Z'.code + 1)
                    ends.add('_'.code - 1)
                    starts.add('_'.code + 1)
                    ends.add('a'.code - 1)
                    starts.add('z'.code + 1)
                    ends.add(0x10FFFF)
                }
                else -> throw IllegalArgumentException("Invalid character class escape '\\${cp.toChar()}' in '$pattern'")
            }
        }

        private fun emptyFrag(): Fragment {
            val s = newState()
            val e = newState()
            states[s].epsilons.add(e)
            return Fragment(s, e)
        }

        private fun singleMatcher(m: Matcher): Fragment {
            val s = newState()
            val e = newState()
            states[s].matcher = m
            states[s].nextState = e
            return Fragment(s, e)
        }

        private fun literalString(s: String): Fragment {
            if (s.isEmpty()) return emptyFrag()
            var acc: Fragment? = null
            var i = 0
            while (i < s.length) {
                val cp = codePointAt(s, i)
                val f = singleMatcher(CharMatcher(cp))
                acc = if (acc == null) {
                    f
                } else {
                    states[acc.end].epsilons.add(f.start)
                    Fragment(acc.start, f.end)
                }
                i += charCount(cp)
            }
            return acc ?: emptyFrag()
        }

        private fun cloneFragment(src: Fragment): Fragment {
            // Re-parse isn't needed if we clone reachable states from src.start to src.end.
            val visited = HashMap<Int, Int>()
            fun copyState(old: Int): Int {
                visited[old]?.let { return it }
                val nid = newState()
                visited[old] = nid
                val st = states[old]
                states[nid].matcher = st.matcher
                if (st.nextState >= 0) {
                    states[nid].nextState = copyState(st.nextState)
                }
                for (eps in st.epsilons) {
                    states[nid].epsilons.add(copyState(eps))
                }
                return nid
            }
            val ns = copyState(src.start)
            val ne = visited[src.end] ?: newState()
            return Fragment(ns, ne)
        }

        private fun wrapOptional(f: Fragment): Fragment {
            val s = newState()
            val e = newState()
            states[s].epsilons.add(f.start)
            states[s].epsilons.add(e)
            states[f.end].epsilons.add(e)
            return Fragment(s, e)
        }

        private fun wrapStar(f: Fragment): Fragment {
            val s = newState()
            val e = newState()
            states[s].epsilons.add(f.start)
            states[s].epsilons.add(e)
            states[f.end].epsilons.add(f.start)
            states[f.end].epsilons.add(e)
            return Fragment(s, e)
        }

        private fun wrapPlus(f: Fragment): Fragment {
            val s = newState()
            val e = newState()
            states[s].epsilons.add(f.start)
            states[f.end].epsilons.add(f.start)
            states[f.end].epsilons.add(e)
            return Fragment(s, e)
        }

        private fun applyRepeatBounds(f: Fragment, min: Int, max: Int?): Fragment {
            val parts = ArrayList<Fragment>()
            for (k in 0 until min) {
                parts.add(if (k == 0) f else cloneFragment(f))
            }
            if (max == null) {
                val tailSrc = if (min == 0) f else cloneFragment(f)
                parts.add(wrapStar(tailSrc))
            } else {
                for (k in min until max) {
                    val copy = if (min == 0 && k == 0) f else cloneFragment(f)
                    parts.add(wrapOptional(copy))
                }
            }
            if (parts.isEmpty()) return emptyFrag()
            var acc = parts[0]
            for (idx in 1 until parts.size) {
                val nxt = parts[idx]
                states[acc.end].epsilons.add(nxt.start)
                acc = Fragment(acc.start, nxt.end)
            }
            return acc
        }
    }

    internal companion object {
        fun compile(pattern: String): SimpleRegExpMatcher = Builder(pattern).build()
    }
}

/**
 * Tokenizer emitting the entire input string as a single token, matching Apache Lucene's
 * `org.apache.lucene.analysis.core.KeywordTokenizer`.
 *
 * @property bufferSize configured reader buffer size (at least 1, defaults to [DEFAULT_BUFFER_SIZE]).
 */
public class KeywordTokenizer(
    public val bufferSize: Int = DEFAULT_BUFFER_SIZE,
) : Analyzer {
    init {
        require(bufferSize > 0) { "bufferSize must be > 0, got $bufferSize" }
    }

    override fun tokenize(fieldName: String, text: String): List<Token> =
        listOf(Token(text, 0, 0, text.length))

    public companion object {
        /** Default buffer size (`256`), matching Lucene's `KeywordTokenizer.DEFAULT_BUFFER_SIZE`. */
        public const val DEFAULT_BUFFER_SIZE: Int = 256
    }
}
