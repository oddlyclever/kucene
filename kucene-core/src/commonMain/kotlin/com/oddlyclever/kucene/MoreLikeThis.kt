package com.oddlyclever.kucene

import kotlin.math.ln

/**
 * Builds "more like this" queries, like Lucene's `MoreLikeThis`: the source text is analysed, each term
 * that occurs at least [minTermFreq] times and in between [minDocFreq] and [maxDocFreq] documents is
 * scored by term frequency times `ClassicSimilarity` idf, and the [maxQueryTerms] best become optional
 * term clauses of a [BooleanQuery].
 *
 * The selection, clause order and boosts reproduce Lucene's exactly, including how ties are broken and
 * Lucene's ordering of clauses from the lowest-scoring selected term up.
 */
public class MoreLikeThis(private val searcher: IndexSearcher, private val analyzer: Analyzer = StandardAnalyzer) {
    /** Fields to take terms from when building a query from a document. */
    public var fieldNames: List<String> = listOf("contents")

    /** Ignore terms that occur fewer times than this in the source. */
    public var minTermFreq: Int = 2

    /** Ignore terms in fewer documents than this. */
    public var minDocFreq: Int = 5

    /** Ignore terms in more documents than this. */
    public var maxDocFreq: Int = Int.MAX_VALUE

    /** Ignore terms shorter than this (0: no limit). */
    public var minWordLen: Int = 0

    /** Ignore terms longer than this (0: no limit). */
    public var maxWordLen: Int = 0

    /** Terms never used. */
    public var stopWords: Set<String> = emptySet()

    /** The most terms the query holds. */
    public var maxQueryTerms: Int = 25

    /** Stop analysing a source after this many tokens. */
    public var maxNumTokensParsed: Int = 5000

    /** Whether to boost each clause by its term's score relative to the first clause's. */
    public var boost: Boolean = false

    /** The factor applied to boosts when [boost] is set. */
    public var boostFactor: Float = 1f

    /** A query for documents like [texts], analysed as [fieldName]. */
    public fun like(fieldName: String, vararg texts: String): Query {
        val freqs = LinkedHashMap<String, LinkedHashMap<String, Int>>()
        for (t in texts) addTermFrequencies(t, freqs, fieldName)
        return createQuery(createQueue(freqs))
    }

    /** A query for documents like the stored values of [fieldNames] in document [docId]. */
    public fun like(docId: Int): Query {
        val doc = searcher.storedDocument(docId)
        val freqs = LinkedHashMap<String, LinkedHashMap<String, Int>>()
        for (field in fieldNames) for (f in doc.fields) if (f.name == field) addTermFrequencies(f.value, freqs, field)
        return createQuery(createQueue(freqs))
    }

    /**
     * Sets [maxDocFreq] to [maxPercentage] percent of the index's documents, like Lucene's
     * `MoreLikeThis.setMaxDocFreqPct`.
     */
    public fun setMaxDocFreqPct(maxPercentage: Int) {
        maxDocFreq = (maxPercentage.toLong() * searcher.reader.maxDoc / 100).toInt()
    }

    /**
     * The terms [like] would query for document [docId], lowest-scoring first, like Lucene's
     * `MoreLikeThis.retrieveInterestingTerms(int)`.
     */
    public fun retrieveInterestingTerms(docId: Int): List<String> {
        val doc = searcher.storedDocument(docId)
        val freqs = LinkedHashMap<String, LinkedHashMap<String, Int>>()
        for (field in fieldNames) for (f in doc.fields) if (f.name == field) addTermFrequencies(f.value, freqs, field)
        return interestingTerms(createQueue(freqs))
    }

    /**
     * The terms [like] would query for [text] analysed as [fieldName], lowest-scoring first, like Lucene's
     * `MoreLikeThis.retrieveInterestingTerms(Reader, String)`.
     */
    public fun retrieveInterestingTerms(text: String, fieldName: String): List<String> {
        val freqs = LinkedHashMap<String, LinkedHashMap<String, Int>>()
        addTermFrequencies(text, freqs, fieldName)
        return interestingTerms(createQueue(freqs))
    }

    private fun interestingTerms(queue: LucenePriorityQueue<ScoreTerm>): List<String> {
        val out = ArrayList<String>()
        var lim = maxQueryTerms
        while (lim-- > 0) out += (queue.pop() ?: break).word
        return out
    }

    /** The settings as text, in the format of Lucene's `MoreLikeThis.describeParams`. */
    public fun describeParams(): String = buildString {
        append("\tmaxQueryTerms  : ").append(maxQueryTerms).append("\n")
        append("\tminWordLen     : ").append(minWordLen).append("\n")
        append("\tmaxWordLen     : ").append(maxWordLen).append("\n")
        append("\tfieldNames     : ").append(fieldNames.joinToString(", ")).append("\n")
        append("\tboost          : ").append(boost).append("\n")
        append("\tminTermFreq    : ").append(minTermFreq).append("\n")
        append("\tminDocFreq     : ").append(minDocFreq).append("\n")
    }

