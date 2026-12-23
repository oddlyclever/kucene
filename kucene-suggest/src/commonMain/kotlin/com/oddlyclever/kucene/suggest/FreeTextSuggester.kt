package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.fst.BytesRefFstEnum
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.PositiveIntOutputs
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

/**
 * Predictive text autocompleter that completes the current (or next) word from an indexed n-gram
 * language model using stupid backoff smoothing, matching Apache Lucene's `FreeTextSuggester`.
 *
 * At build time, all `1`-gram through [grams]-gram sequences extracted by [indexAnalyzer] are
 * counted into a prefix-searchable model keyed by n-grams joined with [separator]. At lookup
 * time, [queryAnalyzer] tokenizes the input prefix; if trailing discarded characters (such as
 * trailing whitespace) follow the last token, the suggester predicts the next word following the
 * context; otherwise it completes the trailing token prefix, falling back from higher-order n-grams
 * to lower-order n-grams with multiplicative [ALPHA] (`0.4`) backoff.
 *
 * Payloads and contexts are not supported and will be rejected.
 */
public class FreeTextSuggester(
    public val indexAnalyzer: Analyzer = StandardAnalyzer,
    public val queryAnalyzer: Analyzer = indexAnalyzer,
    public val grams: Int = DEFAULT_GRAMS,
    public val separator: Byte = DEFAULT_SEPARATOR,
) {
    private val separatorChar: Char = (separator.toInt() and 0xFF).toChar()
    private var entriesSorted: List<Pair<String, Long>> = emptyList()
    private var ngramCounts: Map<String, Long> = emptyMap()
    private var totTokens: Long = 0L
    private var built: Boolean = false

    /** Number of suggestion documents processed during the most recent [build] or [load]. */
    public var count: Long = 0L
        private set

    init {
        require(grams >= 1) { "grams must be >= 1" }
        require((separator.toInt() and 0x80) == 0) { "separator must be simple ascii character" }
    }

    /**
     * Indexes all n-grams (sizes `1..grams`) extracted from [entries] using [indexAnalyzer].
     *
     * @throws IllegalArgumentException if any entry supplies payloads or contexts, if any analyzed
     *   token contains [separator], or if no tokens are produced across all entries.
     */
    public fun build(entries: Iterable<SuggestEntry>) {
        val counts = HashMap<String, Long>()
        var totalUnigrams = 0L
        var docCount = 0L

        for (entry in entries) {
            require(entry.payload == null) { "this suggester doesn't support payloads" }
            require(entry.contexts.isEmpty()) { "this suggester doesn't support contexts" }

            val tokens = indexAnalyzer.tokenize("body", entry.term)
            val shingles = extractNgrams(tokens)
            for (shingle in shingles) {
                counts[shingle.text] = (counts[shingle.text] ?: 0L) + 1L
                if (shingle.gramCount == 1) {
                    totalUnigrams++
                }
            }
            docCount++
        }

        require(counts.isNotEmpty()) { "need at least one suggestion" }

        ngramCounts = counts
        entriesSorted = counts.entries
            .sortedBy { it.key }
            .map { it.key to it.value }
        totTokens = totalUnigrams
        count = docCount
        built = true
    }

    /**
     * Looks up up to [num] predicted n-gram completions for [key].
     *
     * @throws IllegalArgumentException if [contexts] is non-null or [key] produces no real tokens.
     */
    public fun lookup(
        key: CharSequence,
        num: Int,
        contexts: Set<String>? = null,
    ): List<LookupResult> {
        check(built) { "lookup was not built" }
        require(contexts == null) { "this suggester doesn't support contexts" }
        if (num <= 0) return emptyList()

        val keyStr = key.toString()
        val tokens = queryAnalyzer.tokenize("", keyStr)
        val shingles = extractNgrams(tokens)

        val lastTokens = arrayOfNulls<String>(grams)
        var maxEndOffset = -1
        var sawRealToken = false
        for (t in tokens) {
            if (t.term.isNotEmpty()) sawRealToken = true
            if (t.endOffset > maxEndOffset) maxEndOffset = t.endOffset
        }
        for (s in shingles) {
            lastTokens[s.gramCount - 1] = s.text
        }

        require(sawRealToken) { "no tokens produced by analyzer, or the only tokens were empty strings" }

        val lastTokenEnded = keyStr.length > maxEndOffset
        if (lastTokenEnded) {
            for (i in grams - 1 downTo 1) {
                val prev = lastTokens[i - 1] ?: continue
                lastTokens[i] = prev + separatorChar
            }
            lastTokens[0] = ""
        }

        var backoff = 1.0
        val results = ArrayList<LookupResult>(num)
        val seenLastTokens = HashSet<String>()

        for (gram in grams - 1 downTo 0) {
            val prefix = lastTokens[gram]
            if (prefix == null || (prefix.isEmpty() && keyStr.isNotEmpty())) {
                continue
            }

            if (!hasAnyWithPrefix(prefix)) {
                backoff *= ALPHA
                continue
            }

            val sepIdx = prefix.lastIndexOf(separatorChar)
            val contextCount = if (sepIdx >= 0) {
                val contextKey = prefix.substring(0, sepIdx)
                ngramCounts[contextKey] ?: totTokens
            } else {
                totTokens
            }
            if (contextCount <= 0L) {
                backoff *= ALPHA
                continue
            }

            val candidates = findTopCompletions(prefix, num, seenLastTokens)
            for ((fullGram, gramFreq) in candidates) {
                val lastTokenSep = fullGram.lastIndexOf(separatorChar)
                val lastToken = if (lastTokenSep >= 0) fullGram.substring(lastTokenSep + 1) else fullGram
                if (!seenLastTokens.add(lastToken)) continue

                val weight = (Long.MAX_VALUE.toDouble() * backoff * gramFreq.toDouble() / contextCount.toDouble()).toLong()
                results.add(LookupResult(key = fullGram, weight = weight))
            }
            backoff *= ALPHA
        }

        results.sortWith { a, b ->
            val wCmp = b.weight.compareTo(a.weight)
            if (wCmp != 0) wCmp else a.key.compareTo(b.key)
        }
        return if (results.size > num) results.subList(0, num) else results
    }

    /**
     * Persists this n-gram language model to [output] in Apache Lucene's `freetextsuggest` wire
     * format (`CodecUtil` header, metadata, and FST). Returns `false` if the suggester has not
     * been built yet.
     */
    public fun store(output: DataOutput): Boolean {
        if (!built || ngramCounts.isEmpty()) {
            return false
        }
        val sortedUtf8 = ngramCounts.entries
            .map { (term, freq) -> term.encodeToByteArray() to freq }
            .sortedWith { a, b -> compareUnsignedBytes(a.first, b.first) }
        val compiler = FstCompiler(InputType.Byte1, PositiveIntOutputs)
        for ((utf8, freq) in sortedUtf8) {
            compiler.add(utf8, Long.MAX_VALUE - freq)
        }
        val fst = compiler.compileToFst() ?: return false
        CodecUtil.writeHeader(output, CODEC_NAME, VERSION_CURRENT)
        output.writeVLong(count)
        output.writeByte(separator)
        output.writeVInt(grams)
        output.writeVLong(totTokens)
        fst.save(output, output)
        return true
    }

    /**
     * Loads a previously stored n-gram language model from [input] in Apache Lucene's
     * `freetextsuggest` wire format.
     *
     * @throws IllegalStateException if the stored [separator] or [grams] do not match this
     *   instance's configuration.
     */
    public fun load(input: DataInput): Boolean {
        CodecUtil.checkHeader(input, CODEC_NAME, VERSION_START, VERSION_CURRENT)
        val loadedCount = input.readVLong()
        val separatorOrig = input.readByte()
        if (separatorOrig != separator) {
            throw IllegalStateException(
                "separator=$separator is incorrect: original model was built with separator=$separatorOrig",
            )
        }
        val gramsOrig = input.readVInt()
        if (gramsOrig != grams) {
            throw IllegalStateException(
                "grams=$grams is incorrect: original model was built with grams=$gramsOrig",
            )
        }
        val loadedTotTokens = input.readVLong()
        val loadedFst = Fst.read(input, input, PositiveIntOutputs)
        val loadedCounts = HashMap<String, Long>()
        val fstEnum = BytesRefFstEnum(loadedFst)
        while (true) {
            val pair = fstEnum.next() ?: break
            val term = pair.input.utf8ToString()
            val freq = Long.MAX_VALUE - pair.output
            loadedCounts[term] = freq
        }
        ngramCounts = loadedCounts
        entriesSorted = loadedCounts.entries
            .sortedBy { it.key }
            .map { it.key to it.value }
        count = loadedCount
        totTokens = loadedTotTokens
        built = true
        return true
    }

    /**
     * Throws [UnsupportedOperationException] matching Apache Lucene's `FreeTextSuggester.get`.
     */
    public fun get(@Suppress("UNUSED_PARAMETER") key: CharSequence): Any? {
        throw UnsupportedOperationException()
    }

    private data class NgramToken(
        val text: String,
        val gramCount: Int,
    )

    private fun extractNgrams(tokens: List<Token>): List<NgramToken> {
        if (tokens.isEmpty()) return emptyList()
        for (t in tokens) {
            require(separatorChar !in t.term) {
                "tokens must not contain separator byte; got token=${t.term}"
            }
        }

        // Build position-ordered term slots including "_" fillers for position gaps (>1),
        // matching Lucene's ShingleFilter behavior.
        val byPos = LinkedHashMap<Int, MutableList<String>>()
        var minPos = Int.MAX_VALUE
        var maxPos = Int.MIN_VALUE
        for (t in tokens) {
            if (t.position < minPos) minPos = t.position
            if (t.position > maxPos) maxPos = t.position
            byPos.getOrPut(t.position) { ArrayList(1) }.add(t.term)
        }

        val slots = ArrayList<List<String>>(maxPos + 1)
        for (p in 0..maxPos) {
            val atPos = byPos[p]
            if (atPos != null) {
                slots.add(atPos)
            } else if (p < maxPos) {
                slots.add(listOf(FILLER_TOKEN))
            }
        }

        val out = ArrayList<NgramToken>(slots.size * grams)
        val cur = arrayOfNulls<String>(grams)
        for (endIdx in slots.indices) {
            val endTerms = slots[endIdx]
            for (size in 1..grams) {
                val startIdx = endIdx - size + 1
                if (startIdx < 0) break
                // ShingleFilter ignores spans that have only filler tokens if any slot is synthetic
                emitCombinations(slots, startIdx, endIdx, 0, cur, size, endTerms, out)
            }
        }
        return out
    }

    private fun emitCombinations(
        slots: List<List<String>>,
        startIdx: Int,
        endIdx: Int,
        depth: Int,
        buf: Array<String?>,
        size: Int,
        @Suppress("UNUSED_PARAMETER") endTerms: List<String>,
        out: MutableList<NgramToken>,
    ) {
        val slotIdx = startIdx + depth
        for (term in slots[slotIdx]) {
            buf[depth] = term
            if (slotIdx == endIdx) {
                if (size == 1) {
                    val t = buf[0]!!
                    if (t != FILLER_TOKEN) out.add(NgramToken(t, 1))
                } else {
                    val sb = StringBuilder()
                    for (k in 0 until size) {
                        if (k > 0) sb.append(separatorChar)
                        sb.append(buf[k]!!)
                    }
                    out.add(NgramToken(sb.toString(), size))
                }
            } else {
                emitCombinations(slots, startIdx, endIdx, depth + 1, buf, size, endTerms, out)
            }
        }
    }

    private fun lowerBound(prefix: String): Int {
        var lo = 0
        var hi = entriesSorted.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (entriesSorted[mid].first < prefix) {
                lo = mid + 1
            } else {
                hi = mid
            }
        }
        return lo
    }

    private fun hasAnyWithPrefix(prefix: String): Boolean {
        val idx = lowerBound(prefix)
        return idx < entriesSorted.size && entriesSorted[idx].first.startsWith(prefix)
    }

    private fun findTopCompletions(
        prefix: String,
        num: Int,
        seenLastTokens: Set<String>,
    ): List<Pair<String, Long>> {
        val startIdx = lowerBound(prefix)
        val matched = ArrayList<Pair<String, Long>>()
        for (i in startIdx until entriesSorted.size) {
            val entry = entriesSorted[i]
            val key = entry.first
            if (!key.startsWith(prefix)) break
            // Reject higher-order n-grams that introduce another separator after prefix
            if (key.indexOf(separatorChar, prefix.length) >= 0) continue

            val lastTokenSep = key.lastIndexOf(separatorChar)
            val lastToken = if (lastTokenSep >= 0) key.substring(lastTokenSep + 1) else key
            if (lastToken in seenLastTokens) continue
            matched.add(entry)
        }
        matched.sortWith { a, b ->
            val cCmp = b.second.compareTo(a.second)
            if (cCmp != 0) cCmp else a.first.compareTo(b.first)
        }
        return if (matched.size > num) matched.subList(0, num) else matched
    }

    public companion object {
        /** Codec header name written by [store] and verified by [load] (`"freetextsuggest"`). */
        public const val CODEC_NAME: String = "freetextsuggest"

        /** Initial binary format version (`0`). */
        public const val VERSION_START: Int = 0

        /** Current binary format version (`0`). */
        public const val VERSION_CURRENT: Int = VERSION_START

        /** Default backoff multiplier (`0.4`), matching Lucene's `FreeTextSuggester.ALPHA`. */
        public const val ALPHA: Double = 0.4

        /** Default maximum n-gram order (`2`, bigrams), matching Lucene. */
        public const val DEFAULT_GRAMS: Int = 2

        /** Default ASCII record-separator byte (`0x1e`), matching Lucene. */
        public const val DEFAULT_SEPARATOR: Byte = 0x1e

        private const val FILLER_TOKEN: String = "_"

        private fun compareUnsignedBytes(a: ByteArray, b: ByteArray): Int {
            val minLen = minOf(a.size, b.size)
            for (i in 0 until minLen) {
                val ai = a[i].toInt() and 0xFF
                val bi = b[i].toInt() and 0xFF
                if (ai != bi) return ai - bi
            }
            return a.size - b.size
        }
    }
}
