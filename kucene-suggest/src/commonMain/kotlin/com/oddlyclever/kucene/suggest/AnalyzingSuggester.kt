package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.compat.lucene.fst.ByteSequenceOutputs
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.PositiveIntOutputs
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

/**
 * Autocomplete suggester that analyzes each input surface form into an FST-backed weighted prefix
 * transducer and analyzes lookup queries the same way at query time.
 *
 * Mirrors Apache Lucene's `AnalyzingSuggester`: suggestions match on their analyzed token byte
 * sequences while returning original unanalyzed surface forms ranked by descending weight (with
 * ties broken lexicographically by analyzed form, matching Lucene's `AnalyzingComparator` and
 * `TopNSearcher`).
 *
 * @property indexAnalyzer [Analyzer] used to analyze surface forms at build time.
 * @property queryAnalyzer [Analyzer] used to analyze query text at lookup time.
 * @property exactFirst When `true`, an exact match against an input's analyzed form and surface text
 *   is always returned first, regardless of weight.
 * @property preserveSep When `true`, token boundaries (`U+001F`) are preserved during analysis and
 *   matching so multi-token queries stay aligned to token boundaries.
 * @property maxSurfaceFormsPerAnalyzedForm Maximum number of distinct surface forms retained per
 *   analyzed form (keeping the highest-weight ones). Defaults to `256`.
 * @property maxGraphExpansions Maximum number of paths expanded when an analyzer emits multiple
 *   tokens at the same position, or `-1` for unlimited. Defaults to `-1`.
 * @property preservePositionIncrements When `true`, position gaps (e.g. from stop words) remain as
 *   separator holes in analyzed sequences. Set to `false` when stop words should be ignored in
 *   prefix matching. Defaults to `true`.
 */
