package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.Impact
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import kotlin.math.ln

private const val BOUND_SLACK = 1.0 + 1e-12

/**
 * Evaluates eligible BM25 queries ([TermQuery], boosted [TermQuery], and `Occur.Should`-only
 * [BooleanQuery] disjunctions over them) with Block-Max WAND dynamic pruning.
 *
 * Returns `null` when [query] uses unsupported query types, required/prohibited boolean clauses, or
 * non-positive [topN], letting [IndexSearcher] fall back to exhaustive scoring.
 */
internal fun searchBlockMaxWand(
    leaves: List<LeafReaderContext>,
    query: Query,
    topN: Int,
    totalHitsThreshold: Int,
    k1: Double,
    b: Double,
): TopDocs? {
    if (topN <= 0) return null
    val plan = extractWandPlan(query) ?: return null

    // Resolve corpus-wide IDF and field stats for each clause in original clause order.
    val fieldStatsCache = HashMap<String, WandFieldStats?>()
    val resolvedClauses = ArrayList<ResolvedClause>(plan.clauses.size)
    for (clause in plan.clauses) {
        val stats = fieldStatsCache.getOrPut(clause.field) { computeWandFieldStats(leaves, clause.field) }
            ?: continue
        val df = computeGlobalDocFreq(leaves, clause.field, clause.term)
        if (df <= 0) continue
        val idf = bm25IdfFloat(df, stats.docCount)
        resolvedClauses.add(
            ResolvedClause(
                clauseIndex = clause.clauseIndex,
                field = clause.field,
                term = clause.term,
                idf = idf,
                avgdl = stats.avgdl,
                boost = clause.boost,
            ),
        )
    }

    if (resolvedClauses.isEmpty()) {
        return TopDocs(0, emptyList(), TotalHitsRelation.EqualTo)
    }

    val k1f = k1.toFloat()
    val bf = b.toFloat()
    val outerBoost = plan.outerBoost
    val heap = ScoreDocMinHeap(topN)
    var totalHits = 0
    var pruned = false
    var minCompetitiveScore = 0.0

    fun recordHit(globalDoc: Int, score: Double) {
        totalHits++
        if (heap.size < topN) {
            heap.offer(globalDoc, score)
            if (heap.size == topN && totalHits >= totalHitsThreshold) {
                minCompetitiveScore = heap.peekScore()
            }
        } else {
            if (score > heap.peekScore()) {
                heap.offer(globalDoc, score)
            }
            if (totalHits >= totalHitsThreshold) {
                minCompetitiveScore = heap.peekScore()
            }
        }
    }

    for (ctx in leaves) {
        val leaf = ctx.reader
        val live = leaf.liveDocs
        val normsByField = HashMap<String, NumericDocValues?>()
        val activeList = ArrayList<ClauseCursor>(resolvedClauses.size)

        for (spec in resolvedClauses) {
            val terms = leaf.terms(spec.field) ?: continue
            val te = terms.iterator()
            if (!te.seekExact(spec.term)) continue
            val impacts = te.impacts(PostingsEnum.FREQS)
            val firstDoc = impacts.nextDoc()
            if (firstDoc == DocIdSetIterator.NO_MORE_DOCS) continue
            val norms = normsByField.getOrPut(spec.field) { leaf.norms(spec.field) }
            activeList.add(
                ClauseCursor(
                    spec = spec,
                    impacts = impacts,
                    norms = norms,
                    k1f = k1f,
                    bf = bf,
                    curDoc = firstDoc,
                ),
            )
        }

        if (activeList.isEmpty()) continue

        if (activeList.size == 1) {
            val c = activeList[0]
            var doc = c.curDoc
            while (doc != DocIdSetIterator.NO_MORE_DOCS) {
                if (minCompetitiveScore > 0.0) {
                    if (c.blockUpTo < doc) {
                        c.shallowAdvance(doc)
                    }
                    if (c.blockMaxScore * outerBoost * BOUND_SLACK <= minCompetitiveScore) {
                        pruned = true
                        val upTo = c.blockUpTo
                        doc = if (upTo == DocIdSetIterator.NO_MORE_DOCS) {
                            DocIdSetIterator.NO_MORE_DOCS
                        } else {
                            c.impacts.advance(upTo + 1)
                        }
                        continue
                    }
                }
                if (live == null || live.get(doc)) {
                    val raw = c.scoreCurrent(doc) * outerBoost
                    recordHit(ctx.docBase + doc, raw)
                }
                doc = c.impacts.nextDoc()
            }
            continue
        }

        val active = activeList.toTypedArray()
        var activeCount = active.size

        while (activeCount > 0) {
            sortCursors(active, activeCount)

            if (minCompetitiveScore <= 0.0) {
                val minDoc = active[0].curDoc
                var lastSame = 0
                while (lastSame + 1 < activeCount && active[lastSame + 1].curDoc == minDoc) {
                    lastSame++
                }
                if (live == null || live.get(minDoc)) {
                    var sum = 0.0
                    for (i in 0..lastSame) {
                        sum += active[i].scoreCurrent(minDoc)
                    }
                    recordHit(ctx.docBase + minDoc, sum * outerBoost)
                }
                for (i in 0..lastSame) {
                    active[i].curDoc = active[i].impacts.nextDoc()
                }
                activeCount = compactExhausted(active, activeCount)
                continue
            }

            // 1. WAND pivot selection via global term upper bounds
            var globalSum = 0.0
            var pivotIdx = -1
            for (i in 0 until activeCount) {
                globalSum += active[i].spec.globalMaxScore
                if (globalSum * outerBoost * BOUND_SLACK > minCompetitiveScore) {
                    pivotIdx = i
                    break
                }
            }
            if (pivotIdx < 0) {
                pruned = true
                break
            }

            val pivotDoc = active[pivotIdx].curDoc
            while (pivotIdx + 1 < activeCount && active[pivotIdx + 1].curDoc == pivotDoc) {
                pivotIdx++
            }

            // 2. Block-Max refinement over clauses 0..pivotIdx
            var blockSum = 0.0
            var minBlockUpTo = DocIdSetIterator.NO_MORE_DOCS
            for (i in 0..pivotIdx) {
                val c = active[i]
                if (c.blockUpTo < pivotDoc) {
                    c.shallowAdvance(pivotDoc)
                }
                blockSum += c.blockMaxScore
                if (c.blockUpTo < minBlockUpTo) {
                    minBlockUpTo = c.blockUpTo
                }
            }

            if (blockSum * outerBoost * BOUND_SLACK <= minCompetitiveScore) {
                pruned = true
                val nextDocAfterPivot = if (pivotIdx + 1 < activeCount) active[pivotIdx + 1].curDoc else DocIdSetIterator.NO_MORE_DOCS
                val safeEnd = if (nextDocAfterPivot == DocIdSetIterator.NO_MORE_DOCS) {
                    minBlockUpTo
                } else {
                    minOf(minBlockUpTo, nextDocAfterPivot - 1)
                }
                val skipTarget = if (safeEnd == DocIdSetIterator.NO_MORE_DOCS) {
                    DocIdSetIterator.NO_MORE_DOCS
                } else {
                    safeEnd + 1
                }
                for (i in 0..pivotIdx) {
                    val c = active[i]
                    if (c.curDoc < skipTarget) {
                        c.curDoc = if (skipTarget == DocIdSetIterator.NO_MORE_DOCS) {
                            DocIdSetIterator.NO_MORE_DOCS
                        } else {
                            c.impacts.advance(skipTarget)
                        }
                    }
                }
                activeCount = compactExhausted(active, activeCount)
                continue
            }

            // 3. Evaluate pivotDoc if aligned; otherwise advance trailing cursors to pivotDoc
            if (active[0].curDoc == pivotDoc) {
                if (live == null || live.get(pivotDoc)) {
                    var sum = 0.0
                    for (i in 0..pivotIdx) {
                        sum += active[i].scoreCurrent(pivotDoc)
                    }
                    recordHit(ctx.docBase + pivotDoc, sum * outerBoost)
                }
                for (i in 0..pivotIdx) {
                    active[i].curDoc = active[i].impacts.nextDoc()
                }
                activeCount = compactExhausted(active, activeCount)
            } else {
                pruned = true
                for (i in 0..pivotIdx) {
                    val c = active[i]
                    if (c.curDoc < pivotDoc) {
                        c.curDoc = c.impacts.advance(pivotDoc)
                    }
                }
                activeCount = compactExhausted(active, activeCount)
            }
        }
    }

    val relation = if (pruned) TotalHitsRelation.GreaterThanOrEqualTo else TotalHitsRelation.EqualTo
    return TopDocs(totalHits, heap.toSortedList(), relation)
}

