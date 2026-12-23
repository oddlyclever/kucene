package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.charCount
import com.oddlyclever.kucene.codePointAt
import com.oddlyclever.kucene.isLetterCodePoint
import com.oddlyclever.kucene.lowercaseLikeLucene

/**
 * Unicode UAX#29 word-boundary [Analyzer] matching Apache Lucene's `StandardTokenizer` in pure
 * Kotlin Multiplatform.
 *
 * Unlike Kucene's minimal core tokenizer, this preserves apostrophe contractions and possessives
 * (`don't`, `dog's`), decimal and grouped numbers (`3.14`, `1,000.50`, `192.0.2.1`), and
 * underscored identifiers (`http_v2`, `snake_case_123`), while segmenting CJK Unified Ideographs
 * and Hiragana as individual tokens, Katakana and Hangul runs as whole tokens, Southeast Asian
 * complex-context scripts as runs, and Unicode emoji sequences cleanly.
 *
 * Tokens whose UTF-16 length exceeds [maxTokenLength] are omitted without incrementing token
 * positions, matching Lucene's `StandardTokenizer.setMaxTokenLength`.
 */
public class Uax29StandardTokenizer(
    public val maxTokenLength: Int = DEFAULT_MAX_TOKEN_LENGTH,
) : Analyzer {
    init {
        require(maxTokenLength >= 1) { "maxTokenLength must be >= 1, got $maxTokenLength" }
    }

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val tokens = ArrayList<Token>()
        var pos = 0
        var tokenPosition = 0
        val n = text.length

        while (pos < n) {
            val matchEnd = scanNextMatch(text, pos)
            if (matchEnd > pos) {
                val utf16Len = matchEnd - pos
                if (utf16Len <= maxTokenLength) {
                    tokens.add(
                        Token(
                            term = text.substring(pos, matchEnd),
                            position = tokenPosition,
                            startOffset = pos,
                            endOffset = matchEnd,
                        ),
                    )
                }
                // Match Lucene StandardTokenizer: tokens longer than maxTokenLength leave no token but still consume text.
                if (utf16Len <= maxTokenLength) {
                    tokenPosition++
                }
                pos = matchEnd
            } else {
                val cp = codePointAt(text, pos)
                pos += charCount(cp)
            }
        }
        return tokens
    }

    internal fun scanNextMatch(text: String, start: Int): Int {
        val emojiEnd = matchEmojiSequence(text, start)

        val cp = codePointAt(text, start)
        val kind = classify(cp)

        val otherEnd = when {
            kind == Kind.ComplexContext -> {
                var p = consumeWithExtFmtZwj(text, start)
                while (p < text.length) {
                    val nextCp = codePointAt(text, p)
                    if (classify(nextCp) != Kind.ComplexContext) break
                    p = consumeWithExtFmtZwj(text, p)
                }
                p
            }
            kind == Kind.Han || kind == Kind.Hiragana -> consumeWithExtFmtZwj(text, start)
            else -> matchWordOrNumeric(text, start)
        }

        // Match JFlex longest-match semantics (ties favor Emoji, matching rule order in StandardTokenizerImpl.jflex).
        return if (emojiEnd > start && emojiEnd >= otherEnd) emojiEnd else otherEnd
    }

    internal fun scanNextTypedMatch(text: String, start: Int): Long {
        val emojiEnd = matchEmojiSequence(text, start)

        val cp = codePointAt(text, start)
        val kind = classify(cp)

        val otherEnd = when {
            kind == Kind.ComplexContext -> {
                var p = consumeWithExtFmtZwj(text, start)
                while (p < text.length) {
                    val nextCp = codePointAt(text, p)
                    if (classify(nextCp) != Kind.ComplexContext) break
                    p = consumeWithExtFmtZwj(text, p)
                }
                p
            }
            kind == Kind.Han || kind == Kind.Hiragana -> consumeWithExtFmtZwj(text, start)
            else -> matchWordOrNumeric(text, start)
        }

        if (emojiEnd > start && emojiEnd >= otherEnd) {
            return (emojiEnd.toLong() shl 32) or StandardTokenizer.EMOJI.toLong()
        }
        if (otherEnd <= start) return 0L

        val tokenType = when (kind) {
            Kind.ComplexContext -> StandardTokenizer.SOUTHEAST_ASIAN
            Kind.Han -> StandardTokenizer.IDEOGRAPHIC
            Kind.Hiragana -> StandardTokenizer.HIRAGANA
            else -> classifyWordOrNumericType(text, start, otherEnd)
        }
        return (otherEnd.toLong() shl 32) or tokenType.toLong()
    }

    private fun classifyWordOrNumericType(text: String, start: Int, end: Int): Int {
        var allHangul = true
        var allKatakana = true
        var hasNumeric = false
        var hasAlphaOrKatakanaOrHebrew = false
        var hasNonNumericMid = false
        var p = start
        while (p < end) {
            val cp = codePointAt(text, p)
            if (!isExtFmtZwj(cp)) {
                val k = classify(cp)
                if (k != Kind.Hangul) allHangul = false
                if (k != Kind.Katakana) allKatakana = false
                when (k) {
                    Kind.Numeric -> hasNumeric = true
                    Kind.AHLetter, Kind.HebrewLetter, Kind.Hangul, Kind.Katakana,
                    Kind.Han, Kind.Hiragana, Kind.ComplexContext,
                    -> hasAlphaOrKatakanaOrHebrew = true
                    Kind.MidLetter, Kind.DoubleQuote -> hasNonNumericMid = true
                    Kind.ExtendNumLet, Kind.MidNum, Kind.MidNumLet, Kind.SingleQuote, Kind.Other -> {}
                }
            }
            p += charCount(cp)
        }
        return when {
            allHangul -> StandardTokenizer.HANGUL
            allKatakana -> StandardTokenizer.KATAKANA
            hasNumeric && !hasAlphaOrKatakanaOrHebrew && !hasNonNumericMid -> StandardTokenizer.NUM
            else -> StandardTokenizer.ALPHANUM
        }
    }

    private fun matchWordOrNumeric(text: String, start: Int): Int {
        val n = text.length
        var p = start
        while (p < n && classify(codePointAt(text, p)) == Kind.ExtendNumLet) {
            p = consumeWithExtFmtZwj(text, p)
        }

        val firstSegmentEnd = matchKatakanaOrAlphanum(text, p)
        if (firstSegmentEnd == p) return start
        p = firstSegmentEnd

        while (p < n) {
            var afterExt = p
            while (afterExt < n && classify(codePointAt(text, afterExt)) == Kind.ExtendNumLet) {
                afterExt = consumeWithExtFmtZwj(text, afterExt)
            }
            if (afterExt == p) break
            p = afterExt
            val nextSegmentEnd = matchKatakanaOrAlphanum(text, p)
            if (nextSegmentEnd > p) {
                p = nextSegmentEnd
            } else {
                break
            }
        }
        return p
    }

    private fun matchKatakanaOrAlphanum(text: String, start: Int): Int {
        val n = text.length
        if (start >= n) return start
        val kind = classify(codePointAt(text, start))
        return if (kind == Kind.Katakana) {
            var p = consumeWithExtFmtZwj(text, start)
            while (p < n) {
                val save = p
                while (p < n && classify(codePointAt(text, p)) == Kind.ExtendNumLet) {
                    p = consumeWithExtFmtZwj(text, p)
                }
                if (p < n && classify(codePointAt(text, p)) == Kind.Katakana) {
                    p = consumeWithExtFmtZwj(text, p)
                } else {
                    p = save
                    break
                }
            }
            p
        } else {
            matchAlphanumSeq(text, start)
        }
    }

    private fun matchAlphanumSeq(text: String, start: Int): Int {
        val n = text.length
        var p = start
        var matched = false
        while (p < n) {
            val kind = classify(codePointAt(text, p))
            when (kind) {
                Kind.HebrewLetter -> {
                    matched = true
                    val afterCore = consumeWithExtFmtZwj(text, p)
                    if (afterCore < n) {
                        val nextKind = classify(codePointAt(text, afterCore))
                        if (nextKind == Kind.SingleQuote) {
                            val afterSq = consumeWithExtFmtZwj(text, afterCore)
                            p = afterSq
                            continue
                        }
                        if (nextKind == Kind.DoubleQuote) {
                            val afterDq = consumeWithExtFmtZwj(text, afterCore)
                            if (afterDq < n && classify(codePointAt(text, afterDq)) == Kind.HebrewLetter) {
                                p = consumeWithExtFmtZwj(text, afterDq)
                                continue
                            }
                        }
                        if (isAHMid(nextKind)) {
                            val afterMid = consumeWithExtFmtZwj(text, afterCore)
                            if (afterMid < n && isAHCore(classify(codePointAt(text, afterMid)))) {
                                p = afterMid
                                continue
                            }
                        }
                    }
                    p = afterCore
                }
                Kind.AHLetter, Kind.Hangul -> {
                    matched = true
                    val afterCore = consumeWithExtFmtZwj(text, p)
                    if (afterCore < n) {
                        val nextKind = classify(codePointAt(text, afterCore))
                        if (isAHMid(nextKind)) {
                            val afterMid = consumeWithExtFmtZwj(text, afterCore)
                            if (afterMid < n && isAHCore(classify(codePointAt(text, afterMid)))) {
                                p = afterMid
                                continue
                            }
                        }
                    }
                    p = afterCore
                }
                Kind.Numeric -> {
                    matched = true
                    val afterCore = consumeWithExtFmtZwj(text, p)
                    if (afterCore < n) {
                        val nextKind = classify(codePointAt(text, afterCore))
                        if (nextKind == Kind.MidNum || nextKind == Kind.MidNumLet || nextKind == Kind.SingleQuote) {
                            val afterMid = consumeWithExtFmtZwj(text, afterCore)
                            if (afterMid < n && classify(codePointAt(text, afterMid)) == Kind.Numeric) {
                                p = afterMid
                                continue
                            }
                        }
                    }
                    p = afterCore
                }
                Kind.ExtendNumLet -> {
                    if (!matched) break
                    var afterExt = afterCoreExtendNumLet(text, p)
                    if (afterExt < n && isAlphanumInnerNext(classify(codePointAt(text, afterExt)))) {
                        // ExtendNumLet joins AHLetter/Numeric within AlphanumSeq; Katakana/trailing is handled by caller.
                        p = afterExt
                    } else {
                        break
                    }
                }
                else -> break
            }
        }
        return if (matched) p else start
    }

    private fun afterCoreExtendNumLet(text: String, start: Int): Int {
        var p = start
        while (p < text.length && classify(codePointAt(text, p)) == Kind.ExtendNumLet) {
            p = consumeWithExtFmtZwj(text, p)
        }
        return p
    }

    private fun isAHCore(kind: Kind): Boolean =
        kind == Kind.AHLetter || kind == Kind.Hangul || kind == Kind.HebrewLetter

    private fun isAHMid(kind: Kind): Boolean =
        kind == Kind.MidLetter || kind == Kind.MidNumLet || kind == Kind.SingleQuote

    private fun isAlphanumInnerNext(kind: Kind): Boolean =
        isAHCore(kind) || kind == Kind.Numeric

    private fun matchEmojiSequence(text: String, start: Int): Int {
        val n = text.length
        if (start >= n) return start
        val cp = codePointAt(text, start)

        // 1. KeyCap: [0-9#*] ExtFmtZwjSansPresSel* U+FE0F? U+20E3 ExtFmtZwjSansPresSel*
        if (cp in '0'.code..'9'.code || cp == '#'.code || cp == '*'.code) {
            var p = start + 1
            var sawPres = false
            var keycapPos = -1
            while (p < n) {
                val nextCp = codePointAt(text, p)
                when {
                    nextCp == 0x20E3 -> {
                        keycapPos = p
                        break
                    }
                    nextCp == 0xFE0F && !sawPres -> {
                        sawPres = true
                        p++
                    }
                    nextCp != 0xFE0E && nextCp != 0xFE0F && isExtFmtZwj(nextCp) -> {
                        p += charCount(nextCp)
                    }
                    else -> break
                }
            }
            if (keycapPos >= 0) {
                return consumeExtFmtZwjSansPresSel(text, keycapPos + 1)
            }
        }

        // 2. Regional indicator pair (flags)
        if (isRegionalIndicator(cp)) {
            val afterFirst = consumeWithExtFmtZwj(text, start)
            if (afterFirst < n && isRegionalIndicator(codePointAt(text, afterFirst))) {
                return consumeWithExtFmtZwj(text, afterFirst)
            }
            return start
        }

        // 3. Emoji base / modifier / ZWJ sequence (allows optional leading ZWJ* before base element)
        var elem = consumeSingleEmojiElement(text, start)
        if (elem.end == start) return start
        var p = elem.end
        var lastWasChar = elem.isEmojiChar

        while (p < n) {
            var zwjPos = p
            while (zwjPos < n && isEmojiTrailingExtendSansZwj(codePointAt(text, zwjPos))) {
                zwjPos += charCount(codePointAt(text, zwjPos))
            }
            if (zwjPos < n && codePointAt(text, zwjPos) == 0x200D) {
                val nextElem = consumeSingleEmojiElement(text, zwjPos + 1)
                if (nextElem.end > zwjPos + 1) {
                    p = nextElem.end
                    lastWasChar = nextElem.isEmojiChar
                    continue
                }
            }
            break
        }
        // Finish trailing ExtFmtZwjSansPresSel on the last element (only EmojiCharEx allows trailing U+FE0F)
        if (p > start && text[p - 1].code != 0xFE0F) {
            p = consumeExtFmtZwjSansPresSel(text, p)
            if (lastWasChar && p < n && codePointAt(text, p) == 0xFE0F) p++
        }
        return p
    }

    private data class EmojiElemResult(val end: Int, val isEmojiChar: Boolean)

    private fun consumeSingleEmojiElement(text: String, start: Int): EmojiElemResult {
        val n = text.length
        var base = start
        while (base < n && codePointAt(text, base) == 0x200D) {
            base++
        }
        if (base < n) {
            val cp = codePointAt(text, base)
            if (isEmojiChar(cp)) {
                var p = base + charCount(cp)
                while (p < n && isEmojiTrailingExtendSansZwj(codePointAt(text, p))) {
                    p += charCount(codePointAt(text, p))
                }
                if (p < n && codePointAt(text, p) == 0xFE0F) p++
                return EmojiElemResult(p, isEmojiChar = true)
            }
        }
        // Bare Emoji_ModifierEx without leading ZWJ* (matches JFlex line 75)
        if (start < n && isEmojiModifier(codePointAt(text, start))) {
            var p = start + charCount(codePointAt(text, start))
            while (p < n && isEmojiTrailingExtendSansZwj(codePointAt(text, p))) {
                p += charCount(codePointAt(text, p))
            }
            return EmojiElemResult(p, isEmojiChar = false)
        }
        return EmojiElemResult(start, isEmojiChar = false)
    }

    private fun isEmojiTrailingExtendSansZwj(cp: Int): Boolean =
        cp != 0x200D && cp != 0xFE0E && cp != 0xFE0F && isExtFmtZwj(cp)

    private fun consumeWithExtFmtZwj(text: String, charPos: Int): Int {
        var p = charPos + charCount(codePointAt(text, charPos))
        while (p < text.length && isExtFmtZwj(codePointAt(text, p))) {
            p += charCount(codePointAt(text, p))
        }
        return p
    }

    private fun consumeExtFmtZwjSansPresSel(text: String, start: Int): Int {
        var p = start
        while (p < text.length) {
            val cp = codePointAt(text, p)
            if (cp == 0xFE0E || cp == 0xFE0F || !isExtFmtZwj(cp)) break
            p += charCount(cp)
        }
        return p
    }

    private enum class Kind {
        Han,
        Hiragana,
        Katakana,
        Hangul,
        HebrewLetter,
        ComplexContext,
        AHLetter,
        Numeric,
        MidLetter,
        MidNum,
        MidNumLet,
        SingleQuote,
        DoubleQuote,
        ExtendNumLet,
        Other,
    }

    private fun classify(cp: Int): Kind = when {
        isComplexContext(cp) -> Kind.ComplexContext
        isHan(cp) -> Kind.Han
        isHiragana(cp) -> Kind.Hiragana
        isKatakana(cp) -> Kind.Katakana
        isHangul(cp) -> Kind.Hangul
        isHebrewLetter(cp) -> Kind.HebrewLetter
        cp == '\''.code -> Kind.SingleQuote
        cp == '"'.code -> Kind.DoubleQuote
        isExtendNumLet(cp) -> Kind.ExtendNumLet
        isMidNumLet(cp) -> Kind.MidNumLet
        isMidLetter(cp) -> Kind.MidLetter
        isMidNum(cp) -> Kind.MidNum
        isNumeric(cp) -> Kind.Numeric
        isLetterCodePoint(cp) -> Kind.AHLetter
        else -> Kind.Other
    }

    private fun isExtFmtZwj(cp: Int): Boolean {
        if (cp == 0x200B) return false // U+200B ZERO WIDTH SPACE has Word_Break=Other, not Format
        if (cp == 0x200D || cp == 0xFE0E || cp == 0xFE0F) return true
        // Halfwidth Katakana voiced/semi-voiced sound marks carry Other_Grapheme_Extend (Word_Break=Extend)
        if (cp == 0xFF9E || cp == 0xFF9F) return true
        if (cp in 0x1F3FB..0x1F3FF) return true // Emoji modifiers have Word_Break=Extend
        if (cp in 0xE0020..0xE007F || cp in 0xE0100..0xE01EF) return true
        if (cp < 0x10000) {
            val cat = cp.toChar().category
            return cat == CharCategory.NON_SPACING_MARK ||
                cat == CharCategory.COMBINING_SPACING_MARK ||
                cat == CharCategory.ENCLOSING_MARK ||
                cat == CharCategory.FORMAT
        }
        return false
    }

    private fun isNumeric(cp: Int): Boolean =
        (cp in '0'.code..'9'.code) ||
            (cp < 0x10000 && cp.toChar().category == CharCategory.DECIMAL_DIGIT_NUMBER) ||
            (cp in 0x1D7CE..0x1D7FF) // mathematical bold/monospace digits

    private fun isMidLetter(cp: Int): Boolean =
        cp == ':'.code || cp == 0x00B7 || cp == 0x0387 || cp == 0x055F || cp == 0x05F4 ||
            cp == 0x2027 || cp == 0xFE13 || cp == 0xFE55 || cp == 0xFF1A

    private fun isMidNum(cp: Int): Boolean =
        cp == ','.code || cp == ';'.code || cp == 0x037E || cp == 0x0589 || cp == 0x060C ||
            cp == 0x060D || cp == 0x066C || cp == 0x07F8 || cp == 0x2044 || cp == 0xFE10 ||
            cp == 0xFE14 || cp == 0xFE50 || cp == 0xFE54 || cp == 0xFF0C || cp == 0xFF1B

    private fun isMidNumLet(cp: Int): Boolean =
        cp == '.'.code || cp == 0x2018 || cp == 0x2019 || cp == 0x2024 || cp == 0xFE52 ||
            cp == 0xFF07 || cp == 0xFF0E

    private fun isExtendNumLet(cp: Int): Boolean =
        cp == '_'.code || cp == 0x203F || cp == 0x2040 || cp == 0x2054 ||
            cp == 0xFE33 || cp == 0xFE34 || cp in 0xFE4D..0xFE4F || cp == 0xFF3F

    private fun isHebrewLetter(cp: Int): Boolean =
        cp in 0x05D0..0x05EA || cp in 0x05EF..0x05F2 || cp in 0xFB1D..0xFB4F

    private fun isHangul(cp: Int): Boolean =
        cp in 0xAC00..0xD7A3 || cp in 0x1100..0x11FF || cp in 0x3131..0x318E ||
            cp in 0xA960..0xA97C || cp in 0xD7B0..0xD7FB

    private fun isHiragana(cp: Int): Boolean =
        cp in 0x3041..0x3096 || cp in 0x309D..0x309F || cp == 0x1B001 || cp in 0x1B100..0x1B11E

    private fun isKatakana(cp: Int): Boolean =
        cp in 0x30A1..0x30FA || cp in 0x30FC..0x30FF || cp in 0x31F0..0x31FF ||
            cp in 0xFF66..0xFF9D || cp in 0x3031..0x3035 || cp == 0x309B || cp == 0x309C ||
            cp == 0x1B000

    private fun isHan(cp: Int): Boolean =
        cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0xF900..0xFAFF ||
            cp in 0x20000..0x2A6DF || cp in 0x2A700..0x2CEAF || cp in 0x2CEB0..0x2EBEF ||
            cp in 0x2F800..0x2FA1F || cp in 0x30000..0x3134F

    private fun isComplexContext(cp: Int): Boolean =
        cp in 0x0E01..0x0E3A || cp in 0x0E40..0x0E4E || // Thai
            cp in 0x0E81..0x0EDF || // Lao
            cp in 0x1000..0x109F || // Myanmar
            cp in 0x1780..0x17FF // Khmer

    private fun isRegionalIndicator(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF

    private fun isEmojiModifier(cp: Int): Boolean = cp in 0x1F3FB..0x1F3FF

    private fun isEmojiChar(cp: Int): Boolean =
        cp == 0x00A9 || cp == 0x00AE || cp == 0x2122 || cp == 0x3030 || cp == 0x303D ||
            cp in 0x203C..0x2049 ||
            cp in 0x2139..0x21AA ||
            cp in 0x231A..0x23FA ||
            cp in 0x24C2..0x27BF ||
            cp in 0x2934..0x2B55 ||
            cp == 0x3297 || cp == 0x3299 ||
            cp in 0x1F004..0x1F0CF ||
            (cp in 0x1F170..0x1F251 && !isRegionalIndicator(cp)) ||
            cp in 0x1F300..0x1F3FA ||
            cp in 0x1F400..0x1F6FF ||
            cp in 0x1F7E0..0x1FAFF

    public companion object : Analyzer {
        /** Default maximum UTF-16 token length (`255`), matching Apache Lucene `StandardAnalyzer.DEFAULT_MAX_TOKEN_LENGTH`. */
        public const val DEFAULT_MAX_TOKEN_LENGTH: Int = 255

        private val defaultInstance = Uax29StandardTokenizer()

        override fun tokenize(fieldName: String, text: String): List<Token> =
            defaultInstance.tokenize(fieldName, text)
    }
}

