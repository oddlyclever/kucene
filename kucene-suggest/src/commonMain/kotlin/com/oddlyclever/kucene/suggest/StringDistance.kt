package com.oddlyclever.kucene.suggest

/**
 * Computes normalized string similarity scores in `[0.0, 1.0]` (or unscaled distance values for
 * empty strings in some metrics), matching Apache Lucene's `StringDistance`.
 */
public fun interface StringDistance {
    /** Returns the similarity between [target] and [other] (higher means closer). */
    public fun getDistance(target: String, other: String): Float
}

/**
 * Classic UTF-16 Levenshtein similarity metric, matching Apache Lucene's `LevenshteinDistance`:
 * `1.0f - (editDistance / max(target.length, other.length))`, with `1.0f` when both strings are
 * empty and `0.0f` when exactly one is empty.
 */
public class LevenshteinDistance : StringDistance {
    override fun getDistance(target: String, other: String): Float {
        val n = target.length
        val m = other.length
        if (n == 0 || m == 0) {
            return if (n == m) 1f else 0f
        }
        var p = IntArray(n + 1) { it }
        var d = IntArray(n + 1)
        for (j in 1..m) {
            val tj = other[j - 1]
            d[0] = j
            for (i in 1..n) {
                val cost = if (target[i - 1] == tj) 0 else 1
                d[i] = minOf(minOf(d[i - 1] + 1, p[i] + 1), p[i - 1] + cost)
            }
            val tmp = p
            p = d
            d = tmp
        }
        return 1.0f - (p[n].toFloat() / maxOf(m, n))
    }

    override fun equals(other: Any?): Boolean = other is LevenshteinDistance

    override fun hashCode(): Int = 163 * 31

    override fun toString(): String = "levenshtein"
}

/**
 * Optimal string alignment (restricted Damerau-Levenshtein) over Unicode code points, scaled by
 * `1.0f - (distance / min(lenA, lenB))`, matching Apache Lucene's `LuceneLevenshteinDistance`.
 */
public class LuceneLevenshteinDistance : StringDistance {
    override fun getDistance(target: String, other: String): Float {
        val targetPoints = toCodePoints(target)
        val otherPoints = toCodePoints(other)
        val n = targetPoints.size
        val m = otherPoints.size
        if (n == 0 || m == 0) {
            return if (n == m) 0f else maxOf(n, m).toFloat()
        }
        val d = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) d[i][0] = i
        for (j in 0..m) d[0][j] = j

        for (j in 1..m) {
            val tj = otherPoints[j - 1]
            for (i in 1..n) {
                val cost = if (targetPoints[i - 1] == tj) 0 else 1
                var cell = minOf(minOf(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 &&
                    targetPoints[i - 1] == otherPoints[j - 2] &&
                    targetPoints[i - 2] == otherPoints[j - 1]
                ) {
                    cell = minOf(cell, d[i - 2][j - 2] + cost)
                }
                d[i][j] = cell
            }
        }
        return 1.0f - (d[n][m].toFloat() / minOf(m, n))
    }

    override fun equals(other: Any?): Boolean = other is LuceneLevenshteinDistance

    override fun hashCode(): Int = 6

    override fun toString(): String = "luceneLevenshtein"
}

/**
 * Jaro-Winkler string similarity metric, matching Apache Lucene's `JaroWinklerDistance`.
 *
 * @property threshold Jaro score threshold above which the Winkler common-prefix boost is applied
 *   (defaults to `0.7f`).
 */
