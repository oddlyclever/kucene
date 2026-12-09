package com.oddlyclever.kucene.store

import kotlin.jvm.JvmStatic

/**
 * Base class for sorting algorithms of Lucene-like indexable ranges `[from, to)` that operate
 * via index-based comparisons and swaps.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.Sorter`.
 */
public abstract class Sorter protected constructor() {

    private var pivotIndex: Int = 0

    /**
     * Compares slots [i] and [j].
     *
     * The contract matches [Comparable.compareTo]: returns a negative integer, zero, or a positive
     * integer if the element at [i] is less than, equal to, or greater than the element at [j].
     */
    protected abstract fun compare(i: Int, j: Int): Int

    /** Swaps values at slots [i] and [j]. */
    protected abstract fun swap(i: Int, j: Int)

    /**
     * Saves the value at slot [i] so that it can later be compared with other slots via
     * [comparePivot].
     */
    protected open fun setPivot(i: Int) {
        pivotIndex = i
    }

    /**
     * Compares the pivot previously set with [setPivot] against slot [j].
     *
     * Returns a negative integer, zero, or a positive integer if the pivot is less than, equal to,
     * or greater than slot [j].
     */
    protected open fun comparePivot(j: Int): Int = compare(pivotIndex, j)

    /** Sorts the range `[from, to)` in ascending order according to [compare]. */
    public abstract fun sort(from: Int, to: Int)

    internal fun checkRange(from: Int, to: Int) {
        if (to < from) {
            throw IllegalArgumentException("'to' must be >= 'from', got from=$from and to=$to")
        }
    }

    internal fun mergeInPlace(from: Int, mid: Int, to: Int) {
        if (from == mid || mid == to || compare(mid - 1, mid) <= 0) {
            return
        } else if (to - from == 2) {
            swap(mid - 1, mid)
            return
        }
        var f = from
        var t = to
        while (compare(f, mid) <= 0) {
            ++f
        }
        while (compare(mid - 1, t - 1) <= 0) {
            --t
        }
        val firstCut: Int
        val secondCut: Int
        val len11: Int
        val len22: Int
        if (mid - f > t - mid) {
            len11 = (mid - f) ushr 1
            firstCut = f + len11
            secondCut = lower(mid, t, firstCut)
            len22 = secondCut - mid
        } else {
            len22 = (t - mid) ushr 1
            secondCut = mid + len22
            firstCut = upper(f, mid, secondCut)
            len11 = firstCut - f
        }
        rotate(firstCut, mid, secondCut)
        val newMid = firstCut + len22
        mergeInPlace(f, firstCut, newMid)
        mergeInPlace(newMid, secondCut, t)
    }

    internal fun lower(from: Int, to: Int, valIndex: Int): Int {
        var len = to - from
        var f = from
        while (len > 0) {
            val half = len ushr 1
            val mid = f + half
            if (compare(mid, valIndex) < 0) {
                f = mid + 1
                len = len - half - 1
            } else {
                len = half
            }
        }
        return f
    }

    internal fun upper(from: Int, to: Int, valIndex: Int): Int {
        var len = to - from
        var f = from
        while (len > 0) {
            val half = len ushr 1
            val mid = f + half
            if (compare(valIndex, mid) < 0) {
                len = half
            } else {
                f = mid + 1
                len = len - half - 1
            }
        }
        return f
    }

    internal fun lower2(from: Int, to: Int, valIndex: Int): Int {
        var f = to - 1
        var t = to
        var delta = 1
        while (f > from) {
            if (compare(f, valIndex) < 0) {
                return lower(f, t, valIndex)
            }
            t = f
            f = maxOf(from, f - delta)
            delta = delta shl 1
        }
        return lower(from, t, valIndex)
    }

    internal fun upper2(from: Int, to: Int, valIndex: Int): Int {
        var f = from
        var t = f + 1
        var delta = 1
        while (t < to) {
            if (compare(valIndex, t) < 0) {
                return upper(f, t, valIndex)
            }
            f = t
            t = minOf(to, t + delta)
            delta = delta shl 1
        }
        return upper(f, to, valIndex)
    }

    internal fun reverse(from: Int, to: Int) {
        var f = from
        var t = to - 1
        while (f < t) {
            swap(f, t)
            ++f
            --t
        }
    }

    internal fun rotate(lo: Int, mid: Int, hi: Int) {
        if (mid - lo == hi - mid) {
            var l = lo
            var m = mid
            while (m < hi) {
                swap(l++, m++)
            }
        } else {
            doRotate(lo, mid, hi)
        }
    }

    /** Rotates `[lo, mid)` and `[mid, hi)` in place. */
    protected open fun doRotate(lo: Int, mid: Int, hi: Int) {
        if (lo == mid || mid == hi) return
        reverse(lo, mid)
        reverse(mid, hi)
        reverse(lo, hi)
    }

