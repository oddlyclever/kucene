package com.oddlyclever.kucene.store

/**
 * Binary min-heap storing primitive `Long` values (`O(log n)` [push] and [pop], `O(1)` [top]).
 *
 * Supports unbounded growth via [push] as well as fixed-capacity top-`N` retention via
 * [insertWithOverflow].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.LongHeap`.
 */
public class LongHeap {

    private val initialCapacity: Int
    private var heap: LongArray
    private var size: Int = 0

    /**
     * Creates an empty [LongHeap] with the configured [initialCapacity].
     *
     * @throws IllegalArgumentException if [initialCapacity] is not positive or exceeds maximum array length.
     */
    public constructor(initialCapacity: Int) {
        if (initialCapacity < 1 || initialCapacity >= MAX_ARRAY_LENGTH) {
            throw IllegalArgumentException(
                "initialCapacity must be > 0 and < ${MAX_ARRAY_LENGTH - 1}; got: $initialCapacity"
            )
        }
        this.initialCapacity = initialCapacity
        this.heap = LongArray(initialCapacity + 1)
    }

    /**
     * Creates a [LongHeap] of [size] elements initialized to [initialValue].
     *
     * @throws IllegalArgumentException if [size] is not positive or exceeds maximum array length.
     */
    public constructor(size: Int, initialValue: Long) : this(size) {
        heap.fill(initialValue, 1, size + 1)
        this.size = size
    }

    /**
     * Adds [element] to this heap in `O(log size)` time, growing internal storage as needed, and
     * returns the new minimum ([top]) element.
     */
    public fun push(element: Long): Long {
        size++
        if (size == heap.size) {
            val newCapacity = (size * 3 + 1) / 2
            heap = heap.copyOf(newCapacity)
        }
        heap[size] = element
        upHeap(size)
        return heap[1]
    }

    /**
     * Inserts [value] while bounding size to [initialCapacity]: if the heap already holds at least
     * `initialCapacity` elements and `value < top()`, [value] is ignored and `false` is returned;
     * otherwise the smallest element is evicted (or added if below capacity) and `true` is returned.
     */
    public fun insertWithOverflow(value: Long): Boolean {
        if (size >= initialCapacity) {
            if (value < heap[1]) {
                return false
            }
            updateTop(value)
            return true
        }
        push(value)
        return true
    }

    /**
     * Returns the smallest element in the heap in constant time. The caller must ensure the heap
     * is non-empty.
     */
    public fun top(): Long = heap[1]

    /**
     * Removes and returns the smallest element in the heap in `O(log size)` time.
     *
     * @throws IllegalStateException if the heap is empty.
     */
    public fun pop(): Long {
        if (size <= 0) {
            throw IllegalStateException("The heap is empty")
        }
        val result = heap[1]
        heap[1] = heap[size]
        size--
        downHeap(1)
        return result
    }

    /**
     * Replaces the current minimum ([top]) with [value], restores heap order, and returns the
     * resulting [top] element.
     */
    public fun updateTop(value: Long): Long {
        heap[1] = value
        downHeap(1)
        return heap[1]
    }

    /** Returns the number of elements currently stored in this heap. */
    public fun size(): Int = size

    /** Removes all elements from this heap. */
    public fun clear() {
        size = 0
    }

    /** Pushes all elements from [other] into this heap. */
    public fun pushAll(other: LongHeap) {
        for (i in 1..other.size) {
            push(other.heap[i])
        }
    }

    /**
     * Returns the element at 1-based slot [i] (`1..size()`) in the underlying heap array.
     */
    public fun get(i: Int): Long = heap[i]

    private fun upHeap(origPos: Int) {
        var i = origPos
        val value = heap[i]
        var j = i ushr 1
        while (j > 0 && value < heap[j]) {
            heap[i] = heap[j]
            i = j
            j = j ushr 1
        }
        heap[i] = value
    }

    private fun downHeap(startPos: Int) {
        var i = startPos
        val value = heap[i]
        var j = i shl 1
        var k = j + 1
        if (k <= size && heap[k] < heap[j]) {
            j = k
        }
        while (j <= size && heap[j] < value) {
            heap[i] = heap[j]
            i = j
            j = i shl 1
            k = j + 1
            if (k <= size && heap[k] < heap[j]) {
                j = k
            }
        }
        heap[i] = value
    }

