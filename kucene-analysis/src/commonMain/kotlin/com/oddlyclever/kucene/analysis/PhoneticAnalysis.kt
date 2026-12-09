package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Encodes a string token into its phonetic representation for fuzzy/sound-alike indexing and
 * search via [PhoneticFilter].
 */
public fun interface PhoneticEncoder {
    /** Returns the phonetic key for [value], or `""` when no phonetic code applies. */
    public fun encode(value: String): String
}

/**
 * US English Soundex encoder matching Apache Commons Codec's `Soundex`.
 *
 * Keeps the leading uppercase ASCII letter, collapses consecutive equal consonant codes, optionally
 * treats `H` and `W` as silent separators ([specialCaseHW]), uses vowels as separators, and pads
 * or truncates output to 4 characters. Returns `""` when [value] contains no ASCII letters.
 */
public class Soundex(
    public val mapping: String = US_ENGLISH_MAPPING_STRING,
    public val specialCaseHW: Boolean = true,
) : PhoneticEncoder {
    init {
        require(mapping.length == 26) { "Soundex mapping must have 26 entries (A-Z)" }
    }

    override fun encode(value: String): String {
        val clean = cleanUpperLetters(value)
        if (clean.isEmpty()) return ""
        val out = charArrayOf('0', '0', '0', '0')
        out[0] = clean[0]
        var count = 1
        var lastDigit = mapChar(clean[0]) ?: SILENT_MARKER
        for (i in 1 until clean.length) {
            if (count >= out.size) break
            val ch = clean[i]
            if (specialCaseHW && (ch == 'H' || ch == 'W')) continue
            val digit = mapChar(ch) ?: continue
            if (digit != '0' && digit != lastDigit) {
                out[count++] = digit
            }
            lastDigit = digit
        }
        return out.concatToString()
    }

    private fun mapChar(ch: Char): Char? {
        val idx = ch.code - 'A'.code
        if (idx !in 0..25) {
            throw IllegalArgumentException("The character is not mapped: $ch (index=$idx)")
        }
        val mapped = mapping[idx]
        return if (mapped == SILENT_MARKER) null else mapped
    }

    public companion object {
        /** Silent marker used to omit characters in custom Soundex mappings (`'-'`). */
        public const val SILENT_MARKER: Char = '-'

        /** Default US English Soundex mapping table for `A`..`Z`. */
        public const val US_ENGLISH_MAPPING_STRING: String = "01230120022455012623010202"
    }
}

/**
 * Variable-length Refined Soundex encoder matching Apache Commons Codec's `RefinedSoundex`.
 */
public class RefinedSoundex(
    public val mapping: String = US_ENGLISH_MAPPING_STRING,
) : PhoneticEncoder {
    init {
        require(mapping.length == 26) { "RefinedSoundex mapping must have 26 entries (A-Z)" }
    }

    override fun encode(value: String): String {
        val clean = cleanUpperLetters(value)
        if (clean.isEmpty()) return ""
        val sb = StringBuilder(clean.length + 1)
        sb.append(clean[0])
        var last = '\u0000'
        for (ch in clean) {
            val idx = ch.code - 'A'.code
            if (idx !in 0..25) continue
            val current = mapping[idx]
            if (current != last) {
                sb.append(current)
                last = current
            }
        }
        return sb.toString()
    }

    public companion object {
        /** Default US English Refined Soundex mapping table for `A`..`Z`. */
        public const val US_ENGLISH_MAPPING_STRING: String = "01360240043788015936020505"
    }
}

/**
 * Classic Metaphone encoder matching Apache Commons Codec's `Metaphone`.
 */
public class Metaphone(
    public val maxCodeLen: Int = 4,
) : PhoneticEncoder {
    init {
        require(maxCodeLen >= 1) { "maxCodeLen must be >= 1, got $maxCodeLen" }
    }

    override fun encode(value: String): String {
        val upper = cleanAsciiUpperLetters(value)
        if (upper.isEmpty()) return ""
        if (upper.length == 1) return upper

        val inwd = when {
            upper.startsWith("KN") || upper.startsWith("GN") || upper.startsWith("PN") ||
                upper.startsWith("AE") || upper.startsWith("WR") -> upper.substring(1)
            upper[0] == 'X' -> "S" + upper.substring(1)
            upper.startsWith("WH") -> "W" + upper.substring(2)
            else -> upper
        }

        val wdsz = inwd.length
        val code = StringBuilder(maxCodeLen)
        var n = 0

        while (code.length < maxCodeLen && n < wdsz) {
            val symb = inwd[n]
            if (symb != 'C' && n > 0 && inwd[n - 1] == symb) {
                n++
                continue
            }
            when (symb) {
                'A', 'E', 'I', 'O', 'U' -> if (n == 0) code.append(symb)
                'B' -> if (!(n > 0 && inwd[n - 1] == 'M' && n + 1 == wdsz)) code.append('B')
                'C' -> {
                    val prevS = n > 0 && inwd[n - 1] == 'S'
                    val nextFront = n + 1 < wdsz && inwd[n + 1] in FRONT_V
                    if (!(prevS && nextFront)) {
                        when {
                            regionMatchesAt(inwd, n, "CIA") -> code.append('X')
                            nextFront -> code.append('S')
                            n > 0 && inwd[n - 1] == 'S' && n + 1 < wdsz && inwd[n + 1] == 'H' -> code.append('K')
                            n + 1 < wdsz && inwd[n + 1] == 'H' -> {
                                if (n == 0 && wdsz >= 3 && inwd[2] in VOWELS) {
                                    code.append('K')
                                } else {
                                    code.append('X')
                                }
                            }
                            else -> code.append('K')
                        }
                    }
                }
                'D' -> {
                    if (n + 2 < wdsz && inwd[n + 1] == 'G' && inwd[n + 2] in FRONT_V) {
                        code.append('J')
                        n += 2
                    } else {
                        code.append('T')
                    }
                }
                'G' -> {
                    val ghSilentMid = n + 1 < wdsz && inwd[n + 1] == 'H' && (n + 2 < wdsz && inwd[n + 2] !in VOWELS)
                    val gnEnd = n > 0 && (regionMatchesAt(inwd, n, "GN") && n + 2 == wdsz ||
                        regionMatchesAt(inwd, n, "GNED") && n + 4 == wdsz)
                    if (!ghSilentMid && !gnEnd) {
                        val hard = n > 0 && inwd[n - 1] == 'G'
                        if (n + 1 < wdsz && inwd[n + 1] in FRONT_V && !hard) {
                            code.append('J')
                        } else {
                            code.append('K')
                        }
                    }
                }
                'H' -> {
                    val afterPrevSet = n > 0 && inwd[n - 1] in VARSON
                    if (n + 1 < wdsz && !afterPrevSet && inwd[n + 1] in VOWELS) {
                        code.append('H')
                    }
                }
                'F', 'J', 'L', 'M', 'N', 'R' -> code.append(symb)
                'K' -> if (n == 0 || inwd[n - 1] != 'C') code.append('K')
                'P' -> if (n + 1 < wdsz && inwd[n + 1] == 'H') code.append('F') else code.append('P')
                'Q' -> code.append('K')
                'S' -> {
                    if (regionMatchesAt(inwd, n, "SH") || regionMatchesAt(inwd, n, "SIO") ||
                        regionMatchesAt(inwd, n, "SIA")
                    ) {
                        code.append('X')
                    } else {
                        code.append('S')
                    }
                }
                'T' -> {
                    when {
                        regionMatchesAt(inwd, n, "TIA") || regionMatchesAt(inwd, n, "TIO") -> code.append('X')
                        regionMatchesAt(inwd, n, "TH") -> code.append('0')
                        !regionMatchesAt(inwd, n, "TCH") -> code.append('T')
                    }
                }
                'V' -> code.append('F')
                'W', 'Y' -> if (n + 1 < wdsz && inwd[n + 1] in VOWELS) code.append(symb)
                'X' -> {
                    code.append('K')
                    if (code.length < maxCodeLen) code.append('S')
                }
                'Z' -> code.append('S')
            }
            n++
        }
        return if (code.length > maxCodeLen) code.substring(0, maxCodeLen) else code.toString()
    }

    private companion object {
        private val VOWELS = setOf('A', 'E', 'I', 'O', 'U')
        private val FRONT_V = setOf('E', 'I', 'Y')
        private val VARSON = setOf('C', 'S', 'P', 'T', 'G')
    }
}