    /**
     * Sorts `[from, to)` using binary insertion sort (stable, `O(n^2)` swaps, `O(n log n)` comparisons).
     */
    internal fun binarySort(from: Int, to: Int) {
        binarySort(from, to, from + 1)
    }

    internal fun binarySort(from: Int, to: Int, startIndex: Int) {
        for (i in startIndex until to) {
            setPivot(i)
            var l = from
            var h = i - 1
            while (l <= h) {
                val mid = (l + h) ushr 1
                val cmp = comparePivot(mid)
                if (cmp < 0) {
                    h = mid - 1
                } else {
                    l = mid + 1
                }
            }
            for (j in i downTo l + 1) {
                swap(j - 1, j)
            }
        }
    }

    /**
     * Sorts `[from, to)` using straightforward insertion sort (stable).
     */
    internal fun insertionSort(from: Int, to: Int) {
        var i = from + 1
        while (i < to) {
            var current = i
            while (current > from) {
                if (compare(current - 1, current) > 0) {
                    swap(current - 1, current)
                    --current
                } else {
                    break
                }
            }
            ++i
        }
    }

    /**
     * Sorts `[from, to)` in-place using heap sort (`O(n log n)` worst case, unstable).
     */
    internal fun heapSort(from: Int, to: Int) {
        if (to - from <= 1) {
            return
        }
        heapify(from, to)
        for (end in to - 1 downTo from + 1) {
            swap(from, end)
            siftDown(from, from, end)
        }
    }

    private fun heapify(from: Int, to: Int) {
        for (i in heapParent(from, to - 1) downTo from) {
            siftDown(i, from, to)
        }
    }

    private fun siftDown(start: Int, from: Int, to: Int) {
        var i = start
        var leftChild = heapChild(from, i)
        while (leftChild < to) {
            val rightChild = leftChild + 1
            if (compare(i, leftChild) < 0) {
                if (rightChild < to && compare(leftChild, rightChild) < 0) {
                    swap(i, rightChild)
                    i = rightChild
                } else {
                    swap(i, leftChild)
                    i = leftChild
                }
            } else if (rightChild < to && compare(i, rightChild) < 0) {
                swap(i, rightChild)
                i = rightChild
            } else {
                break
            }
            leftChild = heapChild(from, i)
        }
    }

    internal companion object {
        internal const val BINARY_SORT_THRESHOLD: Int = 20
        internal const val INSERTION_SORT_THRESHOLD: Int = 16

        @JvmStatic
        internal fun heapParent(from: Int, i: Int): Int = ((i - 1 - from) ushr 1) + from

        @JvmStatic
        internal fun heapChild(from: Int, i: Int): Int = ((i - from) shl 1) + 1 + from
    }
}

/**
 * [Sorter] implementation based on Introsort (quicksort with median-of-3/ninther pivot selection
 * switching to [Sorter.heapSort] when recursion depth exceeds `2 * log2(n)` and
 * [Sorter.insertionSort] below [Sorter.INSERTION_SORT_THRESHOLD]).
 *
 * This algorithm is NOT stable.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.IntroSorter`.
 */
public abstract class IntroSorter protected constructor() : Sorter() {

    /**
     * Subclasses must implement [setPivot] and [comparePivot].
     */
    protected abstract override fun setPivot(i: Int)

    /**
     * Compares the saved pivot against slot [j].
     */
    protected abstract override fun comparePivot(j: Int): Int

    /**
     * Default implementation delegates to [setPivot] and [comparePivot].
     */
    protected override fun compare(i: Int, j: Int): Int {
        setPivot(i)
        return comparePivot(j)
    }

    /** Sorts `[from, to)` using Introsort. */
    public final override fun sort(from: Int, to: Int) {
        checkRange(from, to)
        val len = to - from
        if (len <= 1) return
        val maxDepth = 2 * (31 - len.countLeadingZeroBits())
        sort(from, to, maxDepth)
    }

