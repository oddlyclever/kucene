package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.index.IndexReader

/**
 * Character n-gram indexed spellchecker, matching Apache Lucene's `SpellChecker`.
 *
 * Indexes dictionary words with length `>= 3` into an internal n-gram [InMemoryIndex] using length-adaptive
 * sliding n-grams (`gramN`, `startN`, and `endN`) and retrieves top candidate corrections via BM25
 * scoring before filtering and ranking them with [stringDistance], [accuracy], and [comparator].
 *
 * @property stringDistance Similarity metric used to score candidate words (defaults to [LevenshteinDistance]).
 * @property comparator Ordering comparator used to select and sort top suggestions (defaults to
 *   [SuggestWordScoreComparator]).
 * @property accuracy Minimum similarity score required for a candidate suggestion (defaults to
 *   [DEFAULT_ACCURACY]).
 * @property bStart Boost multiplier applied to leading n-gram clauses (`startN`), defaulting to `2.0f`.
 * @property bEnd Boost multiplier applied to trailing n-gram clauses (`endN`), defaulting to `1.0f`.
 */
public class SpellChecker(
    public var stringDistance: StringDistance = LevenshteinDistance(),
    public var comparator: Comparator<SuggestWord> = SuggestWordScoreComparator,
) : AutoCloseable {

    private var spellIndex: InMemoryIndex = InMemoryIndex()
    private var closed: Boolean = false

    public var accuracy: Float = DEFAULT_ACCURACY

    public var bStart: Float = 2.0f

    public var bEnd: Float = 1.0f

    private fun ensureOpen() {
        check(!closed) { "SpellChecker has been closed" }
    }

    /** Removes all indexed dictionary terms from the spellchecker index. */
    public fun clearIndex() {
        ensureOpen()
        spellIndex = InMemoryIndex()
    }

    /** Returns `true` if [word] already exists in the spellchecker index. */
    public fun exist(word: String): Boolean {
        ensureOpen()
        return readerDocFreq(spellIndex.asReader(), F_WORD, word) > 0
    }

    /**
     * Indexes words from [dictionary], skipping terms shorter than 3 characters and any term already
     * present in the spellchecker index.
     */
    public fun indexDictionary(dictionary: Iterable<SuggestEntry>) {
        ensureOpen()
        val existingReader = spellIndex.asReader()
        val existingTerms = HashSet<String>()
        for (ctx in existingReader.leaves()) {
            val terms = ctx.reader.terms(F_WORD) ?: continue
            val te = terms.iterator()
            while (true) {
                val term = te.next() ?: break
                existingTerms.add(term)
            }
        }

        for (entry in dictionary) {
            val word = entry.term
            val len = word.length
            if (len < 3 || word in existingTerms) continue
            existingTerms.add(word)
            spellIndex.addDocument(createDocument(word, getMin(len), getMax(len)))
        }
    }

    /**
     * Suggests up to [numSug] words from the spellchecker index whose similarity with [word] is at
     * least [accuracy].
     */
    public fun suggestSimilar(
        word: String,
        numSug: Int,
        accuracy: Float = this.accuracy,
    ): List<String> = suggestSimilar(
        word = word,
        numSug = numSug,
        reader = null,
        field = null,
        suggestMode = SuggestMode.SUGGEST_WHEN_NOT_IN_INDEX,
        accuracy = accuracy,
    )

    /**
     * Suggests up to [numSug] corrections for [word], optionally restricted to terms occurring in
     * [field] of [reader] according to [suggestMode] and minimum similarity [accuracy].
     *
     * If either [reader] or [field] is `null`, [suggestMode] falls back to
     * [SuggestMode.SUGGEST_ALWAYS], matching Apache Lucene.
     */
    public fun suggestSimilar(
        word: String,
        numSug: Int,
        reader: IndexReader?,
        field: String?,
        suggestMode: SuggestMode = SuggestMode.SUGGEST_WHEN_NOT_IN_INDEX,
        accuracy: Float = this.accuracy,
    ): List<String> {
        ensureOpen()
        if (numSug <= 0) return emptyList()

        var effectiveMode = suggestMode
        var effectiveReader = reader
        var effectiveField = field
        if (effectiveReader == null || effectiveField == null) {
            effectiveMode = SuggestMode.SUGGEST_ALWAYS
        }
        if (effectiveMode == SuggestMode.SUGGEST_ALWAYS) {
            effectiveReader = null
            effectiveField = null
        }

        val freq = if (effectiveReader != null && effectiveField != null) {
            readerDocFreq(effectiveReader, effectiveField, word)
        } else {
            0
        }
        val goalFreq = if (effectiveMode == SuggestMode.SUGGEST_MORE_POPULAR) freq else 0
        if (effectiveMode == SuggestMode.SUGGEST_WHEN_NOT_IN_INDEX && freq > 0) {
            return listOf(word)
        }

        val lengthWord = word.length
        val clauses = ArrayList<BooleanClause>()
        for (ng in getMin(lengthWord)..getMax(lengthWord)) {
            val grams = formGrams(word, ng)
            if (grams.isEmpty()) continue
            if (bStart > 0f) {
                clauses.add(BooleanClause(BoostQuery(TermQuery("start$ng", grams.first()), bStart), Occur.Should))
            }
            if (bEnd > 0f) {
                clauses.add(BooleanClause(BoostQuery(TermQuery("end$ng", grams.last()), bEnd), Occur.Should))
            }
            val key = "gram$ng"
            for (g in grams) {
                clauses.add(BooleanClause(TermQuery(key, g), Occur.Should))
            }
        }
        if (clauses.isEmpty()) return emptyList()

        val spellReader = spellIndex.asReader()
        if (spellReader.maxDoc == 0) return emptyList()

        val maxHits = 10 * numSug
        val hits = IndexSearcher(spellReader).search(BooleanQuery(clauses), maxHits).scoreDocs
        val queue = BoundedSuggestWordQueue(numSug, comparator)
        var currentAccuracy = accuracy
        val sd = stringDistance
        val storedFields = spellReader.leaves()

        val stop = minOf(hits.size, maxHits)
        for (i in 0 until stop) {
            val candWord = readStoredWord(storedFields, hits[i].docId) ?: continue
            if (candWord == word) continue

            val score = sd.getDistance(word, candWord)
            if (score < currentAccuracy) continue

            var candFreq = 0
            if (effectiveReader != null && effectiveField != null) {
                candFreq = readerDocFreq(effectiveReader, effectiveField, candWord)
                if ((effectiveMode == SuggestMode.SUGGEST_MORE_POPULAR && goalFreq > candFreq) || candFreq < 1) {
                    continue
                }
            }

            queue.insertWithOverflow(SuggestWord(candWord, score, candFreq))
            if (queue.size == numSug) {
                currentAccuracy = queue.top().score
            }
        }

        return queue.popAllDescending()
    }

    override fun close() {
        closed = true
    }

    private fun readStoredWord(leaves: List<com.oddlyclever.kucene.store.index.LeafReaderContext>, globalDocId: Int): String? {
        for (ctx in leaves) {
            val localDoc = globalDocId - ctx.docBase
            if (localDoc in 0 until ctx.reader.maxDoc) {
                return ctx.reader.storedFields().document(localDoc).get(F_WORD)
            }
        }
        return null
    }

    public companion object {
        /** Default minimum edit-distance similarity threshold (`0.5f`). */
        public const val DEFAULT_ACCURACY: Float = 0.5f

        /** Field name storing the dictionary term inside the n-gram spellcheck index. */
        public const val F_WORD: String = "word"

        private fun getMin(l: Int): Int = when {
            l > 5 -> 3
            l == 5 -> 2
            else -> 1
        }

        private fun getMax(l: Int): Int = when {
            l > 5 -> 4
            l == 5 -> 3
            else -> minOf(l, 2)
        }

        private fun formGrams(text: String, ng: Int): Array<String> {
            val len = text.length
            if (len < ng) return emptyArray()
            return Array(len - ng + 1) { i -> text.substring(i, i + ng) }
        }

        private fun createDocument(text: String, ng1: Int, ng2: Int): Document {
            val fields = ArrayList<com.oddlyclever.kucene.Field>()
            fields.add(StringField(F_WORD, text, stored = true))
            val len = text.length
            for (ng in ng1..ng2) {
                val key = "gram$ng"
                var end: String? = null
                for (i in 0 until len - ng + 1) {
                    val gram = text.substring(i, i + ng)
                    fields.add(StringField(key, gram, stored = false))
                    if (i == 0) {
                        fields.add(StringField("start$ng", gram, stored = false))
                    }
                    end = gram
                }
                if (end != null) {
                    fields.add(StringField("end$ng", end, stored = false))
                }
            }
            return Document(fields)
        }
    }
}