private data class WandClauseSpec(
    val clauseIndex: Int,
    val field: String,
    val term: String,
    val boost: Float,
)

private data class WandPlan(
    val clauses: List<WandClauseSpec>,
    val outerBoost: Double,
)

private fun extractWandPlan(query: Query): WandPlan? = when (query) {
    is TermQuery -> WandPlan(
        clauses = listOf(WandClauseSpec(0, query.field, query.term, 1f)),
        outerBoost = 1.0,
    )
    is BoostQuery -> {
        val inner = extractWandPlan(query.query) ?: return null
        // Lucene passes a boost down into each term's weight, where it multiplies the idf in float.
        WandPlan(
            clauses = inner.clauses.map { it.copy(boost = query.boost * it.boost) },
            outerBoost = inner.outerBoost,
        )
    }
    is BooleanQuery -> {
        if (query.clauses.isEmpty() || query.minimumNumberShouldMatch > 0) return null
        val specs = ArrayList<WandClauseSpec>(query.clauses.size)
        for ((index, clause) in query.clauses.withIndex()) {
            if (clause.occur != Occur.Should) return null
            val unweighted = extractBoostedTerm(clause.query, index) ?: return null
            specs.add(unweighted)
        }
        WandPlan(clauses = specs, outerBoost = 1.0)
    }
    else -> null
}

