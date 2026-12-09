package com.oddlyclever.kucene.store

/**
 * Base class for selection algorithms (computing the `k`-th smallest element in `[from, to)`
 * and partitioning smaller/larger elements around it).
 *
 * Ports Apache Lucene's `org.apache.lucene.util.Selector`.
 */
public abstract class Selector protected constructor() {

    /**
     * Reorders elements in `[from, to)` so that the element at position [k] is the same as if all
     * elements were sorted, `[from, k)` only contains elements `<=` slot [k], and `(k, to)` only
     * contains elements `>=` slot [k].
     */
    public abstract fun select(from: Int, to: Int, k: Int)

    internal fun checkArgs(from: Int, to: Int, k: Int) {
        if (k < from) {
            throw IllegalArgumentException("k must be >= from")
        }
        if (k >= to) {
            throw IllegalArgumentException("k must be < to")
        }
    }

    /** Swaps values at slots [i] and [j]. */
    protected abstract fun swap(i: Int, j: Int)
}

/**
 * Adaptive [Selector] implementation based on Quickselect (median-of-3 / ninther pivot selection
 * with 3-way partitioning), falling back to a guaranteed linear-time median-of-medians algorithm
 * (`BFPRT`) if recursion depth exceeds `2 * log2(n)`.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.IntroSelector`.
 */
public abstract class IntroSelector protected constructor() : Selector() {

    /**
     * Saves the value at slot [i] so that it can later be compared with other slots via
     * [comparePivot].
     */
    protected abstract fun setPivot(i: Int)

    /**
     * Compares the saved pivot against slot [j].
     *
     * Returns negative, zero, or positive if the pivot is less than, equal to, or greater than
     * slot [j].
     */
    protected abstract fun comparePivot(j: Int): Int

    /**
     * Compares slots [i] and [j]. By default delegates to [setPivot] and [comparePivot].
     */
    protected open fun compare(i: Int, j: Int): Int {
        setPivot(i)
        return comparePivot(j)
    }

    /** Selects the `k`-th smallest element in `[from, to)`. */
    public final override fun select(from: Int, to: Int, k: Int) {
        checkArgs(from, to, k)
        val maxDepth = 2 * (31 - (to - from).countLeadingZeroBits())
        quickSelect(from, to, k, maxDepth)
    }

    private fun quickSelect(startFrom: Int, startTo: Int, k: Int, initialMaxDepth: Int) {
        var from = startFrom
        var to = startTo
        var maxDepth = initialMaxDepth
        while (to - from > 1) {
            if (--maxDepth < 0) {
                slowSelect(from, to, k)
                return
            }

            val size = to - from
            val mid = (from + to) ushr 1
            if (size > SINGLE_MEDIAN_THRESHOLD) {
                val eighth = size ushr 3
                val twoEighth = eighth shl 1
                medianOf3(from, from + eighth, from + twoEighth)
                medianOf3(mid - eighth, mid, mid + eighth)
                medianOf3(to - 1 - twoEighth, to - 1 - eighth, to - 1)
                medianOf3(from + eighth, mid, to - 1 - eighth)
            } else {
                medianOf3(from, mid, to - 1)
            }

            // 3-way partition around pivot at mid
            setPivot(mid)
            var lt = from
            var i = from
            var gt = to - 1
            while (i <= gt) {
                // comparePivot(i) returns > 0 when pivot > slot[i], i.e. slot[i] < pivot
                val cmp = comparePivot(i)
                if (cmp > 0) {
                    swap(lt++, i++)
                } else if (cmp < 0) {
                    swap(i, gt--)
                } else {
                    ++i
                }
            }

            if (k < lt) {
                to = lt
            } else if (k > gt) {
                from = gt + 1
            } else {
                return
            }
        }
    }

    /**
     * Guaranteed linear-time median-of-medians fallback selection on `[from, to)` for index [k].
     */
    private fun slowSelect(startFrom: Int, startTo: Int, k: Int) {
        var from = startFrom
        var to = startTo
        while (to - from > 1) {
            val medianIndex = medianOfMedians(from, to)
            setPivot(medianIndex)
            var lt = from
            var i = from
            var gt = to - 1
            while (i <= gt) {
                val cmp = comparePivot(i)
                if (cmp > 0) {
                    swap(lt++, i++)
                } else if (cmp < 0) {
                    swap(i, gt--)
                } else {
                    ++i
                }
            }
            if (k < lt) {
                to = lt
            } else if (k > gt) {
                from = gt + 1
            } else {
                return
            }
        }
    }

    private fun medianOfMedians(from: Int, to: Int): Int {
        var numMedians = 0
        var g = from
        while (g < to) {
            val groupEnd = minOf(g + 5, to)
            insertionSort(g, groupEnd)
            val median = (g + groupEnd - 1) ushr 1
            swap(from + numMedians, median)
            numMedians++
            g = groupEnd
        }
        if (numMedians == 1) {
            return from
        }
        val midMedian = from + (numMedians ushr 1)
        slowSelect(from, from + numMedians, midMedian)
        return midMedian
    }

    private fun insertionSort(from: Int, to: Int) {
        for (i in from + 1 until to) {
            var current = i
            while (current > from && compare(current - 1, current) > 0) {
                swap(current - 1, current)
                --current
            }
        }
    }

