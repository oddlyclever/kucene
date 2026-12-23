package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Pure KMP unsigned decimal arithmetic helper matching non-negative `java.math.BigDecimal`
 * operations (`pow(n)`, `multiply`, `add`, `stripTrailingZeros().toPlainString()`) needed for CJK
 * number normalization up to 10^20+ without JVM dependencies.
 */
internal class UnsignedDecimal private constructor(
    private val digits: String,
    private val scale: Int,
) {
    private val isZero: Boolean
        get() = digits == "0"

    fun multiplyPow10(exp: Int): UnsignedDecimal =
        if (isZero) ZERO else normalized(digits, scale - exp)

    fun add(other: UnsignedDecimal): UnsignedDecimal {
        if (this.isZero) return other
        if (other.isZero) return this
        val targetScale = maxOf(this.scale, other.scale)
        val a = this.digits + "0".repeat(targetScale - this.scale)
        val b = other.digits + "0".repeat(targetScale - other.scale)
        val maxLen = maxOf(a.length, b.length)
        val sumDigits = CharArray(maxLen + 1)
        var carry = 0
        for (i in 0 until maxLen) {
            val da = if (i < a.length) a[a.length - 1 - i].code - '0'.code else 0
            val db = if (i < b.length) b[b.length - 1 - i].code - '0'.code else 0
            val sum = da + db + carry
            sumDigits[maxLen - i] = Char('0'.code + (sum % 10))
            carry = sum / 10
        }
        val raw = if (carry > 0) {
            sumDigits[0] = Char('0'.code + carry)
            sumDigits.concatToString()
        } else {
            sumDigits.concatToString(1, sumDigits.size)
        }
        return normalized(raw, targetScale)
    }

    fun stripTrailingZerosToPlainString(): String {
        if (isZero) return "0"
        var trimmed = digits
        var newScale = scale
        while (trimmed.length > 1 && trimmed[trimmed.length - 1] == '0') {
            trimmed = trimmed.substring(0, trimmed.length - 1)
            newScale--
        }
        return when {
            newScale <= 0 -> trimmed + "0".repeat(-newScale)
            newScale < trimmed.length -> {
                val split = trimmed.length - newScale
                trimmed.substring(0, split) + "." + trimmed.substring(split)
            }
            else -> "0." + "0".repeat(newScale - trimmed.length) + trimmed
        }
    }

    companion object {
        val ZERO: UnsignedDecimal = UnsignedDecimal("0", 0)

        fun pow10(exp: Int): UnsignedDecimal = UnsignedDecimal("1", -exp)

        fun parse(raw: String): UnsignedDecimal {
            if (raw.isEmpty()) throw NumberFormatException("Empty number string")
            var dotIndex = -1
            val digitsBuf = StringBuilder(raw.length)
            for (i in raw.indices) {
                val c = raw[i]
                if (c == '.') {
                    if (dotIndex >= 0) throw NumberFormatException("Multiple decimal points in '$raw'")
                    dotIndex = digitsBuf.length
                } else if (c in '0'..'9') {
                    digitsBuf.append(c)
                } else {
                    throw NumberFormatException("Invalid digit '$c' in '$raw'")
                }
            }
            if (digitsBuf.isEmpty()) throw NumberFormatException("No digits in '$raw'")
            val scale = if (dotIndex >= 0) digitsBuf.length - dotIndex else 0
            return normalized(digitsBuf.toString(), scale)
        }

        private fun normalized(rawDigits: String, scale: Int): UnsignedDecimal {
            var firstNonZero = 0
            while (firstNonZero < rawDigits.length && rawDigits[firstNonZero] == '0') {
                firstNonZero++
            }
            if (firstNonZero == rawDigits.length) {
                return ZERO
            }
            return UnsignedDecimal(rawDigits.substring(firstNonZero), scale)
        }
    }
}

