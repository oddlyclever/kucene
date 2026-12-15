package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.LeafReaderContext

internal data class FuzzyCandidate(
    val term: String,
    val boost: Float,
    val docFreq: Int,
)

/**
 * Selects up to [FuzzyQuery.maxExpansions] terms matching [query] sorted by Lucene similarity
 * boost descending and UTF-8 unsigned term order ascending.
 */
internal fun selectTopFuzzyTerms(
    candidates: Sequence<Pair<String, Int>>,
    query: FuzzyQuery,
): List<FuzzyCandidate> {
    if (query.maxExpansions <= 0 || query.maxEdits == 0) return emptyList()
    val qcp = query.term.toCodePoints()
    val matches = ArrayList<FuzzyCandidate>()
    for ((term, docFreq) in candidates) {
        if (docFreq <= 0) continue
        val ed = fuzzyEditDistance(qcp, term, query.maxEdits, query.prefixLength, query.transpositions)
        if (ed >= 0) {
            val boost = fuzzySimilarityBoost(qcp.size, term.toCodePoints().size, ed)
            if (!boost.isNaN()) {
                matches.add(FuzzyCandidate(term, boost, docFreq))
            }
        }
    }
    if (matches.isEmpty()) return emptyList()
    matches.sortWith { a, b ->
        val boostCmp = b.boost.compareTo(a.boost)
        if (boostCmp != 0) boostCmp else compareStringsUtf8(a.term, b.term)
    }
    return if (matches.size <= query.maxExpansions) matches else matches.subList(0, query.maxExpansions)
}

/** Canonical slot keys for [MultiPhraseQuery] so identical term-set slots share a repeat key. */
internal fun multiPhraseSlotKeys(termArrays: List<List<String>>): List<String> =
    termArrays.map { it.sorted().distinct().joinToString("\u0000") }

/**
 * Combines disjunct score maps using Lucene's `DisjunctionMaxScorer` arithmetic:
 * `(scoreMax + (scoreSum - scoreMax) * tieBreakerMultiplier).toFloat().toDouble()`.
 */
internal fun disjunctionMaxScores(
    disjunctScoreMaps: List<Map<Int, Double>>,
    tieBreakerMultiplier: Float,
): Map<Int, Double> {
    if (disjunctScoreMaps.isEmpty()) return emptyMap()
    val maxScores = mutableMapOf<Int, Double>()
    val sumScores = mutableMapOf<Int, Double>()
    for (scores in disjunctScoreMaps) {
        for ((docId, score) in scores) {
            sumScores[docId] = (sumScores[docId] ?: 0.0) + score
            val curMax = maxScores[docId]
            if (curMax == null || score > curMax) {
                maxScores[docId] = score
            }
        }
    }
    if (maxScores.isEmpty()) return emptyMap()
    val tie = tieBreakerMultiplier.toDouble()
    val combined = LinkedHashMap<Int, Double>(maxScores.size)
    for ((docId, maxScore) in maxScores) {
        val total = sumScores.getValue(docId)
        combined[docId] = (maxScore + (total - maxScore) * tie).toFloat().toDouble()
    }
    return combined
}

/**
 * Sums matching term scores per document in `Double` and rounds each total to `Float`,
 * matching Lucene's `DisjunctionSumScorer` (`BlendedTermQuery.BOOLEAN_REWRITE`).
 */
internal fun sumScoreMaps(scoreMaps: List<Map<Int, Double>>): Map<Int, Double> {
    if (scoreMaps.isEmpty()) return emptyMap()
    val sums = mutableMapOf<Int, Double>()
    for (scores in scoreMaps) {
        for ((docId, score) in scores) {
            sums[docId] = (sums[docId] ?: 0.0) + score
        }
    }
    if (sums.isEmpty()) return emptyMap()
    val combined = LinkedHashMap<Int, Double>(sums.size)
    for ((docId, total) in sums) {
        combined[docId] = total.toFloat().toDouble()
    }
    return combined
}

/**
 * Builds [TopDocs] ordered by [sort], breaking ties on all criteria by ascending document ID.
 */
