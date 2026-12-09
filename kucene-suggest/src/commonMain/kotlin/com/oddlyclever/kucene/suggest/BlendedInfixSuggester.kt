package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.StandardAnalyzer
import kotlin.math.pow

/**
 * Position-weighting function used by [BlendedInfixSuggester], matching Apache Lucene's
 * `BlendedInfixSuggester.BlenderType`.
 */
public enum class BlenderType {
    /** Custom weighting overridden via [BlendedInfixSuggester.calculateCoefficient]. */
    CUSTOM,

    /** `1 - 0.10 * position`. */
    POSITION_LINEAR,

    /** `1 / (1 + position)`. */
    POSITION_RECIPROCAL,

    /** `1 / (1 + position) ^ exponent`. */
    POSITION_EXPONENTIAL_RECIPROCAL,
}

/**
 * Extension of [AnalyzingInfixSuggester] that re-ranks the top `num * numFactor` raw-weight hits
 * according to the earliest matched token position using [blenderType], matching Apache Lucene's
 * `BlendedInfixSuggester`.
 */
public open class BlendedInfixSuggester(
    indexAnalyzer: Analyzer = StandardAnalyzer,
    queryAnalyzer: Analyzer = indexAnalyzer,
    minPrefixChars: Int = DEFAULT_MIN_PREFIX_CHARS,
    allTermsRequired: Boolean = true,
    highlight: Boolean = true,
    public val blenderType: BlenderType = BlenderType.POSITION_LINEAR,
    public val numFactor: Int = DEFAULT_NUM_FACTOR,
    public val exponent: Double = DEFAULT_EXPONENT,
) : AnalyzingInfixSuggester(
    indexAnalyzer = indexAnalyzer,
    queryAnalyzer = queryAnalyzer,
    minPrefixChars = minPrefixChars,
    allTermsRequired = allTermsRequired,
    highlight = highlight,
) {
    init {
        require(numFactor >= 1) { "numFactor must be >= 1 (got $numFactor)" }
    }

    override fun lookup(
        key: CharSequence,
        num: Int,
        contexts: Set<String>?,
        allTermsRequired: Boolean,
        doHighlight: Boolean,
    ): List<LookupResult> {
        val prepared = collectCandidates(key, num, contexts, allTermsRequired) ?: return emptyList()
        val maxToExamine = minOf(prepared.candidates.size, num * numFactor)
        val blended = ArrayList<LookupResult>(maxToExamine)

        for (i in 0 until maxToExamine) {
            val item = prepared.candidates[i]
            val entry = item.entry
            val text = entry.term

            val coefficient = if (text.startsWith(prepared.keyStr)) {
                1.0
            } else {
                var minPos = Int.MAX_VALUE
                for ((term, pos) in item.firstPositions) {
                    if (term in prepared.matchedTokens ||
                        (prepared.prefixToken != null && term.startsWith(prepared.prefixToken))
                    ) {
                        if (pos < minPos) minPos = pos
                    }
                }
                calculateCoefficient(minPos)
            }

            var weight = entry.weight
            if (weight == 0L) {
                weight = 1L
            }
            if (weight < 10L && weight > -10L) {
                weight *= 10L
            }
            val score = (weight.toDouble() * coefficient).toLong()

            val payload =
                if (hasPayloads) {
                    entry.payload?.copyOf() ?: ByteArray(0)
                } else {
                    null
                }
            val resultContexts =
                if (hasContexts) {
                    entry.contexts.toSet()
                } else {
                    null
                }
            val highlightText =
                if (doHighlight) {
                    highlight(text, prepared.matchedTokens, prepared.prefixToken)
                } else {
                    null
                }
            blended.add(
                LookupResult(
                    key = text,
                    weight = score,
                    payload = payload,
                    highlightKey = highlightText,
                    contexts = resultContexts,
                ),
            )
        }

        blended.sortWith { a, b ->
            val wCmp = b.weight.compareTo(a.weight)
            if (wCmp != 0) {
                wCmp
            } else {
                val kCmp = b.key.compareTo(a.key)
                if (kCmp != 0) kCmp else comparePayloadsDesc(a.payload, b.payload)
            }
        }
        return if (blended.size > num) blended.subList(0, num) else blended
    }

    /**
     * Computes the multiplicative coefficient for a match at 0-based [position] in the suggestion.
     */
    protected open fun calculateCoefficient(position: Int): Double = when (blenderType) {
        BlenderType.POSITION_LINEAR -> 1.0 - LINEAR_COEF * position
        BlenderType.POSITION_RECIPROCAL -> 1.0 / (position + 1)
        BlenderType.POSITION_EXPONENTIAL_RECIPROCAL -> 1.0 / (position + 1.0).pow(exponent)
        BlenderType.CUSTOM -> 1.0
    }

    private fun comparePayloadsDesc(a: ByteArray?, b: ByteArray?): Int {
        if (a == null && b == null) return 0
        if (a == null) return 1
        if (b == null) return -1
        val minLen = minOf(a.size, b.size)
        for (i in 0 until minLen) {
            val ai = a[i].toInt() and 0xFF
            val bi = b[i].toInt() and 0xFF
            if (ai != bi) return bi.compareTo(ai)
        }
        return b.size.compareTo(a.size)
    }

    public companion object {
        /** Coefficient per token position for [BlenderType.POSITION_LINEAR] (`0.10`). */
        public const val LINEAR_COEF: Double = 0.10

        /** Default multiplicative oversampling factor (`10`), matching Lucene's `DEFAULT_NUM_FACTOR`. */
        public const val DEFAULT_NUM_FACTOR: Int = 10

        /** Default exponent (`2.0`) for [BlenderType.POSITION_EXPONENTIAL_RECIPROCAL]. */
        public const val DEFAULT_EXPONENT: Double = 2.0
    }
}
