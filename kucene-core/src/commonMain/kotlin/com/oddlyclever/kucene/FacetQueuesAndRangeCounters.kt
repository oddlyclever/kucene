package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.PriorityQueue
import com.oddlyclever.kucene.store.index.FixedBitSet

/**
 * Abstract bounded min-heap keeping the top-N facet ordinals ordered by descending numeric value
 * and tie-broken by ascending ordinal, matching Apache Lucene's
 * `org.apache.lucene.facet.TopOrdAndNumberQueue`.
 */
public abstract class TopOrdAndNumberQueue(
    topN: Int,
) : PriorityQueue<TopOrdAndNumberQueue.OrdAndValue>(
    topN,
    LessThan { a, b -> a.lessThan(b) },
) {
    /** Single ordinal-and-value entry held inside a [TopOrdAndNumberQueue]. */
    public abstract class OrdAndValue {
        /** Facet ordinal of this entry. */
        public var ord: Int = 0

        /**
         * Returns `true` if this entry ranks lower than [other] and should therefore be evicted
         * from the min-heap first.
         */
        public abstract fun lessThan(other: OrdAndValue): Boolean

        /** Returns the numeric value associated with [ord]. */
        public abstract fun getValue(): Number
    }

    /** Allocates a fresh [OrdAndValue] instance matching this queue's numeric type. */
    public abstract fun newOrdAndValue(): OrdAndValue
}

/**
 * [TopOrdAndNumberQueue] storing `Int` facet counts, retaining highest counts and breaking ties
 * in favor of smaller ordinals, matching Apache Lucene's
 * `org.apache.lucene.facet.TopOrdAndIntQueue`.
 */
public open class TopOrdAndIntQueue(
    topN: Int,
) : TopOrdAndNumberQueue(topN) {
    /** Entry holding a facet [ord] and an `Int` [value]. */
    public class OrdAndInt : OrdAndValue() {
        /** Integer count or score for [ord]. */
        public var value: Int = 0

        override fun lessThan(other: OrdAndValue): Boolean {
            val otherInt = other as OrdAndInt
            if (value < otherInt.value) return true
            if (value > otherInt.value) return false
            return ord > otherInt.ord
        }

        override fun getValue(): Number = value
    }

    override fun newOrdAndValue(): OrdAndValue = OrdAndInt()
}

/**
 * [TopOrdAndNumberQueue] storing `Float` facet values, retaining highest values and breaking ties
 * in favor of smaller ordinals, matching Apache Lucene's
 * `org.apache.lucene.facet.TopOrdAndFloatQueue`.
 */
public open class TopOrdAndFloatQueue(
    topN: Int,
) : TopOrdAndNumberQueue(topN) {
    /** Entry holding a facet [ord] and a `Float` [value]. */
    public class OrdAndFloat : OrdAndValue() {
        /** Floating-point aggregation or weight for [ord]. */
        public var value: Float = 0f

        override fun lessThan(other: OrdAndValue): Boolean {
            val otherFloat = other as OrdAndFloat
            if (value < otherFloat.value) return true
            if (value > otherFloat.value) return false
            return ord > otherFloat.ord
        }

        override fun getValue(): Number = value
    }

    override fun newOrdAndValue(): OrdAndValue = OrdAndFloat()
}

/**
 * Elementary-interval numeric range counter supporting both single-valued and monotonically
 * sorted multi-valued documents, matching Apache Lucene's
 * `org.apache.lucene.facet.range.LongRangeCounter`.
 */
