package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.Fst

/**
 * Autocomplete suggester extending [AnalyzingSuggester] with fuzzy edit-distance prefix matching
 * over the analyzed transducer.
 *
 * Mirrors Apache Lucene's `FuzzySuggester`: matches terms within [maxEdits] edits (up to `2`)
 * using optimal string alignment Damerau-Levenshtein when [transpositions] is `true`, or classic
 * Levenshtein when `false`. Comparisons operate on analyzed UTF-8 bytes by default, or on Unicode
 * code points when [unicodeAware] is `true`.
 *
 * @property maxEdits Maximum allowed edit distance in `0..2`. Defaults to [DEFAULT_MAX_EDITS] (`1`).
 * @property transpositions When `true`, adjacent character transpositions count as `1` edit
 *   (Damerau-Levenshtein); when `false`, classic Levenshtein applies. Defaults to `true`.
 * @property nonFuzzyPrefix Number of leading bytes (or code points when [unicodeAware] is `true`)
 *   that must match verbatim without edits. Defaults to [DEFAULT_NON_FUZZY_PREFIX] (`1`).
 * @property minFuzzyLength Minimum analyzed key length before fuzzy edits are permitted. Keys
 *   shorter than this fall back to exact prefix matching. Defaults to [DEFAULT_MIN_FUZZY_LENGTH] (`3`).
 * @property unicodeAware When `true`, [maxEdits], [transpositions], [nonFuzzyPrefix], and
 *   [minFuzzyLength] operate in Unicode code-point space instead of raw UTF-8 byte space.
 */
