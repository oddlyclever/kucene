package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.charCount
import com.oddlyclever.kucene.codePointAt

/**
 * Default CJK stop words matching Apache Lucene's `CJKAnalyzer.getDefaultStopSet()`.
 */
public val CJKStopWords: Set<String> = setOf(
    "a", "and", "are", "as", "at", "be", "but", "by", "for", "if", "in", "into", "is", "it",
    "no", "not", "of", "on", "or", "s", "such", "t", "that", "the", "their", "then", "there",
    "these", "they", "this", "to", "was", "will", "with", "www",
)

/**
 * Normalizes CJK width differences matching Apache Lucene's `CJKWidthFilter`: folds fullwidth
 * ASCII (`U+FF01..U+FF5E`) to basic ASCII and halfwidth Katakana (`U+FF65..U+FF9F`, combining
 * voiced `ﾞ` and semi-voiced `ﾟ` sound marks when applicable) to fullwidth Katakana.
 */
public object CJKWidthFilter : TokenFilter {
    private val KANA_NORM = charArrayOf(
        '\u30FB', '\u30F2', '\u30A1', '\u30A3', '\u30A5', '\u30A7', '\u30A9', '\u30E3', '\u30E5',
        '\u30E7', '\u30C3', '\u30FC', '\u30A2', '\u30A4', '\u30A6', '\u30A8', '\u30AA', '\u30AB',
        '\u30AD', '\u30AF', '\u30B1', '\u30B3', '\u30B5', '\u30B7', '\u30B9', '\u30BB', '\u30BD',
        '\u30BF', '\u30C1', '\u30C4', '\u30C6', '\u30C8', '\u30CA', '\u30CB', '\u30CC', '\u30CD',
        '\u30CE', '\u30CF', '\u30D2', '\u30D5', '\u30D8', '\u30DB', '\u30DE', '\u30DF', '\u30E0',
        '\u30E1', '\u30E2', '\u30E4', '\u30E6', '\u30E8', '\u30E9', '\u30EA', '\u30EB', '\u30EC',
        '\u30ED', '\u30EF', '\u30F3', '\u3099', '\u309A',
    )

    private val KANA_COMBINE_VOICED = byteArrayOf(
        78, 0, 0, 0, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 0,
        1, 0, 1, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 8, 8, 8, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1,
    )

    private val KANA_COMBINE_HALF_VOICED = byteArrayOf(
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2, 0, 0, 2, 0, 0, 2,
        0, 0, 2, 0, 0, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    )

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val normalized = normalizeWidth(token.term)
        if (normalized == token.term) token else token.copy(term = normalized)
    }

    internal fun normalizeWidth(text: String): String {
        val out = StringBuilder(text.length)
        var changed = false
        for (ch in text) {
            when {
                ch in '\uFF01'..'\uFF5E' -> {
                    out.append((ch.code - 0xFEE0).toChar())
                    changed = true
                }
                ch in '\uFF65'..'\uFF9F' -> {
                    changed = true
                    if ((ch == '\uFF9E' || ch == '\uFF9F') && out.isNotEmpty()) {
                        val prev = out[out.length - 1]
                        if (prev in '\u30A6'..'\u30FD') {
                            val diff = (if (ch == '\uFF9F') KANA_COMBINE_HALF_VOICED else KANA_COMBINE_VOICED)[prev.code - 0x30A6].toInt()
                            if (diff != 0) {
                                out[out.length - 1] = (prev.code + diff).toChar()
                                continue
                            }
                        }
                    }
                    out.append(KANA_NORM[ch.code - 0xFF65])
                }
                else -> out.append(ch)
            }
        }
        return if (changed) out.toString() else text
    }
}

/**
 * [CharFilter] normalizing CJK width differences prior to tokenization, matching Apache Lucene's
 * `CJKWidthCharFilter`:
 * - Folds fullwidth ASCII variants (`U+FF01..U+FF5E`) into basic Latin (`U+0021..U+007E`).
 * - Folds halfwidth Katakana variants (`U+FF65..U+FF9F`) into fullwidth Katakana, combining
 *   voiced (`U+FF9E`) and semi-voiced (`U+FF9F`) marks with the preceding character while tracking
 *   cumulative offset corrections.
 *
 * Lucene's `java.io.Reader` `read(char[], int, int)` streaming API is intentionally omitted because
 * Kucene filters [String] inputs via [filter] (RAD-0002).
 */
