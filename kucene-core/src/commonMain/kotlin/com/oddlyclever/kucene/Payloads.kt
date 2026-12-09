package com.oddlyclever.kucene

/** Turns a term occurrence's payload into a score factor, like Lucene's `PayloadDecoder`. */
public fun interface PayloadDecoder {
    /** The factor for [payload], which is `null` when the occurrence has none. */
    public fun computePayloadFactor(payload: ByteArray?): Float

    public companion object {
        /** Lucene's `PayloadDecoder.FLOAT_DECODER`: the payload's first byte as a signed number, or `1` without a payload. */
        public val FLOAT_DECODER: PayloadDecoder = PayloadDecoder { p -> if (p == null) 1f else p[0].toFloat() }
    }
}

/**
 * Combines the payload factors of a document's span matches into one score, like Lucene's
 * `PayloadFunction`. A document without payload occurrences scores `1`.
 */
public sealed interface PayloadFunction {
    /** The running score after one more occurrence with factor [payloadFactor]. */
    public fun currentScore(numPayloadsSeen: Int, currentScore: Float, payloadFactor: Float): Float

    /** The document's payload score after [numPayloadsSeen] occurrences. */
    public fun docScore(numPayloadsSeen: Int, payloadScore: Float): Float

    /** Builds a scoring [Explanation] for [payloadScore] across [numPayloadsSeen] payloads in [field]. */
    public fun explain(docId: Int, field: String, numPayloadsSeen: Int, payloadScore: Float): Explanation =
        Explanation.match(docScore(numPayloadsSeen, payloadScore).toDouble(), "${this::class.simpleName}.docScore()")

    /** Lucene's `SumPayloadFunction`. */
    public data object Sum : PayloadFunction {
        override fun currentScore(numPayloadsSeen: Int, currentScore: Float, payloadFactor: Float): Float = payloadFactor + currentScore

        override fun docScore(numPayloadsSeen: Int, payloadScore: Float): Float = if (numPayloadsSeen > 0) payloadScore else 1f
    }

    /** Lucene's `AveragePayloadFunction`. */
    public data object Average : PayloadFunction {
        override fun currentScore(numPayloadsSeen: Int, currentScore: Float, payloadFactor: Float): Float = payloadFactor + currentScore

        override fun docScore(numPayloadsSeen: Int, payloadScore: Float): Float = if (numPayloadsSeen > 0) payloadScore / numPayloadsSeen else 1f
    }

    /** Lucene's `MaxPayloadFunction`. */
    public data object Max : PayloadFunction {
        override fun currentScore(numPayloadsSeen: Int, currentScore: Float, payloadFactor: Float): Float =
            if (numPayloadsSeen == 0) payloadFactor else maxOf(payloadFactor, currentScore)

        override fun docScore(numPayloadsSeen: Int, payloadScore: Float): Float = if (numPayloadsSeen > 0) payloadScore else 1f
    }

    /** Lucene's `MinPayloadFunction`. */
    public data object Min : PayloadFunction {
        override fun currentScore(numPayloadsSeen: Int, currentScore: Float, payloadFactor: Float): Float =
            if (numPayloadsSeen == 0) payloadFactor else minOf(payloadFactor, currentScore)

        override fun docScore(numPayloadsSeen: Int, payloadScore: Float): Float = if (numPayloadsSeen > 0) payloadScore else 1f
    }
}

/** Typealias exposing [PayloadFunction.Average] under Apache Lucene's `AveragePayloadFunction` name. */
public typealias AveragePayloadFunction = PayloadFunction.Average

/** Typealias exposing [PayloadFunction.Max] under Apache Lucene's `MaxPayloadFunction` name. */
public typealias MaxPayloadFunction = PayloadFunction.Max

/** Typealias exposing [PayloadFunction.Min] under Apache Lucene's `MinPayloadFunction` name. */
public typealias MinPayloadFunction = PayloadFunction.Min

/** Typealias exposing [PayloadFunction.Sum] under Apache Lucene's `SumPayloadFunction` name. */
public typealias SumPayloadFunction = PayloadFunction.Sum

/**
 * Scores the spans of [wrappedQuery] by their payloads, like Lucene's `PayloadScoreQuery`: every term
 * occurrence of every match in a document feeds [function] the factor [decoder] reads from its
 * payload, and the document scores the result, times the span score of [wrappedQuery] when
 * [includeSpanScore]. A negative or NaN payload score counts as `0`.
 */
public data class PayloadScoreQuery(
    public val wrappedQuery: SpanQuery,
    public val function: PayloadFunction,
    public val decoder: PayloadDecoder = PayloadDecoder.FLOAT_DECODER,
    public val includeSpanScore: Boolean = true,
) : SpanQuery {
    override val field: String get() = wrappedQuery.field

    /** The payload score of a document whose matches are [spans]. */
    internal fun payloadScore(spans: List<SpanMatch>): Float {
        var seen = 0
        var score = 0f
        for (s in spans) for (leaf in s.leaves) {
            score = function.currentScore(seen, score, decoder.computePayloadFactor(leaf.payload))
            seen++
        }
        val doc = function.docScore(seen, score)
        return if (doc >= 0) doc else 0f
    }
}

/** How [SpanPayloadCheckQuery] reads payloads for ordering comparisons, like Lucene's `PayloadType`. */
public enum class PayloadType {
    /** A 4-byte big-endian integer. */
    Int,

    /** A 4-byte big-endian float. */
    Float,

    /** UTF-8 text, compared as Java strings. */
    String,
}

/** The comparison [SpanPayloadCheckQuery] makes, like Lucene's `MatchOperation`. */
public enum class PayloadMatchOperation {
    /** The payload's bytes equal the expected bytes, whatever the [PayloadType]. */
    Eq,

