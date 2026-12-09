package com.oddlyclever.kucene

/**
 * Matches [term] against a Lucene wildcard [pattern] supporting `*` (zero or more chars),
 * `?` (single char), and `\` escapes (`\*`, `\?`, `\\`).
 */
public fun matchesWildcardPattern(term: String, pattern: String): Boolean {
    val tokens = mutableListOf<WildcardAtom>()
    var i = 0
    while (i < pattern.length) {
        when (val ch = pattern[i]) {
            '\\' -> {
                if (i + 1 < pattern.length) {
                    tokens.add(WildcardAtom.Literal(pattern[i + 1]))
                    i += 2
                } else {
                    tokens.add(WildcardAtom.Literal('\\'))
                    i++
                }
            }
            '*' -> {
                if (tokens.lastOrNull() != WildcardAtom.AnySeq) {
                    tokens.add(WildcardAtom.AnySeq)
                }
                i++
            }
            '?' -> {
                tokens.add(WildcardAtom.AnyChar)
                i++
            }
            else -> {
                tokens.add(WildcardAtom.Literal(ch))
                i++
            }
        }
    }

    val m = term.length
    val n = tokens.size
    var prev = BooleanArray(n + 1)
    var curr = BooleanArray(n + 1)
    prev[0] = true
    for (j in 1..n) {
        if (tokens[j - 1] == WildcardAtom.AnySeq) prev[j] = prev[j - 1]
    }
    for (ti in 1..m) {
        curr[0] = false
        val ch = term[ti - 1]
        for (j in 1..n) {
            curr[j] = when (val atom = tokens[j - 1]) {
                WildcardAtom.AnySeq -> prev[j] || curr[j - 1]
                WildcardAtom.AnyChar -> prev[j - 1]
                is WildcardAtom.Literal -> prev[j - 1] && ch == atom.ch
            }
        }
        val tmp = prev
        prev = curr
        curr = tmp
    }
    return prev[n]
}

/**
 * Checks whether [term] falls within the lexicographical bounds [[lowerTerm], [upperTerm]],
 * respecting [includeLower] and [includeUpper].
 */
public fun matchesTermRange(
    term: String,
    lowerTerm: String?,
    upperTerm: String?,
    includeLower: Boolean,
    includeUpper: Boolean,
): Boolean {
    if (lowerTerm != null) {
        val cmp = term.compareTo(lowerTerm)
        if (if (includeLower) cmp < 0 else cmp <= 0) return false
    }
    if (upperTerm != null) {
        val cmp = term.compareTo(upperTerm)
        if (if (includeUpper) cmp > 0 else cmp >= 0) return false
    }
    return true
}

/** Extracts Unicode code points from a Kotlin [String] in pure Kotlin Multiplatform. */
internal fun String.toCodePoints(): IntArray {
    if (isEmpty()) return IntArray(0)
    val result = IntArray(length)
    var count = 0
    var i = 0
    while (i < length) {
        val c1 = this[i++]
        if (c1.isHighSurrogate() && i < length && this[i].isLowSurrogate()) {
            val c2 = this[i++]
            result[count++] = 0x10000 + ((c1.code - 0xD800) shl 10) + (c2.code - 0xDC00)
        } else {
            result[count++] = c1.code
        }
    }
    return if (count == result.size) result else result.copyOf(count)
}

/** Compares two strings by UTF-8 unsigned byte order, matching Lucene `BytesRef.compareTo`. */
internal fun compareStringsUtf8(a: String, b: String): Int {
    if (a == b) return 0
    val ab = a.encodeToByteArray()
    val bb = b.encodeToByteArray()
    val minLen = minOf(ab.size, bb.size)
    for (i in 0 until minLen) {
        val cmp = (ab[i].toInt() and 0xFF) - (bb[i].toInt() and 0xFF)
        if (cmp != 0) return cmp
    }
    return ab.size - bb.size
}

/**
 * Computes edit distance between [queryCodePoints] and [candidate]'s Unicode code points, respecting
 * [prefixLength], [maxEdits], and [transpositions] (Optimal String Alignment when `true`).
 * Returns `-1` if the prefix does not match or the edit distance exceeds [maxEdits].
 */
