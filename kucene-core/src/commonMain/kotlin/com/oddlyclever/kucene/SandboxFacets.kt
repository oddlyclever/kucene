package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocValues
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.TaxonomyReader

/**
 * Hierarchical path of non-empty string components identifying a facet category or label, matching
 * Apache Lucene's `org.apache.lucene.facet.taxonomy.FacetLabel`.
 */
public class FacetLabel(
    /** Ordered path components from dimension down to leaf category. */
    public val components: List<String>,
) : Comparable<FacetLabel> {
    /** Creates a [FacetLabel] from vararg path [components]. */
    public constructor(vararg components: String) : this(components.toList())

    init {
        for (component in components) {
            require(component.isNotEmpty()) { "empty or null components not allowed: $components" }
        }
    }

    /** Number of components in this facet label. */
    public val length: Int
        get() = components.size

    /** Returns a prefix [FacetLabel] containing the first [length] components. */
    public fun subpath(length: Int): FacetLabel {
        require(length in 0..this.length) {
            "length $length out of bounds for FacetLabel of length ${this.length}"
        }
        return FacetLabel(components.subList(0, length).toList())
    }

    /** Returns the final component of a non-empty [FacetLabel]. */
    public fun lastComponent(): String {
        require(components.isNotEmpty()) { "FacetLabel is empty" }
        return components[components.size - 1]
    }

    override fun compareTo(other: FacetLabel): Int {
        val minLen = minOf(length, other.length)
        for (i in 0 until minLen) {
            val cmp = components[i].compareTo(other.components[i])
            if (cmp != 0) return cmp
        }
        return length.compareTo(other.length)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is FacetLabel && components == other.components)

    override fun hashCode(): Int = components.hashCode()

    /**
     * Returns a 64-bit polynomial hash of this label's components, matching Apache Lucene's
     * `FacetLabel.longHashCode()`.
     */
    public fun longHashCode(): Long {
        if (length == 0) return 0L
        var hash = length.toLong()
        for (component in components) {
            hash = hash * 65599L + component.hashCode().toLong()
        }
        return hash
    }

    override fun toString(): String = "FacetLabel: $components"
}

/**
 * Maps facet ordinals produced during sandbox collection back to [FacetLabel]s, matching Apache
 * Lucene's `org.apache.lucene.sandbox.facet.labels.OrdToLabel`.
 */
public interface OrdToLabel {
    /** Returns the [FacetLabel] for [ordinal], or `null` if unknown or out of bounds. */
    public fun getLabel(ordinal: Int): FacetLabel?

    /** Returns [FacetLabel]s corresponding to each ordinal in [ordinals]. */
    public fun getLabels(ordinals: IntArray): Array<FacetLabel?> =
        Array(ordinals.size) { i -> getLabel(ordinals[i]) }
}

/**
 * Maps [FacetLabel]s to facet ordinals for lookup against recorded facet counts, matching Apache
 * Lucene's `org.apache.lucene.sandbox.facet.labels.LabelToOrd`.
 */
public interface LabelToOrd {
    /** Returns the ordinal for [facetLabel], or [INVALID_ORD] if absent. */
    public fun getOrd(facetLabel: FacetLabel): Int

    /** Returns an array of ordinals corresponding to [facetLabels]. */
    public fun getOrds(facetLabels: Array<FacetLabel>): IntArray =
        IntArray(facetLabels.size) { i -> getOrd(facetLabels[i]) }

    public companion object {
        /** Sentinel ordinal returned when a label has no ordinal in this mapping. */
        public const val INVALID_ORD: Int = -1
    }
}

/**
 * [OrdToLabel] mapping ordinal indices `0..<ranges.size` to each range's label, matching Apache
 * Lucene's `org.apache.lucene.sandbox.facet.labels.RangeOrdToLabel`.
 */
public open class RangeOrdToLabel(
    ranges: List<FacetRange>,
) : OrdToLabel {
    /** Vararg convenience constructor matching Lucene's `RangeOrdToLabel(Range...)`. */
    public constructor(vararg ranges: FacetRange) : this(ranges.toList())

    private val labels: List<String> = ranges.map { it.label }

    override fun getLabel(ordinal: Int): FacetLabel? =
        if (ordinal in labels.indices) FacetLabel(labels[ordinal]) else null
}

/**
 * Stream of integer facet ordinals terminated by [NO_MORE_ORDS], matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.iterators.OrdinalIterator`.
 */
public interface OrdinalIterator {
    /** Returns the next facet ordinal, or [NO_MORE_ORDS] once exhausted. */
    public fun nextOrd(): Int

    /** Consumes all remaining ordinals into an [IntArray]. */
    public fun toArray(): IntArray {
        val result = ArrayList<Int>()
        while (true) {
            val ord = nextOrd()
            if (ord == NO_MORE_ORDS) break
            result.add(ord)
        }
        return result.toIntArray()
    }

    public companion object {
        /** Sentinel returned by [nextOrd] when no more ordinals remain. */
        public const val NO_MORE_ORDS: Int = -1

        /** Empty [OrdinalIterator] that immediately returns [NO_MORE_ORDS]. */
        public val EMPTY: OrdinalIterator = object : OrdinalIterator {
            override fun nextOrd(): Int = NO_MORE_ORDS
        }

        /**
         * Wraps [source] as an [OrdinalIterator], skipping entries equal to [NO_MORE_ORDS] until the
         * end of [source] is reached.
         */
        public fun fromArray(source: IntArray): OrdinalIterator = object : OrdinalIterator {
            private var cursor = 0

            override fun nextOrd(): Int {
                while (cursor < source.size) {
                    val ord = source[cursor++]
                    if (ord != NO_MORE_ORDS) {
                        return ord
                    }
                }
                return NO_MORE_ORDS
            }
        }
    }
}

/**
 * Supplies reusable [Comparable] ranking keys for facet ordinals during sorting and top-N
 * selection, matching Apache Lucene's `org.apache.lucene.sandbox.facet.iterators.ComparableSupplier`.
 */
public interface ComparableSupplier<T : Comparable<T>> {
    /** Updates [reuse] in place to represent ordinal [ord]. */
    public fun reuseComparable(ord: Int, reuse: T)

    /** Allocates a new [Comparable] instance representing ordinal [ord]. */
    public fun createComparable(ord: Int): T
}

/**
 * Delegating [OrdinalIterator] that counts yielded ordinals, matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.iterators.LengthOrdinalIterator`.
 */
public class LengthOrdinalIterator(
    private val delegate: OrdinalIterator,
) : OrdinalIterator {
    private var complete = false
    private var count = 0

    /**
     * Returns the total number of ordinals yielded once the iterator has returned
     * [OrdinalIterator.NO_MORE_ORDS].
     */
    public fun length(): Int {
        check(complete) { "You can't request count before the ordinal iterator was consumed" }
        return count
    }

    override fun nextOrd(): Int {
        val ord = delegate.nextOrd()
        if (ord == OrdinalIterator.NO_MORE_ORDS) {
            complete = true
        } else {
            count++
        }
        return ord
    }
}

/**
 * [OrdinalIterator] yielding only ordinals for [candidateLabels] that were recorded in
 * [facetRecorder], matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.iterators.CandidateSetOrdinalIterator`.
 */
public class CandidateSetOrdinalIterator(
    private val facetRecorder: FacetRecorder,
    candidateLabels: List<FacetLabel>,
    labelToOrd: LabelToOrd,
) : OrdinalIterator {
    /** Array convenience constructor matching Lucene's constructor signature. */
    public constructor(
        facetRecorder: FacetRecorder,
        candidateLabels: Array<FacetLabel>,
        labelToOrd: LabelToOrd,
    ) : this(facetRecorder, candidateLabels.toList(), labelToOrd)

    private val candidateIterator: OrdinalIterator =
        if (facetRecorder.isEmpty()) {
            OrdinalIterator.EMPTY
        } else {
            OrdinalIterator.fromArray(labelToOrd.getOrds(candidateLabels.toTypedArray()))
        }

    override fun nextOrd(): Int {
        while (true) {
            val ord = candidateIterator.nextOrd()
            if (ord == OrdinalIterator.NO_MORE_ORDS) return OrdinalIterator.NO_MORE_ORDS
            if (facetRecorder.contains(ord)) return ord
        }
    }
}

/**
 * Consumes [sourceOrds] on the first [nextOrd] call and yields up to the top [topN] ordinals
 * ranked by [comparableSupplier], matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.iterators.TopnOrdinalIterator`.
 */
