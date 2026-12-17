package com.oddlyclever.kucene.analysis.icu.collation

import com.oddlyclever.kucene.analysis.icu.Normalizer2
import com.oddlyclever.kucene.analysis.icu.Normalizer2Data
import com.oddlyclever.kucene.analysis.icu.internal.CanonIterData

/** The normalization queries the collation builder makes, over Kucene's Unicode 16 data. */
internal object CollationNorm {
    private val data get() = Normalizer2Data.nfc

    fun nfd(s: CharSequence): String = Normalizer2.NFD.normalize(s)

    fun isNfd(s: CharSequence): Boolean = Normalizer2.NFD.isNormalized(s)

    fun combiningClass(c: Int): Int = data.combiningClass(c)

    fun fcd16(c: Int): Int = data.fcd16(c)

    /** [c]'s full canonical decomposition, or null if it has none, like `Normalizer2.getDecomposition` on NFD. */
    fun decomposition(c: Int): String? {
        val out = ArrayList<Int>(4)
        data.appendDecomposition(c, out)
        if (out.size == 1 && out[0] == c) return null
        val sb = StringBuilder()
        for (x in out) Normalizer2.appendCodePoint(sb, x)
        return sb.toString()
    }

    /** Whether [s] is in FCD form ("fast C or D"). */
    fun isFcd(s: CharSequence): Boolean {
        var prevTccc = 0
        var i = 0
        while (i < s.length) {
            val c = Normalizer2.codePointAt(s, i)
            i += Normalizer2.charCount(c)
            val fcd = fcd16(c)
            val lccc = fcd shr 8
            if (lccc != 0 && prevTccc > lccc) return false
            prevTccc = fcd and 0xff
        }
        return true
    }

    private val notStarters: CodePointSet by lazy { parseRanges(CanonIterData.NOT_SEGMENT_STARTERS) }

    private val startSets: Map<Int, CodePointSet> by lazy {
        val m = HashMap<Int, CodePointSet>()
        for (entry in CanonIterData.START_SETS.split(';')) {
            if (entry.isEmpty()) continue
            m[entry.substringBefore(':').toInt(36)] = parseRanges(entry.substringAfter(':'))
        }
        m
    }

    private fun parseRanges(s: String): CodePointSet {
        val set = CodePointSet()
        for (r in s.split(',')) {
            if (r.isEmpty()) continue
            val dash = r.indexOf('-')
            if (dash < 0) set.add(r.toInt(36)) else set.add(r.substring(0, dash).toInt(36), r.substring(dash + 1).toInt(36))
        }
        return set
    }

    /** Like `Normalizer2Impl.isCanonSegmentStarter`. */
    fun isCanonSegmentStarter(c: Int): Boolean = !notStarters.contains(c)

    /** Like `Normalizer2Impl.getCanonStartSet`: fills [set] with the characters whose decomposition starts with [c]. */
    fun getCanonStartSet(c: Int, set: CodePointSet): Boolean {
        val s = startSets[c] ?: return false
        set.clear()
        set.addAll(s)
        return true
    }
}

/** Enumerates the strings canonically equivalent to a source string, ported from ICU4J 77.1's `CanonicalIterator`. */
internal class CanonicalIterator(source: String) {
    private var done = false
    private var pieces: Array<Array<String>> = emptyArray()
    private var current = IntArray(0)

    init {
        setSource(source)
    }

    /** The next equivalent string, or null when all were returned. */
    fun next(): String? {
        if (done) return null
        val sb = StringBuilder()
        for (i in pieces.indices) sb.append(pieces[i][current[i]])
        var i = current.size - 1
        while (true) {
            if (i < 0) {
                done = true
                break
            }
            current[i]++
            if (current[i] < pieces[i].size) break
            current[i] = 0
            --i
        }
        return sb.toString()
    }

    private fun setSource(newSource: String) {
        val source = CollationNorm.nfd(newSource)
        done = false
        if (newSource.isEmpty()) {
            pieces = arrayOf(arrayOf(""))
            current = IntArray(1)
            return
        }
        val segmentList = ArrayList<String>()
        var start = 0
        var i = Normalizer2.charCount(Normalizer2.codePointAt(source, 0))
        while (i < source.length) {
            val cp = Normalizer2.codePointAt(source, i)
            if (CollationNorm.isCanonSegmentStarter(cp)) {
                segmentList += source.substring(start, i)
                start = i
            }
            i += Normalizer2.charCount(cp)
        }
        segmentList += source.substring(start, i)
        pieces = Array(segmentList.size) { getEquivalents(segmentList[it]) }
        current = IntArray(segmentList.size)
    }

