package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Character filter that normalizes Thai script before tokenization while tracking cumulative
 * offset corrections, matching Apache Lucene's `ThaiCharFilter`.
 *
 * Removes zero-width characters (`U+200B`, `U+200C`, `U+200D`, `U+FEFF`), collapses consecutive
 * identical Thai diacritics/tone marks, contracts double Sara E (`\u0E40\u0E40` -> `\u0E41`),
 * recomposes decomposed Sara Am (`\u0E4D` + optional tone + `\u0E32`), swaps misplaced tone marks
 * with above/below vowels into canonical order, and normalizes Lakkhangyao (`\u0E45`) to Sara Aa
 * (`\u0E32`) when not preceded by Ru (`\u0E24`) or Lu (`\u0E26`).
 *
 * Lucene's `java.io.Reader` `read(char[], int, int)` streaming API is intentionally omitted because
 * Kucene filters [String] inputs via [filter] (RAD-0002).
 */
public object ThaiCharFilter : CharFilter {
    override fun filter(input: String): FilteredText {
        if (input.isEmpty()) return FilteredText("")
        val corrections = OffsetCorrectionBuilder()
        val out = StringBuilder(input.length)
        val buf = CharArray(8)
        var inBufLen = 0
        var srcIdx = 0
        var outputOff = 0
        var cumulativeDiff = 0
        var prevChar = '\u0000'
        var pendingOutputChar = '\u0000'

        fun fillBuffer() {
            while (srcIdx < input.length && inBufLen < 4) {
                buf[inBufLen++] = input[srcIdx++]
            }
        }

        fun shiftBuffer(count: Int) {
            val remaining = inBufLen - count
            for (i in 0 until remaining) {
                buf[i] = buf[i + count]
            }
            inBufLen = remaining
        }

        while (true) {
            if (pendingOutputChar != '\u0000') {
                val c = pendingOutputChar
                pendingOutputChar = '\u0000'
                prevChar = c
                out.append(c)
                outputOff++
                continue
            }

            fillBuffer()
            if (inBufLen == 0) break

            var c0 = buf[0]

            // 1. Remove zero-width characters.
            if (c0 == '\u200B' || c0 == '\u200C' || c0 == '\u200D' || c0 == '\uFEFF') {
                shiftBuffer(1)
                cumulativeDiff++
                corrections.addOffCorrectMap(outputOff, cumulativeDiff)
                continue
            }

            // 2. Deduplicate consecutive identical Thai diacritics / tone marks.
            if (isThaiDiacritic(c0) && c0 == prevChar) {
                shiftBuffer(1)
                cumulativeDiff++
                corrections.addOffCorrectMap(outputOff, cumulativeDiff)
                continue
            }

            // 3. Double Sara E -> Sara Ae.
            if (c0 == '\u0E40' && inBufLen >= 2 && buf[1] == '\u0E40') {
                shiftBuffer(2)
                cumulativeDiff++
                corrections.addOffCorrectMap(outputOff + 1, cumulativeDiff)
                prevChar = '\u0E41'
                out.append('\u0E41')
                outputOff++
                continue
            }

            // 4. Sara Am recomposition.
            if (c0 == '\u0E4D') {
                if (inBufLen >= 2 && buf[1] == '\u0E32') {
                    shiftBuffer(2)
                    cumulativeDiff++
                    corrections.addOffCorrectMap(outputOff + 1, cumulativeDiff)
                    prevChar = '\u0E33'
                    out.append('\u0E33')
                    outputOff++
                    continue
                }
                if (inBufLen >= 3 && isThaiTone(buf[1]) && buf[2] == '\u0E32') {
                    val tone = buf[1]
                    shiftBuffer(3)
                    pendingOutputChar = '\u0E33'
                    cumulativeDiff++
                    corrections.addOffCorrectMap(outputOff + 2, cumulativeDiff)
                    prevChar = tone
                    out.append(tone)
                    outputOff++
                    continue
                }
            }

            // 5. Swap misplaced tone mark before above/below vowel.
            if (isThaiTone(c0) && inBufLen >= 2 && isThaiAboveBelowVowel(buf[1])) {
                buf[0] = buf[1]
                buf[1] = c0
                continue
            }

            // 6. Lakkhangyao -> Sara Aa unless preceded by Ru or Lu.
            if (c0 == '\u0E45' && prevChar != '\u0E24' && prevChar != '\u0E26') {
                c0 = '\u0E32'
            }

            shiftBuffer(1)
            prevChar = c0
            out.append(c0)
            outputOff++
        }

        return FilteredText(out.toString(), corrections::correct)
    }

