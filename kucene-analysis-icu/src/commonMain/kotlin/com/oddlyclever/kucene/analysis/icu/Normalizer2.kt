package com.oddlyclever.kucene.analysis.icu

import com.oddlyclever.kucene.analysis.icu.internal.NormalizationData

/**
 * A Unicode normalizer over one of the data sets Lucene's ICU analysis uses, like ICU's `Normalizer2`: `nfc`, `nfkc`,
 * `nfkc_cf` and `nfkc_scf` (ICU's built-in instances, through [getInstance]) and the UTR #30 search folding Lucene
 * compiles for `ICUFoldingFilter` ([UTR30]). The data is Unicode 16.0.0, the release of ICU 77 that Lucene 10.6 uses,
 * so normalized text, quick checks and normalization boundaries match Lucene 10.6's for every input.
 *
 * [Mode.Compose] decomposes fully, orders combining marks canonically and recomposes; [Mode.Decompose] stops after
 * ordering. Unpaired surrogates are passed through unchanged, as ICU does.
 */
public abstract class Normalizer2 {
    /** How a [Normalizer2] treats canonical compositions, like ICU's `Normalizer2.Mode`. */
    public enum class Mode {
        /** Decompose, then recompose (NFC-like). */
        Compose,

        /** Decompose only (NFD-like). */
        Decompose,
    }

    /** [text] normalized. */
    public abstract fun normalize(text: CharSequence): String

    /** Whether [text] is already normalized. */
    public fun isNormalized(text: CharSequence): Boolean = spanQuickCheckYes(text) == text.length

    /**
     * The end of the longest prefix of [text] that passes the quick check with a "yes" result and ends at a
     * normalization boundary, like ICU's `Normalizer2.spanQuickCheckYes`.
     */
    public abstract fun spanQuickCheckYes(text: CharSequence): Int

    /** Whether [codePoint] starts a normalization unit: nothing before it interacts with it or after it. */
    public abstract fun hasBoundaryBefore(codePoint: Int): Boolean

    /** Whether nothing after [codePoint] interacts with it or with what precedes it. */
    public abstract fun hasBoundaryAfter(codePoint: Int): Boolean

    public companion object {
        /** NFC. */
        public val NFC: Normalizer2 by lazy { getInstance("nfc", Mode.Compose) }

        /** NFD. */
        public val NFD: Normalizer2 by lazy { getInstance("nfc", Mode.Decompose) }

        /** NFKC. */
        public val NFKC: Normalizer2 by lazy { getInstance("nfkc", Mode.Compose) }

        /** NFKD. */
        public val NFKD: Normalizer2 by lazy { getInstance("nfkc", Mode.Decompose) }

        /** NFKC_Casefold, ICU's `nfkc_cf` in compose mode, the default of Lucene's `ICUNormalizer2Filter`. */
        public val NFKC_CASEFOLD: Normalizer2 by lazy { getInstance("nfkc_cf", Mode.Compose) }

        /** The UTR #30 search folding of Lucene's `ICUFoldingFilter` (its `utr30.nrm`), in compose mode. */
        public val UTR30: Normalizer2 by lazy { DataNormalizer2(Normalizer2Data.utr30, compose = true) }

        /**
         * ICU's built-in instance [name] (`nfc`, `nfkc`, `nfkc_cf` or `nfkc_scf`) in [mode], like
         * `Normalizer2.getInstance(null, name, mode)`.
         *
         * @throws IllegalArgumentException if [name] is not one of those, where ICU fails to load the data.
         */
        public fun getInstance(name: String, mode: Mode): Normalizer2 {
            val data = when (name) {
                "nfc" -> Normalizer2Data.nfc
                "nfkc" -> Normalizer2Data.nfkc
                "nfkc_cf" -> Normalizer2Data.nfkcCf
                "nfkc_scf" -> Normalizer2Data.nfkcScf
                else -> throw IllegalArgumentException("No ICU normalization data named \"$name\"")
            }
            return DataNormalizer2(data, mode == Mode.Compose)
        }

        /** The Unicode release of the normalization data. */
        public const val UNICODE_VERSION: String = NormalizationData.UNICODE_VERSION

        internal fun appendCodePoint(sb: StringBuilder, cp: Int) {
            if (cp < 0x10000) {
                sb.append(cp.toChar())
            } else {
                val v = cp - 0x10000
                sb.append((0xD800 + (v ushr 10)).toChar())
                sb.append((0xDC00 + (v and 0x3FF)).toChar())
            }
        }

        internal fun codePointAt(text: CharSequence, index: Int): Int {
            val c = text[index]
            if (c.isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()) {
                return ((c.code - 0xD800) shl 10) + (text[index + 1].code - 0xDC00) + 0x10000
            }
            return c.code
        }

        internal fun codePointBefore(text: CharSequence, index: Int): Int {
            val c = text[index - 1]
            if (c.isLowSurrogate() && index - 2 >= 0 && text[index - 2].isHighSurrogate()) {
                return ((text[index - 2].code - 0xD800) shl 10) + (c.code - 0xDC00) + 0x10000
            }
            return c.code
        }

        internal fun charCount(cp: Int): Int = if (cp >= 0x10000) 2 else 1
    }
}