private fun extractBoostedTerm(query: Query, clauseIndex: Int): WandClauseSpec? {
    var cur: Query = query
    var factor = 1f
    while (cur is BoostQuery) {
        factor = cur.boost * factor
        cur = cur.query
    }
    return if (cur is TermQuery) {
        WandClauseSpec(clauseIndex, cur.field, cur.term, factor)
    } else {
        null
    }
}

private data class WandFieldStats(val docCount: Int, val avgdl: Float)

private fun computeWandFieldStats(leaves: List<LeafReaderContext>, field: String): WandFieldStats? {
    var docCount = 0
    var totalTermFreq = 0L
    for (ctx in leaves) {
        val terms = ctx.reader.terms(field) ?: continue
        val leafDocs = terms.docCount()
        if (leafDocs > 0) {
            docCount += leafDocs
            totalTermFreq += terms.sumTotalTermFreq().coerceAtLeast(0L)
        }
    }
    if (docCount <= 0) return null
    val avgdl = (totalTermFreq / docCount.toDouble()).toFloat().coerceAtLeast(1.0f)
    return WandFieldStats(docCount, avgdl)
}

private fun computeGlobalDocFreq(leaves: List<LeafReaderContext>, field: String, term: String): Int {
    var df = 0
    for (ctx in leaves) {
        val terms = ctx.reader.terms(field) ?: continue
        val te = terms.iterator()
        if (te.seekExact(term)) {
            df += te.docFreq()
        }
    }
    return df
}

private fun bm25IdfFloat(docFreq: Int, docCount: Int): Float =
    ln(1.0 + (docCount - docFreq + 0.5) / (docFreq + 0.5)).toFloat()

private fun bm25ScoreValue(
    idf: Float,
    freq: Float,
    normByte: Byte,
    avgdl: Float,
    k1f: Float,
    bf: Float,
): Double {
    val dl = SmallFloat.LENGTH_TABLE[normByte.toInt() and 0xFF]
    val normInverse = 1.0f / (k1f * ((1.0f - bf) + bf * dl / avgdl))
    return (idf - idf / (1.0f + freq * normInverse)).toDouble()
}

private class ResolvedClause(
    val clauseIndex: Int,
    val field: String,
    val term: String,
    val idf: Float,
    val avgdl: Float,
    val boost: Float,
) {
    val globalMaxScore: Double = (boost * idf).toDouble()
}