internal fun sortTopDocs(
    scores: Map<Int, Double>,
    topN: Int,
    sort: Sort,
    numericLookup: (field: String, docId: Int) -> Long?,
    stringLookup: (field: String, docId: Int) -> String?,
    valueLookup: (field: SortField.Values, docId: Int) -> Double? = { _, _ -> null },
    xyLookup: (field: SortField.XYDistance, docId: Int) -> Double = { _, _ -> Double.POSITIVE_INFINITY },
    selectedLookup: (field: SortField, docId: Int) -> Any? = { _, _ -> null },
    binaryLookup: (field: String, docId: Int) -> ByteArray? = { _, _ -> null },
): TopDocs = sortTopFieldDocs(
    scores = scores,
    topN = topN,
    sort = sort,
    numericLookup = numericLookup,
    stringLookup = stringLookup,
    valueLookup = valueLookup,
    xyLookup = xyLookup,
    selectedLookup = selectedLookup,
    binaryLookup = binaryLookup,
).toTopDocs()

/**
 * Extracts the per-criterion sort value for [sf] on [docId] matching the types documented on [FieldDoc].
 */
internal fun extractSortValue(
    sf: SortField,
    docId: Int,
    score: Double,
    numericLookup: (field: String, docId: Int) -> Long?,
    stringLookup: (field: String, docId: Int) -> String?,
    valueLookup: (field: SortField.Values, docId: Int) -> Double?,
    xyLookup: (field: SortField.XYDistance, docId: Int) -> Double,
    selectedLookup: (field: SortField, docId: Int) -> Any?,
    binaryLookup: (field: String, docId: Int) -> ByteArray?,
): Any? = when (sf) {
    is SortField.Score -> score.toFloat()
    is SortField.Doc -> docId
    is SortField.Numeric -> numericLookup(sf.field, docId) ?: sf.missingValue
    is SortField.DoubleField -> numericLookup(sf.field, docId)?.let { Double.fromBits(it) } ?: sf.missingValue
    is SortField.LatLonDistance -> numericLookup(sf.field, docId)?.let { v ->
        SloppyMath.haversinSortKey(
            GeoEncoding.decodeLatitude((v ushr 32).toInt()),
            GeoEncoding.decodeLongitude(v.toInt()),
            sf.latitude,
            sf.longitude,
        )
    } ?: Double.POSITIVE_INFINITY
    is SortField.XYDistance -> xyLookup(sf, docId)
    is SortField.Values -> valueLookup(sf, docId) ?: sf.missingValue
    is SortField.SortedNumeric -> {
        val missing = sf.missingValue ?: 0.0
        when (sf.type) {
            NumericSortType.Long, NumericSortType.Int -> selectedLookup(sf, docId) as Long? ?: missing.toLong()
            NumericSortType.Double, NumericSortType.Float -> selectedLookup(sf, docId) as Double? ?: missing
        }
    }
    is SortField.ToParentBlockJoin -> {
        if (sf.type == BlockJoinSortType.String) {
            selectedLookup(sf, docId)
        } else {
            val missing = sf.parentMissingValue ?: 0.0
            when (sf.type) {
                BlockJoinSortType.Long, BlockJoinSortType.Int -> selectedLookup(sf, docId) as Long? ?: missing.toLong()
                BlockJoinSortType.Double, BlockJoinSortType.Float -> selectedLookup(sf, docId) as Double? ?: missing
                BlockJoinSortType.String -> error("unreachable")
            }
        }
    }
    is SortField.DocValuesKey -> selectedLookup(sf, docId) as Double? ?: sf.missingValue
    is SortField.SortedSet -> selectedLookup(sf, docId) as String?
    is SortField.StringField -> stringLookup(sf.field, docId)
    is SortField.Binary -> binaryLookup(sf.field, docId)
    is SortField.Custom -> selectedLookup(sf, docId)
    is NonPruningSortField -> extractSortValue(sf.delegate, docId, score, numericLookup, stringLookup, valueLookup, xyLookup, selectedLookup, binaryLookup)
}

