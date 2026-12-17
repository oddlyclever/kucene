package com.oddlyclever.kucene.analysis.icu

import com.oddlyclever.kucene.analysis.icu.internal.UnicodePropertySupport
import com.oddlyclever.kucene.analysis.icu.translit.ICUTransliterators

/**
 * A set of code points written in ICU's `UnicodeSet` pattern syntax, for the `filter` argument of
 * Lucene's ICU factories and transliteration rules: `[abc]`, ranges `[a-z]`, negation `[^...]`,
 * nested sets with union, `&` (intersection) and `-` (difference), escapes (`\uXXXX`,
 * `\U00XXXXXX`, `\x{X...}`, `\xXX`, and `\` before a literal), and property expressions
 * (`[:Prop:]`, `[:^Prop:]`, `[:Prop=Value:]`, `[:^Prop=Value:]`, `\p{Prop}`, `\P{Prop}`,
 * `\p{Prop=Value}`, `\P{Prop=Value}`).
 *
 * String elements (`{ab}`) in standalone filter patterns are refused with [IllegalArgumentException].
 */
public class UnicodeSet private constructor(
    private val ranges: IntArray,
    private val stringElements: List<String>,
) {
    /** Parses [pattern] into a code-point [UnicodeSet]. */
    public constructor(pattern: String) : this(parseData(pattern, emptyMap(), allowStrings = false))

    private constructor(data: SetData) : this(data.ranges, data.strings)

    /** Whether the set holds no code points or strings. */
    public fun isEmpty(): Boolean = ranges.isEmpty() && stringElements.isEmpty()

    /** Whether [codePoint] is in the set. */
    public fun contains(codePoint: Int): Boolean {
        var lo = 0
        var hi = ranges.size / 2 - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            when {
                codePoint < ranges[2 * mid] -> hi = mid - 1
                codePoint > ranges[2 * mid + 1] -> lo = mid + 1
                else -> return true
            }
        }
        return false
    }

    /**
     * The end of the run of [text] from [start] whose code points are all in the set ([contained])
     * or all outside it, like ICU's `UnicodeSet.span` with `SIMPLE` or `NOT_CONTAINED`.
     */
    public fun span(text: CharSequence, start: Int, contained: Boolean): Int {
        var i = start
        while (i < text.length) {
            val cp = Normalizer2.codePointAt(text, i)
            if (contains(cp) != contained) break
            i += Normalizer2.charCount(cp)
        }
        return i
    }

    /** Returns normalized alternating `[lo0, hi0, lo1, hi1, ...]` inclusive code point ranges. */
    internal fun toRanges(): IntArray = ranges

    /** Returns multi-character `{...}` string elements stored in this set (longest-first). */
    internal fun strings(): List<String> = stringElements

    internal fun toData(): SetData = SetData(ranges, stringElements)

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is UnicodeSet &&
                ranges.contentEquals(other.ranges) &&
                stringElements == other.stringElements
            )

    override fun hashCode(): Int = 31 * ranges.contentHashCode() + stringElements.hashCode()

    internal class SetData(val ranges: IntArray, val strings: List<String> = emptyList())

    private class Parser(
        val p: String,
        val variables: Map<String, SetData>,
        val allowStrings: Boolean,
    ) {
        var pos = 0

        fun isPatternWhitespace(c: Char): Boolean =
            c == ' ' || c == '\t' || c == '\n' || c == '\r' ||
                c == '\u000B' || c == '\u000C' || c == '\u0085' ||
                c == '\u200E' || c == '\u200F' || c == '\u2028' || c == '\u2029'

        fun skipWhitespace() {
            while (pos < p.length && isPatternWhitespace(p[pos])) pos++
        }

        fun parseTopLevel(): SetData {
            skipWhitespace()
            return when {
                p.startsWith("[:", pos) -> SetData(parsePropertyBracket())
                pos + 1 < p.length && p[pos] == '\\' && (p[pos + 1] == 'p' || p[pos + 1] == 'P') ->
                    SetData(parsePropertyEscape())
                else -> parseBracketSet()
            }
        }

        private fun parsePropertyBracket(): IntArray {
            pos += 2 // consume "[:"
            val negate = pos < p.length && p[pos] == '^'
            if (negate) pos++
            val close = p.indexOf(":]", pos)
            require(close >= 0) { "Unterminated property expression in UnicodeSet: \"$p\"" }
            val body = p.substring(pos, close)
            pos = close + 2
            return parsePropertyBody(body, negate)
        }

        private fun parsePropertyEscape(): IntArray {
            val kind = p[pos + 1]
            pos += 2 // consume "\p" or "\P"
            val negate = kind == 'P'
            require(pos < p.length && p[pos] == '{') { "Expected '{' after \\$kind in UnicodeSet: \"$p\"" }
            pos++
            val close = p.indexOf('}', pos)
            require(close >= 0) { "Unterminated \\$kind{...} in UnicodeSet: \"$p\"" }
            val body = p.substring(pos, close)
            pos = close + 1
            require(!body.trimStart().startsWith('^')) {
                "Invalid property alias in \\$kind{$body} of UnicodeSet: \"$p\""
            }
            return parsePropertyBody(body, negate)
        }

        private fun parsePropertyBody(body: String, initialNegate: Boolean): IntArray {
            val eqIdx = body.indexOf('=')
            val base = if (eqIdx >= 0) {
                val prop = body.substring(0, eqIdx)
                val value = body.substring(eqIdx + 1)
                require(value.isNotBlank()) { "Missing property value in \"$body\" of UnicodeSet: \"$p\"" }
                UnicodePropertySupport.resolvePropertySet(prop, value)
            } else {
                require(body.isNotBlank()) { "Empty property expression in UnicodeSet: \"$p\"" }
                UnicodePropertySupport.resolvePropertySet(body, "")
            }
            return if (initialNegate) UnicodePropertySupport.complement(base) else base
        }

        private fun nextNonWsStartsSetOperand(from: Int): Boolean {
            var k = from
            while (k < p.length && isPatternWhitespace(p[k])) k++
            if (k >= p.length) return false
            if (p[k] == '[') return true
            if (p[k] == '$' && variables.isNotEmpty() && k + 1 < p.length && (p[k + 1].isLetterOrDigit() || p[k + 1] == '_')) return true
            return k + 1 < p.length && p[k] == '\\' && (p[k + 1] == 'p' || p[k + 1] == 'P')
        }

        private fun hasRangeEndAfter(from: Int): Boolean {
            var k = from
            while (k < p.length && isPatternWhitespace(p[k])) k++
            return k < p.length && p[k] != ']'
        }

        private fun parseBracketSet(): SetData {
            skipWhitespace()
            require(pos < p.length && p[pos] == '[') { "A UnicodeSet pattern must start with '[': \"$p\"" }
            pos++
            var negate = false
            if (pos < p.length && p[pos] == '^') {
                negate = true
                pos++
            }
            var result = IntArray(0)
            var strings = LinkedHashSet<String>()
            var pendingOp: Char? = null
            var lastLiteral = -1
            var lastWasSet = false

            fun applySet(rhsRanges: IntArray, rhsStrings: List<String> = emptyList()) {
                when (pendingOp) {
                    '&' -> {
                        result = intersect(result, rhsRanges)
                        strings = LinkedHashSet(strings.filter { it in rhsStrings })
                    }
                    '-' -> {
                        result = subtract(result, rhsRanges)
                        strings.removeAll(rhsStrings.toSet())
                    }
                    else -> {
                        result = UnicodePropertySupport.union(result, rhsRanges)
                        strings.addAll(rhsStrings)
                    }
                }
                pendingOp = null
                lastLiteral = -1
                lastWasSet = true
            }

            while (true) {
                skipWhitespace()
                require(pos < p.length) { "Unterminated UnicodeSet: \"$p\"" }
                val c = p[pos]
                when {
                    c == ']' -> {
                        require(pendingOp == null) {
                            "Missing operand after '$pendingOp' in UnicodeSet: \"$p\""
                        }
                        pos++
                        break
                    }
                    p.startsWith("[:", pos) -> applySet(parsePropertyBracket())
                    c == '[' -> {
                        val inner = parseBracketSet()
                        applySet(inner.ranges, inner.strings)
                    }
                    c == '\\' && pos + 1 < p.length && (p[pos + 1] == 'p' || p[pos + 1] == 'P') ->
                        applySet(parsePropertyEscape())
                    c == '$' && variables.isNotEmpty() -> {
                        val resolved = parseVariableRef()
                        if (resolved != null) {
                            applySet(resolved.ranges, resolved.strings)
                        } else {
                            require(pendingOp == null) {
                                "Set expected after '$pendingOp' operator in UnicodeSet: \"$p\""
                            }
                            pos++
                            result = UnicodePropertySupport.union(result, intArrayOf('$'.code, '$'.code))
                            lastLiteral = '$'.code
                            lastWasSet = false
                        }
                    }
                    (c == '&' || c == '-') && lastWasSet && nextNonWsStartsSetOperand(pos + 1) -> {
                        pendingOp = c
                        pos++
                        lastWasSet = false
                    }
                    c == '-' && lastLiteral >= 0 && hasRangeEndAfter(pos + 1) -> {
                        pos++
                        skipWhitespace()
                        require(!nextNonWsStartsSetOperand(pos)) {
                            "Char expected after range '-' operator in UnicodeSet: \"$p\""
                        }
                        val end = literal()
                        require(end >= lastLiteral) { "Invalid range in UnicodeSet: \"$p\"" }
                        result = UnicodePropertySupport.union(result, intArrayOf(lastLiteral, end))
                        lastLiteral = -1
                        lastWasSet = false
                    }
                    c == '{' -> {
                        if (!allowStrings) {
                            throw IllegalArgumentException("UnicodeSet strings are not supported: \"$p\"")
                        }
                        val str = parseBraceString()
                        val cpCount = countCodePoints(str)
                        if (cpCount == 1) {
                            val cp = Normalizer2.codePointAt(str, 0)
                            result = UnicodePropertySupport.union(result, intArrayOf(cp, cp))
                        } else {
                            strings.add(str)
                        }
                        lastLiteral = -1
                        lastWasSet = false
                    }
                    else -> {
                        require(pendingOp == null) {
                            "Set expected after '$pendingOp' operator in UnicodeSet: \"$p\""
                        }
                        val cp = literal()
                        result = UnicodePropertySupport.union(result, intArrayOf(cp, cp))
                        lastLiteral = cp
                        lastWasSet = false
                    }
                }
            }
            val finalRanges = if (negate) UnicodePropertySupport.complement(result) else result
            val sortedStrings = strings.sortedWith(compareByDescending<String> { it.length }.thenBy { it })
            return SetData(finalRanges, sortedStrings)
        }

        private fun parseVariableRef(): SetData? {
            // Longest matching variable name after '$'
            val start = pos + 1
            var end = start
            while (end < p.length && (p[end].isLetterOrDigit() || p[end] == '_')) end++
            while (end > start) {
                val candidate = p.substring(start, end)
                val found = variables[candidate]
                if (found != null) {
                    pos = end
                    return found
                }
                end--
            }
            return null
        }

        private fun parseBraceString(): String {
            pos++ // consume '{'
            val sb = StringBuilder()
            while (pos < p.length && p[pos] != '}') {
                if (isPatternWhitespace(p[pos])) {
                    pos++
                    continue
                }
                val cp = literal()
                appendCodePoint(sb, cp)
            }
            require(pos < p.length && p[pos] == '}') { "Unterminated '{...}' string element in UnicodeSet: \"$p\"" }
            pos++
            return sb.toString()
        }

        fun literal(): Int {
            val c = p[pos]
            if (c != '\\') {
                val cp = Normalizer2.codePointAt(p, pos)
                pos += Normalizer2.charCount(cp)
                return cp
            }
            pos++
            require(pos < p.length) { "Dangling escape in UnicodeSet: \"$p\"" }
            val e = p[pos++]
            return when (e) {
                'u' -> hex(4)
                'U' -> hex(8)
                'x' -> if (pos < p.length && p[pos] == '{') {
                    val close = p.indexOf('}', pos)
                    require(close > pos + 1) { "Bad \\x{...} escape in UnicodeSet: \"$p\"" }
                    p.substring(pos + 1, close).toInt(16).also { pos = close + 1 }
                } else {
                    hex(2)
                }
                't' -> '\t'.code
                'n' -> '\n'.code
                'r' -> '\r'.code
                'N' -> {
                    require(pos < p.length && p[pos] == '{') { "Expected '{' after \\N in UnicodeSet: \"$p\"" }
                    val close = p.indexOf('}', pos + 1)
                    require(close > pos + 1) { "Unterminated \\N{...} in UnicodeSet: \"$p\"" }
                    val name = p.substring(pos + 1, close)
                    pos = close + 1
                    val src = ICUTransliterators.currentSource()
                        ?: throw UnsupportedOperationException(
                            "Unicode \\N{...} character names require kucene-analysis-icu-translit: \"$p\"",
                        )
                    val cp = src.codePointForName(name)
                    require(cp >= 0) { "Unknown Unicode character name \"$name\" in UnicodeSet: \"$p\"" }
                    cp
                }
                else -> Normalizer2.codePointAt(p, pos - 1).also { pos += Normalizer2.charCount(it) - 1 }
            }
        }

        fun hex(n: Int): Int {
            require(pos + n <= p.length) { "Short hex escape in UnicodeSet: \"$p\"" }
            return p.substring(pos, pos + n).toInt(16).also {
                require(it <= 0x10FFFF) { "Code point out of range in UnicodeSet: \"$p\"" }
                pos += n
            }
        }
    }

    internal companion object {
        fun fromRanges(ranges: IntArray, strings: List<String> = emptyList()): UnicodeSet =
            UnicodeSet(ranges, strings)

        fun parse(
            pattern: String,
            variables: Map<String, SetData> = emptyMap(),
            allowStrings: Boolean = true,
        ): UnicodeSet = UnicodeSet(parseData(pattern, variables, allowStrings))

        private fun parseData(
            pattern: String,
            variables: Map<String, SetData>,
            allowStrings: Boolean,
        ): SetData {
            val parser = Parser(pattern, variables, allowStrings)
            val set = parser.parseTopLevel()
            parser.skipWhitespace()
            require(parser.pos == pattern.length) {
                "Unexpected text after the set at ${parser.pos} in \"$pattern\""
            }
            return set
        }

        private fun countCodePoints(s: String): Int {
            var i = 0
            var count = 0
            while (i < s.length) {
                val cp = Normalizer2.codePointAt(s, i)
                i += Normalizer2.charCount(cp)
                count++
            }
            return count
        }

        private fun appendCodePoint(sb: StringBuilder, cp: Int) {
            if (cp < 0x10000) {
                sb.append(cp.toChar())
            } else {
                val u = cp - 0x10000
                sb.append(((u ushr 10) + 0xD800).toChar())
                sb.append(((u and 0x3FF) + 0xDC00).toChar())
            }
        }

        fun union(a: IntArray, b: IntArray): IntArray = UnicodePropertySupport.union(a, b)

        fun complement(a: IntArray): IntArray = UnicodePropertySupport.complement(a)

        fun subtract(a: IntArray, b: IntArray): IntArray {
            if (a.isEmpty() || b.isEmpty()) return a
            val out = ArrayList<Int>(a.size)
            var j = 0
            var i = 0
            while (i < a.size) {
                var start = a[i]
                val end = a[i + 1]
                while (j < b.size && b[j + 1] < start) j += 2
                var k = j
                while (k < b.size && b[k] <= end) {
                    val bs = b[k]
                    val be = b[k + 1]
                    if (bs > start) {
                        out.add(start)
                        out.add(bs - 1)
                    }
                    start = be + 1
                    if (start > end) break
                    k += 2
                }
                if (start <= end) {
                    out.add(start)
                    out.add(end)
                }
                i += 2
            }
            return out.toIntArray()
        }

        fun intersect(a: IntArray, b: IntArray): IntArray {
            if (a.isEmpty() || b.isEmpty()) return IntArray(0)
            val out = ArrayList<Int>(minOf(a.size, b.size))
            var i = 0
            var j = 0
            while (i < a.size && j < b.size) {
                val lo = maxOf(a[i], b[j])
                val hi = minOf(a[i + 1], b[j + 1])
                if (lo <= hi) {
                    val sz = out.size
                    if (sz > 0 && lo <= out[sz - 1] + 1) {
                        if (hi > out[sz - 1]) out[sz - 1] = hi
                    } else {
                        out.add(lo)
                        out.add(hi)
                    }
                }
                if (a[i + 1] < b[j + 1]) i += 2 else j += 2
            }
            return out.toIntArray()
        }
    }
}