    private fun isThaiDiacritic(c: Char): Boolean =
        c == '\u0E31' || c in '\u0E34'..'\u0E3A' || c in '\u0E47'..'\u0E4E'

    private fun isThaiTone(c: Char): Boolean =
        c in '\u0E48'..'\u0E4B' || c == '\u0E4C'

    private fun isThaiAboveBelowVowel(c: Char): Boolean =
        c == '\u0E31' || c in '\u0E34'..'\u0E3A' || c == '\u0E47'
}

/**
 * Normalizes Thai token buffers to canonical character sequences, matching Apache Lucene's
 * `ThaiNormalizer`.
 */
public class ThaiNormalizer {
    /** Returns the normalized form of [text]. */
    public fun normalize(text: String): String {
        if (text.isEmpty()) return ""
        val buf = text.toCharArray()
        val newLen = normalize(buf, buf.size)
        return buf.concatToString(0, newLen)
    }

    /**
     * Normalizes [s] in-place up to [len] characters and returns the normalized length.
     */
    public fun normalize(s: CharArray, len: Int): Int {
        var length = len
        if (length == 0) return 0

        // 1. Remove zero-width characters and leading dangling marks.
        var i = 0
        while (i < length) {
            if (s[i] == '\u200B' || s[i] == '\u200C') {
                length = deleteAt(s, i, length)
            } else {
                i++
            }
        }
        while (length > 0 && isDanglingMark(s[0])) {
            length = deleteAt(s, 0, length)
        }

        // 2. Compositions & Lakkhangyao normalization.
        i = 0
        while (i < length) {
            val c = s[i]
            if (c == '\u0E40' && i + 1 < length && s[i + 1] == '\u0E40') {
                s[i] = '\u0E41'
                length = deleteAt(s, i + 1, length)
                i++
                continue
            }
            if (c == '\u0E4D') {
                if (i + 1 < length && s[i + 1] == '\u0E32') {
                    s[i] = '\u0E33'
                    length = deleteAt(s, i + 1, length)
                    i++
                    continue
                } else if (i + 2 < length && isToneMark(s[i + 1]) && s[i + 2] == '\u0E32') {
                    val tone = s[i + 1]
                    s[i] = tone
                    s[i + 1] = '\u0E33'
                    length = deleteAt(s, i + 2, length)
                    i++
                    continue
                }
            }
            if (isToneMark(c) && i + 2 < length && s[i + 1] == '\u0E4D' && s[i + 2] == '\u0E32') {
                s[i + 1] = '\u0E33'
                length = deleteAt(s, i + 2, length)
                i++
                continue
            }
            if (c == '\u0E45') {
                if (i == 0 || (s[i - 1] != '\u0E24' && s[i - 1] != '\u0E26')) {
                    s[i] = '\u0E32'
                }
            }
            i++
        }

        // 3. Canonical reordering.
        var changed = true
        while (changed) {
            changed = false
            for (k in 0 until length - 1) {
                if (isToneMarkOrThanthakhat(s[k]) && isAboveOrBelowVowel(s[k + 1])) {
                    val tmp = s[k]
                    s[k] = s[k + 1]
                    s[k + 1] = tmp
                    changed = true
                } else if (isFollowVowel(s[k]) && isToneMark(s[k + 1])) {
                    val tmp = s[k]
                    s[k] = s[k + 1]
                    s[k + 1] = tmp
                    changed = true
                }
            }
        }

        // 4. Deduplicate repeated vowels, tone marks, and diacritics.
        i = 0
        while (i < length - 1) {
            if (isDeduplicable(s[i]) && s[i] == s[i + 1]) {
                length = deleteAt(s, i + 1, length)
            } else if (isToneMark(s[i]) && isToneMark(s[i + 1])) {
                length = deleteAt(s, i, length)
            } else {
                i++
            }
        }

        return length
    }