/**
 * Full Apache Lucene `StandardAnalyzer` pipeline in pure Kotlin Multiplatform:
 * [Uax29StandardTokenizer] -> [LowerCaseFilter] -> optional [StopFilter].
 */
public class UnicodeStandardAnalyzer(
    private val stopWords: Set<String> = emptySet(),
    private var maxTokenLength: Int = Uax29StandardTokenizer.DEFAULT_MAX_TOKEN_LENGTH,
) : Analyzer {
    private var chain: Analyzer = buildChain()

    private fun buildChain(): Analyzer = if (stopWords.isEmpty()) {
        AnalyzerChain(Uax29StandardTokenizer(maxTokenLength), LowerCaseFilter)
    } else {
        AnalyzerChain(Uax29StandardTokenizer(maxTokenLength), LowerCaseFilter, StopFilter(stopWords))
    }

    /** Returns the maximum allowed token length, matching Lucene's `StandardAnalyzer.getMaxTokenLength`. */
    public fun getMaxTokenLength(): Int = maxTokenLength

    /**
     * Sets the maximum allowed token length (must be `> 0`), matching Lucene's
     * `StandardAnalyzer.setMaxTokenLength`.
     */
    public fun setMaxTokenLength(length: Int) {
        require(length > 0) { "maxTokenLength must be > 0 (got $length)" }
        maxTokenLength = length
        chain = buildChain()
    }

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object : Analyzer {
        private val defaultInstance = UnicodeStandardAnalyzer()

        override fun tokenize(fieldName: String, text: String): List<Token> =
            defaultInstance.tokenize(fieldName, text)
    }
}