internal class CjkNumberNormalizer(
    private val numeralValues: IntArray,
    private val exponentPowers: IntArray,
) {
    private class NumberBuffer(val text: String) {
        var pos: Int = 0
            private set

        fun charAt(index: Int): Char = text[index]
        fun length(): Int = text.length
        fun advance() {
            pos++
        }
    }

    fun isArabicNumeral(c: Char): Boolean = (c in '0'..'9') || (c in '０'..'９')

    fun isNumeral(c: Char): Boolean {
        val code = c.code
        return isArabicNumeral(c) || numeralValues[code] >= 0 || exponentPowers[code] > 0
    }

    fun isNumeral(input: String): Boolean {
        for (i in input.indices) {
            if (!isNumeral(input[i])) return false
        }
        return true
    }

    fun isNumeralPunctuation(c: Char): Boolean =
        c == '.' || c == '．' || c == ',' || c == '，'

    fun isNumeralPunctuation(input: String): Boolean {
        for (i in input.indices) {
            if (!isNumeralPunctuation(input[i])) return false
        }
        return true
    }

    fun normalizeNumber(number: String): String {
        return try {
            val parsed = parseNumber(NumberBuffer(number)) ?: return number
            parsed.stripTrailingZerosToPlainString()
        } catch (_: NumberFormatException) {
            number
        } catch (_: ArithmeticException) {
            number
        }
    }

    private fun parseNumber(buffer: NumberBuffer): UnsignedDecimal? {
        var sum = UnsignedDecimal.ZERO
        var result: UnsignedDecimal? = parseLargePair(buffer) ?: return null
        while (result != null) {
            sum = sum.add(result)
            result = parseLargePair(buffer)
        }
        return sum
    }

    private fun parseLargePair(buffer: NumberBuffer): UnsignedDecimal? {
        val first = parseMediumNumber(buffer)
        val second = parseLargeNumeralPower(buffer)
        return when {
            first == null && second == null -> null
            second == null -> first
            first == null -> UnsignedDecimal.pow10(second)
            else -> first.multiplyPow10(second)
        }
    }

    private fun parseMediumNumber(buffer: NumberBuffer): UnsignedDecimal? {
        var sum = UnsignedDecimal.ZERO
        var result: UnsignedDecimal? = parseMediumPair(buffer) ?: return null
        while (result != null) {
            sum = sum.add(result)
            result = parseMediumPair(buffer)
        }
        return sum
    }

    private fun parseMediumPair(buffer: NumberBuffer): UnsignedDecimal? {
        val first = parseBasicNumber(buffer)
        val second = parseMediumNumeralPower(buffer)
        return when {
            first == null && second == null -> null
            second == null -> first
            first == null -> UnsignedDecimal.pow10(second)
            else -> first.multiplyPow10(second)
        }
    }

    private fun parseBasicNumber(buffer: NumberBuffer): UnsignedDecimal? {
        val sb = StringBuilder()
        var i = buffer.pos
        while (i < buffer.length()) {
            val c = buffer.charAt(i)
            when {
                c in '0'..'9' -> sb.append(c)
                c in '０'..'９' -> sb.append(Char('0'.code + (c.code - '０'.code)))
                numeralValues[c.code] >= 0 -> sb.append(numeralValues[c.code])
                c == '.' || c == '．' -> sb.append('.')
                c == ',' || c == '，' -> Unit // skip thousand separator
                else -> break
            }
            i++
            buffer.advance()
        }
        if (sb.isEmpty()) return null
        return UnsignedDecimal.parse(sb.toString())
    }

    private fun parseLargeNumeralPower(buffer: NumberBuffer): Int? {
        val i = buffer.pos
        if (i >= buffer.length()) return null
        val power = exponentPowers[buffer.charAt(i).code]
        if (power > 3) {
            buffer.advance()
            return power
        }
        return null
    }

    private fun parseMediumNumeralPower(buffer: NumberBuffer): Int? {
        val i = buffer.pos
        if (i >= buffer.length()) return null
        val power = exponentPowers[buffer.charAt(i).code]
        if (power in 1..3) {
            buffer.advance()
            return power
        }
        return null
    }

    fun filterAttributedTokens(tokens: List<AttributedToken>): List<AttributedToken> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<AttributedToken>(tokens.size)
        var fallThroughTokens = 0
        var i = 0
        var outPosition = -1

        fun inputIncrementAt(index: Int): Int =
            if (index == 0) tokens[0].token.position + 1 else tokens[index].token.position - tokens[index - 1].token.position

        fun emit(attr: AttributedToken, inPosIncr: Int) {
            outPosition += inPosIncr
            out.add(if (attr.token.position == outPosition) attr else attr.copy(token = attr.token.copy(position = outPosition)))
        }

        while (i < tokens.size) {
            val cur = tokens[i]
            val posIncr = inputIncrementAt(i)

            if (cur.keyword) {
                emit(cur, posIncr)
                i++
                continue
            }

            if (fallThroughTokens > 0) {
                fallThroughTokens--
                emit(cur, posIncr)
                i++
                continue
            }

            if (i > 0 && posIncr == 0) {
                fallThroughTokens = maxOf(0, cur.token.positionLength - 1)
                emit(cur, posIncr)
                i++
                continue
            }

            if (!isNumeral(cur.token.term)) {
                emit(cur, posIncr)
                i++
                continue
            }

            // Collect contiguous numeral and numeral-punctuation tokens, aborting composition if a
            // stacked synonym (posIncr == 0) is encountered right beneath the token stream.
            val startIdx = i
            val numeralBuilder = StringBuilder(cur.token.term)
            val startOffset = cur.token.startOffset
            var endOffset = cur.token.endOffset
            var j = i + 1
            var stackedInterrupt = false

            while (j < tokens.size) {
                val next = tokens[j]
                val nextIncr = inputIncrementAt(j)
                if (nextIncr == 0) {
                    fallThroughTokens = maxOf(0, next.token.positionLength - 1)
                    emit(cur, posIncr)
                    i = startIdx + 1
                    stackedInterrupt = true
                    break
                }
                if (isNumeral(next.token.term) || isNumeralPunctuation(next.token.term)) {
                    numeralBuilder.append(next.token.term)
                    endOffset = next.token.endOffset
                    j++
                } else {
                    break
                }
            }

            if (stackedInterrupt) {
                continue
            }

            val normalized = normalizeNumber(numeralBuilder.toString())
            val composedPosIncr = if (j < tokens.size) inputIncrementAt(j) else posIncr
            outPosition += composedPosIncr
            out.add(
                cur.copy(
                    token = Token(
                        term = normalized,
                        position = outPosition,
                        startOffset = startOffset,
                        endOffset = endOffset,
                        positionLength = cur.token.positionLength,
                    ),
                ),
            )
            i = j
        }
        return out
    }
}