    private fun deleteAt(s: CharArray, idx: Int, len: Int): Int {
        for (i in idx until len - 1) {
            s[i] = s[i + 1]
        }
        return len - 1
    }

    private fun isToneMark(c: Char): Boolean = c in '\u0E48'..'\u0E4B'

    private fun isToneMarkOrThanthakhat(c: Char): Boolean = isToneMark(c) || c == '\u0E4C'

    private fun isAboveOrBelowVowel(c: Char): Boolean =
        c == '\u0E31' || c in '\u0E34'..'\u0E3A' || c == '\u0E47'

    private fun isFollowVowel(c: Char): Boolean =
        c == '\u0E30' || c == '\u0E32' || c == '\u0E33' || c == '\u0E45'

    private fun isDanglingMark(c: Char): Boolean =
        isAboveOrBelowVowel(c) || isToneMarkOrThanthakhat(c) || c == '\u0E4D' || c == '\u0E4E'

    private fun isDeduplicable(c: Char): Boolean =
        c in '\u0E30'..'\u0E3A' || c == '\u0E45' || c in '\u0E47'..'\u0E4E'
}

/**
 * Token filter normalizing Thai tokens via [ThaiNormalizer], matching Apache Lucene's
 * `ThaiNormalizationFilter`.
 */
public object ThaiNormalizationFilter : TokenFilter {
    private val normalizer = ThaiNormalizer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { tok ->
        val norm = normalizer.normalize(tok.term)
        if (norm == tok.term) tok else tok.copy(term = norm)
    }
}

/**
 * Expands Thai Maiyamok (`ๆ`, `U+0E46`) word repetition markers into duplicated tokens, matching
 * Apache Lucene's `ThaiRepeatFilter`.
 *
 * Standalone Maiyamok tokens repeat the preceding term (or are discarded if dangling at the start
 * of a stream); trailing Maiyamok characters attached to a word are stripped and replaced by an
 * equal number of repeated tokens at consecutive positions.
 */
public object ThaiRepeatFilter : TokenFilter {
    /** Thai Maiyamok repetition character (`U+0E46`). */
    public const val MAIYAMOK: Char = '\u0E46'

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size)
        var lastTerm = ""
        var prevInPos = -1
        var outPos = -1

        for (tok in tokens) {
            val posInc = tok.position - prevInPos
            prevInPos = tok.position
            val term = tok.term

            if (isAllMaiyamok(term)) {
                if (lastTerm.isEmpty()) {
                    // Dangling Maiyamok at stream start: discarded without advancing position.
                    continue
                }
                val count = term.length
                outPos += posInc
                val firstEnd = if (count > 1) minOf(tok.endOffset, tok.startOffset + 1) else tok.endOffset
                out.add(
                    Token(
                        term = lastTerm,
                        position = outPos,
                        startOffset = tok.startOffset,
                        endOffset = firstEnd,
                        positionLength = tok.positionLength,
                    ),
                )
                for (i in 0 until count - 1) {
                    val s = minOf(tok.endOffset, tok.startOffset + 1 + i)
                    val e = if (i == count - 2) tok.endOffset else minOf(tok.endOffset, s + 1)
                    outPos++
                    out.add(
                        Token(
                            term = lastTerm,
                            position = outPos,
                            startOffset = s,
                            endOffset = e,
                            positionLength = tok.positionLength,
                        ),
                    )
                }
                continue
            }

            var maiyamokCount = 0
            while (term.length - 1 - maiyamokCount >= 0 && term[term.length - 1 - maiyamokCount] == MAIYAMOK) {
                maiyamokCount++
            }

            if (maiyamokCount > 0) {
                val base = term.substring(0, term.length - maiyamokCount)
                lastTerm = base
                val baseEnd = maxOf(tok.startOffset, tok.endOffset - maiyamokCount)
                outPos += posInc
                out.add(
                    Token(
                        term = base,
                        position = outPos,
                        startOffset = tok.startOffset,
                        endOffset = baseEnd,
                        positionLength = tok.positionLength,
                    ),
                )
                for (i in 0 until maiyamokCount) {
                    val s = minOf(tok.endOffset, baseEnd + i)
                    val e = if (i == maiyamokCount - 1) tok.endOffset else minOf(tok.endOffset, s + 1)
                    outPos++
                    out.add(
                        Token(
                            term = base,
                            position = outPos,
                            startOffset = s,
                            endOffset = e,
                            positionLength = tok.positionLength,
                        ),
                    )
                }
                continue
            }

            lastTerm = term
            outPos += posInc
            out.add(
                if (outPos == tok.position) tok else tok.copy(position = outPos),
            )
        }
        return out
    }

    private fun isAllMaiyamok(term: String): Boolean {
        if (term.isEmpty()) return false
        for (ch in term) {
            if (ch != MAIYAMOK) return false
        }
        return true
    }
}