/** Compares two extracted values [va] and [vb] according to [sf] (including `reverse` and missing-value rules). */
internal fun compareSortValues(sf: SortField, va: Any?, vb: Any?): Int = when (sf) {
    is SortField.Score -> {
        val base = (vb as Number).toFloat().compareTo((va as Number).toFloat())
        if (sf.reverse) -base else base
    }
    is SortField.Doc -> {
        val base = (va as Number).toInt().compareTo((vb as Number).toInt())
        if (sf.reverse) -base else base
    }
    is SortField.Numeric -> {
        val base = (va as Number).toLong().compareTo((vb as Number).toLong())
        if (sf.reverse) -base else base
    }
    is SortField.DoubleField,
    is SortField.LatLonDistance,
    is SortField.XYDistance,
    is SortField.Values,
    is SortField.DocValuesKey -> {
        val base = (va as Number).toDouble().compareTo((vb as Number).toDouble())
        if (sf.reverse) -base else base
    }
    is SortField.SortedNumeric -> {
        val base = when (sf.type) {
            NumericSortType.Long, NumericSortType.Int -> (va as Number).toLong().compareTo((vb as Number).toLong())
            NumericSortType.Double, NumericSortType.Float -> (va as Number).toDouble().compareTo((vb as Number).toDouble())
        }
        if (sf.reverse) -base else base
    }
    is SortField.ToParentBlockJoin -> {
        val base = if (sf.type == BlockJoinSortType.String) {
            fun rank(v: Any?): Int = when (v) {
                null -> if (sf.missingLast) 2 else 0
                BlockJoinLastSentinel -> 2
                else -> 1
            }
            val ra = rank(va)
            val rb = rank(vb)
            if (ra != rb || ra != 1) {
                if (ra != rb) ra.compareTo(rb) else 0
            } else {
                compareStringsUtf8(va as String, vb as String)
            }
        } else {
            if (sf.type == BlockJoinSortType.Long || sf.type == BlockJoinSortType.Int) {
                (va as Number).toLong().compareTo((vb as Number).toLong())
            } else {
                (va as Number).toDouble().compareTo((vb as Number).toDouble())
            }
        }
        if (sf.reverse) -base else base
    }
    is SortField.SortedSet -> {
        val sa = va as String?
        val sb = vb as String?
        val base = when {
            sa == null && sb == null -> 0
            sa == null -> if (sf.missingLast) 1 else -1
            sb == null -> if (sf.missingLast) -1 else 1
            else -> compareStringsUtf8(sa, sb)
        }
        if (sf.reverse) -base else base
    }
    is SortField.StringField -> {
        val sa = va as String?
        val sb = vb as String?
        val base = when {
            sa == null && sb == null -> 0
            sa == null -> if (sf.missingLast) 1 else -1
            sb == null -> if (sf.missingLast) -1 else 1
            else -> compareStringsUtf8(sa, sb)
        }
        if (sf.reverse) -base else base
    }
    is SortField.Binary -> {
        val ba = va as ByteArray?
        val bb = vb as ByteArray?
        val base = when {
            ba == null && bb == null -> 0
            ba == null -> if (sf.missingLast) 1 else -1
            bb == null -> if (sf.missingLast) -1 else 1
            else -> compareBytesUnsigned(ba, bb)
        }
        if (sf.reverse) -base else base
    }
    is SortField.Custom -> {
        val comp = sf.comparatorSource.newComparator(sf.field, 1, Pruning.NONE, sf.reverse)
        @Suppress("UNCHECKED_CAST")
        val base = (comp as FieldComparator<Any?>).compareValues(va, vb)
        if (sf.reverse) -base else base
    }
    is NonPruningSortField -> compareSortValues(sf.delegate, va, vb)
}

/** Compares two [FieldDoc]s by [sort] criteria, breaking ties with [tieBreaker] or shardIndex/docId. */
internal fun compareFieldDocs(
    sort: Sort,
    a: FieldDoc,
    b: FieldDoc,
    tieBreaker: Comparator<FieldDoc>? = null,
): Int {
    for (i in sort.fields.indices) {
        val cmp = compareSortValues(sort.fields[i], a.fields[i], b.fields[i])
        if (cmp != 0) return cmp
    }
    if (tieBreaker != null) return tieBreaker.compare(a, b)
    if (a.shardIndex != b.shardIndex) return a.shardIndex.compareTo(b.shardIndex)
    return a.docId.compareTo(b.docId)
}

/**
 * Builds [TopFieldDocs] ordered by [sort], populating every hit's [FieldDoc.fields] and breaking
 * ties on all criteria by ascending document ID.
 */
