package com.oddlyclever.kucene.analysis

/**
 * Character filter that strips HTML tags, comments, processing instructions, CDATA wrappers,
 * `<script>`/`<style>` blocks, and HTML character references while preserving accurate original
 * character offsets, matching Apache Lucene's `HTMLStripCharFilter`.
 *
 * Lucene's `java.io.Reader`-based `read(char[], int, int)` streaming API is intentionally omitted
 * because Kucene operates on [String] values via [filter] (RAD-0002).
 */
public class HTMLStripCharFilter(
    escapedTags: Set<String>? = null,
) : CharFilter {
    private val escapedOtherTags: Set<String>?
    private val escapeBR: Boolean
    private val escapeSCRIPT: Boolean
    private val escapeSTYLE: Boolean

    init {
        var br = false
        var script = false
        var style = false
        var other: MutableSet<String>? = null
        if (escapedTags != null) {
            for (tag in escapedTags) {
                when (tag.lowercase()) {
                    "br" -> br = true
                    "script" -> script = true
                    "style" -> style = true
                    else -> (other ?: HashSet<String>(16).also { other = it }).add(tag.lowercase())
                }
            }
        }
        this.escapeBR = br
        this.escapeSCRIPT = script
        this.escapeSTYLE = style
        this.escapedOtherTags = other
    }

    override fun filter(input: String): FilteredText {
        val offsets = OffsetCorrectionBuilder()
        val out = StringBuilder(input.length)
        var cumulativeDiff = 0
        var i = 0
        val n = input.length

        fun recordExcluded(inputStart: Int, inputEnd: Int) {
            cumulativeDiff += inputEnd - inputStart
            offsets.addOffCorrectMap(out.length, cumulativeDiff)
        }

        fun recordSubstituted(inputStart: Int, inputEnd: Int, replLen: Int) {
            cumulativeDiff += (inputEnd - inputStart) - replLen
            offsets.addOffCorrectMap(out.length + replLen, cumulativeDiff)
        }

        while (i < n) {
            val ch = input[i]
            if (ch == '&') {
                val next = tryConsumeEntityOrNumericRef(input, i, out) { inputLen, replLen ->
                    cumulativeDiff += inputLen - replLen
                    offsets.addOffCorrectMap(out.length + replLen, cumulativeDiff)
                }
                if (next >= 0) {
                    i = next
                    continue
                }
                out.append(ch)
                i++
            } else if (ch == '<') {
                val handled = tryConsumeTagOrConstruct(
                    input = input,
                    start = i,
                    out = out,
                    recordExcluded = ::recordExcluded,
                    recordSubstituted = ::recordSubstituted,
                )
                if (handled >= 0) {
                    i = handled
                    continue
                }
                out.append(ch)
                i++
            } else {
                out.append(ch)
                i++
            }
        }
        return offsets.build(out.toString())
    }

    private fun tryConsumeEntityOrNumericRef(
        s: String,
        ampIndex: Int,
        out: StringBuilder,
        onMatch: (inputLen: Int, replLen: Int) -> Unit,
    ): Int {
        val n = s.length
        val p = ampIndex + 1
        if (p >= n) return -1

        if (s[p] == '#') {
            val surrogateEnd = tryConsumeSurrogatePairRef(s, p + 1, out)
            if (surrogateEnd >= 0) {
                onMatch(surrogateEnd - ampIndex, 2)
                return surrogateEnd
            }
            val numStart = p + 1
            if (numStart >= n) return -1
            val cp: Int
            var endNum: Int
            if (s[numStart] == 'x' || s[numStart] == 'X') {
                endNum = numStart + 1
                while (endNum < n && isHexDigit(s[endNum])) endNum++
                val matchLen = endNum - numStart
                if (matchLen <= 1 || matchLen > 6) return -1
                cp = s.substring(numStart + 1, endNum).toIntOrNull(16) ?: return -1
            } else if (s[numStart] in '0'..'9') {
                endNum = numStart
                while (endNum < n && s[endNum] in '0'..'9') endNum++
                val matchLen = endNum - numStart
                if (matchLen > 7) return -1
                cp = s.substring(numStart, endNum).toIntOrNull(10) ?: return -1
            } else {
                return -1
            }
            if (cp > 0x10FFFF) return -1
            val finalPos = when {
                endNum < n && s[endNum] == ';' -> endNum + 1
                endNum == n -> n
                else -> return -1
            }
            val repl = codePointToString(cp)
            onMatch(finalPos - ampIndex, repl.length)
            out.append(repl)
            return finalPos
        }

        // Named character entity: find longest matching entity name.
        var matchedLen = -1
        var matchedChar = '\u0000'
        val limit = minOf(n, p + MAX_ENTITY_NAME_LEN)
        for (len in limit - p downTo 1) {
            val name = s.substring(p, p + len)
            val entity = HTML_ENTITIES[name]
            if (entity != null) {
                matchedLen = len
                matchedChar = entity
                break
            }
        }
        if (matchedLen < 0) return -1
        val afterName = p + matchedLen
        val finalPos = when {
            afterName < n && s[afterName] == ';' -> afterName + 1
            afterName == n -> n
            else -> return -1
        }
        onMatch(finalPos - ampIndex, 1)
        out.append(matchedChar)
        return finalPos
    }

    private fun tryConsumeSurrogatePairRef(
        s: String,
        firstRefStart: Int,
        out: StringBuilder,
    ): Int {
        val n = s.length
        val high: Int
        var p = firstRefStart
        if (p + 5 <= n && (s[p] == 'x' || s[p] == 'X') &&
            (s[p + 1] == 'd' || s[p + 1] == 'D') &&
            (s[p + 2] in "89aAbB") &&
            isHexDigit(s[p + 3]) && isHexDigit(s[p + 4])
        ) {
            high = s.substring(p + 1, p + 5).toInt(16)
            p += 5
        } else if (p + 5 <= n && s[p] == '5' && (s[p + 1] == '5' || s[p + 1] == '6') &&
            s[p + 2] in '0'..'9' && s[p + 3] in '0'..'9' && s[p + 4] in '0'..'9'
        ) {
            high = s.substring(p, p + 5).toInt()
            if (high !in 0xD800..0xDBFF) return -1
            p += 5
        } else {
            return -1
        }

        if (p + 3 > n || s[p] != ';' || s[p + 1] != '&' || s[p + 2] != '#') return -1
        p += 3

        val low: Int
        if (p + 5 <= n && (s[p] == 'x' || s[p] == 'X') &&
            (s[p + 1] == 'd' || s[p + 1] == 'D') &&
            (s[p + 2] in 'c'..'f' || s[p + 2] in 'C'..'F') &&
            isHexDigit(s[p + 3]) && isHexDigit(s[p + 4])
        ) {
            low = s.substring(p + 1, p + 5).toInt(16)
            p += 5
        } else if (p + 5 <= n && s[p] == '5' && (s[p + 1] == '6' || s[p + 1] == '7') &&
            s[p + 2] in '0'..'9' && s[p + 3] in '0'..'9' && s[p + 4] in '0'..'9'
        ) {
            low = s.substring(p, p + 5).toInt()
            if (low !in 0xDC00..0xDFFF) return -1
            p += 5
        } else {
            return -1
        }

        if (p >= n || s[p] != ';') return -1
        out.append(high.toChar())
        out.append(low.toChar())
        return p + 1
    }

    private inline fun tryConsumeTagOrConstruct(
        input: String,
        start: Int,
        out: StringBuilder,
        recordExcluded: (Int, Int) -> Unit,
        recordSubstituted: (Int, Int, Int) -> Unit,
    ): Int {
        val n = input.length
        var p = start + 1
        if (p >= n) return -1

        // 1. Processing instruction: <? ... [/?]>
        if (input[p] == '?') {
            val piEnd = findProcessingInstructionEnd(input, p + 1)
            if (piEnd >= 0) {
                recordExcluded(start, piEnd)
                return piEnd
            }
            return -1
        }

        // 2. Bang constructs: <!-- comment -->, <![CDATA[...]]>, <!DOCTYPE ...>
        if (input[p] == '!') {
            p++
            if (p >= n) return -1
            if (input.startsWith("--", p)) {
                val cEnd = skipHtmlComment(input, p + 2)
                recordExcluded(start, cEnd)
                return cEnd
            }
            if (input.startsWith("[CDATA[", p)) {
                val cdataBodyStart = p + 7
                recordExcluded(start, cdataBodyStart)
                val closeIdx = input.indexOf("]]>", cdataBodyStart)
                if (closeIdx < 0) {
                    out.append(input, cdataBodyStart, n)
                    return n
                }
                out.append(input, cdataBodyStart, closeIdx)
                recordExcluded(closeIdx, closeIdx + 3)
                return closeIdx + 3
            }
            val bangEnd = skipBangDeclaration(input, p)
            if (bangEnd >= 0) {
                recordExcluded(start, bangEnd)
                return bangEnd
            }
            return -1
        }

        // 3. End tag: </ ... >
        if (input[p] == '/') {
            p++
            while (p < n && input[p].isWhitespace()) p++
            if (p >= n) return -1

            if (matchesIgnoreCaseWord(input, p, "br")) {
                var q = p + 2
                while (q < n && input[q].isWhitespace()) q++
                if (q < n && input[q] == '>') {
                    val end = q + 1
                    if (escapeBR) {
                        out.append(input, start, end)
                    } else {
                        recordSubstituted(start, end, 1)
                        out.append('\n')
                    }
                    return end
                }
            }

            val nameEnd = scanNameEnd(input, p)
            if (nameEnd < 0) return -1
            val tagLower = input.substring(p, nameEnd).lowercase()
            val isEscaped = escapedOtherTags != null && tagLower in escapedOtherTags
            val isInline = tagLower in INLINE_ELEMENTS

            var q = nameEnd
            while (q < n && input[q].isWhitespace()) q++
            if (q == n && nameEnd == n) {
                if (!isEscaped) {
                    recordExcluded(start, n)
                    return n
                }
                return -1
            }
            if (q < n && input[q] == '>') {
                val end = q + 1
                when {
                    isEscaped -> out.append(input, start, end)
                    isInline -> recordExcluded(start, end)
                    else -> {
                        recordSubstituted(start, end, 1)
                        out.append('\n')
                    }
                }
                return end
            }
            return -1
        }

        // 4. Start tag (allow leading whitespace after '<')
        while (p < n && input[p].isWhitespace()) p++
        if (p >= n) return -1

        if (matchesOpenTagWord(input, p, "br")) {
            val openEnd = scanOpenTagEnd(input, p + 2)
            if (openEnd >= 0) {
                if (escapeBR) {
                    out.append(input, start, openEnd)
                } else {
                    recordSubstituted(start, openEnd, 1)
                    out.append('\n')
                }
                return openEnd
            }
            return -1
        }

        if (matchesOpenTagWord(input, p, "script")) {
            val openEnd = scanOpenTagEnd(input, p + 6, allowSelfClosing = false)
            if (openEnd >= 0) {
                val bodyEnd = scanScriptOrStyleClose(input, openEnd, "script")
                if (escapeSCRIPT) {
                    out.append(input, start, openEnd)
                    if (bodyEnd.closeStart >= n) {
                        recordExcluded(openEnd, n)
                        return n
                    }
                    recordExcluded(openEnd, bodyEnd.closeStart)
                    out.append(input, bodyEnd.closeStart, bodyEnd.closeEnd)
                    return bodyEnd.closeEnd
                } else {
                    if (bodyEnd.closeEnd >= n && bodyEnd.closeStart >= n) {
                        recordExcluded(start, n)
                        return n
                    }
                    recordSubstituted(start, bodyEnd.closeEnd, 1)
                    out.append('\n')
                    return bodyEnd.closeEnd
                }
            }
            return -1
        }

        if (matchesOpenTagWord(input, p, "style")) {
            val openEnd = scanOpenTagEnd(input, p + 5, allowSelfClosing = false)
            if (openEnd >= 0) {
                val bodyEnd = scanScriptOrStyleClose(input, openEnd, "style")
                if (escapeSTYLE) {
                    out.append(input, start, openEnd)
                    if (bodyEnd.closeStart >= n) {
                        recordExcluded(openEnd, n)
                        return n
                    }
                    recordExcluded(openEnd, bodyEnd.closeStart)
                    out.append(input, bodyEnd.closeStart, bodyEnd.closeEnd)
                    return bodyEnd.closeEnd
                } else {
                    if (bodyEnd.closeEnd >= n && bodyEnd.closeStart >= n) {
                        recordExcluded(start, n)
                        return n
                    }
                    recordSubstituted(start, bodyEnd.closeEnd, 1)
                    out.append('\n')
                    return bodyEnd.closeEnd
                }
            }
            return -1
        }

        val nameEnd = scanNameEnd(input, p)
        if (nameEnd < 0) return -1
        val tagLower = input.substring(p, nameEnd).lowercase()
        val isEscaped = escapedOtherTags != null && tagLower in escapedOtherTags
        val isInline = tagLower in INLINE_ELEMENTS

        if (nameEnd == n) {
            if (!isEscaped) {
                recordExcluded(start, n)
                return n
            }
            return -1
        }

        val openEnd = scanOpenTagEnd(input, nameEnd)
        if (openEnd >= 0) {
            when {
                isEscaped -> out.append(input, start, openEnd)
                isInline -> recordExcluded(start, openEnd)
                else -> {
                    recordSubstituted(start, openEnd, 1)
                    out.append('\n')
                }
            }
            return openEnd
        }
        return -1
    }

    private data class ScriptStyleClose(val closeStart: Int, val closeEnd: Int)

    private fun scanScriptOrStyleClose(s: String, start: Int, tag: String): ScriptStyleClose {
        val n = s.length
        var p = start
        while (p < n) {
            if (s[p] == '<') {
                if (s.startsWith("<!--", p)) {
                    p = skipScriptStyleComment(s, p + 4)
                    continue
                }
                if (p + 1 < n && s[p + 1] == '/') {
                    var q = p + 2
                    while (q < n && s[q].isWhitespace()) q++
                    if (matchesIgnoreCaseWord(s, q, tag)) {
                        var r = q + tag.length
                        while (r < n && s[r].isWhitespace()) r++
                        if (r < n && s[r] == '>') {
                            return ScriptStyleClose(p, r + 1)
                        }
                    }
                }
            }
            p++
        }
        return ScriptStyleClose(n, n)
    }

    private fun skipScriptStyleComment(s: String, afterOpen: Int): Int {
        val n = s.length
        var p = afterOpen
        while (p < n) {
            when {
                s.startsWith("-->", p) -> return p + 3
                s.startsWith("<!--#", p) -> p = skipServerSideInclude(s, p + 5)
                s[p] == '\'' -> p = skipQuotedString(s, p, '\'')
                s[p] == '"' -> p = skipQuotedString(s, p, '"')
                else -> p++
            }
        }
        return n
    }

    private fun skipHtmlComment(s: String, afterOpen: Int): Int {
        val n = s.length
        var p = afterOpen
        while (p < n) {
            when {
                s.startsWith("-->", p) -> return p + 3
                s.startsWith("<!--#", p) -> p = skipServerSideInclude(s, p + 5)
                else -> p++
            }
        }
        return n
    }

    private fun skipServerSideInclude(s: String, afterPrefix: Int): Int {
        val n = s.length
        var p = afterPrefix
        while (p < n) {
            when {
                s.startsWith("-->", p) -> return p + 3
                s[p] == '\'' -> p = skipQuotedString(s, p, '\'')
                s[p] == '"' -> p = skipQuotedString(s, p, '"')
                else -> p++
            }
        }
        return n
    }

    private fun skipQuotedString(s: String, quoteIdx: Int, quote: Char): Int {
        val n = s.length
        var p = quoteIdx + 1
        while (p < n) {
            if (s[p] == '\\' && p + 1 < n) {
                p += 2
            } else if (s[p] == quote) {
                return p + 1
            } else {
                p++
            }
        }
        return n
    }

    private fun skipBangDeclaration(s: String, afterBang: Int): Int {
        val n = s.length
        var p = afterBang
        while (p < n) {
            if (s[p] == '>') return p + 1
            p++
        }
        return -1
    }

    private fun findProcessingInstructionEnd(s: String, afterQuestion: Int): Int {
        val n = s.length
        var p = afterQuestion
        while (p + 1 < n) {
            if (s[p] == '>') return -1
            if ((s[p] == '/' || s[p] == '?') && s[p + 1] == '>') return p + 2
            p++
        }
        return -1
    }

    private fun scanOpenTagEnd(
        s: String,
        afterName: Int,
        allowSelfClosing: Boolean = true,
    ): Int {
        val n = s.length
        var p = afterName
        if (p >= n) return -1
        if (s[p] == '>') return p + 1
        if (allowSelfClosing && s[p] == '/' && p + 1 < n && s[p + 1] == '>') return p + 2
        if (s[p] == '=') {
            p++
            while (p < n && s[p].isWhitespace()) p++
        }

        while (p < n) {
            val ch = s[p]
            if (ch == '>') return p + 1
            if (allowSelfClosing && ch == '/' && p + 1 < n && s[p + 1] == '>') {
                return p + 2
            }
            if (ch == '<') {
                if (s.startsWith("<!--#", p)) {
                    p = skipServerSideInclude(s, p + 5)
                    continue
                }
                return -1
            }
            if (ch.isWhitespace()) {
                var q = p
                while (q < n && s[q].isWhitespace()) q++
                val attrEnd = if (q < n) scanNameEnd(s, q) else -1
                if (attrEnd > q) {
                    var r = attrEnd
                    while (r < n && s[r].isWhitespace()) r++
                    if (r < n && s[r] == '=') {
                        r++
                        while (r < n && s[r].isWhitespace()) r++
                        if (r < n && (s[r] == '\'' || s[r] == '"')) {
                            p = skipQuotedAttribute(s, r, s[r])
                            continue
                        }
                    }
                }
                p = q
                continue
            }
            p++
        }
        return -1
    }

    private fun skipQuotedAttribute(s: String, quoteIdx: Int, quote: Char): Int {
        val n = s.length
        var p = quoteIdx + 1
        while (p < n) {
            if (s[p] == '\\' && p + 1 < n && s[p + 1] == quote) {
                p += 2
            } else if (s[p] == quote) {
                return p + 1
            } else {
                p++
            }
        }
        return n
    }

    private fun matchesOpenTagWord(s: String, pos: Int, word: String): Boolean {
        if (!matchesIgnoreCaseWord(s, pos, word)) return false
        val after = pos + word.length
        return after >= s.length || !isNameContinue(s[after])
    }

    private fun matchesIgnoreCaseWord(s: String, pos: Int, word: String): Boolean {
        if (pos + word.length > s.length) return false
        for (i in word.indices) {
            if (s[pos + i].lowercaseChar() != word[i]) return false
        }
        return true
    }

    private fun scanNameEnd(s: String, start: Int): Int {
        if (start >= s.length || !isNameStart(s[start])) return -1
        var p = start + 1
        while (p < s.length && isNameContinue(s[p])) p++
        return p
    }

    private fun isNameStart(ch: Char): Boolean =
        ch == ':' || ch == '_' || ch.isLetter()

    private fun isNameContinue(ch: Char): Boolean =
        ch == '-' || ch == '.' || ch == ':' || ch == '_' || ch.isLetterOrDigit() ||
            ch.category == CharCategory.NON_SPACING_MARK ||
            ch.category == CharCategory.COMBINING_SPACING_MARK

    private fun isHexDigit(ch: Char): Boolean =
        ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'

    private fun codePointToString(cp: Int): String = when {
        cp in 0xD800..0xDFFF -> "\uFFFD"
        cp < 0x10000 -> cp.toChar().toString()
        else -> {
            val u = cp - 0x10000
            val high = (0xD800 + (u ushr 10)).toChar()
            val low = (0xDC00 + (u and 0x3FF)).toChar()
            charArrayOf(high, low).concatToString()
        }
    }

    private companion object {
        const val MAX_ENTITY_NAME_LEN = 8

        val INLINE_ELEMENTS: Set<String> = setOf(
            "a", "b", "i", "q", "s", "u",
            "abbr", "acronym", "basefont", "bdo", "big", "cite", "code", "dfn",
            "em", "font", "img", "input", "kbd", "label", "samp", "select",
            "small", "span", "strike", "strong", "sub", "sup", "textarea", "tt", "var",
        )

        val HTML_ENTITIES: Map<String, Char> = mapOf(
    "AElig" to '\u00C6',
    "Aacute" to '\u00C1',
    "Acirc" to '\u00C2',
    "Agrave" to '\u00C0',
    "Alpha" to '\u0391',
    "Aring" to '\u00C5',
    "Atilde" to '\u00C3',
    "Auml" to '\u00C4',
    "Beta" to '\u0392',
    "Ccedil" to '\u00C7',
    "Chi" to '\u03A7',
    "Dagger" to '\u2021',
    "Delta" to '\u0394',
    "ETH" to '\u00D0',
    "Eacute" to '\u00C9',
    "Ecirc" to '\u00CA',
    "Egrave" to '\u00C8',
    "Epsilon" to '\u0395',
    "Eta" to '\u0397',
    "Euml" to '\u00CB',
    "Gamma" to '\u0393',
    "Iacute" to '\u00CD',
    "Icirc" to '\u00CE',
    "Igrave" to '\u00CC',
    "Iota" to '\u0399',
    "Iuml" to '\u00CF',
    "Kappa" to '\u039A',
    "Lambda" to '\u039B',
    "Mu" to '\u039C',
    "Ntilde" to '\u00D1',
    "Nu" to '\u039D',
    "OElig" to '\u0152',
    "Oacute" to '\u00D3',
    "Ocirc" to '\u00D4',
    "Ograve" to '\u00D2',
    "Omega" to '\u03A9',
    "Omicron" to '\u039F',
    "Oslash" to '\u00D8',
    "Otilde" to '\u00D5',
    "Ouml" to '\u00D6',
    "Phi" to '\u03A6',
    "Pi" to '\u03A0',
    "Prime" to '\u2033',
    "Psi" to '\u03A8',
    "Rho" to '\u03A1',
    "Scaron" to '\u0160',
    "Sigma" to '\u03A3',
    "THORN" to '\u00DE',
    "Tau" to '\u03A4',
    "Theta" to '\u0398',
    "Uacute" to '\u00DA',
    "Ucirc" to '\u00DB',
    "Ugrave" to '\u00D9',
    "Upsilon" to '\u03A5',
    "Uuml" to '\u00DC',
    "Xi" to '\u039E',
    "Yacute" to '\u00DD',
    "Yuml" to '\u0178',
    "Zeta" to '\u0396',
    "aacute" to '\u00E1',
    "acirc" to '\u00E2',
    "acute" to '\u00B4',
    "aelig" to '\u00E6',
    "agrave" to '\u00E0',
    "alefsym" to '\u2135',
    "alpha" to '\u03B1',
    "amp" to '\u0026',
    "AMP" to '\u0026',
    "and" to '\u2227',
    "ang" to '\u2220',
    "apos" to '\u0027',
    "aring" to '\u00E5',
    "asymp" to '\u2248',
    "atilde" to '\u00E3',
    "auml" to '\u00E4',
    "bdquo" to '\u201E',
    "beta" to '\u03B2',
    "brvbar" to '\u00A6',
    "bull" to '\u2022',
    "cap" to '\u2229',
    "ccedil" to '\u00E7',
    "cedil" to '\u00B8',
    "cent" to '\u00A2',
    "chi" to '\u03C7',
    "circ" to '\u02C6',
    "clubs" to '\u2663',
    "cong" to '\u2245',
    "copy" to '\u00A9',
    "COPY" to '\u00A9',
    "crarr" to '\u21B5',
    "cup" to '\u222A',
    "curren" to '\u00A4',
    "dArr" to '\u21D3',
    "dagger" to '\u2020',
    "darr" to '\u2193',
    "deg" to '\u00B0',
    "delta" to '\u03B4',
    "diams" to '\u2666',
    "divide" to '\u00F7',
    "eacute" to '\u00E9',
    "ecirc" to '\u00EA',
    "egrave" to '\u00E8',
    "empty" to '\u2205',
    "emsp" to '\u2003',
    "ensp" to '\u2002',
    "epsilon" to '\u03B5',
    "equiv" to '\u2261',
    "eta" to '\u03B7',
    "eth" to '\u00F0',
    "euml" to '\u00EB',
    "euro" to '\u20AC',
    "exist" to '\u2203',
    "fnof" to '\u0192',
    "forall" to '\u2200',
    "frac12" to '\u00BD',
    "frac14" to '\u00BC',
    "frac34" to '\u00BE',
    "frasl" to '\u2044',
    "gamma" to '\u03B3',
    "ge" to '\u2265',
    "gt" to '\u003E',
    "GT" to '\u003E',
    "hArr" to '\u21D4',
    "harr" to '\u2194',
    "hearts" to '\u2665',
    "hellip" to '\u2026',
    "iacute" to '\u00ED',
    "icirc" to '\u00EE',
    "iexcl" to '\u00A1',
    "igrave" to '\u00EC',
    "image" to '\u2111',
    "infin" to '\u221E',
    "int" to '\u222B',
    "iota" to '\u03B9',
    "iquest" to '\u00BF',
    "isin" to '\u2208',
    "iuml" to '\u00EF',
    "kappa" to '\u03BA',
    "lArr" to '\u21D0',
    "lambda" to '\u03BB',
    "lang" to '\u2329',
    "laquo" to '\u00AB',
    "larr" to '\u2190',
    "lceil" to '\u2308',
    "ldquo" to '\u201C',
    "le" to '\u2264',
    "lfloor" to '\u230A',
    "lowast" to '\u2217',
    "loz" to '\u25CA',
    "lrm" to '\u200E',
    "lsaquo" to '\u2039',
    "lsquo" to '\u2018',
    "lt" to '\u003C',
    "LT" to '\u003C',
    "macr" to '\u00AF',
    "mdash" to '\u2014',
    "micro" to '\u00B5',
    "middot" to '\u00B7',
    "minus" to '\u2212',
    "mu" to '\u03BC',
    "nabla" to '\u2207',
    "nbsp" to ' ',
    "ndash" to '\u2013',
    "ne" to '\u2260',
    "ni" to '\u220B',
    "not" to '\u00AC',
    "notin" to '\u2209',
    "nsub" to '\u2284',
    "ntilde" to '\u00F1',
    "nu" to '\u03BD',
    "oacute" to '\u00F3',
    "ocirc" to '\u00F4',
    "oelig" to '\u0153',
    "ograve" to '\u00F2',
    "oline" to '\u203E',
    "omega" to '\u03C9',
    "omicron" to '\u03BF',
    "oplus" to '\u2295',
    "or" to '\u2228',
    "ordf" to '\u00AA',
    "ordm" to '\u00BA',
    "oslash" to '\u00F8',
    "otilde" to '\u00F5',
    "otimes" to '\u2297',
    "ouml" to '\u00F6',
    "para" to '\u00B6',
    "part" to '\u2202',
    "permil" to '\u2030',
    "perp" to '\u22A5',
    "phi" to '\u03C6',
    "pi" to '\u03C0',
    "piv" to '\u03D6',
    "plusmn" to '\u00B1',
    "pound" to '\u00A3',
    "prime" to '\u2032',
    "prod" to '\u220F',
    "prop" to '\u221D',
    "psi" to '\u03C8',
    "quot" to '\"',
    "QUOT" to '\"',
    "rArr" to '\u21D2',
    "radic" to '\u221A',
    "rang" to '\u232A',
    "raquo" to '\u00BB',
    "rarr" to '\u2192',
    "rceil" to '\u2309',
    "rdquo" to '\u201D',
    "real" to '\u211C',
    "reg" to '\u00AE',
    "REG" to '\u00AE',
    "rfloor" to '\u230B',
    "rho" to '\u03C1',
    "rlm" to '\u200F',
    "rsaquo" to '\u203A',
    "rsquo" to '\u2019',
    "sbquo" to '\u201A',
    "scaron" to '\u0161',
    "sdot" to '\u22C5',
    "sect" to '\u00A7',
    "shy" to '\u00AD',
    "sigma" to '\u03C3',
    "sigmaf" to '\u03C2',
    "sim" to '\u223C',
    "spades" to '\u2660',
    "sub" to '\u2282',
    "sube" to '\u2286',
    "sum" to '\u2211',
    "sup" to '\u2283',
    "sup1" to '\u00B9',
    "sup2" to '\u00B2',
    "sup3" to '\u00B3',
    "supe" to '\u2287',
    "szlig" to '\u00DF',
    "tau" to '\u03C4',
    "there4" to '\u2234',
    "theta" to '\u03B8',
    "thetasym" to '\u03D1',
    "thinsp" to '\u2009',
    "thorn" to '\u00FE',
    "tilde" to '\u02DC',
    "times" to '\u00D7',
    "trade" to '\u2122',
    "uArr" to '\u21D1',
    "uacute" to '\u00FA',
    "uarr" to '\u2191',
    "ucirc" to '\u00FB',
    "ugrave" to '\u00F9',
    "uml" to '\u00A8',
    "upsih" to '\u03D2',
    "upsilon" to '\u03C5',
    "uuml" to '\u00FC',
    "weierp" to '\u2118',
    "xi" to '\u03BE',
    "yacute" to '\u00FD',
    "yen" to '\u00A5',
    "yuml" to '\u00FF',
    "zeta" to '\u03B6',
    "zwj" to '\u200D',
    "zwnj" to '\u200C',
        )
    }
}