internal fun fuzzyEditDistance(
    queryCodePoints: IntArray,
    candidate: String,
    maxEdits: Int,
    prefixLength: Int,
    transpositions: Boolean,
): Int {
    val candCodePoints = candidate.toCodePoints()
    if (prefixLength > queryCodePoints.size || prefixLength > candCodePoints.size) return -1
    for (i in 0 until prefixLength) {
        if (queryCodePoints[i] != candCodePoints[i]) return -1
    }
    val qLen = queryCodePoints.size - prefixLength
    val cLen = candCodePoints.size - prefixLength
    val lenDiff = kotlin.math.abs(qLen - cLen)
    if (lenDiff > maxEdits) return -1
    if (qLen == 0) return cLen
    if (cLen == 0) return qLen

    val dp = Array(qLen + 1) { IntArray(cLen + 1) }
    for (i in 0..qLen) dp[i][0] = i
    for (j in 0..cLen) dp[0][j] = j

    for (i in 1..qLen) {
        val qcp = queryCodePoints[prefixLength + i - 1]
        for (j in 1..cLen) {
            val ccp = candCodePoints[prefixLength + j - 1]
            val cost = if (qcp == ccp) 0 else 1
            var best = minOf(
                dp[i - 1][j] + 1,
                dp[i][j - 1] + 1,
                dp[i - 1][j - 1] + cost,
            )
            if (transpositions && i > 1 && j > 1 &&
                qcp == candCodePoints[prefixLength + j - 2] &&
                queryCodePoints[prefixLength + i - 2] == ccp
            ) {
                val trans = dp[i - 2][j - 2] + 1
                if (trans < best) best = trans
            }
            dp[i][j] = best
        }
    }
    val ed = dp[qLen][cLen]
    return if (ed <= maxEdits) ed else -1
}

/**
 * Returns Lucene `FuzzyTermsEnum` raw boost (`1f - ed / min(qLen, cLen)`), or `NaN` when [ed] is
 * invalid or `ed >= min(qLen, cLen)` (unless `ed == 0`, which returns `1.0f`).
 */
internal fun fuzzySimilarityBoost(queryCodePointCount: Int, candidateCodePointCount: Int, ed: Int): Float {
    if (ed < 0) return Float.NaN
    if (ed == 0) return 1.0f
    val minLen = minOf(queryCodePointCount, candidateCodePointCount)
    if (ed >= minLen) return Float.NaN
    return 1.0f - ed.toFloat() / minLen.toFloat()
}

private sealed interface WildcardAtom {
    data object AnySeq : WildcardAtom
    data object AnyChar : WildcardAtom
    data class Literal(val ch: Char) : WildcardAtom
}

/**
 * Compiles a regular expression pattern for full-term matching in pure Kotlin Multiplatform.
 *
 * Rewrites unescaped `.` outside `[...]` character classes to `[\s\S]` so `.` matches any character
 * consistently across all KMP targets without JVM/Native-only `DOT_MATCHES_ALL`.
 */
internal fun compileLuceneRegex(pattern: String, caseInsensitive: Boolean): Regex {
    val rewritten = StringBuilder(pattern.length + 8)
    var inCharClass = false
    var classStart = false
    var i = 0
    while (i < pattern.length) {
        val c = pattern[i]
        if (c == '\\') {
            rewritten.append('\\')
            if (i + 1 < pattern.length) {
                rewritten.append(pattern[i + 1])
                i += 2
            } else {
                i++
            }
            classStart = false
            continue
        }
        if (inCharClass) {
            if (c == ']' && !classStart) {
                inCharClass = false
            }
            if (c != '^') classStart = false
            rewritten.append(c)
        } else {
            when (c) {
                '[' -> {
                    inCharClass = true
                    classStart = true
                    rewritten.append(c)
                }
                '.' -> rewritten.append("[\\s\\S]")
                else -> rewritten.append(c)
            }
        }
        i++
    }
    val options = if (caseInsensitive) setOf(RegexOption.IGNORE_CASE) else emptySet()
    return try {
        Regex(rewritten.toString(), options)
    } catch (e: Throwable) {
        throw IllegalArgumentException("Invalid regular expression '$pattern': ${e.message}", e)
    }
}