/**
 * Kölner Phonetik (Cologne Phonetic) encoder for German words, matching Apache Commons Codec's
 * `ColognePhonetic`.
 */
public class ColognePhonetic : PhoneticEncoder {
    override fun encode(value: String): String {
        val pre = StringBuilder(value.length)
        for (raw in value.uppercase()) {
            when (raw) {
                in 'A'..'Z' -> pre.append(raw)
                'Ä' -> pre.append('A')
                'Ü' -> pre.append('U')
                'Ö' -> pre.append('O')
                'ß' -> pre.append('S')
            }
        }
        if (pre.isEmpty()) return ""

        val out = StringBuilder(pre.length)
        var lastChar = '-'
        var lastCode = '/'
        var right = pre.length
        var i = 0

        while (right > 0) {
            val ch = pre[i++]
            right--
            val next = if (right > 0) pre[i] else '-'

            val code: Char = when {
                ch == 'A' || ch == 'E' || ch == 'I' || ch == 'J' || ch == 'O' || ch == 'U' || ch == 'Y' -> '0'
                ch == 'H' || ch < 'A' || ch > 'Z' -> '-'
                ch == 'B' || (ch == 'P' && next != 'H') -> '1'
                (ch == 'D' || ch == 'T') && next !in CSZ -> '2'
                ch == 'F' || ch == 'P' || ch == 'V' || ch == 'W' -> '3'
                ch == 'G' || ch == 'K' || ch == 'Q' -> '4'
                ch == 'X' && lastChar !in CKQ -> {
                    if (lastCode != '4') out.append('4')
                    lastCode = '4'
                    '8'
                }
                ch == 'S' || ch == 'Z' -> '8'
                ch == 'C' -> when {
                    out.isEmpty() -> if (next in AHKLOQRUX) '4' else '8'
                    lastChar in SZ -> '8'
                    next in AHOQKU_X -> '4'
                    else -> '8'
                }
                ch == 'T' || ch == 'D' || ch == 'X' -> '8'
                ch == 'R' -> '7'
                ch == 'L' -> '5'
                ch == 'M' || ch == 'N' -> '6'
                else -> ch
            }

            if (code != '-' && ((code != lastCode && (code != '0' || out.isEmpty())) || code == '0' && out.isEmpty())) {
                if (out.isEmpty() || code != '0') {
                    out.append(code)
                }
            }
            lastChar = ch
            lastCode = code
        }
        return out.toString()
    }

    private companion object {
        private val CSZ = setOf('C', 'S', 'Z')
        private val CKQ = setOf('C', 'K', 'Q')
        private val SZ = setOf('S', 'Z')
        private val AHKLOQRUX = setOf('A', 'H', 'K', 'L', 'O', 'Q', 'R', 'U', 'X')
        private val AHOQKU_X = setOf('A', 'H', 'O', 'Q', 'U', 'K', 'X')
    }
}

/**
 * New York State Identification and Intelligence System (NYSIIS) phonetic encoder, matching Apache
 * Commons Codec's `Nysiis`.
 */
public class Nysiis(
    public val strict: Boolean = true,
) : PhoneticEncoder {
    override fun encode(value: String): String {
        val clean = cleanUpperLetters(value)
        if (clean.isEmpty()) return ""

        var work = when {
            clean.startsWith("MAC") -> "MCC" + clean.substring(3)
            clean.startsWith("KN") -> "NN" + clean.substring(2)
            clean.startsWith("K") -> "C" + clean.substring(1)
            clean.startsWith("PH") || clean.startsWith("PF") -> "FF" + clean.substring(2)
            clean.startsWith("SCH") -> "SSS" + clean.substring(3)
            else -> clean
        }

        work = when {
            work.endsWith("EE") || work.endsWith("IE") -> work.substring(0, work.length - 2) + "Y"
            work.endsWith("DT") || work.endsWith("RT") || work.endsWith("RD") ||
                work.endsWith("NT") || work.endsWith("ND") -> work.substring(0, work.length - 2) + "D"
            else -> work
        }

        val key = StringBuilder(work.length)
        key.append(work[0])
        val chars = work.toCharArray()
        var i = 1
        while (i < chars.size) {
            val next = if (i + 1 < chars.size) chars[i + 1] else ' '
            val aNext = if (i + 2 < chars.size) chars[i + 2] else ' '
            val prev = chars[i - 1]
            val curr = chars[i]
            val trans = when {
                curr == 'E' && next == 'V' -> "AF".also {
                    chars[i] = 'A'
                    chars[i + 1] = 'F'
                }
                curr == 'A' || curr == 'E' || curr == 'I' || curr == 'O' || curr == 'U' -> "A".also {
                    chars[i] = 'A'
                }
                curr == 'Q' -> "G".also { chars[i] = 'G' }
                curr == 'Z' -> "S".also { chars[i] = 'S' }
                curr == 'M' -> "N".also { chars[i] = 'N' }
                curr == 'K' -> if (next == 'N') "N".also { chars[i] = 'N' } else "C".also { chars[i] = 'C' }
                curr == 'S' && next == 'C' && aNext == 'H' -> "S".also {
                    chars[i + 1] = 'S'
                    chars[i + 2] = 'S'
                }
                curr == 'P' && next == 'H' -> "F".also {
                    chars[i] = 'F'
                    chars[i + 1] = 'F'
                }
                curr == 'H' && (!isAsciiVowel(prev) || !isAsciiVowel(next)) -> prev.toString().also {
                    chars[i] = prev
                }
                curr == 'W' && isAsciiVowel(prev) -> prev.toString().also {
                    chars[i] = prev
                }
                else -> curr.toString()
            }
            for (c in trans) {
                if (c != key[key.length - 1]) {
                    key.append(c)
                }
            }
            i++
        }

        if (key.length > 1) {
            var pos = key.length - 1
            if (key[pos] == 'S') {
                key.setLength(pos)
                pos--
            }
            if (pos >= 1 && key[pos - 1] == 'A' && key[pos] == 'Y') {
                key[pos - 1] = 'Y'
                key.setLength(pos)
            }
            if (key.length > 1 && key[key.length - 1] == 'A') {
                key.setLength(key.length - 1)
            }
        }

        val result = key.toString()
        return if (strict && result.length > 6) result.substring(0, 6) else result
    }

    private fun isAsciiVowel(c: Char): Boolean =
        c == 'A' || c == 'E' || c == 'I' || c == 'O' || c == 'U'
}

