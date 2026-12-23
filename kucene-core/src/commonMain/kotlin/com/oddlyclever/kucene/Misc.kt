package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

private fun f32(x: Float): Float = Float.fromBits(x.toRawBits())
private fun f32(x: Double): Float = Float.fromBits(x.toFloat().toRawBits())

private fun compareUtf8Unsigned(a: String, b: String): Int {
    val ab = a.encodeToByteArray()
    val bb = b.encodeToByteArray()
    val len = minOf(ab.size, bb.size)
    for (i in 0 until len) {
        val diff = (ab[i].toInt() and 0xFF) - (bb[i].toInt() and 0xFF)
        if (diff != 0) return diff
    }
    return ab.size - bb.size
}

/**
 * Similarity providing a length-norm plateau across `[lnMin, lnMax]` plus configurable
 * [baselineTf] and [hyperbolicTf] term-frequency shaping, matching Lucene's
 * `SweetSpotSimilarity`.
 */
public open class SweetSpotSimilarity : Similarity() {
    private var lnMin: Int = 1
    private var lnMax: Int = 1
    private var lnSteep: Float = 0.5f

    private var tfBase: Float = 0.0f
    private var tfMin: Float = 0.0f

    private var tfHyperMin: Float = 0.0f
    private var tfHyperMax: Float = 2.0f
    private var tfHyperBase: Double = 1.3
    private var tfHyperXOffset: Float = 10.0f

    /** Configures the baseline and minimum cutoffs used by [baselineTf]. */
    public fun setBaselineTfFactors(base: Float, min: Float) {
        tfBase = base
        tfMin = min
    }

    /** Configures the asymptotic bounds, base, and midpoint used by [hyperbolicTf]. */
    public fun setHyperbolicTfFactors(min: Float, max: Float, base: Double, xoffset: Float) {
        tfHyperMin = min
        tfHyperMax = max
        tfHyperBase = base
        tfHyperXOffset = xoffset
    }

    /** Configures the plateau `[min, max]` and decay [steepness] used by [lengthNorm]. */
    public fun setLengthNormFactors(min: Int, max: Int, steepness: Float) {
        lnMin = min
        lnMax = max
        lnSteep = steepness
    }

    /** Computes the length normalization factor for a field containing [numTerms] tokens. */
    public open fun lengthNorm(numTerms: Int): Float {
        val diff = abs(numTerms - lnMin) + abs(numTerms - lnMax) - (lnMax - lnMin)
        val inner = f32(f32(lnSteep * diff.toFloat()) + 1.0f)
        return f32((1.0f / sqrt(inner.toDouble())).toFloat())
    }

    /** Computes the term-frequency factor; delegates to [baselineTf] by default. */
    public open fun tf(freq: Float): Float = baselineTf(freq)

    /** Baseline TF curve returning [tfBase] up to [tfMin] and `sqrt(freq + base^2 - min)` above. */
    public fun baselineTf(freq: Float): Float {
        if (freq == 0.0f) return 0.0f
        if (freq <= tfMin) return tfBase
        return f32(sqrt((freq + tfBase * tfBase - tfMin).toDouble()).toFloat())
    }

    /** Smoothly bounded hyperbolic tangent TF curve ranging from `tfHyperMin` to `tfHyperMax`. */
    public fun hyperbolicTf(freq: Float): Float {
        if (freq == 0.0f) return 0.0f
        val x = f32(freq - tfHyperXOffset).toDouble()
        val px = tfHyperBase.pow(x)
        val pmx = tfHyperBase.pow(-x)
        val tanh = (px - pmx) / (px + pmx)
        val delta = f32(((tfHyperMax - tfHyperMin) / 2.0f).toDouble().toFloat()).toDouble() * (tanh + 1.0)
        val result = f32(tfHyperMin + f32(delta.toFloat()))
        return if (result.isNaN()) tfHyperMax else result
    }

    override fun scorer(boost: Float, collection: CollectionStatistics, terms: List<TermStatistics>): SimScorer {
        var idfSum = 0.0
        for (t in terms) {
            idfSum += f32(ln((collection.docCount + 1) / (t.docFreq + 1).toDouble()) + 1.0)
        }
        val idf = f32(idfSum.toFloat())
        val normTable = FloatArray(256)
        for (i in 1 until 256) {
            normTable[i] = lengthNorm(SmallFloat.byte4ToInt(i.toByte()))
        }
        normTable[0] = f32(1.0f / normTable[255])
        val queryWeight = f32(boost * idf)
        return SimScorer { freq, norm ->
            f32(f32(tf(freq) * queryWeight) * normTable[(norm and 0xFF).toInt()])
        }
    }

    override fun toString(): String =
        "SweetSpotSimilarity(ln_min=$lnMin, ln_max=$lnMax, ln_steep=$lnSteep, " +
            "tf_base=$tfBase, tf_min=$tfMin, tf_hyper_min=$tfHyperMin, " +
            "tf_hyper_max=$tfHyperMax, tf_hyper_base=$tfHyperBase, tf_hyper_xoffset=$tfHyperXOffset)"
}