public class FuzzySuggester(
    indexAnalyzer: Analyzer = StandardAnalyzer,
    queryAnalyzer: Analyzer = indexAnalyzer,
    exactFirst: Boolean = true,
    preserveSep: Boolean = true,
    maxSurfaceFormsPerAnalyzedForm: Int = DEFAULT_MAX_SURFACE_FORMS,
    maxGraphExpansions: Int = -1,
    preservePositionIncrements: Boolean = true,
    public val maxEdits: Int = DEFAULT_MAX_EDITS,
    public val transpositions: Boolean = DEFAULT_TRANSPOSITIONS,
    public val nonFuzzyPrefix: Int = DEFAULT_NON_FUZZY_PREFIX,
    public val minFuzzyLength: Int = DEFAULT_MIN_FUZZY_LENGTH,
    public val unicodeAware: Boolean = DEFAULT_UNICODE_AWARE,
) : AnalyzingSuggester(
    indexAnalyzer = indexAnalyzer,
    queryAnalyzer = queryAnalyzer,
    exactFirst = exactFirst,
    preserveSep = preserveSep,
    maxSurfaceFormsPerAnalyzedForm = maxSurfaceFormsPerAnalyzedForm,
    maxGraphExpansions = maxGraphExpansions,
    preservePositionIncrements = preservePositionIncrements,
) {
    init {
        require(maxEdits in 0..MAX_SUPPORTED_EDITS) {
            "maxEdits must be between 0 and $MAX_SUPPORTED_EDITS (got $maxEdits)"
        }
        require(nonFuzzyPrefix >= 0) {
            "nonFuzzyPrefix must be >= 0 (got $nonFuzzyPrefix)"
        }
        require(minFuzzyLength >= 0) {
            "minFuzzyLength must be >= 0 (got $minFuzzyLength)"
        }
    }

    override fun isUnicodeAware(): Boolean = unicodeAware

    override fun collectFullPrefixPaths(
        exactPrefixPaths: List<FstPrefixPath<OutputPair<Long, BytesRef>>>,
        queryPaths: List<AnalyzedPath>,
        fst: Fst<OutputPair<Long, BytesRef>>,
    ): List<FstPrefixPath<OutputPair<Long, BytesRef>>> {
        if (maxEdits == 0) {
            return exactPrefixPaths
        }

        val collected = ArrayList<FstPrefixPath<OutputPair<Long, BytesRef>>>()
        val seenNodes = HashSet<Pair<Long, IntArrayWrapper>>()

        fun addUnique(path: FstPrefixPath<OutputPair<Long, BytesRef>>) {
            val key = path.arc.target to IntArrayWrapper(path.input)
            if (seenNodes.add(key)) {
                collected.add(path)
            }
        }

        for (qPath in queryPaths) {
            val symbols =
                if (unicodeAware) {
                    qPath.codePoints
                } else {
                    IntArray(qPath.bytes.size) { qPath.bytes[it].toInt() and 0xFF }
                }

            if (symbols.size <= nonFuzzyPrefix || symbols.size < minFuzzyLength) {
                for (exact in intersectExactPrefixPaths(fst, listOf(qPath.bytes))) {
                    addUnique(exact)
                }
                continue
            }

            // Follow exact prefix bytes first.
            val prefixBytes =
                if (unicodeAware) {
                    encodeCodePointsToUtf8(symbols, 0, nonFuzzyPrefix)
                } else {
                    qPath.bytes.copyOfRange(0, nonFuzzyPrefix)
                }
            val startExact = intersectExactPrefixPaths(fst, listOf(prefixBytes))
            if (startExact.isEmpty()) {
                continue
            }

            val suffixPattern = symbols.copyOfRange(nonFuzzyPrefix, symbols.size)
            val startPath = startExact[0]
            val initialRow = IntArray(suffixPattern.size + 1) { it }
            val bytesReader = fst.getBytesReader()

            if (unicodeAware) {
                searchUnicodeDfs(
                    fst = fst,
                    bytesReader = bytesReader,
                    arc = startPath.arc,
                    accOutput = startPath.output,
                    accInput = startPath.input.toMutableList(),
                    pattern = suffixPattern,
                    depth = 0,
                    prevChar = -1,
                    dpPrev2 = null,
                    dpPrev = initialRow,
                    onAccept = ::addUnique,
                )
            } else {
                searchByteDfs(
                    fst = fst,
                    bytesReader = bytesReader,
                    arc = startPath.arc,
                    accOutput = startPath.output,
                    accInput = startPath.input.toMutableList(),
                    pattern = suffixPattern,
                    depth = 0,
                    prevChar = -1,
                    dpPrev2 = null,
                    dpPrev = initialRow,
                    onAccept = ::addUnique,
                )
            }
        }

        return collected
    }

    private fun advanceDp(
        symbol: Int,
        pattern: IntArray,
        depth: Int,
        prevChar: Int,
        dpPrev2: IntArray?,
        dpPrev: IntArray,
    ): IntArray {
        val m = pattern.size
        val dpCurr = IntArray(m + 1)
        dpCurr[0] = depth
        for (j in 1..m) {
            val subCost = if (pattern[j - 1] == symbol) 0 else 1
            var d = minOf(
                dpCurr[j - 1] + 1,
                dpPrev[j] + 1,
                dpPrev[j - 1] + subCost,
            )
            if (transpositions && depth >= 2 && j >= 2 && dpPrev2 != null &&
                pattern[j - 1] == prevChar && pattern[j - 2] == symbol
            ) {
                d = minOf(d, dpPrev2[j - 2] + 1)
            }
            dpCurr[j] = d
        }
        return dpCurr
    }

    private fun canEverAccept(dpCurr: IntArray, dpPrev: IntArray): Boolean {
        var minCurr = Int.MAX_VALUE
        for (v in dpCurr) {
            if (v < minCurr) minCurr = v
        }
        if (minCurr <= maxEdits) return true
        if (transpositions) {
            var minPrev = Int.MAX_VALUE
            for (v in dpPrev) {
                if (v < minPrev) minPrev = v
            }
            if (minPrev + 1 <= maxEdits) return true
        }
        return false
    }

    private fun searchByteDfs(
        fst: Fst<OutputPair<Long, BytesRef>>,
        bytesReader: com.oddlyclever.kucene.compat.lucene.fst.BytesReader,
        arc: Fst.Arc<OutputPair<Long, BytesRef>>,
        accOutput: OutputPair<Long, BytesRef>,
        accInput: MutableList<Int>,
        pattern: IntArray,
        depth: Int,
        prevChar: Int,
        dpPrev2: IntArray?,
        dpPrev: IntArray,
        onAccept: (FstPrefixPath<OutputPair<Long, BytesRef>>) -> Unit,
    ) {
        if (dpPrev[pattern.size] <= maxEdits) {
            onAccept(
                FstPrefixPath(
                    arc = Fst.Arc<OutputPair<Long, BytesRef>>().copyFrom(arc),
                    output = accOutput,
                    input = accInput.toIntArray(),
                ),
            )
            // Stop at minimal accepting prefix: TopNSearcher explores all completions under it.
            return
        }

        if (!Fst.targetHasArcs(arc)) {
            return
        }

        val nextDepth = depth + 1
        val childArc = Fst.Arc<OutputPair<Long, BytesRef>>()
        fst.readFirstRealTargetArc(arc.target, childArc, bytesReader)
        while (true) {
            val snapshot = Fst.Arc<OutputPair<Long, BytesRef>>().copyFrom(childArc)
            val label = snapshot.label
            val dpCurr = advanceDp(label, pattern, nextDepth, prevChar, dpPrev2, dpPrev)
            if (canEverAccept(dpCurr, dpPrev)) {
                val childOut = outputs.add(accOutput, snapshot.output ?: outputs.noOutput)
                accInput.add(label)
                searchByteDfs(
                    fst = fst,
                    bytesReader = bytesReader,
                    arc = snapshot,
                    accOutput = childOut,
                    accInput = accInput,
                    pattern = pattern,
                    depth = nextDepth,
                    prevChar = label,
                    dpPrev2 = dpPrev,
                    dpPrev = dpCurr,
                    onAccept = onAccept,
                )
                accInput.removeAt(accInput.lastIndex)
            }
            if (snapshot.isLast) break
            fst.readNextRealArc(childArc.copyFrom(snapshot), bytesReader)
        }
    }

    private fun searchUnicodeDfs(
        fst: Fst<OutputPair<Long, BytesRef>>,
        bytesReader: com.oddlyclever.kucene.compat.lucene.fst.BytesReader,
        arc: Fst.Arc<OutputPair<Long, BytesRef>>,
        accOutput: OutputPair<Long, BytesRef>,
        accInput: MutableList<Int>,
        pattern: IntArray,
        depth: Int,
        prevChar: Int,
        dpPrev2: IntArray?,
        dpPrev: IntArray,
        onAccept: (FstPrefixPath<OutputPair<Long, BytesRef>>) -> Unit,
    ) {
        if (dpPrev[pattern.size] <= maxEdits) {
            onAccept(
                FstPrefixPath(
                    arc = Fst.Arc<OutputPair<Long, BytesRef>>().copyFrom(arc),
                    output = accOutput,
                    input = accInput.toIntArray(),
                ),
            )
            return
        }

        if (!Fst.targetHasArcs(arc)) {
            return
        }

        // Decode 1..4 UTF-8 arc transitions from `arc` to yield complete Unicode code points.
        collectUtf8CodePoints(
            fst = fst,
            bytesReader = bytesReader,
            startArc = arc,
            startOutput = accOutput,
            startInput = accInput,
        ) { cp, endArc, endOut, endInput ->
            val nextDepth = depth + 1
            val dpCurr = advanceDp(cp, pattern, nextDepth, prevChar, dpPrev2, dpPrev)
            if (canEverAccept(dpCurr, dpPrev)) {
                searchUnicodeDfs(
                    fst = fst,
                    bytesReader = bytesReader,
                    arc = endArc,
                    accOutput = endOut,
                    accInput = endInput,
                    pattern = pattern,
                    depth = nextDepth,
                    prevChar = cp,
                    dpPrev2 = dpPrev,
                    dpPrev = dpCurr,
                    onAccept = onAccept,
                )
            }
        }
    }

    private fun collectUtf8CodePoints(
        fst: Fst<OutputPair<Long, BytesRef>>,
        bytesReader: com.oddlyclever.kucene.compat.lucene.fst.BytesReader,
        startArc: Fst.Arc<OutputPair<Long, BytesRef>>,
        startOutput: OutputPair<Long, BytesRef>,
        startInput: MutableList<Int>,
        onCodePoint: (
            cp: Int,
            endArc: Fst.Arc<OutputPair<Long, BytesRef>>,
            endOutput: OutputPair<Long, BytesRef>,
            endInput: MutableList<Int>,
        ) -> Unit,
    ) {
        if (!Fst.targetHasArcs(startArc)) return
        val b1Arc = Fst.Arc<OutputPair<Long, BytesRef>>()
        fst.readFirstRealTargetArc(startArc.target, b1Arc, bytesReader)
        while (true) {
            val s1 = Fst.Arc<OutputPair<Long, BytesRef>>().copyFrom(b1Arc)
            val b1 = s1.label
            val out1 = outputs.add(startOutput, s1.output ?: outputs.noOutput)
            startInput.add(b1)
            when {
                b1 <= 0x7F -> {
                    onCodePoint(b1, s1, out1, startInput)
                }
                b1 in 0xC2..0xDF && Fst.targetHasArcs(s1) -> {
                    descendContinuation(fst, bytesReader, s1, out1, startInput, 1, b1 and 0x1F, onCodePoint)
                }
                b1 in 0xE0..0xEF && Fst.targetHasArcs(s1) -> {
                    descendContinuation(fst, bytesReader, s1, out1, startInput, 2, b1 and 0x0F, onCodePoint)
                }
                b1 in 0xF0..0xF4 && Fst.targetHasArcs(s1) -> {
                    descendContinuation(fst, bytesReader, s1, out1, startInput, 3, b1 and 0x07, onCodePoint)
                }
            }
            startInput.removeAt(startInput.lastIndex)
            if (s1.isLast) break
            fst.readNextRealArc(b1Arc.copyFrom(s1), bytesReader)
        }
    }

    private fun descendContinuation(
        fst: Fst<OutputPair<Long, BytesRef>>,
        bytesReader: com.oddlyclever.kucene.compat.lucene.fst.BytesReader,
        parentArc: Fst.Arc<OutputPair<Long, BytesRef>>,
        parentOut: OutputPair<Long, BytesRef>,
        accInput: MutableList<Int>,
        remainingContBytes: Int,
        accCodePoint: Int,
        onCodePoint: (
            cp: Int,
            endArc: Fst.Arc<OutputPair<Long, BytesRef>>,
            endOutput: OutputPair<Long, BytesRef>,
            endInput: MutableList<Int>,
        ) -> Unit,
    ) {
        if (!Fst.targetHasArcs(parentArc)) return
        val cArc = Fst.Arc<OutputPair<Long, BytesRef>>()
        fst.readFirstRealTargetArc(parentArc.target, cArc, bytesReader)
        while (true) {
            val snap = Fst.Arc<OutputPair<Long, BytesRef>>().copyFrom(cArc)
            val b = snap.label
            if (b in 0x80..0xBF) {
                val cp = (accCodePoint shl 6) or (b and 0x3F)
                val out = outputs.add(parentOut, snap.output ?: outputs.noOutput)
                accInput.add(b)
                if (remainingContBytes == 1) {
                    if (cp in 0x80..0x10FFFF && (cp !in 0xD800..0xDFFF)) {
                        onCodePoint(cp, snap, out, accInput)
                    }
                } else {
                    descendContinuation(
                        fst = fst,
                        bytesReader = bytesReader,
                        parentArc = snap,
                        parentOut = out,
                        accInput = accInput,
                        remainingContBytes = remainingContBytes - 1,
                        accCodePoint = cp,
                        onCodePoint = onCodePoint,
                    )
                }
                accInput.removeAt(accInput.lastIndex)
            }
            if (snap.isLast) break
            fst.readNextRealArc(cArc.copyFrom(snap), bytesReader)
        }
    }

    private class IntArrayWrapper(val array: IntArray) {
        override fun equals(other: Any?): Boolean =
            other is IntArrayWrapper && array.contentEquals(other.array)

        override fun hashCode(): Int = array.contentHashCode()
    }

    public companion object {
        /** Maximum edit distance supported (`2`). */
        public const val MAX_SUPPORTED_EDITS: Int = 2

        /** Default maximum edit distance (`1`). */
        public const val DEFAULT_MAX_EDITS: Int = 1

        /** Default transposition mode (`true`). */
        public const val DEFAULT_TRANSPOSITIONS: Boolean = true

        /** Default non-fuzzy prefix length (`1`). */
        public const val DEFAULT_NON_FUZZY_PREFIX: Int = 1

        /** Default minimum length before fuzzy matching applies (`3`). */
        public const val DEFAULT_MIN_FUZZY_LENGTH: Int = 3

        /** Default Unicode awareness setting (`false`). */
        public const val DEFAULT_UNICODE_AWARE: Boolean = false

        private fun encodeCodePointsToUtf8(codePoints: IntArray, offset: Int, count: Int): ByteArray {
            val out = ArrayList<Byte>(count * 2)
            for (i in offset until offset + count) {
                val cp = codePoints[i]
                when {
                    cp <= 0x7F -> out.add(cp.toByte())
                    cp <= 0x7FF -> {
                        out.add((0xC0 or (cp shr 6)).toByte())
                        out.add((0x80 or (cp and 0x3F)).toByte())
                    }
                    cp <= 0xFFFF -> {
                        out.add((0xE0 or (cp shr 12)).toByte())
                        out.add((0x80 or ((cp shr 6) and 0x3F)).toByte())
                        out.add((0x80 or (cp and 0x3F)).toByte())
                    }
                    else -> {
                        out.add((0xF0 or (cp shr 18)).toByte())
                        out.add((0x80 or ((cp shr 12) and 0x3F)).toByte())
                        out.add((0x80 or ((cp shr 6) and 0x3F)).toByte())
                        out.add((0x80 or (cp and 0x3F)).toByte())
                    }
                }
            }
            return ByteArray(out.size) { out[it] }
        }
    }
}