    private companion object {
        private const val MAX_ARRAY_LENGTH: Int = Int.MAX_VALUE - 8
    }
}

/**
 * Ternary (3-ary) min-heap storing primitive `Long` values (`O(log_3 n)` [push] and [pop], `O(1)`
 * [top]).
 *
 * Supports unbounded growth via [push] as well as fixed-capacity top-`N` retention via
 * [insertWithOverflow].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.TernaryLongHeap`.
 */
public class TernaryLongHeap {

    private val initialCapacity: Int
    private var heap: LongArray
    private var size: Int = 0

    /**
     * Creates an empty [TernaryLongHeap] with the configured [initialCapacity].
     *
     * @throws IllegalArgumentException if [initialCapacity] is not positive or exceeds maximum array length.
     */
    public constructor(initialCapacity: Int) {
        if (initialCapacity < 1 || initialCapacity >= MAX_ARRAY_LENGTH) {
            throw IllegalArgumentException(
                "initialCapacity must be > 0 and < ${MAX_ARRAY_LENGTH - 1}; got: $initialCapacity"
            )
        }
        this.initialCapacity = initialCapacity
        this.heap = LongArray(initialCapacity + 1)
    }

    /**
     * Creates a [TernaryLongHeap] with [size] slots initialized to [initialValue].
     *
     * @throws IllegalArgumentException if [size] is negative or exceeds maximum array length.
     */
    public constructor(size: Int, initialValue: Long) : this(if (size <= 0) 1 else size) {
        if (size < 0) {
            throw IllegalArgumentException("size must be >= 0, got: $size")
        }
        if (size > 0) {
            heap.fill(initialValue, 1, size + 1)
            this.size = size
        }
    }

    /**
     * Adds [element] to this heap, growing internal storage as needed, and returns the new
     * minimum ([top]) element.
     */
    public fun push(element: Long): Long {
        size++
        if (size == heap.size) {
            val newCapacity = (size * 3 + 1) / 2
            heap = heap.copyOf(newCapacity)
        }
        heap[size] = element
        upHeap(heap, size, ARITY)
        return heap[1]
    }

    /**
     * Inserts [value] while bounding size to [initialCapacity]: if already at capacity and
     * `value < top()`, returns `false`; otherwise updates the heap and returns `true`.
     */
    public fun insertWithOverflow(value: Long): Boolean {
        if (size >= initialCapacity) {
            if (value < heap[1]) {
                return false
            }
            updateTop(value)
            return true
        }
        push(value)
        return true
    }

    /**
     * Returns the smallest element in the heap in constant time. The caller must ensure the heap
     * is non-empty.
     */
    public fun top(): Long = heap[1]

    /**
     * Removes and returns the smallest element in the heap in `O(log_3 size)` time.
     *
     * @throws IllegalStateException if the heap is empty.
     */
    public fun pop(): Long {
        if (size <= 0) {
            throw IllegalStateException("The heap is empty")
        }
        val result = heap[1]
        heap[1] = heap[size]
        size--
        downHeap(heap, 1, size, ARITY)
        return result
    }

    /**
     * Replaces the current minimum ([top]) with [value], restores heap order, and returns the
     * resulting [top] element.
     */
    public fun updateTop(value: Long): Long {
        heap[1] = value
        downHeap(heap, 1, size, ARITY)
        return heap[1]
    }

    /** Returns the number of elements currently stored in this heap. */
    public fun size(): Int = size

    /** Removes all elements from this heap. */
    public fun clear() {
        size = 0
    }

    /** Pushes all elements from [other] into this heap. */
    public fun pushAll(other: TernaryLongHeap) {
        for (i in 1..other.size) {
            push(other.heap[i])
        }
    }

    /** Returns the element at 1-based slot [i] (`1..size()`) in the underlying heap array. */
    public fun get(i: Int): Long = heap[i]