    /** The payload is greater than the expected value. */
    Gt,

    /** The payload is greater than or equal to the expected value. */
    Gte,

    /** The payload is less than the expected value. */
    Lt,

    /** The payload is less than or equal to the expected value. */
    Lte,
}

/**
 * Compares a stored document payload against an expected threshold payload, matching Apache Lucene's
 * `org.apache.lucene.queries.payloads.PayloadMatcher`.
 */
public fun interface PayloadMatcher {
    /** Returns `true` when [payload] satisfies the matcher condition relative to [source]. */
    public fun comparePayload(source: ByteArray, payload: ByteArray): Boolean
}

/**
 * Factory creating [PayloadMatcher] instances for a given [PayloadType] and [PayloadMatchOperation],
 * matching Apache Lucene's `org.apache.lucene.queries.payloads.PayloadMatcherFactory`.
 */
public object PayloadMatcherFactory {
    private fun decodeIntBe(b: ByteArray): Int =
        ((b[0].toInt() and 0xFF) shl 24) or
            ((b[1].toInt() and 0xFF) shl 16) or
            ((b[2].toInt() and 0xFF) shl 8) or
            (b[3].toInt() and 0xFF)

    /**
     * Returns a [PayloadMatcher] decoding byte payloads according to [payloadType] (`Int`, `Float`, or
     * `String`) and applying [operation] (`Eq`, `Lt`, `Lte`, `Gt`, `Gte`). When [operation] is `null`,
     * `Eq`, or [payloadType] is `null`, raw byte equality is used.
     */
    public fun createMatcherForOpAndType(
        payloadType: PayloadType?,
        operation: PayloadMatchOperation?,
    ): PayloadMatcher {
        if (operation == null || operation == PayloadMatchOperation.Eq || payloadType == null) {
            return PayloadMatcher { source, payload -> source.contentEquals(payload) }
        }
        return when (payloadType) {
            PayloadType.Int -> PayloadMatcher { source, payload ->
                val v = decodeIntBe(payload)
                val t = decodeIntBe(source)
                when (operation) {
                    PayloadMatchOperation.Lt -> v < t
                    PayloadMatchOperation.Lte -> v <= t
                    PayloadMatchOperation.Gt -> v > t
                    PayloadMatchOperation.Gte -> v >= t
                    PayloadMatchOperation.Eq -> v == t
                }
            }
            PayloadType.Float -> PayloadMatcher { source, payload ->
                val v = kotlin.Float.fromBits(decodeIntBe(payload))
                val t = kotlin.Float.fromBits(decodeIntBe(source))
                when (operation) {
                    PayloadMatchOperation.Lt -> v < t
                    PayloadMatchOperation.Lte -> v <= t
                    PayloadMatchOperation.Gt -> v > t
                    PayloadMatchOperation.Gte -> v >= t
                    PayloadMatchOperation.Eq -> v == t
                }
            }
            PayloadType.String -> PayloadMatcher { source, payload ->
                val c = payload.decodeToString().compareTo(source.decodeToString())
                when (operation) {
                    PayloadMatchOperation.Lt -> c < 0
                    PayloadMatchOperation.Lte -> c <= 0
                    PayloadMatchOperation.Gt -> c > 0
                    PayloadMatchOperation.Gte -> c >= 0
                    PayloadMatchOperation.Eq -> c == 0
                }
            }
        }
    }
}

/**
 * Keeps the spans of [match] whose term occurrences carry, in order, payloads that compare with
 * [payloadToMatch] by [operation], like Lucene's `SpanPayloadCheckQuery`. A span must have exactly as
 * many occurrences as [payloadToMatch] has entries, and a `null` entry requires an occurrence without
 * a payload. Spans score as [match] does.
 */
public class SpanPayloadCheckQuery(
    public val match: SpanQuery,
    payloadToMatch: List<ByteArray?>,
    public val payloadType: PayloadType = PayloadType.String,
    public val operation: PayloadMatchOperation = PayloadMatchOperation.Eq,
) : SpanQuery {
    /** The expected payloads, one per term occurrence of a span. */
    public val payloadToMatch: List<ByteArray?> = payloadToMatch.map { it?.copyOf() }

    private val matcher: PayloadMatcher =
        PayloadMatcherFactory.createMatcherForOpAndType(payloadType, operation)

    override val field: String get() = match.field

    /** Lucene's `PayloadChecker` over one span's [leaves]. */
    internal fun accepts(leaves: List<SpanLeaf>): Boolean {
        if (leaves.size != payloadToMatch.size) return false
        for ((i, leaf) in leaves.withIndex()) {
            val expected = payloadToMatch[i]
            val payload = leaf.payload
            val ok = if (expected == null) payload == null else payload != null && matcher.comparePayload(expected, payload)
            if (!ok) return false
        }
        return true
    }

    override fun equals(other: Any?): Boolean = other is SpanPayloadCheckQuery && match == other.match && payloadType == other.payloadType &&
        operation == other.operation && payloadToMatch.size == other.payloadToMatch.size &&
        payloadToMatch.indices.all { payloadToMatch[it].contentEquals(other.payloadToMatch[it]) }

    override fun hashCode(): kotlin.Int = ((match.hashCode() * 31 + payloadType.hashCode()) * 31 + operation.hashCode()) * 31 +
        payloadToMatch.fold(1) { h, p -> h * 31 + p.contentHashCode() }

    override fun toString(): kotlin.String = "SpanPayloadCheckQuery($match, ${payloadToMatch.size} payloads, $payloadType, $operation)"
}