/**
 * Lawrence Philips' Double Metaphone encoder matching Apache Commons Codec's `DoubleMetaphone`.
 */
public class DoubleMetaphone(
    public var maxCodeLen: Int = 4,
) : PhoneticEncoder {
    override fun encode(value: String): String = doubleMetaphone(value, alternate = false)

    /** Encodes [value] returning the primary code (`alternate = false`) or secondary code (`true`). */
    public fun doubleMetaphone(value: String, alternate: Boolean = false): String {
        val clean = cleanDoubleMetaphoneInput(value) ?: return ""
        val slavoGermanic = isSlavoGermanic(clean)
        var index = if (isSilentStart(clean)) 1 else 0
        val result = DoubleMetaphoneResult(maxCodeLen)

        while (!result.isComplete && index <= clean.length - 1) {
            when (clean[index]) {
                'A', 'E', 'I', 'O', 'U', 'Y' -> index = handleAEIOUY(result, index)
                'B' -> {
                    result.append('P')
                    index += if (charAt(clean, index + 1) == 'B') 2 else 1
                }
                '\u00C7' -> {
                    result.append('S')
                    index++
                }
                'C' -> index = handleC(clean, result, index)
                'D' -> index = handleD(clean, result, index)
                'F' -> {
                    result.append('F')
                    index += if (charAt(clean, index + 1) == 'F') 2 else 1
                }
                'G' -> index = handleG(clean, result, index, slavoGermanic)
                'H' -> index = handleH(clean, result, index)
                'J' -> index = handleJ(clean, result, index, slavoGermanic)
                'K' -> {
                    result.append('K')
                    index += if (charAt(clean, index + 1) == 'K') 2 else 1
                }
                'L' -> index = handleL(clean, result, index)
                'M' -> {
                    result.append('M')
                    index += if (conditionM0(clean, index)) 2 else 1
                }
                'N' -> {
                    result.append('N')
                    index += if (charAt(clean, index + 1) == 'N') 2 else 1
                }
                '\u00D1' -> {
                    result.append('N')
                    index++
                }
                'P' -> index = handleP(clean, result, index)
                'Q' -> {
                    result.append('K')
                    index += if (charAt(clean, index + 1) == 'Q') 2 else 1
                }
                'R' -> index = handleR(clean, result, index, slavoGermanic)
                'S' -> index = handleS(clean, result, index, slavoGermanic)
                'T' -> index = handleT(clean, result, index)
                'V' -> {
                    result.append('F')
                    index += if (charAt(clean, index + 1) == 'V') 2 else 1
                }
                'W' -> index = handleW(clean, result, index)
                'X' -> index = handleX(clean, result, index)
                'Z' -> index = handleZ(clean, result, index, slavoGermanic)
                else -> index++
            }
        }
        return if (alternate) result.alternate() else result.primary()
    }

    private fun handleAEIOUY(result: DoubleMetaphoneResult, index: Int): Int {
        if (index == 0) result.append('A')
        return index + 1
    }

    private fun handleC(value: String, result: DoubleMetaphoneResult, index: Int): Int {
        var idx = index
        when {
            conditionC0(value, idx) -> {
                result.append('K')
                idx += 2
            }
            idx == 0 && contains(value, idx, 6, "CAESAR") -> {
                result.append('S')
                idx += 2
            }
            contains(value, idx, 2, "CH") -> idx = handleCH(value, result, idx)
            contains(value, idx, 2, "CZ") && !contains(value, idx - 2, 4, "WICZ") -> {
                result.append('S', 'X')
                idx += 2
            }
            contains(value, idx + 1, 3, "CIA") -> {
                result.append('X')
                idx += 3
            }
            contains(value, idx, 2, "CC") && !(idx == 1 && charAt(value, 0) == 'M') -> {
                return handleCC(value, result, idx)
            }
            contains(value, idx, 2, "CK", "CG", "CQ") -> {
                result.append('K')
                idx += 2
            }
            contains(value, idx, 2, "CI", "CE", "CY") -> {
                if (contains(value, idx, 3, "CIO", "CIE", "CIA")) {
                    result.append('S', 'X')
                } else {
                    result.append('S')
                }
                idx += 2
            }
            else -> {
                result.append('K')
                idx += when {
                    contains(value, idx + 1, 2, " C", " Q", " G") -> 3
                    contains(value, idx + 1, 1, "C", "K", "Q") &&
                        !contains(value, idx + 1, 2, "CE", "CI") -> 2
                    else -> 1
                }
            }
        }
        return idx
    }

    private fun handleCC(value: String, result: DoubleMetaphoneResult, index: Int): Int {
        return if (contains(value, index + 2, 1, "I", "E", "H") &&
            !contains(value, index + 2, 2, "HU")
        ) {
            if ((index == 1 && charAt(value, index - 1) == 'A') ||
                contains(value, index - 1, 5, "UCCEE", "UCCES")
            ) {
                result.append("KS")
            } else {
                result.append('X')
            }
            index + 3
        } else {
            result.append('K')
            index + 2
        }
    }

    private fun handleCH(value: String, result: DoubleMetaphoneResult, index: Int): Int {
        return when {
            index > 0 && contains(value, index, 4, "CHAE") -> {
                result.append('K', 'X')
                index + 2
            }
            conditionCH0(value, index) -> {
                result.append('K')
                index + 2
            }
            conditionCH1(value, index) -> {
                result.append('K')
                index + 2
            }
            else -> {
                if (index > 0) {
                    if (contains(value, 0, 2, "MC")) {
                        result.append('K')
                    } else {
                        result.append('X', 'K')
                    }
                } else {
                    result.append('X')
                }
                index + 2
            }
        }
    }

    private fun handleD(value: String, result: DoubleMetaphoneResult, index: Int): Int {
        return when {
            contains(value, index, 2, "DG") -> {
                if (contains(value, index + 2, 1, "I", "E", "Y")) {
                    result.append('J')
                    index + 3
                } else {
                    result.append("TK")
                    index + 2
                }
            }
            contains(value, index, 2, "DT", "DD") -> {
                result.append('T')
                index + 2
            }
            else -> {
                result.append('T')
                index + 1
            }
        }
    }

    private fun handleG(
        value: String,
        result: DoubleMetaphoneResult,
        index: Int,
        slavoGermanic: Boolean,
    ): Int {
        var idx = index
        when {
            charAt(value, idx + 1) == 'H' -> idx = handleGH(value, result, idx)
            charAt(value, idx + 1) == 'N' -> {
                if (idx == 1 && isVowel(charAt(value, 0)) && !slavoGermanic) {
                    result.append("KN", "N")
                } else if (!contains(value, idx + 2, 2, "EY") &&
                    charAt(value, idx + 1) != 'Y' && !slavoGermanic
                ) {
                    result.append("N", "KN")
                } else {
                    result.append("KN")
                }
                idx += 2
            }
            contains(value, idx + 1, 2, "LI") && !slavoGermanic -> {
                result.append("KL", "L")
                idx += 2
            }
            idx == 0 && (charAt(value, idx + 1) == 'Y' ||
                contains(value, idx + 1, 2, *ES_EP_EB_EL_EY_IB_IL_IN_IE_EI_ER)) -> {
                result.append('K', 'J')
                idx += 2
            }
            (contains(value, idx + 1, 2, "ER") || charAt(value, idx + 1) == 'Y') &&
                !contains(value, 0, 6, "DANGER", "RANGER", "MANGER") &&
                !contains(value, idx - 1, 1, "E", "I") &&
                !contains(value, idx - 1, 3, "RGY", "OGY") -> {
                result.append('K', 'J')
                idx += 2
            }
            contains(value, idx + 1, 1, "E", "I", "Y") ||
                contains(value, idx - 1, 4, "AGGI", "OGGI") -> {
                if (contains(value, 0, 4, "VAN ", "VON ") ||
                    contains(value, 0, 3, "SCH") ||
                    contains(value, idx + 1, 2, "ET")
                ) {
                    result.append('K')
                } else if (contains(value, idx + 1, 3, "IER")) {
                    result.append('J')
                } else {
                    result.append('J', 'K')
                }
                idx += 2
            }
            else -> {
                result.append('K')
                idx += if (charAt(value, idx + 1) == 'G') 2 else 1
            }
        }
        return idx
    }

    private fun handleGH(value: String, result: DoubleMetaphoneResult, index: Int): Int {
        var idx = index
        when {
            idx > 0 && !isVowel(charAt(value, idx - 1)) -> {
                result.append('K')
                idx += 2
            }
            idx == 0 -> {
                if (charAt(value, idx + 2) == 'I') {
                    result.append('J')
                } else {
                    result.append('K')
                }
                idx += 2
            }
            (idx > 1 && contains(value, idx - 2, 1, "B", "H", "D")) ||
                (idx > 2 && contains(value, idx - 3, 1, "B", "H", "D")) ||
                (idx > 3 && contains(value, idx - 4, 1, "B", "H")) -> idx += 2
            else -> {
                if (idx > 2 && charAt(value, idx - 1) == 'U' &&
                    contains(value, idx - 3, 1, "C", "G", "L", "R", "T")
                ) {
                    result.append('F')
                } else if (idx > 0 && charAt(value, idx - 1) != 'I') {
                    result.append('K')
                }
                idx += 2
            }
        }
        return idx
    }

    private fun handleH(value: String, result: DoubleMetaphoneResult, index: Int): Int {
        return if ((index == 0 || isVowel(charAt(value, index - 1))) && isVowel(charAt(value, index + 1))) {
            result.append('H')
            index + 2
        } else {
            index + 1
        }
    }

    private fun handleJ(
        value: String,
        result: DoubleMetaphoneResult,
        index: Int,
        slavoGermanic: Boolean,
    ): Int {
        var idx = index
        if (contains(value, idx, 4, "JOSE") || contains(value, 0, 4, "SAN ")) {
            if ((idx == 0 && charAt(value, idx + 4) == ' ') || value.length == 4 ||
                contains(value, 0, 4, "SAN ")
            ) {
                result.append('H')
            } else {
                result.append('J', 'H')
            }
            idx++
        } else {
            when {
                idx == 0 && !contains(value, idx, 4, "JOSE") -> result.append('J', 'A')
                isVowel(charAt(value, idx - 1)) && !slavoGermanic &&
                    (charAt(value, idx + 1) == 'A' || charAt(value, idx + 1) == 'O') -> result.append('J', 'H')
                idx == value.length - 1 -> result.append('J', ' ')
                !contains(value, idx + 1, 1, *L_T_K_S_N_M_B_Z) &&
                    !contains(value, idx - 1, 1, "S", "K", "L") -> result.append('J')
            }
            idx += if (charAt(value, idx + 1) == 'J') 2 else 1
        }
        return idx
    }

    private fun handleL(value: String, result: DoubleMetaphoneResult, index: Int): Int {
        return if (charAt(value, index + 1) == 'L') {
            if (conditionL0(value, index)) {
                result.appendPrimary('L')
            } else {
                result.append('L')
            }
            index + 2
        } else {
            result.append('L')
            index + 1
        }
    }

    private fun handleP(value: String, result: DoubleMetaphoneResult, index: Int): Int {
        return if (charAt(value, index + 1) == 'H') {
            result.append('F')
            index + 2
        } else {
            result.append('P')
            index + if (contains(value, index + 1, 1, "P", "B")) 2 else 1
        }
    }

    private fun handleR(
        value: String,
        result: DoubleMetaphoneResult,
        index: Int,
        slavoGermanic: Boolean,
    ): Int {
        if (index == value.length - 1 && !slavoGermanic &&
            contains(value, index - 2, 2, "IE") &&
            !contains(value, index - 4, 2, "ME", "MA")
        ) {
            result.appendAlternate('R')
        } else {
            result.append('R')
        }
        return index + if (charAt(value, index + 1) == 'R') 2 else 1
    }

    private fun handleS(
        value: String,
        result: DoubleMetaphoneResult,
        index: Int,
        slavoGermanic: Boolean,
    ): Int {
        var idx = index
        when {
            contains(value, idx - 1, 3, "ISL", "YSL") -> idx++
            idx == 0 && contains(value, idx, 5, "SUGAR") -> {
                result.append('X', 'S')
                idx++
            }
            contains(value, idx, 2, "SH") -> {
                if (contains(value, idx + 1, 4, "HEIM", "HOEK", "HOLM", "HOLZ")) {
                    result.append('S')
                } else {
                    result.append('X')
                }
                idx += 2
            }
            contains(value, idx, 3, "SIO", "SIA") || contains(value, idx, 4, "SIAN") -> {
                if (slavoGermanic) {
                    result.append('S')
                } else {
                    result.append('S', 'X')
                }
                idx += 3
            }
            (idx == 0 && contains(value, idx + 1, 1, "M", "N", "L", "W")) ||
                contains(value, idx + 1, 1, "Z") -> {
                result.append('S', 'X')
                idx += if (contains(value, idx + 1, 1, "Z")) 2 else 1
            }
            contains(value, idx, 2, "SC") -> idx = handleSC(value, result, idx)
            else -> {
                if (idx == value.length - 1 && contains(value, idx - 2, 2, "AI", "OI")) {
                    result.appendAlternate('S')
                } else {
                    result.append('S')
                }
                idx += if (contains(value, idx + 1, 1, "S", "Z")) 2 else 1
            }
        }
        return idx
    }

    private fun handleSC(value: String, result: DoubleMetaphoneResult, index: Int): Int {
        when {
            charAt(value, index + 2) == 'H' -> when {
                contains(value, index + 3, 2, "OO", "ER", "EN", "UY", "ED", "EM") -> {
                    if (contains(value, index + 3, 2, "ER", "EN")) {
                        result.append("X", "SK")
                    } else {
                        result.append("SK")
                    }
                }
                else -> {
                    if (index == 0 && !isVowel(charAt(value, 3)) && charAt(value, 3) != 'W') {
                        result.append('X', 'S')
                    } else {
                        result.append('X')
                    }
                }
            }
            contains(value, index + 2, 1, "I", "E", "Y") -> result.append('S')
            else -> result.append("SK")
        }
        return index + 3
    }

    private fun handleT(value: String, result: DoubleMetaphoneResult, index: Int): Int {
        return when {
            contains(value, index, 4, "TION") || contains(value, index, 3, "TIA", "TCH") -> {
                result.append('X')
                index + 3
            }
            contains(value, index, 2, "TH") || contains(value, index, 3, "TTH") -> {
                if (contains(value, index + 2, 2, "OM", "AM") ||
                    contains(value, 0, 4, "VAN ", "VON ") ||
                    contains(value, 0, 3, "SCH")
                ) {
                    result.append('T')
                } else {
                    result.append('0', 'T')
                }
                index + 2
            }
            else -> {
                result.append('T')
                index + if (contains(value, index + 1, 1, "T", "D")) 2 else 1
            }
        }
    }

    private fun handleW(value: String, result: DoubleMetaphoneResult, index: Int): Int {
        var idx = index
        when {
            contains(value, idx, 2, "WR") -> {
                result.append('R')
                idx += 2
            }
            else -> {
                if (idx == 0 && (isVowel(charAt(value, idx + 1)) || contains(value, idx, 2, "WH"))) {
                    if (isVowel(charAt(value, idx + 1))) {
                        result.append('A', 'F')
                    } else {
                        result.append('A')
                    }
                    idx++
                } else if ((idx == value.length - 1 && isVowel(charAt(value, idx - 1))) ||
                    contains(value, idx - 1, 5, "EWSKI", "EWSKY", "OWSKI", "OWSKY") ||
                    contains(value, 0, 3, "SCH")
                ) {
                    result.appendAlternate('F')
                    idx++
                } else if (contains(value, idx, 4, "WICZ", "WITZ")) {
                    result.append("TS", "FX")
                    idx += 4
                } else {
                    idx++
                }
            }
        }
        return idx
    }

    private fun handleX(value: String, result: DoubleMetaphoneResult, index: Int): Int {
        return if (index == 0) {
            result.append('S')
            index + 1
        } else {
            if (!(index == value.length - 1 &&
                    (contains(value, index - 3, 3, "IAU", "EAU") ||
                        contains(value, index - 2, 2, "AU", "OU")))
            ) {
                result.append("KS")
            }
            index + if (contains(value, index + 1, 1, "C", "X")) 2 else 1
        }
    }

    private fun handleZ(
        value: String,
        result: DoubleMetaphoneResult,
        index: Int,
        slavoGermanic: Boolean,
    ): Int {
        return if (charAt(value, index + 1) == 'H') {
            result.append('J')
            index + 2
        } else {
            if (contains(value, index + 1, 2, "ZO", "ZI", "ZA") ||
                (slavoGermanic && index > 0 && charAt(value, index - 1) != 'T')
            ) {
                result.append("S", "TS")
            } else {
                result.append('S')
            }
            index + if (charAt(value, index + 1) == 'Z') 2 else 1
        }
    }

    private fun conditionC0(value: String, index: Int): Boolean = when {
        contains(value, index, 4, "CHIA") -> true
        index <= 1 -> false
        isVowel(charAt(value, index - 2)) -> false
        !contains(value, index - 1, 3, "ACH") -> false
        else -> {
            val c = charAt(value, index + 2)
            (c != 'I' && c != 'E') || contains(value, index - 2, 6, "BACHER", "MACHER")
        }
    }

    private fun conditionCH0(value: String, index: Int): Boolean = when {
        index != 0 -> false
        !contains(value, index + 1, 5, "HARAC", "HARIS") &&
            !contains(value, index + 1, 3, "HOR", "HYM", "HIA", "HEM") -> false
        contains(value, 0, 5, "CHORE") -> false
        else -> true
    }

    private fun conditionCH1(value: String, index: Int): Boolean =
        contains(value, 0, 4, "VAN ", "VON ") ||
            contains(value, 0, 3, "SCH") ||
            contains(value, index - 2, 6, "ORCHES", "ARCHIT", "ORCHID") ||
            contains(value, index + 2, 1, "T", "S") ||
            ((contains(value, index - 1, 1, "A", "O", "U", "E") || index == 0) &&
                (contains(value, index + 2, 1, *L_R_N_M_B_H_F_V_W_SPACE) || index + 1 == value.length - 1))

    private fun conditionL0(value: String, index: Int): Boolean {
        if (index == value.length - 3 && contains(value, index - 1, 4, "ILLO", "ILLA", "ALLE")) {
            return true
        }
        return (contains(value, value.length - 2, 2, "AS", "OS") ||
            contains(value, value.length - 1, 1, "A", "O")) &&
            contains(value, index - 1, 4, "ALLE")
    }

    private fun conditionM0(value: String, index: Int): Boolean {
        if (charAt(value, index + 1) == 'M') return true
        return contains(value, index - 1, 3, "UMB") &&
            (index + 1 == value.length - 1 || contains(value, index + 2, 2, "ER"))
    }

    private fun isSlavoGermanic(value: String): Boolean =
        'W' in value || 'K' in value || "CZ" in value || "WITZ" in value

    private fun isVowel(ch: Char): Boolean = ch in VOWELS

    private fun isSilentStart(value: String): Boolean =
        SILENT_START.any { value.startsWith(it) }

    private fun cleanDoubleMetaphoneInput(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        return trimmed.uppercase()
    }

    private fun charAt(value: String, index: Int): Char =
        if (index !in 0 until value.length) '\u0000' else value[index]

    private fun contains(value: String, start: Int, length: Int, vararg criteria: String): Boolean {
        if (start < 0 || start + length > value.length) return false
        val target = value.substring(start, start + length)
        return criteria.any { it == target }
    }

    private inner class DoubleMetaphoneResult(private val maxLength: Int) {
        private val primary = StringBuilder(maxLength)
        private val alternate = StringBuilder(maxLength)

        fun append(value: Char) {
            appendPrimary(value)
            appendAlternate(value)
        }

        fun append(primaryChar: Char, alternateChar: Char) {
            appendPrimary(primaryChar)
            appendAlternate(alternateChar)
        }

        fun appendPrimary(value: Char) {
            if (primary.length < maxLength) primary.append(value)
        }

        fun appendAlternate(value: Char) {
            if (alternate.length < maxLength) alternate.append(value)
        }

        fun append(value: String) {
            appendPrimary(value)
            appendAlternate(value)
        }

        fun append(primaryStr: String, alternateStr: String) {
            appendPrimary(primaryStr)
            appendAlternate(alternateStr)
        }

        fun appendPrimary(value: String) {
            val addChars = maxLength - primary.length
            if (value.length <= addChars) primary.append(value) else primary.append(value, 0, addChars)
        }

        fun appendAlternate(value: String) {
            val addChars = maxLength - alternate.length
            if (value.length <= addChars) alternate.append(value) else alternate.append(value, 0, addChars)
        }

        fun primary(): String = primary.toString()
        fun alternate(): String = alternate.toString()

        val isComplete: Boolean
            get() = primary.length >= maxLength && alternate.length >= maxLength
    }

    private companion object {
        private const val VOWELS = "AEIOUY"
        private val SILENT_START = arrayOf("GN", "KN", "PN", "WR", "PS")
        private val L_R_N_M_B_H_F_V_W_SPACE = arrayOf("L", "R", "N", "M", "B", "H", "F", "V", "W", " ")
        private val ES_EP_EB_EL_EY_IB_IL_IN_IE_EI_ER = arrayOf("ES", "EP", "EB", "EL", "EY", "IB", "IL", "IN", "IE", "EI", "ER")
        private val L_T_K_S_N_M_B_Z = arrayOf("L", "T", "K", "S", "N", "M", "B", "Z")
    }
}