    private companion object {
        private const val ARITY: Int = 3
        private const val MAX_ARRAY_LENGTH: Int = Int.MAX_VALUE - 8

        private fun upHeap(heap: LongArray, startPos: Int, arity: Int) {
            var i = startPos
            val value = heap[i]
            while (i > 1) {
                val parent = ((i - 2) / arity) + 1
                val parentVal = heap[parent]
                if (value >= parentVal) break
                heap[i] = parentVal
                i = parent
            }
            heap[i] = value
        }

        private fun downHeap(heap: LongArray, startPos: Int, size: Int, arity: Int) {
            var i = startPos
            val value = heap[i]
            while (true) {
                val firstChild = arity * (i - 1) + 2
                if (firstChild > size) break

                val lastChild = minOf(firstChild + arity - 1, size)
                var best = firstChild
                var bestVal = heap[firstChild]

                for (c in firstChild + 1..lastChild) {
                    val v = heap[c]
                    if (v < bestVal) {
                        bestVal = v
                        best = c
                    }
                }

                if (bestVal >= value) break
                heap[i] = bestVal
                i = best
            }
            heap[i] = value
        }
    }
}

/**
 * Open-addressed hash set of primitive `Int` keys where [emptyVal] marks vacant slots in [keys].
 *
 * Automatically rehashes (doubling table capacity) when inserting an element would reach 75% load
 * ([rehashCount]). Subclasses may override [hash] when integer keys have poor low-bit entropy.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.SentinelIntSet`.
 */
public open class SentinelIntSet(
    size: Int,
    /** Reserved integer value marking vacant slots in [keys]. Keys added to the set must not equal [emptyVal]. */
    public val emptyVal: Int,
) {

    /** Power-of-two backing array storing elements and [emptyVal] sentinels. */
    public var keys: IntArray

    /** Number of distinct non-[emptyVal] keys currently present in the set. */
    public var count: Int = 0

    /** Element count threshold at which [put] triggers [rehash] (`capacity * 3 / 4`). */
    public var rehashCount: Int

    init {
        var tsize = maxOf(nextHighestPowerOfTwo(size), 1)
        var threshold = tsize - (tsize shr 2)
        if (size >= threshold) {
            tsize = tsize shl 1
            threshold = tsize - (tsize shr 2)
        }
        rehashCount = threshold
        keys = IntArray(tsize)
        if (emptyVal != 0) {
            keys.fill(emptyVal)
        }
    }

    /** Clears all entries from the set. */
    public fun clear() {
        keys.fill(emptyVal)
        count = 0
    }

    /**
     * Computes the hash code for [key]. Defaults to identity (`key`); override for structured keys
     * with poor low-bit distribution.
     */
    public open fun hash(key: Int): Int = key

    /** Returns the number of keys currently in the set. */
    public fun size(): Int = count

    /**
     * Returns the slot index containing [key], or the first empty slot along its probe sequence if
     * absent.
     */
    public fun getSlot(key: Int): Int {
        require(key != emptyVal) { "key must not equal emptyVal ($emptyVal)" }
        val h = hash(key)
        val mask = keys.size - 1
        var s = h and mask
        if (keys[s] == key || keys[s] == emptyVal) return s

        val increment = (h shr 7) or 1
        do {
            s = (s + increment) and mask
        } while (keys[s] != key && keys[s] != emptyVal)
        return s
    }

    /**
     * Searches for [key], returning its non-negative slot index if present or `-slot - 1` if absent.
     */
    public fun find(key: Int): Int {
        require(key != emptyVal) { "key must not equal emptyVal ($emptyVal)" }
        val h = hash(key)
        val mask = keys.size - 1
        var s = h and mask
        if (keys[s] == key) return s
        if (keys[s] == emptyVal) return -s - 1

        val increment = (h shr 7) or 1
        while (true) {
            s = (s + increment) and mask
            if (keys[s] == key) return s
            if (keys[s] == emptyVal) return -s - 1
        }
    }

    /** Returns `true` if [key] is present in the set. */
    public fun exists(key: Int): Boolean = find(key) >= 0

    /**
     * Inserts [key] into the set and returns its slot index, rehashing beforehand if needed.
     */
    public fun put(key: Int): Int {
        var s = find(key)
        if (s < 0) {
            count++
            if (count >= rehashCount) {
                rehash()
                s = getSlot(key)
            } else {
                s = -s - 1
            }
            keys[s] = key
        }
        return s
    }

    /** Doubles the backing [keys] table size and re-inserts all existing elements. */
    public fun rehash() {
        val newSize = keys.size shl 1
        val oldKeys = keys
        keys = IntArray(newSize)
        if (emptyVal != 0) {
            keys.fill(emptyVal)
        }
        for (key in oldKeys) {
            if (key == emptyVal) continue
            val newSlot = getSlot(key)
            keys[newSlot] = key
        }
        rehashCount = newSize - (newSize shr 2)
    }

    private companion object {
        private fun nextHighestPowerOfTwo(v: Int): Int {
            var x = v - 1
            x = x or (x shr 1)
            x = x or (x shr 2)
            x = x or (x shr 4)
            x = x or (x shr 8)
            x = x or (x shr 16)
            return x + 1
        }
    }
}