/** A [Normalizer2] over generated data, like ICU's `Norm2AllModes.ComposeNormalizer2` / `DecomposeNormalizer2`. */
internal class DataNormalizer2(private val data: Normalizer2Data, private val compose: Boolean) : Normalizer2() {
    override fun normalize(text: CharSequence): String {
        if (text.isEmpty()) return ""
        val d = ArrayList<Int>(text.length + 8)
        var i = 0
        while (i < text.length) {
            val cp = codePointAt(text, i)
            data.appendDecomposition(cp, d)
            i += charCount(cp)
        }
        data.reorder(d)
        val out = if (compose) data.compose(d) else d
        val sb = StringBuilder(out.size + 4)
        for (cp in out) appendCodePoint(sb, cp)
        return sb.toString()
    }

    override fun spanQuickCheckYes(text: CharSequence): Int =
        if (compose) data.composeSpanQuickCheckYes(text) else data.decomposeSpanQuickCheckYes(text)

    override fun hasBoundaryBefore(codePoint: Int): Boolean =
        data.flags(codePoint) and (if (compose) Normalizer2Data.COMP_BOUNDARY_BEFORE else Normalizer2Data.DECOMP_BOUNDARY_BEFORE) != 0

    override fun hasBoundaryAfter(codePoint: Int): Boolean =
        data.flags(codePoint) and (if (compose) Normalizer2Data.COMP_BOUNDARY_AFTER else Normalizer2Data.DECOMP_BOUNDARY_AFTER) != 0
}

/**
 * A [Normalizer2] that normalizes only the runs of text whose code points are in [set] and copies the rest, like
 * ICU's `FilteredNormalizer2` (with `UnicodeSet.SpanCondition.SIMPLE`).
 */
public class FilteredNormalizer2(private val normalizer: Normalizer2, private val set: UnicodeSet) : Normalizer2() {
    override fun normalize(text: CharSequence): String {
        val sb = StringBuilder(text.length)
        var contained = true
        var prev = 0
        while (prev < text.length) {
            val limit = set.span(text, prev, contained)
            if (limit > prev) {
                if (contained) sb.append(normalizer.normalize(text.subSequence(prev, limit))) else sb.append(text, prev, limit)
            }
            contained = !contained
            prev = limit
        }
        return sb.toString()
    }

    override fun spanQuickCheckYes(text: CharSequence): Int {
        var contained = true
        var prev = 0
        while (prev < text.length) {
            val limit = set.span(text, prev, contained)
            if (contained) {
                val yes = prev + normalizer.spanQuickCheckYes(text.subSequence(prev, limit))
                if (yes < limit) return yes
            }
            contained = !contained
            prev = limit
        }
        return text.length
    }

