package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

private fun countUnicodeCodePoints(s: String): Int {
    var count = 0
    var i = 0
    while (i < s.length) {
        if (s[i].isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
            i += 2
        } else {
            i++
        }
        count++
    }
    return count
}

private fun deleteCharAt(chars: CharArray, pos: Int, len: Int): Int {
    for (i in pos until len - 1) {
        chars[i] = chars[i + 1]
    }
    return len - 1
}

/**
 * Routes analysis per field using [fieldAnalyzers], falling back to [defaultAnalyzer] for any
 * field without an override, matching Lucene's `PerFieldAnalyzerWrapper`.
 */
public class PerFieldAnalyzerWrapper(
    private val defaultAnalyzer: Analyzer,
    private val fieldAnalyzers: Map<String, Analyzer> = emptyMap(),
) : Analyzer {
    override fun tokenize(fieldName: String, text: String): List<Token> =
        (fieldAnalyzers[fieldName] ?: defaultAnalyzer).tokenize(fieldName, text)
}

/**
 * Tokenizes text using a regular expression either by splitting on pattern matches ([group] = `-1`)
 * or by extracting a capturing group ([group] >= `0`), matching Lucene's `PatternTokenizer`.
 *
 * Zero-length tokens are omitted.
 */
public class PatternTokenizer(
    private val pattern: Regex,
    private val group: Int = -1,
) : Analyzer {
    init {
        require(group >= -1) { "group must be >= -1, got $group" }
    }

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val tokens = ArrayList<Token>()
        var pos = 0
        if (group >= 0) {
            for (match in pattern.findAll(text)) {
                require(group < match.groups.size) {
                    "invalid group specified: pattern only has ${match.groups.size - 1} capturing groups"
                }
                val g = match.groups[group] ?: continue
                if (g.value.isEmpty()) continue
                val (start, end) = if (group == 0) {
                    match.range.first to (match.range.last + 1)
                } else {
                    var searchFrom = match.range.first
                    for (prevGroupIdx in 1 until group) {
                        val prevVal = match.groups[prevGroupIdx]?.value ?: continue
                        val prevFound = text.indexOf(prevVal, startIndex = searchFrom)
                        if (prevFound >= 0 && prevFound + prevVal.length <= match.range.last + 1) {
                            searchFrom = prevFound + prevVal.length
                        }
                    }
                    val found = text.indexOf(g.value, startIndex = searchFrom)
                    val s = if (found in match.range) found else text.indexOf(g.value, startIndex = match.range.first)
                    s to (s + g.value.length)
                }
                tokens.add(
                    Token(
                        term = g.value,
                        position = pos++,
                        startOffset = start,
                        endOffset = end,
                    ),
                )
            }
        } else {
            var index = 0
            for (match in pattern.findAll(text)) {
                val start = match.range.first
                val end = match.range.last + 1
                if (start - index > 0) {
                    tokens.add(
                        Token(
                            term = text.substring(index, start),
                            position = pos++,
                            startOffset = index,
                            endOffset = start,
                        ),
                    )
                }
                index = end
            }
            if (text.length - index > 0) {
                tokens.add(
                    Token(
                        term = text.substring(index, text.length),
                        position = pos,
                        startOffset = index,
                        endOffset = text.length,
                    ),
                )
            }
        }
        return tokens
    }
}

/**
 * Applies [pattern] to each token's [Token.term], substituting either all matches ([all] = `true`)
 * or only the first match ([all] = `false`) with [replacement], matching Lucene's
 * `PatternReplaceFilter`.
 */
public class PatternReplaceFilter(
    private val pattern: Regex,
    private val replacement: String = "",
    private val all: Boolean = true,
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (!pattern.containsMatchIn(token.term)) {
            token
        } else {
            val replaced = if (all) {
                pattern.replace(token.term, replacement)
            } else {
                pattern.replaceFirst(token.term, replacement)
            }
            token.copy(term = replaced)
        }
    }
}

