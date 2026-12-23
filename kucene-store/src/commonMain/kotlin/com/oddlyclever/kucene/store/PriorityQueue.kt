package com.oddlyclever.kucene.store

/**
 * Bounded binary min-heap maintaining partial ordering over up to `maxSize` elements so the least
 * element according to [LessThan] can always be inspected in constant time, matching Apache
 * Lucene's `org.apache.lucene.util.PriorityQueue`.
 *
 * When `sentinelObjectSupplier` returns a non-null element on construction (and `maxSize > 0`),
 * the heap is pre-populated up to `maxSize` so callers can mutate [top] in place and invoke
 * [updateTop].
 */
public open class PriorityQueue<T>(
    private val maxSize: Int,
    private val lessThan: LessThan<in T>,
    sentinelObjectSupplier: () -> T?,
) : Iterable<T> {

    /** Strict weak ordering predicate where `lessThan(a, b) == true` means `a` sorts before `b` at the heap top. */
    public fun interface LessThan<T> {
        /** Returns `true` if [a] is strictly less than [b]. */
        public fun lessThan(a: T, b: T): Boolean
    }

    /** Creates an empty bounded [PriorityQueue] without sentinel pre-population. */
    public constructor(maxSize: Int, lessThan: LessThan<in T>) : this(
        maxSize = maxSize,
        lessThan = lessThan,
        sentinelObjectSupplier = { null },
    )

    /** Current number of elements stored in the heap. */
    protected var size: Int = 0

    private val heap: Array<Any?> = arrayOfNulls(if (maxSize == 0) 2 else maxSize + 1)

    init {
        require(maxSize >= 0) { "maxSize must be >= 0 (got: $maxSize)" }
        if (maxSize > 0) {
            val sentinel = sentinelObjectSupplier()
            if (sentinel != null) {
                heap[1] = sentinel
                for (i in 2..maxSize) {
                    heap[i] = sentinelObjectSupplier()
                }
                size = maxSize
            }
        }
    }

    /**
     * Inserts [element] into this queue in `O(log size)` time and returns the current [top],
     * throwing [IndexOutOfBoundsException] if the queue is already full.
     */
    public fun add(element: T): T {
        if (size >= maxSize) {
            throw IndexOutOfBoundsException("PriorityQueue capacity ($maxSize) exceeded")
        }
        val index = size + 1
        heap[index] = element
        size = index
        upHeap(index)
        @Suppress("UNCHECKED_CAST")
        return heap[1] as T
    }

    /**
     * Bulk-loads all [elements] using bottom-up heap construction in linear time.
     *
     * @throws IndexOutOfBoundsException if adding [elements] exceeds `maxSize`.
     */
    public fun addAll(elements: Collection<T>) {
        try {
            for (element in elements) {
                if (size >= maxSize) {
                    throw IndexOutOfBoundsException("PriorityQueue capacity ($maxSize) exceeded")
                }
                heap[size + 1] = element
                size++
            }
        } finally {
            for (i in (size ushr 1) downTo 1) {
                downHeap(i)
            }
        }
    }

    /**
     * Inserts [element] when the queue has spare capacity or when [element] beats the current
     * [top], returning whichever item was dropped (or `null` if the queue was not yet full).
     */
    @Suppress("UNCHECKED_CAST")
    public open fun insertWithOverflow(element: T): T? {
        if (size < maxSize) {
            add(element)
            return null
        } else if (size > 0 && lessThan.lessThan(heap[1] as T, element)) {
            val ret = heap[1] as T
            heap[1] = element
            updateTop()
            return ret
        } else {
            return element
        }
    }

    /** Returns the least element currently in the queue in constant time, or `null` when empty. */
    @Suppress("UNCHECKED_CAST")
    public fun top(): T? = heap[1] as T?

    /** Removes and returns the least element currently in the queue, or `null` when empty. */
    @Suppress("UNCHECKED_CAST")
    public fun pop(): T? {
        if (size > 0) {
            val result = heap[1] as T
            heap[1] = heap[size]
            heap[size] = null
            size--
            if (size > 0) {
                downHeap(1)
            }
            return result
        }
        return null
    }

    /** Re-establishes the heap invariant after mutating [top] in place and returns the new [top]. */
    public fun updateTop(): T? {
        if (size > 0) {
            downHeap(1)
        }
        return top()
    }

    /** Replaces [top] with [newTop] and restores the heap invariant, returning the new [top]. */
    public fun updateTop(newTop: T): T? {
        heap[1] = newTop
        return updateTop()
    }

    /**
     * Removes a single occurrence of [element] (matched by `==`) from this queue in `O(size)`
     * time, restoring the heap invariant if removed, matching Lucene's `PriorityQueue.remove`.
     */
    public fun remove(element: T): Boolean {
        for (i in 1..size) {
            if (heap[i] == element) {
                heap[i] = heap[size]
                heap[size] = null
                size--
                if (i <= size) {
                    if (!upHeap(i)) {
                        downHeap(i)
                    }
                }
                return true
            }
        }
        return false
    }

    /** Returns the number of elements currently held in this queue. */
    public fun size(): Int = size

    /** Removes all elements from this queue. */
    public fun clear() {
        for (i in 0..size) {
            heap[i] = null
        }
        size = 0
    }

    /** Drains this queue into a list ordered from lowest (least competitive) to highest. */
    public fun drainToListLowestFirst(): List<T> {
        val count = size
        val out = ArrayList<T>(count)
        for (i in 0 until count) {
            @Suppress("UNCHECKED_CAST")
            out.add(pop() as T)
        }
        return out
    }

    /** Drains this queue into a list ordered from highest (most competitive) to lowest. */
    public fun drainToListHighestFirst(): List<T> {
        val count = size
        val arr = arrayOfNulls<Any?>(count)
        for (i in count - 1 downTo 0) {
            arr[i] = pop()
        }
        @Suppress("UNCHECKED_CAST")
        return List(count) { idx -> arr[idx] as T }
    }

    /** Restores the min-heap invariant upward starting at 1-based slot [origPos]. */
    @Suppress("UNCHECKED_CAST")
    protected open fun upHeap(origPos: Int): Boolean {
        var i = origPos
        val node = heap[i] as T
        var j = i ushr 1
        while (j > 0 && lessThan.lessThan(node, heap[j] as T)) {
            heap[i] = heap[j]
            i = j
            j = j ushr 1
        }
        heap[i] = node
        return i != origPos
    }

    /** Restores the min-heap invariant downward starting at 1-based slot [i]. */
    @Suppress("UNCHECKED_CAST")
    protected open fun downHeap(i: Int) {
        var idx = i
        val node = heap[idx] as T
        var j = idx shl 1
        var k = j + 1
        if (k <= size && lessThan.lessThan(heap[k] as T, heap[j] as T)) {
            j = k
        }
        while (j <= size && lessThan.lessThan(heap[j] as T, node)) {
            heap[idx] = heap[j]
            idx = j
            j = idx shl 1
            k = j + 1
            if (k <= size && lessThan.lessThan(heap[k] as T, heap[j] as T)) {
                j = k
            }
        }
        heap[idx] = node
    }

    override fun iterator(): Iterator<T> = object : Iterator<T> {
        private var idx: Int = 1

        override fun hasNext(): Boolean = idx <= size

        override fun next(): T {
            if (!hasNext()) {
                throw NoSuchElementException()
            }
            @Suppress("UNCHECKED_CAST")
            return heap[idx++] as T
        }
    }

    public companion object {
        /** Creates a [PriorityQueue] of capacity [maxSize] ordered by [lessThan]. */
        public fun <T> usingLessThan(maxSize: Int, lessThan: LessThan<in T>): PriorityQueue<T> =
            PriorityQueue(maxSize, lessThan)

        /** Creates a pre-populated [PriorityQueue] using [sentinelObjectSupplier] and [lessThan]. */
        public fun <T> usingLessThan(
            maxSize: Int,
            sentinelObjectSupplier: () -> T?,
            lessThan: LessThan<in T>,
        ): PriorityQueue<T> = PriorityQueue(maxSize, lessThan, sentinelObjectSupplier)

        /** Creates a [PriorityQueue] of capacity [maxSize] ordered by [comparator]. */
        public fun <T> usingComparator(
            maxSize: Int,
            comparator: Comparator<in T>,
        ): PriorityQueue<T> = PriorityQueue(maxSize) { a, b -> comparator.compare(a, b) < 0 }

        /** Creates a pre-populated [PriorityQueue] using [sentinelObjectSupplier] and [comparator]. */
        public fun <T> usingComparator(
            maxSize: Int,
            sentinelObjectSupplier: () -> T?,
            comparator: Comparator<in T>,
        ): PriorityQueue<T> =
            PriorityQueue(maxSize, { a, b -> comparator.compare(a, b) < 0 }, sentinelObjectSupplier)
    }
}