/**
 * [TokenFilter] producing phonetic keys via [encoder], either replacing original tokens
 * (`inject = false`) or emitting the phonetic token followed by the original token at the same
 * [Token.position] (`inject = true`), matching Apache Lucene's `PhoneticFilter`.
 */
public class PhoneticFilter(
    public val encoder: PhoneticEncoder,
    public val inject: Boolean = true,
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(if (inject) tokens.size * 2 else tokens.size)
        for (token in tokens) {
            if (token.term.isEmpty()) {
                out.add(token)
                continue
            }
            val phonetic = try {
                encoder.encode(token.term).takeIf { it.isNotEmpty() && it != token.term }
            } catch (_: Exception) {
                null
            }
            if (phonetic == null) {
                out.add(token)
            } else if (!inject) {
                out.add(token.copy(term = phonetic))
            } else {
                // Lucene emits the phonetic alternative first, then preserves the original at the same position
                out.add(token.copy(term = phonetic))
                out.add(token)
            }
        }
        return out
    }
}

/**
 * [TokenFilter] computing primary and optional secondary [DoubleMetaphone] codes up to
 * [maxCodeLength], either replacing original tokens (`inject = false`) or injecting phonetic codes
 * alongside them at the same [Token.position] (`inject = true`), matching Apache Lucene's
 * `DoubleMetaphoneFilter`.
 */