public object CJKWidthCharFilter : CharFilter {
    private val KANA_NORM = charArrayOf(
        '\u30FB', '\u30F2', '\u30A1', '\u30A3', '\u30A5', '\u30A7', '\u30A9', '\u30E3', '\u30E5',
        '\u30E7', '\u30C3', '\u30FC', '\u30A2', '\u30A4', '\u30A6', '\u30A8', '\u30AA', '\u30AB',
        '\u30AD', '\u30AF', '\u30B1', '\u30B3', '\u30B5', '\u30B7', '\u30B9', '\u30BB', '\u30BD',
        '\u30BF', '\u30C1', '\u30C4', '\u30C6', '\u30C8', '\u30CA', '\u30CB', '\u30CC', '\u30CD',
        '\u30CE', '\u30CF', '\u30D2', '\u30D5', '\u30D8', '\u30DB', '\u30DE', '\u30DF', '\u30E0',
        '\u30E1', '\u30E2', '\u30E4', '\u30E6', '\u30E8', '\u30E9', '\u30EA', '\u30EB', '\u30EC',
        '\u30ED', '\u30EF', '\u30F3', '\u3099', '\u309A',
    )

    private val KANA_COMBINE_VOICED = byteArrayOf(
        78, 0, 0, 0, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 0,
        1, 0, 1, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 8, 8, 8, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1,
    )

    private val KANA_COMBINE_HALF_VOICED = byteArrayOf(
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2, 0, 0, 2, 0, 0, 2,
        0, 0, 2, 0, 0, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    )

    override fun filter(input: String): FilteredText {
        if (input.isEmpty()) return FilteredText("")
        val offsets = OffsetCorrectionBuilder()
        val out = StringBuilder(input.length)
        var prevChar = -1
        var inputOff = 0

        for (i in input.indices) {
            val ch = input[i].code
            inputOff++

            if ((ch == 0xFF9E || ch == 0xFF9F) && prevChar in 0x30A6..0x30FD) {
                val diff = (if (ch == 0xFF9F) KANA_COMBINE_HALF_VOICED else KANA_COMBINE_VOICED)[prevChar - 0x30A6].toInt()
                if (diff != 0) {
                    val combined = Char(prevChar + diff)
                    prevChar = -1
                    val prevDiff = offsets.lastCumulativeDiff()
                    offsets.addOffCorrectMap(inputOff - 1 - prevDiff, prevDiff + 1)
                    out.append(combined)
                    continue
                }
            }

            if (prevChar != -1) {
                out.append(Char(prevChar))
            }

            prevChar = when (ch) {
                in 0xFF01..0xFF5E -> ch - 0xFEE0
                in 0xFF65..0xFF9F -> KANA_NORM[ch - 0xFF65].code
                else -> ch
            }
        }

        if (prevChar != -1) {
            out.append(Char(prevChar))
        }
        return offsets.build(out.toString())
    }
}

/**
 * Forms overlapping character bigrams over adjacent CJK tokens while passing non-CJK tokens through
 * unchanged, matching Apache Lucene's `CJKBigramFilter`.
 */