/**
 * Default Thai stop word set (87 terms) matching Apache Lucene's
 * `ThaiAnalyzer.getDefaultStopSet()`.
 */
public val ThaiStopWords: Set<String> = setOf(
    "ไว้", "ไม่", "ให้", "ใน", "โดย", "ได้", "แห่ง", "แล้ว", "และ", "แต่",
    "เอง", "เลย", "เรา", "เมื่อ", "เพื่อ", "เพราะ", "เป็นการ", "เป็น", "เนื่องจาก", "เดียวกัน",
    "เดียว", "เช่น", "เฉพาะ", "เคย", "เขา", "อีก", "อาจ", "อะไร", "อย่าง", "อยู่",
    "อยาก", "หาก", "หลาย", "หลังจาก", "หลัง", "หรือ", "หนึ่ง", "ส่วน", "สุด", "สําหรับ",
    "สำหรับ", "ว่า", "ระหว่าง", "รวม", "ยัง", "มี", "มาก", "พร้อม", "บาง", "น่า",
    "นี้", "นั้น", "นอกจาก", "ทุก", "ที่สุด", "ที่", "ทําให้", "ทำให้", "ทั้งนี้", "ทั้ง",
    "ถ้า", "ถูก", "ถึง", "ต้อง", "ต่างๆ", "ต่าง", "ต่อ", "ตาม", "ตั้งแต่", "ด้วย",
    "ดัง", "ซึ่ง", "จึง", "จาก", "จะ", "คือ", "ความ", "ครั้ง", "คง", "ของ",
    "ขณะ", "ก่อน", "ก็", "การ", "กับ", "กัน", "กว่า",
)

/**
 * Word boundary detector consumed by [ThaiTokenizer], returning monotonically increasing UTF-16
 * offsets starting at `0` and ending at `text.length` (or empty array for empty strings).
 */
public fun interface ThaiWordBreaker {
    /** Computes word segmentation boundaries over [text]. */
    public fun wordBoundaries(text: String): IntArray
}

/**
 * Sentence- and dictionary-aware tokenizer for Thai (supporting custom [userDictionary]
 * longest-match override with automatic word-breaker re-anchoring), matching Apache Lucene's
 * `org.apache.lucene.analysis.th.ThaiTokenizer`.
 */