/**
 * Term statistics record returned by [HighFreqTerms.getHighFreqTerms], matching Lucene's
 * `TermStats`.
 */
public data class TermStats(
    public val field: String,
    public val term: String,
    public val docFreq: Int,
    public val totalTermFreq: Long,
) {
    override fun toString(): String =
        "TermStats: term=$term docFreq=$docFreq totalTermFreq=$totalTermFreq"
}

/**
 * Extracts top frequent terms by document frequency or total term frequency from an [IndexReader],
 * matching Lucene's `HighFreqTerms`.
 */
public object HighFreqTerms {
    /** Default maximum number of terms returned when `numTerms` is omitted (`100`). */
    public const val DEFAULT_NUMTERMS: Int = 100

    /** Comparator ordering [TermStats] ascending by [TermStats.docFreq], then field, then term. */
    public val DOC_FREQ_COMPARATOR: Comparator<TermStats> = Comparator { a, b ->
        val res = a.docFreq.compareTo(b.docFreq)
        if (res != 0) return@Comparator res
        val fieldRes = a.field.compareTo(b.field)
        if (fieldRes != 0) return@Comparator fieldRes
        compareUtf8Unsigned(a.term, b.term)
    }

    /** Comparator ordering [TermStats] ascending by [TermStats.totalTermFreq], then field, then term. */
    public val TOTAL_TERM_FREQ_COMPARATOR: Comparator<TermStats> = Comparator { a, b ->
        val res = a.totalTermFreq.compareTo(b.totalTermFreq)
        if (res != 0) return@Comparator res
        val fieldRes = a.field.compareTo(b.field)
        if (fieldRes != 0) return@Comparator fieldRes
        compareUtf8Unsigned(a.term, b.term)
    }

    private class MutableStats(var docFreq: Int, var totalTermFreq: Long)

    /**
     * Returns up to [numTerms] highest-ranked [TermStats] across [field] (or all indexed fields
     * when [field] is `null`), sorted descending according to [comparator].
     */
    public fun getHighFreqTerms(
        reader: IndexReader,
        numTerms: Int = DEFAULT_NUMTERMS,
        field: String? = null,
        comparator: Comparator<TermStats> = DOC_FREQ_COMPARATOR,
    ): List<TermStats> {
        val targetFields = if (field != null) {
            val hasField = reader.leaves().any { it.reader.terms(field) != null }
            if (!hasField) throw IllegalArgumentException("field $field not found")
            listOf(field)
        } else {
            val fieldSet = LinkedHashSet<String>()
            for (ctx in reader.leaves()) {
                for (fi in ctx.reader.fieldInfos) {
                    if (ctx.reader.terms(fi.name) != null) {
                        fieldSet.add(fi.name)
                    }
                }
            }
            if (fieldSet.isEmpty()) throw IllegalArgumentException("no fields found for this index")
            fieldSet.sorted()
        }

        if (numTerms <= 0) return emptyList()

        val pq = LucenePriorityQueue<TermStats>(numTerms) { a, b -> comparator.compare(a, b) < 0 }
        for (fieldName in targetFields) {
            val termMap = HashMap<String, MutableStats>()
            for (ctx in reader.leaves()) {
                val terms = ctx.reader.terms(fieldName) ?: continue
                val te = terms.iterator()
                while (true) {
                    val t = te.next() ?: break
                    val df = te.docFreq()
                    val ttf = te.totalTermFreq()
                    val acc = termMap[t]
                    if (acc == null) {
                        termMap[t] = MutableStats(df, ttf)
                    } else {
                        acc.docFreq += df
                        acc.totalTermFreq = if (acc.totalTermFreq < 0L || ttf < 0L) -1L else acc.totalTermFreq + ttf
                    }
                }
            }
            val sortedTerms = termMap.keys.sortedWith(::compareUtf8Unsigned)
            for (t in sortedTerms) {
                val acc = termMap.getValue(t)
                val ts = TermStats(fieldName, t, acc.docFreq, acc.totalTermFreq)
                if (pq.size < numTerms) {
                    pq.add(ts)
                } else if (comparator.compare(pq.top()!!, ts) < 0) {
                    pq.pop()
                    pq.add(ts)
                }
            }
        }

        val count = pq.size
        val result = arrayOfNulls<TermStats>(count)
        for (idx in count - 1 downTo 0) {
            result[idx] = pq.pop()
        }
        return result.filterNotNull()
    }
}

/**
 * Holds descriptive statistics accumulated across a doc-values field, matching Lucene's
 * `DocValuesStats`.
 */
