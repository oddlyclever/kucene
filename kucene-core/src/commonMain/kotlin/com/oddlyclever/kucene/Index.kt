package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.BlockImpacts
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Impact
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.math.ln

/**
 * One search hit: its internal [docId], BM25/similarity [score] (a `Float`, as in Lucene), and optional
 * [shardIndex] from [TopDocs.merge].
 */
public data class ScoreDoc(
    public val docId: Int,
    public val score: Float,
    public val shardIndex: Int = -1,
)

/**
 * A search hit carrying the per-criterion sort [fields] used to rank it, matching Apache Lucene's
 * `org.apache.lucene.search.FieldDoc`.
 *
 * Element `i` of [fields] holds the extracted sort value for `sort.fields[i]` (`Float` for
 * [SortField.Score], `Int` for [SortField.Doc], `Long` for [SortField.Numeric] and integer
 * [SortField.SortedNumeric], `Double` for floating-point/distance/value sorts, `String?` for
 * string sorts, and `ByteArray?` for [SortField.Binary]).
 */
public data class FieldDoc(
    public val docId: Int,
    public val score: Float,
    public val fields: List<Any?>,
    public val shardIndex: Int = -1,
) {
    /** Projects this hit onto a [ScoreDoc] with the same [docId], [score], and [shardIndex]. */
    public fun toScoreDoc(): ScoreDoc = ScoreDoc(docId = docId, score = score, shardIndex = shardIndex)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FieldDoc) return false
        if (docId != other.docId || score != other.score || shardIndex != other.shardIndex) return false
        if (fields.size != other.fields.size) return false
        for (i in fields.indices) {
            val a = fields[i]
            val b = other.fields[i]
            val eq = if (a is ByteArray && b is ByteArray) a.contentEquals(b) else a == b
            if (!eq) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var result = docId
        result = 31 * result + score.hashCode()
        result = 31 * result + shardIndex
        for (f in fields) {
            result = 31 * result + (if (f is ByteArray) f.contentHashCode() else (f?.hashCode() ?: 0))
        }
        return result
    }
}

/** Whether [TopDocs.totalHits] is exact or a lower bound after dynamic top-k pruning. */
public enum class TotalHitsRelation {
    /** [TopDocs.totalHits] is the exact total count of matching documents. */
    EqualTo,

    /** Dynamic pruning skipped non-competitive blocks or documents; [TopDocs.totalHits] is a lower bound. */
    GreaterThanOrEqualTo,
}

/**
 * Search result: [totalHits] matched documents ([totalHitsRelation] indicates exact vs pruned lower
 * bound) and the top-ranked [scoreDocs] up to the requested limit.
 */
