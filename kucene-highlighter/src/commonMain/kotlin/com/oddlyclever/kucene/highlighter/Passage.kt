package com.oddlyclever.kucene.highlighter

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

private fun f32(x: Float): Float = Float.fromBits(x.toRawBits())

private fun f32(x: Double): Float = Float.fromBits(x.toFloat().toRawBits())

/**
 * Represents a candidate passage (typically a sentence or bounded window) scored and formatted by
 * [UnifiedHighlighter], matching Apache Lucene's `Passage`.
 */
public class Passage {
    private var startOffsetValue: Int = -1
    private var endOffsetValue: Int = -1
    private var scoreValue: Float = 0.0f

    private var matchStartsArr: IntArray = IntArray(8)
    private var matchEndsArr: IntArray = IntArray(8)
    private var matchTermsArr: Array<String?> = arrayOfNulls(8)
    private var matchTermFreqsArr: IntArray = IntArray(8)
    private var numMatchesValue: Int = 0

    /** Inclusive start UTF-16 offset in the source field text, or `-1` before initialization. */
    public var startOffset: Int
        get() = startOffsetValue
        set(value) {
            startOffsetValue = value
        }

    /** Exclusive end UTF-16 offset in the source field text, or `-1` before initialization. */
    public var endOffset: Int
        get() = endOffsetValue
        set(value) {
            require(startOffsetValue <= value) { "endOffset ($value) must be >= startOffset ($startOffsetValue)" }
            endOffsetValue = value
        }

    /** Character length of this passage (`endOffset - startOffset`). */
    public val length: Int get() = endOffsetValue - startOffsetValue

    /** Relevance score computed by [PassageScorer]. */
    public var score: Float
        get() = scoreValue
        set(value) {
            scoreValue = value
        }

    /** Number of term/phrase matches recorded in this passage. */
    public val numMatches: Int get() = numMatchesValue

    /** Start offsets for matches in `[0, numMatches)`. */
    public val matchStarts: IntArray get() = matchStartsArr

    /** End offsets for matches in `[0, numMatches)`. */
    public val matchEnds: IntArray get() = matchEndsArr

    /** Term identifiers corresponding to matches in `[0, numMatches)`. */
    public val matchTerms: Array<String?> get() = matchTermsArr

    /** Document-level frequencies for each match in `[0, numMatches)`. */
    public val matchTermFreqsInDoc: IntArray get() = matchTermFreqsArr

    /** Adds a match span inside this passage's bounds. */
    public fun addMatch(startOffset: Int, endOffset: Int, term: String, termFreqInDoc: Int) {
        require(startOffset in startOffsetValue..endOffsetValue) {
            "match startOffset ($startOffset) outside passage [$startOffsetValue, $endOffsetValue]"
        }
        if (numMatchesValue == matchStartsArr.size) {
            val newSize = matchStartsArr.size * 2
            matchStartsArr = matchStartsArr.copyOf(newSize)
            matchEndsArr = matchEndsArr.copyOf(newSize)
            matchTermsArr = matchTermsArr.copyOf(newSize)
            matchTermFreqsArr = matchTermFreqsArr.copyOf(newSize)
        }
        matchStartsArr[numMatchesValue] = startOffset
        matchEndsArr[numMatchesValue] = endOffset
        matchTermsArr[numMatchesValue] = term
        matchTermFreqsArr[numMatchesValue] = termFreqInDoc
        numMatchesValue++
    }

    /** Clears offsets, score, and matches so this instance can be reused. */
    public fun reset() {
        startOffsetValue = -1
        endOffsetValue = -1
        scoreValue = 0.0f
        numMatchesValue = 0
    }

    override fun toString(): String {
        val buf = StringBuilder()
        buf.append("Passage[").append(startOffsetValue).append('-').append(endOffsetValue).append(']')
        buf.append('{')
        for (i in 0 until numMatchesValue) {
            if (i != 0) buf.append(',')
            buf.append(matchTermsArr[i])
            buf.append('[')
                .append(matchStartsArr[i] - startOffsetValue)
                .append('-')
                .append(matchEndsArr[i] - startOffsetValue)
                .append(']')
        }
        buf.append("}score=").append(scoreValue)
        return buf.toString()
    }
}

/**
 * Ranks [Passage]s using BM25 adapted to passage-within-document statistics, matching Apache
 * Lucene's `PassageScorer`.
 *
 * @property k1 Term frequency saturation parameter (default `1.2f`).
 * @property b Length normalization parameter (default `0.75f`).
 * @property pivot Approximate average passage length in characters (default `87.0f`).
 */