/**
 * Normalizes Japanese numbers (kansuji, Arabic digits, and full-width numerals with punctuation such
 * as `３．２千` -> `3200` and `本日十万二千五百円` -> `本日`, `102500`, `円`) to plain half-width
 * decimal strings, matching Apache Lucene's `org.apache.lucene.analysis.ja.JapaneseNumberFilter`.
 *
 * Implements [TokenFilter] and exposes [filterAttributed] / [asAttributedFilter] for composing
 * consecutive numeral and numeral-punctuation tokens, respecting keyword attributes, and passing
 * stacked (`positionIncrement == 0`) tokens through unchanged.
 */
public class JapaneseNumberFilter : TokenFilter {
    /** Normalizes a pre-concatenated Japanese number string [number], returning [number] unchanged if malformed. */
    public fun normalizeNumber(number: String): String = normalizer.normalizeNumber(number)

    /** Returns `true` if every character in [input] is a Japanese numeral or exponent character. */
    public fun isNumeral(input: String): Boolean = normalizer.isNumeral(input)

    /** Returns `true` if [c] is a half/full-width Arabic digit, kanji digit (`〇`..`九`), or kanji exponent. */
    public fun isNumeral(c: Char): Boolean = normalizer.isNumeral(c)

    /** Returns `true` if every character in [input] is a numeral decimal point or thousands separator. */
    public fun isNumeralPunctuation(input: String): Boolean = normalizer.isNumeralPunctuation(input)

    /** Returns `true` if [c] is `.`, `．`, `,`, or `，`. */
    public fun isNumeralPunctuation(c: Char): Boolean = normalizer.isNumeralPunctuation(c)