public open class AnalyzingSuggester(
    public val indexAnalyzer: Analyzer = StandardAnalyzer,
    public val queryAnalyzer: Analyzer = indexAnalyzer,
    public val exactFirst: Boolean = true,
    public val preserveSep: Boolean = true,
    public val maxSurfaceFormsPerAnalyzedForm: Int = DEFAULT_MAX_SURFACE_FORMS,
    public val maxGraphExpansions: Int = -1,
    public val preservePositionIncrements: Boolean = true,
) {
    internal val outputs = PairOutputs(PositiveIntOutputs, ByteSequenceOutputs)

    private var fst: Fst<OutputPair<Long, BytesRef>>? = null
    private var maxAnalyzedPathsForOneInput: Int = 0
    private var hasPayloads: Boolean = false

    /** Total number of analyzed paths indexed into the suggester. */
    public var count: Long = 0L
        private set

    init {
        require(maxSurfaceFormsPerAnalyzedForm > 0) {
            "maxSurfaceFormsPerAnalyzedForm must be > 0 (got $maxSurfaceFormsPerAnalyzedForm)"
        }
        require(maxSurfaceFormsPerAnalyzedForm <= 256) {
            "maxSurfaceFormsPerAnalyzedForm must be <= 256 (got $maxSurfaceFormsPerAnalyzedForm)"
        }
    }

    /**
     * Builds (or rebuilds) the internal weighted FST from [entries].
     */
    public fun build(entries: Iterable<SuggestEntry>) {
        val entryList = entries.toList()
        hasPayloads = entryList.any { it.payload != null }

        val rawRecords = ArrayList<BuildRecord>()
        var maxPaths = 0
        var builtCount = 0L

        for (entry in entryList) {
            require(entry.weight in 0L..Int.MAX_VALUE.toLong()) {
                "cannot encode weight outside 0..Int.MAX_VALUE: ${entry.weight}"
            }
            val surfaceBytes = entry.term.encodeToByteArray()
            if (hasPayloads) {
                require(surfaceBytes.none { it == PAYLOAD_SEP_BYTE }) {
                    "surface form cannot contain unit separator character U+001F; this character is reserved"
                }
            }
            val payloadBytes = if (hasPayloads) (entry.payload ?: EMPTY_BYTES) else EMPTY_BYTES
            val cost = encodeWeight(entry.weight)

            val paths = analyzeToBytePaths(
                text = entry.term,
                analyzer = indexAnalyzer,
                unicodeArcs = isUnicodeAware(),
            )
            val bytePaths = paths.map { it.bytes }
            maxPaths = maxOf(maxPaths, bytePaths.size)
            for (analyzedBytes in bytePaths) {
                rawRecords.add(
                    BuildRecord(
                        analyzed = analyzedBytes,
                        cost = cost,
                        surface = surfaceBytes,
                        payload = payloadBytes,
                    ),
                )
                builtCount++
            }
        }

        rawRecords.sortWith { a, b ->
            val cmp = compareUnsignedBytes(a.analyzed, b.analyzed)
            if (cmp != 0) return@sortWith cmp
            val costCmp = a.cost.compareTo(b.cost)
            if (costCmp != 0) return@sortWith costCmp
            val surfCmp = compareUnsignedBytes(a.surface, b.surface)
            if (surfCmp != 0) return@sortWith surfCmp
            compareUnsignedBytes(a.payload, b.payload)
        }

        val compiler = FstCompiler(InputType.Byte1, outputs)
        var previousAnalyzed: ByteArray? = null
        val seenSurfaceForms = HashSet<BytesRef>()
        var dedup = 0

        for (record in rawRecords) {
            val prev = previousAnalyzed
            val surfaceRef = BytesRef(record.surface)
            if (prev == null) {
                previousAnalyzed = record.analyzed
                seenSurfaceForms.add(surfaceRef)
                dedup = 0
            } else if (prev.contentEquals(record.analyzed)) {
                dedup++
                if (dedup >= maxSurfaceFormsPerAnalyzedForm) {
                    continue
                }
                if (!seenSurfaceForms.add(surfaceRef)) {
                    continue
                }
            } else {
                dedup = 0
                previousAnalyzed = record.analyzed
                seenSurfaceForms.clear()
                seenSurfaceForms.add(surfaceRef)
            }

            val keyWithDedup = ByteArray(record.analyzed.size + 2)
            record.analyzed.copyInto(keyWithDedup, destinationOffset = 0)
            keyWithDedup[record.analyzed.size] = END_BYTE
            keyWithDedup[record.analyzed.size + 1] = (dedup and 0xFF).toByte()

            val output2 =
                if (!hasPayloads) {
                    surfaceRef
                } else {
                    val combined = ByteArray(record.surface.size + 1 + record.payload.size)
                    record.surface.copyInto(combined, destinationOffset = 0)
                    combined[record.surface.size] = PAYLOAD_SEP_BYTE
                    record.payload.copyInto(combined, destinationOffset = record.surface.size + 1)
                    BytesRef(combined)
                }

            compiler.add(keyWithDedup, outputs.newPair(record.cost, output2))
        }

        fst = compiler.compileToFst()
        maxAnalyzedPathsForOneInput = maxPaths
        count = builtCount
    }

    /**
     * Looks up up to [num] suggestions matching [key].
     */
    public fun lookup(key: CharSequence, num: Int): List<LookupResult> {
        require(num > 0) { "num must be > 0 (got $num)" }
        val activeFst = fst ?: return emptyList()

        val keyString = key.toString()
        for (i in keyString.indices) {
            val ch = keyString[i]
            require(ch != '\u001E') {
                "lookup key cannot contain HOLE character U+001E; this character is reserved"
            }
            require(ch != '\u001F') {
                "lookup key cannot contain unit separator character U+001F; this character is reserved"
            }
        }

        val queryPaths = analyzeToBytePaths(
            text = keyString,
            analyzer = queryAnalyzer,
            unicodeArcs = isUnicodeAware(),
        )
        if (queryPaths.isEmpty()) {
            return emptyList()
        }

        val utf8Key = BytesRef.fromUtf8(keyString)
        val exactPrefixPaths = intersectExactPrefixPaths(activeFst, queryPaths.map { it.bytes })
        val results = ArrayList<LookupResult>()
        val bytesReader = activeFst.getBytesReader()
        val scratchArc = Fst.Arc<OutputPair<Long, BytesRef>>()

        if (exactFirst && exactPrefixPaths.isNotEmpty()) {
            var exactNodeCount = 0
            val endPaths = ArrayList<FstPrefixPath<OutputPair<Long, BytesRef>>>()
            for (path in exactPrefixPaths) {
                val endArc = activeFst.findTargetArc(END_BYTE.toInt() and 0xFF, path.arc, scratchArc, bytesReader)
                if (endArc != null) {
                    exactNodeCount++
                    val endInput = IntArray(path.input.size + 1)
                    path.input.copyInto(endInput)
                    endInput[path.input.size] = END_BYTE.toInt() and 0xFF
                    endPaths.add(
                        FstPrefixPath(
                            arc = Fst.Arc<OutputPair<Long, BytesRef>>().copyFrom(endArc),
                            output = outputs.add(path.output, endArc.output ?: outputs.noOutput),
                            input = endInput,
                        ),
                    )
                }
            }

            if (endPaths.isNotEmpty()) {
                val depth = maxOf(1, exactNodeCount * maxSurfaceFormsPerAnalyzedForm)
                val exactCompletions = topNSearch(
                    fst = activeFst,
                    startPaths = endPaths,
                    allowEmptyString = false,
                    topN = depth,
                    maxQueueDepth = depth,
                    comparator = WEIGHT_COMPARATOR,
                )
                for (completion in exactCompletions) {
                    val out2 = completion.output.output2
                    if (sameSurfaceForm(utf8Key, out2)) {
                        results.add(toLookupResult(completion.output.output1, out2))
                        break
                    }
                }
                if (results.size == num) {
                    return results
                }
            }
        }

        val fullPrefixPaths = collectFullPrefixPaths(exactPrefixPaths, queryPaths, activeFst)
        if (fullPrefixPaths.isEmpty()) {
            return results
        }

        val remaining = num - results.size
        val queueDepth = maxOf(remaining, num * maxOf(1, maxAnalyzedPathsForOneInput))
        val seenOutputs = HashSet<BytesRef>()
        val completions = topNSearch(
            fst = activeFst,
            startPaths = fullPrefixPaths,
            allowEmptyString = true,
            topN = remaining,
            maxQueueDepth = queueDepth,
            comparator = WEIGHT_COMPARATOR,
        ) { _, output ->
            if (!seenOutputs.add(output.output2)) {
                return@topNSearch false
            }
            if (!exactFirst) {
                true
            } else {
                !sameSurfaceForm(utf8Key, output.output2)
            }
        }

        for (completion in completions) {
            results.add(toLookupResult(completion.output.output1, completion.output.output2))
            if (results.size == num) {
                break
            }
        }

        return results
    }

    /**
     * Serializes the compiled transducer and state to [output], matching Apache Lucene's
     * `AnalyzingSuggester.store`. Returns `false` if the suggester has not been built or is empty.
     */
    public fun store(output: DataOutput): Boolean {
        output.writeVLong(count)
        val activeFst = fst ?: return false
        activeFst.save(output, output)
        output.writeVInt(maxAnalyzedPathsForOneInput)
        output.writeByte(if (hasPayloads) 1 else 0)
        return true
    }

    /**
     * Loads a previously serialized transducer from [input], matching Apache Lucene's
     * `AnalyzingSuggester.load`.
     */
    public fun load(input: DataInput): Boolean {
        count = input.readVLong()
        fst = Fst.read(input, input, outputs)
        maxAnalyzedPathsForOneInput = input.readVInt()
        hasPayloads = input.readByte() == 1.toByte()
        return true
    }

    /**
     * Returns the weight associated with [key], or throws [UnsupportedOperationException] matching
     * Apache Lucene's `AnalyzingSuggester.get`.
     */
    public open fun get(@Suppress("UNUSED_PARAMETER") key: CharSequence): Any? {
        throw UnsupportedOperationException()
    }

    internal open fun isUnicodeAware(): Boolean = false

    internal open fun collectFullPrefixPaths(
        exactPrefixPaths: List<FstPrefixPath<OutputPair<Long, BytesRef>>>,
        queryPaths: List<AnalyzedPath>,
        fst: Fst<OutputPair<Long, BytesRef>>,
    ): List<FstPrefixPath<OutputPair<Long, BytesRef>>> = exactPrefixPaths

    internal fun intersectExactPrefixPaths(
        fst: Fst<OutputPair<Long, BytesRef>>,
        paths: List<ByteArray>,
    ): List<FstPrefixPath<OutputPair<Long, BytesRef>>> {
        val reader = fst.getBytesReader()
        val scratchArc = Fst.Arc<OutputPair<Long, BytesRef>>()
        val result = ArrayList<FstPrefixPath<OutputPair<Long, BytesRef>>>()
        for (bytes in paths) {
            val arc = fst.getFirstArc(Fst.Arc())
            var accOutput = outputs.noOutput
            var matched = true
            val intPath = IntArray(bytes.size)
            for (i in bytes.indices) {
                val label = bytes[i].toInt() and 0xFF
                intPath[i] = label
                val next = fst.findTargetArc(label, arc, scratchArc, reader)
                if (next == null) {
                    matched = false
                    break
                }
                accOutput = outputs.add(accOutput, next.output ?: outputs.noOutput)
                arc.copyFrom(next)
            }
            if (matched) {
                result.add(FstPrefixPath(arc = arc, output = accOutput, input = intPath))
            }
        }
        return result
    }

    internal class AnalyzedPath(
        val bytes: ByteArray,
        val codePoints: IntArray,
    )

    internal fun analyzeToBytePaths(
        text: String,
        analyzer: Analyzer,
        unicodeArcs: Boolean,
    ): List<AnalyzedPath> {
        val tokens = analyzer.tokenize("", text)
        if (tokens.isEmpty()) {
            return emptyList()
        }

        // Group tokens by position in sorted position order.
        val grouped = ArrayList<Pair<Int, MutableList<Token>>>()
        val byPos = HashMap<Int, MutableList<Token>>()
        for (token in tokens) {
            val bucket = byPos[token.position]
            if (bucket != null) {
                bucket.add(token)
            } else {
                val list = mutableListOf(token)
                byPos[token.position] = list
                grouped.add(token.position to list)
            }
        }
        grouped.sortBy { it.first }

        val maxEndOffset = tokens.maxOf { it.endOffset }
        val hasTrailingOffsetGap = text.length > maxEndOffset

        // Build expanded sequences via BFS/cartesian combination over position buckets.
        var states = mutableListOf(PathBuilder())
        var prevNormalizedPos = -1
        var prevRawPos = -1

        for ((idx, entry) in grouped.withIndex()) {
            val rawPos = entry.first
            val groupTokens = entry.second
            val holeSeps: Int =
                if (idx == 0) {
                    if (preservePositionIncrements) rawPos else 0
                } else if (preservePositionIncrements) {
                    rawPos - prevRawPos
                } else {
                    1
                }
            prevRawPos = rawPos
            prevNormalizedPos += if (idx == 0) (if (preservePositionIncrements) rawPos + 1 else 1) else holeSeps

            val nextStates = ArrayList<PathBuilder>()
            outer@ for (prefix in states) {
                for (tok in groupTokens) {
                    val cloned = prefix.copy()
                    if (preserveSep && holeSeps > 0) {
                        repeat(holeSeps) {
                            cloned.appendByte(SEP_LABEL_BYTE)
                            if (unicodeArcs) {
                                cloned.appendCodePoint(SEP_LABEL_INT)
                            }
                        }
                    }
                    val termBytes = tok.term.encodeToByteArray()
                    for (b in termBytes) {
                        cloned.appendByte(b)
                    }
                    if (unicodeArcs) {
                        appendUtf32CodePoints(tok.term, cloned)
                    }
                    nextStates.add(cloned)
                    if (maxGraphExpansions > 0 && nextStates.size >= maxGraphExpansions) {
                        break@outer
                    }
                }
            }
            states = nextStates
            if (states.isEmpty()) {
                return emptyList()
            }
        }

        if (hasTrailingOffsetGap && preserveSep) {
            for (builder in states) {
                builder.appendByte(SEP_LABEL_BYTE)
                if (unicodeArcs) {
                    builder.appendCodePoint(SEP_LABEL_INT)
                }
            }
        }

        // Deduplicate expanded paths while preserving deterministic order.
        val seen = HashSet<BytesRef>()
        val result = ArrayList<AnalyzedPath>(states.size)
        for (builder in states) {
            val bytes = builder.toByteArray()
            if (seen.add(BytesRef(bytes))) {
                result.add(AnalyzedPath(bytes = bytes, codePoints = builder.toCodePoints()))
            }
        }
        return result
    }

    private fun toLookupResult(cost: Long, output2: BytesRef): LookupResult {
        val weight = decodeWeight(cost)
        if (!hasPayloads) {
            return LookupResult(key = output2.utf8ToString(), weight = weight)
        }
        var sepIdx = -1
        for (i in 0 until output2.length) {
            if (output2.bytes[output2.offset + i] == PAYLOAD_SEP_BYTE) {
                sepIdx = i
                break
            }
        }
        check(sepIdx >= 0) { "Missing payload separator in suggester FST output" }
        val key = output2.bytes.decodeToString(output2.offset, output2.offset + sepIdx)
        val payloadLen = output2.length - sepIdx - 1
        val payload = output2.bytes.copyOfRange(
            output2.offset + sepIdx + 1,
            output2.offset + sepIdx + 1 + payloadLen,
        )
        return LookupResult(key = key, weight = weight, payload = payload)
    }

    private fun sameSurfaceForm(key: BytesRef, output2: BytesRef): Boolean {
        if (!hasPayloads) {
            return key == output2
        }
        if (key.length >= output2.length) {
            return false
        }
        for (i in 0 until key.length) {
            if (key.bytes[key.offset + i] != output2.bytes[output2.offset + i]) {
                return false
            }
        }
        return output2.bytes[output2.offset + key.length] == PAYLOAD_SEP_BYTE
    }

    private class BuildRecord(
        val analyzed: ByteArray,
        val cost: Long,
        val surface: ByteArray,
        val payload: ByteArray,
    )

    private class PathBuilder(
        private val byteList: MutableList<Byte> = ArrayList(),
        private val cpList: MutableList<Int> = ArrayList(),
    ) {
        fun appendByte(b: Byte) {
            byteList.add(b)
        }

        fun appendCodePoint(cp: Int) {
            cpList.add(cp)
        }

        fun copy(): PathBuilder = PathBuilder(ArrayList(byteList), ArrayList(cpList))

        fun toByteArray(): ByteArray = ByteArray(byteList.size) { byteList[it] }

        fun toCodePoints(): IntArray = IntArray(cpList.size) { cpList[it] }
    }

    public companion object {
        /** Default maximum distinct surface forms kept per analyzed form (`256`). */
        public const val DEFAULT_MAX_SURFACE_FORMS: Int = 256

        internal const val SEP_LABEL_INT: Int = 0x1F
        internal const val SEP_LABEL_BYTE: Byte = 0x1F.toByte()
        internal const val PAYLOAD_SEP_BYTE: Byte = 0x1F.toByte()
        internal const val END_BYTE: Byte = 0x00

        private val EMPTY_BYTES = ByteArray(0)

        internal val WEIGHT_COMPARATOR: Comparator<OutputPair<Long, BytesRef>> =
            Comparator { a, b -> a.output1.compareTo(b.output1) }

        internal fun encodeWeight(weight: Long): Long = (Int.MAX_VALUE - weight.toInt()).toLong()

        internal fun decodeWeight(cost: Long): Long = (Int.MAX_VALUE - cost.toInt()).toLong()

        internal fun compareUnsignedBytes(a: ByteArray, b: ByteArray): Int {
            val minLen = minOf(a.size, b.size)
            for (i in 0 until minLen) {
                val ai = a[i].toInt() and 0xFF
                val bi = b[i].toInt() and 0xFF
                if (ai != bi) return ai - bi
            }
            return a.size - b.size
        }

        private fun appendUtf32CodePoints(text: String, out: PathBuilder) {
            var i = 0
            while (i < text.length) {
                val hi = text[i]
                if (hi.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                    val lo = text[i + 1]
                    val cp = 0x10000 + ((hi.code - 0xD800) shl 10) + (lo.code - 0xDC00)
                    out.appendCodePoint(cp)
                    i += 2
                } else {
                    out.appendCodePoint(hi.code)
                    i++
                }
            }
        }
    }
}