public abstract class DocValuesStats<T>(
    /** Field name summarized by this instance. */
    public val field: String,
    initialMin: T,
    initialMax: T,
) {
    /** Number of matched documents having at least one value in [field]. */
    public var count: Int = 0
        protected set

    /** Number of matched documents missing a value in [field]. */
    public var missing: Int = 0
        protected set

    /** Minimum observed value (undefined when [count] is `0`). */
    public var min: T = initialMin
        protected set

    /** Maximum observed value (undefined when [count] is `0`). */
    public var max: T = initialMax
        protected set

    /** Binds segment doc-values cursor, returning `true` if [field] exists in [context]. */
    internal abstract fun init(context: LeafReaderContext): Boolean

    /** Checks whether local [doc] holds a value in [field]. */
    internal abstract fun hasValue(doc: Int): Boolean

    /** Reads local [doc]'s value(s) assuming [hasValue] returned `true` and updates stats. */
    internal abstract fun doAccumulate(count: Int)

    internal fun accumulate(doc: Int) {
        if (hasValue(doc)) {
            count++
            doAccumulate(count)
        } else {
            missing++
        }
    }

    internal fun addMissing() {
        missing++
    }

    /** Merges statistics collected on another shard or segment into this instance. */
    public open fun merge(other: DocValuesStats<T>) {
        count += other.count
        missing += other.missing
        if (other.min != null && (min == null || compareValues(other.min, min) < 0)) {
            min = other.min
        }
        if (other.max != null && (max == null || compareValues(other.max, max) > 0)) {
            max = other.max
        }
    }

    internal open fun compareValues(a: T, b: T): Int {
        @Suppress("UNCHECKED_CAST")
        return (a as Comparable<Any>).compareTo(b as Any)
    }

    /** Base statistics for single-valued numeric doc values (longs and doubles). */
    public abstract class NumericDocValuesStats<T : Number>(
        field: String,
        initialMin: T,
        initialMax: T,
    ) : DocValuesStats<T>(field, initialMin, initialMax) {
        /** Arithmetic mean across observed values. */
        public var mean: Double = 0.0
            protected set

        protected var varianceAcc: Double = 0.0
        protected var ndv: NumericDocValues? = null

        override fun init(context: LeafReaderContext): Boolean {
            ndv = context.reader.numericDocValues(field)
            return ndv != null
        }

        override fun hasValue(doc: Int): Boolean = ndv?.advanceExact(doc) == true

        /** Population variance (`0.0` when [count] is zero). */
        public fun variance(): Double = if (count > 0) varianceAcc / count.toDouble() else 0.0

        /** Population standard deviation (`sqrt(variance())`). */
        public fun stdev(): Double = sqrt(variance())

        /** Sum of observed values. */
        public abstract fun sum(): T

        protected fun mergeNumeric(other: NumericDocValuesStats<T>) {
            missing += other.missing
            if (other.count == 0) return
            if (count == 0) {
                count = other.count
                min = other.min
                max = other.max
                mean = other.mean
                varianceAcc = other.varianceAcc
                return
            }
            val totalCount = count + other.count
            val combinedMean = (sum().toDouble() + other.sum().toDouble()) / totalCount.toDouble()
            val targetDelta = mean - combinedMean
            val sourceDelta = other.mean - combinedMean
            varianceAcc += other.varianceAcc +
                targetDelta * targetDelta * count.toDouble() +
                sourceDelta * sourceDelta * other.count.toDouble()
            mean = combinedMean
            count = totalCount
            if (compareValues(other.min, min) < 0) min = other.min
            if (compareValues(other.max, max) > 0) max = other.max
        }
    }

    /** Statistics over a single-value 64-bit integer doc-values field. */
    public class LongDocValuesStats(field: String) :
        NumericDocValuesStats<Long>(field, Long.MAX_VALUE, Long.MIN_VALUE) {
        private var sumValue: Long = 0L

        override fun doAccumulate(count: Int) {
            val v = ndv!!.longValue()
            if (v > max) max = v
            if (v < min) min = v
            sumValue += v
            val oldMean = mean
            mean += (v - mean) / count.toDouble()
            varianceAcc += (v - mean) * (v - oldMean)
        }

        override fun sum(): Long = sumValue

        override fun merge(other: DocValuesStats<Long>) {
            val o = other as LongDocValuesStats
            mergeNumeric(o)
            sumValue += o.sumValue
        }
    }

    /** Statistics over a single-value 64-bit floating-point doc-values field. */
    public class DoubleDocValuesStats(field: String) :
        NumericDocValuesStats<Double>(field, Double.MAX_VALUE, Double.MIN_VALUE) {
        private var sumValue: Double = 0.0

        override fun doAccumulate(count: Int) {
            val v = Double.fromBits(ndv!!.longValue())
            if (v.compareTo(max) > 0) max = v
            if (v.compareTo(min) < 0) min = v
            sumValue += v
            val oldMean = mean
            mean += (v - mean) / count.toDouble()
            varianceAcc += (v - mean) * (v - oldMean)
        }

        override fun sum(): Double = sumValue

        override fun merge(other: DocValuesStats<Double>) {
            val o = other as DoubleDocValuesStats
            mergeNumeric(o)
            sumValue += o.sumValue
        }
    }

    /** Base statistics for sorted-numeric (multi-valued) doc values fields. */
    public abstract class SortedNumericDocValuesStats<T : Number>(
        field: String,
        initialMin: T,
        initialMax: T,
    ) : DocValuesStats<T>(field, initialMin, initialMax) {
        /** Total number of individual values seen across all documents. */
        public var valuesCount: Long = 0L
            protected set

        /** Arithmetic mean across all values. */
        public var mean: Double = 0.0
            protected set

        protected var varianceAcc: Double = 0.0
        protected var sndv: SortedNumericDocValues? = null

        override fun init(context: LeafReaderContext): Boolean {
            sndv = context.reader.sortedNumericDocValues(field)
            return sndv != null
        }

        override fun hasValue(doc: Int): Boolean = sndv?.advanceExact(doc) == true

        /** Variance (`varianceAcc / count` when [count] is positive, `0.0` otherwise, matching Lucene). */
        public fun variance(): Double = if (count > 0) varianceAcc / count.toDouble() else 0.0

        /** Standard deviation (`sqrt(variance())`). */
        public fun stdev(): Double = sqrt(variance())

        /** Sum across all values. */
        public abstract fun sum(): T

        protected fun mergeSortedNumeric(other: SortedNumericDocValuesStats<T>) {
            missing += other.missing
            if (other.count == 0) return
            if (count == 0) {
                count = other.count
                min = other.min
                max = other.max
                mean = other.mean
                varianceAcc = other.varianceAcc
                valuesCount = other.valuesCount
                return
            }
            val totalValuesCount = valuesCount + other.valuesCount
            val combinedMean = (sum().toDouble() + other.sum().toDouble()) / totalValuesCount.toDouble()
            val targetDelta = mean - combinedMean
            val sourceDelta = other.mean - combinedMean
            varianceAcc += other.varianceAcc +
                targetDelta * targetDelta * valuesCount.toDouble() +
                sourceDelta * sourceDelta * other.valuesCount.toDouble()
            mean = combinedMean
            valuesCount = totalValuesCount
            count += other.count
            if (compareValues(other.min, min) < 0) min = other.min
            if (compareValues(other.max, max) > 0) max = other.max
        }
    }

    /** Statistics over a sorted-numeric 64-bit integer doc-values field. */
    public class SortedLongDocValuesStats(field: String) :
        SortedNumericDocValuesStats<Long>(field, Long.MAX_VALUE, Long.MIN_VALUE) {
        private var sumValue: Long = 0L

        override fun doAccumulate(count: Int) {
            for (v in sndv!!.longValues()) {
                if (v > max) max = v
                if (v < min) min = v
                sumValue += v
                val oldMean = mean
                valuesCount++
                mean += (v - mean) / valuesCount.toDouble()
                varianceAcc += (v - mean) * (v - oldMean)
            }
        }

        override fun sum(): Long = sumValue

        override fun merge(other: DocValuesStats<Long>) {
            val o = other as SortedLongDocValuesStats
            mergeSortedNumeric(o)
            sumValue += o.sumValue
        }
    }

    /** Statistics over a sorted-numeric 64-bit floating-point doc-values field. */
    public class SortedDoubleDocValuesStats(field: String) :
        SortedNumericDocValuesStats<Double>(field, Double.MAX_VALUE, Double.MIN_VALUE) {
        private var sumValue: Double = 0.0

        override fun doAccumulate(count: Int) {
            for (bits in sndv!!.longValues()) {
                val v = Double.fromBits(bits)
                if (v.compareTo(max) > 0) max = v
                if (v.compareTo(min) < 0) min = v
                sumValue += v
                val oldMean = mean
                valuesCount++
                mean += (v - mean) / valuesCount.toDouble()
                varianceAcc += (v - mean) * (v - oldMean)
            }
        }

        override fun sum(): Double = sumValue

        override fun merge(other: DocValuesStats<Double>) {
            val o = other as SortedDoubleDocValuesStats
            mergeSortedNumeric(o)
            sumValue += o.sumValue
        }
    }

    /** Statistics over a single-value sorted string doc-values field using unsigned UTF-8 order. */
    public open class SortedDocValuesStats(field: String) :
        DocValuesStats<String?>(field, null, null) {
        private var sdv: SortedDocValues? = null

        override fun init(context: LeafReaderContext): Boolean {
            sdv = context.reader.sortedDocValues(field)
            return sdv != null
        }

        override fun hasValue(doc: Int): Boolean = sdv?.advanceExact(doc) == true

        override fun compareValues(a: String?, b: String?): Int {
            if (a == null && b == null) return 0
            if (a == null) return -1
            if (b == null) return 1
            return compareUtf8Unsigned(a, b)
        }

        override fun doAccumulate(count: Int) {
            val v = sdv!!.stringValue()
            if (max == null || compareUtf8Unsigned(v, max!!) > 0) max = v
            if (min == null || compareUtf8Unsigned(v, min!!) < 0) min = v
        }
    }

    /** Statistics over a multi-value sorted-set string doc-values field using unsigned UTF-8 order. */
    public open class SortedSetDocValuesStats(field: String) :
        DocValuesStats<String?>(field, null, null) {
        private var ssdv: SortedSetDocValues? = null

        override fun init(context: LeafReaderContext): Boolean {
            ssdv = context.reader.sortedSetDocValues(field)
            return ssdv != null
        }

        override fun hasValue(doc: Int): Boolean = ssdv?.advanceExact(doc) == true

        override fun compareValues(a: String?, b: String?): Int {
            if (a == null && b == null) return 0
            if (a == null) return -1
            if (b == null) return 1
            return compareUtf8Unsigned(a, b)
        }

        override fun doAccumulate(count: Int) {
            for (v in ssdv!!.stringValues()) {
                if (max == null || compareUtf8Unsigned(v, max!!) > 0) max = v
                if (min == null || compareUtf8Unsigned(v, min!!) < 0) min = v
            }
        }
    }
}