internal fun sortTopFieldDocs(
    scores: Map<Int, Double>,
    topN: Int,
    sort: Sort,
    numericLookup: (field: String, docId: Int) -> Long?,
    stringLookup: (field: String, docId: Int) -> String?,
    valueLookup: (field: SortField.Values, docId: Int) -> Double? = { _, _ -> null },
    xyLookup: (field: SortField.XYDistance, docId: Int) -> Double = { _, _ -> Double.POSITIVE_INFINITY },
    selectedLookup: (field: SortField, docId: Int) -> Any? = { _, _ -> null },
    binaryLookup: (field: String, docId: Int) -> ByteArray? = { _, _ -> null },
): TopFieldDocs {
    if (scores.isEmpty()) return TopFieldDocs(0, emptyList(), sort.fields)
    val docs = scores.entries.map { (docId, score) ->
        val values = List(sort.fields.size) { idx ->
            extractSortValue(
                sf = sort.fields[idx],
                docId = docId,
                score = score,
                numericLookup = numericLookup,
                stringLookup = stringLookup,
                valueLookup = valueLookup,
                xyLookup = xyLookup,
                selectedLookup = selectedLookup,
                binaryLookup = binaryLookup,
            )
        }
        FieldDoc(docId = docId, score = score.toFloat(), fields = values)
    }
    val sorted = docs.sortedWith { a, b -> compareFieldDocs(sort, a, b) }
    val limited = if (topN <= 0) emptyList() else sorted.take(topN)
    return TopFieldDocs(scores.size, limited, sort.fields)
}

/** Simple [DocIdSetIterator] backed by an ascending array of document IDs. */
internal class IntArrayDocIdSetIterator(
    private val docs: IntArray,
) : DocIdSetIterator() {
    private var idx = -1
    private var curDoc = -1

    override fun docID(): Int = curDoc

    override fun nextDoc(): Int {
        idx++
        curDoc = if (idx < docs.size) docs[idx] else NO_MORE_DOCS
        return curDoc
    }

    override fun advance(target: Int): Int {
        if (idx >= docs.size) return NO_MORE_DOCS
        idx = lowerBoundInt(docs, (idx + 1).coerceAtLeast(0), target)
        curDoc = if (idx < docs.size) docs[idx] else NO_MORE_DOCS
        return curDoc
    }

    override fun cost(): Long = docs.size.toLong()
}

internal fun lowerBoundInt(sortedDocs: IntArray, startIdx: Int, target: Int): Int {
    var lo = startIdx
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
    return found
}

/**
 * Materializes only the doc-value fields referenced by [sort] for the matched [scores] doc IDs in
 * forward-only sequential order per leaf, enabling arbitrary comparator comparisons in [sortTopDocs].
 * [functionValues] computes [SortField.Values] sorts; without it they throw.
 */
internal fun sortTopDocsAcrossLeaves(
    leaves: List<LeafReaderContext>,
    scores: Map<Int, Double>,
    topN: Int,
    sort: Sort,
    functionValues: FunctionEvaluator? = null,
): TopDocs = sortTopFieldDocsAcrossLeaves(leaves, scores, topN, sort, functionValues).toTopDocs()

/**
 * Materializes only the doc-value fields referenced by [sort] for [scores] and returns [TopFieldDocs]
 * with every hit's sort values populated.
 */