private data class CommonGramItem(
    val token: Token,
    val origPosInc: Int,
    val isGram: Boolean,
)

private fun buildCommonGrams(tokens: List<Token>, commonWords: Set<String>): List<CommonGramItem> {
    if (tokens.isEmpty()) return emptyList()
    val out = ArrayList<CommonGramItem>(tokens.size * 2)
    var prevTerm: String? = null
    var prevStartOffset = 0
    var prevPosition = 0
    var lastWasCommon = false

    for (i in tokens.indices) {
        val cur = tokens[i]
        val posInc = if (i == 0) cur.position + 1 else cur.position - tokens[i - 1].position
        val curIsCommon = cur.term in commonWords
        if (prevTerm != null && (lastWasCommon || curIsCommon)) {
            val gram = "${prevTerm}_${cur.term}"
            out.add(
                CommonGramItem(
                    token = Token(
                        term = gram,
                        position = prevPosition,
                        startOffset = prevStartOffset,
                        endOffset = cur.endOffset,
                        positionLength = 2,
                    ),
                    origPosInc = 0,
                    isGram = true,
                ),
            )
        }
        out.add(CommonGramItem(token = cur, origPosInc = posInc, isGram = false))
        prevTerm = cur.term
        prevStartOffset = cur.startOffset
        prevPosition = cur.position
        lastWasCommon = curIsCommon
    }
    return out
}

/**
 * Constructs overlaid bigrams (`term1_term2`, [Token.positionLength] = `2`, same position as
 * `term1`) whenever either member of an adjacent token pair is in [commonWords], matching Lucene's
 * `CommonGramsFilter`.
 */
public class CommonGramsFilter(
    public val commonWords: Set<String> = EnglishStopWords,
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> =
        buildCommonGrams(tokens, commonWords).map { it.token }

    public companion object {
        /** Type label assigned to generated common-gram tokens in Apache Lucene (`"gram"`). */
        public const val GRAM_TYPE: String = "gram"
    }
}

/**
 * Optimizes phrase queries using common-word bigrams over [commonWords], matching Lucene's
 * `CommonGramsQueryFilter` applied after [CommonGramsFilter] (including emitting bigrams with
 * `positionIncrement = 1`, `positionLength = 1`).
 */
public class CommonGramsQueryFilter(
    private val commonWords: Set<String> = EnglishStopWords,
) : TokenFilter {
    /** Creates a [CommonGramsQueryFilter] reusing the common-word set from [commonGramsFilter]. */
    public constructor(commonGramsFilter: CommonGramsFilter) : this(commonGramsFilter.commonWords)

    /**
     * Returns `true` if [tokenType] equals [CommonGramsFilter.GRAM_TYPE], matching Lucene's
     * `CommonGramsQueryFilter.isGramType()`.
     */
    public fun isGramType(tokenType: String?): Boolean = tokenType == CommonGramsFilter.GRAM_TYPE

    override fun filter(tokens: List<Token>): List<Token> {
        val stream = buildCommonGrams(tokens, commonWords)
        if (stream.isEmpty()) return emptyList()

        val result = ArrayList<Token>(stream.size)
        var previous: CommonGramItem? = null
        var previousWasGram = false
        var outPos = -1

        for (current in stream) {
            if (previous != null && !current.isGram) {
                val inc = if (previous.isGram) 1 else previous.origPosInc
                outPos += inc
                result.add(
                    previous.token.copy(
                        position = outPos,
                        positionLength = if (previous.isGram) 1 else previous.token.positionLength,
                    ),
                )
                previousWasGram = previous.isGram
            }
            previous = current
        }

        if (previous != null && !previousWasGram) {
            val inc = if (previous.isGram) 1 else previous.origPosInc
            outPos += inc
            result.add(
                previous.token.copy(
                    position = outPos,
                    positionLength = if (previous.isGram) 1 else previous.token.positionLength,
                ),
            )
        }
        return result
    }
}

