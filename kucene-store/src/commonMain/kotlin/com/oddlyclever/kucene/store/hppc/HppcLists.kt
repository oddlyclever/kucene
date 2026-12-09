package com.oddlyclever.kucene.store.hppc

import com.oddlyclever.kucene.store.Accountable
import com.oddlyclever.kucene.store.RamUsageEstimator

private const val DEFAULT_LIST_CAPACITY: Int = 4

private fun nextListCapacity(currentSize: Int, minCapacity: Int): Int {
    var next = currentSize + (currentSize ushr 1) + 1
    if (next < minCapacity) next = minCapacity
    return next
}

/**
 * Resizable primitive `Int` array list, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.IntArrayList`.
 */
public open class IntArrayList : Iterable<IntCursor>, Accountable {
    /** Backing array storage (valid entries in `0 until elementsCount`). */
    public var buffer: IntArray

    /** Number of active elements stored in [buffer]. */
    public var elementsCount: Int = 0

    public constructor() : this(DEFAULT_LIST_CAPACITY)

    public constructor(expectedElements: Int) {
        require(expectedElements >= 0) { "expectedElements must be >= 0, got $expectedElements" }
        buffer = if (expectedElements == 0) EMPTY_ARRAY else IntArray(expectedElements)
    }

    public constructor(list: IntArrayList) {
        buffer = list.buffer.copyOf(list.elementsCount)
        elementsCount = list.elementsCount
    }

    /** Appends [e1]. */
    public fun add(e1: Int) {
        ensureBufferSpace(1)
        buffer[elementsCount++] = e1
    }

    /** Appends [length] elements from [elements] starting at [start]. */
    public fun add(elements: IntArray, start: Int, length: Int) {
        ensureBufferSpace(length)
        elements.copyInto(buffer, destinationOffset = elementsCount, startIndex = start, endIndex = start + length)
        elementsCount += length
    }

    /** Appends all [elements]. */
    public fun addAll(vararg elements: Int) {
        add(elements, 0, elements.size)
    }

    /** Appends all elements from [list], returning count added. */
    public fun addAll(list: IntArrayList): Int {
        val count = list.elementsCount
        add(list.buffer, 0, count)
        return count
    }

    /** Appends all cursored elements from [iterable], returning count added. */
    public fun addAll(iterable: Iterable<IntCursor>): Int {
        var size = 0
        for (c in iterable) {
            add(c.value)
            size++
        }
        return size
    }

    /** Inserts [e1] at [index], shifting subsequent elements right. */
    public fun insert(index: Int, e1: Int) {
        require(index in 0..elementsCount) { "Index $index out of range 0..$elementsCount" }
        ensureBufferSpace(1)
        if (index < elementsCount) {
            buffer.copyInto(buffer, destinationOffset = index + 1, startIndex = index, endIndex = elementsCount)
        }
        buffer[index] = e1
        elementsCount++
    }

    /** Returns the element at [index]. */
    public fun get(index: Int): Int {
        if (index < 0 || index >= elementsCount) throw IndexOutOfBoundsException("Index $index out of $elementsCount")
        return buffer[index]
    }

    /** Sets element at [index] to [e1], returning the previous value. */
    public fun set(index: Int, e1: Int): Int {
        if (index < 0 || index >= elementsCount) throw IndexOutOfBoundsException("Index $index out of $elementsCount")
        val prev = buffer[index]
        buffer[index] = e1
        return prev
    }

    /** Removes and returns the element at [index]. */
    public fun removeAt(index: Int): Int {
        if (index < 0 || index >= elementsCount) throw IndexOutOfBoundsException("Index $index out of $elementsCount")
        val v = buffer[index]
        if (index + 1 < elementsCount) {
            buffer.copyInto(buffer, destinationOffset = index, startIndex = index + 1, endIndex = elementsCount)
        }
        elementsCount--
        return v
    }

    /** Removes and returns the final element. */
    public fun removeLast(): Int = removeAt(elementsCount - 1)