/**
 * Fixed-capacity circular buffer tracking exact element occurrence frequencies over the most
 * recent [maxSize] added integers.
 *
 * Initializes with [maxSize] copies of `sentinel`.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.FrequencyTrackingRingBuffer`.
 */
public class FrequencyTrackingRingBuffer(
    private val maxSize: Int,
    sentinel: Int,
) {

    private val buffer: IntArray
    private var position: Int = 0
    private val frequencies: IntBag

    init {
        if (maxSize < 2) {
            throw IllegalArgumentException("maxSize must be at least 2")
        }
        buffer = IntArray(maxSize) { sentinel }
        frequencies = IntBag(maxSize)
        for (i in 0 until maxSize) {
            frequencies.add(sentinel)
        }
    }

    /**
     * Adds [i] to the ring buffer, evicting the oldest element and updating tracked frequencies.
     */
    public fun add(i: Int) {
        val removed = buffer[position]
        frequencies.remove(removed)
        buffer[position] = i
        frequencies.add(i)
        position += 1
        if (position == maxSize) {
            position = 0
        }
    }

    /** Returns the current occurrence count of [key] in the ring buffer. */
    public fun frequency(key: Int): Int = frequencies.frequency(key)

    /** Returns a snapshot map of all distinct active keys to their positive frequencies. */
    public fun asFrequencyMap(): Map<Int, Int> = frequencies.asMap()

    private class IntBag(maxSize: Int) {
        private val keys: IntArray
        private val freqs: IntArray
        private val mask: Int

        init {
            var capacity = maxOf(2, maxSize * 3 / 2)
            capacity = (capacity - 1).takeHighestOneBit() shl 1
            keys = IntArray(capacity)
            freqs = IntArray(capacity)
            mask = capacity - 1
        }

        fun frequency(key: Int): Int {
            var slot = key and mask
            while (true) {
                if (keys[slot] == key) {
                    return freqs[slot]
                } else if (freqs[slot] == 0) {
                    return 0
                }
                slot = (slot + 1) and mask
            }
        }

        fun add(key: Int): Int {
            var slot = key and mask
            while (true) {
                if (freqs[slot] == 0) {
                    keys[slot] = key
                    freqs[slot] = 1
                    return 1
                } else if (keys[slot] == key) {
                    return ++freqs[slot]
                }
                slot = (slot + 1) and mask
            }
        }

        fun remove(key: Int): Boolean {
            var slot = key and mask
            while (true) {
                if (freqs[slot] == 0) {
                    return false
                } else if (keys[slot] == key) {
                    val newFreq = --freqs[slot]
                    if (newFreq == 0) {
                        relocateAdjacentKeys(slot)
                    }
                    return true
                }
                slot = (slot + 1) and mask
            }
        }

        private fun relocateAdjacentKeys(initialFreeSlot: Int) {
            var freeSlot = initialFreeSlot
            var slot = (freeSlot + 1) and mask
            while (true) {
                val freq = freqs[slot]
                if (freq == 0) break
                val key = keys[slot]
                val expectedSlot = key and mask
                if (between(expectedSlot, slot, freeSlot)) {
                    keys[freeSlot] = key
                    freqs[freeSlot] = freq
                    freqs[slot] = 0
                    freeSlot = slot
                }
                slot = (slot + 1) and mask
            }
        }

        private fun between(chainStart: Int, chainEnd: Int, slot: Int): Boolean {
            return if (chainStart <= chainEnd) {
                slot in chainStart..chainEnd
            } else {
                slot >= chainStart || slot <= chainEnd
            }
        }

        fun asMap(): Map<Int, Int> {
            val map = LinkedHashMap<Int, Int>()
            for (i in keys.indices) {
                if (freqs[i] > 0) {
                    map[keys[i]] = freqs[i]
                }
            }
            return map
        }
    }
}