    private fun sort(startFrom: Int, startTo: Int, initialMaxDepth: Int) {
        var from = startFrom
        var to = startTo
        var maxDepth = initialMaxDepth
        while (true) {
            val size = to - from
            if (size <= INSERTION_SORT_THRESHOLD) {
                if (size > 1) {
                    insertionSort(from, to)
                }
                return
            }
            if (--maxDepth < 0) {
                heapSort(from, to)
                return
            }

            val mid = (from + to) ushr 1
            if (size > SINGLE_MEDIAN_THRESHOLD) {
                val eighth = size ushr 3
                val twoEighth = eighth shl 1
                medianOf3(from, from + eighth, from + twoEighth)
                medianOf3(mid - eighth, mid, mid + eighth)
                medianOf3(to - 1 - twoEighth, to - 1 - eighth, to - 1)
                medianOf3(from + eighth, mid, to - 1 - eighth)
                swap(mid, to - 1)
            } else {
                medianOf3(from, mid, to - 1)
                swap(mid, to - 1)
            }

            setPivot(to - 1)
            var left = from - 1
            var right = to - 1
            while (true) {
                // Move right until element >= pivot
                while (++left < right && comparePivot(left) > 0) {
                    // continue
                }
                // Move left until element <= pivot
                while (--right > left && comparePivot(right) < 0) {
                    // continue
                }
                if (left >= right) break
                swap(left, right)
            }
            swap(left, to - 1)

            // Recurse on smaller partition and tail-iterate on larger partition
            if (left - from < to - (left + 1)) {
                sort(from, left, maxDepth)
                from = left + 1
            } else {
                sort(left + 1, to, maxDepth)
                to = left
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
 * [Sorter] implementation based on in-place merge sort (zero extra heap allocations).
 * Small subranges below [Sorter.BINARY_SORT_THRESHOLD] are sorted using binary insertion sort.
 *
 * This algorithm is stable.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.InPlaceMergeSorter`.
 */
public abstract class InPlaceMergeSorter protected constructor() : Sorter() {

    /** Sorts `[from, to)` using in-place merge sort. */
    public final override fun sort(from: Int, to: Int) {
        checkRange(from, to)
        mergeSort(from, to)
    }

    internal fun mergeSort(from: Int, to: Int) {
        if (to - from < BINARY_SORT_THRESHOLD) {
            binarySort(from, to)
        } else {
            val mid = (from + to) ushr 1
            mergeSort(from, mid)
            mergeSort(mid, to)
            mergeInPlace(from, mid, to)
        }
    }
}

/**
 * [Sorter] implementation based on the adaptive, stable TimSort algorithm.
 *
 * Subclasses provide temporary storage operations ([copy], [save], [restore], [compareSaved])
 * bounded by [maxTempSlots]. When merging two runs each larger than [maxTempSlots] (including
 * when `maxTempSlots == 0`), merges fall back to in-place merging.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.TimSorter`.
 */
public abstract class TimSorter protected constructor(
    private val maxTempSlots: Int,
) : Sorter() {

    private var minRun: Int = 0
    private var to: Int = 0
    private var stackSize: Int = 0
    private val runEnds: IntArray = IntArray(1 + STACKSIZE)
    private var minGallop: Int = MIN_GALLOP

    /**
     * Copies data from slot [src] to slot [dest].
     */
    protected abstract fun copy(src: Int, dest: Int)

    /**
     * Saves all elements between slots [i] (inclusive) and `i + len` (exclusive) into temporary
     * storage.
     */
    protected abstract fun save(i: Int, len: Int)

    /**
     * Restores element [i] from temporary storage into slot [j].
     */
    protected abstract fun restore(i: Int, j: Int)

    /**
     * Compares element [i] in temporary storage with slot [j] in the main collection.
     * Returns negative, zero, or positive matching [compare].
     */
    protected abstract fun compareSaved(i: Int, j: Int): Int

    /** Sorts `[from, to)` using TimSort. */
    public override fun sort(from: Int, to: Int) {
        checkRange(from, to)
        if (to - from <= 1) {
            return
        }
        reset(from, to)
        do {
            ensureInvariants()
            pushRunLen(nextRun())
        } while (runEnd(0) < to)
        exhaustStack()
        if (runEnd(0) != to) {
            throw IllegalStateException("Expected final run end to equal $to, got ${runEnd(0)}")
        }
    }

    private fun reset(from: Int, to: Int) {
        stackSize = 0
        runEnds[0] = from
        this.to = to
        minRun = computeMinRun(to - from)
        minGallop = MIN_GALLOP
    }

    private fun runLen(i: Int): Int {
        val off = stackSize - i
        return runEnds[off] - runEnds[off - 1]
    }

    private fun runBase(i: Int): Int = runEnds[stackSize - i - 1]

    private fun runEnd(i: Int): Int = runEnds[stackSize - i]

    private fun setRunEnd(i: Int, runEnd: Int) {
        runEnds[stackSize - i] = runEnd
    }

    private fun pushRunLen(len: Int) {
        runEnds[stackSize + 1] = runEnds[stackSize] + len
        ++stackSize
    }

    private fun nextRun(): Int {
        val runBase = runEnd(0)
        if (runBase == to - 1) {
            return 1
        }
        var runHi = runBase + 2
        if (compare(runBase, runBase + 1) > 0) {
            // Strictly descending run
            while (runHi < to && compare(runHi - 1, runHi) > 0) {
                ++runHi
            }
            reverse(runBase, runHi)
        } else {
            // Weakly ascending run
            while (runHi < to && compare(runHi - 1, runHi) <= 0) {
                ++runHi
            }
        }
        var runLen = runHi - runBase
        if (runLen < minRun) {
            runLen = minOf(to - runBase, minRun)
            binarySort(runBase, runBase + runLen, runHi)
        }
        return runLen
    }

    private fun ensureInvariants() {
        while (stackSize > 1) {
            val runLen0 = runLen(0)
            val runLen1 = runLen(1)
            if (stackSize > 2) {
                val runLen2 = runLen(2)
                if (runLen2 <= runLen1 + runLen0) {
                    if (runLen2 < runLen0) {
                        mergeAt(1)
                    } else {
                        mergeAt(0)
                    }
                    continue
                }
            }
            if (runLen1 <= runLen0) {
                mergeAt(0)
            } else {
                break
            }
        }
    }

    private fun exhaustStack() {
        while (stackSize > 1) {
            mergeAt(0)
        }
    }

    private fun mergeAt(n: Int) {
        val minBase = runBase(n + 1)
        val prevBase = runBase(n)
        val prevLen = runLen(n)
        setRunEnd(n + 1, runEnd(n))
        for (i in n downTo 1) {
            setRunEnd(i, runEnd(i - 1))
        }
        --stackSize
        merge(minBase, prevBase, prevBase + prevLen)
    }

    private fun merge(lo: Int, mid: Int, hi: Int) {
        if (compare(mid - 1, mid) <= 0) {
            return
        }
        val loTrimmed = upper2(lo, mid, mid)
        val hiTrimmed = lower2(mid, hi, mid - 1)
        if (hiTrimmed - mid == 1 && loTrimmed < mid) {
            rotate(loTrimmed, mid, hiTrimmed)
            return
        }
        val len1 = mid - loTrimmed
        val len2 = hiTrimmed - mid
        if (len1 <= len2 && len1 <= maxTempSlots) {
            mergeLo(loTrimmed, mid, hiTrimmed)
        } else if (len2 <= maxTempSlots) {
            mergeHi(loTrimmed, mid, hiTrimmed)
        } else {
            mergeInPlace(loTrimmed, mid, hiTrimmed)
        }
    }

    private fun mergeLo(lo: Int, mid: Int, hi: Int) {
        val len1 = mid - lo
        save(lo, len1)
        copy(mid, lo)
        var i = 0
        var j = mid + 1
        var dest = lo + 1
        var localMinGallop = minGallop
        outer@ while (true) {
            var count1 = 0
            var count2 = 0
            while (i < len1 && j < hi) {
                if (compareSaved(i, j) <= 0) {
                    restore(i++, dest++)
                    count1++
                    count2 = 0
                    if (count1 >= localMinGallop) break
                } else {
                    copy(j++, dest++)
                    count2++
                    count1 = 0
                    if (count2 >= localMinGallop) break
                }
            }
            if (i >= len1 || j >= hi) break@outer

            // Galloping mode
            while (i < len1 && j < hi) {
                val next1 = lowerSaved3(j, hi, i)
                count1 = next1 - j
                for (k in 0 until count1) {
                    copy(j + k, dest + k)
                }
                dest += count1
                j = next1
                restore(i++, dest++)
                if (i >= len1 || j >= hi) break@outer

                val next2 = upperSaved(i, len1, j)
                count2 = next2 - i
                for (k in 0 until count2) {
                    restore(i + k, dest + k)
                }
                dest += count2
                i = next2
                copy(j++, dest++)
                if (i >= len1 || j >= hi) break@outer

                if (count1 >= MIN_GALLOP || count2 >= MIN_GALLOP) {
                    localMinGallop = maxOf(1, localMinGallop - 1)
                } else {
                    localMinGallop += 2
                    break
                }
            }
        }
        minGallop = maxOf(1, localMinGallop)
        for (k in i until len1) {
            restore(k, dest++)
        }
        if (dest != j) {
            for (k in j until hi) {
                copy(k, dest++)
            }
        }
    }

    private fun mergeHi(lo: Int, mid: Int, hi: Int) {
        val len2 = hi - mid
        save(mid, len2)
        copy(mid - 1, hi - 1)
        var i = mid - 2
        var j = len2 - 1
        var dest = hi - 2
        var localMinGallop = minGallop
        outer@ while (true) {
            var count1 = 0
            var count2 = 0
            while (i >= lo && j >= 0) {
                if (compareSaved(j, i) >= 0) {
                    restore(j--, dest--)
                    count2++
                    count1 = 0
                    if (count2 >= localMinGallop) break
                } else {
                    copy(i--, dest--)
                    count1++
                    count2 = 0
                    if (count1 >= localMinGallop) break
                }
            }
            if (i < lo || j < 0) break@outer

            while (i >= lo && j >= 0) {
                val next1 = upperSaved3(lo, i + 1, j)
                count1 = (i + 1) - next1
                for (k in 0 until count1) {
                    copy(i - k, dest - k)
                }
                dest -= count1
                i = next1 - 1
                restore(j--, dest--)
                if (i < lo || j < 0) break@outer

                val next2 = lowerSaved(0, j + 1, i)
                count2 = (j + 1) - next2
                for (k in 0 until count2) {
                    restore(j - k, dest - k)
                }
                dest -= count2
                j = next2 - 1
                copy(i--, dest--)
                if (i < lo || j < 0) break@outer

                if (count1 >= MIN_GALLOP || count2 >= MIN_GALLOP) {
                    localMinGallop = maxOf(1, localMinGallop - 1)
                } else {
                    localMinGallop += 2
                    break
                }
            }
        }
        minGallop = maxOf(1, localMinGallop)
        for (k in j downTo 0) {
            restore(k, dest--)
        }
        if (dest != i) {
            for (k in i downTo lo) {
                copy(k, dest--)
            }
        }
    }

    private fun lowerSaved(from: Int, to: Int, valIndex: Int): Int {
        var len = to - from
        var f = from
        while (len > 0) {
            val half = len ushr 1
            val mid = f + half
            if (compareSaved(mid, valIndex) < 0) {
                f = mid + 1
                len = len - half - 1
            } else {
                len = half
            }
        }
        return f
    }

    private fun upperSaved(from: Int, to: Int, valIndex: Int): Int {
        var len = to - from
        var f = from
        while (len > 0) {
            val half = len ushr 1
            val mid = f + half
            if (compareSaved(mid, valIndex) <= 0) {
                f = mid + 1
                len = len - half - 1
            } else {
                len = half
            }
        }
        return f
    }

    private fun lowerSaved3(from: Int, to: Int, savedIndex: Int): Int {
        var f = from
        var t = f + 1
        var delta = 1
        while (t < to) {
            if (compareSaved(savedIndex, t) <= 0) {
                return lowerBySaved(savedIndex, f, t)
            }
            f = t
            t = minOf(to, t + delta)
            delta = delta shl 1
        }
        return lowerBySaved(savedIndex, f, to)
    }

    private fun upperSaved3(from: Int, to: Int, savedIndex: Int): Int {
        var f = to - 1
        var t = to
        var delta = 1
        while (f > from) {
            if (compareSaved(savedIndex, f) >= 0) {
                return upperBySaved(savedIndex, f, t)
            }
            t = f
            f = maxOf(from, f - delta)
            delta = delta shl 1
        }
        return upperBySaved(savedIndex, from, t)
    }

    private fun lowerBySaved(savedIndex: Int, from: Int, to: Int): Int {
        var len = to - from
        var f = from
        while (len > 0) {
            val half = len ushr 1
            val mid = f + half
            if (compareSaved(savedIndex, mid) > 0) {
                f = mid + 1
                len = len - half - 1
            } else {
                len = half
            }
        }
        return f
    }

    private fun upperBySaved(savedIndex: Int, from: Int, to: Int): Int {
        var len = to - from
        var f = from
        while (len > 0) {
            val half = len ushr 1
            val mid = f + half
            if (compareSaved(savedIndex, mid) >= 0) {
                f = mid + 1
                len = len - half - 1
            } else {
                len = half
            }
        }
        return f
    }

    internal companion object {
        internal const val MINRUN: Int = 32
        internal const val THRESHOLD: Int = 64
        internal const val STACKSIZE: Int = 49
        internal const val MIN_GALLOP: Int = 7

        @JvmStatic
        internal fun computeMinRun(length: Int): Int {
            var n = length
            var r = 0
            while (n >= 64) {
                r = r or (n and 1)
                n = n ushr 1
            }
            return n + r
        }
    }
}

/**
 * Most-Significant-Byte (MSB) radix [Sorter] for variable- or fixed-length byte keys up to
 * [maxLength] bytes long.
 *
 * Switches to [getFallbackSorter] for small subranges ([LENGTH_THRESHOLD]) or when recursion
 * depth reaches [LEVEL_THRESHOLD].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.MSBRadixSorter`.
 */
public abstract class MSBRadixSorter protected constructor(
    /** Maximum key length in bytes, or [Int.MAX_VALUE] when unbounded. */
    protected val maxLength: Int,
) : Sorter() {

    private val histograms = Array(LEVEL_THRESHOLD) { IntArray(HISTOGRAM_SIZE) }
    private val commonPrefix = IntArray(minOf(24, maxLength))

    /**
     * Returns the unsigned byte value (`0..255`) at byte offset [k] of slot [i], or `-1` if slot
     * [i] has fewer than `k + 1` bytes.
     */
    protected abstract fun byteAt(i: Int, k: Int): Int

    /**
     * Returns a fallback [Sorter] used when the range is small or recursion depth reaches
     * [LEVEL_THRESHOLD]. By default returns an [IntroSorter] comparing bytes starting at offset [k].
     */
    protected open fun getFallbackSorter(k: Int): Sorter = object : IntroSorter() {
        private var pivot = ByteArray(16)
        private var pivotLen = 0

        override fun swap(i: Int, j: Int) {
            this@MSBRadixSorter.swap(i, j)
        }

        override fun setPivot(i: Int) {
            pivotLen = 0
            var o = k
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
                val o = k + idx
                val b1 = pivot[idx].toInt() and 0xFF
                val b2 = if (o >= maxLength) -1 else byteAt(j, o)
                if (b2 < 0) return 1
                if (b1 != b2) return b1 - b2
            }
            if (k + pivotLen >= maxLength) return 0
            val b2 = byteAt(j, k + pivotLen)
            return if (b2 < 0) 0 else -1
        }
    }

    /** Not supported directly by [MSBRadixSorter]; always throws [UnsupportedOperationException]. */
    protected final override fun compare(i: Int, j: Int): Int {
        throw UnsupportedOperationException("default radix comparison not supported")
    }

    /** Sorts `[from, to)` using MSB radix sort starting at byte offset `0`. */
    public override fun sort(from: Int, to: Int) {
        checkRange(from, to)
        sort(from, to, 0, 0)
    }

    /**
     * Sorts `[from, to)` starting at byte offset [k] and recursion level [l].
     */
    protected open fun sort(from: Int, to: Int, k: Int, l: Int) {
        if (shouldFallback(from, to, l)) {
            getFallbackSorter(k).sort(from, to)
        } else {
            radixSort(from, to, k, l)
        }
    }

    /** Returns `true` if `[from, to)` at level [l] should fall back to [getFallbackSorter]. */
    protected open fun shouldFallback(from: Int, to: Int, l: Int): Boolean =
        to - from <= LENGTH_THRESHOLD || l >= LEVEL_THRESHOLD

    /**
     * Returns the histogram bucket index (`0..256`) for slot [i] at byte offset [k], where `0`
     * indicates end-of-key (`byteAt < 0`) and `1..256` represent bytes `0..255`.
     */
    protected open fun getBucket(i: Int, k: Int): Int = byteAt(i, k) + 1

    /**
     * Computes common-prefix length across `[from, to)` starting at offset [k], returning `0` if
     * elements differ at offset [k] (in which case [histogram] is populated) or the positive
     * shared prefix length (in buckets) if all elements in `[from, to)` agree for that many bytes.
     */
    private fun computeCommonPrefixLengthAndBuildHistogram(
        from: Int,
        to: Int,
        k: Int,
        histogram: IntArray,
    ): Int {
        val maxPrefix = minOf(commonPrefix.size, maxLength - k)
        var commonPrefixLength = 0
        while (commonPrefixLength < maxPrefix) {
            val b = getBucket(from, k + commonPrefixLength)
            commonPrefix[commonPrefixLength] = b
            if (b == 0) {
                ++commonPrefixLength
                break
            }
            ++commonPrefixLength
        }

        var i = from + 1
        while (i < to) {
            for (j in 0 until commonPrefixLength) {
                val b = getBucket(i, k + j)
                if (b != commonPrefix[j]) {
                    commonPrefixLength = j
                    if (commonPrefixLength == 0) {
                        // i - from elements matched commonPrefix[0], and i has not been counted yet.
                        buildHistogram(commonPrefix[0], i - from, i, to, k, histogram)
                        return 0
                    }
                    break
                }
            }
            ++i
        }
        return commonPrefixLength
    }

    /**
     * Populates [histogram] at byte offset [k], seeding bucket [prefixCommonBucket] with count
     * [prefixCommonLen] and counting remaining slots in `[from, to)`.
     */
    protected open fun buildHistogram(
        prefixCommonBucket: Int,
        prefixCommonLen: Int,
        from: Int,
        to: Int,
        k: Int,
        histogram: IntArray,
    ) {
        histogram[prefixCommonBucket] = prefixCommonLen
        for (i in from until to) {
            histogram[getBucket(i, k)]++
        }
    }

    private fun radixSort(from: Int, to: Int, k: Int, l: Int) {
        val histogram = histograms[l]
        histogram.fill(0)

        val commonPrefixLength = computeCommonPrefixLengthAndBuildHistogram(from, to, k, histogram)
        if (commonPrefixLength > 0) {
            if (k + commonPrefixLength < maxLength && commonPrefix[commonPrefixLength - 1] > 0) {
                sort(from, to, k + commonPrefixLength, l)
            }
            return
        }

        val startOffsets = histogram
        val endOffsets = IntArray(HISTOGRAM_SIZE)
        var sum = 0
        for (b in 0 until HISTOGRAM_SIZE) {
            val count = histogram[b]
            startOffsets[b] = sum
            sum += count
            endOffsets[b] = sum
        }

        reorder(from, to, startOffsets, endOffsets, k)

        if (k + 1 < maxLength) {
            var prevEnd = endOffsets[0]
            for (b in 1 until HISTOGRAM_SIZE) {
                val end = endOffsets[b]
                if (end - prevEnd > 1) {
                    sort(from + prevEnd, from + end, k + 1, l + 1)
                }
                prevEnd = end
            }
        }
    }

    /**
     * Reorders `[from, to)` in place according to 0-based relative [startOffsets] and [endOffsets]
     * computed for byte offset [k].
     */
    protected open fun reorder(
        from: Int,
        to: Int,
        startOffsets: IntArray,
        endOffsets: IntArray,
        k: Int,
    ) {
        for (i in 0 until HISTOGRAM_SIZE) {
            val limit = endOffsets[i]
            while (startOffsets[i] < limit) {
                val src = from + startOffsets[i]
                var b = getBucket(src, k)
                while (b != i) {
                    val dst = from + startOffsets[b]++
                    swap(src, dst)
                    b = getBucket(src, k)
                }
                startOffsets[i]++
            }
        }
    }

    internal companion object {
        internal const val LEVEL_THRESHOLD: Int = 8
        internal const val HISTOGRAM_SIZE: Int = 257
        internal const val LENGTH_THRESHOLD: Int = 100
    }
}

/**
 * Least-Significant-Byte (LSB) radix sorter for `IntArray` slices `[0, len)` containing unsigned
 * integers with at most [numBits] significant bits.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.LSBRadixSorter`.
 */
public class LSBRadixSorter {

    private var histogram: IntArray = IntArray(HISTOGRAM_SIZE)
    private var buffer: IntArray = IntArray(0)

    /**
     * Sorts the first [len] elements of [array] in ascending unsigned integer order, where every
     * element uses at most [numBits] bits (`0..32`).
     */
    public fun sort(numBits: Int, array: IntArray, len: Int) {
        if (len <= 1) return
        if (numBits < 0 || numBits > 32) {
            throw IllegalArgumentException("numBits must be in 0..32, got $numBits")
        }
        if (len < INSERTION_SORT_THRESHOLD) {
            insertionSort(array, 0, len)
            return
        }

        if (buffer.size < len) {
            buffer = IntArray(len)
        }

        var src = array
        var dst = buffer

        val numPasses = (numBits + 7) / 8
        var effectiveArray = array
        for (pass in 0 until numPasses) {
            val shift = pass * 8
            if (sortByte(src, dst, len, shift)) {
                // Only swap buffers when pass actually reordered elements
                val tmp = src
                src = dst
                dst = tmp
                effectiveArray = src
            }
        }

        if (effectiveArray !== array) {
            effectiveArray.copyInto(array, 0, 0, len)
        }
    }

    private fun sortByte(src: IntArray, dst: IntArray, len: Int, shift: Int): Boolean {
        val hist = histogram
        hist.fill(0)

        for (i in 0 until len) {
            val bucket = (src[i] ushr shift) and 0xFF
            hist[bucket]++
        }

        val firstBucket = (src[0] ushr shift) and 0xFF
        if (hist[firstBucket] == len) {
            // All elements share the exact same byte at this shift; skip copying.
            return false
        }

        var sum = 0
        for (b in 0 until HISTOGRAM_SIZE) {
            val count = hist[b]
            hist[b] = sum
            sum += count
        }

        for (i in 0 until len) {
            val v = src[i]
            val bucket = (v ushr shift) and 0xFF
            dst[hist[bucket]++] = v
        }
        return true
    }

    private fun insertionSort(array: IntArray, from: Int, to: Int) {
        var i = from + 1
        while (i < to) {
            val current = array[i]
            val currentU = current.toUInt()
            var j = i - 1
            while (j >= from && array[j].toUInt() > currentU) {
                array[j + 1] = array[j]
                --j
            }
            array[j + 1] = current
            ++i
        }
    }

    internal companion object {
        internal const val INSERTION_SORT_THRESHOLD: Int = 30
        internal const val HISTOGRAM_SIZE: Int = 256
    }
}

/**
 * Stable [MSBRadixSorter] for variable-length byte keys using auxiliary temporary storage via
 * [save] and [restore].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.StableMSBRadixSorter`.
 */
public abstract class StableMSBRadixSorter protected constructor(
    maxLength: Int,
) : MSBRadixSorter(maxLength) {

    private val fixedStartOffsets: IntArray = IntArray(HISTOGRAM_SIZE)

    /** Saves the element at slot [i] into temporary storage slot [j]. */
    protected abstract fun save(i: Int, j: Int)

    /** Restores elements from temporary storage slice `[i, j)` back into primary storage `[i, j)`. */
    protected abstract fun restore(i: Int, j: Int)

    override fun getFallbackSorter(k: Int): Sorter = object : MergeSorter() {
        override fun save(i: Int, j: Int) {
            this@StableMSBRadixSorter.save(i, j)
        }

        override fun restore(i: Int, j: Int) {
            this@StableMSBRadixSorter.restore(i, j)
        }

        override fun swap(i: Int, j: Int) {
            this@StableMSBRadixSorter.swap(i, j)
        }

        override fun compare(i: Int, j: Int): Int {
            for (o in k until maxLength) {
                val b1 = byteAt(i, o)
                val b2 = byteAt(j, o)
                if (b1 != b2) return b1 - b2
                if (b1 == -1) break
            }
            return 0
        }
    }

    /**
     * Reorders `[from, to)` stably using temporary storage so relative order of equal keys is
     * preserved.
     */
    protected override fun reorder(
        from: Int,
        to: Int,
        startOffsets: IntArray,
        endOffsets: IntArray,
        k: Int,
    ) {
        startOffsets.copyInto(fixedStartOffsets)
        for (i in 0 until HISTOGRAM_SIZE) {
            val limit = endOffsets[i]
            for (h1 in fixedStartOffsets[i] until limit) {
                val b = getBucket(from + h1, k)
                val h2 = startOffsets[b]++
                save(from + h1, from + h2)
            }
        }
        restore(from, to)
    }

    /**
     * Stable merge [Sorter] backed by subclass-provided temporary storage ([save] / [restore]).
     */
    public abstract class MergeSorter protected constructor() : Sorter() {

        /** Sorts `[from, to)` stably using merge sort. */
        public override fun sort(from: Int, to: Int) {
            checkRange(from, to)
            mergeSort(from, to)
        }

        private fun mergeSort(from: Int, to: Int) {
            if (to - from < BINARY_SORT_THRESHOLD) {
                binarySort(from, to)
            } else {
                val mid = (from + to) ushr 1
                mergeSort(from, mid)
                mergeSort(mid, to)
                merge(from, to, mid)
            }
        }

        /** Saves slot [i] into temporary storage slot [j]. */
        protected abstract fun save(i: Int, j: Int)

        /** Restores temporary storage slice `[i, j)` back into `[i, j)`. */
        protected abstract fun restore(i: Int, j: Int)

        private fun bulkSave(from: Int, tmpFrom: Int, len: Int) {
            for (i in 0 until len) {
                save(from + i, tmpFrom + i)
            }
        }

        private fun merge(from: Int, to: Int, mid: Int) {
            if (compare(mid - 1, mid) <= 0) {
                return
            }
            var left = from
            var right = mid
            var index = from
            while (true) {
                if (compare(left, right) <= 0) {
                    save(left++, index++)
                    if (left == mid) {
                        bulkSave(right, index, to - right)
                        break
                    }
                } else {
                    save(right++, index++)
                    if (right == to) {
                        bulkSave(left, index, mid - left)
                        break
                    }
                }
            }
            restore(from, to)
        }
    }
}

/**
 * [IntroSorter] over an object [Array] ordered by [comparator].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.ArrayIntroSorter`.
 */
public class ArrayIntroSorter<T>(
    private val arr: Array<T>,
    private val comparator: Comparator<in T>,
) : IntroSorter() {

    private var pivot: Any? = null

    override fun compare(i: Int, j: Int): Int = comparator.compare(arr[i], arr[j])

    override fun swap(i: Int, j: Int) {
        val tmp = arr[i]
        arr[i] = arr[j]
        arr[j] = tmp
    }

    override fun setPivot(i: Int) {
        pivot = arr[i]
    }

    @Suppress("UNCHECKED_CAST")
    override fun comparePivot(j: Int): Int = comparator.compare(pivot as T, arr[j])
}

/**
 * [TimSorter] over an object [Array] ordered by [comparator] using up to [maxTempSlots] temporary
 * slots for adaptive merges.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.ArrayTimSorter`.
 */
public class ArrayTimSorter<T>(
    private val arr: Array<T>,
    private val comparator: Comparator<in T>,
    maxTempSlots: Int,
) : TimSorter(maxTempSlots) {

    private val tmp: Array<Any?>? = if (maxTempSlots > 0) arrayOfNulls(maxTempSlots) else null

    override fun compare(i: Int, j: Int): Int = comparator.compare(arr[i], arr[j])

    override fun swap(i: Int, j: Int) {
        val t = arr[i]
        arr[i] = arr[j]
        arr[j] = t
    }

    override fun copy(src: Int, dest: Int) {
        arr[dest] = arr[src]
    }

    override fun save(i: Int, len: Int) {
        val destTmp = tmp!!
        for (idx in 0 until len) {
            destTmp[idx] = arr[i + idx]
        }
    }

    @Suppress("UNCHECKED_CAST")
    override fun restore(i: Int, j: Int) {
        arr[j] = tmp!![i] as T
    }

    @Suppress("UNCHECKED_CAST")
    override fun compareSaved(i: Int, j: Int): Int = comparator.compare(tmp!![i] as T, arr[j])
}