    private fun medianOf3(i: Int, j: Int, k: Int) {
        if (compare(i, j) > 0) swap(i, j)
        if (compare(j, k) > 0) {
            swap(j, k)
            if (compare(i, j) > 0) swap(i, j)
        }
    }

    private companion object {
        private const val SINGLE_MEDIAN_THRESHOLD: Int = 40
    }
}

/**
 * Most-Significant-Byte (MSB) radix [Selector] for variable- or fixed-length byte keys up to
 * [maxLength] bytes long.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.RadixSelector`.
 */
public abstract class RadixSelector protected constructor(
    private val maxLength: Int,
) : Selector() {

    private val histogram = IntArray(HISTOGRAM_SIZE)
    private val commonPrefix = IntArray(minOf(24, maxLength))

    /**
     * Returns the unsigned byte value (`0..255`) at byte offset [k] of slot [i], or `-1` if slot
     * [i] has fewer than `k + 1` bytes.
     */
    protected abstract fun byteAt(i: Int, k: Int): Int

    /**
     * Returns a fallback [Selector] used when the range has at most [LENGTH_THRESHOLD] elements
     * or recursion reaches [LEVEL_THRESHOLD]. By default returns an [IntroSelector] comparing
     * bytes starting at offset [d].
     */
    protected open fun getFallbackSelector(d: Int): Selector = object : IntroSelector() {
        private var pivot = ByteArray(16)
        private var pivotLen = 0

        override fun swap(i: Int, j: Int) {
            this@RadixSelector.swap(i, j)
        }

        override fun setPivot(i: Int) {
            pivotLen = 0
            var o = d
            while (o < maxLength) {
                val b = byteAt(i, o)
                if (b < 0) break
                if (pivotLen == pivot.size) {
                    pivot = pivot.copyOf(pivot.size * 2)
                }
                pivot[pivotLen++] = b.toByte()
                ++o
            }
        }

        override fun comparePivot(j: Int): Int {
            for (idx in 0 until pivotLen) {
                val o = d + idx
                val b1 = pivot[idx].toInt() and 0xFF
                val b2 = if (o >= maxLength) -1 else byteAt(j, o)
                if (b2 < 0) return 1
                if (b1 != b2) return b1 - b2
            }
            if (d + pivotLen >= maxLength) return 0
            val b2 = byteAt(j, d + pivotLen)
            return if (b2 < 0) 0 else -1
        }
    }

    /** Selects the `k`-th smallest element in `[from, to)`. */
    public override fun select(from: Int, to: Int, k: Int) {
        checkArgs(from, to, k)
        select(from, to, k, 0, 0)
    }

    private fun select(from: Int, to: Int, k: Int, d: Int, l: Int) {
        if (to - from <= LENGTH_THRESHOLD || l >= LEVEL_THRESHOLD) {
            getFallbackSelector(d).select(from, to, k)
            return
        }
        radixSelect(from, to, k, d, l)
    }

    private fun getBucket(i: Int, d: Int): Int = byteAt(i, d) + 1

    private fun radixSelect(from: Int, to: Int, k: Int, d: Int, l: Int) {
        histogram.fill(0)

        val maxPrefix = minOf(commonPrefix.size, maxLength - d)
        var commonPrefixLength = 0
        while (commonPrefixLength < maxPrefix) {
            val b = getBucket(from, d + commonPrefixLength)
            commonPrefix[commonPrefixLength] = b
            ++commonPrefixLength
            if (b == 0) break
        }

        var i = from + 1
        while (i < to) {
            for (j in 0 until commonPrefixLength) {
                val b = getBucket(i, d + j)
                if (b != commonPrefix[j]) {
                    commonPrefixLength = j
                    if (commonPrefixLength == 0) {
                        histogram[commonPrefix[0]] = i - from
                        histogram[b] = 1
                        buildHistogram(i + 1, to, d, histogram)
                        partitionAndSelect(from, to, k, d, l)
                        return
                    }
                    break
                }
            }
            ++i
        }

        // All elements in [from, to) share commonPrefixLength buckets starting at d
        if (d + commonPrefixLength < maxLength && commonPrefix[commonPrefixLength - 1] > 0) {
            select(from, to, k, d + commonPrefixLength, l)
        }
    }

    private fun buildHistogram(from: Int, to: Int, d: Int, histogram: IntArray) {
        for (i in from until to) {
            histogram[getBucket(i, d)]++
        }
    }

    private fun partitionAndSelect(from: Int, to: Int, k: Int, d: Int, l: Int) {
        var bucketFrom = from
        var targetBucket = -1
        for (b in 0 until HISTOGRAM_SIZE) {
            val count = histogram[b]
            val bucketTo = bucketFrom + count
            if (k < bucketTo) {
                targetBucket = b
                break
            }
            bucketFrom = bucketTo
        }

        var left = from
        var mid = from
        var right = to - 1
        while (mid <= right) {
            val b = getBucket(mid, d)
            if (b < targetBucket) {
                swap(left++, mid++)
            } else if (b > targetBucket) {
                swap(mid, right--)
            } else {
                ++mid
            }
        }

        if (targetBucket > 0 && d + 1 < maxLength && right + 1 - left > 1) {
            select(left, right + 1, k, d + 1, l + 1)
        }
    }

    internal companion object {
        internal const val LEVEL_THRESHOLD: Int = 8
        internal const val HISTOGRAM_SIZE: Int = 257
        internal const val LENGTH_THRESHOLD: Int = 100
    }
}