/**
 * Rejoins hyphenated words split across consecutive tokens (tokens ending in `-`), matching
 * Lucene's `HyphenatedWordsFilter`.
 */
public object HyphenatedWordsFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size)
        val hyphenated = StringBuilder()
        var firstStartOffset = 0
        var firstPosInc = 0
        var lastEndOffset = 0
        var buffering = false
        var outPos = -1

        for (i in tokens.indices) {
            val tok = tokens[i]
            val posInc = if (i == 0) tok.position + 1 else tok.position - tokens[i - 1].position
            lastEndOffset = tok.endOffset

            if (tok.term.endsWith('-')) {
                if (!buffering) {
                    buffering = true
                    firstStartOffset = tok.startOffset
                    firstPosInc = posInc
                }
                hyphenated.append(tok.term, 0, tok.term.length - 1)
            } else if (!buffering) {
                outPos += posInc
                out.add(tok.copy(position = outPos))
            } else {
                hyphenated.append(tok.term)
                outPos += firstPosInc
                out.add(
                    Token(
                        term = hyphenated.toString(),
                        position = outPos,
                        startOffset = firstStartOffset,
                        endOffset = lastEndOffset,
                    ),
                )
                hyphenated.setLength(0)
                buffering = false
            }
        }

        if (buffering) {
            hyphenated.append('-')
            outPos += firstPosInc
            out.add(
                Token(
                    term = hyphenated.toString(),
                    position = outPos,
                    startOffset = firstStartOffset,
                    endOffset = lastEndOffset,
                ),
            )
        }
        return out
    }
}

/**
 * Limits the token stream to at most [maxTokenCount] tokens, matching Lucene's
 * `LimitTokenCountFilter`.
 */
public class LimitTokenCountFilter(
    public val maxTokenCount: Int,
) : TokenFilter {
    init {
        require(maxTokenCount >= 1) { "maxTokenCount must be greater than zero, got $maxTokenCount" }
    }

    override fun filter(tokens: List<Token>): List<Token> = tokens.take(maxTokenCount)
}

/**
 * Limits the token stream to tokens whose 1-based position (`position + 1`) does not exceed
 * [maxTokenPosition], matching Lucene's `LimitTokenPositionFilter`.
 */
public class LimitTokenPositionFilter(
    public val maxTokenPosition: Int,
) : TokenFilter {
    init {
        require(maxTokenPosition >= 1) { "maxTokenPosition must be greater than zero, got $maxTokenPosition" }
    }

    override fun filter(tokens: List<Token>): List<Token> =
        tokens.takeWhile { it.position + 1 <= maxTokenPosition }
}

/**
 * Stops emitting tokens once a token's [Token.startOffset] exceeds [maxStartOffset], matching
 * Lucene's `LimitTokenOffsetFilter`.
 */
public class LimitTokenOffsetFilter(
    public val maxStartOffset: Int,
) : TokenFilter {
    init {
        require(maxStartOffset >= 0) { "maxStartOffset must be >= zero, got $maxStartOffset" }
    }

    override fun filter(tokens: List<Token>): List<Token> =
        tokens.takeWhile { it.startOffset <= maxStartOffset }
}

/**
 * Retains only tokens whose UTF-16 character length is in `[min, max]`, preserving original
 * token positions, matching Lucene's `LengthFilter`.
 */
public class LengthFilter(
    public val min: Int,
    public val max: Int,
) : TokenFilter {
    init {
        require(min >= 0) { "minimum length must be greater than or equal to zero, got $min" }
        require(min <= max) { "maximum length ($max) must not be less than minimum length ($min)" }
    }

    /** Returns `true` if [token]'s UTF-16 length is in `min..max`. */
    public fun accept(token: Token): Boolean = token.term.length in min..max

    override fun filter(tokens: List<Token>): List<Token> =
        tokens.filter(::accept)
}

