package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.store.PriorityQueue
import com.oddlyclever.kucene.store.index.IndexReader

/**
 * Controls which candidate suggestions are returned by [DirectSpellChecker] and
 * [WordBreakSpellChecker], matching Apache Lucene's `SuggestMode`.
 */
public enum class SuggestMode {
    /** Return suggestions only if the queried term is absent (`docFreq == 0`) from the index. */
    SUGGEST_WHEN_NOT_IN_INDEX,

    /** Return suggestions strictly more frequent in the index than the queried term. */
    SUGGEST_MORE_POPULAR,

    /** Return suggestions regardless of whether the queried term exists in the index. */
    SUGGEST_ALWAYS,
}

/**
 * Single spelling suggestion with its similarity [score] and document frequency [freq], matching
 * Apache Lucene's `SuggestWord`.
 */
public data class SuggestWord(
    public val string: String,
    public val score: Float,
    public val freq: Int,
)

/**
 * Compound-word spelling suggestion merging two or more adjacent query terms, matching Apache
 * Lucene's `CombineSuggestion`.
 *
 * @property suggestion Combined term suggestion and its score/frequency.
 * @property originalTermIndexes Indices in the original input term sequence merged to form
 *   [suggestion].
 */
public class CombineSuggestion(
    public val suggestion: SuggestWord,
    public val originalTermIndexes: IntArray,
) {
    override fun equals(other: Any?): Boolean =
        other is CombineSuggestion &&
            suggestion == other.suggestion &&
            originalTermIndexes.contentEquals(other.originalTermIndexes)

    override fun hashCode(): Int =
        31 * suggestion.hashCode() + originalTermIndexes.contentHashCode()

    override fun toString(): String =
        "CombineSuggestion(suggestion=$suggestion, originalTermIndexes=${originalTermIndexes.contentToString()})"
}

/**
 * Orders [SuggestWord]s by ascending [SuggestWord.score], then ascending [SuggestWord.freq], then
 * descending [SuggestWord.string], matching Apache Lucene's `SuggestWordScoreComparator`.
 */
public object SuggestWordScoreComparator : Comparator<SuggestWord> {
    override fun compare(a: SuggestWord, b: SuggestWord): Int {
        if (a.score > b.score) return 1
        if (a.score < b.score) return -1
        if (a.freq > b.freq) return 1
        if (a.freq < b.freq) return -1
        return b.string.compareTo(a.string)
    }
}

/**
 * Orders [SuggestWord]s by ascending [SuggestWord.freq], then ascending [SuggestWord.score], then
 * descending [SuggestWord.string], matching Apache Lucene's `SuggestWordFrequencyComparator`.
 */
public object SuggestWordFrequencyComparator : Comparator<SuggestWord> {
    override fun compare(a: SuggestWord, b: SuggestWord): Int {
        if (a.freq > b.freq) return 1
        if (a.freq < b.freq) return -1
        if (a.score > b.score) return 1
        if (a.score < b.score) return -1
        return b.string.compareTo(a.string)
    }
}

/**
 * Bounded priority queue ordering [SuggestWord] candidates according to a [Comparator] (defaulting
 * to [SuggestWordScoreComparator]), matching Apache Lucene's
 * `org.apache.lucene.search.spell.SuggestWordQueue`.
 */
public class SuggestWordQueue(
    size: Int,
    comparator: Comparator<SuggestWord> = DEFAULT_COMPARATOR,
) : PriorityQueue<SuggestWord>(
    maxSize = size,
    lessThan = LessThan { a, b -> comparator.compare(a, b) < 0 },
) {
    public companion object {
        /** Default comparator sorting by score descending, then frequency descending. */
        public val DEFAULT_COMPARATOR: Comparator<SuggestWord> = SuggestWordScoreComparator
    }
}

internal fun readerDocFreq(reader: IndexReader, field: String, term: String): Int {
    var total = 0
    for (ctx in reader.leaves()) {
        val terms = ctx.reader.terms(field) ?: continue
        val te = terms.iterator()
        if (te.seekExact(term)) {
            total += te.docFreq()
        }
    }
    return total
}
