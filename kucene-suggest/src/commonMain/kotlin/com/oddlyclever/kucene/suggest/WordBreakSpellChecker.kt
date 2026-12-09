package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.store.index.IndexReader

/**
 * Controls how split-word suggestions from [WordBreakSpellChecker.suggestWordBreaks] are ranked,
 * matching Apache Lucene's `WordBreakSpellChecker.BreakSuggestionSortMethod`.
 */
public enum class BreakSuggestionSortMethod {
    /** Sort by fewer breaks first, then higher sum of component frequencies. */
    NUM_CHANGES_THEN_SUMMED_FREQUENCY,

    /** Sort by fewer breaks first, then higher maximum component frequency. */
    NUM_CHANGES_THEN_MAX_FREQUENCY,
}

/**
 * Generates spelling suggestions by splitting a concatenated query term into multiple indexed
 * words ([suggestWordBreaks]) or combining adjacent query terms into a single indexed compound
 * word ([suggestWordCombinations]), matching Apache Lucene's `WordBreakSpellChecker`.
 */
public class WordBreakSpellChecker(
    public var minSuggestionFrequency: Int = 1,
    public var minBreakWordLength: Int = 1,
    public var maxCombineWordLength: Int = 20,
    public var maxChanges: Int = 1,
    public var maxEvaluations: Int = 1000,
) {
    /**
     * Suggests ways to split [term] into multiple words indexed in [field] of [reader].
     */
    public fun suggestWordBreaks(
        field: String,
        term: String,
        maxSuggestions: Int,
        reader: IndexReader,
        suggestMode: SuggestMode = SuggestMode.SUGGEST_WHEN_NOT_IN_INDEX,
        sortMethod: BreakSuggestionSortMethod = BreakSuggestionSortMethod.NUM_CHANGES_THEN_MAX_FREQUENCY,
    ): List<List<SuggestWord>> {
        if (maxSuggestions < 1) return emptyList()

        val origFreq = readerDocFreq(reader, field, term)
        if (origFreq > 0 && suggestMode == SuggestMode.SUGGEST_WHEN_NOT_IN_INDEX) {
            return emptyList()
        }

        val useMinFreq =
            if (suggestMode == SuggestMode.SUGGEST_MORE_POPULAR) {
                if (origFreq == 0) 1 else origFreq
            } else {
                minSuggestionFrequency
            }

        val comparator =
            if (sortMethod == BreakSuggestionSortMethod.NUM_CHANGES_THEN_MAX_FREQUENCY) {
                LENGTH_THEN_MAX_FREQ
            } else {
                LENGTH_THEN_SUM_FREQ
            }
        val queue = BoundedMinQueue<BreakWrapper>(maxSuggestions, comparator)

        generateBreakUpSuggestions(
            field = field,
            term = term,
            reader = reader,
            numberBreaks = 1,
            maxSuggestions = maxSuggestions,
            minFreq = useMinFreq,
            prefix = emptyList(),
            suggestions = queue,
            totalEvaluations = 0,
        )

        return queue.drainReversed().map { it.words }
    }

    private fun generateBreakUpSuggestions(
        field: String,
        term: String,
        reader: IndexReader,
        numberBreaks: Int,
        maxSuggestions: Int,
        minFreq: Int,
        prefix: List<SuggestWord>,
        suggestions: BoundedMinQueue<BreakWrapper>,
        totalEvaluations: Int,
    ): Int {
        var evaluations = totalEvaluations
        val termLength = codePointCount(term)
        val minBreakLen = maxOf(minBreakWordLength, 1)
        if (termLength < minBreakLen * 2) {
            return evaluations
        }

        val maxSplitPos = termLength - minBreakLen
        val validLeftSplits = ArrayList<Int>()

        for (i in minBreakLen..maxSplitPos) {
            if (evaluations >= maxEvaluations) {
                return evaluations
            }
            evaluations++

            val splitIdx = offsetByCodePoints(term, i)
            val leftText = term.substring(0, splitIdx)
            val rightText = term.substring(splitIdx)

            val leftFreq = readerDocFreq(reader, field, leftText)
            if (leftFreq >= minFreq) {
                validLeftSplits.add(splitIdx)
                val rightFreq = readerDocFreq(reader, field, rightText)
                if (rightFreq >= minFreq) {
                    val leftWord = SuggestWord(leftText, 1f, leftFreq)
                    val rightWord = SuggestWord(rightText, 1f, rightFreq)
                    suggestions.offer(BreakWrapper(newSuggestion(prefix, leftWord, rightWord)))
                }
            }
        }

        val newNumberBreaks = numberBreaks + 1
        if (evaluations >= maxEvaluations ||
            newNumberBreaks > maxChanges ||
            suggestions.size >= maxSuggestions
        ) {
            return evaluations
        }

        for (pos in validLeftSplits) {
            val leftText = term.substring(0, pos)
            val rightText = term.substring(pos)
            val leftWord = SuggestWord(leftText, 1f, readerDocFreq(reader, field, leftText))
            evaluations = generateBreakUpSuggestions(
                field = field,
                term = rightText,
                reader = reader,
                numberBreaks = newNumberBreaks,
                maxSuggestions = maxSuggestions,
                minFreq = minFreq,
                prefix = prefix + leftWord,
                suggestions = suggestions,
                totalEvaluations = evaluations,
            )
            if (evaluations >= maxEvaluations) {
                break
            }
        }

        return evaluations
    }

    private fun newSuggestion(
        prefix: List<SuggestWord>,
        append1: SuggestWord,
        append2: SuggestWord,
    ): List<SuggestWord> {
        val score = (prefix.size + 1).toFloat()
        val out = ArrayList<SuggestWord>(prefix.size + 2)
        for (p in prefix) {
            out.add(p.copy(score = score))
        }
        out.add(append1.copy(score = score))
        out.add(append2.copy(score = score))
        return out
    }

    /**
     * Suggests compound words indexed in [field] of [reader] formed by combining adjacent [terms].
     * Any [SEPARATOR_TERM] element prohibits combining across that boundary.
     */
    public fun suggestWordCombinations(
        field: String,
        terms: List<String>,
        maxSuggestions: Int,
        reader: IndexReader,
        suggestMode: SuggestMode = SuggestMode.SUGGEST_WHEN_NOT_IN_INDEX,
    ): List<CombineSuggestion> {
        if (maxSuggestions < 1 || terms.size < 2) return emptyList()

        val origFreqs =
            if (suggestMode != SuggestMode.SUGGEST_ALWAYS) {
                IntArray(terms.size) { i ->
                    if (terms[i] == SEPARATOR_TERM) 0 else readerDocFreq(reader, field, terms[i])
                }
            } else {
                null
            }

        val queue = BoundedMinQueue<CombineWrapper>(maxSuggestions, COMBINATIONS_THEN_FREQ)
        var evaluations = 0

        for (i in 0 until terms.size - 1) {
            val leftText = terms[i]
            if (leftText == SEPARATOR_TERM) continue
            val leftLen = codePointCount(leftText)
            if (leftLen > maxCombineWordLength) continue

            var maxFreq = origFreqs?.get(i) ?: 0
            var minFreq = origFreqs?.get(i) ?: Int.MAX_VALUE
            var combinedText = leftText
            var combinedLen = leftLen

            var j = i + 1
            while (j < terms.size && j - i <= maxChanges) {
                val rightText = terms[j]
                if (rightText == SEPARATOR_TERM) break
                val rightLen = codePointCount(rightText)
                combinedText += rightText
                combinedLen += rightLen
                if (combinedLen > maxCombineWordLength) break

                if (origFreqs != null) {
                    maxFreq = maxOf(maxFreq, origFreqs[j])
                    minFreq = minOf(minFreq, origFreqs[j])
                }

                val combinedFreq = readerDocFreq(reader, field, combinedText)
                if ((suggestMode != SuggestMode.SUGGEST_MORE_POPULAR || combinedFreq >= maxFreq) &&
                    (suggestMode != SuggestMode.SUGGEST_WHEN_NOT_IN_INDEX || minFreq == 0) &&
                    combinedFreq >= minSuggestionFrequency
                ) {
                    val origIndexes = IntArray(j - i + 1) { k -> i + k }
                    val word = SuggestWord(
                        string = combinedText,
                        score = (origIndexes.size - 1).toFloat(),
                        freq = combinedFreq,
                    )
                    queue.offer(CombineWrapper(CombineSuggestion(word, origIndexes), origIndexes.size - 1))
                }

                evaluations++
                if (evaluations >= maxEvaluations) break
                j++
            }
        }

        return queue.drainReversed().map { it.suggestion }
    }

    private class BreakWrapper(val words: List<SuggestWord>) {
        val freqMax: Int = words.maxOf { it.freq }
        val freqSum: Int = words.sumOf { it.freq }
    }

    private class CombineWrapper(
        val suggestion: CombineSuggestion,
        val numCombinations: Int,
    )

    private class BoundedMinQueue<T>(
        private val maxSize: Int,
        private val comparator: Comparator<T>,
    ) {
        private val items = ArrayList<T>()

        val size: Int get() = items.size

        fun offer(item: T) {
            var low = 0
            var high = items.size - 1
            while (low <= high) {
                val mid = (low + high) ushr 1
                val cmp = comparator.compare(items[mid], item)
                if (cmp <= 0) low = mid + 1 else high = mid - 1
            }
            items.add(low, item)
            if (items.size > maxSize) {
                items.removeAt(0)
            }
        }

        fun drainReversed(): List<T> = items.asReversed().toList()
    }

    public companion object {
        /** Sentinel term prohibiting adjacent terms from being combined in [suggestWordCombinations]. */
        public const val SEPARATOR_TERM: String = ""

        private val LENGTH_THEN_MAX_FREQ = Comparator<BreakWrapper> { o1, o2 ->
            if (o1.words.size != o2.words.size) return@Comparator o2.words.size - o1.words.size
            o1.freqMax - o2.freqMax
        }

        private val LENGTH_THEN_SUM_FREQ = Comparator<BreakWrapper> { o1, o2 ->
            if (o1.words.size != o2.words.size) return@Comparator o2.words.size - o1.words.size
            o1.freqSum - o2.freqSum
        }

        private val COMBINATIONS_THEN_FREQ = Comparator<CombineWrapper> { o1, o2 ->
            if (o1.numCombinations != o2.numCombinations) {
                return@Comparator o2.numCombinations - o1.numCombinations
            }
            o1.suggestion.suggestion.freq - o2.suggestion.suggestion.freq
        }
    }
}