public abstract class LongRangeCounter protected constructor(
    private val countBuffer: IntArray,
) {
    /**
     * Last elementary interval matched within the active multi-valued document so sorted repeated
     * or finer values advance monotonically.
     */
    protected var multiValuedDocLastSeenElementaryInterval: Int = -1

    /** Closed inclusive integer sub-interval `[start, end]`. */
    protected class InclusiveRange(
        /** Inclusive lower bound. */
        public val start: Long,
        /** Inclusive upper bound. */
        public val end: Long,
    ) {
        init {
            require(end >= start) { "Invalid InclusiveRange: $start > $end" }
        }

        override fun toString(): String = "$start to $end"
    }

    /** Begins tracking hits for a new multi-valued document. */
    public open fun startMultiValuedDoc() {
        multiValuedDocLastSeenElementaryInterval = -1
    }

    /**
     * Finishes tracking the active multi-valued document, returning `true` iff it contributed to
     * at least one requested range.
     */
    public abstract fun endMultiValuedDoc(): Boolean

    /** Records a single value [v] for a single-valued document. */
    public open fun addSingleValued(v: Long) {
        val b = boundaries()
        var lo = 0
        var hi = b.size - 1
        while (true) {
            val mid = (lo + hi) ushr 1
            if (v <= b[mid]) {
                if (mid == 0) {
                    processSingleValuedHit(mid)
                    return
                } else {
                    hi = mid - 1
                }
            } else if (v > b[mid + 1]) {
                lo = mid + 1
            } else {
                processSingleValuedHit(mid + 1)
                return
            }
        }
    }

    /**
     * Records a value [v] for the current multi-valued document (values within a document must be
     * supplied in non-decreasing order).
     */
    public fun addMultiValued(v: Long) {
        if (rangeCount() == 0) return
        val b = boundaries()
        if (multiValuedDocLastSeenElementaryInterval != -1 &&
            v <= b[multiValuedDocLastSeenElementaryInterval]
        ) {
            return
        }
        val nextCandidate = multiValuedDocLastSeenElementaryInterval + 1
        if (nextCandidate == b.size) return

        var lo = nextCandidate
        var hi = b.size - 1
        while (true) {
            val mid = (lo + hi) ushr 1
            if (v <= b[mid]) {
                if (mid == nextCandidate) {
                    processMultiValuedHit(mid)
                    multiValuedDocLastSeenElementaryInterval = mid
                    return
                } else {
                    hi = mid - 1
                }
            } else if (v > b[mid + 1]) {
                lo = mid + 1
            } else {
                val idx = mid + 1
                processMultiValuedHit(idx)
                multiValuedDocLastSeenElementaryInterval = idx
                return
            }
        }
    }

    /**
     * Flushes any deferred counts into [countBuffer] and returns the count of single-valued docs
     * that did not match any requested range.
     */
    public abstract fun finish(): Int

    /** Exclusive upper inclusive endpoints (`end`) of each elementary interval in sorted order. */
    protected abstract fun boundaries(): LongArray

    /** Records one hit against elementary interval [elementaryIntervalNum] for a single-valued doc. */
    protected abstract fun processSingleValuedHit(elementaryIntervalNum: Int)

    /** Records one hit against elementary interval [elementaryIntervalNum] for a multi-valued doc. */
    protected abstract fun processMultiValuedHit(elementaryIntervalNum: Int)

    /** Increments the count for requested range [rangeNum] by `1`. */
    protected fun increment(rangeNum: Int) {
        countBuffer[rangeNum]++
    }

    /** Increments the count for requested range [rangeNum] by [count]. */
    protected fun increment(rangeNum: Int, count: Int) {
        countBuffer[rangeNum] += count
    }

    /** Number of requested ranges tracked by [countBuffer]. */
    protected fun rangeCount(): Int = countBuffer.size

    public companion object {
        /**
         * Creates either an [ExclusiveLongRangeCounter] (when all [ranges] are pairwise disjoint)
         * or an [OverlappingLongRangeCounter] (otherwise), populating [countBuffer].
         */
        public fun create(ranges: Array<LongRange>, countBuffer: IntArray): LongRangeCounter =
            if (hasOverlappingRanges(ranges)) {
                OverlappingLongRangeCounter(ranges, countBuffer)
            } else {
                ExclusiveLongRangeCounter(ranges, countBuffer)
            }

        private fun hasOverlappingRanges(ranges: Array<LongRange>): Boolean {
            if (ranges.isEmpty()) return false
            val sorted = ranges.copyOf()
            sorted.sortWith { a, b -> a.min.compareTo(b.min) }
            var previousMax = sorted[0].max
            for (i in 1 until sorted.size) {
                if (sorted[i].min <= previousMax) return true
                previousMax = sorted[i].max
            }
            return false
        }
    }
}