/**
 * Collects [DocValuesStats] over documents matching a [Query] as a [SimpleCollector], matching
 * Lucene's `DocValuesStatsCollector`.
 */
public class DocValuesStatsCollector(
    /** The [DocValuesStats] instance populated as matching documents are collected. */
    public val stats: DocValuesStats<*>,
) : SimpleCollector() {
    private var hasField: Boolean = false

    override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE_NO_SCORES

    override fun doSetNextReader(context: LeafReaderContext) {
        hasField = stats.init(context)
    }

    override fun collect(doc: Int) {
        if (hasField) {
            stats.accumulate(doc)
        } else {
            stats.addMissing()
        }
    }

    public companion object {
        /** Evaluates [query] on [searcher], accumulates [stats] across all matching docs, and returns it. */
        public fun <T, S : DocValuesStats<T>> collect(
            searcher: IndexSearcher,
            query: Query,
            stats: S,
        ): S {
            searcher.search(query, DocValuesStatsCollector(stats))
            return stats
        }
    }
}

/**
 * [CollectorManager] creating per-slice [DocValuesStatsCollector]s and merging their
 * [DocValuesStats], matching Apache Lucene's `DocValuesStatsCollectorManager`.
 */
public class DocValuesStatsCollectorManager<T, S : DocValuesStats<T>>(
    private val statsSupplier: () -> S,
) : CollectorManager<DocValuesStatsCollector, S> {
    override fun newCollector(): DocValuesStatsCollector =
        DocValuesStatsCollector(statsSupplier())

    @Suppress("UNCHECKED_CAST")
    override fun reduce(collectors: Collection<DocValuesStatsCollector>): S {
        val merged = statsSupplier()
        for (collector in collectors) {
            merged.merge(collector.stats as S)
        }
        return merged
    }
}