public class JaroWinklerDistance(
    public var threshold: Float = 0.7f,
) : StringDistance {

    override fun getDistance(target: String, other: String): Float {
        val (max, min) = if (target.length > other.length) target to other else other to target
        val range = maxOf(max.length / 2 - 1, 0)
        val matchIndexes = IntArray(min.length) { -1 }
        val matchFlags = BooleanArray(max.length)
        var matches = 0
        for (mi in min.indices) {
            val c1 = min[mi]
            val start = maxOf(mi - range, 0)
            val end = minOf(mi + range + 1, max.length)
            for (xi in start until end) {
                if (!matchFlags[xi] && c1 == max[xi]) {
                    matchIndexes[mi] = xi
                    matchFlags[xi] = true
                    matches++
                    break
                }
            }
        }
        val m = matches.toFloat()
        if (m == 0f) {
            return 0f
        }
        val ms1 = CharArray(matches)
        val ms2 = CharArray(matches)
        var si = 0
        for (i in min.indices) {
            if (matchIndexes[i] != -1) {
                ms1[si++] = min[i]
            }
        }
        si = 0
        for (i in max.indices) {
            if (matchFlags[i]) {
                ms2[si++] = max[i]
            }
        }
        var transpositions = 0
        for (mi in ms1.indices) {
            if (ms1[mi] != ms2[mi]) {
                transpositions++
            }
        }
        var prefix = 0
        for (mi in min.indices) {
            if (target[mi] == other[mi]) {
                prefix++
            } else {
                break
            }
        }
        val j = ((m / target.length + m / other.length + (m - (transpositions / 2)) / m)) / 3f
        return if (j < threshold) {
            j
        } else {
            j + minOf(0.1f, 1f / max.length) * prefix * (1f - j)
        }
    }

    override fun equals(other: Any?): Boolean =
        other is JaroWinklerDistance && other.threshold.toRawBits() == threshold.toRawBits()

    override fun hashCode(): Int = 113 * threshold.toRawBits()

    override fun toString(): String = "jarowinkler($threshold)"
}

/**
 * Character n-gram similarity metric, matching Apache Lucene's `NGramDistance`.
 *
 * @property size Length of each n-gram (defaults to `2`).
 */
public class NGramDistance(
    public val size: Int = 2,
) : StringDistance {
    override fun getDistance(target: String, other: String): Float {
        val sl = target.length
        val tl = other.length
        if (sl == 0 || tl == 0) {
            return if (sl == tl) 1f else 0f
        }
        val n = size
        var cost = 0
        if (sl < n || tl < n) {
            val ni = minOf(sl, tl)
            for (i in 0 until ni) {
                if (target[i] == other[i]) cost++
            }
            return cost.toFloat() / maxOf(sl, tl)
        }

        val sa = CharArray(sl + n - 1)
        for (i in sa.indices) {
            sa[i] = if (i < n - 1) '\u0000' else target[i - n + 1]
        }
        var p = FloatArray(sl + 1) { it.toFloat() }
        var d = FloatArray(sl + 1)
        var tj = CharArray(n)

        for (j in 1..tl) {
            if (j < n) {
                for (ti in 0 until n - j) {
                    tj[ti] = '\u0000'
                }
                for (ti in n - j until n) {
                    tj[ti] = other[ti - (n - j)]
                }
            } else {
                for (ti in 0 until n) {
                    tj[ti] = other[j - n + ti]
                }
            }
            d[0] = j.toFloat()
            for (i in 1..sl) {
                cost = 0
                var tn = n
                for (ni in 0 until n) {
                    if (sa[i - 1 + ni] != tj[ni]) {
                        cost++
                    } else if (sa[i - 1 + ni] == '\u0000') {
                        tn--
                    }
                }
                val ec = cost.toFloat() / tn
                d[i] = minOf(minOf(d[i - 1] + 1f, p[i] + 1f), p[i - 1] + ec)
            }
            val tmp = p
            p = d
            d = tmp
        }
        return 1.0f - (p[sl] / maxOf(tl, sl))
    }

    override fun equals(other: Any?): Boolean =
        other is NGramDistance && other.size == size

    override fun hashCode(): Int = 1427 * size

    override fun toString(): String = "ngram($size)"
}

internal fun toCodePoints(text: String): IntArray {
    val list = ArrayList<Int>(text.length)
    var i = 0
    while (i < text.length) {
        val hi = text[i]
        if (hi.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
            val lo = text[i + 1]
            list.add(0x10000 + ((hi.code - 0xD800) shl 10) + (lo.code - 0xDC00))
            i += 2
        } else {
            list.add(hi.code)
            i++
        }
    }
    return IntArray(list.size) { list[it] }
}

internal fun codePointCount(text: String): Int {
    var count = 0
    var i = 0
    while (i < text.length) {
        if (text[i].isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
            i += 2
        } else {
            i++
        }
        count++
    }
    return count
}

internal fun offsetByCodePoints(text: String, codePointOffset: Int): Int {
    var i = 0
    var count = 0
    while (i < text.length && count < codePointOffset) {
        if (text[i].isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
            i += 2
        } else {
            i++
        }
        count++
    }
    return i
}