    /** Removes elements in `[fromIndex, toIndex)`. */
    public fun removeRange(fromIndex: Int, toIndex: Int) {
        require(fromIndex in 0..toIndex && toIndex <= elementsCount)
        val removed = toIndex - fromIndex
        if (removed == 0) return
        if (toIndex < elementsCount) {
            buffer.copyInto(buffer, destinationOffset = fromIndex, startIndex = toIndex, endIndex = elementsCount)
        }
        elementsCount -= removed
    }

    /** Removes first occurrence of [e1], returning `true` if removed. */
    public fun removeElement(e1: Int): Boolean = removeFirst(e1) != -1

    /** Removes first occurrence of [e1] and returns its former index, or `-1`. */
    public fun removeFirst(e1: Int): Int {
        val idx = indexOf(e1)
        if (idx >= 0) removeAt(idx)
        return idx
    }

    /** Removes last occurrence of [e1] and returns its former index, or `-1`. */
    public fun removeLast(e1: Int): Int {
        val idx = lastIndexOf(e1)
        if (idx >= 0) removeAt(idx)
        return idx
    }

    /** Removes all occurrences of [e1], returning count removed. */
    public fun removeAll(e1: Int): Int {
        var to = 0
        for (from in 0 until elementsCount) {
            val v = buffer[from]
            if (v != e1) {
                buffer[to++] = v
            }
        }
        val deleted = elementsCount - to
        elementsCount = to
        return deleted
    }

    /** Returns `true` if [e1] is present. */
    public fun contains(e1: Int): Boolean = indexOf(e1) != -1

    /** Returns index of first occurrence of [e1], or `-1`. */
    public fun indexOf(e1: Int): Int {
        for (i in 0 until elementsCount) {
            if (buffer[i] == e1) return i
        }
        return -1
    }

    /** Returns index of last occurrence of [e1], or `-1`. */
    public fun lastIndexOf(e1: Int): Int {
        for (i in elementsCount - 1 downTo 0) {
            if (buffer[i] == e1) return i
        }
        return -1
    }

    /** Returns `true` when [elementsCount] is zero. */
    public fun isEmpty(): Boolean = elementsCount == 0

    /** Ensures capacity for at least [capacity] total elements. */
    public fun ensureCapacity(capacity: Int) {
        if (capacity > buffer.size) {
            ensureBufferSpace(capacity - elementsCount)
        }
    }

    /** Grows [buffer] if needed for [expectedAdditions] new elements. */
    protected open fun ensureBufferSpace(expectedAdditions: Int) {
        val minRequired = elementsCount + expectedAdditions
        if (minRequired > buffer.size) {
            buffer = buffer.copyOf(nextListCapacity(buffer.size, minRequired))
        }
    }

    /** Sets logical size to [newSize], zero-filling any newly exposed slots. */
    public fun resize(newSize: Int) {
        require(newSize >= 0) { "newSize must be non-negative: $newSize" }
        if (newSize > buffer.size) {
            ensureBufferSpace(newSize - elementsCount)
        }
        if (newSize > elementsCount) {
            buffer.fill(0, elementsCount, newSize)
        }
        elementsCount = newSize
    }

    /** Returns active element count. */
    public fun size(): Int = elementsCount

    /** Shrinks backing array to match [elementsCount]. */
    public fun trimToSize() {
        if (buffer.size != elementsCount) {
            buffer = if (elementsCount == 0) EMPTY_ARRAY else buffer.copyOf(elementsCount)
        }
    }

    /** Resets size to zero while retaining allocated buffer. */
    public fun clear() {
        elementsCount = 0
    }

    /** Resets size to zero and releases backing array. */
    public fun release() {
        buffer = EMPTY_ARRAY
        elementsCount = 0
    }

    /** Returns a fresh `IntArray` copy of active elements. */
    public fun toArray(): IntArray = buffer.copyOf(elementsCount)

    /** Returns an independent copy of this list. */
    public open fun clone(): IntArrayList = IntArrayList(this)

    /** Sorts active elements in ascending order and returns `this`. */
    public fun sort(): IntArrayList {
        buffer.sort(0, elementsCount)
        return this
    }

    /** Reverses active elements in place and returns `this`. */
    public fun reverse(): IntArrayList {
        var i = 0
        var j = elementsCount - 1
        while (i < j) {
            val tmp = buffer[i]
            buffer[i] = buffer[j]
            buffer[j] = tmp
            i++
            j--
        }
        return this
    }