public class CJKBigramFilter(
    private val flags: Int = HAN or HIRAGANA or KATAKANA or HANGUL,
    private val outputUnigrams: Boolean = false,
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size)
        val buffer = ArrayList<Int>(16)
        val startOffsets = ArrayList<Int>(16)
        val endOffsets = ArrayList<Int>(16)
        var index = 0
        var lastEndOffset = 0
        var prevInputPos = -1
        var nextOutPos = 0

        fun flushBigramsAndUnigram(emitLoneUnigram: Boolean) {
            if (outputUnigrams) {
                while (index < buffer.size) {
                    val c1 = cpToString(buffer[index])
                    val pos = nextOutPos++
                    out.add(Token(c1, pos, startOffsets[index], endOffsets[index]))
                    if (index + 1 < buffer.size) {
                        val bigram = cpToString(buffer[index]) + cpToString(buffer[index + 1])
                        // Bigram sits at the same position as the unigram it begins at (posInc = 0).
                        out.add(Token(bigram, pos, startOffsets[index], endOffsets[index + 1]))
                    }
                    index++
                }
            } else {
                while (buffer.size - index > 1) {
                    val bigram = cpToString(buffer[index]) + cpToString(buffer[index + 1])
                    out.add(Token(bigram, nextOutPos++, startOffsets[index], endOffsets[index + 1]))
                    index++
                }
                if (emitLoneUnigram && buffer.size == 1 && index == 0) {
                    out.add(Token(cpToString(buffer[0]), nextOutPos++, startOffsets[0], endOffsets[0]))
                    index++
                }
            }
            buffer.clear()
            startOffsets.clear()
            endOffsets.clear()
            index = 0
        }

        for (token in tokens) {
            val posDelta = if (prevInputPos < 0) token.position + 1 else (token.position - prevInputPos).coerceAtLeast(1)
            prevInputPos = token.position
            val scriptFlag = classifyCjkScript(token.term)
            if (scriptFlag != 0 && (flags and scriptFlag) != 0) {
                if (token.startOffset != lastEndOffset && buffer.isNotEmpty()) {
                    flushBigramsAndUnigram(emitLoneUnigram = true)
                    nextOutPos += posDelta - 1
                } else if (buffer.isEmpty()) {
                    nextOutPos += posDelta - 1
                }
                val term = token.term
                val len = term.length
                val start = token.startOffset
                val end = token.endOffset
                lastEndOffset = end
                if (end - start != len) {
                    var i = 0
                    while (i < len) {
                        val cp = codePointAt(term, i)
                        buffer.add(cp)
                        startOffsets.add(start)
                        endOffsets.add(end)
                        i += charCount(cp)
                    }
                } else {
                    var i = 0
                    var curStart = start
                    while (i < len) {
                        val cp = codePointAt(term, i)
                        val cpLen = charCount(cp)
                        buffer.add(cp)
                        startOffsets.add(curStart)
                        curStart += cpLen
                        endOffsets.add(curStart)
                        i += cpLen
                    }
                }
            } else {
                if (buffer.isNotEmpty()) {
                    flushBigramsAndUnigram(emitLoneUnigram = true)
                }
                val outPos = nextOutPos + (posDelta - 1)
                out.add(token.copy(position = outPos))
                nextOutPos = outPos + 1
            }
        }
        if (buffer.isNotEmpty()) {
            flushBigramsAndUnigram(emitLoneUnigram = true)
        }
        return out
    }

    private fun cpToString(cp: Int): String = if (cp < 0x10000) {
        cp.toChar().toString()
    } else {
        val u = cp - 0x10000
        charArrayOf(((u ushr 10) + 0xD800).toChar(), ((u and 0x3FF) + 0xDC00).toChar()).concatToString()
    }

    private fun classifyCjkScript(term: String): Int {
        if (term.isEmpty()) return 0
        var hasHan = false
        var hasHiragana = false
        var hasKatakana = false
        var hasHangul = false
        var i = 0
        while (i < term.length) {
            val cp = codePointAt(term, i)
            i += charCount(cp)
            when {
                isHanCp(cp) -> hasHan = true
                isHiraganaCp(cp) -> hasHiragana = true
                isKatakanaCp(cp) -> hasKatakana = true
                isHangulCp(cp) -> hasHangul = true
                else -> return 0
            }
        }
        val scriptCount = (if (hasHan) 1 else 0) +
            (if (hasHiragana) 1 else 0) +
            (if (hasKatakana) 1 else 0) +
            (if (hasHangul) 1 else 0)
        return when {
            scriptCount != 1 -> 0
            hasHan -> HAN
            hasHiragana -> HIRAGANA
            hasKatakana -> KATAKANA
            hasHangul -> HANGUL
            else -> 0
        }
    }

    private fun isHanCp(cp: Int): Boolean =
        cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0xF900..0xFAFF ||
            cp in 0x20000..0x2A6DF || cp in 0x2A700..0x2CEAF || cp in 0x2CEB0..0x2EBEF ||
            cp in 0x2F800..0x2FA1F || cp in 0x30000..0x3134F

    private fun isHiraganaCp(cp: Int): Boolean =
        cp in 0x3041..0x3096 || cp in 0x309D..0x309F || cp == 0x1B001 || cp in 0x1B100..0x1B11E

    private fun isKatakanaCp(cp: Int): Boolean =
        cp in 0x30A1..0x30FA || cp in 0x30FC..0x30FF || cp in 0x31F0..0x31FF ||
            cp in 0xFF66..0xFF9D || cp in 0x3031..0x3035 || cp == 0x309B || cp == 0x309C ||
            cp == 0x1B000

    private fun isHangulCp(cp: Int): Boolean =
        cp in 0xAC00..0xD7A3 || cp in 0x1100..0x11FF || cp in 0x3131..0x318E ||
            cp in 0xA960..0xA97C || cp in 0xD7B0..0xD7FB

    public companion object {
        /** Bigram flag for Han ideographs. */
        public const val HAN: Int = 1

        /** Bigram flag for Hiragana. */
        public const val HIRAGANA: Int = 2

        /** Bigram flag for Katakana. */
        public const val KATAKANA: Int = 4

        /** Bigram flag for Hangul. */
        public const val HANGUL: Int = 8
    }
}

/**
 * CJK [Analyzer]: [Uax29StandardTokenizer] -> [CJKWidthFilter] -> [LowerCaseFilter] ->
 * [CJKBigramFilter] -> [StopFilter], matching Apache Lucene's `CJKAnalyzer`.
 */
public class CJKAnalyzer(
    private val stopWords: Set<String> = CJKStopWords,
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        CJKWidthFilter,
        LowerCaseFilter,
        CJKBigramFilter(),
        StopFilter(stopWords),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [CJKAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = CJKStopWords
    }
}