public data class TopDocs(
    public val totalHits: Int,
    public val scoreDocs: List<ScoreDoc>,
    public val totalHitsRelation: TotalHitsRelation = TotalHitsRelation.EqualTo,
) {
    public companion object {
        /**
         * Merges per-shard [shardHits] into a single top-[topN] [TopDocs] ordered by descending
         * score, then ascending shard index, then ascending doc ID, matching Apache Lucene's
         * `TopDocs.merge(topN, shardHits)` (preserving incoming [ScoreDoc.shardIndex]).
         */
        public fun merge(topN: Int, shardHits: List<TopDocs>): TopDocs =
            merge(start = 0, topN = topN, shardHits = shardHits, setShardIndex = false)

        /**
         * Merges per-shard [shardHits] returning up to [topN] hits starting at zero-based offset
         * [start] (and tagging each [ScoreDoc.shardIndex] when [setShardIndex] is `true`, otherwise
         * preserving incoming [ScoreDoc.shardIndex]), matching Apache Lucene's
         * `TopDocs.merge(start, topN, shardHits, setShardIndex)`.
         */
        public fun merge(
            start: Int,
            topN: Int,
            shardHits: List<TopDocs>,
            setShardIndex: Boolean = false,
        ): TopDocs {
            require(start >= 0) { "start must be non-negative: $start" }
            require(topN >= 0) { "topN must be non-negative: $topN" }
            var totalHits = 0
            var relation = TotalHitsRelation.EqualTo
            val all = ArrayList<Pair<ScoreDoc, Int>>()
            for (shardIdx in shardHits.indices) {
                val shard = shardHits[shardIdx]
                totalHits += shard.totalHits
                if (shard.totalHitsRelation == TotalHitsRelation.GreaterThanOrEqualTo) {
                    relation = TotalHitsRelation.GreaterThanOrEqualTo
                }
                for (sd in shard.scoreDocs) {
                    val effective = if (setShardIndex) ScoreDoc(sd.docId, sd.score, shardIdx) else sd
                    all.add(effective to shardIdx)
                }
            }
            if (topN == 0 || all.isEmpty() || start >= all.size) {
                return TopDocs(totalHits = totalHits, scoreDocs = emptyList(), totalHitsRelation = relation)
            }
            all.sortWith(
                compareByDescending<Pair<ScoreDoc, Int>> { it.first.score.toFloat() }
                    .thenBy { it.first.shardIndex }
                    .thenBy { it.first.docId }
                    .thenBy { it.second },
            )
            val sliced = all.subList(start, minOf(all.size, start + topN)).map { it.first }
            return TopDocs(totalHits = totalHits, scoreDocs = sliced, totalHitsRelation = relation)
        }

        /**
         * Combines multiple ranked [TopDocs] lists using Reciprocal Rank Fusion (RRF), matching Apache
         * Lucene's `TopDocs.rrf(topN, k, hits)`.
         *
         * Each hit at 1-based rank `r` contributes `1.0 / (k + r)` to the cumulative `Double` score
         * keyed by `(shardIndex, docId)`, then sorts descending by fused score (ties broken by
         * ascending `docId`, then ascending `shardIndex`) and truncates to [topN].
         */
        public fun rrf(topN: Int, k: Int, hits: List<TopDocs>): TopDocs {
            require(topN >= 1) { "topN must be >= 1, got $topN" }
            require(k >= 1) { "k must be >= 1, got $k" }
            var shardIndexSet: Boolean? = null
            for (topDocs in hits) {
                for (scoreDoc in topDocs.scoreDocs) {
                    val thisSet = scoreDoc.shardIndex != -1
                    if (shardIndexSet == null) {
                        shardIndexSet = thisSet
                    } else {
                        require(shardIndexSet == thisSet) {
                            "All hits must either have their ScoreDoc#shardIndex set, or unset (-1), not a mix of both."
                        }
                    }
                }
            }
            val rrfScore = HashMap<Pair<Int, Int>, Double>()
            var totalHitCount = 0
            for (topDoc in hits) {
                totalHitCount = maxOf(totalHitCount, topDoc.totalHits)
                for (i in topDoc.scoreDocs.indices) {
                    val scoreDoc = topDoc.scoreDocs[i]
                    val rank = i + 1
                    if (k > Int.MAX_VALUE - rank) {
                        throw ArithmeticException("integer overflow")
                    }
                    val contribution = 1.0 / (k + rank).toDouble()
                    val key = scoreDoc.shardIndex to scoreDoc.docId
                    rrfScore[key] = (rrfScore[key] ?: 0.0) + contribution
                }
            }
            val ranked = rrfScore.entries.sortedWith(
                compareByDescending<Map.Entry<Pair<Int, Int>, Double>> { it.value }
                    .thenBy { it.key.second }
                    .thenBy { it.key.first },
            )
            val resultSize = minOf(topN, ranked.size)
            val rrfScoreDocs = List(resultSize) { i ->
                val entry = ranked[i]
                ScoreDoc(
                    docId = entry.key.second,
                    score = entry.value.toFloat(),
                    shardIndex = entry.key.first,
                )
            }
            return TopDocs(
                totalHits = totalHitCount,
                scoreDocs = rrfScoreDocs,
                totalHitsRelation = TotalHitsRelation.GreaterThanOrEqualTo,
            )
        }

        /**
         * Merges per-shard [TopFieldDocs] into a single top-[topN] [TopFieldDocs] ordered by [sort],
         * matching Apache Lucene's `TopDocs.merge(sort, topN, shardHits)`.
         */
        public fun merge(sort: Sort, topN: Int, shardHits: List<TopFieldDocs>): TopFieldDocs =
            merge(sort = sort, start = 0, topN = topN, shardHits = shardHits, setShardIndex = false, tieBreaker = null)

        /**
         * Merges per-shard [TopFieldDocs] returning up to [topN] hits starting at zero-based offset
         * [start], ordered by [sort] and optional [tieBreaker] (and tagging [FieldDoc.shardIndex]
         * when [setShardIndex] is `true`), matching Apache Lucene's
         * `TopDocs.merge(sort, start, topN, shardHits)`.
         */
        public fun merge(
            sort: Sort,
            start: Int,
            topN: Int,
            shardHits: List<TopFieldDocs>,
            setShardIndex: Boolean = false,
            tieBreaker: Comparator<FieldDoc>? = null,
        ): TopFieldDocs {
            require(start >= 0) { "start must be non-negative: $start" }
            require(topN >= 0) { "topN must be non-negative: $topN" }
            var totalHits = 0
            var relation = TotalHitsRelation.EqualTo
            var shardIndexSet: Boolean? = null
            val all = ArrayList<Pair<FieldDoc, Int>>()
            for (shardIdx in shardHits.indices) {
                val shard = shardHits[shardIdx]
                totalHits += shard.totalHits
                if (shard.totalHitsRelation == TotalHitsRelation.GreaterThanOrEqualTo) {
                    relation = TotalHitsRelation.GreaterThanOrEqualTo
                }
                for (fd in shard.fieldDocs) {
                    require(fd.fields.size == sort.fields.size) {
                        "FieldDoc has ${fd.fields.size} sort values, expected ${sort.fields.size}"
                    }
                    if (!setShardIndex) {
                        val thisSet = fd.shardIndex != -1
                        if (shardIndexSet == null) {
                            shardIndexSet = thisSet
                        } else {
                            require(shardIndexSet == thisSet) { "Inconsistent order of shard indices" }
                        }
                    }
                    val effective = if (setShardIndex) fd.copy(shardIndex = shardIdx) else fd
                    all.add(effective to shardIdx)
                }
            }
            if (topN == 0 || all.isEmpty() || start >= all.size) {
                return TopFieldDocs(
                    totalHits = totalHits,
                    fieldDocs = emptyList(),
                    fields = sort.fields,
                    totalHitsRelation = relation,
                )
            }
            all.sortWith { a, b ->
                val cmp = compareFieldDocs(sort, a.first, b.first, tieBreaker)
                if (cmp != 0) cmp else a.second.compareTo(b.second)
            }
            val sliced = all.subList(start, minOf(all.size, start + topN)).map { it.first }
            return TopFieldDocs(
                totalHits = totalHits,
                fieldDocs = sliced,
                fields = sort.fields,
                totalHitsRelation = relation,
            )
        }
    }
}

/**
 * Sorted search result carrying populated [fieldDocs] and the [fields] criteria used to sort them,
 * matching Apache Lucene's `org.apache.lucene.search.TopFieldDocs`.
 */
public data class TopFieldDocs(
    public val totalHits: Int,
    public val fieldDocs: List<FieldDoc>,
    public val fields: List<SortField>,
    public val totalHitsRelation: TotalHitsRelation = TotalHitsRelation.EqualTo,
) {
    /** Projects this result onto [TopDocs] preserving [totalHits] and [totalHitsRelation]. */
    public fun toTopDocs(): TopDocs = TopDocs(
        totalHits = totalHits,
        scoreDocs = fieldDocs.map { it.toScoreDoc() },
        totalHitsRelation = totalHitsRelation,
    )
}

/**
 * An in-memory inverted index with positional postings and BM25 scoring (`k1 = 1.2`, `b = 0.75`).
 *
 * [positionIncrementGap] inserts extra position distance between consecutive values of a multi-valued field
 * within the same document. When it is `0`, the default, the analyzer's [Analyzer.getPositionIncrementGap] for
 * the field is used, as in Apache Lucene. This class is not thread-safe; callers must synchronize concurrent writes and searches.
 */