/**
 * Search hit paired with the grouping [key] used by [DiversifiedTopDocsCollector], matching
 * Lucene's `DiversifiedTopDocsCollector.ScoreDocKey`.
 */
public data class ScoreDocKey(
    public val docId: Int,
    public val score: Double,
    public val key: Long,
)

/**
 * Top diversified search results returned by [DiversifiedTopDocsCollector.collect] and
 * [DiversifiedTopDocsCollector.topDocs].
 */
public data class DiversifiedTopDocs(
    public val totalHits: Int,
    public val scoreDocs: List<ScoreDocKey>,
)

/**
 * Collects top [numHits] documents matching a query while capping results per grouping key to at
 * most [maxHitsPerKey], evicting low-scoring candidates from over-represented groups in a single
 * pass, matching Lucene's `DiversifiedTopDocsCollector`.
 */
public open class DiversifiedTopDocsCollector(
    public val numHits: Int,
    public val maxHitsPerKey: Int,
    private val keySource: (LeafReaderContext) -> NumericDocValues?,
) : SimpleCollector() {
    init {
        require(numHits >= 0) { "numHits must be non-negative, got $numHits" }
        require(maxHitsPerKey >= 1) { "maxHitsPerKey must be >= 1, got $maxHitsPerKey" }
    }

    /** Total number of matching documents observed during collection. */
    public var totalHits: Int = 0
        private set

    private var docBase: Int = 0
    private var scorer: Scorable? = null
    private var keys: NumericDocValues? = null
    private var globalQueue: ScoreDocKeyHeap = ScoreDocKeyHeap(numHits)
    private val perKeyQueues: HashMap<Long, ScoreDocKeyHeap> = HashMap()
    private val spareQueues: ArrayList<ScoreDocKeyHeap> = ArrayList()

    private fun reset() {
        totalHits = 0
        docBase = 0
        scorer = null
        keys = null
        globalQueue = ScoreDocKeyHeap(numHits)
        perKeyQueues.clear()
        spareQueues.clear()
    }

    override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE

    override fun doSetNextReader(context: LeafReaderContext) {
        docBase = context.docBase
        keys = keySource(context)
    }

    override fun setScorer(scorer: Scorable) {
        this.scorer = scorer
    }

    override fun collect(doc: Int) {
        totalHits++
        if (numHits == 0) return
        val globalDoc = docBase + doc
        val floatScore = f32(scorer?.score() ?: 0f).toDouble()
        val topEl = globalQueue.top()
        if (globalQueue.size < numHits || (topEl != null && !isWorse(globalDoc, floatScore, topEl))) {
            val ndv = keys
            val key = if (ndv != null && ndv.advanceExact(doc)) ndv.longValue() else 0L
            val addition = ScoreDocKey(globalDoc, floatScore, key)
            val thisKeyQ = perKeyQueues.getOrPut(key) {
                if (spareQueues.isNotEmpty()) spareQueues.removeAt(spareQueues.size - 1) else ScoreDocKeyHeap(maxHitsPerKey)
            }
            val perKeyOverflow = thisKeyQ.insertWithOverflow(addition)
            if (perKeyOverflow !== addition) {
                if (perKeyOverflow == null) {
                    val globalOverflow = globalQueue.insertWithOverflow(addition)
                    if (globalOverflow != null) {
                        val gq = perKeyQueues.getValue(globalOverflow.key)
                        gq.pop()
                        if (gq.size == 0) {
                            perKeyQueues.remove(globalOverflow.key)
                            spareQueues.add(gq)
                        }
                    }
                } else {
                    globalQueue.remove(perKeyOverflow)
                    globalQueue.add(addition)
                }
            }
        }
    }

    /** Returns the currently collected diversified top hits ordered descending by score. */
    public fun topDocs(): DiversifiedTopDocs {
        if (numHits == 0 || globalQueue.size == 0) {
            return DiversifiedTopDocs(totalHits = totalHits, scoreDocs = emptyList())
        }
        val ordered = globalQueue.snapshot().sortedWith(
            compareByDescending<ScoreDocKey> { it.score.toFloat() }.thenBy { it.docId },
        )
        return DiversifiedTopDocs(totalHits = totalHits, scoreDocs = ordered)
    }

    /** Evaluates [query] via [searcher] and returns diversified top results ordered descending by score. */
    public fun collect(searcher: IndexSearcher, query: Query): DiversifiedTopDocs {
        reset()
        searcher.search(query, this)
        return topDocs()
    }

    private class ScoreDocKeyHeap(private val maxSize: Int) {
        private val heap = arrayOfNulls<ScoreDocKey>(if (maxSize == 0) 2 else maxSize + 1)
        var size: Int = 0
            private set

        fun top(): ScoreDocKey? = if (size == 0) null else heap[1]

        fun snapshot(): List<ScoreDocKey> = (1..size).map { heap[it]!! }

        fun add(element: ScoreDocKey): ScoreDocKey {
            size++
            heap[size] = element
            upHeap(size)
            return heap[1]!!
        }

        fun insertWithOverflow(element: ScoreDocKey): ScoreDocKey? {
            if (size < maxSize) {
                add(element)
                return null
            }
            val topEl = heap[1] ?: return element
            if (!isWorse(element.docId, element.score, topEl)) {
                heap[1] = element
                downHeap(1)
                return topEl
            }
            return element
        }

        fun pop(): ScoreDocKey? {
            if (size == 0) return null
            val result = heap[1]
            heap[1] = heap[size]
            heap[size] = null
            size--
            downHeap(1)
            return result
        }

        fun remove(element: ScoreDocKey): Boolean {
            for (i in 1..size) {
                if (heap[i] == element) {
                    heap[i] = heap[size]
                    heap[size] = null
                    size--
                    if (i <= size) {
                        val orig = i
                        if (!upHeap(i) || i == orig) {
                            downHeap(i)
                        }
                    }
                    return true
                }
            }
            return false
        }

        private fun lessThan(a: ScoreDocKey, b: ScoreDocKey): Boolean =
            if (a.score == b.score) a.docId > b.docId else a.score < b.score

        private fun upHeap(origPos: Int): Boolean {
            var i = origPos
            val node = heap[i]!!
            var j = i ushr 1
            while (j > 0 && lessThan(node, heap[j]!!)) {
                heap[i] = heap[j]
                i = j
                j = j ushr 1
            }
            heap[i] = node
            return i != origPos
        }

        private fun downHeap(start: Int) {
            var i = start
            val node = heap[i] ?: return
            var j = i shl 1
            var k = j + 1
            if (k <= size && lessThan(heap[k]!!, heap[j]!!)) j = k
            while (j <= size && lessThan(heap[j]!!, node)) {
                heap[i] = heap[j]
                i = j
                j = i shl 1
                k = j + 1
                if (k <= size && lessThan(heap[k]!!, heap[j]!!)) j = k
            }
            heap[i] = node
        }
    }

    public companion object {
        private fun isWorse(docId: Int, score: Double, than: ScoreDocKey): Boolean =
            if (score == than.score) docId > than.docId else score < than.score

        /** Creates a [DiversifiedTopDocsCollector] grouping by numeric doc-values [field]. */
        public fun byNumericField(
            numHits: Int,
            maxHitsPerKey: Int,
            field: String,
        ): DiversifiedTopDocsCollector =
            DiversifiedTopDocsCollector(numHits, maxHitsPerKey) { ctx -> ctx.reader.numericDocValues(field) }
    }
}