    override fun ramBytesUsed(): Long = RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + 16L + buffer.size * 4L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IntArrayList || other.elementsCount != elementsCount) return false
        for (i in 0 until elementsCount) {
            if (buffer[i] != other.buffer[i]) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var h = 1
        for (i in 0 until elementsCount) {
            h = 31 * h + BitMixer.mix(buffer[i])
        }
        return h
    }

    override fun iterator(): Iterator<IntCursor> = object : AbstractIterator<IntCursor>() {
        private val cursor = IntCursor()
        private var pos = 0
        override fun fetch(): IntCursor {
            if (pos >= elementsCount) return done()
            cursor.index = pos
            cursor.value = buffer[pos++]
            return cursor
        }
    }

    public companion object {
        /** Shared empty array constant. */
        public val EMPTY_ARRAY: IntArray = IntArray(0)

        /** Creates an [IntArrayList] populated with [elements]. */
        public fun from(vararg elements: Int): IntArrayList =
            IntArrayList(elements.size).apply { add(elements, 0, elements.size) }
    }
}

/**
 * Bounded [IntArrayList] rejecting growth beyond [maxSize], matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.MaxSizedIntArrayList`.
 */
public open class MaxSizedIntArrayList : IntArrayList {
    private val maxSize: Int

    public constructor(maxSize: Int) : this(maxSize, DEFAULT_LIST_CAPACITY)

    public constructor(maxSize: Int, expectedElements: Int) : super(minOf(maxSize, expectedElements)) {
        require(maxSize >= 0) { "maxSize must be non-negative: $maxSize" }
        this.maxSize = maxSize
    }

    public constructor(list: MaxSizedIntArrayList) : super(list) {
        this.maxSize = list.maxSize
    }

    override fun ensureBufferSpace(expectedAdditions: Int) {
        val minRequired = elementsCount + expectedAdditions
        if (minRequired > maxSize) {
            throw IllegalStateException("Cannot grow beyond maxSize=$maxSize (requested $minRequired)")
        }
        if (minRequired > buffer.size) {
            val next = minOf(maxSize, nextListCapacity(buffer.size, minRequired))
            buffer = buffer.copyOf(next)
        }
    }

    override fun ramBytesUsed(): Long = super.ramBytesUsed() + 4L
}

/**
 * Resizable primitive `Long` array list, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.LongArrayList`.
 */
public open class LongArrayList : Iterable<LongCursor>, Accountable {
    /** Backing array storage. */
    public var buffer: LongArray

    /** Number of active elements stored in [buffer]. */
    public var elementsCount: Int = 0

    public constructor() : this(DEFAULT_LIST_CAPACITY)

    public constructor(expectedElements: Int) {
        require(expectedElements >= 0) { "expectedElements must be >= 0, got $expectedElements" }
        buffer = if (expectedElements == 0) EMPTY_ARRAY else LongArray(expectedElements)
    }

    public constructor(list: LongArrayList) {
        buffer = list.buffer.copyOf(list.elementsCount)
        elementsCount = list.elementsCount
    }

    /** Appends [e1]. */
    public fun add(e1: Long) {
        ensureBufferSpace(1)
        buffer[elementsCount++] = e1
    }

    /** Appends [length] elements from [elements] starting at [start]. */
    public fun add(elements: LongArray, start: Int, length: Int) {
        ensureBufferSpace(length)
        elements.copyInto(buffer, destinationOffset = elementsCount, startIndex = start, endIndex = start + length)
        elementsCount += length
    }

    /** Appends all [elements]. */
    public fun addAll(vararg elements: Long) {
        add(elements, 0, elements.size)
    }

    /** Appends all elements from [list], returning count added. */
    public fun addAll(list: LongArrayList): Int {
        val count = list.elementsCount
        add(list.buffer, 0, count)
        return count
    }

    /** Returns element at [index]. */
    public fun get(index: Int): Long {
        if (index < 0 || index >= elementsCount) throw IndexOutOfBoundsException("Index $index out of $elementsCount")
        return buffer[index]
    }