    private class ScoreTerm(var word: String, var field: String, var score: Float)

    private fun addTermFrequencies(text: String, freqs: MutableMap<String, LinkedHashMap<String, Int>>, field: String) {
        val map = freqs.getOrPut(field) { LinkedHashMap() }
        var count = 0
        for (token in analyzer.tokenize(field, text)) {
            count++
            if (count > maxNumTokensParsed) break
            if (isNoiseWord(token.term)) continue
            map[token.term] = (map[token.term] ?: 0) + 1
        }
    }

    private fun isNoiseWord(term: String): Boolean {
        val len = term.length
        if (minWordLen > 0 && len < minWordLen) return true
        if (maxWordLen > 0 && len > maxWordLen) return true
        return term in stopWords
    }

    /** Lucene's `createQueue`, iterating maps in Java `HashMap` order so ties resolve as Lucene's do. */
    private fun createQueue(freqs: Map<String, Map<String, Int>>): LucenePriorityQueue<ScoreTerm> {
        val limit = minOf(maxQueryTerms, freqs.values.sumOf { it.size })
        val queue = LucenePriorityQueue<ScoreTerm>(limit) { a, b -> a.score < b.score }
        for (field in javaHashMapOrder(freqs.keys.toList())) {
            val words = freqs.getValue(field)
            val numDocs = searcher.docCount(field).toLong()
            for (word in javaHashMapOrder(words.keys.toList())) {
                val tf = words.getValue(word)
                if (minTermFreq > 0 && tf < minTermFreq) continue
                val docFreq = searcher.docFreq(field, word)
                if (minDocFreq > 0 && docFreq < minDocFreq) continue
                if (docFreq > maxDocFreq) continue
                if (docFreq == 0) continue
                val idf = (ln((numDocs + 1) / (docFreq + 1).toDouble()) + 1.0).toFloat()
                val score = tf * idf
                if (queue.size < limit) {
                    queue.add(ScoreTerm(word, field, score))
                } else {
                    val top = queue.top()!!
                    if (top.score < score) {
                        top.word = word
                        top.field = field
                        top.score = score
                        queue.updateTop()
                    }
                }
            }
        }
        return queue
    }

    private fun createQuery(queue: LucenePriorityQueue<ScoreTerm>): Query {
        val clauses = ArrayList<BooleanClause>()
        var best = -1f
        while (true) {
            val st = queue.pop() ?: break
            var q: Query = TermQuery(st.field, st.word)
            if (boost) {
                if (best == -1f) best = st.score
                q = BoostQuery(q, boostFactor * st.score / best)
            }
            clauses += BooleanClause(q, Occur.Should)
        }
        return BooleanQuery(clauses)
    }

    internal companion object {
        /**
         * The order a Java `HashMap<String, V>` built from [keys] (in insertion order) iterates them:
         * by bucket of `hash ^ (hash >>> 16)` in the final table, insertion order within a bucket.
         */
        fun javaHashMapOrder(keys: List<String>): List<String> {
            var capacity = 16
            while (keys.size > capacity * 3 / 4) capacity *= 2
            return keys.withIndex().sortedWith(compareBy({ bucket(it.value, capacity) }, { it.index })).map { it.value }
        }

        private fun bucket(key: String, capacity: Int): Int {
            var h = 0
            for (c in key) h = 31 * h + c.code
            return (h xor (h ushr 16)) and (capacity - 1)
        }
    }
}

/** Lucene's binary-heap `PriorityQueue`, so that equal elements pop in the order Lucene's do. */
internal class LucenePriorityQueue<T : Any>(private val maxSize: Int, private val lessThan: (T, T) -> Boolean) {
    private val heap = arrayOfNulls<Any>(if (maxSize == 0) 2 else maxSize + 1)

    var size: Int = 0
        private set

    @Suppress("UNCHECKED_CAST")
    private fun at(i: Int): T = heap[i] as T

    fun add(element: T): T {
        size++
        heap[size] = element
        upHeap(size)
        return at(1)
    }

    fun top(): T? = if (size == 0) null else at(1)

    fun clear() {
        for (i in 0..size) heap[i] = null
        size = 0
    }

    /** The queued elements in heap order, like iterating Lucene's `PriorityQueue`. */
    fun elements(): List<T> = (1..size).map { at(it) }

    fun pop(): T? {
        if (size == 0) return null
        val result = at(1)
        heap[1] = heap[size]
        heap[size] = null
        size--
        downHeap(1)
        return result
    }