public open class PassageScorer(
    public val k1: Float = 1.2f,
    public val b: Float = 0.75f,
    public val pivot: Float = 87.0f,
) {
    /** Computes term importance given [contentLength] and [totalTermFreq] in the document. */
    public open fun weight(contentLength: Int, totalTermFreq: Int): Float {
        val numDocs = f32(1f + f32(contentLength / pivot))
        return f32(f32(k1 + 1f) * f32(ln(1.0 + (numDocs + 0.5) / (totalTermFreq + 0.5))))
    }

    /** Computes BM25 term-frequency component within a passage of length [passageLen]. */
    public open fun tf(freq: Int, passageLen: Int): Float {
        val norm = f32(k1 * f32(f32(1f - b) + f32(b * f32(passageLen / pivot))))
        return f32(freq / f32(freq + norm))
    }

    /** Computes positional boost favoring passages earlier in the document. */
    public open fun norm(passageStart: Int): Float =
        f32(1f + f32(1f / f32(ln((pivot + passageStart).toDouble()))))

    /** Computes the overall BM25 score for [passage] inside a field of length [contentLength]. */
    public open fun score(passage: Passage, contentLength: Int): Float {
        val hitCount = passage.numMatches
        if (hitCount == 0) return 0.0f

        val termIndices = LinkedHashMap<String, Int>(hitCount)
        val termFreqsInPassage = IntArray(hitCount)
        val termFreqsInDoc = IntArray(hitCount)

        for (i in 0 until hitCount) {
            val term = passage.matchTerms[i] ?: ""
            val existing = termIndices[term]
            val idx = if (existing == null) {
                val newIdx = termIndices.size
                termIndices[term] = newIdx
                termFreqsInDoc[newIdx] = passage.matchTermFreqsInDoc[i]
                newIdx
            } else {
                existing
            }
            termFreqsInPassage[idx]++
        }

        var sum = 0.0
        val uniqueTerms = termIndices.size
        val len = passage.length
        for (i in 0 until uniqueTerms) {
            sum += f32(tf(termFreqsInPassage[i], len) * weight(contentLength, termFreqsInDoc[i])).toDouble()
        }
        sum *= norm(passage.startOffset).toDouble()
        return f32(sum)
    }
}

/**
 * Formats selected [Passage]s into a highlighted snippet string.
 */
public fun interface PassageFormatter {
    /** Formats [passages] sliced from [content]. */
    public fun format(passages: List<Passage>, content: String): String
}

/**
 * Default [PassageFormatter] matching Apache Lucene's `DefaultPassageFormatter`: wraps matched
 * terms in [preTag]/[postTag], merges overlapping match spans, inserts [ellipsis] between
 * disconnected passages, and optionally HTML-escapes text when [escape] is `true`.
 */
public open class DefaultPassageFormatter(
    public val preTag: String = "<b>",
    public val postTag: String = "</b>",
    public val ellipsis: String = "... ",
    public val escape: Boolean = false,
) : PassageFormatter {

    override fun format(passages: List<Passage>, content: String): String {
        val sb = StringBuilder()
        var pos = 0
        for (passage in passages) {
            if (sb.isNotEmpty() && passage.startOffset != pos) {
                sb.append(ellipsis)
            }
            pos = passage.startOffset
            var i = 0
            while (i < passage.numMatches) {
                val start = passage.matchStarts[i]
                append(sb, content, pos, start)

                var end = passage.matchEnds[i]
                while (i + 1 < passage.numMatches && passage.matchStarts[i + 1] < end) {
                    end = max(end, passage.matchEnds[++i])
                }
                end = min(end, passage.endOffset)

                sb.append(preTag)
                append(sb, content, start, end)
                sb.append(postTag)

                pos = end
                i++
            }
            append(sb, content, pos, max(pos, passage.endOffset))
            pos = passage.endOffset
        }
        return sb.toString()
    }

    /** Appends `content.substring(start, end)` to [dest], HTML-escaping when [escape] is `true`. */
    protected open fun append(dest: StringBuilder, content: String, start: Int, end: Int) {
        if (!escape) {
            dest.appendRange(content, start, end)
            return
        }
        for (i in start until end) {
            when (val ch = content[i]) {
                '&' -> dest.append("&amp;")
                '<' -> dest.append("&lt;")
                '>' -> dest.append("&gt;")
                '"' -> dest.append("&quot;")
                '\'' -> dest.append("&#x27;")
                '/' -> dest.append("&#x2F;")
                else -> dest.append(ch)
            }
        }
    }
}