    private fun getEquivalents(segment: String): Array<String> {
        val result = LinkedHashSet<String>()
        val basic = getEquivalents2(segment)
        val permutations = LinkedHashSet<String>()
        for (item in basic) {
            permutations.clear()
            permute(item, true, permutations, 0)
            for (possible in permutations) {
                if (CollationNorm.nfd(possible) == CollationNorm.nfd(segment)) result += possible
            }
        }
        return result.toTypedArray()
    }

    private fun getEquivalents2(segment: String): Set<String> {
        val result = LinkedHashSet<String>()
        result += segment
        val starts = CodePointSet()
        var i = 0
        while (i < segment.length) {
            val cp = Normalizer2.codePointAt(segment, i)
            if (CollationNorm.getCanonStartSet(cp, starts)) {
                starts.forEachCodePoint { cp2 ->
                    val remainder = extract(cp2, segment, i)
                    if (remainder != null) {
                        val prefix = segment.substring(0, i) + codePointString(cp2)
                        for (item in remainder) result += prefix + item
                    }
                }
                if (result.size > RESULT_LIMIT) throw UnsupportedOperationException("Too many permutations")
            }
            i += Normalizer2.charCount(cp)
        }
        return result
    }

    private fun extract(comp: Int, segment: String, segmentPos: Int): Set<String>? {
        val decomp = CollationNorm.decomposition(comp) ?: codePointString(comp)
        var ok = false
        var decompPos = 0
        var decompCp = Normalizer2.codePointAt(decomp, 0)
        decompPos += Normalizer2.charCount(decompCp)
        val buf = StringBuilder()
        var i = segmentPos
        while (i < segment.length) {
            val cp = Normalizer2.codePointAt(segment, i)
            if (cp == decompCp) {
                if (decompPos == decomp.length) {
                    buf.append(segment, i + Normalizer2.charCount(cp), segment.length)
                    ok = true
                    break
                }
                decompCp = Normalizer2.codePointAt(decomp, decompPos)
                decompPos += Normalizer2.charCount(decompCp)
            } else {
                Normalizer2.appendCodePoint(buf, cp)
            }
            i += Normalizer2.charCount(cp)
        }
        if (!ok) return null
        if (buf.isEmpty()) return setOf("")
        val remainder = buf.toString()
        if (CollationNorm.nfd(codePointString(comp) + remainder) != CollationNorm.nfd(segment.substring(segmentPos))) return null
        return getEquivalents2(remainder)
    }

    private companion object {
        const val RESULT_LIMIT = 4096
        const val PERMUTE_DEPTH_LIMIT = 8

        fun codePointString(c: Int): String = StringBuilder().also { Normalizer2.appendCodePoint(it, c) }.toString()

        fun permute(source: String, skipZeros: Boolean, output: MutableSet<String>, depth: Int) {
            if (depth > PERMUTE_DEPTH_LIMIT) throw UnsupportedOperationException("Stack too deep:$depth")
            if (source.length <= 2 && source.codePointCountCompat() <= 1) {
                output += source
                return
            }
            val subpermute = LinkedHashSet<String>()
            var i = 0
            while (i < source.length) {
                val cp = Normalizer2.codePointAt(source, i)
                val n = Normalizer2.charCount(cp)
                if (!(skipZeros && i != 0 && CollationNorm.combiningClass(cp) == 0)) {
                    subpermute.clear()
                    permute(source.substring(0, i) + source.substring(i + n), skipZeros, subpermute, depth + 1)
                    val chStr = source.substring(i, i + n)
                    for (s in subpermute) output += chStr + s
                }
                i += n
            }
        }

        private fun String.codePointCountCompat(): Int {
            var count = 0
            var i = 0
            while (i < length) {
                i += Normalizer2.charCount(Normalizer2.codePointAt(this, i))
                count++
            }
            return count
        }
    }
}