/**
 * [LongRangeCounter] specialized for pairwise-disjoint [LongRange]s via direct binary search over
 * elementary intervals, matching Apache Lucene's
 * `org.apache.lucene.facet.range.ExclusiveLongRangeCounter`.
 */
public open class ExclusiveLongRangeCounter(
    ranges: Array<LongRange>,
    countBuffer: IntArray,
) : LongRangeCounter(countBuffer) {
    private val boundariesArray: LongArray
    private val rangeNums: IntArray
    private var missingCount: Int = 0
    private var multiValuedDocMatchedRange: Boolean = false

    init {
        val sortedRanges = Array(ranges.size) { idx -> LongRangeAndPos(ranges[idx], idx) }
        sortedRanges.sortWith { a, b -> a.range.min.compareTo(b.range.min) }

        val elementaryIntervals = buildElementaryIntervals(sortedRanges)
        boundariesArray = LongArray(elementaryIntervals.size)
        rangeNums = IntArray(elementaryIntervals.size) { -1 }
        var currRange = 0
        for (i in boundariesArray.indices) {
            boundariesArray[i] = elementaryIntervals[i].end
            if (currRange < sortedRanges.size) {
                val curr = sortedRanges[currRange]
                if (boundariesArray[i] == curr.range.max) {
                    rangeNums[i] = curr.pos
                    currRange++
                }
            }
        }
    }

    override fun startMultiValuedDoc() {
        super.startMultiValuedDoc()
        multiValuedDocMatchedRange = false
    }

    override fun endMultiValuedDoc(): Boolean = multiValuedDocMatchedRange

    override fun addSingleValued(v: Long) {
        if (rangeCount() == 0) {
            missingCount++
            return
        }
        super.addSingleValued(v)
    }

    override fun finish(): Int = missingCount

    override fun boundaries(): LongArray = boundariesArray

    override fun processSingleValuedHit(elementaryIntervalNum: Int) {
        val rangeNum = rangeNums[elementaryIntervalNum]
        if (rangeNum != -1) {
            increment(rangeNum)
        } else {
            missingCount++
        }
    }

    override fun processMultiValuedHit(elementaryIntervalNum: Int) {
        val rangeNum = rangeNums[elementaryIntervalNum]
        if (rangeNum != -1) {
            increment(rangeNum)
            multiValuedDocMatchedRange = true
        }
    }

    private class LongRangeAndPos(val range: LongRange, val pos: Int)

    private companion object {
        private fun buildElementaryIntervals(sortedRanges: Array<LongRangeAndPos>): List<InclusiveRange> {
            val intervals = ArrayList<InclusiveRange>()
            var prev = Long.MIN_VALUE
            for (entry in sortedRanges) {
                if (entry.range.min > prev) {
                    intervals.add(InclusiveRange(prev, entry.range.min - 1L))
                }
                intervals.add(InclusiveRange(entry.range.min, entry.range.max))
                prev = entry.range.max + 1L
            }
            if (intervals.isNotEmpty()) {
                val lastEnd = intervals[intervals.lastIndex].end
                if (lastEnd < Long.MAX_VALUE) {
                    intervals.add(InclusiveRange(lastEnd + 1L, Long.MAX_VALUE))
                }
            } else {
                intervals.add(InclusiveRange(Long.MIN_VALUE, Long.MAX_VALUE))
            }
            return intervals
        }
    }
}

