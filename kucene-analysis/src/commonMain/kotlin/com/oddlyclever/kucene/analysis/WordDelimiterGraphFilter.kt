package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.codePointAt

/**
 * Iterates subwords inside a token according to ASCII/Unicode character categories and case/numeric
 * split flags, matching Apache Lucene's
 * `org.apache.lucene.analysis.miscellaneous.WordDelimiterIterator`.
 */
public class WordDelimiterIterator(
    private val charTypeTable: ByteArray = DEFAULT_WORD_DELIM_TABLE,
    private val splitOnCaseChange: Boolean,
    private val splitOnNumerics: Boolean,
    private val stemEnglishPossessive: Boolean,
) {
    /** Current string buffer being iterated. */
    public var text: String = ""
        private set

    /** Active character length within [text]. */
    public var length: Int = 0
        private set

    /** Inclusive index of the first non-delimiter character in [text]. */
    public var startBounds: Int = 0
        private set

    /** Exclusive index past the last non-delimiter character in [text]. */
    public var endBounds: Int = 0
        private set

    /** Inclusive start index of the current subword (`DONE` when exhausted). */
    public var current: Int = 0
        private set

    /** Exclusive end index of the current subword (`DONE` when exhausted). */
    public var end: Int = 0
        private set

    private var hasFinalPossessive: Boolean = false
    private var skipPossessive: Boolean = false

    /** Resets iteration over [text] and computes leading/trailing delimiter bounds. */
    public fun reset(text: String) {
        this.text = text
        this.length = text.length
        this.endBounds = text.length
        this.current = 0
        this.startBounds = 0
        this.end = 0
        this.skipPossessive = false
        this.hasFinalPossessive = false
        setBounds()
    }

    /** Resets iteration over the first [length] characters of [text]. */
    public fun setText(text: CharArray, length: Int) {
        reset(text.concatToString(0, length))
    }

    /** Advances to the next subword span and returns its exclusive [end] offset, or [DONE]. */
    public fun next(): Int {
        current = end
        if (current == DONE) return DONE

        if (skipPossessive) {
            current += 2
            skipPossessive = false
        }

        var lastType = 0
        while (current < endBounds && isSubwordDelim(charType(text[current].code).also { lastType = it })) {
            current++
        }

        if (current >= endBounds) {
            end = DONE
            return DONE
        }

        end = current + 1
        while (end < endBounds) {
            val type = charType(text[end].code)
            if (isBreak(lastType, type)) break
            lastType = type
            end++
        }

        if (end < endBounds - 1 && endsWithPossessive(end + 2)) {
            skipPossessive = true
        }
        return end
    }

    /** Returns the subword category bitmask ([ALPHA], [DIGIT], [SUBWORD_DELIM], or `0` if [DONE]). */
    public fun type(): Int {
        if (end == DONE) return 0
        return when (val type = charType(text[current].code)) {
            LOWER, UPPER -> ALPHA
            else -> type
        }
    }

    /** Returns `true` if the current subword spans the entire bounded token. */
    public fun isSingleWord(): Boolean = if (hasFinalPossessive) {
        current == startBounds && end == endBounds - 2
    } else {
        current == startBounds && end == endBounds
    }

    override fun toString(): String = if (end == DONE) {
        "DONE"
    } else {
        "${text.substring(current, end)} [$current-$end] type=0x${type().toString(16)}"
    }

    private fun isBreak(lastType: Int, type: Int): Boolean {
        if ((type and lastType) != 0) return false
        if (!splitOnCaseChange && isAlpha(lastType) && isAlpha(type)) return false
        if (isUpper(lastType) && isAlpha(type)) return false
        if (!splitOnNumerics && ((isAlpha(lastType) && isDigit(type)) || (isDigit(lastType) && isAlpha(type)))) {
            return false
        }
        return true
    }

    private fun setBounds() {
        while (startBounds < length && isSubwordDelim(charType(text[startBounds].code))) {
            startBounds++
        }
        while (endBounds > startBounds && isSubwordDelim(charType(text[endBounds - 1].code))) {
            endBounds--
        }
        if (endsWithPossessive(endBounds)) {
            hasFinalPossessive = true
        }
        current = startBounds
    }

    private fun endsWithPossessive(pos: Int): Boolean =
        stemEnglishPossessive &&
            pos > 2 &&
            text[pos - 2] == '\'' &&
            (text[pos - 1] == 's' || text[pos - 1] == 'S') &&
            isAlpha(charType(text[pos - 3].code)) &&
            (pos == endBounds || isSubwordDelim(charType(text[pos].code)))

    private fun charType(ch: Int): Int {
        if (ch < charTypeTable.size) {
            return charTypeTable[ch].toInt() and 0xFF
        }
        return getType(ch).toInt() and 0xFF
    }

    public companion object {
        internal const val LOWER: Int = 0x01
        internal const val UPPER: Int = 0x02
        internal const val DIGIT: Int = 0x04
        internal const val SUBWORD_DELIM: Int = 0x08

        /** Bitmask for alphabetic subwords. */
        public const val ALPHA: Int = 0x03

        /** Bitmask for alphanumeric subwords. */
        public const val ALPHANUM: Int = 0x07

        /** Sentinel offset returned by [next] once all subwords have been visited. */
        public const val DONE: Int = -1

        /** Default ASCII classification lookup table covering code points `0..255`. */
        public val DEFAULT_WORD_DELIM_TABLE: ByteArray = ByteArray(256) { i ->
            val ch = i.toChar()
            var code = 0
            if (ch.isLowerCase()) {
                code = code or LOWER
            } else if (ch.isUpperCase()) {
                code = code or UPPER
            } else if (ch.isDigit()) {
                code = code or DIGIT
            }
            if (code == 0) {
                code = SUBWORD_DELIM
            }
            code.toByte()
        }

        /** Computes the subword character-category bitmask for Unicode code point [ch]. */
        public fun getType(ch: Int): Byte {
            if (ch >= 0x10000) {
                return SUBWORD_DELIM.toByte()
            }
            return when (ch.toChar().category) {
                CharCategory.UPPERCASE_LETTER -> UPPER.toByte()
                CharCategory.LOWERCASE_LETTER -> LOWER.toByte()
                CharCategory.TITLECASE_LETTER,
                CharCategory.MODIFIER_LETTER,
                CharCategory.OTHER_LETTER,
                CharCategory.NON_SPACING_MARK,
                CharCategory.ENCLOSING_MARK,
                CharCategory.COMBINING_SPACING_MARK -> ALPHA.toByte()
                CharCategory.DECIMAL_DIGIT_NUMBER,
                CharCategory.LETTER_NUMBER,
                CharCategory.OTHER_NUMBER -> DIGIT.toByte()
                CharCategory.SURROGATE -> (ALPHA or DIGIT).toByte()
                else -> SUBWORD_DELIM.toByte()
            }
        }

        /** Returns `true` if category bitmask [type] represents an alphabetic character. */
        public fun isAlpha(type: Int): Boolean = (type and ALPHA) != 0

        /** Returns `true` if category bitmask [type] represents a numeric digit. */
        public fun isDigit(type: Int): Boolean = (type and DIGIT) != 0

        /** Returns `true` if category bitmask [type] represents a subword delimiter. */
        public fun isSubwordDelim(type: Int): Boolean = (type and SUBWORD_DELIM) != 0

        /** Returns `true` if category bitmask [type] represents an uppercase letter. */
        public fun isUpper(type: Int): Boolean = (type and UPPER) != 0
    }
}