public class InMemoryIndex(
    private val analyzer: Analyzer = StandardAnalyzer,
    private val k1: Double = 1.2,
    private val b: Double = 0.75,
    private val positionIncrementGap: Int = 0,
) {
    init {
        require(positionIncrementGap >= 0) { "positionIncrementGap must be non-negative" }
    }

    /** The position gap between values of [field]: this index's own, or else the analyzer's. */
    private fun gapFor(field: String): Int =
        if (positionIncrementGap > 0) positionIncrementGap else analyzer.getPositionIncrementGap(field)

    private val storedDocs = mutableListOf<Document>()

    // field -> term -> docId -> sorted positions
    private val postings = mutableMapOf<String, MutableMap<String, MutableMap<Int, MutableList<Int>>>>()

    // field -> docId -> token count
    private val fieldLengths = mutableMapOf<String, MutableMap<Int, Int>>()

    // field -> sum of token counts across all documents containing the field
    private val fieldTotalTermFreq = mutableMapOf<String, Long>()

    private val longPoints = mutableMapOf<String, MutableMap<Int, MutableList<Long>>>()

    /** Point fields indexed as 4-byte `IntPointField` values; other entries of [longPoints] are 8-byte longs. */
    private val intPointFields = mutableSetOf<String>()
    private val latLonPoints = mutableMapOf<String, MutableMap<Int, MutableList<Int>>>()
    private val doublePoints = mutableMapOf<String, MutableMap<Int, MutableList<Double>>>()
    private val numericDocValues = mutableMapOf<String, MutableMap<Int, Long>>()
    private val sortedDocValues = mutableMapOf<String, MutableMap<Int, String>>()
    private val binaryDocValues = mutableMapOf<String, MutableMap<Int, ByteArray>>()
    private val packedPoints = mutableMapOf<String, MutableMap<Int, MutableList<ByteArray>>>()
    private val sortedNumericDocValues = mutableMapOf<String, MutableMap<Int, MutableList<Long>>>()
    private val sortedSetDocValues = mutableMapOf<String, MutableMap<Int, MutableList<String>>>()

    /** Number of indexed documents. */
    public val numDocs: Int get() = storedDocs.size

    /** Indexes [document] and returns its assigned 0-based document ID. */
    public fun addDocument(document: Document): Int {
        val docId = storedDocs.size
        val storedFields = document.fields.filter { it.stored }
        storedDocs.add(Document(storedFields))

        val lengthsByField = mutableMapOf<String, Int>()
        // Every token counts toward the field's total term frequency (and so the average length),
        // stacked ones included, while the per-document length below discounts overlaps, as in Lucene.
        val tokensByField = mutableMapOf<String, Int>()
        val nextPosByField = mutableMapOf<String, Int>()
        for (field in document.fields) {
            when (field) {
                is TextField -> {
                    val fieldPostings = postings.getOrPut(field.name) { mutableMapOf() }
                    val prevNext = nextPosByField[field.name]
                    val basePos = if (prevNext == null) 0 else prevNext + gapFor(field.name)
                    val tokens = analyzer.tokenize(field.name, field.value)
                    for (token in tokens) {
                        fieldPostings
                            .getOrPut(token.term) { mutableMapOf() }
                            .getOrPut(docId) { mutableListOf() }
                            .add(basePos + token.position)
                    }
                    if (tokens.isNotEmpty()) {
                        nextPosByField[field.name] = basePos + tokens.last().position + 1
                        // Like Lucene's BM25 with discountOverlaps, tokens stacked on the previous token's
                        // position (synonyms) do not lengthen the field.
                        var length = 0
                        var prevPos = -1
                        for (token in tokens) {
                            if (token.position != prevPos) length++
                            prevPos = token.position
                        }
                        lengthsByField[field.name] = (lengthsByField[field.name] ?: 0) + length
                        tokensByField[field.name] = (tokensByField[field.name] ?: 0) + tokens.size
                    }
                }
                is StringField -> {
                    val fieldPostings = postings.getOrPut(field.name) { mutableMapOf() }
                    val prevNext = nextPosByField[field.name]
                    val basePos = if (prevNext == null) 0 else prevNext + gapFor(field.name)
                    fieldPostings
                        .getOrPut(field.value) { mutableMapOf() }
                        .getOrPut(docId) { mutableListOf() }
                        .add(basePos)
                    nextPosByField[field.name] = basePos + 1
                    lengthsByField[field.name] = (lengthsByField[field.name] ?: 0) + 1
                    tokensByField[field.name] = (tokensByField[field.name] ?: 0) + 1
                }
                is StoredField -> Unit
                is IntPointField -> {
                    intPointFields.add(field.name)
                    longPoints.getOrPut(field.name) { mutableMapOf() }
                        .getOrPut(docId) { mutableListOf() }
                        .add(field.pointValue.toLong())
                }
                is LongPointField ->
                    longPoints.getOrPut(field.name) { mutableMapOf() }
                        .getOrPut(docId) { mutableListOf() }
                        .add(field.pointValue)
                is DoublePointField ->
                    doublePoints.getOrPut(field.name) { mutableMapOf() }
                        .getOrPut(docId) { mutableListOf() }
                        .add(field.pointValue)
                is LatLonPoint -> {
                    latLonPoints.getOrPut(field.name) { mutableMapOf() }
                        .getOrPut(docId) { mutableListOf() }
                        .apply {
                            add(GeoEncoding.encodeLatitude(field.latitude))
                            add(GeoEncoding.encodeLongitude(field.longitude))
                        }
                    packedPoints.getOrPut(field.name) { mutableMapOf() }.getOrPut(docId) { mutableListOf() }.add(field.packedValue)
                }
                is LatLonPointField ->
                    latLonPoints.getOrPut(field.name) { mutableMapOf() }
                        .getOrPut(docId) { mutableListOf() }
                        .apply {
                            add(GeoEncoding.encodeLatitude(field.latitude))
                            add(GeoEncoding.encodeLongitude(field.longitude))
                        }
                is LatLonDocValuesField ->
                    numericDocValues.getOrPut(field.name) { mutableMapOf() }[docId] = field.numericValue
                is NumericDocValuesField ->
                    numericDocValues.getOrPut(field.name) { mutableMapOf() }[docId] = field.numericValue
                is DoubleDocValuesField ->
                    numericDocValues.getOrPut(field.name) { mutableMapOf() }[docId] = field.doubleValue.toRawBits()
                is FloatDocValuesField ->
                    numericDocValues.getOrPut(field.name) { mutableMapOf() }[docId] = field.floatValue.toRawBits().toLong()
                is SortedDocValuesField ->
                    sortedDocValues.getOrPut(field.name) { mutableMapOf() }[docId] = field.stringValue
                is SortedSetDocValuesField ->
                    sortedSetDocValues.getOrPut(field.name) { mutableMapOf() }.getOrPut(docId) { mutableListOf() }.add(field.stringValue)
                is BinaryDocValuesField ->
                    binaryDocValues.getOrPut(field.name) { mutableMapOf() }[docId] = field.binaryValue
                is XYPointField -> {
                    latLonPoints.getOrPut(field.name) { mutableMapOf() }
                        .getOrPut(docId) { mutableListOf() }
                        .apply {
                            add(XYEncoding.encode(field.x))
                            add(XYEncoding.encode(field.y))
                        }
                    packedPoints.getOrPut(field.name) { mutableMapOf() }.getOrPut(docId) { mutableListOf() }.add(field.packedValue)
                }
                is PackedPointField ->
                    packedPoints.getOrPut(field.name) { mutableMapOf() }.getOrPut(docId) { mutableListOf() }.add(field.packedValue)
                is XYDocValuesField ->
                    sortedNumericDocValues.getOrPut(field.name) { mutableMapOf() }.getOrPut(docId) { mutableListOf() }.add(field.numericValue)
                is SortedNumericDocValuesField ->
                    sortedNumericDocValues.getOrPut(field.name) { mutableMapOf() }.getOrPut(docId) { mutableListOf() }.add(field.numericValue)
                is KnnFloatVectorField, is KnnByteVectorField -> Unit
            }
        }
        for ((fieldName, len) in lengthsByField) {
            fieldLengths.getOrPut(fieldName) { mutableMapOf() }[docId] = len
            fieldTotalTermFreq[fieldName] = (fieldTotalTermFreq[fieldName] ?: 0L) + (tokensByField[fieldName] ?: len)
        }
        return docId
    }

    /** Returns the stored fields of [docId]. */
    public fun document(docId: Int): Document = storedDocs[docId]

    /**
     * Exposes a point-in-time [IndexReader] snapshot over this index so [IndexSearcher] and
     * [com.oddlyclever.kucene.store.index.MultiReader] can query it uniformly alongside persistent
     * segments.
     */
    public fun asReader(): IndexReader = InMemoryIndexReader(
        storedDocsSnapshot = storedDocs.toList(),
        postingsSnapshot = postings.mapValues { (_, termMap) ->
            termMap.mapValues { (_, docMap) ->
                docMap.entries.sortedBy { it.key }.map { it.key to it.value.toIntArray() }
            }
        },
        fieldLengthsSnapshot = fieldLengths.mapValues { (_, m) -> m.toMap() },
        fieldTotalFreqSnapshot = fieldTotalTermFreq.toMap(),
        longPointsSnapshot = longPoints.mapValues { (_, m) -> m.mapValues { (_, v) -> v.toLongArray() } },
        intPointFieldsSnapshot = intPointFields.toSet(),
        doublePointsSnapshot = doublePoints.mapValues { (_, m) -> m.mapValues { (_, v) -> v.toDoubleArray() } },
        numericDocValuesSnapshot = numericDocValues.mapValues { (_, m) -> m.toMap() },
        sortedDocValuesSnapshot = sortedDocValues.mapValues { (_, m) -> m.toMap() },
        latLonPointsSnapshot = latLonPoints.mapValues { (_, m) -> m.mapValues { (_, v) -> v.toIntArray() } },
        packedPointsSnapshot = packedPoints.mapValues { (_, m) -> m.mapValues { (_, v) -> v.toList() } },
        sortedNumericSnapshot = sortedNumericDocValues.mapValues { (_, m) -> m.mapValues { (_, v) -> v.sorted().toLongArray() } },
        binaryDocValuesSnapshot = binaryDocValues.mapValues { (_, m) -> m.mapValues { (_, v) -> v.copyOf() } },
        sortedSetSnapshot = sortedSetDocValues.mapValues { (_, m) ->
            m.mapValues { (_, v) -> v.distinct().sortedWith(::compareStringsUtf8) }
        },
    )

    /** Searches the index for [query] and returns up to [topN] hits ranked by BM25 score. */
    public fun search(query: Query, topN: Int = 10): TopDocs {
        require(topN >= 0) { "topN must be non-negative" }
        return IndexSearcher(asReader(), k1, b).search(query, topN, totalHitsThreshold = Int.MAX_VALUE)
    }

    /** Searches the index for [query] and returns up to [topN] hits ordered by [sort]. */
    public fun search(query: Query, topN: Int = 10, sort: Sort): TopDocs {
        require(topN >= 0) { "topN must be non-negative" }
        return IndexSearcher(asReader(), k1, b).search(query, topN, sort)
    }

    /**
     * Searches the index for [query] and returns up to [topN] [FieldDoc] hits ordered by [sort]
     * with each hit's extracted sort field values populated.
     */
    public fun searchFieldDocs(query: Query, topN: Int = 10, sort: Sort): TopFieldDocs =
        IndexSearcher(asReader(), k1, b).searchFieldDocs(query, topN, sort)

    /** Counts the total number of live documents matching [query]. */
    public fun count(query: Query): Int =
        IndexSearcher(asReader(), k1, b).count(query)

    /** Searches the index for [query] and dispatches matches per leaf to [collector]. */
    public fun search(query: Query, collector: Collector): Unit =
        IndexSearcher(asReader(), k1, b).search(query, collector)

    /** Searches the index for [query] using [collectorManager]. */
    public fun <C : Collector, T> search(query: Query, collectorManager: CollectorManager<C, T>): T =
        IndexSearcher(asReader(), k1, b).search(query, collectorManager)

    /**
     * Explains how [docId] is scored against [query].
     */
    public fun explain(query: Query, docId: Int): Explanation =
        IndexSearcher(asReader(), k1, b).explain(query, docId)

}