/**
 * [CollectorManager] reducing per-slice [DiversifiedTopDocsCollector] results while enforcing
 * [maxHitsPerKey] globally across slices, matching Apache Lucene's `DiversifiedTopDocsCollectorManager`.
 */
public abstract class DiversifiedTopDocsCollectorManager<C : DiversifiedTopDocsCollector>(
    public val numHits: Int,
    public val maxHitsPerKey: Int,
) : CollectorManager<C, DiversifiedTopDocs> {
    init {
        require(numHits >= 0) { "numHits must be non-negative, got $numHits" }
        require(maxHitsPerKey >= 1) { "maxHitsPerKey must be >= 1, got $maxHitsPerKey" }
    }

    override fun reduce(collectors: Collection<C>): DiversifiedTopDocs {
        var totalHits = 0
        val allDocs = ArrayList<ScoreDocKey>()
        for (c in collectors) {
            val td = c.topDocs()
            totalHits += td.totalHits
            allDocs.addAll(td.scoreDocs)
        }
        allDocs.sortWith(compareByDescending<ScoreDocKey> { it.score.toFloat() }.thenBy { it.docId })
        val keyCounts = HashMap<Long, Int>()
        val result = ArrayList<ScoreDocKey>(minOf(numHits, allDocs.size))
        for (sdk in allDocs) {
            if (result.size == numHits) break
            val count = keyCounts[sdk.key] ?: 0
            if (count < maxHitsPerKey) {
                result.add(sdk)
                keyCounts[sdk.key] = count + 1
            }
        }
        return DiversifiedTopDocs(totalHits = totalHits, scoreDocs = result)
    }

    public companion object {
        /** Creates a [DiversifiedTopDocsCollectorManager] grouping by numeric doc-values [field]. */
        public fun byNumericField(
            numHits: Int,
            maxHitsPerKey: Int,
            field: String,
        ): DiversifiedTopDocsCollectorManager<DiversifiedTopDocsCollector> =
            object : DiversifiedTopDocsCollectorManager<DiversifiedTopDocsCollector>(numHits, maxHitsPerKey) {
                override fun newCollector(): DiversifiedTopDocsCollector =
                    DiversifiedTopDocsCollector.byNumericField(numHits, maxHitsPerKey, field)
            }
    }
}