    fun updateTop(): T {
        downHeap(1)
        return at(1)
    }

    private fun upHeap(origPos: Int) {
        var i = origPos
        val node = at(i)
        var j = i ushr 1
        while (j > 0 && lessThan(node, at(j))) {
            heap[i] = heap[j]
            i = j
            j = j ushr 1
        }
        heap[i] = node
    }

    private fun downHeap(start: Int) {
        var i = start
        val node = heap[i] ?: return
        @Suppress("UNCHECKED_CAST")
        node as T
        var j = i shl 1
        var k = j + 1
        if (k <= size && lessThan(at(k), at(j))) j = k
        while (j <= size && lessThan(at(j), node)) {
            heap[i] = heap[j]
            i = j
            j = i shl 1
            k = j + 1
            if (k <= size && lessThan(at(k), at(j))) j = k
        }
        heap[i] = node
    }
}

/**
 * A [Query] wrapping [MoreLikeThis] that extracts representative terms from [likeText] on
 * [rewrite] against the executing [IndexSearcher], requiring at least
 * `(clauses.size * percentTermsToMatch).toInt()` matching terms, matching Apache Lucene's
 * `org.apache.lucene.queries.mlt.MoreLikeThisQuery`.
 *
 * @property likeText sample text to match similar documents against.
 * @property moreLikeFields indexed field names considered for term statistics and clauses.
 * @property analyzer analyzer used to tokenize [likeText].
 * @property fieldName field name passed when analyzing [likeText] (defaults to the first entry in [moreLikeFields]).
 * @property percentTermsToMatch fraction of selected clauses required via `minimumNumberShouldMatch` (default `0.3f`).
 * @property minTermFrequency minimum frequency in [likeText] required for a candidate term (default `1`).
 * @property maxQueryTerms maximum number of query terms selected (default `5`).
 * @property stopWords set of stop words excluded from term selection.
 * @property minDocFreq minimum document frequency required, or `-1` to keep [MoreLikeThis]'s default (`5`).
 */
public class MoreLikeThisQuery(
    public val likeText: String,
    public val moreLikeFields: List<String>,
    public val analyzer: Analyzer = StandardAnalyzer,
    public val fieldName: String = moreLikeFields.firstOrNull() ?: "contents",
    public val percentTermsToMatch: Float = 0.3f,
    public val minTermFrequency: Int = 1,
    public val maxQueryTerms: Int = 5,
    public val stopWords: Set<String> = emptySet(),
    public val minDocFreq: Int = -1,
) : Query {
    /** Scores as the boolean query it rewrites to. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.createWeight(rewrite(searcher), scoreMode, boost)


    /**
     * Expands this query against [searcher] into a [BooleanQuery] using [MoreLikeThis], setting
     * `minimumNumberShouldMatch` from [percentTermsToMatch].
     */
    override fun rewrite(searcher: IndexSearcher): BooleanQuery {
        val mlt = MoreLikeThis(searcher, analyzer).apply {
            fieldNames = moreLikeFields
            minTermFreq = minTermFrequency
            if (this@MoreLikeThisQuery.minDocFreq >= 0) {
                minDocFreq = this@MoreLikeThisQuery.minDocFreq
            }
            maxQueryTerms = this@MoreLikeThisQuery.maxQueryTerms
            stopWords = this@MoreLikeThisQuery.stopWords
        }
        val bq = mlt.like(fieldName, likeText) as? BooleanQuery ?: return BooleanQuery(emptyList())
        return BooleanQuery(
            clauses = bq.clauses,
            minimumNumberShouldMatch = (bq.clauses.size * percentTermsToMatch).toInt(),
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MoreLikeThisQuery) return false
        return maxQueryTerms == other.maxQueryTerms &&
            minDocFreq == other.minDocFreq &&
            minTermFrequency == other.minTermFrequency &&
            percentTermsToMatch.toBits() == other.percentTermsToMatch.toBits() &&
            analyzer == other.analyzer &&
            fieldName == other.fieldName &&
            likeText == other.likeText &&
            moreLikeFields == other.moreLikeFields &&
            stopWords == other.stopWords
    }

    override fun hashCode(): Int {
        var result = analyzer.hashCode()
        result = 31 * result + fieldName.hashCode()
        result = 31 * result + likeText.hashCode()
        result = 31 * result + stopWords.hashCode()
        result = 31 * result + maxQueryTerms
        result = 31 * result + minDocFreq
        result = 31 * result + minTermFrequency
        result = 31 * result + moreLikeFields.hashCode()
        result = 31 * result + percentTermsToMatch.toBits()
        return result
    }

    override fun toString(): String = "like:$likeText"
}