public class TopnOrdinalIterator<T : Comparable<T>>(
    private val sourceOrds: OrdinalIterator,
    private val comparableSupplier: ComparableSupplier<T>,
    private val topN: Int,
) : OrdinalIterator {
    private var result: IntArray? = null
    private var currentIndex = 0

    init {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
    }

    private fun computeTopN() {
        val heap = OrdMinHeap<T>(topN)
        var reuse: OrdComparablePair<T>? = null
        while (true) {
            val ord = sourceOrds.nextOrd()
            if (ord == OrdinalIterator.NO_MORE_ORDS) break
            if (reuse == null) {
                reuse = OrdComparablePair(ord, comparableSupplier.createComparable(ord))
            } else {
                reuse.ordinal = ord
                comparableSupplier.reuseComparable(ord, reuse.comparable)
            }
            reuse = heap.insertWithOverflow(reuse)
        }
        val out = IntArray(heap.size)
        for (i in out.size - 1 downTo 0) {
            out[i] = heap.pop().ordinal
        }
        result = out
        currentIndex = 0
    }

    override fun nextOrd(): Int {
        if (result == null) {
            computeTopN()
        }
        val arr = result!!
        if (currentIndex >= arr.size) return OrdinalIterator.NO_MORE_ORDS
        return arr[currentIndex++]
    }

    private class OrdComparablePair<T : Comparable<T>>(
        var ordinal: Int,
        val comparable: T,
    )

    private class OrdMinHeap<T : Comparable<T>>(
        private val maxSize: Int,
    ) {
        @Suppress("UNCHECKED_CAST")
        private val heap: Array<OrdComparablePair<T>?> = arrayOfNulls<OrdComparablePair<*>>(maxSize + 1) as Array<OrdComparablePair<T>?>
        var size: Int = 0
            private set

        fun insertWithOverflow(element: OrdComparablePair<T>): OrdComparablePair<T>? {
            if (size < maxSize) {
                size++
                heap[size] = element
                upHeap(size)
                return null
            }
            val top = heap[1]!!
            if (element.comparable > top.comparable) {
                heap[1] = element
                downHeap(1)
                return top
            }
            return element
        }

        fun pop(): OrdComparablePair<T> {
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
            while (j > 0 && node.comparable < heap[j]!!.comparable) {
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
            if (k <= size && heap[k]!!.comparable < heap[j]!!.comparable) {
                j = k
            }
            while (j <= size && heap[j]!!.comparable < node.comparable) {
                heap[i] = heap[j]
                i = j
                j = i shl 1
                k = j + 1
                if (k <= size && heap[k]!!.comparable < heap[j]!!.comparable) {
                    j = k
                }
            }
            heap[i] = node
        }
    }
}

/**
 * Per-segment cursor yielding facet ordinals for each matched document, matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.cutters.LeafFacetCutter`.
 */
public interface LeafFacetCutter : OrdinalIterator {
    /** Positions this cutter on segment-local document [doc], returning `true` if it has facets. */
    public fun advanceExact(doc: Int): Boolean
}

/**
 * Produces [LeafFacetCutter] instances per segment and optional hierarchy rollup information,
 * matching Apache Lucene's `org.apache.lucene.sandbox.facet.cutters.FacetCutter`.
 */
public interface FacetCutter {
    /** Creates a [LeafFacetCutter] bound to segment [context]. */
    public fun createLeafCutter(context: LeafReaderContext): LeafFacetCutter

    /**
     * Returns top-level dimension ordinals requiring recursive rollup in [FacetRecorder.reduce], or
     * `null` if no rollup is needed.
     */
    public fun getOrdinalsToRollup(): OrdinalIterator? = null

    /** Returns child ordinals of [ord] during rollup. */
    public fun getChildrenOrds(ord: Int): OrdinalIterator = OrdinalIterator.EMPTY
}

/**
 * [FacetCutter] and [OrdToLabel] assigning sequential ordinals to distinct `long` doc values in
 * [field], matching Apache Lucene's `org.apache.lucene.sandbox.facet.cutters.LongValueFacetCutter`.
 */
public class LongValueFacetCutter(
    /** Field name containing `SortedNumericDocValues` or `NumericDocValues`. */
    public val field: String,
) : FacetCutter, OrdToLabel {
    private val valueToOrd = HashMap<Long, Int>()
    private val ordToValue = ArrayList<Long>()

    override fun createLeafCutter(context: LeafReaderContext): LeafFacetCutter {
        val docValues = DocValues.getSortedNumeric(context.reader, field)
        return object : LeafFacetCutter {
            private var values: LongArray = LongArray(0)
            private var cursor = 0
            private var lastValue = 0L

            override fun advanceExact(doc: Int): Boolean {
                if (!docValues.advanceExact(doc)) {
                    values = LongArray(0)
                    cursor = 0
                    return false
                }
                values = docValues.longValues()
                cursor = 0
                return values.isNotEmpty()
            }

            override fun nextOrd(): Int {
                while (cursor < values.size) {
                    val value = values[cursor]
                    val isFirst = cursor == 0
                    cursor++
                    if (isFirst || value != lastValue) {
                        lastValue = value
                        return valueToOrd.getOrPut(value) {
                            val ord = ordToValue.size
                            ordToValue.add(value)
                            ord
                        }
                    }
                }
                return OrdinalIterator.NO_MORE_ORDS
            }
        }
    }

    /** Returns the `long` value mapped to [ordinal], or `0L` if unmapped. */
    public fun getValue(ordinal: Int): Long =
        if (ordinal in ordToValue.indices) ordToValue[ordinal] else 0L

    override fun getLabel(ordinal: Int): FacetLabel? =
        if (ordinal in ordToValue.indices) FacetLabel(ordToValue[ordinal].toString()) else null
}

/**
 * [FacetCutter] mapping 64-bit integer values onto requested [LongRange] ordinals (supporting both
 * single- and multi-valued fields and overlapping ranges), matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.cutters.ranges.LongRangeFacetCutter`.
 */
public class LongRangeFacetCutter private constructor(
    private val valuesSource: MultiLongValuesSource,
    ranges: List<LongRange>,
) : FacetCutter {
    private class IndexedLongRange(
        val range: LongRange,
        val origPos: Int,
    )

    private val rangeCount: Int = ranges.size
    private val sortedRanges: Array<IndexedLongRange> = Array(ranges.size) { i ->
        IndexedLongRange(ranges[i], i)
    }.apply {
        sortWith(compareBy<IndexedLongRange> { it.range.min }.thenBy { it.range.max })
    }
    private val hasOverlap: Boolean = run {
        var overlap = false
        for (i in 1 until sortedRanges.size) {
            if (sortedRanges[i].range.min <= sortedRanges[i - 1].range.max) {
                overlap = true
                break
            }
        }
        overlap
    }

    override fun createLeafCutter(context: LeafReaderContext): LeafFacetCutter {
        val multiValues = valuesSource.getValues(context)
        return object : LeafFacetCutter {
            private val seen = BooleanArray(rangeCount)
            private val matched = IntArray(rangeCount)
            private var matchedCount = 0
            private var cursor = 0

            override fun advanceExact(doc: Int): Boolean {
                for (i in 0 until matchedCount) {
                    seen[matched[i]] = false
                }
                matchedCount = 0
                cursor = 0
                if (rangeCount == 0 || !multiValues.advanceExact(doc)) {
                    return false
                }
                val valueCount = multiValues.getValueCount()
                for (i in 0L until valueCount) {
                    matchValue(multiValues.nextValue())
                }
                return matchedCount > 0
            }

            private fun matchValue(value: Long) {
                if (!hasOverlap) {
                    val idx = findNonOverlappingIndex(value)
                    if (idx >= 0) {
                        val origPos = sortedRanges[idx].origPos
                        if (!seen[origPos]) {
                            seen[origPos] = true
                            matched[matchedCount++] = origPos
                        }
                    }
                    return
                }
                val upper = upperBoundByMin(value)
                for (i in 0..upper) {
                    val candidate = sortedRanges[i]
                    if (value <= candidate.range.max) {
                        val origPos = candidate.origPos
                        if (!seen[origPos]) {
                            seen[origPos] = true
                            matched[matchedCount++] = origPos
                        }
                    }
                }
            }

            private fun findNonOverlappingIndex(value: Long): Int {
                var lo = 0
                var hi = sortedRanges.size - 1
                while (lo <= hi) {
                    val mid = (lo + hi) ushr 1
                    val r = sortedRanges[mid].range
                    when {
                        value < r.min -> hi = mid - 1
                        value > r.max -> lo = mid + 1
                        else -> return mid
                    }
                }
                return -1
            }

            private fun upperBoundByMin(value: Long): Int {
                var lo = 0
                var hi = sortedRanges.size - 1
                var ans = -1
                while (lo <= hi) {
                    val mid = (lo + hi) ushr 1
                    if (sortedRanges[mid].range.min <= value) {
                        ans = mid
                        lo = mid + 1
                    } else {
                        hi = mid - 1
                    }
                }
                return ans
            }

            override fun nextOrd(): Int {
                if (cursor >= matchedCount) return OrdinalIterator.NO_MORE_ORDS
                return matched[cursor++]
            }
        }
    }

    public companion object {
        /** Creates a [LongRangeFacetCutter] reading values from [longValuesSource]. */
        public fun create(
            longValuesSource: MultiLongValuesSource,
            longRanges: List<LongRange>,
        ): LongRangeFacetCutter = LongRangeFacetCutter(longValuesSource, longRanges.toList())

        /** Vararg convenience factory matching Lucene's `LongRangeFacetCutter.create`. */
        public fun create(
            longValuesSource: MultiLongValuesSource,
            vararg longRanges: LongRange,
        ): LongRangeFacetCutter = LongRangeFacetCutter(longValuesSource, longRanges.toList())

        /** Creates a [LongRangeFacetCutter] reading `SortedNumericDocValues` or `NumericDocValues` from [field]. */
        public fun create(
            field: String,
            longRanges: List<LongRange>,
        ): LongRangeFacetCutter =
            LongRangeFacetCutter(MultiLongValuesSource.fromLongField(field), longRanges.toList())

        /** Vararg convenience factory reading doc values from [field]. */
        public fun create(
            field: String,
            vararg longRanges: LongRange,
        ): LongRangeFacetCutter =
            LongRangeFacetCutter(MultiLongValuesSource.fromLongField(field), longRanges.toList())
    }
}

/**
 * [FacetCutter] translating floating-point [DoubleRange]s to sortable-long ranges and delegating to
 * [LongRangeFacetCutter], matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.cutters.ranges.DoubleRangeFacetCutter`.
 */
public class DoubleRangeFacetCutter(
    multiDoubleValuesSource: MultiDoubleValuesSource,
    doubleRanges: List<DoubleRange>,
) : FacetCutter {
    /** Vararg convenience constructor matching Lucene's `DoubleRangeFacetCutter(source, DoubleRange...)`. */
    public constructor(
        multiDoubleValuesSource: MultiDoubleValuesSource,
        vararg doubleRanges: DoubleRange,
    ) : this(multiDoubleValuesSource, doubleRanges.toList())

    private val longRangeFacetCutter: LongRangeFacetCutter = run {
        val longRanges = doubleRanges.map { dr ->
            LongRange(dr.label, dr.minSortable, true, dr.maxSortable, true)
        }
        LongRangeFacetCutter.create(multiDoubleValuesSource.toMultiLongValuesSource(), longRanges)
    }

    override fun createLeafCutter(context: LeafReaderContext): LeafFacetCutter =
        longRangeFacetCutter.createLeafCutter(context)
}

/**
 * Binary reduction operator for aggregating numeric values across documents and segments, matching
 * Apache Lucene's `org.apache.lucene.sandbox.facet.recorders.Reducer`.
 */
public interface Reducer {
    /** Combines two 32-bit integers. */
    public fun reduce(a: Int, b: Int): Int

    /** Combines two 64-bit integers. */
    public fun reduce(a: Long, b: Long): Long

    /** Combines two 32-bit floats. */
    public fun reduce(a: Float, b: Float): Float

    /** Combines two 64-bit doubles. */
    public fun reduce(a: Double, b: Double): Double

    public companion object {
        /** Reducer returning the maximum of two values. */
        public val MAX: Reducer = object : Reducer {
            override fun reduce(a: Int, b: Int): Int = maxOf(a, b)
            override fun reduce(a: Long, b: Long): Long = maxOf(a, b)
            override fun reduce(a: Float, b: Float): Float = maxOf(a, b)
            override fun reduce(a: Double, b: Double): Double = maxOf(a, b)
        }

        /**
         * Reducer returning the sum of two values (throwing [ArithmeticException] on `Int`/`Long`
         * overflow, matching Java `Math.addExact`).
         */
        public val SUM: Reducer = object : Reducer {
            override fun reduce(a: Int, b: Int): Int {
                val r = a + b
                if (((a xor r) and (b xor r)) < 0) {
                    throw ArithmeticException("integer overflow")
                }
                return r
            }

            override fun reduce(a: Long, b: Long): Long {
                val r = a + b
                if (((a xor r) and (b xor r)) < 0L) {
                    throw ArithmeticException("long overflow")
                }
                return r
            }

            override fun reduce(a: Float, b: Float): Float = a + b

            override fun reduce(a: Double, b: Double): Double = a + b
        }
    }
}

/**
 * Per-segment recorder notified of every matching `(docId, facetOrd)` pair, matching Apache
 * Lucene's `org.apache.lucene.sandbox.facet.recorders.LeafFacetRecorder`.
 */
public interface LeafFacetRecorder {
    /** Records occurrence of [facetOrd] in segment-local document [docId]. */
    public fun record(docId: Int, facetOrd: Int)
}

/**
 * Aggregates facet metrics per ordinal across segments, matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.recorders.FacetRecorder`.
 */
public interface FacetRecorder {
    /** Returns a [LeafFacetRecorder] bound to segment [context]. */
    public fun getLeafRecorder(context: LeafReaderContext): LeafFacetRecorder

    /** Returns an iterator over all recorded facet ordinals after [reduce]. */
    public fun recordedOrds(): OrdinalIterator

    /** Returns `true` if no facet ordinals have been recorded. */
    public fun isEmpty(): Boolean

    /** Merges per-leaf recordings and applies hierarchy rollup defined by [facetCutter]. */
    public fun reduce(facetCutter: FacetCutter)

    /** Returns `true` if [ordinal] was recorded. */
    public fun contains(ordinal: Int): Boolean
}

/**
 * [FacetRecorder] counting document occurrences per facet ordinal, matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.recorders.CountFacetRecorder`.
 */
public class CountFacetRecorder : FacetRecorder {
    private val perLeafValues = ArrayList<HashMap<Int, Int>>()
    private var values: HashMap<Int, Int> = HashMap()

    /** Returns the recorded count for [ord], or `0` if absent. */
    public fun getCount(ord: Int): Int = values[ord] ?: 0

    override fun getLeafRecorder(context: LeafReaderContext): LeafFacetRecorder {
        val leafValues = HashMap<Int, Int>()
        perLeafValues.add(leafValues)
        return LeafRecorder(leafValues)
    }

    override fun recordedOrds(): OrdinalIterator =
        OrdinalIterator.fromArray(values.keys.toIntArray())

    override fun isEmpty(): Boolean = values.isEmpty()

    override fun contains(ordinal: Int): Boolean = ordinal in values

    override fun reduce(facetCutter: FacetCutter) {
        if (perLeafValues.isEmpty()) {
            values = HashMap()
        } else {
            val merged = perLeafValues[0]
            for (i in 1 until perLeafValues.size) {
                for ((ord, count) in perLeafValues[i]) {
                    merged[ord] = (merged[ord] ?: 0) + count
                }
            }
            values = merged
        }
        val dimOrds = facetCutter.getOrdinalsToRollup() ?: return
        while (true) {
            val dimOrd = dimOrds.nextOrd()
            if (dimOrd == OrdinalIterator.NO_MORE_ORDS) break
            val rolledUp = rollup(dimOrd, facetCutter)
            if (rolledUp > 0) {
                values[dimOrd] = (values[dimOrd] ?: 0) + rolledUp
            }
        }
    }

    private fun rollup(ord: Int, facetCutter: FacetCutter): Int {
        val childOrds = facetCutter.getChildrenOrds(ord)
        var accum = 0
        while (true) {
            val childOrd = childOrds.nextOrd()
            if (childOrd == OrdinalIterator.NO_MORE_ORDS) break
            val rolledUp = rollup(childOrd, facetCutter)
            if (rolledUp > 0) {
                val updated = (values[childOrd] ?: 0) + rolledUp
                values[childOrd] = updated
                accum += updated
            } else {
                accum += values[childOrd] ?: 0
            }
        }
        return accum
    }

    private class LeafRecorder(
        private val leafValues: HashMap<Int, Int>,
    ) : LeafFacetRecorder {
        override fun record(docId: Int, facetOrd: Int) {
            leafValues[facetOrd] = (leafValues[facetOrd] ?: 0) + 1
        }
    }
}

/**
 * [FacetRecorder] computing multiple `long` aggregations per ordinal across [longValuesSources]
 * using the corresponding [reducers], matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.recorders.LongAggregationsFacetRecorder`.
 */
public class LongAggregationsFacetRecorder(
    private val longValuesSources: List<LongValuesSource>,
    private val reducers: List<Reducer>,
) : FacetRecorder {
    /** Array convenience constructor matching Lucene's constructor signature. */
    public constructor(
        longValuesSources: Array<LongValuesSource>,
        reducers: Array<Reducer>,
    ) : this(longValuesSources.toList(), reducers.toList())

    private val leafValues = ArrayList<HashMap<Int, LongArray>>()
    private var values: HashMap<Int, LongArray> = HashMap()

    init {
        require(longValuesSources.size == reducers.size) {
            "longValuesSources and reducers must have the same length"
        }
    }

    override fun getLeafRecorder(context: LeafReaderContext): LeafFacetRecorder {
        val sources = Array<LeafLongCursor>(longValuesSources.size) { i ->
            when (val src = longValuesSources[i]) {
                is LongValuesSource.Constant -> ConstantCursor(src.value)
                is LongValuesSource.Field -> NumericCursor(DocValues.getNumeric(context.reader, src.field))
                is LongValuesSource.SumTotalTermFreq -> {
                    val sum = context.reader.terms(src.field)?.sumTotalTermFreq()?.takeIf { it >= 0L } ?: 0L
                    ConstantCursor(sum)
                }
                is LongValuesSource.FromValueSource -> {
                    ValueSourceCursor(src.valueSource.getValues(mutableMapOf(), context))
                }
                is LongValuesSource.FromDoubleValuesSource -> {
                    DoubleSourceCursor(context, src.source, src.sortable)
                }
            }
        }
        val recorderMap = HashMap<Int, LongArray>()
        leafValues.add(recorderMap)
        return LeafAggRecorder(sources, reducers, recorderMap)
    }

    override fun recordedOrds(): OrdinalIterator =
        OrdinalIterator.fromArray(values.keys.toIntArray())

    override fun isEmpty(): Boolean = values.isEmpty()

    override fun contains(ordinal: Int): Boolean = ordinal in values

    override fun reduce(facetCutter: FacetCutter) {
        if (leafValues.isEmpty()) {
            values = HashMap()
        } else {
            val merged = leafValues[0]
            for (leafIdx in 1 until leafValues.size) {
                for ((ord, leafArr) in leafValues[leafIdx]) {
                    val existing = merged[ord]
                    if (existing == null) {
                        merged[ord] = leafArr
                    } else {
                        for (i in longValuesSources.indices) {
                            existing[i] = reducers[i].reduce(existing[i], leafArr[i])
                        }
                    }
                }
            }
            values = merged
        }
        val dimOrds = facetCutter.getOrdinalsToRollup() ?: return
        while (true) {
            val dimOrd = dimOrds.nextOrd()
            if (dimOrd == OrdinalIterator.NO_MORE_ORDS) break
            rollup(values[dimOrd], dimOrd, facetCutter)
        }
    }

    private fun rollup(accumIn: LongArray?, ord: Int, facetCutter: FacetCutter): LongArray? {
        var accum = accumIn
        val childOrds = facetCutter.getChildrenOrds(ord)
        while (true) {
            val childOrd = childOrds.nextOrd()
            if (childOrd == OrdinalIterator.NO_MORE_ORDS) break
            val childValues = rollup(values[childOrd], childOrd, facetCutter)
            if (childValues != null) {
                if (accum == null) {
                    accum = LongArray(longValuesSources.size)
                    values[ord] = accum
                }
                for (i in longValuesSources.indices) {
                    accum[i] = reducers[i].reduce(accum[i], childValues[i])
                }
            }
        }
        return accum
    }

    /** Returns the aggregated value for [ord] and [valuesId], or `0L` if unrecorded. */
    public fun getRecordedValue(ord: Int, valuesId: Int): Long {
        require(valuesId in longValuesSources.indices) { "Invalid request for ordinal values" }
        return values[ord]?.get(valuesId) ?: 0L
    }

    private sealed interface LeafLongCursor {
        fun advanceExact(doc: Int): Boolean
        fun longValue(): Long
    }

    private class ConstantCursor(
        private val value: Long,
    ) : LeafLongCursor {
        override fun advanceExact(doc: Int): Boolean = true
        override fun longValue(): Long = value
    }

    private class NumericCursor(
        private val docValues: NumericDocValues,
    ) : LeafLongCursor {
        override fun advanceExact(doc: Int): Boolean = docValues.advanceExact(doc)
        override fun longValue(): Long = docValues.longValue()
    }

    private class ValueSourceCursor(
        private val functionValues: FunctionValues,
    ) : LeafLongCursor {
        private var currentDoc: Int = -1

        override fun advanceExact(doc: Int): Boolean {
            currentDoc = doc
            return functionValues.exists(doc)
        }

        override fun longValue(): Long = functionValues.longVal(currentDoc)
    }

    private class DoubleSourceCursor(
        private val context: LeafReaderContext,
        source: DoubleValuesSource,
        private val sortable: Boolean,
    ) : LeafLongCursor {
        private val evaluator = FunctionEvaluator(listOf(context), BM25Similarity()) { emptyMap() }
        private val src = source
        private var currentValue: Long = 0L

        override fun advanceExact(doc: Int): Boolean {
            val globalDoc = context.docBase + doc
            val v = evaluator.values(src, listOf(globalDoc), null)[globalDoc] ?: return false
            currentValue = if (sortable) com.oddlyclever.kucene.store.NumericUtils.doubleToSortableLong(v) else v.toLong()
            return true
        }

        override fun longValue(): Long = currentValue
    }

    private class LeafAggRecorder(
        private val sources: Array<LeafLongCursor>,
        private val reducers: List<Reducer>,
        private val perOrdinalValues: HashMap<Int, LongArray>,
    ) : LeafFacetRecorder {
        override fun record(docId: Int, facetOrd: Int) {
            var valuesForOrd = perOrdinalValues[facetOrd]
            if (valuesForOrd == null) {
                valuesForOrd = LongArray(sources.size)
                perOrdinalValues[facetOrd] = valuesForOrd
            }
            for (i in sources.indices) {
                val cursor = sources[i]
                if (cursor.advanceExact(docId)) {
                    valuesForOrd[i] = reducers[i].reduce(valuesForOrd[i], cursor.longValue())
                }
            }
        }
    }
}

/**
 * [FacetRecorder] forwarding collection and reduction to multiple sub-recorders, matching Apache
 * Lucene's `org.apache.lucene.sandbox.facet.recorders.MultiFacetsRecorder`.
 */
public class MultiFacetsRecorder(
    private val delegates: List<FacetRecorder>,
) : FacetRecorder {
    /** Vararg convenience constructor matching Lucene's `MultiFacetsRecorder(FacetRecorder...)`. */
    public constructor(vararg delegates: FacetRecorder) : this(delegates.toList())

    override fun getLeafRecorder(context: LeafReaderContext): LeafFacetRecorder {
        val leafDelegates = Array(delegates.size) { i -> delegates[i].getLeafRecorder(context) }
        return object : LeafFacetRecorder {
            override fun record(docId: Int, facetOrd: Int) {
                for (leafRecorder in leafDelegates) {
                    leafRecorder.record(docId, facetOrd)
                }
            }
        }
    }

    override fun recordedOrds(): OrdinalIterator {
        throw UnsupportedOperationException("Not supported, call recordedOrds for sub-recorders instead")
    }

    override fun isEmpty(): Boolean {
        throw UnsupportedOperationException("Not supported, call isEmpty for sub-recorders instead")
    }

    override fun reduce(facetCutter: FacetCutter) {
        for (recorder in delegates) {
            recorder.reduce(facetCutter)
        }
    }

    override fun contains(ordinal: Int): Boolean {
        throw UnsupportedOperationException("Not supported, call contains for sub-recorders instead")
    }
}

/**
 * [Collector] pairing a [FacetCutter] and [FacetRecorder] to collect facet counts or aggregations,
 * matching Apache Lucene's `org.apache.lucene.sandbox.facet.FacetFieldCollector`.
 */
public class FacetFieldCollector(
    private val facetCutter: FacetCutter,
    private val facetRecorder: FacetRecorder,
) : Collector {
    override fun getLeafCollector(context: LeafReaderContext): LeafCollector = object : LeafCollector {
        private var leafCutter: LeafFacetCutter? = null
        private var leafRecorder: LeafFacetRecorder? = null

        override fun setScorer(scorer: Scorable) {}

        override fun collect(doc: Int) {
            val cutter = leafCutter ?: facetCutter.createLeafCutter(context).also {
                leafCutter = it
                leafRecorder = facetRecorder.getLeafRecorder(context)
            }
            val recorder = leafRecorder!!
            if (cutter.advanceExact(doc)) {
                while (true) {
                    val curOrd = cutter.nextOrd()
                    if (curOrd == OrdinalIterator.NO_MORE_ORDS) break
                    recorder.record(doc, curOrd)
                }
            }
        }
    }

    override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE_NO_SCORES
}

/**
 * [CollectorManager] managing [FacetFieldCollector] instances and reducing them into [facetRecorder],
 * matching Apache Lucene's `org.apache.lucene.sandbox.facet.FacetFieldCollectorManager`.
 */
public class FacetFieldCollectorManager<V : FacetRecorder>(
    private val facetCutter: FacetCutter,
    private val facetRecorder: V,
) : CollectorManager<FacetFieldCollector, V> {
    override fun newCollector(): FacetFieldCollector =
        FacetFieldCollector(facetCutter, facetRecorder)

    override fun reduce(collectors: Collection<FacetFieldCollector>): V {
        facetRecorder.reduce(facetCutter)
        return facetRecorder
    }
}

/**
 * Standard [ComparableSupplier] implementations and in-place sorting utilities for sandbox faceting,
 * matching Apache Lucene's `org.apache.lucene.sandbox.facet.utils.ComparableUtils`.
 */
public object ComparableUtils {
    /** Comparable key ordering ordinals ascending (`other.ord.compareTo(ord)`). */
    public class ByOrdinalComparable internal constructor() : Comparable<ByOrdinalComparable> {
        internal var ord: Int = 0

        override fun compareTo(other: ByOrdinalComparable): Int = other.ord.compareTo(ord)
    }

    /** Returns a [ComparableSupplier] ordering ordinals by ascending ordinal value. */
    public fun byOrdinal(): ComparableSupplier<ByOrdinalComparable> =
        object : ComparableSupplier<ByOrdinalComparable> {
            override fun reuseComparable(ord: Int, reuse: ByOrdinalComparable) {
                reuse.ord = ord
            }

            override fun createComparable(ord: Int): ByOrdinalComparable =
                ByOrdinalComparable().also { it.ord = ord }
        }

    /** Comparable key ordering ordinals by count descending, tie-breaking by ordinal ascending. */
    public class ByCountComparable internal constructor() : Comparable<ByCountComparable> {
        internal var count: Int = 0
        internal var ord: Int = 0

        override fun compareTo(other: ByCountComparable): Int {
            val cmp = count.compareTo(other.count)
            return if (cmp != 0) cmp else other.ord.compareTo(ord)
        }
    }

    /** Returns a [ComparableSupplier] ordering by count descending, then ordinal ascending. */
    public fun byCount(recorder: CountFacetRecorder): ComparableSupplier<ByCountComparable> =
        object : ComparableSupplier<ByCountComparable> {
            override fun reuseComparable(ord: Int, reuse: ByCountComparable) {
                reuse.ord = ord
                reuse.count = recorder.getCount(ord)
            }

            override fun createComparable(ord: Int): ByCountComparable =
                ByCountComparable().also {
                    it.ord = ord
                    it.count = recorder.getCount(ord)
                }
        }

    /**
     * Comparable key ordering ordinals by aggregated value descending, then count descending, then
     * ordinal ascending.
     */
    public class ByAggregatedValueComparable internal constructor() :
        Comparable<ByAggregatedValueComparable> {
        internal var ord: Int = 0
        internal var secondaryRank: Int = 0
        internal var primaryRank: Long = 0L

        override fun compareTo(other: ByAggregatedValueComparable): Int {
            val cmp = primaryRank.compareTo(other.primaryRank)
            if (cmp != 0) return cmp
            val countCmp = secondaryRank.compareTo(other.secondaryRank)
            if (countCmp != 0) return countCmp
            return other.ord.compareTo(ord)
        }
    }

    /**
     * Returns a [ComparableSupplier] ordering by aggregated value at [aggregationId] descending,
     * tie-breaking by count descending and then ordinal ascending.
     */
    public fun byAggregatedValue(
        countRecorder: CountFacetRecorder,
        longAggregationsFacetRecorder: LongAggregationsFacetRecorder,
        aggregationId: Int,
    ): ComparableSupplier<ByAggregatedValueComparable> =
        object : ComparableSupplier<ByAggregatedValueComparable> {
            override fun reuseComparable(ord: Int, reuse: ByAggregatedValueComparable) {
                reuse.ord = ord
                reuse.secondaryRank = countRecorder.getCount(ord)
                reuse.primaryRank = longAggregationsFacetRecorder.getRecordedValue(ord, aggregationId)
            }

            override fun createComparable(ord: Int): ByAggregatedValueComparable =
                ByAggregatedValueComparable().also { reuseComparable(ord, it) }
        }

    /** Comparable key ordering [LongValueFacetCutter] ordinals by long value ascending. */
    public class ByLongValueComparable internal constructor() : Comparable<ByLongValueComparable> {
        internal var value: Long = 0L

        override fun compareTo(other: ByLongValueComparable): Int = other.value.compareTo(value)

        override fun equals(other: Any?): Boolean =
            other is ByLongValueComparable && other.value == value

        override fun hashCode(): Int = value.hashCode()
    }

    /** Returns a [ComparableSupplier] ordering ordinals by their numeric label ascending. */
    public fun byLongValue(
        longValueFacetCutter: LongValueFacetCutter,
    ): ComparableSupplier<ByLongValueComparable> =
        object : ComparableSupplier<ByLongValueComparable> {
            override fun reuseComparable(ord: Int, reuse: ByLongValueComparable) {
                reuse.value = longValueFacetCutter.getValue(ord)
            }

            override fun createComparable(ord: Int): ByLongValueComparable =
                ByLongValueComparable().also { it.value = longValueFacetCutter.getValue(ord) }
        }

    /**
     * Comparable key ordering [LongValueFacetCutter] ordinals by count descending, tie-breaking by
     * long value ascending.
     */
    public class ByCountAndLongValueComparable internal constructor() :
        Comparable<ByCountAndLongValueComparable> {
        internal var count: Int = 0
        internal var value: Long = 0L

        override fun compareTo(other: ByCountAndLongValueComparable): Int {
            val cmp = count.compareTo(other.count)
            return if (cmp != 0) cmp else other.value.compareTo(value)
        }
    }

    /**
     * Returns a [ComparableSupplier] ordering ordinals by count descending and then long value
     * ascending.
     */
    public fun byCount(
        countFacetRecorder: CountFacetRecorder,
        longValueFacetCutter: LongValueFacetCutter,
    ): ComparableSupplier<ByCountAndLongValueComparable> =
        object : ComparableSupplier<ByCountAndLongValueComparable> {
            override fun reuseComparable(ord: Int, reuse: ByCountAndLongValueComparable) {
                reuse.value = longValueFacetCutter.getValue(ord)
                reuse.count = countFacetRecorder.getCount(ord)
            }

            override fun createComparable(ord: Int): ByCountAndLongValueComparable =
                ByCountAndLongValueComparable().also { reuseComparable(ord, it) }
        }

    /**
     * Sorts [ordinals] in place so highest-ranked ordinals according to [comparableSupplier] appear
     * first, matching Lucene's `ComparableUtils.sort`.
     */
    public fun <T : Comparable<T>> sort(
        ordinals: IntArray,
        comparableSupplier: ComparableSupplier<T>,
    ) {
        if (ordinals.size <= 1) return
        val items = ArrayList<Pair<Int, T>>(ordinals.size)
        for (ord in ordinals) {
            items.add(ord to comparableSupplier.createComparable(ord))
        }
        items.sortWith { a, b -> b.second.compareTo(a.second) }
        for (i in ordinals.indices) {
            ordinals[i] = items[i].first
        }
    }
}

/**
 * Fluent facet request specification collected via [FacetOrchestrator] or
 * [DrillSidewaysFacetOrchestrator], matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.utils.FacetBuilder`.
 */
public abstract class FacetBuilder {
    internal abstract fun initOrReuseCollector(similar: FacetBuilder?): FacetBuilder

    internal abstract fun getCollectorManager(): FacetFieldCollectorManager<*>

    /** Key used by [FacetOrchestrator] to share collectors across compatible facet requests. */
    protected open fun collectionKey(): Any = this

    internal fun resolveCollectionKey(): Any = collectionKey()

    /** Returns the [FacetResult] after collection has completed. */
    public abstract fun getResult(): FacetResult
}

/**
 * Shared base implementation for count-backed [FacetBuilder]s, matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.utils.BaseFacetBuilder`.
 */
public abstract class BaseFacetBuilder<C : BaseFacetBuilder<C>> protected constructor(
    /** Dimension name returned in [FacetResult.dim]. */
    protected val dimension: String,
    vararg path: String,
) : FacetBuilder() {
    /** Sub-path components returned in [FacetResult.path]. */
    protected val path: List<String> = path.toList()

    internal var countRecorder: CountFacetRecorder? = null
    private var collectorManager: FacetFieldCollectorManager<CountFacetRecorder>? = null
    private var topN: Int = -1
    internal var sortOrderSupplier: () -> ComparableSupplier<*> = { ComparableUtils.byCount(countRecorder!!) }

    /** Restricts returned children to at most the top [n] ordinals. */
    public fun withTopN(n: Int): C {
        this.topN = n
        return self()
    }

    /** Orders returned children by descending document count. */
    public fun withSortByCount(): C {
        this.sortOrderSupplier = { ComparableUtils.byCount(countRecorder!!) }
        return self()
    }

    /** Orders returned children by ascending ordinal index. */
    public fun withSortByOrdinal(): C {
        this.sortOrderSupplier = { ComparableUtils.byOrdinal() }
        return self()
    }

    /** Returns the [FacetCutter] used during collection. */
    protected abstract fun getFacetCutter(): FacetCutter

    /** Returns the [OrdToLabel] mapping collected ordinals to [FacetLabel]s. */
    protected abstract fun getOrdToLabel(): OrdToLabel

    /** Returns candidate ordinals matching this request prior to top-N sorting. */
    protected open fun getMatchingOrdinalIterator(): OrdinalIterator =
        checkNotNull(countRecorder) { "must not be called before collect" }.recordedOrds()

    /** Returns the recorded value for [facetOrd]. */
    protected fun getValue(facetOrd: Int): Int =
        checkNotNull(countRecorder) { "must not be called before collect" }.getCount(facetOrd)

    /** Returns the overall value populated into [FacetResult.value]. */
    protected abstract fun getOverallValue(): Int

    /** Returns `this` typed as [C]. */
    protected abstract fun self(): C

    override fun initOrReuseCollector(similar: FacetBuilder?): FacetBuilder {
        if (similar is BaseFacetBuilder<*>) {
            this.countRecorder = similar.countRecorder
            return similar
        }
        val recorder = CountFacetRecorder()
        this.countRecorder = recorder
        this.collectorManager = FacetFieldCollectorManager(getFacetCutter(), recorder)
        return this
    }

    override fun getCollectorManager(): FacetFieldCollectorManager<*> =
        checkNotNull(collectorManager) { "collector manager not initialized" }

    override fun getResult(): FacetResult {
        checkNotNull(countRecorder) { "must not be called before collect" }
        val lengthOrdinalIterator = LengthOrdinalIterator(getMatchingOrdinalIterator())
        val ordinalsArray = drainOrdered(lengthOrdinalIterator, sortOrderSupplier(), topN)
        val labels = getOrdToLabel().getLabels(ordinalsArray)
        val labelsAndValues = List(ordinalsArray.size) { i ->
            val label = checkNotNull(labels[i]) { "Missing FacetLabel for ordinal ${ordinalsArray[i]}" }
            LabelAndValue(label.lastComponent(), getValue(ordinalsArray[i]))
        }
        return FacetResult(
            dim = dimension,
            value = getOverallValue(),
            childCount = lengthOrdinalIterator.length(),
            labelValues = labelsAndValues,
            path = path,
        )
    }

    private fun <T : Comparable<T>> drainOrdered(
        iterator: OrdinalIterator,
        comparableSupplier: ComparableSupplier<T>,
        limit: Int,
    ): IntArray =
        if (limit != -1) {
            TopnOrdinalIterator(iterator, comparableSupplier, limit).toArray()
        } else {
            val arr = iterator.toArray()
            ComparableUtils.sort(arr, comparableSupplier)
            arr
        }
}

/**
 * General-purpose [FacetBuilder] pairing any user-supplied [FacetCutter] and [OrdToLabel],
 * matching Apache Lucene's `org.apache.lucene.sandbox.facet.utils.CommonFacetBuilder`.
 */
public class CommonFacetBuilder(
    dimension: String,
    private val cutter: FacetCutter,
    private val ordToLabel: OrdToLabel,
) : BaseFacetBuilder<CommonFacetBuilder>(dimension) {
    override fun getFacetCutter(): FacetCutter = cutter

    override fun getOverallValue(): Int = -1

    override fun getOrdToLabel(): OrdToLabel = ordToLabel

    override fun self(): CommonFacetBuilder = this
}

/**
 * [FacetBuilder] for counting distinct 64-bit numeric doc values in [field] (sorted ascending by
 * value by default, and sharing collectors across requests on the same field), matching Apache
 * Lucene's `org.apache.lucene.sandbox.facet.utils.LongValueFacetBuilder`.
 */
public class LongValueFacetBuilder(
    field: String,
) : BaseFacetBuilder<LongValueFacetBuilder>(field) {
    private data class CollectionKey(
        val indexFieldName: String,
    )

    private var cutter: LongValueFacetCutter? = null
    private val key = CollectionKey(field)

    init {
        sortOrderSupplier = { ComparableUtils.byLongValue(getFacetCutter()) }
    }

    override fun getFacetCutter(): LongValueFacetCutter =
        checkNotNull(cutter) { "LongValueFacetCutter not initialized" }

    override fun getOrdToLabel(): OrdToLabel = getFacetCutter()

    override fun getOverallValue(): Int = -1

    override fun initOrReuseCollector(similar: FacetBuilder?): FacetBuilder {
        cutter = when (similar) {
            null -> LongValueFacetCutter(dimension)
            is LongValueFacetBuilder -> similar.cutter
            else -> error("Incompatible similar FacetBuilder for LongValueFacetBuilder: $similar")
        }
        return super.initOrReuseCollector(similar)
    }

    override fun self(): LongValueFacetBuilder = this

    override fun collectionKey(): Any = key
}

/**
 * Convenience factory creating [CommonFacetBuilder] requests for [LongRange] and [DoubleRange]
 * facets ordered in the caller's original range order, matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.utils.RangeFacetBuilderFactory`.
 */
public object RangeFacetBuilderFactory {
    /** Creates a range facet builder over a single- or multi-valued numeric field [field]. */
    public fun forLongRanges(field: String, vararg ranges: LongRange): CommonFacetBuilder =
        forLongRanges(field, ranges.toList())

    /** Creates a range facet builder over a single- or multi-valued numeric field [field]. */
    public fun forLongRanges(field: String, ranges: List<LongRange>): CommonFacetBuilder =
        CommonFacetBuilder(
            field,
            LongRangeFacetCutter.create(field, ranges),
            RangeOrdToLabel(ranges),
        ).withSortByOrdinal()

    /** Creates a range facet builder reading from [valuesSource] under result [dimension]. */
    public fun forLongRanges(
        dimension: String,
        valuesSource: MultiLongValuesSource,
        vararg ranges: LongRange,
    ): CommonFacetBuilder = forLongRanges(dimension, valuesSource, ranges.toList())

    /** Creates a range facet builder reading from [valuesSource] under result [dimension]. */
    public fun forLongRanges(
        dimension: String,
        valuesSource: MultiLongValuesSource,
        ranges: List<LongRange>,
    ): CommonFacetBuilder =
        CommonFacetBuilder(
            dimension,
            LongRangeFacetCutter.create(valuesSource, ranges),
            RangeOrdToLabel(ranges),
        ).withSortByOrdinal()

    /** Creates a double-range facet builder over a double doc-values field [field]. */
    public fun forDoubleRanges(field: String, vararg ranges: DoubleRange): CommonFacetBuilder =
        forDoubleRanges(field, MultiDoubleValuesSource.fromDoubleField(field), ranges.toList())

    /** Creates a double-range facet builder over a double doc-values field [field]. */
    public fun forDoubleRanges(field: String, ranges: List<DoubleRange>): CommonFacetBuilder =
        forDoubleRanges(field, MultiDoubleValuesSource.fromDoubleField(field), ranges)

    /** Creates a double-range facet builder reading from [valuesSource] under result [dimension]. */
    public fun forDoubleRanges(
        dimension: String,
        valuesSource: MultiDoubleValuesSource,
        vararg ranges: DoubleRange,
    ): CommonFacetBuilder = forDoubleRanges(dimension, valuesSource, ranges.toList())

    /** Creates a double-range facet builder reading from [valuesSource] under result [dimension]. */
    public fun forDoubleRanges(
        dimension: String,
        valuesSource: MultiDoubleValuesSource,
        ranges: List<DoubleRange>,
    ): CommonFacetBuilder =
        CommonFacetBuilder(
            dimension,
            DoubleRangeFacetCutter(valuesSource, ranges),
            RangeOrdToLabel(ranges),
        ).withSortByOrdinal()
}

/**
 * Coordinates collector setup, collector sharing, and single-pass search execution across multiple
 * [FacetBuilder]s, matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.utils.FacetOrchestrator`.
 */
public class FacetOrchestrator {
    private val facetBuilders = ArrayList<FacetBuilder>()

    /** Registers [request] to be collected on the next [collect] call. */
    public fun addBuilder(request: FacetBuilder): FacetOrchestrator {
        facetBuilders.add(request)
        return this
    }

    /** Executes [query] on [searcher], populating every registered [FacetBuilder]. */
    public fun collect(query: Query, searcher: IndexSearcher) {
        if (facetBuilders.isEmpty()) return
        searcher.search(query, createMainCollector(facetBuilders, null))
    }

    /**
     * Executes [query] on [searcher], collecting both registered [FacetBuilder]s and [mainCollector]
     * in one pass and returning [mainCollector]'s reduced result.
     */
    @Suppress("UNCHECKED_CAST")
    public fun <C : Collector, T> collect(
        query: Query,
        searcher: IndexSearcher,
        mainCollector: CollectorManager<C, T>,
    ): T {
        val results = searcher.search(query, createMainCollector(facetBuilders, mainCollector))
        return results[0] as T
    }

    internal companion object {
        fun collectorManagerForBuilders(
            facetBuilders: List<FacetBuilder>,
        ): List<FacetFieldCollectorManager<*>> {
            val unique = LinkedHashMap<Any, FacetBuilder>()
            for (builder in facetBuilders) {
                val key = builder.resolveCollectionKey()
                val existing = unique[key]
                unique[key] = builder.initOrReuseCollector(existing)
            }
            return unique.values.map { it.getCollectorManager() }
        }

        fun createMainCollector(
            facetBuilders: List<FacetBuilder>,
            additionalCollectorManager: CollectorManager<out Collector, *>?,
        ): MultiCollectorManager {
            val facetManagers = collectorManagerForBuilders(facetBuilders)
            val managers = ArrayList<CollectorManager<out Collector, *>>(
                facetManagers.size + if (additionalCollectorManager != null) 1 else 0,
            )
            if (additionalCollectorManager != null) {
                managers.add(additionalCollectorManager)
            }
            managers.addAll(facetManagers)
            return MultiCollectorManager(managers)
        }
    }
}

/**
 * Coordinates [FacetBuilder]s across drill-down and drill-sideways dimensions via [DrillSideways],
 * matching Apache Lucene's `org.apache.lucene.sandbox.facet.utils.DrillSidewaysFacetOrchestrator`.
 */
public class DrillSidewaysFacetOrchestrator {
    private val drillDownFacetBuilders = ArrayList<FacetBuilder>()
    private val drillSidewaysFacetBuilders = LinkedHashMap<String, MutableList<FacetBuilder>>()

    /** Registers [facetBuilder] as the sideways facet request for drilled-down dimension [dim]. */
    public fun addDrillSidewaysBuilder(
        dim: String,
        facetBuilder: FacetBuilder,
    ): DrillSidewaysFacetOrchestrator {
        drillSidewaysFacetBuilders.getOrPut(dim) { ArrayList() }.add(facetBuilder)
        return this
    }

    /** Registers [facetBuilder] to be collected over the main drill-down result set. */
    public fun addDrillDownBuilder(facetBuilder: FacetBuilder): DrillSidewaysFacetOrchestrator {
        drillDownFacetBuilders.add(facetBuilder)
        return this
    }

    /** Executes [query] via [drillSideways] with no extra main collector. */
    public fun collect(query: DrillDownQuery, drillSideways: DrillSideways) {
        collectInternal(query, drillSideways, null)
    }

    /**
     * Executes [query] via [drillSideways] alongside [mainCollector], returning [mainCollector]'s
     * reduced result while populating all registered drill-down and drill-sideways builders.
     */
    @Suppress("UNCHECKED_CAST")
    public fun <C : Collector, T> collect(
        query: DrillDownQuery,
        drillSideways: DrillSideways,
        mainCollector: CollectorManager<C, T>,
    ): T = collectInternal(query, drillSideways, mainCollector) as T

    private fun collectInternal(
        query: DrillDownQuery,
        drillSideways: DrillSideways,
        mainCollector: CollectorManager<out Collector, *>?,
    ): Any? {
        val drillDownManager: CollectorManager<Collector, List<Any?>> =
            if (drillDownFacetBuilders.isEmpty() && mainCollector == null) {
                NoOpListCollectorManager
            } else {
                FacetOrchestrator.createMainCollector(drillDownFacetBuilders, mainCollector)
            }

        val queryDims = query.getDims().keys
        val orderedDims: Iterable<String> =
            if (drillSidewaysFacetBuilders.keys == queryDims) queryDims else drillSidewaysFacetBuilders.keys

        val drillSidewaysManagers = ArrayList<CollectorManager<FacetFieldCollector, Unit>>(
            drillSidewaysFacetBuilders.size,
        )
        for (dim in orderedDims) {
            val builders = drillSidewaysFacetBuilders[dim] ?: emptyList()
            val managers = FacetOrchestrator.collectorManagerForBuilders(builders)
            require(managers.size == 1) {
                "Expected exactly one collector manager per dimension but got ${managers.size}"
            }
            drillSidewaysManagers.add(UnitFacetFieldCollectorManager(managers[0]))
        }

        val result = drillSideways.search(query, drillDownManager, drillSidewaysManagers)
        return if (mainCollector != null) result.drillDownResult[0] else null
    }

    private class UnitFacetFieldCollectorManager(
        private val delegate: FacetFieldCollectorManager<*>,
    ) : CollectorManager<FacetFieldCollector, Unit> {
        override fun newCollector(): FacetFieldCollector = delegate.newCollector()

        override fun reduce(collectors: Collection<FacetFieldCollector>) {
            @Suppress("UNCHECKED_CAST")
            (delegate as FacetFieldCollectorManager<FacetRecorder>).reduce(collectors)
        }
    }

    private object NoOpListCollectorManager : CollectorManager<Collector, List<Any?>> {
        override fun newCollector(): Collector = object : Collector {
            override fun getLeafCollector(context: LeafReaderContext): LeafCollector = object : LeafCollector {
                override fun setScorer(scorer: Scorable) {}
                override fun collect(doc: Int) {}
            }

            override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE_NO_SCORES
        }

        override fun reduce(collectors: Collection<Collector>): List<Any?> = emptyList()
    }
}

/**
 * Replays previously collected [FacetsCollector] matching documents through drill-down and
 * drill-sideways [CollectorManager]s for decoupled two-step faceting, matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.utils.PostCollectionFaceting`.
 */
public class PostCollectionFaceting<C : Collector, T, K : Collector, R>(
    private val drillDownCollectorManager: CollectorManager<C, T>?,
    drillSidewaysCollectorManagers: Map<String, CollectorManager<K, R>>?,
    private val drillDownFacetsCollector: FacetsCollector,
    drillSidewaysFacetsCollectors: Map<String, FacetsCollector>?,
) {
    /**
     * Combined result returned by [PostCollectionFaceting.collect], matching Apache Lucene's
     * `PostCollectionFaceting.Result`.
     */
    public data class Result<T, R>(
        /** Reduced drill-down collector result, or `null` if no drill-down manager was provided. */
        public val drillDownResult: T?,
        /** Reduced drill-sideways collector results keyed by dimension name. */
        public val drillSidewaysResults: Map<String, R>,
    )

    /** Convenience constructor for drill-down-only post-collection faceting. */
    public constructor(
        drillDownCollectorManager: CollectorManager<C, T>,
        drillDownFacetsCollector: FacetsCollector,
    ) : this(drillDownCollectorManager, null, drillDownFacetsCollector, null)

    private val drillSidewaysCollectorsByDim: Map<String, FacetsCollector> =
        drillSidewaysFacetsCollectors?.let { LinkedHashMap(it) } ?: emptyMap()

    private val filteredSidewaysManagers: Map<String, CollectorManager<K, R>> = run {
        val filtered = LinkedHashMap<String, CollectorManager<K, R>>()
        if (drillSidewaysCollectorManagers != null) {
            for ((dim, manager) in drillSidewaysCollectorManagers) {
                if (dim in drillSidewaysCollectorsByDim) {
                    filtered[dim] = manager
                }
            }
        }
        filtered
    }

    /** Replays all stored matching docs through the configured [CollectorManager]s. */
    public fun collect(): Result<T, R> {
        val drillDownResult = drillDownCollectorManager?.let { mgr ->
            replay(mgr, drillDownFacetsCollector.getMatchingDocs())
        }
        val sidewaysResults = LinkedHashMap<String, R>(filteredSidewaysManagers.size)
        for ((dim, mgr) in filteredSidewaysManagers) {
            val matching = drillSidewaysCollectorsByDim[dim]?.getMatchingDocs().orEmpty()
            sidewaysResults[dim] = replay(mgr, matching)
        }
        return Result(drillDownResult, sidewaysResults)
    }

    private fun <COL : Collector, RES> replay(
        manager: CollectorManager<COL, RES>,
        matchingDocs: List<FacetsCollector.MatchingDocs>,
    ): RES {
        if (matchingDocs.none { it.totalHits > 0 }) {
            return manager.reduce(emptyList())
        }
        val collector = manager.newCollector()
        for (md in matchingDocs) {
            if (md.docs.isEmpty()) continue
            val leafCollector = try {
                collector.getLeafCollector(md.context)
            } catch (_: CollectionTerminatedException) {
                continue
            }
            var currentScore = 0f
            val scores = md.scores
            val scorable = object : Scorable() {
                override fun score(): Float = currentScore
            }
            leafCollector.setScorer(scorable)
            try {
                for (i in md.docs.indices) {
                    if (scores != null) {
                        currentScore = scores[i]
                    }
                    leafCollector.collect(md.docs[i])
                }
                leafCollector.finish()
            } catch (_: CollectionTerminatedException) {
                leafCollector.finish()
            }
        }
        return manager.reduce(listOf(collector))
    }
}

/**
 * Bidirectional mapping between taxonomy ordinals and [FacetLabel]s backed by a [TaxonomyReader],
 * matching Apache Lucene's `org.apache.lucene.sandbox.facet.labels.TaxonomyOrdLabelBiMap`.
 */
public class TaxonomyOrdLabelBiMap(
    private val taxoReader: TaxonomyReader,
) : OrdToLabel, LabelToOrd {
    override fun getLabel(ordinal: Int): FacetLabel? =
        taxoReader.getPath(ordinal)?.let { FacetLabel(it) }

    override fun getOrd(facetLabel: FacetLabel): Int {
        val ord = taxoReader.getOrdinal(facetLabel.components)
        return if (ord == TaxonomyReader.INVALID_ORDINAL) LabelToOrd.INVALID_ORD else ord
    }
}

/**
 * Filters [sourceOrds] to direct children of [parentOrd] using taxonomy [parents] adjacency,
 * preserving source ordinal order, matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.iterators.TaxonomyChildrenOrdinalIterator`.
 */
public class TaxonomyChildrenOrdinalIterator(
    private val sourceOrds: OrdinalIterator,
    private val parents: IntArray,
    private val parentOrd: Int,
) : OrdinalIterator {
    /** Convenience constructor reading `parents()` from [taxoReader]. */
    public constructor(
        sourceOrds: OrdinalIterator,
        taxoReader: TaxonomyReader,
        parentOrd: Int,
    ) : this(sourceOrds, taxoReader.parents(), parentOrd)

    init {
        require(parentOrd != LabelToOrd.INVALID_ORD) { "Parent ordinal is not valid" }
    }

    override fun nextOrd(): Int {
        while (true) {
            val ord = sourceOrds.nextOrd()
            if (ord == OrdinalIterator.NO_MORE_ORDS) return OrdinalIterator.NO_MORE_ORDS
            if (ord in parents.indices && parents[ord] == parentOrd) {
                return ord
            }
        }
    }
}

/**
 * [FacetCutter] reading indexed taxonomy ordinals from `SortedNumericDocValues` in [indexFieldName]
 * and rolling up single-valued taxonomy hierarchies via [taxoReader], matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.cutters.TaxonomyFacetsCutter`.
 */
public class TaxonomyFacetsCutter(
    private val indexFieldName: String,
    private val facetsConfig: FacetsConfig,
    private val taxoReader: TaxonomyReader,
    private val disableRollup: Boolean = false,
) : FacetCutter {
    private var children: IntArray? = null
    private var siblings: IntArray? = null

    private fun ensureChildren(): IntArray =
        children ?: taxoReader.children().also { children = it }

    private fun ensureSiblings(): IntArray =
        siblings ?: taxoReader.siblings().also { siblings = it }

    override fun createLeafCutter(context: LeafReaderContext): LeafFacetCutter {
        val multiValued = DocValues.getSortedNumeric(context.reader, indexFieldName)
        return object : LeafFacetCutter {
            private var values: LongArray = LongArray(0)
            private var cursor = 0

            override fun advanceExact(doc: Int): Boolean {
                if (!multiValued.advanceExact(doc)) {
                    values = LongArray(0)
                    cursor = 0
                    return false
                }
                values = multiValued.longValues()
                cursor = 0
                return values.isNotEmpty()
            }

            override fun nextOrd(): Int {
                if (cursor < values.size) {
                    return values[cursor++].toInt()
                }
                return OrdinalIterator.NO_MORE_ORDS
            }
        }
    }

    override fun getOrdinalsToRollup(): OrdinalIterator? {
        if (disableRollup) return null
        val dimOrds = ArrayList<Int>()
        for ((dim, cfg) in facetsConfig.getDimConfigs()) {
            if (!cfg.multiValued && cfg.indexFieldName == indexFieldName) {
                val ord = taxoReader.getOrdinal(listOf(dim))
                if (ord != TaxonomyReader.INVALID_ORDINAL) {
                    dimOrds.add(ord)
                }
            }
        }
        return OrdinalIterator.fromArray(dimOrds.toIntArray())
    }

    override fun getChildrenOrds(ord: Int): OrdinalIterator {
        val ch = ensureChildren()
        val sb = ensureSiblings()
        if (ord !in ch.indices) return OrdinalIterator.EMPTY
        return object : OrdinalIterator {
            private var currentChild = ord

            override fun nextOrd(): Int {
                currentChild = if (currentChild == ord) ch[currentChild] else sb[currentChild]
                return if (currentChild != TaxonomyReader.INVALID_ORDINAL) {
                    currentChild
                } else {
                    OrdinalIterator.NO_MORE_ORDS
                }
            }
        }
    }
}

/**
 * [FacetBuilder] for sidecar taxonomy facets sharing collection across dimensions in the same
 * index field and defaulting to count-descending sorting, matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.utils.TaxonomyFacetBuilder`.
 */
public class TaxonomyFacetBuilder(
    private val facetsConfig: FacetsConfig,
    private val taxonomyReader: TaxonomyReader,
    dimension: String,
    vararg path: String,
) : BaseFacetBuilder<TaxonomyFacetBuilder>(dimension, *path) {
    private data class CollectionKey(
        val indexFieldName: String,
    )

    private val dimConfig: FacetsConfig.DimConfig
    private val indexFieldName: String
    private val key: CollectionKey
    private var taxoOrdLabels: TaxonomyOrdLabelBiMap? = null
    private var cachedParentOrd: Int = LabelToOrd.INVALID_ORD

    init {
        require(facetsConfig.isDimConfigured(dimension)) {
            "Dimension config for $dimension is required. Call one of FacetsConfig's setters with a default value."
        }
        dimConfig = facetsConfig.getDimConfig(dimension)
        indexFieldName = dimConfig.indexFieldName
        key = CollectionKey(indexFieldName)
        withSortByCount()
    }

    override fun collectionKey(): Any = key

    override fun getFacetCutter(): FacetCutter =
        TaxonomyFacetsCutter(indexFieldName, facetsConfig, taxonomyReader)

    private fun getParentOrd(): Int {
        if (cachedParentOrd == LabelToOrd.INVALID_ORD) {
            val labelPath = buildList(1 + path.size) {
                add(dimension)
                addAll(path)
            }
            cachedParentOrd = getOrdToLabel().getOrd(FacetLabel(labelPath))
        }
        return cachedParentOrd
    }

    override fun getMatchingOrdinalIterator(): OrdinalIterator {
        val pOrd = getParentOrd()
        if (pOrd == LabelToOrd.INVALID_ORD) return OrdinalIterator.EMPTY
        return TaxonomyChildrenOrdinalIterator(
            super.getMatchingOrdinalIterator(),
            taxonomyReader.parents(),
            pOrd,
        )
    }

    override fun getOverallValue(): Int {
        if (!dimConfig.multiValued || dimConfig.requireDimCount) {
            val pOrd = getParentOrd()
            return if (pOrd == LabelToOrd.INVALID_ORD) 0 else getValue(pOrd)
        }
        return -1
    }

    override fun getOrdToLabel(): TaxonomyOrdLabelBiMap =
        taxoOrdLabels ?: TaxonomyOrdLabelBiMap(taxonomyReader).also { taxoOrdLabels = it }

    override fun self(): TaxonomyFacetBuilder = this
}