    /** Returns `true` if [c] is a half-width (`0`..`9`) or full-width (`０`..`９`) Arabic numeral. */
    public fun isArabicNumeral(c: Char): Boolean = normalizer.isArabicNumeral(c)

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        return normalizer.filterAttributedTokens(tokens.map { AttributedToken(it) }).map { it.token }
    }

    /** Filters attributed [tokens], respecting `keyword` flags and `positionIncrement == 0` stacked tokens. */
    public fun filterAttributed(tokens: List<AttributedToken>): List<AttributedToken> =
        normalizer.filterAttributedTokens(tokens)

    /** Returns an [AttributedTokenFilter] view of this number filter. */
    public fun asAttributedFilter(): AttributedTokenFilter = AttributedTokenFilter { filterAttributed(it) }

    /**
     * Parses a large kanji numeral exponent (`万` and above) at [buffer]'s current position,
     * returning the power-of-ten decimal string (replacing JVM `BigDecimal`) and advancing [buffer],
     * or `null` when no large kanji exponent appears at the current position.
     */
    public fun parseLargeKanjiNumeral(buffer: NumberBuffer): String? {
        val pos = buffer.position()
        if (pos >= buffer.length()) return null
        val power = EXPONENTS[buffer.charAt(pos).code]
        if (power > 3) {
            buffer.advance()
            return "1" + "0".repeat(power)
        }
        return null
    }

    /**
     * Parses a medium kanji numeral exponent (`十`, `百`, `千`) at [buffer]'s current position,
     * returning `"10"`, `"100"`, or `"1000"` and advancing [buffer], or `null` otherwise.
     */
    public fun parseMediumKanjiNumeral(buffer: NumberBuffer): String? {
        val pos = buffer.position()
        if (pos >= buffer.length()) return null
        val power = EXPONENTS[buffer.charAt(pos).code]
        if (power in 1..3) {
            buffer.advance()
            return "1" + "0".repeat(power)
        }
        return null
    }

    /** Buffer holding a Japanese number string and current parse position, matching Lucene's `NumberBuffer`. */
    public class NumberBuffer(private val string: String) {
        private var pos: Int = 0

        /** Returns the character at [index]. */
        public fun charAt(index: Int): Char = string[index]

        /** Returns the total length of the buffered number string. */
        public fun length(): Int = string.length

        /** Advances [position] by one character. */
        public fun advance() {
            pos++
        }

        /** Returns the current 0-based parse position. */
        public fun position(): Int = pos
    }

    private companion object {
        private val NUMERALS = IntArray(0x10000) { -1 }.apply {
            this['〇'.code] = 0
            this['一'.code] = 1
            this['二'.code] = 2
            this['三'.code] = 3
            this['四'.code] = 4
            this['五'.code] = 5
            this['六'.code] = 6
            this['七'.code] = 7
            this['八'.code] = 8
            this['九'.code] = 9
        }

        private val EXPONENTS = IntArray(0x10000).apply {
            this['十'.code] = 1
            this['百'.code] = 2
            this['千'.code] = 3
            this['万'.code] = 4
            this['億'.code] = 8
            this['兆'.code] = 12
            this['京'.code] = 16
            this['垓'.code] = 20
        }

        private val normalizer = CjkNumberNormalizer(NUMERALS, EXPONENTS)
    }
}

/**
 * Normalizes Korean numbers (Hangul numerals, Arabic digits, and full-width numerals with
 * punctuation such as `３.２천` -> `3200` and `조육백만오천일` -> `1000006005001`) to plain
 * half-width decimal strings, matching Apache Lucene's
 * `org.apache.lucene.analysis.ko.KoreanNumberFilter`.
 *
 * Implements [TokenFilter] and exposes [filterAttributed] / [asAttributedFilter] for composing
 * consecutive numeral and numeral-punctuation tokens, respecting keyword attributes, and passing
 * stacked (`positionIncrement == 0`) tokens through unchanged.
 */
public class KoreanNumberFilter : TokenFilter {
    /** Normalizes a pre-concatenated Korean number string [number], returning [number] unchanged if malformed. */
    public fun normalizeNumber(number: String): String = normalizer.normalizeNumber(number)