public class ThaiTokenizer(
    public val userDictionary: Set<String>? = null,
    private val wordBreaker: ThaiWordBreaker = DEFAULT_WORD_BREAKER,
) : Analyzer {
    private val minDictWordLen: Int
    private val maxDictWordLen: Int

    init {
        if (!userDictionary.isNullOrEmpty()) {
            var minLen = Int.MAX_VALUE
            var maxLen = 0
            for (word in userDictionary) {
                minLen = minOf(minLen, word.length)
                maxLen = maxOf(maxLen, word.length)
            }
            minDictWordLen = maxOf(1, minLen)
            maxDictWordLen = maxLen
        } else {
            minDictWordLen = 0
            maxDictWordLen = 0
        }
    }

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<Token>()
        var pos = 0
        var sentStart = 0

        fun processSentence(slice: String, baseOffset: Int) {
            if (slice.isEmpty()) return
            var boundaries = wordBreaker.wordBoundaries(slice)
            var bIdx = 0
            while (bIdx + 1 < boundaries.size) {
                var start = boundaries[bIdx]
                var end = boundaries[bIdx + 1]
                while (bIdx + 1 < boundaries.size && !isLetterOrDigitAt(slice, start)) {
                    bIdx++
                    start = boundaries[bIdx]
                    if (bIdx + 1 < boundaries.size) {
                        end = boundaries[bIdx + 1]
                    }
                }
                if (bIdx + 1 >= boundaries.size) break

                var reanchorAt = -1
                if (!userDictionary.isNullOrEmpty() && minDictWordLen > 0) {
                    val remaining = slice.length - start
                    val maxLen = minOf(maxDictWordLen, remaining)
                    for (l in maxLen downTo minDictWordLen) {
                        if (slice.substring(start, start + l) in userDictionary) {
                            val customEnd = start + l
                            if (customEnd != end) {
                                end = customEnd
                                if (end >= slice.length) {
                                    bIdx = boundaries.size - 1
                                } else {
                                    val matchIdx = boundaries.indexOf(end)
                                    if (matchIdx >= 0) {
                                        bIdx = matchIdx - 1
                                    } else {
                                        reanchorAt = end
                                    }
                                }
                            }
                            break
                        }
                    }
                }

                out.add(
                    Token(
                        term = slice.substring(start, end),
                        position = pos++,
                        startOffset = baseOffset + start,
                        endOffset = baseOffset + end,
                    ),
                )

                if (reanchorAt >= 0) {
                    val tailBounds = wordBreaker.wordBoundaries(slice.substring(reanchorAt))
                    boundaries = IntArray(tailBounds.size) { idx -> tailBounds[idx] + reanchorAt }
                    bIdx = 0
                } else {
                    bIdx++
                }
            }
        }

        for (i in text.indices) {
            val ch = text[i]
            if (ch == '\r' || ch == '\n' || ch == '\u0085' || ch == '\u2028' || ch == '\u2029') {
                processSentence(text.substring(sentStart, i), sentStart)
                sentStart = i + 1
            }
        }
        if (sentStart < text.length) {
            processSentence(text.substring(sentStart), sentStart)
        }
        return out
    }

    public companion object {
        private val fallbackTokenizer = Uax29StandardTokenizer()

        /** Pure-KMP fallback word breaker derived from UAX#29 word boundaries. */
        public val DEFAULT_WORD_BREAKER: ThaiWordBreaker = ThaiWordBreaker { text ->
            if (text.isEmpty()) return@ThaiWordBreaker IntArray(0)
            val raw = fallbackTokenizer.tokenize("field", text)
            val bounds = ArrayList<Int>(raw.size * 2 + 2)
            bounds.add(0)
            for (t in raw) {
                if (t.startOffset > bounds.last()) bounds.add(t.startOffset)
                if (t.endOffset > bounds.last()) bounds.add(t.endOffset)
            }
            if (text.length > bounds.last()) bounds.add(text.length)
            bounds.toIntArray()
        }

        private fun isLetterOrDigitAt(text: String, index: Int): Boolean {
            if (index >= text.length) return false
            val ch = text[index]
            if (ch.isLetterOrDigit()) return true
            return ch.isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()
        }
    }
}

/**
 * Full Thai analyzer pipeline applying [ThaiCharFilter], [tokenizer] (default [ThaiTokenizer]),
 * [LowerCaseFilter], [DecimalDigitFilter], [ThaiNormalizationFilter], [ThaiRepeatFilter], and
 * [StopFilter] (default [ThaiStopWords]), matching Apache Lucene's
 * `org.apache.lucene.analysis.th.ThaiAnalyzer`.
 */
public class ThaiAnalyzer(
    public val stopWords: Set<String> = ThaiStopWords,
    private val tokenizer: Analyzer = ThaiTokenizer(),
) : Analyzer {
    private val stopFilter = if (stopWords.isNotEmpty()) StopFilter(stopWords) else null

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val filtered = ThaiCharFilter.filter(text)
        var tokens = tokenizer.tokenize(fieldName, filtered.text)
        tokens = LowerCaseFilter.filter(tokens)
        tokens = DecimalDigitFilter.filter(tokens)
        tokens = ThaiNormalizationFilter.filter(tokens)
        tokens = ThaiRepeatFilter.filter(tokens)
        if (stopFilter != null) {
            tokens = stopFilter.filter(tokens)
        }
        return tokens.map { t ->
            t.copy(
                startOffset = filtered.correctOffset(t.startOffset),
                endOffset = filtered.correctOffset(t.endOffset),
            )
        }
    }

    public companion object {
        /** Returns the default stopword set for [ThaiAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = ThaiStopWords
    }
}