/**
 * Retains only tokens whose Unicode code-point count is in `[min, max]`, preserving original
 * token positions, matching Lucene's `CodepointCountFilter`.
 */
public class CodepointCountFilter(
    public val min: Int,
    public val max: Int,
) : TokenFilter {
    init {
        require(min >= 0) { "minimum length must be greater than or equal to zero, got $min" }
        require(min <= max) { "maximum length ($max) must not be less than minimum length ($min)" }
    }

    /** Returns `true` if [token]'s Unicode code-point count is in `min..max`. */
    public fun accept(token: Token): Boolean = countUnicodeCodePoints(token.term) in min..max

    override fun filter(tokens: List<Token>): List<Token> =
        tokens.filter(::accept)
}

/**
 * Retains only tokens whose [Token.term] is present in [words], matching Lucene's
 * `KeepWordFilter`.
 */
public class KeepWordFilter(
    private val words: Set<String>,
) : TokenFilter {
    /** Returns `true` if [token]'s term is contained in [words]. */
    public fun accept(token: Token): Boolean = token.term in words

    override fun filter(tokens: List<Token>): List<Token> =
        tokens.filter(::accept)
}

/**
 * Trims leading and trailing whitespace characters from every token's [Token.term], matching
 * Lucene's `TrimFilter`.
 */
public object TrimFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { tok ->
        val trimmed = tok.term.trim()
        if (trimmed == tok.term) tok else tok.copy(term = trimmed)
    }
}

/**
 * Truncates each token's [Token.term] to at most [truncateAfter] characters or Unicode code points,
 * matching Lucene's `TruncateTokenFilter`.
 */
public class TruncateTokenFilter private constructor(
    public val truncateAfter: Int,
    public val useCodePoints: Boolean,
) : TokenFilter {
    init {
        require(truncateAfter >= 1) { "truncateAfter must be positive, got $truncateAfter" }
    }

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { tok ->
        val term = tok.term
        if (term.length <= truncateAfter) {
            tok
        } else if (!useCodePoints) {
            tok.copy(term = term.substring(0, truncateAfter))
        } else {
            var ofs = 0
            var remaining = truncateAfter
            while (ofs < term.length && remaining > 0) {
                if (term[ofs++].isHighSurrogate() && ofs < term.length && term[ofs].isLowSurrogate()) {
                    ofs++
                }
                remaining--
            }
            if (remaining == 0 && ofs < term.length) {
                tok.copy(term = term.substring(0, ofs))
            } else {
                tok
            }
        }
    }

    public companion object {
        /** Returns a filter truncating terms to at most [nCodePoints] Unicode code points. */
        public fun truncateAfterCodePoints(nCodePoints: Int): TruncateTokenFilter =
            TruncateTokenFilter(nCodePoints, useCodePoints = true)

        /** Returns a filter truncating terms to at most [nChars] UTF-16 `Char`s. */
        public fun truncateAfterChars(nChars: Int): TruncateTokenFilter =
            TruncateTokenFilter(nChars, useCodePoints = false)
    }
}

/**
 * Filters out duplicate tokens occurring at the same [Token.position], matching Lucene's
 * `RemoveDuplicatesTokenFilter`.
 */
public object RemoveDuplicatesTokenFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size)
        val seenAtPos = HashSet<String>()
        var lastPos = Int.MIN_VALUE
        for (tok in tokens) {
            if (tok.position > lastPos) {
                seenAtPos.clear()
                lastPos = tok.position
            }
            if (seenAtPos.add(tok.term)) {
                out.add(tok)
            }
        }
        return out
    }
}

/**
 * Emits a single token concatenating the sorted, deduplicated input token terms joined by
 * [separator], or zero tokens if empty or exceeding [maxOutputTokenSize], matching Lucene's
 * `FingerprintFilter`.
 *
 * Because [TokenFilter] receives the tokenized stream rather than raw text length, the emitted
 * token's [Token.endOffset] equals the final input token's [Token.endOffset].
 */