public class DoubleMetaphoneFilter(
    public val maxCodeLength: Int = 4,
    public val inject: Boolean = true,
) : TokenFilter {
    init {
        require(maxCodeLength >= 1) { "maxCodeLength must be >= 1, got $maxCodeLength" }
    }

    private val encoder = DoubleMetaphone(maxCodeLen = maxCodeLength)

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size * 2)
        for (token in tokens) {
            if (token.term.isEmpty()) {
                out.add(token)
                continue
            }
            val v = token.term
            val primary = encoder.doubleMetaphone(v, alternate = false)
            val alternate = encoder.doubleMetaphone(v, alternate = true)

            val hasPrimary = primary.isNotEmpty() && primary != v
            val hasAlternate = alternate.isNotEmpty() && alternate != primary && primary != v

            if (!hasPrimary && !hasAlternate) {
                out.add(token)
            } else {
                if (inject) {
                    out.add(token)
                }
                if (hasPrimary) {
                    out.add(token.copy(term = primary))
                }
                if (hasAlternate) {
                    out.add(token.copy(term = alternate))
                }
            }
        }
        return out
    }
}

private fun cleanUpperLetters(value: String): String {
    if (value.isEmpty()) return ""
    val sb = StringBuilder(value.length)
    for (ch in value.uppercase()) {
        if (ch.isLetter()) sb.append(ch)
    }
    return sb.toString()
}