/**
 * Splits words into subwords and optionally emits word/number concatenations as a token graph
 * (setting [Token.position] and [Token.positionLength]), matching Apache Lucene's
 * `WordDelimiterGraphFilter`.
 */
public class WordDelimiterGraphFilter(
    private val configurationFlags: Int = DEFAULT_CONFIGURATION_FLAGS,
    private val protectedWords: Set<String> = emptySet(),
    private val charTypeTable: ByteArray = WordDelimiterIterator.DEFAULT_WORD_DELIM_TABLE,
    private val adjustInternalOffsets: Boolean = false,
) : TokenFilter {
    init {
        val recognized = GENERATE_WORD_PARTS or
            GENERATE_NUMBER_PARTS or
            CATENATE_WORDS or
            CATENATE_NUMBERS or
            CATENATE_ALL or
            PRESERVE_ORIGINAL or
            SPLIT_ON_CASE_CHANGE or
            SPLIT_ON_NUMERICS or
            STEM_ENGLISH_POSSESSIVE or
            IGNORE_KEYWORDS
        require((configurationFlags and recognized.inv()) == 0) {
            "flags contains unrecognized flag: $configurationFlags"
        }
    }

    private data class BufferedPart(
        val term: String,
        val startPos: Int,
        var endPos: Int,
        val startPart: Int,
        val endPart: Int,
    )

    private class Concatenation {
        val buffer: StringBuilder = StringBuilder()
        var startPart: Int = 0
        var endPart: Int = 0
        var startPos: Int = 0
        var type: Int = 0
        var subwordCount: Int = 0

        fun append(text: String, start: Int, end: Int) {
            buffer.append(text, start, end)
            subwordCount++
        }

        fun isEmpty(): Boolean = buffer.isEmpty()
        fun isNotEmpty(): Boolean = buffer.isNotEmpty()

        fun clear() {
            buffer.clear()
            startPart = 0
            endPart = 0
            type = 0
            subwordCount = 0
        }
    }

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val iterator = WordDelimiterIterator(
            charTypeTable = charTypeTable,
            splitOnCaseChange = has(SPLIT_ON_CASE_CHANGE),
            splitOnNumerics = has(SPLIT_ON_NUMERICS),
            stemEnglishPossessive = has(STEM_ENGLISH_POSSESSIVE),
        )
        val out = ArrayList<Token>(tokens.size)
        var prevInPos = -1
        var lastOutPos = -1
        var accumPosInc = 0
        var lastStartOffset = 0

        for (tok in tokens) {
            val inPosInc = tok.position - prevInPos
            prevInPos = tok.position
            accumPosInc += inPosInc

            val term = tok.term
            iterator.reset(term)
            iterator.next()

            if ((iterator.current == 0 && iterator.end == term.length) || term in protectedWords) {
                val outPos = lastOutPos + accumPosInc
                lastOutPos = outPos
                accumPosInc = 0
                out.add(tok.copy(position = outPos))
                continue
            }

            if (iterator.end == WordDelimiterIterator.DONE) {
                if (!has(PRESERVE_ORIGINAL)) {
                    continue
                } else {
                    val outPos = lastOutPos + inPosInc
                    lastOutPos = outPos
                    accumPosInc = 0
                    out.add(tok.copy(position = outPos))
                    continue
                }
            }

            val savedStartOffset = tok.startOffset
            val savedEndOffset = tok.endOffset
            val adjustingOffsets = adjustInternalOffsets && (savedEndOffset - savedStartOffset == term.length)

            val parts = ArrayList<BufferedPart>()
            val concat = Concatenation()
            val concatAll = Concatenation()
            var wordPos = 0
            var lastConcatCount = 0

            fun concatenate(c: Concatenation) {
                if (c.isEmpty()) {
                    c.type = iterator.type()
                    c.startPart = iterator.current
                    c.startPos = wordPos
                }
                c.append(term, iterator.current, iterator.end)
                c.endPart = iterator.end
            }

            fun flushConcatenation(c: Concatenation) {
                if (wordPos == c.startPos) {
                    wordPos++
                }
                lastConcatCount = c.subwordCount
                if (c.subwordCount != 1 || !shouldGenerateParts(c.type)) {
                    parts.add(
                        BufferedPart(
                            term = c.buffer.toString(),
                            startPos = c.startPos,
                            endPos = wordPos,
                            startPart = c.startPart,
                            endPart = c.endPart,
                        ),
                    )
                }
                c.clear()
            }

            if (has(PRESERVE_ORIGINAL)) {
                parts.add(BufferedPart(term = term, startPos = 0, endPos = 1, startPart = 0, endPart = term.length))
            }

            if (iterator.isSingleWord()) {
                parts.add(
                    BufferedPart(
                        term = term.substring(iterator.current, iterator.end),
                        startPos = wordPos,
                        endPos = wordPos + 1,
                        startPart = iterator.current,
                        endPart = iterator.end,
                    ),
                )
                wordPos++
                iterator.next()
            } else {
                while (iterator.end != WordDelimiterIterator.DONE) {
                    val wordType = iterator.type()
                    if (concat.isNotEmpty() && (concat.type and wordType) == 0) {
                        flushConcatenation(concat)
                    }
                    if (shouldConcatenate(wordType)) {
                        concatenate(concat)
                    }
                    if (has(CATENATE_ALL)) {
                        concatenate(concatAll)
                    }
                    if (shouldGenerateParts(wordType)) {
                        parts.add(
                            BufferedPart(
                                term = term.substring(iterator.current, iterator.end),
                                startPos = wordPos,
                                endPos = wordPos + 1,
                                startPart = iterator.current,
                                endPart = iterator.end,
                            ),
                        )
                        wordPos++
                    }
                    iterator.next()
                }
                if (concat.isNotEmpty()) {
                    flushConcatenation(concat)
                }
                if (concatAll.isNotEmpty()) {
                    if (concatAll.subwordCount > lastConcatCount) {
                        if (wordPos == concatAll.startPos) {
                            wordPos++
                        }
                        parts.add(
                            BufferedPart(
                                term = concatAll.buffer.toString(),
                                startPos = concatAll.startPos,
                                endPos = wordPos,
                                startPart = concatAll.startPart,
                                endPart = concatAll.endPart,
                            ),
                        )
                    }
                    concatAll.clear()
                }
            }

            if (has(PRESERVE_ORIGINAL)) {
                if (wordPos == 0) wordPos++
                parts[0].endPos = wordPos
            }

            val sortStart = if (has(PRESERVE_ORIGINAL)) 1 else 0
            if (parts.size > sortStart + 1) {
                val tail = parts.subList(sortStart, parts.size)
                tail.sortWith { a, b ->
                    val cmp = a.startPart.compareTo(b.startPart)
                    if (cmp != 0) cmp else b.endPart.compareTo(a.endPart)
                }
            }

            wordPos = 0
            for (part in parts) {
                val startOffset = if (!adjustingOffsets) savedStartOffset else savedStartOffset + part.startPart
                val endOffset = if (!adjustingOffsets) savedEndOffset else savedStartOffset + part.endPart
                val clampedStart = maxOf(startOffset, lastStartOffset)
                val clampedEnd = maxOf(endOffset, lastStartOffset)
                lastStartOffset = clampedStart

                val posInc = accumPosInc + part.startPos - wordPos
                val outPos = lastOutPos + posInc
                lastOutPos = outPos
                accumPosInc = 0
                wordPos = part.startPos

                out.add(
                    Token(
                        term = part.term,
                        position = outPos,
                        startOffset = clampedStart,
                        endOffset = clampedEnd,
                        positionLength = part.endPos - part.startPos,
                    ),
                )
            }
        }
        return out
    }

    private fun shouldConcatenate(wordType: Int): Boolean =
        (has(CATENATE_WORDS) && WordDelimiterIterator.isAlpha(wordType)) ||
            (has(CATENATE_NUMBERS) && WordDelimiterIterator.isDigit(wordType))

    private fun shouldGenerateParts(wordType: Int): Boolean =
        (has(GENERATE_WORD_PARTS) && WordDelimiterIterator.isAlpha(wordType)) ||
            (has(GENERATE_NUMBER_PARTS) && WordDelimiterIterator.isDigit(wordType))

    private fun has(flag: Int): Boolean = (configurationFlags and flag) != 0

    public companion object {
        /** Causes lowercase -> uppercase/number parts to be generated: `"PowerShot"` => `"Power"`, `"Shot"`. */
        public const val GENERATE_WORD_PARTS: Int = 1

        /** Causes number subwords to be generated: `"500-42"` => `"500"`, `"42"`. */
        public const val GENERATE_NUMBER_PARTS: Int = 2

        /** Causes maximum runs of word parts to be catenated: `"wi-fi"` => `"wifi"`. */
        public const val CATENATE_WORDS: Int = 4

        /** Causes maximum runs of number parts to be catenated: `"500-42"` => `"50042"`. */
        public const val CATENATE_NUMBERS: Int = 8

        /** Causes all subword parts to be catenated: `"wi-fi-4000"` => `"wifi4000"`. */
        public const val CATENATE_ALL: Int = 16

        /** Preserves original words in addition to subwords: `"500-42"` => `"500-42"`, `"500"`, `"42"`. */
        public const val PRESERVE_ORIGINAL: Int = 32

        /** Causes lowercase -> uppercase transition to start a new subword. */
        public const val SPLIT_ON_CASE_CHANGE: Int = 64

        /** Causes letter <-> numeric transitions to start a new subword. */
        public const val SPLIT_ON_NUMERICS: Int = 128

        /** Causes trailing `'s` to be stripped from subwords. */
        public const val STEM_ENGLISH_POSSESSIVE: Int = 256

        /** Bitmask bit matching Lucene's `IGNORE_KEYWORDS` configuration flag. */
        public const val IGNORE_KEYWORDS: Int = 512

        /** Default configuration flags matching standard subword splitting. */
        public const val DEFAULT_CONFIGURATION_FLAGS: Int =
            GENERATE_WORD_PARTS or
                GENERATE_NUMBER_PARTS or
                SPLIT_ON_CASE_CHANGE or
                SPLIT_ON_NUMERICS or
                STEM_ENGLISH_POSSESSIVE

        /**
         * Returns a pipe-delimited string representation of [flags], matching Apache Lucene's
         * `WordDelimiterGraphFilter.flagsToString(int)`.
         */
        public fun flagsToString(flags: Int): String {
            val b = StringBuilder()
            fun appendFlag(flag: Int, label: String) {
                if ((flags and flag) != 0) {
                    if (b.isNotEmpty()) b.append(" | ")
                    b.append(label)
                }
            }
            appendFlag(GENERATE_WORD_PARTS, "GENERATE_WORD_PARTS")
            appendFlag(GENERATE_NUMBER_PARTS, "GENERATE_NUMBER_PARTS")
            appendFlag(CATENATE_WORDS, "CATENATE_WORDS")
            appendFlag(CATENATE_NUMBERS, "CATENATE_NUMBERS")
            appendFlag(CATENATE_ALL, "CATENATE_ALL")
            appendFlag(PRESERVE_ORIGINAL, "PRESERVE_ORIGINAL")
            appendFlag(SPLIT_ON_CASE_CHANGE, "SPLIT_ON_CASE_CHANGE")
            appendFlag(SPLIT_ON_NUMERICS, "SPLIT_ON_NUMERICS")
            appendFlag(STEM_ENGLISH_POSSESSIVE, "STEM_ENGLISH_POSSESSIVE")
            return b.toString()
        }
    }
}


