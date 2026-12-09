package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.lowercaseLikeLucene
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.SeekStatus
import kotlin.math.ceil

/**
 * Automaton-style edit-distance spellchecker operating directly over an index's term dictionaries,
 * without requiring a separate auxiliary index or data structure, matching Apache Lucene's
 * `DirectSpellChecker`.
 *
 * Candidates are collected within [maxEdits] (`1..2`) Damerau-Levenshtein edits (sharing a common
 * prefix of length `max(minPrefix, editDistance - 1)`), scored by [distance], filtered by
 * [accuracy] and frequency bounds, and ordered by [comparator].
 */
public class DirectSpellChecker(
    maxEdits: Int = 2,
    public var minPrefix: Int = 1,
    public var maxInspections: Int = 5,
    public var accuracy: Float = DEFAULT_ACCURACY,
    public var thresholdFrequency: Float = 0f,
    public var minQueryLength: Int = 4,
    public var maxQueryLength: Int = Int.MAX_VALUE,
    public var maxQueryFrequency: Float = 0.01f,
    public var lowerCaseTerms: Boolean = true,
    public var comparator: Comparator<SuggestWord> = SuggestWordScoreComparator,
    public var distance: StringDistance = INTERNAL_LEVENSHTEIN,
) {
    /** Maximum allowed Levenshtein edit distance (`1` or `2`). */
    public var maxEdits: Int = maxEdits
        set(value) {
            require(value in 1..MAX_SUPPORTED_EDITS) {
                "maxEdits must be between 1 and $MAX_SUPPORTED_EDITS (got $value)"
            }
            field = value
        }

    init {
        require(maxEdits in 1..MAX_SUPPORTED_EDITS) {
            "maxEdits must be between 1 and $MAX_SUPPORTED_EDITS (got $maxEdits)"
        }
    }

    /**
     * Suggests up to [numSug] terms from [reader]'s [field] that are similar to [term].
     */
    public fun suggestSimilar(
        field: String,
        term: String,
        numSug: Int,
        reader: IndexReader,
        suggestMode: SuggestMode = SuggestMode.SUGGEST_WHEN_NOT_IN_INDEX,
        accuracy: Float = this.accuracy,
    ): List<SuggestWord> {
        if (numSug <= 0) return emptyList()

        val textLength = codePointCount(term)
        if (textLength < minQueryLength || textLength > maxQueryLength) {
            return emptyList()
        }

        val queryText = if (lowerCaseTerms) lowercaseLikeLucene(term) else term

        var docfreq = readerDocFreq(reader, field, queryText)
        if (suggestMode == SuggestMode.SUGGEST_WHEN_NOT_IN_INDEX && docfreq > 0) {
            return emptyList()
        }

        val maxDoc = reader.maxDoc
        if (maxQueryFrequency >= 1f && docfreq > maxQueryFrequency) {
            return emptyList()
        } else if (docfreq > ceil(maxQueryFrequency * maxDoc.toFloat()).toInt()) {
            return emptyList()
        }

        if (suggestMode != SuggestMode.SUGGEST_MORE_POPULAR) {
            docfreq = 0
        }

        if (thresholdFrequency >= 1f) {
            docfreq = maxOf(docfreq, thresholdFrequency.toInt())
        } else if (thresholdFrequency > 0f) {
            docfreq = maxOf(docfreq, (thresholdFrequency * maxDoc.toFloat()).toInt() - 1)
        }

        val inspections = numSug * maxInspections
        var collected = collectCandidates(field, queryText, inspections, reader, docfreq, 1, accuracy)
        if (maxEdits > 1 && collected.size < inspections) {
            val merged = LinkedHashMap<String, ScoreTerm>()
            for (st in collected) merged[st.term] = st
            for (st in collectCandidates(field, queryText, inspections, reader, docfreq, maxEdits, accuracy)) {
                merged[st.term] = st
            }
            collected = merged.values.toList()
        }

        val suggestions = collected.map { SuggestWord(it.term, it.score, it.docfreq) }
            .sortedWith(comparator.reversed())
        return suggestions.take(numSug)
    }

    private fun collectCandidates(
        field: String,
        queryText: String,
        numSug: Int,
        reader: IndexReader,
        minDocFreq: Int,
        editDistance: Int,
        accuracy: Float,
    ): List<ScoreTerm> {
        val queryCps = toCodePoints(queryText)
        val prefixLen = minOf(maxOf(minPrefix, editDistance - 1), queryCps.size)
        val prefix = queryText.substring(0, offsetByCodePoints(queryText, prefixLen))

        // Merge docFreq per term starting with `prefix` across all leaves (matching MultiTerms).
        val termFreqs = HashMap<String, Int>()
        for (ctx in reader.leaves()) {
            val terms = ctx.reader.terms(field) ?: continue
            val te = terms.iterator()
            if (prefix.isEmpty()) {
                if (te.next() == null) continue
            } else {
                if (te.seekCeil(prefix) == SeekStatus.END) continue
            }
            while (true) {
                val cand = te.term()
                if (prefix.isNotEmpty() && !cand.startsWith(prefix)) break
                termFreqs[cand] = (termFreqs[cand] ?: 0) + te.docFreq()
                if (te.next() == null) break
            }
        }

        if (termFreqs.isEmpty()) return emptyList()

        val minQueue = ScoreTermMinHeap(numSug)
        val candMaxLen = queryCps.size + editDistance
        val candMinLen = maxOf(0, queryCps.size - editDistance)

        for ((candidate, df) in termFreqs) {
            if (df <= minDocFreq || candidate == queryText) continue

            val candCps = toCodePoints(candidate)
            if (candCps.size < candMinLen || candCps.size > candMaxLen) continue

            val ed = damerauLevenshteinBounded(queryCps, candCps, editDistance)
            if (ed > editDistance) continue

            val minLen = minOf(queryCps.size, candCps.size)
            val boost = if (minLen == 0) 0f else 1.0f - (ed.toFloat() / minLen.toFloat())
            val worst = minQueue.peek()
            if (minQueue.size >= numSug && worst != null && boost <= worst.boost) {
                continue
            }

            val score = if (distance === INTERNAL_LEVENSHTEIN) boost else distance.getDistance(queryText, candidate)
            if (score < accuracy) continue

            minQueue.offer(ScoreTerm(term = candidate, boost = boost, docfreq = df, score = score))
        }

        return minQueue.toList()
    }

    private data class ScoreTerm(
        val term: String,
        val boost: Float,
        val docfreq: Int,
        val score: Float,
    ) : Comparable<ScoreTerm> {
        override fun compareTo(other: ScoreTerm): Int {
            if (term == other.term) return 0
            val cmp = boost.compareTo(other.boost)
            return if (cmp == 0) other.term.compareTo(term) else cmp
        }
    }

    private class ScoreTermMinHeap(private val maxSize: Int) {
        private val items = ArrayList<ScoreTerm>()

        val size: Int get() = items.size

        fun peek(): ScoreTerm? = items.firstOrNull()

        fun offer(item: ScoreTerm) {
            var low = 0
            var high = items.size - 1
            while (low <= high) {
                val mid = (low + high) ushr 1
                val cmp = items[mid].compareTo(item)
                if (cmp < 0) low = mid + 1 else high = mid - 1
            }
            items.add(low, item)
            if (items.size > maxSize) {
                items.removeAt(0)
            }
        }

        fun toList(): List<ScoreTerm> = items.toList()
    }

    public companion object {
        /** Maximum edit distance supported (`2`). */
        public const val MAX_SUPPORTED_EDITS: Int = 2

        /** Default minimum accuracy (`0.5f`). */
        public const val DEFAULT_ACCURACY: Float = 0.5f

        /** Default internal Damerau-Levenshtein metric matching `DirectSpellChecker.INTERNAL_LEVENSHTEIN`. */
        public val INTERNAL_LEVENSHTEIN: StringDistance = LuceneLevenshteinDistance()

        private fun damerauLevenshteinBounded(a: IntArray, b: IntArray, maxEdits: Int): Int {
            val n = a.size
            val m = b.size
            if (kotlin.math.abs(n - m) > maxEdits) return maxEdits + 1
            if (n == 0) return m
            if (m == 0) return n

            val d = Array(n + 1) { IntArray(m + 1) }
            for (i in 0..n) d[i][0] = i
            for (j in 0..m) d[0][j] = j

            for (i in 1..n) {
                for (j in 1..m) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    var best = minOf(minOf(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost)
                    if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                        best = minOf(best, d[i - 2][j - 2] + 1)
                    }
                    d[i][j] = best
                }
            }
            return d[n][m]
        }
    }
}