public class FingerprintFilter(
    public val maxOutputTokenSize: Int = DEFAULT_MAX_OUTPUT_TOKEN_SIZE,
    public val separator: Char = DEFAULT_SEPARATOR,
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val unique = LinkedHashSet<String>()
        var outputLen = 0
        for (tok in tokens) {
            if (outputLen > maxOutputTokenSize) return emptyList()
            if (unique.add(tok.term)) {
                if (unique.size > 1) outputLen++
                outputLen += tok.term.length
            }
        }
        if (unique.isEmpty() || outputLen > maxOutputTokenSize) return emptyList()
        val joined = if (unique.size == 1) {
            unique.first()
        } else {
            unique.sorted().joinToString(separator.toString())
        }
        return listOf(
            Token(
                term = joined,
                position = 0,
                startOffset = 0,
                endOffset = tokens.last().endOffset,
                positionLength = 1,
            ),
        )
    }

    public companion object {
        /** Default maximum output token length (`1024`). */
        public const val DEFAULT_MAX_OUTPUT_TOKEN_SIZE: Int = 1024

        /** Default separator between deduplicated fingerprint terms (`' '`). */
        public const val DEFAULT_SEPARATOR: Char = ' '
    }
}

/**
 * Reverses each token's [Token.term] while keeping UTF-16 surrogate pairs intact, optionally
 * prepending [marker] (when not [NO_MARKER]), matching Lucene's `ReverseStringFilter`.
 */
public class ReverseStringFilter(
    public val marker: Char = NO_MARKER,
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { tok ->
        val raw = if (marker != NO_MARKER) "${tok.term}$marker" else tok.term
        tok.copy(term = reverse(raw))
    }

    public companion object {
        /** Sentinel meaning no marker prefix is added. */
        public const val NO_MARKER: Char = '\uFFFF'

        /** Example marker: Unicode START OF HEADING (`\u0001`). */
        public const val START_OF_HEADING_MARKER: Char = '\u0001'

        /** Example marker: Unicode INFORMATION SEPARATOR ONE (`\u001F`). */
        public const val INFORMATION_SEPARATOR_MARKER: Char = '\u001F'

        /** Example marker: Unicode PRIVATE USE AREA (`\uEC00`). */
        public const val PUA_EC00_MARKER: Char = '\uEC00'

        /** Example marker: Unicode RIGHT-TO-LEFT MARK (`\u200F`). */
        public const val RTL_DIRECTION_MARKER: Char = '\u200F'

        /** Reverses [input] while preserving UTF-16 surrogate pairs as atomic code points. */
        public fun reverse(input: String): String {
            val chars = input.toCharArray()
            reverse(chars, 0, chars.size)
            return chars.concatToString()
        }

        /** Reverses [len] characters in [buffer] starting at [start] while preserving surrogate pairs. */
        public fun reverse(buffer: CharArray, start: Int = 0, len: Int = buffer.size - start) {
            if (len < 2) return
            var end = start + len - 1
            var frontHigh = buffer[start]
            var endLow = buffer[end]
            var allowFrontSur = true
            var allowEndSur = true
            val mid = start + (len ushr 1)
            var i = start
            while (i < mid) {
                val frontLow = buffer[i + 1]
                val endHigh = buffer[end - 1]
                val surAtFront = allowFrontSur && frontHigh.isHighSurrogate() && frontLow.isLowSurrogate()
                if (surAtFront && len < 3) return
                val surAtEnd = allowEndSur && endHigh.isHighSurrogate() && endLow.isLowSurrogate()
                allowFrontSur = true
                allowEndSur = true
                if (surAtFront == surAtEnd) {
                    if (surAtFront) {
                        buffer[end] = frontLow
                        buffer[--end] = frontHigh
                        buffer[i] = endHigh
                        buffer[++i] = endLow
                        frontHigh = buffer[i + 1]
                        endLow = buffer[end - 1]
                    } else {
                        buffer[end] = frontHigh
                        buffer[i] = endLow
                        frontHigh = frontLow
                        endLow = endHigh
                    }
                } else if (surAtFront) {
                    buffer[end] = frontLow
                    buffer[i] = endLow
                    endLow = endHigh
                    allowFrontSur = false
                } else {
                    buffer[end] = frontHigh
                    buffer[i] = endHigh
                    frontHigh = frontLow
                    allowEndSur = false
                }
                i++
                end--
            }
            if ((len and 0x01) == 1 && !(allowFrontSur && allowEndSur)) {
                buffer[end] = if (allowFrontSur) endLow else frontHigh
            }
        }
    }
}