/**
 * Expandable circular buffer indexed by monotonic integer positions (`0, 1, 2, ...`), reusing
 * [Resettable] instances after [freeBefore] or [reset].
 *
 * Instances are allocated lazily on demand via [newInstance].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.RollingBuffer`.
 */
public abstract class RollingBuffer<T : RollingBuffer.Resettable> protected constructor() {

    /** Contract for pooled buffer entries reset when freed or cleared. */
    public interface Resettable {
        /** Resets this instance for reuse. */
        public fun reset()
    }

    private var buffer: Array<Resettable?> = arrayOfNulls(8)
    private var nextWrite: Int = 0
    private var nextPos: Int = 0
    private var count: Int = 0

    /** Creates a fresh [T] instance when the buffer expands or populates an unused slot. */
    protected abstract fun newInstance(): T

    /** Resets all active entries and rewinds the buffer back to empty state. */
    public fun reset() {
        nextWrite--
        while (count > 0) {
            if (nextWrite == -1) {
                nextWrite = buffer.size - 1
            }
            buffer[nextWrite--]?.reset()
            count--
        }
        nextWrite = 0
        nextPos = 0
        count = 0
    }

    /**
     * Returns the pooled instance at logical position [pos], growing and allocating as needed for
     * forward positions.
     *
     * @throws IllegalArgumentException if [pos] refers to a position already freed before [nextPos] - [count].
     */
    @Suppress("UNCHECKED_CAST")
    public fun get(pos: Int): T {
        while (pos >= nextPos) {
            if (count == buffer.size) {
                val newLen = maxOf(1 + count, buffer.size + (buffer.size ushr 1))
                val newBuffer = arrayOfNulls<Resettable?>(newLen)
                val tailLen = buffer.size - nextWrite
                buffer.copyInto(newBuffer, destinationOffset = 0, startIndex = nextWrite, endIndex = buffer.size)
                buffer.copyInto(newBuffer, destinationOffset = tailLen, startIndex = 0, endIndex = nextWrite)
                nextWrite = buffer.size
                buffer = newBuffer
            }
            if (nextWrite == buffer.size) {
                nextWrite = 0
            }
            if (buffer[nextWrite] == null) {
                buffer[nextWrite] = newInstance()
            }
            nextWrite++
            nextPos++
            count++
        }
        require(pos < nextPos && pos >= nextPos - count) {
            "Position $pos out of active bounds [${nextPos - count}, $nextPos)"
        }
        val index = getIndex(pos)
        var instance = buffer[index]
        if (instance == null) {
            instance = newInstance()
            buffer[index] = instance
        }
        return instance as T
    }

    /** Returns the highest active position seen so far, or `-1` if no positions have been requested. */
    public fun getMaxPos(): Int = nextPos - 1

    /** Returns the number of active positions currently retained in the buffer. */
    public fun getBufferSize(): Int = count

    /** Frees and resets all buffered positions strictly before [pos]. */
    public fun freeBefore(pos: Int) {
        val toFree = count - (nextPos - pos)
        require(toFree in 0..count) {
            "Invalid freeBefore($pos): toFree=$toFree, count=$count, nextPos=$nextPos"
        }
        var index = nextWrite - count
        if (index < 0) {
            index += buffer.size
        }
        for (i in 0 until toFree) {
            if (index == buffer.size) {
                index = 0
            }
            buffer[index]?.reset()
            index++
        }
        count -= toFree
    }

    private fun getIndex(pos: Int): Int {
        var index = nextWrite - (nextPos - pos)
        if (index < 0) {
            index += buffer.size
        }
        return index
    }
}