/**
 * Simple debug wrapper around [wrappedQuery] that behaves identically while prepending [description]
 * to [toString], matching Apache Lucene's `HumanReadableQuery`.
 */
public class HumanReadableQuery(
    public val wrappedQuery: Query,
    public val description: String,
) : Query {
    /** Scores as the wrapped query; the description only labels it. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.createWeight(wrappedQuery, scoreMode, boost)

    /** The wrapped query, as Lucene's `HumanReadableQuery.rewrite` returns it: the description is dropped. */
    override fun rewrite(searcher: IndexSearcher): Query = wrappedQuery

    /** Visits the wrapped query, as Lucene's `HumanReadableQuery.visit` does. */
    override fun visit(visitor: QueryVisitor): Unit = wrappedQuery.visit(visitor)


    override fun toString(): String = "$description:$wrappedQuery"

    override fun equals(other: Any?): Boolean =
        other is HumanReadableQuery && wrappedQuery == other.wrappedQuery

    override fun hashCode(): Int = 31 * "HumanReadableQuery".hashCode() + wrappedQuery.hashCode()
}

/**
 * Interface for tracking collector memory allocations, matching Apache Lucene's `MemoryTracker`.
 */
public interface MemoryTracker {
    /** Adds [bytes] (positive or negative delta) to tracked memory usage. */
    public fun updateBytes(bytes: Long)

    /** Returns the currently tracked memory usage in bytes. */
    public fun getBytes(): Long
}

/**
 * Default [MemoryTracker] tracking memory usage against [memoryLimit] bytes, matching Apache Lucene's
 * `CollectorMemoryTracker`.
 */
public class CollectorMemoryTracker(
    public val name: String,
    public val memoryLimit: Long,
) : MemoryTracker {
    private var memoryUsage: Long = 0L

    override fun updateBytes(bytes: Long) {
        val current = memoryUsage + bytes
        if (current > memoryLimit) {
            throw IllegalStateException("Memory limit exceeded for $name")
        }
        if (current < 0L) {
            throw IllegalStateException("Illegal Memory State for $name")
        }
        memoryUsage = current
    }

    override fun getBytes(): Long = memoryUsage
}

/**
 * Collects matching document IDs into a [FixedBitSet] while reporting allocations to [tracker],
 * matching Apache Lucene's `MemoryAccountingBitsetCollector`.
 */