/**
 * Folds Scandinavian characters (`åÅäæÄÆ -> a`, `öÖøØ -> o`) and collapses `aa`/`ae`/`ao`/`oe`/`oo`
 * digraphs, matching Lucene's `ScandinavianFoldingFilter`.
 */
public object ScandinavianFoldingFilter : TokenFilter {
    private const val AA = '\u00C5'
    private const val aa = '\u00E5'
    private const val AE = '\u00C6'
    private const val ae = '\u00E6'
    private const val AE_SE = '\u00C4'
    private const val ae_SE = '\u00E4'
    private const val OE = '\u00D8'
    private const val oe = '\u00F8'
    private const val OE_SE = '\u00D6'
    private const val oe_SE = '\u00F6'

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { tok ->
        val folded = fold(tok.term)
        if (folded == tok.term) tok else tok.copy(term = folded)
    }

    private fun fold(term: String): String {
        val buf = term.toCharArray()
        var len = buf.size
        var i = 0
        while (i < len) {
            when (buf[i]) {
                aa, ae_SE, ae -> buf[i] = 'a'
                AA, AE_SE, AE -> buf[i] = 'A'
                oe, oe_SE -> buf[i] = 'o'
                OE, OE_SE -> buf[i] = 'O'
                else -> if (len - 1 > i) {
                    val c = buf[i]
                    val next = buf[i + 1]
                    if ((c == 'a' || c == 'A') &&
                        (next == 'a' || next == 'A' || next == 'e' || next == 'E' || next == 'o' || next == 'O')
                    ) {
                        len = deleteCharAt(buf, i + 1, len)
                    } else if ((c == 'o' || c == 'O') &&
                        (next == 'e' || next == 'E' || next == 'o' || next == 'O')
                    ) {
                        len = deleteCharAt(buf, i + 1, len)
                    }
                }
            }
            i++
        }
        return buf.concatToString(0, len)
    }
}

/**
 * Digraph foldings supported by [ScandinavianNormalizer] and [ScandinavianNormalizationFilter],
 * matching Lucene's `ScandinavianNormalizer.Foldings`.
 */
public typealias ScandinavianFolding = ScandinavianNormalizer.Foldings

/**
 * Normalizes interchangeable Scandinavian characters (`äÄöÖ` and folded `aa`/`ao`/`ae`/`oe`/`oo`
 * variants into `åÅæÆøØ`) in place or on whole strings, matching Apache Lucene's
 * `org.apache.lucene.analysis.miscellaneous.ScandinavianNormalizer`.
 */