/**
 * Min-heap matching Apache Lucene's `PriorityQueue.insertWithOverflow` / `SuggestWordQueue`.
 */
private class BoundedSuggestWordQueue(
    private val maxSize: Int,
    private val comparator: Comparator<SuggestWord>,
) {
    private val heap = arrayOfNulls<SuggestWord>(maxSize + 1)
    var size: Int = 0
        private set

    fun top(): SuggestWord = heap[1]!!

    fun insertWithOverflow(element: SuggestWord): SuggestWord? {
        if (size < maxSize) {
            size++
            heap[size] = element
            upHeap(size)
            return null
        }
        val top = heap[1] ?: return element
        if (comparator.compare(element, top) >= 0) {
            heap[1] = element
            downHeap(1)
            return top
        }
        return element
    }

    fun popAllDescending(): List<String> {
        val result = arrayOfNulls<String>(size)
        for (i in size - 1 downTo 0) {
            result[i] = pop().string
        }
        return result.filterNotNull()
    }

    private fun pop(): SuggestWord {
        val result = heap[1]!!
        heap[1] = heap[size]
        heap[size] = null
        size--
        if (size > 0) {
            downHeap(1)
        }
        return result
    }

    private fun upHeap(origPos: Int) {
        var i = origPos
        val node = heap[i]!!
        var j = i ushr 1
        while (j > 0 && comparator.compare(node, heap[j]!!) < 0) {
            heap[i] = heap[j]
            i = j
            j = i ushr 1
        }
        heap[i] = node
    }

    private fun downHeap(origPos: Int) {
        var i = origPos
        val node = heap[i]!!
        var j = i shl 1
        var k = j + 1
        if (k <= size && comparator.compare(heap[k]!!, heap[j]!!) < 0) {
            j = k
        }
        while (j <= size && comparator.compare(heap[j]!!, node) < 0) {
            heap[i] = heap[j]
            i = j
            j = i shl 1
            k = j + 1
            if (k <= size && comparator.compare(heap[k]!!, heap[j]!!) < 0) {
                j = k
            }
        }
        heap[i] = node
    }
}