public class MemoryAccountingBitsetCollector(
    public val tracker: CollectorMemoryTracker,
) : SimpleCollector() {
    /** Accumulated matching bits indexed relative to [minDocBase]. */
    public var bitSet: FixedBitSet = FixedBitSet(0)
        private set

    private var length: Int = 0
    private var docBase: Int = 0

    /** Lowest segment `docBase` observed during collection, or [Int.MAX_VALUE] before collection. */
    public var minDocBase: Int = Int.MAX_VALUE
        private set

    private var maxDocEnd: Int = 0

    /** Highest relative bit index set in [bitSet], or `-1` if no document has been collected. */
    public var highestSetBit: Int = -1
        private set

    init {
        tracker.updateBytes(ramBytesUsed(bitSet))
    }

    override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE_NO_SCORES

    override fun doSetNextReader(context: LeafReaderContext): Unit = setNextReader(context)

    /** Prepares collection for segment [context], growing [bitSet] and charging [tracker] if needed. */
    public fun setNextReader(context: LeafReaderContext) {
        docBase = context.docBase
        val docEnd = docBase + context.reader.maxDoc
        minDocBase = minOf(minDocBase, docBase)
        maxDocEnd = maxOf(maxDocEnd, docEnd)
        length = maxDocEnd - minDocBase

        if (length > bitSet.numBits) {
            val newBitSet = FixedBitSet(length)
            var b = bitSet.nextSetBit(0)
            while (b != -1) {
                newBitSet.set(b)
                b = bitSet.nextSetBit(b + 1)
            }
            val delta = ramBytesUsed(newBitSet) - ramBytesUsed(bitSet)
            if (delta != 0L) {
                tracker.updateBytes(delta)
            }
            bitSet = newBitSet
        }
    }

    /** Records segment-local document [doc] (must arrive in strictly ascending order across segments). */
    override fun collect(doc: Int) {
        val local = docBase - minDocBase + doc
        require(local > highestSetBit) {
            "collect() must receive docs in strictly ascending order; got local=$local after highestSetBit=$highestSetBit"
        }
        bitSet.set(local)
        highestSetBit = local
    }

    /** Convenience helper collecting all matches of [query] across [searcher]'s leaves and returning [bitSet]. */
    public fun collect(searcher: IndexSearcher, query: Query): FixedBitSet {
        val scores = searcher.matchingScores(query)
        for (ctx in searcher.leaves) {
            setNextReader(ctx)
            for (local in 0 until ctx.reader.maxDoc) {
                if ((ctx.docBase + local) in scores) {
                    collect(local)
                }
            }
        }
        return bitSet
    }

    private companion object {
        fun ramBytesUsed(bits: FixedBitSet): Long =
            40L + (((bits.numBits + 63) ushr 6).toLong() * 8L)
    }
}

/**
 * [CollectorManager] collecting matching documents into a memory-tracked [FixedBitSet], matching
 * Apache Lucene's misc `MemoryAccountingBitsetCollectorManager`.
 */
public class MemoryAccountingBitsetCollectorManager(
    /** Shared tracker bounded by `memoryLimit` bytes. */
    public val tracker: CollectorMemoryTracker,
) : CollectorManager<MemoryAccountingBitsetCollector, MemoryAccountingBitsetCollectorManager.Result> {
    override fun newCollector(): MemoryAccountingBitsetCollector =
        MemoryAccountingBitsetCollector(tracker)

    /**
     * Merges the collectors' bits into one set sized to the highest match (at least one bit), charging it to
     * [tracker], as Lucene's `MemoryAccountingBitsetCollectorManager.reduce` does.
     */
    override fun reduce(collectors: Collection<MemoryAccountingBitsetCollector>): Result {
        var size = 0
        for (c in collectors) if (c.highestSetBit >= 0) size = maxOf(size, c.minDocBase + c.highestSetBit + 1)
        val merged = FixedBitSet(maxOf(1, size))
        tracker.updateBytes(40L + (((merged.numBits + 63) ushr 6).toLong() * 8L))
        for (c in collectors) if (c.highestSetBit >= 0) FixedBitSet.orRange(c.bitSet, 0, merged, c.minDocBase, c.highestSetBit + 1)
        return Result(merged, tracker.getBytes())
    }

    /** The merged matches and the tracker's total bytes after merging, like Lucene's `MemoryAccountingBitsetCollectorManager.Result`. */
    public data class Result(
        /** Every matching document, by global doc ID. */
        public val bitSet: FixedBitSet,
        /** Bytes the tracker had accounted once the merged set was charged. */
        public val totalBytesUsed: Long,
    )
}

/**
 * Document frequency and total term occurrence count for `[field]:[term]`, produced by [GetTermInfo].
 */
public data class TermInfo(
    public val field: String,
    public val term: String,
    public val docFreq: Int,
    public val totalTermFreq: Long,
) {
    /** Formats this record in the style of Lucene's `GetTermInfo.getTermInfo` output. */
    public fun format(): String = "$field:$term \t totalTF = $totalTermFreq \t doc freq = $docFreq"
}

/**
 * Retrieves document frequency and total term occurrence count for a term across an [IndexReader],
 * matching Apache Lucene's `GetTermInfo`.
 */
public object GetTermInfo {
    /** Computes [TermInfo] for `[field]:[term]` across [reader]. */
    public fun getTermInfo(reader: IndexReader, field: String, term: String): TermInfo {
        var df = 0
        var totalTf = 0L
        for (ctx in reader.leaves()) {
            val terms = ctx.reader.terms(field) ?: continue
            val te = terms.iterator()
            if (te.seekExact(term)) {
                df += te.docFreq()
                val ttf = te.totalTermFreq()
                if (ttf >= 0L) totalTf += ttf
            }
        }
        return TermInfo(field = field, term = term, docFreq = df, totalTermFreq = totalTf)
    }
}