private fun cleanAsciiUpperLetters(value: String): String {
    if (value.isEmpty()) return ""
    val sb = StringBuilder(value.length)
    for (ch in value.uppercase()) {
        if (ch in 'A'..'Z') sb.append(ch)
    }
    return sb.toString()
}

private fun regionMatchesAt(s: String, idx: Int, target: String): Boolean =
    idx + target.length <= s.length && s.regionMatches(idx, target, 0, target.length, ignoreCase = false)

/**
 * Caverphone 1.0 phonetic encoder producing 6-character codes, matching Apache Commons Codec's
 * `Caverphone1`.
 */
public class Caverphone1 : PhoneticEncoder {
    override fun encode(value: String): String {
        if (value.isEmpty()) return SIX_1
        var txt = cleanAsciiLowerLetters(value)
        txt = REGEX_COUGH.replace(txt, "cou2f")
        txt = REGEX_ROUGH.replace(txt, "rou2f")
        txt = REGEX_TOUGH.replace(txt, "tou2f")
        txt = REGEX_ENOUGH.replace(txt, "enou2f")
        txt = REGEX_GN.replace(txt, "2n")
        txt = REGEX_MB.replace(txt, "m2")

        txt = applyCaverphoneCommonPrefixReplacements(txt)
        txt = txt.replace("w3", "W3")
            .replace("wy", "Wy")
            .replace("wh3", "Wh3")
            .replace("why", "Why")
            .replace("w", "2")
        txt = REGEX_START_H.replace(txt, "A")
        txt = txt.replace("h", "2")
            .replace("r3", "R3")
            .replace("ry", "Ry")
            .replace("r", "2")
            .replace("l3", "L3")
            .replace("ly", "Ly")
            .replace("l", "2")
            .replace("j", "y")
            .replace("y3", "Y3")
            .replace("y", "2")

        txt = txt.replace("2", "").replace("3", "")
        txt += SIX_1
        return txt.substring(0, SIX_1.length)
    }