public class ScandinavianNormalizer(
    public val foldings: Set<Foldings> = ALL_FOLDINGS,
) {
    /**
     * Digraph foldings supported by [ScandinavianNormalizer], matching Lucene's
     * `ScandinavianNormalizer.Foldings`.
     */
    public enum class Foldings {
        AA,
        AO,
        AE,
        OE,
        OO,
    }
    /**
     * Normalizes `buffer[0 until length]` in place and returns the updated buffer length.
     */
    public fun processToken(buffer: CharArray, length: Int): Int {
        var len = length
        var i = 0
        while (i < len) {
            when (buffer[i]) {
                ae_SE -> buffer[i] = ae
                AE_SE -> buffer[i] = AE
                oe_SE -> buffer[i] = oe
                OE_SE -> buffer[i] = OE
                else -> if (len - 1 > i) {
                    val c = buffer[i]
                    val next = buffer[i + 1]
                    if (c == 'a' &&
                        ((ScandinavianFolding.AA in foldings && (next == 'a' || next == 'A')) ||
                            (ScandinavianFolding.AO in foldings && (next == 'o' || next == 'O')))
                    ) {
                        len = StemmerUtil.delete(buffer, i + 1, len)
                        buffer[i] = aa
                    } else if (c == 'A' &&
                        ((ScandinavianFolding.AA in foldings && (next == 'a' || next == 'A')) ||
                            (ScandinavianFolding.AO in foldings && (next == 'o' || next == 'O')))
                    ) {
                        len = StemmerUtil.delete(buffer, i + 1, len)
                        buffer[i] = AA
                    } else if (c == 'a' && ScandinavianFolding.AE in foldings && (next == 'e' || next == 'E')) {
                        len = StemmerUtil.delete(buffer, i + 1, len)
                        buffer[i] = ae
                    } else if (c == 'A' && ScandinavianFolding.AE in foldings && (next == 'e' || next == 'E')) {
                        len = StemmerUtil.delete(buffer, i + 1, len)
                        buffer[i] = AE
                    } else if (c == 'o' &&
                        ((ScandinavianFolding.OE in foldings && (next == 'e' || next == 'E')) ||
                            (ScandinavianFolding.OO in foldings && (next == 'o' || next == 'O')))
                    ) {
                        len = StemmerUtil.delete(buffer, i + 1, len)
                        buffer[i] = oe
                    } else if (c == 'O' &&
                        ((ScandinavianFolding.OE in foldings && (next == 'e' || next == 'E')) ||
                            (ScandinavianFolding.OO in foldings && (next == 'o' || next == 'O')))
                    ) {
                        len = StemmerUtil.delete(buffer, i + 1, len)
                        buffer[i] = OE
                    }
                }
            }
            i++
        }
        return len
    }

    /** Returns the normalized form of [term] using [foldings]. */
    public fun normalize(term: String): String {
        val buf = term.toCharArray()
        val len = processToken(buf, buf.size)
        return buf.concatToString(0, len)
    }

    public companion object {
        private const val AA = '\u00C5'
        private const val aa = '\u00E5'
        private const val AE = '\u00C6'
        private const val ae = '\u00E6'
        private const val AE_SE = '\u00C4'
        private const val ae_SE = '\u00E4'
        private const val OE = '\u00D8'
        private const val oe = '\u00F8'
        private const val OE_SE = '\u00D6'
        private const val oe_SE = '\u00F6'

        /** All Scandinavian digraph foldings enabled by default. */
        public val ALL_FOLDINGS: Set<ScandinavianFolding> = ScandinavianFolding.entries.toSet()
    }
}

/**
 * Normalizes interchangeable Scandinavian characters (`äÄöÖ` and folded `aa`/`ao`/`ae`/`oe`/`oo`
 * variants into `åÅæÆøØ`), matching Lucene's `ScandinavianNormalizationFilter`.
 */
public class ScandinavianNormalizationFilter(
    private val foldings: Set<ScandinavianFolding> = ALL_FOLDINGS,
) : TokenFilter {
    private val normalizer = ScandinavianNormalizer(foldings)

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { tok ->
        val normalized = normalizer.normalize(tok.term)
        if (normalized == tok.term) tok else tok.copy(term = normalized)
    }

    public companion object {
        /** All Scandinavian digraph foldings enabled by default. */
        public val ALL_FOLDINGS: Set<ScandinavianFolding> = ScandinavianNormalizer.ALL_FOLDINGS
    }
}