internal fun exactPhraseFreq(posLists: List<List<Int>>, relOffsets: IntArray): Float {
    var count = 0
    for (startPos in posLists[0]) {
        var matched = true
        for (i in 1 until posLists.size) {
            if (posLists[i].binarySearch(startPos + relOffsets[i]) < 0) {
                matched = false
                break
            }
        }
        if (matched) count++
    }
    return count.toFloat()
}

private class PhrasePos(
    val term: String,
    val relOffset: Int,
    val positions: List<Int>,
    var index: Int = 0,
) {
    val docPos: Int get() = positions[index]
    val normPos: Int get() = positions[index] - relOffset
    fun hasNext(): Boolean = index + 1 < positions.size
    fun advance(): Boolean {
        if (!hasNext()) return false
        index++
        return true
    }
}

internal fun sloppyPhraseFreq(
    terms: List<String>,
    posLists: List<List<Int>>,
    relOffsets: IntArray,
    slop: Int,
): Float {
    val pps = Array(terms.size) { i ->
        if (posLists[i].isEmpty()) return 0.0f
        PhrasePos(terms[i], relOffsets[i], posLists[i])
    }
    val hasRepeats = terms.toSet().size < terms.size
    if (hasRepeats) {
        for (i in pps.indices) {
            for (j in 0 until i) {
                while (pps[i].term == pps[j].term && pps[i].docPos <= pps[j].docPos) {
                    if (!pps[i].advance()) return 0.0f
                }
            }
        }
    }

    var end = pps.maxOf { it.normPos }
    var totalFreq = 0.0f

    while (true) {
        var minIdx = 0
        for (i in 1 until pps.size) {
            if (pps[i].normPos < pps[minIdx].normPos ||
                (pps[i].normPos == pps[minIdx].normPos && pps[i].relOffset < pps[minIdx].relOffset)
            ) {
                minIdx = i
            }
        }
        val pp = pps[minIdx]
        var nextMin = Int.MAX_VALUE
        for (i in pps.indices) {
            if (i != minIdx && pps[i].normPos < nextMin) {
                nextMin = pps[i].normPos
            }
        }

        var matchLength = end - pp.normPos
        var exhausted = false
        while (true) {
            if (!pp.advance()) {
                exhausted = true
                break
            }
            if (hasRepeats && !resolvePhraseRepeats(pps, minIdx)) {
                exhausted = true
                break
            }
            if (hasRepeats) {
                for (p in pps) {
                    if (p.normPos > end) end = p.normPos
                }
            } else if (pp.normPos > end) {
                end = pp.normPos
            }
            if (pp.normPos > nextMin) {
                break
            }
            val candidateLen = end - pp.normPos
            if (candidateLen < matchLength) {
                matchLength = candidateLen
            }
        }

        if (matchLength <= slop) {
            totalFreq += 1.0f / (1.0f + matchLength)
        }
        if (exhausted) break
    }
    return totalFreq
}