    /** Sets element at [index] to [e1], returning previous value. */
    public fun set(index: Int, e1: Long): Long {
        if (index < 0 || index >= elementsCount) throw IndexOutOfBoundsException("Index $index out of $elementsCount")
        val prev = buffer[index]
        buffer[index] = e1
        return prev
    }

    /** Inserts [e1] at [index]. */
    public fun insert(index: Int, e1: Long) {
        require(index in 0..elementsCount) { "Index $index out of range 0..$elementsCount" }
        ensureBufferSpace(1)
        if (index < elementsCount) {
            buffer.copyInto(buffer, destinationOffset = index + 1, startIndex = index, endIndex = elementsCount)
        }
        buffer[index] = e1
        elementsCount++
    }

    /** Removes element at [index] and returns it. */
    public fun removeAt(index: Int): Long {
        if (index < 0 || index >= elementsCount) throw IndexOutOfBoundsException("Index $index out of $elementsCount")
        val v = buffer[index]
        if (index + 1 < elementsCount) {
            buffer.copyInto(buffer, destinationOffset = index, startIndex = index + 1, endIndex = elementsCount)
        }
        elementsCount--
        return v
    }

    /** Removes and returns final element. */
    public fun removeLast(): Long = removeAt(elementsCount - 1)

    /** Removes all occurrences of [e1], returning count removed. */
    public fun removeAll(e1: Long): Int {
        var to = 0
        for (from in 0 until elementsCount) {
            val v = buffer[from]
            if (v != e1) buffer[to++] = v
        }
        val deleted = elementsCount - to
        elementsCount = to
        return deleted
    }

    /** Returns `true` if [e1] exists in list. */
    public fun contains(e1: Long): Boolean = indexOf(e1) != -1

    /** Returns index of first occurrence of [e1], or `-1`. */
    public fun indexOf(e1: Long): Int {
        for (i in 0 until elementsCount) {
            if (buffer[i] == e1) return i
        }
        return -1
    }

    /** Returns `true` when empty. */
    public fun isEmpty(): Boolean = elementsCount == 0

    /** Ensures capacity for [capacity] elements. */
    public fun ensureCapacity(capacity: Int) {
        if (capacity > buffer.size) {
            ensureBufferSpace(capacity - elementsCount)
        }
    }

    /** Grows [buffer] when needed for [expectedAdditions] new elements. */
    protected open fun ensureBufferSpace(expectedAdditions: Int) {
        val minRequired = elementsCount + expectedAdditions
        if (minRequired > buffer.size) {
            buffer = buffer.copyOf(nextListCapacity(buffer.size, minRequired))
        }
    }

    /** Sets logical size to [newSize]. */
    public fun resize(newSize: Int) {
        require(newSize >= 0)
        if (newSize > buffer.size) ensureBufferSpace(newSize - elementsCount)
        if (newSize > elementsCount) buffer.fill(0L, elementsCount, newSize)
        elementsCount = newSize
    }

    /** Returns element count. */
    public fun size(): Int = elementsCount

    /** Shrinks buffer to [elementsCount]. */
    public fun trimToSize() {
        if (buffer.size != elementsCount) {
            buffer = if (elementsCount == 0) EMPTY_ARRAY else buffer.copyOf(elementsCount)
        }
    }

    /** Resets size to zero. */
    public fun clear() {
        elementsCount = 0
    }

    /** Releases backing array and resets size to zero. */
    public fun release() {
        buffer = EMPTY_ARRAY
        elementsCount = 0
    }

    /** Returns a copy of active elements. */
    public fun toArray(): LongArray = buffer.copyOf(elementsCount)

    /** Returns an independent copy of this list. */
    public open fun clone(): LongArrayList = LongArrayList(this)

    /** Sorts active elements ascending and returns `this`. */
    public fun sort(): LongArrayList {
        buffer.sort(0, elementsCount)
        return this
    }