internal fun sortTopFieldDocsAcrossLeaves(
    leaves: List<LeafReaderContext>,
    scores: Map<Int, Double>,
    topN: Int,
    sort: Sort,
    functionValues: FunctionEvaluator? = null,
): TopFieldDocs {
    if (scores.isEmpty()) return TopFieldDocs(0, emptyList(), sort.fields)
    val numericFields = LinkedHashSet<String>()
    val stringFields = LinkedHashSet<String>()
    val binaryFields = LinkedHashSet<String>()
    for (sf in sort.fields) {
        when (val base = sf.unwrapPruning()) {
            is SortField.Numeric -> numericFields.add(base.field)
            is SortField.DoubleField -> numericFields.add(base.field)
            is SortField.LatLonDistance -> numericFields.add(base.field)
            is SortField.StringField -> stringFields.add(base.field)
            is SortField.Binary -> binaryFields.add(base.field)
            is SortField.Score, is SortField.Doc, is SortField.Values, is SortField.XYDistance, is SortField.SortedNumeric, is SortField.SortedSet, is SortField.DocValuesKey, is SortField.ToParentBlockJoin, is SortField.Custom, is NonPruningSortField -> Unit
        }
    }
    val xySorts = sort.fields.map { it.unwrapPruning() }.filterIsInstance<SortField.XYDistance>().distinct().associateWith { sf ->
        val keys = HashMap<Int, Double>()
        val docs = scores.keys.sorted()
        var i = 0
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            val multi = ctx.reader.sortedNumericDocValues(sf.field)
            val single = if (multi == null) ctx.reader.numericDocValues(sf.field) else null
            while (i < docs.size && docs[i] < end) {
                val d = docs[i++]
                if (d < ctx.docBase) continue
                val local = d - ctx.docBase
                val values = when {
                    multi != null -> if (multi.advanceExact(local)) multi.longValues() else null
                    single != null -> if (single.advanceExact(local)) longArrayOf(single.longValue()) else null
                    else -> null
                }
                keys[d] = xyDistanceSortKey(values, sf.x, sf.y)
            }
        }
        keys
    }
    val selectedSorts = sort.fields.map { it.unwrapPruning() }.filter { it is SortField.SortedNumeric || it is SortField.SortedSet || it is SortField.DocValuesKey || it is SortField.ToParentBlockJoin || it is SortField.Custom }.distinct().associateWith { sf ->
        val keys = HashMap<Int, Any?>()
        if (sf is SortField.ToParentBlockJoin) {
            val fv = requireNotNull(functionValues) { "SortField.ToParentBlockJoin needs a searcher to resolve its filters" }
            keys.putAll(blockJoinSortKeys(leaves, scores.keys, sf, fv.matchingDocs(sf.parentsFilter), fv.matchingDocs(sf.childFilter)))
            return@associateWith keys
        }
        if (sf is SortField.Custom) {
            val docs = scores.keys.sorted()
            val comp = sf.comparatorSource.newComparator(sf.field, 1, Pruning.NONE, sf.reverse)
            var currentScore = 0f
            val scorable = object : Scorable() {
                override fun score(): Float = currentScore
            }
            var i = 0
            for (ctx in leaves) {
                val end = ctx.docBase + ctx.reader.maxDoc
                val leaf = comp.getLeafComparator(ctx)
                leaf.setScorer(scorable)
                while (i < docs.size && docs[i] < ctx.docBase) i++
                while (i < docs.size && docs[i] < end) {
                    val d = docs[i++]
                    currentScore = (scores[d] ?: 0.0).toFloat()
                    leaf.copy(0, d - ctx.docBase)
                    keys[d] = comp.value(0)
                }
            }
            return@associateWith keys
        }
        val docs = scores.keys.sorted()
        var i = 0
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            while (i < docs.size && docs[i] < ctx.docBase) i++
            if (sf is SortField.DocValuesKey) {
                val multi = ctx.reader.sortedNumericDocValues(sf.field)
                val single = if (multi == null) ctx.reader.numericDocValues(sf.field) else null
                while (i < docs.size && docs[i] < end) {
                    val d = docs[i++]
                    val local = d - ctx.docBase
                    val values = when {
                        multi != null -> if (multi.advanceExact(local)) multi.longValues() else null
                        single != null -> if (single.advanceExact(local)) longArrayOf(single.longValue()) else null
                        else -> null
                    }
                    if (values == null || values.isEmpty()) continue
                    keys[d] = sf.key(values)
                }
            } else if (sf is SortField.SortedNumeric) {
                val multi = ctx.reader.sortedNumericDocValues(sf.field)
                val single = if (multi == null) ctx.reader.numericDocValues(sf.field) else null
                while (i < docs.size && docs[i] < end) {
                    val d = docs[i++]
                    val local = d - ctx.docBase
                    val values = when {
                        multi != null -> if (multi.advanceExact(local)) multi.longValues() else null
                        single != null -> if (single.advanceExact(local)) longArrayOf(single.longValue()) else null
                        else -> null
                    }
                    if (values == null || values.isEmpty()) continue
                    keys[d] = selectNumeric(values, sf)
                }
            } else {
                sf as SortField.SortedSet
                val multi = ctx.reader.sortedSetDocValues(sf.field)
                val single = if (multi == null) ctx.reader.sortedDocValues(sf.field) else null
                while (i < docs.size && docs[i] < end) {
                    val d = docs[i++]
                    val local = d - ctx.docBase
                    val values = when {
                        multi != null -> if (multi.advanceExact(local)) multi.stringValues() else null
                        single != null -> if (single.advanceExact(local)) listOf(single.stringValue()) else null
                        else -> null
                    }
                    if (values == null || values.isEmpty()) continue
                    keys[d] = when (sf.selector) {
                        SortedSetSelector.Min -> values.first()
                        SortedSetSelector.Max -> values.last()
                        SortedSetSelector.MiddleMin -> values[(values.size - 1) / 2]
                        SortedSetSelector.MiddleMax -> values[values.size / 2]
                    }
                }
            }
        }
        keys
    }
    val valueSorts = sort.fields.filterIsInstance<SortField.Values>().distinct().associateWith { sf ->
        requireNotNull(functionValues) { "SortField.Values needs a searcher to compute values" }.values(sf.source, scores.keys.sorted(), scores)
    }
    val numericCache = HashMap<String, MutableMap<Int, Long>>(numericFields.size)
    val stringCache = HashMap<String, MutableMap<Int, String>>(stringFields.size)
    val binaryCache = HashMap<String, MutableMap<Int, ByteArray>>(binaryFields.size)
    if (numericFields.isNotEmpty() || stringFields.isNotEmpty() || binaryFields.isNotEmpty()) {
        val sortedGlobalDocs = scores.keys.sorted().toIntArray()
        var cursor = 0
        for (ctx in leaves) {
            val leafStart = ctx.docBase
            val leafEnd = leafStart + ctx.reader.maxDoc
            while (cursor < sortedGlobalDocs.size && sortedGlobalDocs[cursor] < leafStart) {
                cursor++
            }
            val startIdx = cursor
            while (cursor < sortedGlobalDocs.size && sortedGlobalDocs[cursor] < leafEnd) {
                cursor++
            }
            val endIdx = cursor
            if (startIdx >= endIdx) continue

            for (field in numericFields) {
                val ndv = ctx.reader.numericDocValues(field) ?: continue
                val map = numericCache.getOrPut(field) { HashMap() }
                for (k in startIdx until endIdx) {
                    val globalDoc = sortedGlobalDocs[k]
                    if (ndv.advanceExact(globalDoc - leafStart)) {
                        map[globalDoc] = ndv.longValue()
                    }
                }
            }
            for (field in stringFields) {
                val sdv = ctx.reader.sortedDocValues(field) ?: continue
                val map = stringCache.getOrPut(field) { HashMap() }
                for (k in startIdx until endIdx) {
                    val globalDoc = sortedGlobalDocs[k]
                    if (sdv.advanceExact(globalDoc - leafStart)) {
                        map[globalDoc] = sdv.stringValue()
                    }
                }
            }
            for (field in binaryFields) {
                val bdv = ctx.reader.binaryDocValues(field) ?: continue
                val map = binaryCache.getOrPut(field) { HashMap() }
                for (k in startIdx until endIdx) {
                    val globalDoc = sortedGlobalDocs[k]
                    if (bdv.advanceExact(globalDoc - leafStart)) {
                        map[globalDoc] = bdv.binaryValue().copyOf()
                    }
                }
            }
        }
    }
    return sortTopFieldDocs(
        scores = scores,
        topN = topN,
        sort = sort,
        numericLookup = { field, docId -> numericCache[field]?.get(docId) },
        stringLookup = { field, docId -> stringCache[field]?.get(docId) },
        valueLookup = { sf, docId -> valueSorts[sf]?.get(docId) },
        xyLookup = { sf, docId -> xySorts[sf]?.get(docId) ?: Double.POSITIVE_INFINITY },
        selectedLookup = { sf, docId -> selectedSorts[sf]?.get(docId) },
        binaryLookup = { field, docId -> binaryCache[field]?.get(docId) },
    )
}