    private companion object {
        const val SIX_1 = "111111"
        val REGEX_COUGH = Regex("^cough")
        val REGEX_ROUGH = Regex("^rough")
        val REGEX_TOUGH = Regex("^tough")
        val REGEX_ENOUGH = Regex("^enough")
        val REGEX_GN = Regex("^gn")
        val REGEX_MB = Regex("mb$")
        val REGEX_START_H = Regex("^h")
    }
}

/**
 * Caverphone 2.0 phonetic encoder producing 10-character codes, matching Apache Commons Codec's
 * `Caverphone2`.
 */
public class Caverphone2 : PhoneticEncoder {
    override fun encode(value: String): String {
        if (value.isEmpty()) return TEN_1
        var txt = cleanAsciiLowerLetters(value)
        txt = REGEX_FINAL_E.replace(txt, "")
        txt = REGEX_COUGH.replace(txt, "cou2f")
        txt = REGEX_ROUGH.replace(txt, "rou2f")
        txt = REGEX_TOUGH.replace(txt, "tou2f")
        txt = REGEX_ENOUGH.replace(txt, "enou2f")
        txt = REGEX_TROUGH.replace(txt, "trou2f")
        txt = REGEX_GN.replace(txt, "2n")
        txt = REGEX_MB.replace(txt, "m2")

        txt = txt.replace("cq", "2q")
            .replace("ci", "si")
            .replace("ce", "se")
            .replace("cy", "sy")
            .replace("tch", "2ch")
            .replace("c", "k")
            .replace("q", "k")
            .replace("x", "k")
            .replace("v", "f")
            .replace("dg", "2g")
            .replace("tio", "sio")
            .replace("tia", "sia")
            .replace("d", "t")
            .replace("ph", "fh")
            .replace("b", "p")
            .replace("sh", "s2")
            .replace("z", "s")
        txt = REGEX_START_VOWEL.replace(txt, "A")
        txt = REGEX_VOWEL.replace(txt, "3")
        txt = txt.replace("j", "y")
        txt = REGEX_START_Y3.replace(txt, "Y3")
        txt = REGEX_START_Y.replace(txt, "A")
        txt = txt.replace("y", "3")
        txt = applyCaverphoneSharedConsonants(txt)

        txt = txt.replace("w3", "W3").replace("wh3", "Wh3")
        txt = REGEX_END_W.replace(txt, "3")
        txt = txt.replace("w", "2")
        txt = REGEX_START_H.replace(txt, "A")
        txt = txt.replace("h", "2")
            .replace("r3", "R3")
        txt = REGEX_END_R.replace(txt, "3")
        txt = txt.replace("r", "2")
            .replace("l3", "L3")
        txt = REGEX_END_L.replace(txt, "3")
        txt = txt.replace("l", "2")

        txt = txt.replace("2", "")
        txt = REGEX_END_3.replace(txt, "A")
        txt = txt.replace("3", "")
        txt += TEN_1
        return txt.substring(0, TEN_1.length)
    }

    private companion object {
        const val TEN_1 = "1111111111"
        val REGEX_FINAL_E = Regex("e$")
        val REGEX_COUGH = Regex("^cough")
        val REGEX_ROUGH = Regex("^rough")
        val REGEX_TOUGH = Regex("^tough")
        val REGEX_ENOUGH = Regex("^enough")
        val REGEX_TROUGH = Regex("^trough")
        val REGEX_GN = Regex("^gn")
        val REGEX_MB = Regex("mb$")
        val REGEX_START_VOWEL = Regex("^[aeiou]")
        val REGEX_VOWEL = Regex("[aeiou]")
        val REGEX_START_Y3 = Regex("^y3")
        val REGEX_START_Y = Regex("^y")
        val REGEX_END_W = Regex("w$")
        val REGEX_START_H = Regex("^h")
        val REGEX_END_R = Regex("r$")
        val REGEX_END_L = Regex("l$")
        val REGEX_END_3 = Regex("3$")
    }
}

private val CAV_REGEX_START_VOWEL = Regex("^[aeiou]")
private val CAV_REGEX_VOWEL = Regex("[aeiou]")
private val CAV_REGEX_S_PLUS = Regex("s+")
private val CAV_REGEX_T_PLUS = Regex("t+")
private val CAV_REGEX_P_PLUS = Regex("p+")
private val CAV_REGEX_K_PLUS = Regex("k+")
private val CAV_REGEX_F_PLUS = Regex("f+")
private val CAV_REGEX_M_PLUS = Regex("m+")
private val CAV_REGEX_N_PLUS = Regex("n+")

private fun cleanAsciiLowerLetters(value: String): String {
    val sb = StringBuilder(value.length)
    for (ch in value.lowercase()) {
        if (ch in 'a'..'z') sb.append(ch)
    }
    return sb.toString()
}

private fun applyCaverphoneCommonPrefixReplacements(input: String): String {
    var txt = input.replace("cq", "2q")
        .replace("ci", "si")
        .replace("ce", "se")
        .replace("cy", "sy")
        .replace("tch", "2ch")
        .replace("c", "k")
        .replace("q", "k")
        .replace("x", "k")
        .replace("v", "f")
        .replace("dg", "2g")
        .replace("tio", "sio")
        .replace("tia", "sia")
        .replace("d", "t")
        .replace("ph", "fh")
        .replace("b", "p")
        .replace("sh", "s2")
        .replace("z", "s")
    txt = CAV_REGEX_START_VOWEL.replace(txt, "A")
    txt = CAV_REGEX_VOWEL.replace(txt, "3")
    return applyCaverphoneSharedConsonants(txt)
}

private fun applyCaverphoneSharedConsonants(input: String): String {
    var txt = input.replace("3gh3", "3kh3")
        .replace("gh", "22")
        .replace("g", "k")
    txt = CAV_REGEX_S_PLUS.replace(txt, "S")
    txt = CAV_REGEX_T_PLUS.replace(txt, "T")
    txt = CAV_REGEX_P_PLUS.replace(txt, "P")
    txt = CAV_REGEX_K_PLUS.replace(txt, "K")
    txt = CAV_REGEX_F_PLUS.replace(txt, "F")
    txt = CAV_REGEX_M_PLUS.replace(txt, "M")
    txt = CAV_REGEX_N_PLUS.replace(txt, "N")
    return txt
}

/**
 * Western Airlines Match Rating Approach phonetic encoder and comparator, matching Apache Commons
 * Codec's `MatchRatingApproachEncoder`.
 */
public class MatchRatingApproachEncoder : PhoneticEncoder {
    override fun encode(value: String): String {
        if (value.isEmpty() || value == " " || value.length == 1) return ""
        var name = cleanName(value)
        if (name == " " || name.isEmpty()) return ""
        name = removeVowels(name)
        if (name == " " || name.isEmpty()) return ""
        name = removeDoubleConsonants(name)
        return getFirst3Last3(name)
    }