    override fun ramBytesUsed(): Long = RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + 16L + buffer.size * 8L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LongArrayList || other.elementsCount != elementsCount) return false
        for (i in 0 until elementsCount) {
            if (buffer[i] != other.buffer[i]) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var h = 1
        for (i in 0 until elementsCount) {
            h = 31 * h + BitMixer.mix(buffer[i])
        }
        return h
    }

    override fun iterator(): Iterator<LongCursor> = object : AbstractIterator<LongCursor>() {
        private val cursor = LongCursor()
        private var pos = 0
        override fun fetch(): LongCursor {
            if (pos >= elementsCount) return done()
            cursor.index = pos
            cursor.value = buffer[pos++]
            return cursor
        }
    }

    public companion object {
        /** Shared empty array constant. */
        public val EMPTY_ARRAY: LongArray = LongArray(0)

        /** Creates a [LongArrayList] populated with [elements]. */
        public fun from(vararg elements: Long): LongArrayList =
            LongArrayList(elements.size).apply { add(elements, 0, elements.size) }
    }
}

/**
 * Resizable primitive `Float` array list, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.FloatArrayList`.
 */
public open class FloatArrayList : Iterable<FloatCursor>, Accountable {
    /** Backing array storage. */
    public var buffer: FloatArray

    /** Number of active elements stored in [buffer]. */
    public var elementsCount: Int = 0

    public constructor() : this(DEFAULT_LIST_CAPACITY)

    public constructor(expectedElements: Int) {
        require(expectedElements >= 0) { "expectedElements must be >= 0, got $expectedElements" }
        buffer = if (expectedElements == 0) EMPTY_ARRAY else FloatArray(expectedElements)
    }

    public constructor(list: FloatArrayList) {
        buffer = list.buffer.copyOf(list.elementsCount)
        elementsCount = list.elementsCount
    }

    /** Appends [e1]. */
    public fun add(e1: Float) {
        ensureBufferSpace(1)
        buffer[elementsCount++] = e1
    }

    /** Appends [length] elements from [elements] starting at [start]. */
    public fun add(elements: FloatArray, start: Int, length: Int) {
        ensureBufferSpace(length)
        elements.copyInto(buffer, destinationOffset = elementsCount, startIndex = start, endIndex = start + length)
        elementsCount += length
    }

    /** Appends all [elements]. */
    public fun addAll(vararg elements: Float) {
        add(elements, 0, elements.size)
    }

    /** Appends all elements from [list], returning count added. */
    public fun addAll(list: FloatArrayList): Int {
        val count = list.elementsCount
        add(list.buffer, 0, count)
        return count
    }

    /** Returns element at [index]. */
    public fun get(index: Int): Float {
        if (index < 0 || index >= elementsCount) throw IndexOutOfBoundsException("Index $index out of $elementsCount")
        return buffer[index]
    }

    /** Sets element at [index] to [e1], returning previous value. */
    public fun set(index: Int, e1: Float): Float {
        if (index < 0 || index >= elementsCount) throw IndexOutOfBoundsException("Index $index out of $elementsCount")
        val prev = buffer[index]
        buffer[index] = e1
        return prev
    }

    /** Inserts [e1] at [index]. */
    public fun insert(index: Int, e1: Float) {
        require(index in 0..elementsCount) { "Index $index out of range 0..$elementsCount" }
        ensureBufferSpace(1)
        if (index < elementsCount) {
            buffer.copyInto(buffer, destinationOffset = index + 1, startIndex = index, endIndex = elementsCount)
        }
        buffer[index] = e1
        elementsCount++
    }

    /** Removes and returns element at [index]. */
    public fun removeAt(index: Int): Float {
        if (index < 0 || index >= elementsCount) throw IndexOutOfBoundsException("Index $index out of $elementsCount")
        val v = buffer[index]
        if (index + 1 < elementsCount) {
            buffer.copyInto(buffer, destinationOffset = index, startIndex = index + 1, endIndex = elementsCount)
        }
        elementsCount--
        return v
    }

    /** Removes and returns final element. */
    public fun removeLast(): Float = removeAt(elementsCount - 1)

    /** Returns `true` if bit-exact match for [e1] is present. */
    public fun contains(e1: Float): Boolean = indexOf(e1) != -1

    /** Returns index of first bit-exact match for [e1], or `-1`. */
    public fun indexOf(e1: Float): Int {
        val target = e1.toBits()
        for (i in 0 until elementsCount) {
            if (buffer[i].toBits() == target) return i
        }
        return -1
    }

    /** Returns `true` when empty. */
    public fun isEmpty(): Boolean = elementsCount == 0