/**
 * Segment-tree [LongRangeCounter] supporting arbitrary overlapping [LongRange]s without
 * double-counting multi-valued documents, matching Apache Lucene's
 * `org.apache.lucene.facet.range.OverlappingLongRangeCounter`.
 */
public open class OverlappingLongRangeCounter(
    ranges: Array<LongRange>,
    countBuffer: IntArray,
) : LongRangeCounter(countBuffer) {
    /** Node in the segment tree over elementary intervals. */
    public class LongRangeNode(
        /** Inclusive lower bound covered by this node. */
        public val start: Long,
        /** Inclusive upper bound covered by this node. */
        public val end: Long,
        /** Left child subtree, or `null` at a leaf. */
        public val left: LongRangeNode?,
        /** Right child subtree, or `null` at a leaf. */
        public val right: LongRangeNode?,
        /** Elementary interval index at leaves, or `-1` at internal nodes. */
        public val elementaryIntervalIndex: Int,
    ) {
        internal var outputs: MutableList<Int>? = null

        internal fun addOutputs(index: Int, range: LongRange) {
            if (start >= range.min && end <= range.max) {
                val out = outputs ?: ArrayList<Int>().also { outputs = it }
                out.add(index)
            } else if (left != null) {
                left.addOutputs(index, range)
                right!!.addOutputs(index, range)
            }
        }

        override fun toString(): String = buildString { toString(this, 0) }

        private fun toString(sb: StringBuilder, depth: Int) {
            repeat(depth) { sb.append("  ") }
            if (left == null) {
                sb.append("leaf: ").append(start).append(" to ").append(end)
            } else {
                sb.append("node: ").append(start).append(" to ").append(end)
            }
            outputs?.let { sb.append(" outputs=").append(it) }
            sb.append('\n')
            left?.toString(sb, depth + 1)
            right?.toString(sb, depth + 1)
        }
    }

    private val root: LongRangeNode
    private val boundariesArray: LongArray
    private var hasUnflushedCounts: Boolean = false
    private var singleValuedElementaryIntervalCounts: IntArray? = null
    private var multiValuedDocElementaryIntervalHits: FixedBitSet? = null
    private var multiValuedDocRangeHits: FixedBitSet? = null
    private var elementaryIntervalUpto: Int = 0
    private var missingCount: Int = 0

    init {
        val elementaryIntervals = buildElementaryIntervals(ranges)
        root = split(0, elementaryIntervals.size, elementaryIntervals)
        for (i in ranges.indices) {
            root.addOutputs(i, ranges[i])
        }
        boundariesArray = LongArray(elementaryIntervals.size) { idx -> elementaryIntervals[idx].end }
    }

    override fun startMultiValuedDoc() {
        super.startMultiValuedDoc()
        val existing = multiValuedDocElementaryIntervalHits
        if (existing == null) {
            multiValuedDocElementaryIntervalHits = FixedBitSet(boundariesArray.size)
        } else {
            existing.clear()
        }
    }

    override fun endMultiValuedDoc(): Boolean {
        val elemHits = checkNotNull(multiValuedDocElementaryIntervalHits) {
            "must call startMultiValuedDoc() first"
        }
        if (rangeCount() == 0) return false
        val rangeHits = multiValuedDocRangeHits?.also { it.clear() }
            ?: FixedBitSet(rangeCount()).also { multiValuedDocRangeHits = it }
        elementaryIntervalUpto = 0
        rollupMultiValued(root, elemHits, rangeHits)

        var contributed = false
        var i = rangeHits.nextSetBit(0)
        while (i >= 0) {
            increment(i)
            contributed = true
            i = if (i + 1 < rangeHits.length) rangeHits.nextSetBit(i + 1) else -1
        }
        return contributed
    }

    override fun finish(): Int {
        if (!hasUnflushedCounts) return 0
        missingCount = 0
        elementaryIntervalUpto = 0
        rollupSingleValued(root, sawOutputs = false)
        return missingCount
    }

    override fun boundaries(): LongArray = boundariesArray

    override fun processSingleValuedHit(elementaryIntervalNum: Int) {
        val counts = singleValuedElementaryIntervalCounts
            ?: IntArray(boundariesArray.size).also { singleValuedElementaryIntervalCounts = it }
        counts[elementaryIntervalNum]++
        hasUnflushedCounts = true
    }

    override fun processMultiValuedHit(elementaryIntervalNum: Int) {
        val hits = checkNotNull(multiValuedDocElementaryIntervalHits) {
            "must call startMultiValuedDoc() first"
        }
        hits.set(elementaryIntervalNum)
    }

    private fun rollupSingleValued(node: LongRangeNode, sawOutputs: Boolean): Int {
        val seenOut = sawOutputs || node.outputs != null
        val count: Int
        if (node.left != null) {
            count = rollupSingleValued(node.left, seenOut) + rollupSingleValued(node.right!!, seenOut)
        } else {
            count = singleValuedElementaryIntervalCounts!![elementaryIntervalUpto++]
            if (!seenOut) {
                missingCount += count
            }
        }
        node.outputs?.let { outs ->
            for (rangeIdx in outs) {
                increment(rangeIdx, count)
            }
        }
        return count
    }

    private fun rollupMultiValued(
        node: LongRangeNode,
        elemHits: FixedBitSet,
        rangeHits: FixedBitSet,
    ): Boolean {
        val containedHit = if (node.left != null) {
            val l = rollupMultiValued(node.left, elemHits, rangeHits)
            val r = rollupMultiValued(node.right!!, elemHits, rangeHits)
            l || r
        } else {
            elemHits.get(elementaryIntervalUpto++)
        }
        if (containedHit) {
            node.outputs?.let { outs ->
                for (rangeIdx in outs) {
                    rangeHits.set(rangeIdx)
                }
            }
        }
        return containedHit
    }

    private companion object {
        private fun split(
            start: Int,
            end: Int,
            elementaryIntervals: List<InclusiveRange>,
        ): LongRangeNode {
            return if (start == end - 1) {
                val range = elementaryIntervals[start]
                LongRangeNode(range.start, range.end, null, null, start)
            } else {
                val mid = (start + end) ushr 1
                val left = split(start, mid, elementaryIntervals)
                val right = split(mid, end, elementaryIntervals)
                LongRangeNode(left.start, right.end, left, right, -1)
            }
        }

        private fun buildElementaryIntervals(ranges: Array<LongRange>): List<InclusiveRange> {
            val endsMap = HashMap<Long, Int>()
            endsMap[Long.MIN_VALUE] = 1
            endsMap[Long.MAX_VALUE] = 2

            for (range in ranges) {
                endsMap[range.min] = (endsMap[range.min] ?: 0) or 1
                endsMap[range.max] = (endsMap[range.max] ?: 0) or 2
            }

            val endsList = endsMap.keys.toLongArray()
            endsList.sort()

            val intervals = ArrayList<InclusiveRange>()
            var upto = 1
            var v = endsList[0]
            var prev: Long
            if (endsMap[v] == 3) {
                intervals.add(InclusiveRange(v, v))
                prev = v + 1L
            } else {
                prev = v
            }

            while (upto < endsList.size) {
                v = endsList[upto]
                when (endsMap[v]) {
                    3 -> {
                        if (v > prev) {
                            intervals.add(InclusiveRange(prev, v - 1L))
                        }
                        intervals.add(InclusiveRange(v, v))
                        prev = v + 1L
                    }
                    1 -> {
                        if (v > prev) {
                            intervals.add(InclusiveRange(prev, v - 1L))
                        }
                        prev = v
                    }
                    else -> {
                        intervals.add(InclusiveRange(prev, v))
                        prev = v + 1L
                    }
                }
                upto++
            }
            return intervals
        }
    }
}