private fun resolvePhraseRepeats(pps: Array<PhrasePos>, movedIdx: Int): Boolean {
    val moved = pps[movedIdx]
    var changed = true
    while (changed) {
        changed = false
        for (i in pps.indices) {
            if (i == movedIdx || pps[i].term != moved.term) continue
            if (pps[i].docPos == moved.docPos) {
                val toAdvance = if (moved.relOffset >= pps[i].relOffset) moved else pps[i]
                if (!toAdvance.advance()) return false
                changed = true
                break
            }
        }
    }
    return true
}

private class InMemoryIndexReader(
    storedDocsSnapshot: List<Document>,
    postingsSnapshot: Map<String, Map<String, List<Pair<Int, IntArray>>>>,
    fieldLengthsSnapshot: Map<String, Map<Int, Int>>,
    fieldTotalFreqSnapshot: Map<String, Long>,
    longPointsSnapshot: Map<String, Map<Int, LongArray>>,
    doublePointsSnapshot: Map<String, Map<Int, DoubleArray>>,
    numericDocValuesSnapshot: Map<String, Map<Int, Long>>,
    sortedDocValuesSnapshot: Map<String, Map<Int, String>>,
    latLonPointsSnapshot: Map<String, Map<Int, IntArray>> = emptyMap(),
    packedPointsSnapshot: Map<String, Map<Int, List<ByteArray>>> = emptyMap(),
    sortedNumericSnapshot: Map<String, Map<Int, LongArray>> = emptyMap(),
    binaryDocValuesSnapshot: Map<String, Map<Int, ByteArray>> = emptyMap(),
    sortedSetSnapshot: Map<String, Map<Int, List<String>>> = emptyMap(),
    intPointFieldsSnapshot: Set<String> = emptySet(),
) : IndexReader() {
    private val leaf = InMemoryLeafReader(
        storedDocsSnapshot,
        postingsSnapshot,
        fieldLengthsSnapshot,
        fieldTotalFreqSnapshot,
        longPointsSnapshot,
        doublePointsSnapshot,
        numericDocValuesSnapshot,
        sortedDocValuesSnapshot,
        latLonPointsSnapshot,
        packedPointsSnapshot,
        sortedNumericSnapshot,
        binaryDocValuesSnapshot,
        sortedSetSnapshot,
        intPointFieldsSnapshot,
    )
    private val contextList = listOf(LeafReaderContext(leaf, ord = 0, docBase = 0))

    override fun leaves(): List<LeafReaderContext> = contextList

    override fun close() {
        leaf.close()
    }
}