private fun compareBytesUnsigned(a: ByteArray, b: ByteArray): Int {
    val len = minOf(a.size, b.size)
    for (i in 0 until len) {
        val cmp = (a[i].toInt() and 0xFF).compareTo(b[i].toInt() and 0xFF)
        if (cmp != 0) return cmp
    }
    return a.size.compareTo(b.size)
}

/** A [SortField.ToParentBlockJoin] string key that sorts after every value: Lucene's missing ordinal for a "missing last" child. */
internal object BlockJoinLastSentinel

/**
 * Lucene's `ToParentBlockJoinSortField` keys for the parent documents among [docs]: each parent's min or max
 * over its [childDocs] children's values (each child's own min or max), as `ToParentDocValues` accumulates
 * them. Parents without child values get no key.
 */
private fun blockJoinSortKeys(
    leaves: List<LeafReaderContext>,
    docs: Collection<Int>,
    sf: SortField.ToParentBlockJoin,
    parentDocs: Set<Int>,
    childDocs: Set<Int>,
): Map<Int, Any> {
    val out = HashMap<Int, Any>()
    val parentsSorted = parentDocs.sorted()
    val maxSel = sf.reverseChildren
    for (d in docs) {
        if (d !in parentDocs) continue
        val ctx = leaves.last { d >= it.docBase }
        val idx = parentsSorted.binarySearch(d)
        val prev = if (idx > 0) maxOf(parentsSorted[idx - 1], ctx.docBase - 1) else ctx.docBase - 1
        val totalChildren = d - prev - 1
        var withValues = 0
        if (sf.type == BlockJoinSortType.String) {
            val multi = ctx.reader.sortedSetDocValues(sf.field)
            val single = if (multi == null) ctx.reader.sortedDocValues(sf.field) else null
            var best: String? = null
            for (c in prev + 1 until d) {
                if (c !in childDocs) continue
                val local = c - ctx.docBase
                val values = when {
                    multi != null -> if (multi.advanceExact(local)) multi.stringValues() else null
                    single != null -> if (single.advanceExact(local)) listOf(single.stringValue()) else null
                    else -> null
                }
                if (values.isNullOrEmpty()) continue
                withValues++
                val v = if (maxSel) values.last() else values.first()
                best = if (best == null) v else compareStringsUtf8(v, best).let { c -> if ((maxSel && c > 0) || (!maxSel && c < 0)) v else best }
            }
            if (best == null) continue
            val childMissing = sf.childMissingLast
            if (withValues < totalChildren) {
                // Lucene's missing ordinal: -1 (first) or Int.MAX_VALUE (last), combined by min or max.
                if (childMissing && maxSel) { out[d] = BlockJoinLastSentinel; continue }
                if (!childMissing && !maxSel) continue
            }
            out[d] = best
        } else {
            val multi = ctx.reader.sortedNumericDocValues(sf.field)
            val single = if (multi == null) ctx.reader.numericDocValues(sf.field) else null
            var best: Long? = null
            for (c in prev + 1 until d) {
                if (c !in childDocs) continue
                val local = c - ctx.docBase
                val values = when {
                    multi != null -> if (multi.advanceExact(local)) multi.longValues() else null
                    single != null -> if (single.advanceExact(local)) longArrayOf(single.longValue()) else null
                    else -> null
                }
                if (values == null || values.isEmpty()) continue
                withValues++
                val v = if (maxSel) values.last() else values.first()
                best = if (best == null) v else if (maxSel) maxOf(best, v) else minOf(best, v)
            }
            if (best == null) continue
            val cm = sf.childMissingValue
            if (cm != null && withValues < totalChildren) {
                val enc = when (sf.type) {
                    BlockJoinSortType.Double -> cm.toRawBits().let { it xor ((it shr 63) and 0x7fffffffffffffffL) }
                    BlockJoinSortType.Float -> cm.toFloat().toRawBits().let { (it xor ((it shr 31) and 0x7fffffff)).toLong() }
                    else -> cm.toLong()
                }
                best = if (maxSel) maxOf(best, enc) else minOf(best, enc)
            }
            out[d] = when (sf.type) {
                BlockJoinSortType.Long -> best
                BlockJoinSortType.Int -> best.toInt().toLong()
                BlockJoinSortType.Double -> Double.fromBits(best xor ((best shr 63) and 0x7fffffffffffffffL))
                BlockJoinSortType.Float -> best.toInt().let { Float.fromBits(it xor ((it shr 31) and 0x7fffffff)) }.toDouble()
                BlockJoinSortType.String -> error("unreachable")
            }
        }
    }
    return out
}

/**
 * Lucene's `SortedNumericSelector` over ascending sortable [values]: the minimum or maximum, decoded per the
 * sort type (a `Long` for integer types, a `Double` for floating-point ones).
 */
internal fun selectNumeric(values: LongArray, sf: SortField.SortedNumeric): Any {
    val v = if (sf.selector == SortedNumericSelector.Min) values.first() else values.last()
    return when (sf.type) {
        NumericSortType.Long -> v
        NumericSortType.Int -> v.toInt().toLong()
        NumericSortType.Double -> Double.fromBits(v xor ((v shr 63) and 0x7fffffffffffffffL))
        NumericSortType.Float -> v.toInt().let { Float.fromBits(it xor ((it shr 31) and 0x7fffffff)) }.toDouble()
    }
}