    override fun hasBoundaryBefore(codePoint: Int): Boolean = !set.contains(codePoint) || normalizer.hasBoundaryBefore(codePoint)

    override fun hasBoundaryAfter(codePoint: Int): Boolean = !set.contains(codePoint) || normalizer.hasBoundaryAfter(codePoint)
}

/** Decoded normalization data: combining classes, full decompositions and canonical compositions. */
internal class Normalizer2Data private constructor(
    private val ccc: Map<Int, Int>,
    private val decompositions: Map<Int, IntArray>,
    private val compositions: Map<Long, Int>,
    private val quickCheck: QuickCheckTable,
) {
    fun combiningClass(cp: Int): Int = ccc[cp] ?: 0

    /** `(lead ccc << 8) | trail ccc` of [cp]'s full decomposition, like ICU's `Normalizer2Impl.getFCD16`. */
    fun fcd16(cp: Int): Int {
        if (cp in SB until SB + SCOUNT) return 0
        val d = decompositions[cp] ?: return (combiningClass(cp) shl 8) or combiningClass(cp)
        if (d.isEmpty()) return 0
        return (combiningClass(d[0]) shl 8) or combiningClass(d[d.size - 1])
    }

    /** Every code point with a non-zero combining class or a decomposition. */
    fun codePointsWithCccOrDecomposition(): Set<Int> = ccc.keys + decompositions.keys

    fun flags(cp: Int): Int = quickCheck.flags(cp)

    /** ICU's `Normalizer2Impl.composeQuickCheck(s, 0, length, onlyContiguous = false, doSpan = true)`. */
    fun composeSpanQuickCheckYes(s: CharSequence): Int {
        val limit = s.length
        var src = 0
        var prevBoundary = 0
        while (true) {
            var prevSrc: Int
            var c: Int
            var idx: Int
            while (true) {
                if (src == limit) return src
                val unit = s[src]
                if (unit.isHighSurrogate()) {
                    prevSrc = src++
                    if (src != limit && s[src].isLowSurrogate()) {
                        c = ((unit.code - 0xD800) shl 10) + (s[src].code - 0xDC00) + 0x10000
                        src++
                        idx = quickCheck.index(c)
                        if (quickCheck.flagsAt(idx) and COMP_YES_ZERO_CC == 0) break
                    }
                    continue
                }
                c = unit.code
                if (unit.isLowSurrogate()) {
                    src++
                    continue
                }
                idx = quickCheck.index(c)
                if (quickCheck.flagsAt(idx) and COMP_YES_ZERO_CC != 0) {
                    src++
                } else {
                    prevSrc = src++
                    break
                }
            }
            var f = quickCheck.flagsAt(idx)
            if (prevBoundary != prevSrc) {
                prevBoundary = prevSrc
                if (f and COMP_BOUNDARY_BEFORE == 0) {
                    val before = Normalizer2.codePointBefore(s, prevSrc)
                    if (quickCheck.flags(before) and COMP_BOUNDARY_AFTER == 0) prevBoundary -= Normalizer2.charCount(before)
                }
            }
            if (f and MAYBE_OR_NONZERO_CC != 0) {
                var lcc: Int
                var tcc = quickCheck.tccAt(idx)
                while (true) {
                    if (f and MAYBE != 0) return prevBoundary
                    if (src == limit) return src
                    val prevCC = tcc
                    c = Normalizer2.codePointAt(s, src)
                    idx = quickCheck.index(c)
                    f = quickCheck.flagsAt(idx)
                    if (f and MAYBE_OR_NONZERO_CC != 0) {
                        lcc = quickCheck.lccAt(idx)
                        tcc = quickCheck.tccAt(idx)
                        if (!(prevCC <= lcc || lcc == 0)) break
                    } else {
                        break
                    }
                    src += Normalizer2.charCount(c)
                }
                if (f and COMP_YES_ZERO_CC != 0) {
                    prevBoundary = src
                    src += Normalizer2.charCount(c)
                    continue
                }
            }
            return prevBoundary
        }
    }

    /** ICU's `Normalizer2Impl.makeFCD(s, 0, length, null)` — keeps FCD segments unchanged and NFD-decomposes non-FCD segments. */
    fun makeFcd(s: CharSequence): String {
        val len = s.length
        var i = 0
        var prevCC = 0
        var boundary = 0
        var out: StringBuilder? = null
        var copiedUntil = 0

        while (i < len) {
            val cp = Normalizer2.codePointAt(s, i)
            val charLen = Normalizer2.charCount(cp)
            val idx = quickCheck.index(cp)
            val lcc = quickCheck.lccAt(idx)
            val tcc = quickCheck.tccAt(idx)
            if (lcc != 0 && prevCC > lcc) {
                // Scan forward to next lcc == 0 starter to bound the non-FCD segment
                var segEnd = i + charLen
                while (segEnd < len) {
                    val ncp = Normalizer2.codePointAt(s, segEnd)
                    if (quickCheck.lccAt(quickCheck.index(ncp)) == 0) break
                    segEnd += Normalizer2.charCount(ncp)
                }
                val sb = out ?: StringBuilder(len).also { out = it }
                sb.append(s, copiedUntil, boundary)
                val seg = ArrayList<Int>()
                var k = boundary
                while (k < segEnd) {
                    val scp = Normalizer2.codePointAt(s, k)
                    appendDecomposition(scp, seg)
                    k += Normalizer2.charCount(scp)
                }
                reorder(seg)
                for (ocp in seg) Normalizer2.appendCodePoint(sb, ocp)
                copiedUntil = segEnd
                i = segEnd
                boundary = segEnd
                prevCC = 0
            } else {
                if (lcc == 0) boundary = i
                i += charLen
                if (tcc == 0) boundary = i
                prevCC = tcc
            }
        }
        val sb = out ?: return s.toString()
        sb.append(s, copiedUntil, len)
        return sb.toString()
    }

    /** ICU's `Normalizer2Impl.decompose(s, 0, length, null)`, the decomposing `spanQuickCheckYes`. */
    fun decomposeSpanQuickCheckYes(s: CharSequence): Int {
        val limit = s.length
        var src = 0
        var prevBoundary = 0
        var prevCC = 0
        while (true) {
            val prevSrc = src
            var c = 0
            var idx = 0
            while (src != limit) {
                val unit = s[src]
                if (unit.isHighSurrogate()) {
                    if (src + 1 != limit && s[src + 1].isLowSurrogate()) {
                        c = ((unit.code - 0xD800) shl 10) + (s[src + 1].code - 0xDC00) + 0x10000
                        idx = quickCheck.index(c)
                        if (quickCheck.flagsAt(idx) and DECOMP_FAST_YES != 0) src += 2 else break
                    } else {
                        src++
                    }
                    continue
                }
                c = unit.code
                idx = quickCheck.index(c)
                if (unit.isLowSurrogate() || quickCheck.flagsAt(idx) and DECOMP_FAST_YES != 0) src++ else break
            }
            if (src != prevSrc) {
                prevCC = 0
                prevBoundary = src
            }
            if (src == limit) return src
            src += Normalizer2.charCount(c)
            val f = quickCheck.flagsAt(idx)
            if (f and DECOMP_YES != 0) {
                val cc = quickCheck.dccAt(idx)
                if (prevCC <= cc || cc == 0) {
                    prevCC = cc
                    if (cc <= 1) prevBoundary = src
                    continue
                }
            }
            return prevBoundary
        }
    }

    fun appendDecomposition(cp: Int, out: MutableList<Int>) {
        if (cp in SB until SB + SCOUNT) {
            val i = cp - SB
            out += LB + i / NCOUNT
            out += VB + (i % NCOUNT) / TCOUNT
            val t = i % TCOUNT
            if (t != 0) out += TB + t
            return
        }
        val d = decompositions[cp]
        if (d == null) out += cp else for (x in d) out += x
    }

    /** Canonical ordering: a stable sort of each run of non-starters by combining class. */
    fun reorder(d: MutableList<Int>) {
        for (i in 1 until d.size) {
            val c = d[i]
            val k = combiningClass(c)
            if (k == 0) continue
            var j = i
            while (j > 0 && combiningClass(d[j - 1]) > k) {
                d[j] = d[j - 1]
                j--
            }
            d[j] = c
        }
    }

    /** The canonical composition algorithm of UAX #15 over [d], with algorithmic Hangul. */
    fun compose(d: List<Int>): List<Int> {
        if (d.isEmpty()) return d
        val out = ArrayList<Int>(d.size)
        out += d[0]
        var starterPos = 0
        var starter = d[0]
        var last = if (combiningClass(starter) != 0) 256 else 0
        for (idx in 1 until d.size) {
            val c = d[idx]
            val k = combiningClass(c)
            val composite: Int? = when {
                starter in LB until LB + LCOUNT && c in VB until VB + VCOUNT -> SB + ((starter - LB) * VCOUNT + (c - VB)) * TCOUNT
                starter in SB until SB + SCOUNT && (starter - SB) % TCOUNT == 0 && c in TB + 1 until TB + TCOUNT -> starter + (c - TB)
                else -> compositions[(starter.toLong() shl 21) or c.toLong()]
            }
            if (composite != null && (last < k || last == 0)) {
                out[starterPos] = composite
                starter = composite
            } else {
                if (k == 0) {
                    starterPos = out.size
                    starter = c
                }
                last = k
                out += c
            }
        }
        return out
    }

    /** Per-code-point quick-check properties as sorted ranges of `flags`, lead, trail and decompose combining classes. */
    class QuickCheckTable(encoded: String) {
        private val starts: IntArray
        private val values: IntArray
        private val decomposeCcs: IntArray

        init {
            val entries = encoded.split(';').filter { it.isNotEmpty() }
            starts = IntArray(entries.size)
            values = IntArray(entries.size)
            decomposeCcs = IntArray(entries.size)
            for ((i, e) in entries.withIndex()) {
                val p = e.split(' ')
                starts[i] = p[0].toInt(16)
                values[i] = p[2].toInt(16) or (p[3].toInt(16) shl 9) or (p[4].toInt(16) shl 17)
                decomposeCcs[i] = p[5].toInt(16)
            }
        }

        fun index(cp: Int): Int {
            var lo = 0
            var hi = starts.size - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) ushr 1
                if (starts[mid] <= cp) lo = mid else hi = mid - 1
            }
            return lo
        }

        fun flags(cp: Int): Int = flagsAt(index(cp))

        fun flagsAt(i: Int): Int = values[i] and 0x1FF

        fun lccAt(i: Int): Int = (values[i] ushr 9) and 0xFF

        fun tccAt(i: Int): Int = (values[i] ushr 17) and 0xFF

        fun dccAt(i: Int): Int = decomposeCcs[i]
    }

    companion object {
        const val COMP_YES_ZERO_CC = 1
        const val MAYBE_OR_NONZERO_CC = 2
        const val MAYBE = 4
        const val COMP_BOUNDARY_BEFORE = 8
        const val COMP_BOUNDARY_AFTER = 16
        const val DECOMP_FAST_YES = 32
        const val DECOMP_YES = 64
        const val DECOMP_BOUNDARY_BEFORE = 128
        const val DECOMP_BOUNDARY_AFTER = 256

        private const val SB = 0xAC00
        private const val LB = 0x1100
        private const val VB = 0x1161
        private const val TB = 0x11A7
        private const val LCOUNT = 19
        private const val VCOUNT = 21
        private const val TCOUNT = 28
        private const val NCOUNT = VCOUNT * TCOUNT
        private const val SCOUNT = LCOUNT * NCOUNT

        private val cccTable: Map<Int, Int> by lazy {
            val m = HashMap<Int, Int>()
            for (entry in NormalizationData.CCC.split(';')) {
                if (entry.isEmpty()) continue
                val (a, b, c) = entry.split(' ')
                val cls = c.toInt(16)
                for (cp in a.toInt(16)..b.toInt(16)) m[cp] = cls
            }
            m
        }

        private fun applyDecompositions(base: Map<Int, IntArray>, delta: String): Map<Int, IntArray> {
            val m = HashMap(base)
            for (entry in delta.split(';')) {
                if (entry.isEmpty()) continue
                val eq = entry.indexOf('=')
                val cp = entry.substring(0, eq).toInt(16)
                val rest = entry.substring(eq + 1)
                val mapping = if (rest.isEmpty()) IntArray(0) else rest.split(' ').map { it.toInt(16) }.toIntArray()
                if (mapping.size == 1 && mapping[0] == cp) m.remove(cp) else m[cp] = mapping
            }
            return m
        }

        private fun applyCompositions(base: Map<Long, Int>, delta: String): Map<Long, Int> {
            val entries = delta.split(';').filter { it.isNotEmpty() }
            val removed = entries.filter { it[0] == '-' }.mapTo(HashSet()) { it.substring(1).toInt(16) }
            val m = HashMap<Long, Int>()
            for ((k, c) in base) if (c !in removed) m[k] = c
            for (entry in entries) {
                if (entry[0] != '+') continue
                val (a, b, c) = entry.substring(1).split(' ')
                m[(a.toLong(16) shl 21) or b.toLong(16)] = c.toInt(16)
            }
            return m
        }

        private val nfcDec by lazy { applyDecompositions(emptyMap(), NormalizationData.NFC_DECOMPOSITIONS) }
        private val nfcComp by lazy { applyCompositions(emptyMap(), NormalizationData.NFC_COMPOSITIONS) }
        private val nfkcDec by lazy { applyDecompositions(nfcDec, NormalizationData.NFKC_DECOMPOSITIONS) }
        private val nfkcComp by lazy { applyCompositions(nfcComp, NormalizationData.NFKC_COMPOSITIONS) }
        private val nfkcCfDec by lazy { applyDecompositions(nfkcDec, NormalizationData.NFKC_CF_DECOMPOSITIONS) }
        private val nfkcCfComp by lazy { applyCompositions(nfkcComp, NormalizationData.NFKC_CF_COMPOSITIONS) }
        private val nfkcScfDec by lazy { applyDecompositions(nfkcCfDec, NormalizationData.NFKC_SCF_DECOMPOSITIONS) }
        private val nfkcScfComp by lazy { applyCompositions(nfkcCfComp, NormalizationData.NFKC_SCF_COMPOSITIONS) }
        private val utr30Dec by lazy { applyDecompositions(nfkcCfDec, NormalizationData.UTR30_DECOMPOSITIONS) }
        private val utr30Comp by lazy { applyCompositions(nfkcCfComp, NormalizationData.UTR30_COMPOSITIONS) }

        val nfc: Normalizer2Data by lazy { Normalizer2Data(cccTable, nfcDec, nfcComp, QuickCheckTable(NormalizationData.NFC_QUICK_CHECK)) }
        val nfkc: Normalizer2Data by lazy { Normalizer2Data(cccTable, nfkcDec, nfkcComp, QuickCheckTable(NormalizationData.NFKC_QUICK_CHECK)) }
        val nfkcCf: Normalizer2Data by lazy { Normalizer2Data(cccTable, nfkcCfDec, nfkcCfComp, QuickCheckTable(NormalizationData.NFKC_CF_QUICK_CHECK)) }
        val nfkcScf: Normalizer2Data by lazy { Normalizer2Data(cccTable, nfkcScfDec, nfkcScfComp, QuickCheckTable(NormalizationData.NFKC_SCF_QUICK_CHECK)) }
        val utr30: Normalizer2Data by lazy { Normalizer2Data(cccTable, utr30Dec, utr30Comp, QuickCheckTable(NormalizationData.UTR30_QUICK_CHECK)) }
    }
}