private class InMemoryLeafReader(
    private val storedDocsSnapshot: List<Document>,
    postingsSnapshot: Map<String, Map<String, List<Pair<Int, IntArray>>>>,
    private val fieldLengthsSnapshot: Map<String, Map<Int, Int>>,
    private val fieldTotalFreqSnapshot: Map<String, Long>,
    private val longPointsSnapshot: Map<String, Map<Int, LongArray>>,
    private val doublePointsSnapshot: Map<String, Map<Int, DoubleArray>>,
    private val numericDocValuesSnapshot: Map<String, Map<Int, Long>>,
    private val sortedDocValuesSnapshot: Map<String, Map<Int, String>>,
    private val latLonPointsSnapshot: Map<String, Map<Int, IntArray>> = emptyMap(),
    private val packedPointsSnapshot: Map<String, Map<Int, List<ByteArray>>> = emptyMap(),
    private val sortedNumericSnapshot: Map<String, Map<Int, LongArray>> = emptyMap(),
    private val binaryDocValuesSnapshot: Map<String, Map<Int, ByteArray>> = emptyMap(),
    private val sortedSetSnapshot: Map<String, Map<Int, List<String>>> = emptyMap(),
    private val intPointFieldsSnapshot: Set<String> = emptySet(),
) : LeafReader() {
    override val maxDoc: Int get() = storedDocsSnapshot.size
    override val numDocs: Int get() = storedDocsSnapshot.size
    override val liveDocs: Bits? get() = null

    override val fieldInfos: FieldInfos = FieldInfos(
        (postingsSnapshot.keys + numericDocValuesSnapshot.keys + sortedDocValuesSnapshot.keys + sortedNumericSnapshot.keys + binaryDocValuesSnapshot.keys + sortedSetSnapshot.keys).sorted().mapIndexed { idx, name ->
            FieldInfo(
                name = name,
                number = idx,
                indexOptions = if (name in postingsSnapshot) IndexOptions.DOCS_AND_FREQS_AND_POSITIONS else IndexOptions.NONE,
                omitNorms = false,
                docValuesType = when (name) {
                    in numericDocValuesSnapshot -> DocValuesType.NUMERIC
                    in sortedNumericSnapshot -> DocValuesType.SORTED_NUMERIC
                    in sortedDocValuesSnapshot -> DocValuesType.SORTED
                    in sortedSetSnapshot -> DocValuesType.SORTED_SET
                    in binaryDocValuesSnapshot -> DocValuesType.BINARY
                    else -> DocValuesType.NONE
                },
            )
        },
    )

    private val termsByField: Map<String, Terms> = postingsSnapshot.mapValues { (field, termMap) ->
        val entries = termMap.entries
            .sortedBy { it.key }
            .map { (term, docs) ->
                val ttf = docs.sumOf { it.second.size.toLong() }
                TermEntry(term, docs, ttf)
            }
        InMemoryTerms(
            entries = entries,
            docCountValue = fieldLengthsSnapshot[field]?.size ?: 0,
            sumTotalTermFreqValue = fieldTotalFreqSnapshot[field] ?: 0L,
            fieldLengths = fieldLengthsSnapshot[field],
        )
    }

    override fun terms(field: String): Terms? = termsByField[field]

    override fun norms(field: String): NumericDocValues? {
        val lengths = fieldLengthsSnapshot[field] ?: return null
        val sortedDocs = lengths.keys.sorted().toIntArray()
        return object : NumericDocValues() {
            private var idx = -1
            private var curDoc = -1

            override fun docID(): Int = curDoc

            override fun nextDoc(): Int {
                idx++
                curDoc = if (idx < sortedDocs.size) sortedDocs[idx] else NO_MORE_DOCS
                return curDoc
            }

            override fun advance(target: Int): Int {
                if (idx >= sortedDocs.size) return NO_MORE_DOCS
                var lo = (idx + 1).coerceAtLeast(0)
                var hi = sortedDocs.size - 1
                var found = sortedDocs.size
                while (lo <= hi) {
                    val mid = (lo + hi) ushr 1
                    if (sortedDocs[mid] >= target) {
                        found = mid
                        hi = mid - 1
                    } else {
                        lo = mid + 1
                    }
                }
                idx = found
                curDoc = if (idx < sortedDocs.size) sortedDocs[idx] else NO_MORE_DOCS
                return curDoc
            }

            override fun advanceExact(target: Int): Boolean {
                val d = if (curDoc < target) advance(target) else curDoc
                return d == target
            }

            override fun longValue(): Long = SmallFloat.intToByte4(lengths[curDoc] ?: 1).toLong()

            override fun cost(): Long = sortedDocs.size.toLong()
        }
    }

    override fun storedFields(): StoredFields = object : StoredFields {
        override fun document(docId: Int): StoredDocument {
            val doc = storedDocsSnapshot[docId]
            return StoredDocument(
                doc.fields.map { f -> StoredFieldEntry(f.name, StoredValue.Text(f.value)) },
            )
        }
    }

    override fun numericDocValues(field: String): NumericDocValues? {
        val values = numericDocValuesSnapshot[field] ?: return null
        val sortedDocs = values.keys.sorted().toIntArray()
        return object : NumericDocValues() {
            private var idx = -1
            private var curDoc = -1

            override fun docID(): Int = curDoc

            override fun nextDoc(): Int {
                idx++
                curDoc = if (idx < sortedDocs.size) sortedDocs[idx] else NO_MORE_DOCS
                return curDoc
            }

            override fun advance(target: Int): Int {
                if (idx >= sortedDocs.size) return NO_MORE_DOCS
                idx = lowerBoundInt(sortedDocs, (idx + 1).coerceAtLeast(0), target)
                curDoc = if (idx < sortedDocs.size) sortedDocs[idx] else NO_MORE_DOCS
                return curDoc
            }

            override fun advanceExact(target: Int): Boolean {
                val d = if (curDoc < target) advance(target) else curDoc
                return d == target
            }

            override fun longValue(): Long = values.getValue(curDoc)

            override fun cost(): Long = sortedDocs.size.toLong()
        }
    }

    override fun sortedDocValues(field: String): SortedDocValues? {
        val values = sortedDocValuesSnapshot[field] ?: return null
        val sortedDocs = values.keys.sorted().toIntArray()
        return object : SortedDocValues() {
            private var idx = -1
            private var curDoc = -1

            override fun docID(): Int = curDoc

            override fun nextDoc(): Int {
                idx++
                curDoc = if (idx < sortedDocs.size) sortedDocs[idx] else NO_MORE_DOCS
                return curDoc
            }

            override fun advance(target: Int): Int {
                if (idx >= sortedDocs.size) return NO_MORE_DOCS
                idx = lowerBoundInt(sortedDocs, (idx + 1).coerceAtLeast(0), target)
                curDoc = if (idx < sortedDocs.size) sortedDocs[idx] else NO_MORE_DOCS
                return curDoc
            }

            override fun advanceExact(target: Int): Boolean {
                val d = if (curDoc < target) advance(target) else curDoc
                return d == target
            }

            override fun stringValue(): String = values.getValue(curDoc)

            override fun cost(): Long = sortedDocs.size.toLong()
        }
    }

    override fun binaryDocValues(field: String): BinaryDocValues? {
        val values = binaryDocValuesSnapshot[field] ?: return null
        val sortedDocs = values.keys.sorted().toIntArray()
        return object : BinaryDocValues() {
            private var idx = -1
            private var curDoc = -1

            override fun docID(): Int = curDoc

            override fun nextDoc(): Int {
                idx++
                curDoc = if (idx < sortedDocs.size) sortedDocs[idx] else NO_MORE_DOCS
                return curDoc
            }

            override fun advance(target: Int): Int {
                if (idx >= sortedDocs.size) return NO_MORE_DOCS
                idx = lowerBoundInt(sortedDocs, (idx + 1).coerceAtLeast(0), target)
                curDoc = if (idx < sortedDocs.size) sortedDocs[idx] else NO_MORE_DOCS
                return curDoc
            }

            override fun advanceExact(target: Int): Boolean {
                val pos = lowerBoundInt(sortedDocs, 0, target)
                return if (pos < sortedDocs.size && sortedDocs[pos] == target) {
                    idx = pos
                    curDoc = target
                    true
                } else {
                    curDoc = target
                    false
                }
            }

            override fun binaryValue(): ByteArray = values.getValue(curDoc)

            override fun cost(): Long = sortedDocs.size.toLong()
        }
    }

    override fun longPointRange(field: String, minValue: Long, maxValue: Long): DocIdSetIterator? {
        val fieldDocs = longPointsSnapshot[field] ?: return null
        if (minValue > maxValue) return IntArrayDocIdSetIterator(IntArray(0))
        val hits = fieldDocs.entries
            .filter { (_, arr) -> arr.any { it in minValue..maxValue } }
            .map { it.key }
            .sorted()
            .toIntArray()
        return IntArrayDocIdSetIterator(hits)
    }

    override fun latLonPoints(field: String, boxes: List<IntArray>, accept: (lat: Int, lon: Int) -> Boolean): DocIdSetIterator? {
        val fieldDocs = latLonPointsSnapshot[field] ?: return null
        val hits = fieldDocs.entries
            .filter { (_, c) -> (c.indices step 2).any { i -> accept(c[i], c[i + 1]) } }
            .map { it.key }
            .sorted()
            .toIntArray()
        return IntArrayDocIdSetIterator(hits)
    }

    /** Visits the lat/lon points of [field], packed as Lucene's `LatLonPoint` packs them (sortable encoded latitude, then longitude). */
    override fun sortedNumericDocValues(field: String): SortedNumericDocValues? {
        val values = sortedNumericSnapshot[field] ?: return null
        val sortedDocs = values.keys.sorted().toIntArray()
        return object : SortedNumericDocValues() {
            private var idx = -1
            private var curDoc = -1

            override fun docID(): Int = curDoc

            override fun nextDoc(): Int {
                idx++
                curDoc = if (idx < sortedDocs.size) sortedDocs[idx] else NO_MORE_DOCS
                return curDoc
            }

            override fun advance(target: Int): Int {
                if (idx >= sortedDocs.size) return NO_MORE_DOCS
                idx = lowerBoundInt(sortedDocs, (idx + 1).coerceAtLeast(0), target)
                curDoc = if (idx < sortedDocs.size) sortedDocs[idx] else NO_MORE_DOCS
                return curDoc
            }

            override fun advanceExact(target: Int): Boolean {
                val i = lowerBoundInt(sortedDocs, 0, target)
                idx = i
                curDoc = target
                return i < sortedDocs.size && sortedDocs[i] == target
            }

            override fun longValues(): LongArray = values.getValue(curDoc).copyOf()

            override fun cost(): Long = sortedDocs.size.toLong()
        }
    }

    override fun sortedSetDocValues(field: String): SortedSetDocValues? {
        val values = sortedSetSnapshot[field] ?: return null
        val sortedDocs = values.keys.sorted().toIntArray()
        return object : SortedSetDocValues() {
            private var idx = -1
            private var curDoc = -1

            override fun docID(): Int = curDoc

            override fun nextDoc(): Int {
                idx++
                curDoc = if (idx < sortedDocs.size) sortedDocs[idx] else NO_MORE_DOCS
                return curDoc
            }

            override fun advance(target: Int): Int {
                if (idx >= sortedDocs.size) return NO_MORE_DOCS
                idx = lowerBoundInt(sortedDocs, (idx + 1).coerceAtLeast(0), target)
                curDoc = if (idx < sortedDocs.size) sortedDocs[idx] else NO_MORE_DOCS
                return curDoc
            }

            override fun advanceExact(target: Int): Boolean {
                val i = lowerBoundInt(sortedDocs, 0, target)
                idx = i
                curDoc = target
                return i < sortedDocs.size && sortedDocs[i] == target
            }

            override fun stringValues(): List<String> = values.getValue(curDoc)

            override fun cost(): Long = sortedDocs.size.toLong()
        }
    }

    /**
     * Visits the points of [field]: [PackedPointField] values as given, or lat/lon points packed as Lucene's
     * `LatLonPoint` packs them (sortable encoded latitude, then longitude).
     */
    override fun visitPoints(field: String, visit: (docId: Int, packedValue: ByteArray) -> Unit): Boolean {
        packedPointsSnapshot[field]?.let { docs ->
            for (doc in docs.keys.sorted()) for (p in docs.getValue(doc)) visit(doc, p.copyOf())
            return true
        }
        // One-dimensional int, long and double points in Lucene's sortable big-endian encoding.
        longPointsSnapshot[field]?.let { docs ->
            val width = if (field in intPointFieldsSnapshot) 4 else 8
            for (doc in docs.keys.sorted()) {
                for (v in docs.getValue(doc)) {
                    val bytes = ByteArray(width)
                    if (width == 4) {
                        val u = v.toInt() xor Int.MIN_VALUE
                        for (i in 0 until 4) bytes[i] = (u ushr (24 - 8 * i)).toByte()
                    } else {
                        val u = v xor Long.MIN_VALUE
                        for (i in 0 until 8) bytes[i] = (u ushr (56 - 8 * i)).toByte()
                    }
                    visit(doc, bytes)
                }
            }
            return true
        }
        doublePointsSnapshot[field]?.let { docs ->
            for (doc in docs.keys.sorted()) {
                for (v in docs.getValue(doc)) {
                    val u = doubleToSortableLong(v) xor Long.MIN_VALUE
                    visit(doc, ByteArray(8) { i -> (u ushr (56 - 8 * i)).toByte() })
                }
            }
            return true
        }
        val fieldDocs = latLonPointsSnapshot[field] ?: return false
        fun put(out: ByteArray, o: Int, v: Int) {
            val u = v xor Int.MIN_VALUE
            for (i in 0 until 4) out[o + i] = (u ushr (24 - 8 * i)).toByte()
        }
        for (doc in fieldDocs.keys.sorted()) {
            val c = fieldDocs.getValue(doc)
            for (i in c.indices step 2) visit(doc, ByteArray(8).also { put(it, 0, c[i]); put(it, 4, c[i + 1]) })
        }
        return true
    }

    override fun doublePointRange(field: String, minValue: Double, maxValue: Double): DocIdSetIterator? {
        val fieldDocs = doublePointsSnapshot[field] ?: return null
        if (minValue.isNaN() || maxValue.isNaN() || minValue.compareTo(maxValue) > 0) {
            return IntArrayDocIdSetIterator(IntArray(0))
        }
        val hits = fieldDocs.entries
            .filter { (_, arr) -> arr.any { !it.isNaN() && it.compareTo(minValue) >= 0 && it.compareTo(maxValue) <= 0 } }
            .map { it.key }
            .sorted()
            .toIntArray()
        return IntArrayDocIdSetIterator(hits)
    }

    override fun close() = Unit

    private class TermEntry(
        val term: String,
        val docs: List<Pair<Int, IntArray>>,
        val totalTermFreq: Long,
    )

    private class InMemoryTerms(
        private val entries: List<TermEntry>,
        private val docCountValue: Int,
        private val sumTotalTermFreqValue: Long,
        private val fieldLengths: Map<Int, Int>?,
    ) : Terms() {
        override fun size(): Long = entries.size.toLong()
        override fun docCount(): Int = docCountValue
        override fun sumTotalTermFreq(): Long = sumTotalTermFreqValue
        override fun iterator(): TermsEnum = InMemoryTermsEnum(entries, fieldLengths)
        override fun hasFreqs(): Boolean = true
        override fun hasPositions(): Boolean = true
        override fun hasOffsets(): Boolean = false
        override fun hasPayloads(): Boolean = false
    }

    private class InMemoryTermsEnum(
        private val entries: List<TermEntry>,
        private val fieldLengths: Map<Int, Int>?,
    ) : TermsEnum() {
        private var pos = -1

        override fun next(): String? {
            pos++
            return if (pos < entries.size) entries[pos].term else null
        }

        override fun seekCeil(term: String): SeekStatus {
            var lo = 0
            var hi = entries.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = entries[mid].term.compareTo(term)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> {
                        pos = mid
                        return SeekStatus.FOUND
                    }
                }
            }
            pos = lo
            return if (pos < entries.size) SeekStatus.NOT_FOUND else SeekStatus.END
        }

        override fun term(): String = entries[pos].term
        override fun docFreq(): Int = entries[pos].docs.size
        override fun totalTermFreq(): Long = entries[pos].totalTermFreq
        override fun postings(flags: Int): PostingsEnum = InMemoryPostingsEnum(entries[pos].docs)
        override fun impacts(flags: Int): ImpactsEnum = InMemoryImpactsEnum(entries[pos].docs, fieldLengths)
    }

    private class InMemoryImpactsEnum(
        private val docs: List<Pair<Int, IntArray>>,
        fieldLengths: Map<Int, Int>?,
    ) : ImpactsEnum() {
        private var docIdx = -1
        private var curDoc = -1
        private var posIdx = 0
        private var blockIdx = 0
        private val blocks: List<BlockImpacts> = buildBlocks(docs, fieldLengths)

        override fun docID(): Int = curDoc

        override fun nextDoc(): Int {
            docIdx++
            posIdx = 0
            curDoc = if (docIdx < docs.size) docs[docIdx].first else NO_MORE_DOCS
            return curDoc
        }

        override fun advance(target: Int): Int {
            if (docIdx >= docs.size) return NO_MORE_DOCS
            if (docIdx >= 0 && curDoc >= target) return curDoc
            var lo = (docIdx + 1).coerceAtLeast(0)
            var hi = docs.size - 1
            var found = docs.size
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (docs[mid].first >= target) {
                    found = mid
                    hi = mid - 1
                } else {
                    lo = mid + 1
                }
            }
            docIdx = found
            posIdx = 0
            curDoc = if (docIdx < docs.size) docs[docIdx].first else NO_MORE_DOCS
            return curDoc
        }

        override fun advanceShallow(target: Int): Int {
            if (blockIdx >= blocks.size) return NO_MORE_DOCS
            if (blocks[blockIdx].docIdUpTo < target) {
                var lo = blockIdx + 1
                var hi = blocks.size - 1
                var found = blocks.size
                while (lo <= hi) {
                    val mid = (lo + hi) ushr 1
                    if (blocks[mid].docIdUpTo >= target) {
                        found = mid
                        hi = mid - 1
                    } else {
                        lo = mid + 1
                    }
                }
                blockIdx = found
            }
            return if (blockIdx < blocks.size) blocks[blockIdx].docIdUpTo else NO_MORE_DOCS
        }

        override fun blockImpacts(): List<Impact> =
            if (blockIdx < blocks.size) blocks[blockIdx].impacts else emptyList()

        override fun freq(): Int = docs[docIdx].second.size

        override fun nextPosition(): Int {
            val positions = docs[docIdx].second
            return if (posIdx < positions.size) positions[posIdx++] else -1
        }

        override fun startOffset(): Int = -1
        override fun endOffset(): Int = -1
        override fun cost(): Long = docs.size.toLong()

        companion object {
            private const val BLOCK_SIZE = 128

            private fun buildBlocks(
                docs: List<Pair<Int, IntArray>>,
                fieldLengths: Map<Int, Int>?,
            ): List<BlockImpacts> {
                if (docs.isEmpty()) return emptyList()
                val numBlocks = (docs.size + BLOCK_SIZE - 1) / BLOCK_SIZE
                val result = ArrayList<BlockImpacts>(numBlocks)
                val maxFreqByNorm = IntArray(256)
                var start = 0
                while (start < docs.size) {
                    val end = minOf(start + BLOCK_SIZE, docs.size)
                    maxFreqByNorm.fill(0)
                    for (i in start until end) {
                        val (docId, positions) = docs[i]
                        val freq = positions.size.coerceAtLeast(1)
                        val normByte = SmallFloat.intToByte4(fieldLengths?.get(docId) ?: 1)
                        val uNorm = normByte.toInt() and 0xFF
                        if (freq > maxFreqByNorm[uNorm]) {
                            maxFreqByNorm[uNorm] = freq
                        }
                    }
                    val impacts = ArrayList<Impact>()
                    var bestFreq = 0
                    for (uNorm in 0 until 256) {
                        val f = maxFreqByNorm[uNorm]
                        if (f > bestFreq) {
                            bestFreq = f
                            impacts.add(Impact(bestFreq, uNorm.toByte().toLong()))
                        }
                    }
                    result.add(BlockImpacts(docs[end - 1].first, impacts))
                    start = end
                }
                return result
            }
        }
    }

    private class InMemoryPostingsEnum(
        private val docs: List<Pair<Int, IntArray>>,
    ) : PostingsEnum() {
        private var docIdx = -1
        private var curDoc = -1
        private var posIdx = 0

        override fun docID(): Int = curDoc

        override fun nextDoc(): Int {
            docIdx++
            posIdx = 0
            curDoc = if (docIdx < docs.size) docs[docIdx].first else NO_MORE_DOCS
            return curDoc
        }

        override fun advance(target: Int): Int {
            var lo = (docIdx + 1).coerceAtLeast(0)
            var hi = docs.size - 1
            var found = docs.size
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (docs[mid].first >= target) {
                    found = mid
                    hi = mid - 1
                } else {
                    lo = mid + 1
                }
            }
            docIdx = found
            posIdx = 0
            curDoc = if (docIdx < docs.size) docs[docIdx].first else NO_MORE_DOCS
            return curDoc
        }

        override fun freq(): Int = docs[docIdx].second.size

        override fun nextPosition(): Int {
            val positions = docs[docIdx].second
            return if (posIdx < positions.size) positions[posIdx++] else -1
        }

        override fun startOffset(): Int = -1
        override fun endOffset(): Int = -1
        override fun cost(): Long = docs.size.toLong()
    }
}