/**
 * Legacy non-graph subword splitting and catenation filter, matching Apache Lucene's
 * `org.apache.lucene.analysis.miscellaneous.WordDelimiterFilter`. Prefer [WordDelimiterGraphFilter]
 * for new pipelines where accurate phrase-graph `positionLength` is required.
 */
public class WordDelimiterFilter(
    public val configurationFlags: Int = DEFAULT_CONFIGURATION_FLAGS,
    public val protectedWords: Set<String> = emptySet(),
    private val charTypeTable: ByteArray = WordDelimiterIterator.DEFAULT_WORD_DELIM_TABLE,
) : TokenFilter {
    private class Concatenation {
        val buffer = StringBuilder()
        var startOffset = 0
        var endOffset = 0
        var type = 0
        var subwordCount = 0

        fun append(text: String, start: Int, end: Int) {
            buffer.append(text, start, end)
            subwordCount++
        }

        fun isEmpty(): Boolean = buffer.isEmpty()

        fun clear() {
            buffer.clear()
            startOffset = 0
            endOffset = 0
            type = 0
            subwordCount = 0
        }
    }

    private data class QueuedToken(
        val token: Token,
        val posInc: Int,
        val keyword: Boolean,
    )

    override fun filter(tokens: List<Token>): List<Token> =
        filterAttributed(tokens.map { AttributedToken(it) }).map { it.token }

    /** Filters [tokens], respecting `keyword = true` when [IGNORE_KEYWORDS] is enabled. */
    public fun filterAttributed(tokens: List<AttributedToken>): List<AttributedToken> {
        if (tokens.isEmpty()) return emptyList()
        val iterator = WordDelimiterIterator(
            charTypeTable = charTypeTable,
            splitOnCaseChange = has(SPLIT_ON_CASE_CHANGE),
            splitOnNumerics = has(SPLIT_ON_NUMERICS),
            stemEnglishPossessive = has(STEM_ENGLISH_POSSESSIVE),
        )
        val out = ArrayList<AttributedToken>(tokens.size)
        var prevInPos = -1
        var lastOutPos = -1
        var accumPosInc = 0
        var first = true

        for (attr in tokens) {
            val tok = attr.token
            val rawInPosInc = tok.position - prevInPos
            prevInPos = tok.position

            if (has(IGNORE_KEYWORDS) && attr.keyword) {
                val outPos = lastOutPos + rawInPosInc + accumPosInc
                lastOutPos = outPos
                accumPosInc = 0
                first = false
                out.add(attr.copy(token = tok.copy(position = outPos)))
                continue
            }

            accumPosInc += rawInPosInc
            val term = tok.term
            iterator.reset(term)
            iterator.next()

            if ((iterator.current == 0 && iterator.end == term.length) || term in protectedWords) {
                val outPos = lastOutPos + accumPosInc
                lastOutPos = outPos
                accumPosInc = 0
                first = false
                out.add(attr.copy(token = tok.copy(position = outPos)))
                continue
            }

            if (iterator.end == WordDelimiterIterator.DONE && !has(PRESERVE_ORIGINAL)) {
                if (rawInPosInc == 1 && !first) {
                    accumPosInc--
                }
                continue
            }

            val savedStartOffset = tok.startOffset
            val savedEndOffset = tok.endOffset
            val hasIllegalOffsets = (savedEndOffset - savedStartOffset != term.length)
            var hasOutputToken = false
            var hasOutputFollowingOriginal = !has(PRESERVE_ORIGINAL)
            var lastConcatCount = 0

            fun position(inject: Boolean): Int {
                val posInc = accumPosInc
                if (hasOutputToken) {
                    accumPosInc = 0
                    return if (inject) 0 else maxOf(1, posInc)
                }
                hasOutputToken = true
                if (!hasOutputFollowingOriginal) {
                    hasOutputFollowingOriginal = true
                    return 0
                }
                accumPosInc = 0
                return maxOf(1, posInc)
            }

            fun emitImmediate(emitted: Token) {
                out.add(attr.copy(token = emitted))
            }

            if (has(PRESERVE_ORIGINAL)) {
                val inc = accumPosInc
                accumPosInc = 0
                first = false
                val outPos = lastOutPos + inc
                lastOutPos = outPos
                emitImmediate(tok.copy(position = outPos))
                if (iterator.end == WordDelimiterIterator.DONE) {
                    continue
                }
            }

            val concat = Concatenation()
            val concatAll = Concatenation()
            val buffered = ArrayList<QueuedToken>()

            fun flushBuffered() {
                if (buffered.isEmpty()) return
                buffered.sortWith { a, b ->
                    val cmp = a.token.startOffset.compareTo(b.token.startOffset)
                    if (cmp != 0) cmp else b.posInc.compareTo(a.posInc)
                }
                for (q in buffered) {
                    var posInc = q.posInc
                    if (first && posInc == 0) {
                        posInc = 1
                    }
                    first = false
                    val outPos = lastOutPos + posInc
                    lastOutPos = outPos
                    out.add(attr.copy(token = q.token.copy(position = outPos)))
                }
                buffered.clear()
            }

            fun concatenate(c: Concatenation) {
                if (c.isEmpty()) {
                    c.startOffset = savedStartOffset + iterator.current
                }
                c.append(term, iterator.current, iterator.end)
                c.endOffset = savedStartOffset + iterator.end
            }

            fun writeConcat(c: Concatenation) {
                val startOff = if (hasIllegalOffsets) savedStartOffset else c.startOffset
                val endOff = if (hasIllegalOffsets) savedEndOffset else c.endOffset
                val inc = position(true)
                accumPosInc = 0
                buffered.add(
                    QueuedToken(
                        token = Token(c.buffer.toString(), 0, startOff, endOff),
                        posInc = inc,
                        keyword = attr.keyword,
                    ),
                )
                c.clear()
            }

            fun flushConcatenation(c: Concatenation): Boolean {
                lastConcatCount = c.subwordCount
                if (c.subwordCount != 1 || !shouldGenerateParts(c.type)) {
                    writeConcat(c)
                    return true
                }
                c.clear()
                return false
            }

            while (iterator.end != WordDelimiterIterator.DONE) {
                if (iterator.isSingleWord()) {
                    val sub = term.substring(iterator.current, iterator.end)
                    val sOff = savedStartOffset + iterator.current
                    val eOff = savedStartOffset + iterator.end
                    val (outStart, outEnd) = if (hasIllegalOffsets) {
                        if (sOff <= savedEndOffset) sOff to savedEndOffset else savedStartOffset to savedEndOffset
                    } else {
                        sOff to eOff
                    }
                    val inc = position(false)
                    first = false
                    val outPos = lastOutPos + inc
                    lastOutPos = outPos
                    emitImmediate(Token(sub, outPos, outStart, outEnd))
                    iterator.next()
                    break
                }

                val wordType = iterator.type()
                if (!concat.isEmpty() && (concat.type and wordType) == 0) {
                    flushConcatenation(concat)
                    hasOutputToken = false
                }
                if (shouldConcatenate(wordType)) {
                    if (concat.isEmpty()) concat.type = wordType
                    concatenate(concat)
                }
                if (has(CATENATE_ALL)) {
                    concatenate(concatAll)
                }
                if (shouldGenerateParts(wordType)) {
                    val sub = term.substring(iterator.current, iterator.end)
                    val sOff = if (hasIllegalOffsets) savedStartOffset else savedStartOffset + iterator.current
                    val eOff = if (hasIllegalOffsets) savedEndOffset else savedStartOffset + iterator.end
                    val inc = position(false)
                    buffered.add(QueuedToken(Token(sub, 0, sOff, eOff), inc, attr.keyword))
                }
                iterator.next()
            }

            if (iterator.end == WordDelimiterIterator.DONE) {
                if (!concat.isEmpty()) {
                    flushConcatenation(concat)
                }
                if (!concatAll.isEmpty()) {
                    if (concatAll.subwordCount > lastConcatCount) {
                        writeConcat(concatAll)
                    } else {
                        concatAll.clear()
                    }
                }
                flushBuffered()
            }
        }
        return out
    }

    /** Adapts this filter as a keyword-aware [AttributedTokenFilter]. */
    public fun asAttributedFilter(): AttributedTokenFilter = AttributedTokenFilter(::filterAttributed)

    private fun shouldConcatenate(wordType: Int): Boolean =
        (has(CATENATE_WORDS) && WordDelimiterIterator.isAlpha(wordType)) ||
            (has(CATENATE_NUMBERS) && WordDelimiterIterator.isDigit(wordType))

    private fun shouldGenerateParts(wordType: Int): Boolean =
        (has(GENERATE_WORD_PARTS) && WordDelimiterIterator.isAlpha(wordType)) ||
            (has(GENERATE_NUMBER_PARTS) && WordDelimiterIterator.isDigit(wordType))

    private fun has(flag: Int): Boolean = (configurationFlags and flag) != 0

    public companion object {
        /** Causes lowercase -> uppercase/number parts to be generated. */
        public const val GENERATE_WORD_PARTS: Int = WordDelimiterGraphFilter.GENERATE_WORD_PARTS

        /** Causes number subwords to be generated. */
        public const val GENERATE_NUMBER_PARTS: Int = WordDelimiterGraphFilter.GENERATE_NUMBER_PARTS

        /** Causes maximum runs of word parts to be catenated. */
        public const val CATENATE_WORDS: Int = WordDelimiterGraphFilter.CATENATE_WORDS

        /** Causes maximum runs of number parts to be catenated. */
        public const val CATENATE_NUMBERS: Int = WordDelimiterGraphFilter.CATENATE_NUMBERS

        /** Causes all subword parts to be catenated. */
        public const val CATENATE_ALL: Int = WordDelimiterGraphFilter.CATENATE_ALL

        /** Preserves original words in addition to subwords. */
        public const val PRESERVE_ORIGINAL: Int = WordDelimiterGraphFilter.PRESERVE_ORIGINAL

        /** Causes lowercase -> uppercase transition to start a new subword. */
        public const val SPLIT_ON_CASE_CHANGE: Int = WordDelimiterGraphFilter.SPLIT_ON_CASE_CHANGE

        /** Causes letter <-> numeric transitions to start a new subword. */
        public const val SPLIT_ON_NUMERICS: Int = WordDelimiterGraphFilter.SPLIT_ON_NUMERICS

        /** Causes trailing `'s` to be stripped from subwords. */
        public const val STEM_ENGLISH_POSSESSIVE: Int = WordDelimiterGraphFilter.STEM_ENGLISH_POSSESSIVE

        /** Ignores tokens with `keyword = true` when filtering attributed token streams. */
        public const val IGNORE_KEYWORDS: Int = WordDelimiterGraphFilter.IGNORE_KEYWORDS

        /** Default configuration flags matching Lucene's `WordDelimiterIterator` defaults. */
        public const val DEFAULT_CONFIGURATION_FLAGS: Int = WordDelimiterGraphFilter.DEFAULT_CONFIGURATION_FLAGS
    }
}