    /** Returns `true` if every character in [input] is a Korean numeral or exponent character. */
    public fun isNumeral(input: String): Boolean = normalizer.isNumeral(input)

    /** Returns `true` if [c] is a half/full-width Arabic digit, Hangul digit (`영`..`구`), or Hangul exponent. */
    public fun isNumeral(c: Char): Boolean = normalizer.isNumeral(c)

    /** Returns `true` if every character in [input] is a numeral decimal point or thousands separator. */
    public fun isNumeralPunctuation(input: String): Boolean = normalizer.isNumeralPunctuation(input)

    /** Returns `true` if [c] is `.`, `．`, `,`, or `，`. */
    public fun isNumeralPunctuation(c: Char): Boolean = normalizer.isNumeralPunctuation(c)

    /** Returns `true` if [c] is a half-width (`0`..`9`) or full-width (`０`..`９`) Arabic numeral. */
    public fun isArabicNumeral(c: Char): Boolean = normalizer.isArabicNumeral(c)

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        return normalizer.filterAttributedTokens(tokens.map { AttributedToken(it) }).map { it.token }
    }

    /** Filters attributed [tokens], respecting `keyword` flags and `positionIncrement == 0` stacked tokens. */
    public fun filterAttributed(tokens: List<AttributedToken>): List<AttributedToken> =
        normalizer.filterAttributedTokens(tokens)

    /** Returns an [AttributedTokenFilter] view of this number filter. */
    public fun asAttributedFilter(): AttributedTokenFilter = AttributedTokenFilter { filterAttributed(it) }

    /**
     * Parses a large Hangul numeral exponent (`만` and above) at [buffer]'s current position,
     * returning the power-of-ten decimal string (replacing JVM `BigDecimal`) and advancing [buffer],
     * or `null` when no large Hangul exponent appears at the current position.
     */
    public fun parseLargeHangulNumeral(buffer: NumberBuffer): String? {
        val pos = buffer.position()
        if (pos >= buffer.length()) return null
        val power = EXPONENTS[buffer.charAt(pos).code]
        if (power > 3) {
            buffer.advance()
            return "1" + "0".repeat(power)
        }
        return null
    }

    /**
     * Parses a medium Hangul numeral exponent (`십`, `백`, `천`) at [buffer]'s current position,
     * returning `"10"`, `"100"`, or `"1000"` and advancing [buffer], or `null` otherwise.
     */
    public fun parseMediumHangulNumeral(buffer: NumberBuffer): String? {
        val pos = buffer.position()
        if (pos >= buffer.length()) return null
        val power = EXPONENTS[buffer.charAt(pos).code]
        if (power in 1..3) {
            buffer.advance()
            return "1" + "0".repeat(power)
        }
        return null
    }

    /** Buffer holding a Korean number string and current parse position, matching Lucene's `NumberBuffer`. */
    public class NumberBuffer(private val string: String) {
        private var pos: Int = 0

        /** Returns the character at [index]. */
        public fun charAt(index: Int): Char = string[index]

        /** Returns the total length of the buffered number string. */
        public fun length(): Int = string.length

        /** Advances [position] by one character. */
        public fun advance() {
            pos++
        }

        /** Returns the current 0-based parse position. */
        public fun position(): Int = pos
    }

    private companion object {
        private val NUMERALS = IntArray(0x10000) { -1 }.apply {
            this['영'.code] = 0
            this['일'.code] = 1
            this['이'.code] = 2
            this['삼'.code] = 3
            this['사'.code] = 4
            this['오'.code] = 5
            this['육'.code] = 6
            this['칠'.code] = 7
            this['팔'.code] = 8
            this['구'.code] = 9
        }

        private val EXPONENTS = IntArray(0x10000).apply {
            this['십'.code] = 1
            this['백'.code] = 2
            this['천'.code] = 3
            this['만'.code] = 4
            this['억'.code] = 8
            this['조'.code] = 12
            this['경'.code] = 16
            this['해'.code] = 20
        }

        private val normalizer = CjkNumberNormalizer(NUMERALS, EXPONENTS)
    }
}
