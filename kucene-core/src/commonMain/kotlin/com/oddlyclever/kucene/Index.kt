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
 * [positionIncrementGap] (default `0`, matching Apache Lucene's `Analyzer.getPositionIncrementGap`)
 * inserts extra position distance between consecutive values of a multi-valued field within the same
 * document. This class is not thread-safe; callers must synchronize concurrent writes and searches.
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

    private val storedDocs = mutableListOf<Document>()

    // field -> term -> docId -> sorted positions
    private val postings = mutableMapOf<String, MutableMap<String, MutableMap<Int, MutableList<Int>>>>()

    // field -> docId -> token count
    private val fieldLengths = mutableMapOf<String, MutableMap<Int, Int>>()

    // field -> sum of token counts across all documents containing the field
    private val fieldTotalTermFreq = mutableMapOf<String, Long>()

    private val longPoints = mutableMapOf<String, MutableMap<Int, MutableList<Long>>>()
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
                    val basePos = if (prevNext == null) 0 else prevNext + positionIncrementGap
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
                    val basePos = if (prevNext == null) 0 else prevNext + positionIncrementGap
                    fieldPostings
                        .getOrPut(field.value) { mutableMapOf() }
                        .getOrPut(docId) { mutableListOf() }
                        .add(basePos)
                    nextPosByField[field.name] = basePos + 1
                    lengthsByField[field.name] = (lengthsByField[field.name] ?: 0) + 1
                    tokensByField[field.name] = (tokensByField[field.name] ?: 0) + 1
                }
                is StoredField -> Unit
                is IntPointField ->
                    longPoints.getOrPut(field.name) { mutableMapOf() }
                        .getOrPut(docId) { mutableListOf() }
                        .add(field.pointValue.toLong())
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
        val scores = scoreQuery(query)
        val ranked = scores.entries
            .sortedWith(compareByDescending<Map.Entry<Int, Double>> { it.value }.thenBy { it.key })
            .take(topN)
            .map { ScoreDoc(it.key, it.value.toFloat()) }
        return TopDocs(totalHits = scores.size, scoreDocs = ranked)
    }

    /** Searches the index for [query] and returns up to [topN] hits ordered by [sort]. */
    public fun search(query: Query, topN: Int = 10, sort: Sort): TopDocs {
        require(topN >= 0) { "topN must be non-negative" }
        if (sort.fields.any { val base = it.unwrapPruning(); it is NonPruningSortField || base is SortField.Values || base is SortField.SortedNumeric || base is SortField.SortedSet || base is SortField.DocValuesKey || base is SortField.ToParentBlockJoin || base is SortField.Custom }) return IndexSearcher(asReader(), k1, b).search(query, topN, sort)
        return sortTopDocs(
            scores = scoreQuery(query),
            topN = topN,
            sort = sort,
            numericLookup = { field, docId -> numericDocValues[field]?.get(docId) },
            stringLookup = { field, docId -> sortedDocValues[field]?.get(docId) },
            binaryLookup = { field, docId -> binaryDocValues[field]?.get(docId) },
        )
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

    private fun scoreQuery(query: Query): Map<Int, Double> = when (query) {
        is MatchAllDocsQuery -> (0 until numDocs).associateWith { 1.0 }
        is MatchNoDocsQuery -> emptyMap()
        is TermQuery -> scoreTerm(query.field, query.term)
        is PrefixQuery -> scorePrefix(query.field, query.prefix)
        is WildcardQuery -> scoreWildcard(query.field, query.pattern)
        is TermRangeQuery -> scoreTermRange(query)
        is PhraseQuery -> scorePhrase(query)
        is MultiPhraseQuery -> scoreMultiPhrase(query)
        is BoostQuery -> scoreBoost(query)
        is ConstantScoreQuery -> scoreQuery(query.query).keys.associateWith { 1.0 }
        is BooleanQuery -> scoreBoolean(query)
        is FuzzyQuery -> scoreFuzzy(query)
        is DisjunctionMaxQuery -> disjunctionMaxScores(query.disjuncts.map { scoreQuery(it) }, query.tieBreakerMultiplier)
        is LongRangeQuery -> scoreLongRange(query)
        is DoubleRangeQuery -> scoreDoubleRange(query)
        is LatLonQuery -> scoreLatLon(query)
        // The in-memory index stores no vectors; search vectors through IndexSearcher over a store reader.
        is KnnFloatVectorQuery, is KnnByteVectorQuery, is KnnFloat16VectorQuery,
        is DiversifyingChildrenFloatKnnVectorQuery, is DiversifyingChildrenByteKnnVectorQuery, is DiversifyingChildrenFloat16KnnVectorQuery,
        is FloatVectorSimilarityQuery, is ByteVectorSimilarityQuery, is Float16VectorSimilarityQuery,
        is SeededKnnVectorQuery, is PatienceKnnVectorQuery -> emptyMap()
        // The in-memory index stores no cartesian points or shapes; search them through IndexSearcher over a store reader.
        is XYPointQuery, is LatLonShapeQuery, is XYShapeQuery -> emptyMap()
        // Joins, functions, and packed range fields delegate to IndexSearcher over the store reader view.
        is JoinQuery, is ToParentBlockJoinQuery, is ToChildBlockJoinQuery, is FunctionQuery, is FunctionScoreQuery, is FunctionMatchQuery, is FunctionRangeQuery, is IntervalQuery, is CombinedFieldQuery,
        is TermInSetQuery, is FieldExistsQuery, is DocValuesRangeQuery, is SortedDocValuesRangeQuery, is FeatureQuery, is RangeFieldQuery,
        is CommonTermsQuery, is CoveringQuery, is LongMultiRangeQuery, is DoubleMultiRangeQuery, is PhraseWildcardQuery,
        is NumericDocValuesMultiRangeQuery, is SortedDocValuesMultiRangeQuery,
        is SortedNumericDocValuesMultiRangeQuery, is SortedSetDocValuesMultiRangeQuery,
        is MultiRangeQuery, is TermAutomatonQuery,
        is SynonymQuery, is BlendedTermQuery, is LongDistanceFeatureQuery, is LatLonPointDistanceFeatureQuery,
        is LatLonDocValuesQuery, is IndexOrDocValuesQuery, is XYDocValuesQuery, is XYDocValuesPointInGeometryQuery, is MultiTermScoringQuery,
        is RescoreTopNQuery, is BayesianScoreQuery, is LogOddsFusionQuery,
        is IndriAndQuery, is DocAndScoreQuery, is IndexSortSortedNumericDocValuesRangeQuery,
        is MoreLikeThisQuery, is FuzzyLikeThisQuery, is SortedNumericDocValuesSetQuery, is SortedDocValuesSetQuery,
        is BinaryRangeFieldRangeQuery,
        is LatLonShapeDocValuesQuery,
        is XYShapeDocValuesQuery -> IndexSearcher(asReader(), k1, b).matchingScores(query)
        is NGramPhraseQuery -> scoreQuery(query.rewrite())
        is PointInSetQuery -> scorePointInSet(query)
        // The in-memory index keeps lat/lon points only; other point fields are not packed for a predicate.
        is PointPredicateQuery, is NumericJoinQuery, is TermsIncludingScoreQuery, is PointInSetIncludingScoreQuery, is ParentChildrenBlockJoinQuery, is ParentsChildrenBlockJoinQuery -> IndexSearcher(asReader(), k1, b).matchingScores(query)
        is NamedQuery -> scoreQuery(query.query)
        is HumanReadableQuery -> scoreQuery(query.wrappedQuery)
        is DrillDownQuery -> scoreQuery(query.toQuery())
        is RegexpQuery -> scoreRegexp(query)
        is AutomatonQuery -> scoreAutomaton(query)
        // A span query reading another field through FieldMaskingSpanQuery needs per-field positions, and payload queries need the reader's payloads.
        is SpanQuery -> if (query is FieldMaskingSpanQuery || spanCrossesFields(query) || spanNeedsPayloads(query)) IndexSearcher(asReader(), k1, b).matchingScores(query) else scoreSpan(query)
        else -> IndexSearcher(asReader(), k1, b).matchingScores(query)
    }

    /** Point sets against packed points and 1D long/double point fields. */
    private fun scorePointInSet(query: PointInSetQuery): Map<Int, Double> {
        val result = HashMap<Int, Double>()
        packedPoints[query.field]?.forEach { (doc, values) -> if (values.any { query.contains(it) }) result[doc] = 1.0 }
        val dims = query.packedPoints.firstOrNull()?.size?.div(query.bytesPerDim) ?: return result
        if (dims != 1 || (query.bytesPerDim != 4 && query.bytesPerDim != 8)) return result
        val longs = HashSet<Long>()
        val doubles = HashSet<Double>()
        for (p in query.packedPoints) {
            var u = 0L
            for (b in p) u = (u shl 8) or (b.toLong() and 0xFF)
            if (query.bytesPerDim == 4) {
                longs.add((u.toInt() xor Int.MIN_VALUE).toLong())
            } else {
                val v = u xor Long.MIN_VALUE
                longs.add(v)
                doubles.add(Double.fromBits(v xor ((v shr 63) and 0x7fffffffffffffffL)))
            }
        }
        longPoints[query.field]?.forEach { (doc, values) -> if (values.any { it in longs }) result[doc] = 1.0 }
        if (query.bytesPerDim == 8) doublePoints[query.field]?.forEach { (doc, values) -> if (values.any { it in doubles }) result[doc] = 1.0 }
        return result
    }

    private fun scoreTerm(field: String, term: String): Map<Int, Double> {
        val docPostings = postings[field]?.get(term) ?: return emptyMap()
        val idf = termIdf(field, docPostings.size)
        return bm25ForFrequencies(field, idf, docPostings.mapValues { it.value.size.toFloat() })
    }

    private fun scorePrefix(field: String, prefix: String): Map<Int, Double> {
        val fieldPostings = postings[field] ?: return emptyMap()
        val matched = mutableMapOf<Int, Double>()
        for ((term, docPostings) in fieldPostings) {
            if (term.startsWith(prefix)) {
                for (docId in docPostings.keys) {
                    matched[docId] = 1.0
                }
            }
        }
        return matched
    }

    private fun scoreWildcard(field: String, pattern: String): Map<Int, Double> {
        val fieldPostings = postings[field] ?: return emptyMap()
        val matched = mutableMapOf<Int, Double>()
        for ((term, docPostings) in fieldPostings) {
            if (matchesWildcardPattern(term, pattern)) {
                for (docId in docPostings.keys) {
                    matched[docId] = 1.0
                }
            }
        }
        return matched
    }

    private fun scoreTermRange(query: TermRangeQuery): Map<Int, Double> {
        val fieldPostings = postings[query.field] ?: return emptyMap()
        val matched = mutableMapOf<Int, Double>()
        for ((term, docPostings) in fieldPostings) {
            if (matchesTermRange(term, query.lowerTerm, query.upperTerm, query.includeLower, query.includeUpper)) {
                for (docId in docPostings.keys) {
                    matched[docId] = 1.0
                }
            }
        }
        return matched
    }

    private fun scoreBoost(query: BoostQuery): Map<Int, Double> {
        val inner = scoreQuery(query.query)
        if (inner.isEmpty()) return emptyMap()
        val boost = query.boost.toDouble()
        return inner.mapValues { (_, score) -> score * boost }
    }

    private fun scorePhrase(query: PhraseQuery): Map<Int, Double> {
        if (query.terms.isEmpty()) return emptyMap()
        if (query.terms.size == 1) return scoreTerm(query.field, query.terms[0])
        val fieldPostings = postings[query.field] ?: return emptyMap()
        val termMaps = query.terms.map { fieldPostings[it] ?: return emptyMap() }
        val candidates = termMaps[0].keys.filter { docId -> termMaps.all { docId in it } }
        val baseQueryPos = query.positions[0]
        val relOffsets = IntArray(query.positions.size) { query.positions[it] - baseQueryPos }
        val freqs = mutableMapOf<Int, Float>()
        for (docId in candidates) {
            val posLists = termMaps.map { it.getValue(docId) }
            val freq = if (query.slop == 0) {
                exactPhraseFreq(posLists, relOffsets)
            } else {
                sloppyPhraseFreq(query.terms, posLists, relOffsets, query.slop)
            }
            if (freq > 0.0f) freqs[docId] = freq
        }
        if (freqs.isEmpty()) return emptyMap()
        val phraseIdf = termMaps.sumOf { termIdf(query.field, it.size).toDouble() }.toFloat()
        return bm25ForFrequencies(query.field, phraseIdf, freqs)
    }

    private fun scoreMultiPhrase(query: MultiPhraseQuery): Map<Int, Double> {
        if (query.termArrays.isEmpty() || query.termArrays.any { it.isEmpty() }) return emptyMap()
        if (query.termArrays.size == 1) {
            return scoreQuery(BooleanQuery(query.termArrays[0].map { BooleanClause(TermQuery(query.field, it), Occur.Should) }))
        }
        val fieldPostings = postings[query.field] ?: return emptyMap()
        val slotTermMaps = query.termArrays.map { slot ->
            val maps = slot.mapNotNull { t -> fieldPostings[t] }
            if (maps.isEmpty()) return emptyMap()
            maps
        }
        val slotDocSets = slotTermMaps.map { maps ->
            HashSet<Int>().apply { for (m in maps) addAll(m.keys) }
        }
        val candidates = slotDocSets[0].filter { docId -> (1 until slotDocSets.size).all { docId in slotDocSets[it] } }
        if (candidates.isEmpty()) return emptyMap()

        val baseQueryPos = query.positions[0]
        val relOffsets = IntArray(query.positions.size) { query.positions[it] - baseQueryPos }
        val slotKeys = multiPhraseSlotKeys(query.termArrays)
        val freqs = mutableMapOf<Int, Float>()
        for (docId in candidates) {
            val posLists = slotTermMaps.map { maps ->
                val merged = ArrayList<Int>()
                for (m in maps) m[docId]?.let { merged.addAll(it) }
                if (maps.size > 1 && merged.size > 1) merged.sort()
                merged
            }
            val freq = if (query.slop == 0) {
                exactPhraseFreq(posLists, relOffsets)
            } else {
                sloppyPhraseFreq(slotKeys, posLists, relOffsets, query.slop)
            }
            if (freq > 0.0f) freqs[docId] = freq
        }
        if (freqs.isEmpty()) return emptyMap()
        val phraseIdf = query.termArrays.sumOf { slot ->
            slot.sumOf { t -> fieldPostings[t]?.let { termIdf(query.field, it.size).toDouble() } ?: 0.0 }
        }.toFloat()
        return bm25ForFrequencies(query.field, phraseIdf, freqs)
    }

    private fun scoreFuzzy(query: FuzzyQuery): Map<Int, Double> {
        if (query.maxEdits == 0) return scoreTerm(query.field, query.term)
        val fieldPostings = postings[query.field] ?: return emptyMap()
        val topTerms = selectTopFuzzyTerms(
            candidates = fieldPostings.entries.asSequence().map { (term, docs) -> term to docs.size },
            query = query,
        )
        if (topTerms.isEmpty()) return emptyMap()
        val maxDf = topTerms.maxOf { it.docFreq }
        val blendedIdf = termIdf(query.field, maxDf)
        val disjunctScores = topTerms.map { cand ->
            val docPostings = fieldPostings.getValue(cand.term)
            val freqs = docPostings.mapValues { (_, pos) -> pos.size.toFloat() }
            bm25ForFrequencies(query.field, blendedIdf * cand.boost, freqs)
        }
        return sumScoreMaps(disjunctScores)
    }

    private fun scoreLongRange(query: LongRangeQuery): Map<Int, Double> {
        if (query.minValue > query.maxValue) return emptyMap()
        val fieldDocs = longPoints[query.field] ?: return emptyMap()
        val hits = mutableMapOf<Int, Double>()
        for ((docId, values) in fieldDocs) {
            if (values.any { it in query.minValue..query.maxValue }) {
                hits[docId] = 1.0
            }
        }
        return hits
    }

    private fun scoreLatLon(query: LatLonQuery): Map<Int, Double> {
        val fieldDocs = latLonPoints[query.field] ?: return emptyMap()
        val test = query.matcher().test
        val hits = mutableMapOf<Int, Double>()
        for ((docId, coords) in fieldDocs) {
            if ((coords.indices step 2).any { test(coords[it], coords[it + 1]) }) hits[docId] = 1.0
        }
        return hits
    }

    private fun scoreDoubleRange(query: DoubleRangeQuery): Map<Int, Double> {
        if (query.minValue.isNaN() || query.maxValue.isNaN() || query.minValue.compareTo(query.maxValue) > 0) {
            return emptyMap()
        }
        val fieldDocs = doublePoints[query.field] ?: return emptyMap()
        val hits = mutableMapOf<Int, Double>()
        for ((docId, values) in fieldDocs) {
            if (values.any { !it.isNaN() && it.compareTo(query.minValue) >= 0 && it.compareTo(query.maxValue) <= 0 }) {
                hits[docId] = 1.0
            }
        }
        return hits
    }

    private fun scoreRegexp(query: RegexpQuery): Map<Int, Double> {
        val fieldPostings = postings[query.field] ?: return emptyMap()
        val matched = mutableMapOf<Int, Double>()
        for ((term, docs) in fieldPostings) {
            if (query.matches(term)) {
                for (docId in docs.keys) {
                    matched[docId] = 1.0
                }
            }
        }
        return matched
    }

    private fun scoreAutomaton(query: AutomatonQuery): Map<Int, Double> {
        val fieldPostings = postings[query.field] ?: return emptyMap()
        val compiled = query.compiled
        when (compiled.type) {
            com.oddlyclever.kucene.store.automaton.CompiledAutomaton.AUTOMATON_TYPE.NONE -> return emptyMap()
            com.oddlyclever.kucene.store.automaton.CompiledAutomaton.AUTOMATON_TYPE.ALL -> {
                val matched = mutableMapOf<Int, Double>()
                for (docs in fieldPostings.values) {
                    for (docId in docs.keys) matched[docId] = 1.0
                }
                return matched
            }
            com.oddlyclever.kucene.store.automaton.CompiledAutomaton.AUTOMATON_TYPE.SINGLE -> {
                val targetBytes = compiled.term ?: return emptyMap()
                val singleTerm = targetBytes.decodeToString()
                if (!query.isAutomatonBinary || singleTerm.encodeToByteArray().contentEquals(targetBytes)) {
                    val matched = mutableMapOf<Int, Double>()
                    fieldPostings[singleTerm]?.keys?.forEach { docId -> matched[docId] = 1.0 }
                    return matched
                }
            }
            com.oddlyclever.kucene.store.automaton.CompiledAutomaton.AUTOMATON_TYPE.NORMAL -> Unit
        }
        val matched = mutableMapOf<Int, Double>()
        for ((term, docs) in fieldPostings) {
            if (query.matches(term)) {
                for (docId in docs.keys) matched[docId] = 1.0
            }
        }
        return matched
    }

    private fun scoreSpan(query: SpanQuery): Map<Int, Double> {
        val fieldPostings = postings[query.field] ?: return emptyMap()
        val availableTerms = fieldPostings.keys
        val scoringTerms = collectSpanScoringTerms(query, availableTerms)
        if (scoringTerms.isEmpty()) return emptyMap()

        var combinedIdf = 0.0
        for (term in scoringTerms) {
            val df = fieldPostings[term]?.size ?: 0
            if (df > 0) {
                combinedIdf += termIdf(query.field, df).toDouble()
            }
        }
        val idf = combinedIdf.toFloat()
        if (idf == 0.0f && scoringTerms.none { (fieldPostings[it]?.size ?: 0) > 0 }) return emptyMap()

        val allTerms = collectAllSpanTerms(query, availableTerms)
        val candidatePositions = HashMap<Int, HashMap<String, List<Int>>>()
        val scoringTermDocs = HashSet<Int>()
        for (term in scoringTerms) {
            val docMap = fieldPostings[term] ?: continue
            scoringTermDocs.addAll(docMap.keys)
        }
        if (scoringTermDocs.isEmpty()) return emptyMap()

        for (term in allTerms) {
            val docMap = fieldPostings[term] ?: continue
            for ((docId, posList) in docMap) {
                if (docId in scoringTermDocs) {
                    candidatePositions.getOrPut(docId) { HashMap() }[term] = posList
                }
            }
        }

        val freqs = mutableMapOf<Int, Float>()
        for ((docId, docPosMap) in candidatePositions) {
            val spans = evaluateDocumentSpans(query, docPosMap)
            if (spans.isNotEmpty()) {
                val sloppyFreq = spanSloppyFreq(spans)
                if (sloppyFreq > 0.0f) freqs[docId] = sloppyFreq
            }
        }
        return bm25ForFrequencies(query.field, idf, freqs)
    }

    private fun scoreBoolean(query: BooleanQuery): Map<Int, Double> {
        if (query.minimumNumberShouldMatch > 0) {
            val shouldMatches = HashMap<Int, Int>()
            for (c in query.clauses) if (c.occur == Occur.Should) for (d in scoreQuery(c.query).keys) shouldMatches[d] = (shouldMatches[d] ?: 0) + 1
            val required = query.minimumNumberShouldMatch
            val shoulds = query.clauses.filter { it.occur == Occur.Should }
            if (query.clauses.none { it.occur == Occur.Must || it.occur == Occur.Filter }) {
                return scoreBoolean(query.copy(minimumNumberShouldMatch = 0)).filterKeys { (shouldMatches[it] ?: 0) >= required }
            }
            // Lucene makes the SHOULD clauses required: one conjunction when all must match, otherwise a
            // min-should-match scorer whose float score joins the required clauses' sum.
            val base = scoreBoolean(BooleanQuery(query.clauses.filter { it.occur != Occur.Should }))
            val shouldSums = HashMap<Int, Double>()
            for (c in shoulds) for ((d, sc) in scoreQuery(c.query)) shouldSums[d] = (shouldSums[d] ?: 0.0) + sc
            val result = HashMap<Int, Double>()
            for ((d, sc) in base) {
                if ((shouldMatches[d] ?: 0) < required) continue
                val opt = shouldSums[d] ?: 0.0
                result[d] = if (required >= shoulds.size) sc + opt else sc + opt.toFloat().toDouble()
            }
            return result
        }
        val musts = query.clauses.filter { it.occur == Occur.Must }
        val filters = query.clauses.filter { it.occur == Occur.Filter }
        val shoulds = query.clauses.filter { it.occur == Occur.Should }
        val mustNots = query.clauses.filter { it.occur == Occur.MustNot }

        val excluded = mutableSetOf<Int>()
        for (clause in mustNots) {
            excluded.addAll(scoreQuery(clause.query).keys)
        }

        val scores = mutableMapOf<Int, Double>()
        if (musts.isNotEmpty() || filters.isNotEmpty()) {
            if (musts.isNotEmpty()) {
                val first = scoreQuery(musts[0].query)
                for ((docId, s) in first) {
                    if (docId !in excluded) scores[docId] = s
                }
                for (i in 1 until musts.size) {
                    val next = scoreQuery(musts[i].query)
                    val iter = scores.entries.iterator()
                    while (iter.hasNext()) {
                        val entry = iter.next()
                        val s = next[entry.key]
                        if (s == null) iter.remove() else entry.setValue(entry.value + s)
                    }
                }
                for (clause in filters) {
                    val allowed = scoreQuery(clause.query).keys
                    val iter = scores.entries.iterator()
                    while (iter.hasNext()) {
                        if (iter.next().key !in allowed) iter.remove()
                    }
                }
            } else {
                val firstFilter = scoreQuery(filters[0].query).keys
                for (docId in firstFilter) {
                    if (docId !in excluded) scores[docId] = 0.0
                }
                for (i in 1 until filters.size) {
                    val allowed = scoreQuery(filters[i].query).keys
                    val iter = scores.entries.iterator()
                    while (iter.hasNext()) {
                        if (iter.next().key !in allowed) iter.remove()
                    }
                }
            }
            // Lucene's ReqOptSumScorer: the required score and the optional disjunction's score, each a float.
            val optional = HashMap<Int, Double>()
            for (clause in shoulds) {
                val next = scoreQuery(clause.query)
                for ((docId, s) in next) {
                    if (docId in scores) optional[docId] = (optional[docId] ?: 0.0) + s
                }
            }
            if (shoulds.isNotEmpty()) {
                for (entry in scores.entries) {
                    val opt = optional[entry.key] ?: continue
                    entry.setValue((entry.value.toFloat().toDouble() + opt.toFloat().toDouble()).toFloat().toDouble())
                }
            }
        } else if (shoulds.isNotEmpty()) {
            for (clause in shoulds) {
                for ((docId, s) in scoreQuery(clause.query)) {
                    if (docId !in excluded) scores[docId] = (scores[docId] ?: 0.0) + s
                }
            }
        }
        return scores
    }

    private fun termIdf(field: String, docFreq: Int): Float {
        val docCount = fieldLengths[field]?.size ?: return 0.0f
        return ln(1.0 + (docCount - docFreq + 0.5) / (docFreq + 0.5)).toFloat()
    }

    private fun avgFieldLength(field: String): Float {
        val docCount = fieldLengths[field]?.size ?: return 1.0f
        val totalFreq = fieldTotalTermFreq[field] ?: return 1.0f
        return (totalFreq / docCount.toDouble()).toFloat()
    }

    private fun bm25ForFrequencies(
        field: String,
        idf: Float,
        docFreqs: Map<Int, Float>,
    ): Map<Int, Double> {
        if (docFreqs.isEmpty() || numDocs == 0) return emptyMap()
        val lengths = fieldLengths[field] ?: return emptyMap()
        val avgdl = avgFieldLength(field)
        val k1f = k1.toFloat()
        val bf = b.toFloat()
        val result = mutableMapOf<Int, Double>()
        for ((docId, freq) in docFreqs) {
            val rawLen = lengths[docId] ?: 1
            val dl = SmallFloat.LENGTH_TABLE[SmallFloat.intToByte4(rawLen).toInt() and 0xFF]
            val normInverse = 1.0f / (k1f * ((1.0f - bf) + bf * dl / avgdl))
            result[docId] = (idf - idf / (1.0f + freq * normInverse)).toDouble()
        }
        return result
    }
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