    /** Ensures capacity for [capacity] elements. */
    public fun ensureCapacity(capacity: Int) {
        if (capacity > buffer.size) {
            ensureBufferSpace(capacity - elementsCount)
        }
    }

    /** Grows [buffer] if needed for [expectedAdditions] new elements. */
    protected open fun ensureBufferSpace(expectedAdditions: Int) {
        val minRequired = elementsCount + expectedAdditions
        if (minRequired > buffer.size) {
            buffer = buffer.copyOf(nextListCapacity(buffer.size, minRequired))
        }
    }

    /** Sets logical size to [newSize]. */
    public fun resize(newSize: Int) {
        require(newSize >= 0)
        if (newSize > buffer.size) ensureBufferSpace(newSize - elementsCount)
        if (newSize > elementsCount) buffer.fill(0f, elementsCount, newSize)
        elementsCount = newSize
    }

    /** Returns element count. */
    public fun size(): Int = elementsCount

    /** Shrinks buffer to [elementsCount]. */
    public fun trimToSize() {
        if (buffer.size != elementsCount) {
            buffer = if (elementsCount == 0) EMPTY_ARRAY else buffer.copyOf(elementsCount)
        }
    }

    /** Resets size to zero. */
    public fun clear() {
        elementsCount = 0
    }

    /** Releases backing buffer and resets size. */
    public fun release() {
        buffer = EMPTY_ARRAY
        elementsCount = 0
    }

    /** Returns a copy of active elements. */
    public fun toArray(): FloatArray = buffer.copyOf(elementsCount)

    /** Returns an independent copy of this list. */
    public open fun clone(): FloatArrayList = FloatArrayList(this)

    /** Sorts active elements ascending and returns `this`. */
    public fun sort(): FloatArrayList {
        buffer.sort(0, elementsCount)
        return this
    }

    override fun ramBytesUsed(): Long = RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + 16L + buffer.size * 4L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FloatArrayList || other.elementsCount != elementsCount) return false
        for (i in 0 until elementsCount) {
            if (buffer[i].toBits() != other.buffer[i].toBits()) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var h = 1
        for (i in 0 until elementsCount) {
            h = 31 * h + BitMixer.mix(buffer[i])
        }
        return h
    }

    override fun iterator(): Iterator<FloatCursor> = object : AbstractIterator<FloatCursor>() {
        private val cursor = FloatCursor()
        private var pos = 0
        override fun fetch(): FloatCursor {
            if (pos >= elementsCount) return done()
            cursor.index = pos
            cursor.value = buffer[pos++]
            return cursor
        }
    }

    public companion object {
        /** Shared empty array constant. */
        public val EMPTY_ARRAY: FloatArray = FloatArray(0)

        /** Creates a [FloatArrayList] populated with [elements]. */
        public fun from(vararg elements: Float): FloatArrayList =
            FloatArrayList(elements.size).apply { add(elements, 0, elements.size) }
    }
}

/**
 * Bounded [FloatArrayList] rejecting growth beyond [maxSize], matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.MaxSizedFloatArrayList`.
 */
public open class MaxSizedFloatArrayList : FloatArrayList {
    private val maxSize: Int

    public constructor(maxSize: Int) : this(maxSize, DEFAULT_LIST_CAPACITY)

    public constructor(maxSize: Int, expectedElements: Int) : super(minOf(maxSize, expectedElements)) {
        require(maxSize >= 0) { "maxSize must be non-negative: $maxSize" }
        this.maxSize = maxSize
    }

    public constructor(list: MaxSizedFloatArrayList) : super(list) {
        this.maxSize = list.maxSize
    }

    override fun ensureBufferSpace(expectedAdditions: Int) {
        val minRequired = elementsCount + expectedAdditions
        if (minRequired > maxSize) {
            throw IllegalStateException("Cannot grow beyond maxSize=$maxSize (requested $minRequired)")
        }
        if (minRequired > buffer.size) {
            val next = minOf(maxSize, nextListCapacity(buffer.size, minRequired))
            buffer = buffer.copyOf(next)
        }
    }

    override fun ramBytesUsed(): Long = super.ramBytesUsed() + 4L
}