    /**
     * Returns `true` if [name1] and [name2] are phonetically similar according to the Match
     * Rating Approach comparison rules.
     */
    public fun isEncodeEquals(name1: String, name2: String): Boolean {
        if (name1.isEmpty() || name1.equals(" ", ignoreCase = true) || name1.length == 1) return false
        if (name2.isEmpty() || name2.equals(" ", ignoreCase = true) || name2.length == 1) return false
        if (name1.equals(name2, ignoreCase = true)) return true

        var n1 = removeDoubleConsonants(removeVowels(cleanName(name1)))
        var n2 = removeDoubleConsonants(removeVowels(cleanName(name2)))
        n1 = getFirst3Last3(n1)
        n2 = getFirst3Last3(n2)

        if (kotlin.math.abs(n1.length - n2.length) >= 3) return false

        val minRating = getMinRating(n1.length + n2.length)
        val count = leftToRightThenRightToLeftProcessing(n1, n2)
        return count >= minRating
    }

    private fun cleanName(name: String): String {
        var upper = name.uppercase()
        for (str in CHARS_TO_TRIM) {
            upper = upper.replace(str, "")
        }
        upper = removeAccents(upper)
        return WHITESPACE_REGEX.replace(upper, "")
    }

    private fun removeAccents(accentedWord: String): String {
        val sb = StringBuilder(accentedWord.length)
        for (c in accentedWord) {
            val pos = UNICODE_CHARS.indexOf(c)
            sb.append(if (pos >= 0) PLAIN_ASCII[pos] else c)
        }
        return sb.toString()
    }

    private fun removeVowels(name: String): String {
        val firstLetter = name.substring(0, 1)
        var stripped = name
            .replace("A", "")
            .replace("E", "")
            .replace("I", "")
            .replace("O", "")
            .replace("U", "")
        stripped = MULTI_SPACE_BOUNDARY_REGEX.replace(stripped, " ")
        return if (firstLetter in VOWEL_SET) firstLetter + stripped else stripped
    }

    private fun removeDoubleConsonants(name: String): String {
        var replaced = name.uppercase()
        for (dc in DOUBLE_CONSONANTS) {
            if (dc in replaced) {
                replaced = replaced.replace(dc, dc.substring(0, 1))
            }
        }
        return replaced
    }

    private fun getFirst3Last3(name: String): String {
        val len = name.length
        return if (len > 6) name.substring(0, 3) + name.substring(len - 3, len) else name
    }

    private fun getMinRating(sumLength: Int): Int = when {
        sumLength <= 4 -> 5
        sumLength <= 7 -> 4
        sumLength <= 11 -> 3
        sumLength == 12 -> 2
        else -> 1
    }

    private fun leftToRightThenRightToLeftProcessing(name1: String, name2: String): Int {
        val name1Char = name1.toCharArray()
        val name2Char = name2.toCharArray()
        val name1Size = name1.length - 1
        val name2Size = name2.length - 1

        for (i in name1Char.indices) {
            if (i > name2Size) break
            if (name1[i] == name2[i]) {
                name1Char[i] = ' '
                name2Char[i] = ' '
            }
            if (name1[name1Size - i] == name2[name2Size - i]) {
                name1Char[name1Size - i] = ' '
                name2Char[name2Size - i] = ' '
            }
        }

        val strA = WHITESPACE_REGEX.replace(name1Char.concatToString(), "")
        val strB = WHITESPACE_REGEX.replace(name2Char.concatToString(), "")
        return if (strA.length > strB.length) {
            kotlin.math.abs(6 - strA.length)
        } else {
            kotlin.math.abs(6 - strB.length)
        }
    }

    private companion object {
        const val PLAIN_ASCII =
            "AaEeIiOoUu" +
                "AaEeIiOoUuYy" +
                "AaEeIiOoUuYy" +
                "AaOoNn" +
                "AaEeIiOoUuYy" +
                "Aa" +
                "Cc" +
                "OoUu"

        const val UNICODE_CHARS =
            "\u00C0\u00E0\u00C8\u00E8\u00CC\u00EC\u00D2\u00F2\u00D9\u00F9" +
                "\u00C1\u00E1\u00C9\u00E9\u00CD\u00ED\u00D3\u00F3\u00DA\u00FA\u00DD\u00FD" +
                "\u00C2\u00E2\u00CA\u00EA\u00CE\u00EE\u00D4\u00F4\u00DB\u00FB\u0176\u0177" +
                "\u00C3\u00E3\u00D5\u00F5\u00D1\u00F1" +
                "\u00C4\u00E4\u00CB\u00EB\u00CF\u00EF\u00D6\u00F6\u00DC\u00FC\u0178\u00FF" +
                "\u00C5\u00E5\u00C7\u00E7\u0150\u0151\u0170\u0171"

        val CHARS_TO_TRIM = arrayOf("-", "&", "'", ".", ",")
        val WHITESPACE_REGEX = Regex("\\s+")
        val MULTI_SPACE_BOUNDARY_REGEX = Regex("\\s{2,}\\b")
        val VOWEL_SET = setOf("A", "E", "I", "O", "U")
        val DOUBLE_CONSONANTS = arrayOf(
            "BB", "CC", "DD", "FF", "GG", "HH", "JJ", "KK", "LL", "MM", "NN",
            "PP", "QQ", "RR", "SS", "TT", "VV", "WW", "XX", "YY", "ZZ",
        )
    }
}


/**
 * Pure Kotlin Multiplatform phonetic encoding contract consumed by [BeiderMorseFilter], matching
 * Apache Commons Codec's `PhoneticEngine`.
 */
public fun interface BeiderMorseEngine {
    /**
     * Encodes [input] using Beider-Morse phonetic rules (optionally restricted to [languages], or
     * `null` for automatic language guessing) and returns pipe/parenthesis/dash phonetic expressions
     * (for example `"(anZelo|andZelo)-(danZelo|...)"`).
     */
    public fun encode(input: String, languages: Set<String>?): String
}

/**
 * Splits multi-variant Beider-Morse phonetic output produced by [engine] into multiple tokens at
 * the same position (`positionIncrement = 0` for variants after the first), matching Apache Lucene's
 * `org.apache.lucene.analysis.phonetic.BeiderMorseFilter`.
 */
public class BeiderMorseFilter(
    private val engine: BeiderMorseEngine,
    public val languages: Set<String>? = null,
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<Token>(tokens.size * 2)
        for (tok in tokens) {
            val encoded = engine.encode(tok.term, languages)
            var matched = false
            for (m in PATTERN.findAll(encoded)) {
                matched = true
                out.add(tok.copy(term = m.value))
            }
            if (!matched) {
                out.add(tok)
            }
        }
        return out
    }

    public companion object {
        private val PATTERN = Regex("([^()|-]+)")
    }
}