private class ClauseCursor(
    val spec: ResolvedClause,
    val impacts: ImpactsEnum,
    val norms: NumericDocValues?,
    val k1f: Float,
    val bf: Float,
    var curDoc: Int,
) {
    var blockUpTo: Int = -1
    var blockMaxScore: Double = spec.globalMaxScore

    fun shallowAdvance(target: Int) {
        val newUpTo = impacts.advanceShallow(target)
        blockUpTo = newUpTo
        blockMaxScore = maxBlockScore(impacts.blockImpacts())
    }

    fun scoreCurrent(docId: Int): Double {
        val freq = impacts.freq()
        val normByte = if (norms != null && norms.advanceExact(docId)) {
            norms.longValue().toByte()
        } else {
            DEFAULT_NORM_BYTE
        }
        return bm25ScoreValue(spec.boost * spec.idf, freq.toFloat(), normByte, spec.avgdl, k1f, bf)
    }

    private fun maxBlockScore(blockImpacts: List<Impact>): Double {
        if (blockImpacts.isEmpty()) return spec.globalMaxScore
        var maxScore = 0.0
        for (imp in blockImpacts) {
            val s = if (imp.freq == Int.MAX_VALUE) {
                spec.globalMaxScore
            } else {
                bm25ScoreValue(
                    spec.boost * spec.idf,
                    imp.freq.toFloat(),
                    imp.norm.toByte(),
                    spec.avgdl,
                    k1f,
                    bf,
                )
            }
            if (s > maxScore) maxScore = s
        }
        return maxScore
    }

    companion object {
        private val DEFAULT_NORM_BYTE = SmallFloat.intToByte4(1)
    }
}

/** Insertion sort ordering active cursors by `(curDoc ASC, clauseIndex ASC)`. */
private fun sortCursors(arr: Array<ClauseCursor>, count: Int) {
    for (i in 1 until count) {
        val key = arr[i]
        var j = i - 1
        while (j >= 0 && compareCursors(arr[j], key) > 0) {
            arr[j + 1] = arr[j]
            j--
        }
        arr[j + 1] = key
    }
}

private fun compareCursors(a: ClauseCursor, b: ClauseCursor): Int {
    val d = a.curDoc.compareTo(b.curDoc)
    return if (d != 0) d else a.spec.clauseIndex.compareTo(b.spec.clauseIndex)
}

private fun compactExhausted(arr: Array<ClauseCursor>, count: Int): Int {
    var write = 0
    for (i in 0 until count) {
        if (arr[i].curDoc != DocIdSetIterator.NO_MORE_DOCS) {
            arr[write++] = arr[i]
        }
    }
    return write
}

/** Fixed-capacity min-heap retaining the best [capacity] hits (root is worst: lowest score, then highest docId). */
private class ScoreDocMinHeap(private val capacity: Int) {
    private val docIds = IntArray(capacity)
    private val scores = DoubleArray(capacity)
    var size: Int = 0
        private set

    fun peekScore(): Double = scores[0]

    fun offer(docId: Int, score: Double) {
        if (size < capacity) {
            docIds[size] = docId
            scores[size] = score
            siftUp(size)
            size++
        } else if (isBetter(docId, score, docIds[0], scores[0])) {
            docIds[0] = docId
            scores[0] = score
            siftDown(0)
        }
    }

    fun toSortedList(): List<ScoreDoc> {
        if (size == 0) return emptyList()
        val list = ArrayList<ScoreDoc>(size)
        for (i in 0 until size) {
            list.add(ScoreDoc(docIds[i], scores[i].toFloat()))
        }
        list.sortWith(compareByDescending<ScoreDoc> { it.score }.thenBy { it.docId })
        return list
    }

    private fun siftUp(startIdx: Int) {
        var idx = startIdx
        val d = docIds[idx]
        val s = scores[idx]
        while (idx > 0) {
            val parent = (idx - 1) ushr 1
            if (isBetter(docIds[parent], scores[parent], d, s)) {
                docIds[idx] = docIds[parent]
                scores[idx] = scores[parent]
                idx = parent
            } else {
                break
            }
        }
        docIds[idx] = d
        scores[idx] = s
    }

    private fun siftDown(startIdx: Int) {
        var idx = startIdx
        val d = docIds[idx]
        val s = scores[idx]
        val half = size ushr 1
        while (idx < half) {
            var child = (idx shl 1) + 1
            val right = child + 1
            if (right < size && isBetter(docIds[child], scores[child], docIds[right], scores[right])) {
                child = right
            }
            if (isBetter(docIds[child], scores[child], d, s)) {
                break
            }
            docIds[idx] = docIds[child]
            scores[idx] = scores[child]
            idx = child
        }
        docIds[idx] = d
        scores[idx] = s
    }

    /** Returns `true` if `(docA, scoreA)` ranks ahead of `(docB, scoreB)`. */
    private fun isBetter(docA: Int, scoreA: Double, docB: Int, scoreB: Double): Boolean =
        scoreA > scoreB || (scoreA == scoreB && docA < docB)
}
