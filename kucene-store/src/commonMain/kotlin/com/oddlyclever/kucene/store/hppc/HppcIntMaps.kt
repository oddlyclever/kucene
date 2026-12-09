package com.oddlyclever.kucene.store.hppc

import com.oddlyclever.kucene.store.Accountable
import com.oddlyclever.kucene.store.RamUsageEstimator

/**
 * Open-addressing primitive `Int -> Int` map, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.IntIntHashMap`.
 */
public open class IntIntHashMap : Iterable<IntIntHashMap.IntIntCursor>, Accountable {
    /** Reusable entry cursor emitted during iteration. */
    public class IntIntCursor {
        public var index: Int = 0
        public var key: Int = 0
        public var value: Int = 0
        override fun toString(): String = "[cursor, index: $index, key: $key, value: $value]"
    }

    public var keys: IntArray = IntArray(0)
    public var values: IntArray = IntArray(0)
    protected var assigned: Int = 0
    protected var mask: Int = 0
    protected var resizeAt: Int = 0
    protected var hasEmptyKey: Boolean = false
    protected var loadFactor: Double = HppcHashContainers.DEFAULT_LOAD_FACTOR

    public constructor() : this(HppcHashContainers.DEFAULT_EXPECTED_ELEMENTS)
    public constructor(expectedElements: Int) : this(expectedElements, HppcHashContainers.DEFAULT_LOAD_FACTOR)
    public constructor(expectedElements: Int, loadFactor: Double) {
        this.loadFactor = HppcHashContainers.checkLoadFactor(loadFactor)
        allocateBuffers(HppcHashContainers.minBufferSize(expectedElements, this.loadFactor))
    }

    public constructor(map: IntIntHashMap) {
        keys = map.keys.copyOf()
        values = map.values.copyOf()
        assigned = map.assigned
        mask = map.mask
        resizeAt = map.resizeAt
        hasEmptyKey = map.hasEmptyKey
        loadFactor = map.loadFactor
    }

    public fun put(key: Int, value: Int): Int {
        val emptySlot = mask + 1
        if (key == 0) {
            val prev = if (hasEmptyKey) values[emptySlot] else 0
            hasEmptyKey = true
            values[emptySlot] = value
            return prev
        }
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0) {
            if (existing == key) {
                val prev = values[slot]
                values[slot] = value
                return prev
            }
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        if (assigned == resizeAt) {
            allocateThenInsertThenRehash(slot, key, value)
        } else {
            keys[slot] = key
            values[slot] = value
        }
        assigned++
        return 0
    }

    public fun putIfAbsent(key: Int, value: Int): Boolean {
        val idx = indexOf(key)
        if (!indexExists(idx)) {
            indexInsert(idx, key, value)
            return true
        }
        return false
    }

    public fun putOrAdd(key: Int, putValue: Int, incrementValue: Int): Int {
        val idx = indexOf(key)
        return if (indexExists(idx)) {
            val v = values[idx] + incrementValue
            values[idx] = v
            v
        } else {
            indexInsert(idx, key, putValue)
            putValue
        }
    }

    public fun addTo(key: Int, additionValue: Int): Int =
        putOrAdd(key, additionValue, additionValue)

    public fun putAll(iterable: Iterable<IntIntCursor>): Int {
        val count = size()
        for (c in iterable) put(c.key, c.value)
        return size() - count
    }

    public fun get(key: Int): Int = getOrDefault(key, 0)

    public fun getOrDefault(key: Int, defaultValue: Int): Int {
        if (key == 0) return if (hasEmptyKey) values[mask + 1] else defaultValue
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0) {
            if (existing == key) return values[slot]
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        return defaultValue
    }

    public fun containsKey(key: Int): Boolean = indexOf(key) >= 0

    public fun indexOf(key: Int): Int {
        val emptySlot = mask + 1
        if (key == 0) return if (hasEmptyKey) emptySlot else -1 - emptySlot
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0) {
            if (existing == key) return slot
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        return -1 - slot
    }

    public fun indexExists(index: Int): Boolean = index >= 0
    public fun indexGet(index: Int): Int = values[index]

    public fun indexReplace(index: Int, newValue: Int): Int {
        val prev = values[index]
        values[index] = newValue
        return prev
    }

    public fun indexInsert(index: Int, key: Int, value: Int) {
        val slot = -1 - index
        if (key == 0) {
            hasEmptyKey = true
            values[mask + 1] = value
            return
        }
        if (assigned == resizeAt) {
            allocateThenInsertThenRehash(slot, key, value)
        } else {
            keys[slot] = key
            values[slot] = value
        }
        assigned++
    }

    public fun indexRemove(index: Int): Int {
        val prev = values[index]
        if (index == mask + 1) {
            hasEmptyKey = false
            values[index] = 0
        } else {
            shiftConflictingKeys(index)
            assigned--
        }
        return prev
    }

    public fun remove(key: Int): Int {
        val idx = indexOf(key)
        return if (idx >= 0) indexRemove(idx) else 0
    }

    public fun clear() {
        assigned = 0
        hasEmptyKey = false
        keys.fill(0)
    }

    public fun release() {
        assigned = 0
        hasEmptyKey = false
        allocateBuffers(HppcHashContainers.minBufferSize(0, loadFactor))
    }

    public fun size(): Int = assigned + if (hasEmptyKey) 1 else 0
    public fun isEmpty(): Boolean = size() == 0

    public fun ensureCapacity(expectedElements: Int) {
        if (expectedElements > resizeAt) {
            val oldK = keys
            val oldV = values
            allocateBuffers(HppcHashContainers.minBufferSize(expectedElements, loadFactor))
            if (assigned > 0 || hasEmptyKey) rehash(oldK, oldV)
        }
    }

    public fun keys(): Iterable<IntCursor> = Iterable {
        object : AbstractIterator<IntCursor>() {
            private val cursor = IntCursor()
            private val it = this@IntIntHashMap.iterator()
            override fun fetch(): IntCursor {
                if (!it.hasNext()) return done()
                val c = it.next()
                cursor.index = c.index
                cursor.value = c.key
                return cursor
            }
        }
    }

    public fun values(): Iterable<IntCursor> = Iterable {
        object : AbstractIterator<IntCursor>() {
            private val cursor = IntCursor()
            private val it = this@IntIntHashMap.iterator()
            override fun fetch(): IntCursor {
                if (!it.hasNext()) return done()
                val c = it.next()
                cursor.index = c.index
                cursor.value = c.value
                return cursor
            }
        }
    }

    public open fun clone(): IntIntHashMap = IntIntHashMap(this)

    private fun allocateBuffers(arraySize: Int) {
        keys = IntArray(arraySize + 1)
        values = IntArray(arraySize + 1)
        resizeAt = HppcHashContainers.expandAtCount(arraySize, loadFactor)
        mask = arraySize - 1
    }

    private fun allocateThenInsertThenRehash(slot: Int, key: Int, value: Int) {
        val oldK = keys
        val oldV = values
        allocateBuffers(HppcHashContainers.nextBufferSize(oldK.size - 1, size(), loadFactor))
        oldK[slot] = key
        oldV[slot] = value
        rehash(oldK, oldV)
    }

    private fun rehash(oldKeys: IntArray, oldValues: IntArray) {
        if (hasEmptyKey) values[mask + 1] = oldValues[oldValues.size - 1]
        for (i in 0 until oldKeys.size - 1) {
            val k = oldKeys[i]
            if (k == 0) continue
            var slot = BitMixer.mixPhi(k) and mask
            while (keys[slot] != 0) slot = (slot + 1) and mask
            keys[slot] = k
            values[slot] = oldValues[i]
        }
    }

    private fun shiftConflictingKeys(gapSlot: Int) {
        var gap = gapSlot
        var distance = 0
        while (true) {
            distance++
            val slot = (gap + distance) and mask
            val existing = keys[slot]
            if (existing == 0) {
                keys[gap] = 0
                values[gap] = 0
                return
            }
            val idealDist = (slot - (BitMixer.mixPhi(existing) and mask)) and mask
            if (idealDist >= distance) {
                keys[gap] = existing
                values[gap] = values[slot]
                gap = slot
                distance = 0
            }
        }
    }

    override fun ramBytesUsed(): Long =
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + 32L + keys.size * 4L + values.size * 4L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IntIntHashMap || other.size() != size()) return false
        for (c in this) if (!other.containsKey(c.key) || other.get(c.key) != c.value) return false
        return true
    }

    override fun hashCode(): Int {
        var h = if (hasEmptyKey) BitMixer.mixPhi(values[mask + 1]) else 0
        for (i in 0..mask) if (keys[i] != 0) h += BitMixer.mixPhi(keys[i]) xor BitMixer.mixPhi(values[i])
        return h
    }

    override fun iterator(): Iterator<IntIntCursor> = object : AbstractIterator<IntIntCursor>() {
        private val cursor = IntIntCursor()
        private var pos = -1
        override fun fetch(): IntIntCursor {
            val max = mask + 1
            if (pos == -1) {
                pos = 0
                if (hasEmptyKey) {
                    cursor.index = max
                    cursor.key = 0
                    cursor.value = values[max]
                    return cursor
                }
            }
            while (pos < max) {
                val k = keys[pos]
                if (k != 0) {
                    cursor.index = pos
                    cursor.key = k
                    cursor.value = values[pos++]
                    return cursor
                }
                pos++
            }
            return done()
        }
    }

    public companion object {
        public fun from(keys: IntArray, values: IntArray): IntIntHashMap {
            require(keys.size == values.size)
            return IntIntHashMap(keys.size).apply {
                for (i in keys.indices) put(keys[i], values[i])
            }
        }
    }
}

/**
 * Open-addressing primitive `Int -> Long` map, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.IntLongHashMap`.
 */
public open class IntLongHashMap : Iterable<IntLongHashMap.IntLongCursor>, Accountable {
    public class IntLongCursor {
        public var index: Int = 0
        public var key: Int = 0
        public var value: Long = 0L
        override fun toString(): String = "[cursor, index: $index, key: $key, value: $value]"
    }

    public var keys: IntArray = IntArray(0)
    public var values: LongArray = LongArray(0)
    protected var assigned: Int = 0
    protected var mask: Int = 0
    protected var resizeAt: Int = 0
    protected var hasEmptyKey: Boolean = false
    protected var loadFactor: Double = HppcHashContainers.DEFAULT_LOAD_FACTOR

    public constructor() : this(HppcHashContainers.DEFAULT_EXPECTED_ELEMENTS)
    public constructor(expectedElements: Int) : this(expectedElements, HppcHashContainers.DEFAULT_LOAD_FACTOR)
    public constructor(expectedElements: Int, loadFactor: Double) {
        this.loadFactor = HppcHashContainers.checkLoadFactor(loadFactor)
        allocateBuffers(HppcHashContainers.minBufferSize(expectedElements, this.loadFactor))
    }

    public constructor(map: IntLongHashMap) {
        keys = map.keys.copyOf()
        values = map.values.copyOf()
        assigned = map.assigned
        mask = map.mask
        resizeAt = map.resizeAt
        hasEmptyKey = map.hasEmptyKey
        loadFactor = map.loadFactor
    }

    public fun put(key: Int, value: Long): Long {
        val emptySlot = mask + 1
        if (key == 0) {
            val prev = if (hasEmptyKey) values[emptySlot] else 0L
            hasEmptyKey = true
            values[emptySlot] = value
            return prev
        }
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0) {
            if (existing == key) {
                val prev = values[slot]
                values[slot] = value
                return prev
            }
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        if (assigned == resizeAt) allocateThenInsertThenRehash(slot, key, value)
        else {
            keys[slot] = key
            values[slot] = value
        }
        assigned++
        return 0L
    }

    public fun putIfAbsent(key: Int, value: Long): Boolean {
        val idx = indexOf(key)
        if (!indexExists(idx)) {
            indexInsert(idx, key, value)
            return true
        }
        return false
    }

    public fun putOrAdd(key: Int, putValue: Long, incrementValue: Long): Long {
        val idx = indexOf(key)
        return if (indexExists(idx)) {
            val v = values[idx] + incrementValue
            values[idx] = v
            v
        } else {
            indexInsert(idx, key, putValue)
            putValue
        }
    }

    public fun addTo(key: Int, additionValue: Long): Long = putOrAdd(key, additionValue, additionValue)
    public fun get(key: Int): Long = getOrDefault(key, 0L)

    public fun getOrDefault(key: Int, defaultValue: Long): Long {
        val idx = indexOf(key)
        return if (idx >= 0) values[idx] else defaultValue
    }

    public fun containsKey(key: Int): Boolean = indexOf(key) >= 0

    public fun indexOf(key: Int): Int {
        val emptySlot = mask + 1
        if (key == 0) return if (hasEmptyKey) emptySlot else -1 - emptySlot
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0) {
            if (existing == key) return slot
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        return -1 - slot
    }

    public fun indexExists(index: Int): Boolean = index >= 0
    public fun indexGet(index: Int): Long = values[index]

    public fun indexReplace(index: Int, newValue: Long): Long {
        val prev = values[index]
        values[index] = newValue
        return prev
    }

    public fun indexInsert(index: Int, key: Int, value: Long) {
        val slot = -1 - index
        if (key == 0) {
            hasEmptyKey = true
            values[mask + 1] = value
            return
        }
        if (assigned == resizeAt) allocateThenInsertThenRehash(slot, key, value)
        else {
            keys[slot] = key
            values[slot] = value
        }
        assigned++
    }

    public fun indexRemove(index: Int): Long {
        val prev = values[index]
        if (index == mask + 1) {
            hasEmptyKey = false
            values[index] = 0L
        } else {
            shiftConflictingKeys(index)
            assigned--
        }
        return prev
    }

    public fun remove(key: Int): Long {
        val idx = indexOf(key)
        return if (idx >= 0) indexRemove(idx) else 0L
    }

    public fun clear() {
        assigned = 0
        hasEmptyKey = false
        keys.fill(0)
    }

    public fun release() {
        assigned = 0
        hasEmptyKey = false
        allocateBuffers(HppcHashContainers.minBufferSize(0, loadFactor))
    }

    public fun size(): Int = assigned + if (hasEmptyKey) 1 else 0
    public fun isEmpty(): Boolean = size() == 0

    public fun keys(): Iterable<IntCursor> = Iterable {
        object : AbstractIterator<IntCursor>() {
            private val cursor = IntCursor()
            private val it = this@IntLongHashMap.iterator()
            override fun fetch(): IntCursor {
                if (!it.hasNext()) return done()
                val c = it.next()
                cursor.index = c.index
                cursor.value = c.key
                return cursor
            }
        }
    }

    public fun values(): Iterable<LongCursor> = Iterable {
        object : AbstractIterator<LongCursor>() {
            private val cursor = LongCursor()
            private val it = this@IntLongHashMap.iterator()
            override fun fetch(): LongCursor {
                if (!it.hasNext()) return done()
                val c = it.next()
                cursor.index = c.index
                cursor.value = c.value
                return cursor
            }
        }
    }

    public open fun clone(): IntLongHashMap = IntLongHashMap(this)

    private fun allocateBuffers(arraySize: Int) {
        keys = IntArray(arraySize + 1)
        values = LongArray(arraySize + 1)
        resizeAt = HppcHashContainers.expandAtCount(arraySize, loadFactor)
        mask = arraySize - 1
    }

    private fun allocateThenInsertThenRehash(slot: Int, key: Int, value: Long) {
        val oldK = keys
        val oldV = values
        allocateBuffers(HppcHashContainers.nextBufferSize(oldK.size - 1, size(), loadFactor))
        oldK[slot] = key
        oldV[slot] = value
        if (hasEmptyKey) values[mask + 1] = oldV[oldV.size - 1]
        for (i in 0 until oldK.size - 1) {
            val k = oldK[i]
            if (k == 0) continue
            var s = BitMixer.mixPhi(k) and mask
            while (keys[s] != 0) s = (s + 1) and mask
            keys[s] = k
            values[s] = oldV[i]
        }
    }

    private fun shiftConflictingKeys(gapSlot: Int) {
        var gap = gapSlot
        var distance = 0
        while (true) {
            distance++
            val slot = (gap + distance) and mask
            val existing = keys[slot]
            if (existing == 0) {
                keys[gap] = 0
                values[gap] = 0L
                return
            }
            val idealDist = (slot - (BitMixer.mixPhi(existing) and mask)) and mask
            if (idealDist >= distance) {
                keys[gap] = existing
                values[gap] = values[slot]
                gap = slot
                distance = 0
            }
        }
    }

    override fun ramBytesUsed(): Long =
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + 32L + keys.size * 4L + values.size * 8L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IntLongHashMap || other.size() != size()) return false
        for (c in this) if (!other.containsKey(c.key) || other.get(c.key) != c.value) return false
        return true
    }

    override fun hashCode(): Int {
        var h = if (hasEmptyKey) BitMixer.mixPhi(values[mask + 1]) else 0
        for (i in 0..mask) if (keys[i] != 0) h += BitMixer.mixPhi(keys[i]) xor BitMixer.mixPhi(values[i])
        return h
    }

    override fun iterator(): Iterator<IntLongCursor> = object : AbstractIterator<IntLongCursor>() {
        private val cursor = IntLongCursor()
        private var pos = -1
        override fun fetch(): IntLongCursor {
            val max = mask + 1
            if (pos == -1) {
                pos = 0
                if (hasEmptyKey) {
                    cursor.index = max
                    cursor.key = 0
                    cursor.value = values[max]
                    return cursor
                }
            }
            while (pos < max) {
                val k = keys[pos]
                if (k != 0) {
                    cursor.index = pos
                    cursor.key = k
                    cursor.value = values[pos++]
                    return cursor
                }
                pos++
            }
            return done()
        }
    }

    public companion object {
        public fun from(keys: IntArray, values: LongArray): IntLongHashMap {
            require(keys.size == values.size)
            return IntLongHashMap(keys.size).apply { for (i in keys.indices) put(keys[i], values[i]) }
        }
    }
}

/**
 * Open-addressing primitive `Int -> Float` map, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.IntFloatHashMap`.
 */
public open class IntFloatHashMap : Iterable<IntFloatHashMap.IntFloatCursor>, Accountable {
    public class IntFloatCursor {
        public var index: Int = 0
        public var key: Int = 0
        public var value: Float = 0f
        override fun toString(): String = "[cursor, index: $index, key: $key, value: $value]"
    }

    public var keys: IntArray = IntArray(0)
    public var values: FloatArray = FloatArray(0)
    protected var assigned: Int = 0
    protected var mask: Int = 0
    protected var resizeAt: Int = 0
    protected var hasEmptyKey: Boolean = false
    protected var loadFactor: Double = HppcHashContainers.DEFAULT_LOAD_FACTOR

    public constructor() : this(HppcHashContainers.DEFAULT_EXPECTED_ELEMENTS)
    public constructor(expectedElements: Int) : this(expectedElements, HppcHashContainers.DEFAULT_LOAD_FACTOR)
    public constructor(expectedElements: Int, loadFactor: Double) {
        this.loadFactor = HppcHashContainers.checkLoadFactor(loadFactor)
        allocateBuffers(HppcHashContainers.minBufferSize(expectedElements, this.loadFactor))
    }

    public constructor(map: IntFloatHashMap) {
        keys = map.keys.copyOf()
        values = map.values.copyOf()
        assigned = map.assigned
        mask = map.mask
        resizeAt = map.resizeAt
        hasEmptyKey = map.hasEmptyKey
        loadFactor = map.loadFactor
    }

    public fun put(key: Int, value: Float): Float {
        val emptySlot = mask + 1
        if (key == 0) {
            val prev = if (hasEmptyKey) values[emptySlot] else 0f
            hasEmptyKey = true
            values[emptySlot] = value
            return prev
        }
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0) {
            if (existing == key) {
                val prev = values[slot]
                values[slot] = value
                return prev
            }
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        if (assigned == resizeAt) allocateThenInsertThenRehash(slot, key, value)
        else {
            keys[slot] = key
            values[slot] = value
        }
        assigned++
        return 0f
    }

    public fun putIfAbsent(key: Int, value: Float): Boolean {
        val idx = indexOf(key)
        if (!indexExists(idx)) {
            indexInsert(idx, key, value)
            return true
        }
        return false
    }

    public fun putOrAdd(key: Int, putValue: Float, incrementValue: Float): Float {
        val idx = indexOf(key)
        return if (indexExists(idx)) {
            val v = values[idx] + incrementValue
            values[idx] = v
            v
        } else {
            indexInsert(idx, key, putValue)
            putValue
        }
    }

    public fun addTo(key: Int, additionValue: Float): Float = putOrAdd(key, additionValue, additionValue)
    public fun get(key: Int): Float = getOrDefault(key, 0f)
    public fun getOrDefault(key: Int, defaultValue: Float): Float {
        val idx = indexOf(key)
        return if (idx >= 0) values[idx] else defaultValue
    }

    public fun containsKey(key: Int): Boolean = indexOf(key) >= 0

    public fun indexOf(key: Int): Int {
        val emptySlot = mask + 1
        if (key == 0) return if (hasEmptyKey) emptySlot else -1 - emptySlot
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0) {
            if (existing == key) return slot
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        return -1 - slot
    }

    public fun indexExists(index: Int): Boolean = index >= 0
    public fun indexGet(index: Int): Float = values[index]

    public fun indexReplace(index: Int, newValue: Float): Float {
        val prev = values[index]
        values[index] = newValue
        return prev
    }

    public fun indexInsert(index: Int, key: Int, value: Float) {
        val slot = -1 - index
        if (key == 0) {
            hasEmptyKey = true
            values[mask + 1] = value
            return
        }
        if (assigned == resizeAt) allocateThenInsertThenRehash(slot, key, value)
        else {
            keys[slot] = key
            values[slot] = value
        }
        assigned++
    }

    public fun indexRemove(index: Int): Float {
        val prev = values[index]
        if (index == mask + 1) {
            hasEmptyKey = false
            values[index] = 0f
        } else {
            shiftConflictingKeys(index)
            assigned--
        }
        return prev
    }

    public fun remove(key: Int): Float {
        val idx = indexOf(key)
        return if (idx >= 0) indexRemove(idx) else 0f
    }

    public fun clear() {
        assigned = 0
        hasEmptyKey = false
        keys.fill(0)
    }

    public fun release() {
        assigned = 0
        hasEmptyKey = false
        allocateBuffers(HppcHashContainers.minBufferSize(0, loadFactor))
    }

    public fun size(): Int = assigned + if (hasEmptyKey) 1 else 0
    public fun isEmpty(): Boolean = size() == 0

    public fun keys(): Iterable<IntCursor> = Iterable {
        object : AbstractIterator<IntCursor>() {
            private val cursor = IntCursor()
            private val it = this@IntFloatHashMap.iterator()
            override fun fetch(): IntCursor {
                if (!it.hasNext()) return done()
                val c = it.next()
                cursor.index = c.index
                cursor.value = c.key
                return cursor
            }
        }
    }

    public fun values(): Iterable<FloatCursor> = Iterable {
        object : AbstractIterator<FloatCursor>() {
            private val cursor = FloatCursor()
            private val it = this@IntFloatHashMap.iterator()
            override fun fetch(): FloatCursor {
                if (!it.hasNext()) return done()
                val c = it.next()
                cursor.index = c.index
                cursor.value = c.value
                return cursor
            }
        }
    }

    public open fun clone(): IntFloatHashMap = IntFloatHashMap(this)

    private fun allocateBuffers(arraySize: Int) {
        keys = IntArray(arraySize + 1)
        values = FloatArray(arraySize + 1)
        resizeAt = HppcHashContainers.expandAtCount(arraySize, loadFactor)
        mask = arraySize - 1
    }

    private fun allocateThenInsertThenRehash(slot: Int, key: Int, value: Float) {
        val oldK = keys
        val oldV = values
        allocateBuffers(HppcHashContainers.nextBufferSize(oldK.size - 1, size(), loadFactor))
        oldK[slot] = key
        oldV[slot] = value
        if (hasEmptyKey) values[mask + 1] = oldV[oldV.size - 1]
        for (i in 0 until oldK.size - 1) {
            val k = oldK[i]
            if (k == 0) continue
            var s = BitMixer.mixPhi(k) and mask
            while (keys[s] != 0) s = (s + 1) and mask
            keys[s] = k
            values[s] = oldV[i]
        }
    }

    private fun shiftConflictingKeys(gapSlot: Int) {
        var gap = gapSlot
        var distance = 0
        while (true) {
            distance++
            val slot = (gap + distance) and mask
            val existing = keys[slot]
            if (existing == 0) {
                keys[gap] = 0
                values[gap] = 0f
                return
            }
            val idealDist = (slot - (BitMixer.mixPhi(existing) and mask)) and mask
            if (idealDist >= distance) {
                keys[gap] = existing
                values[gap] = values[slot]
                gap = slot
                distance = 0
            }
        }
    }

    override fun ramBytesUsed(): Long =
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + 32L + keys.size * 4L + values.size * 4L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IntFloatHashMap || other.size() != size()) return false
        for (c in this) if (!other.containsKey(c.key) || other.get(c.key).toBits() != c.value.toBits()) return false
        return true
    }

    override fun hashCode(): Int {
        var h = if (hasEmptyKey) BitMixer.mixPhi(values[mask + 1]) else 0
        for (i in 0..mask) if (keys[i] != 0) h += BitMixer.mixPhi(keys[i]) xor BitMixer.mixPhi(values[i])
        return h
    }

    override fun iterator(): Iterator<IntFloatCursor> = object : AbstractIterator<IntFloatCursor>() {
        private val cursor = IntFloatCursor()
        private var pos = -1
        override fun fetch(): IntFloatCursor {
            val max = mask + 1
            if (pos == -1) {
                pos = 0
                if (hasEmptyKey) {
                    cursor.index = max
                    cursor.key = 0
                    cursor.value = values[max]
                    return cursor
                }
            }
            while (pos < max) {
                val k = keys[pos]
                if (k != 0) {
                    cursor.index = pos
                    cursor.key = k
                    cursor.value = values[pos++]
                    return cursor
                }
                pos++
            }
            return done()
        }
    }

    public companion object {
        public fun from(keys: IntArray, values: FloatArray): IntFloatHashMap {
            require(keys.size == values.size)
            return IntFloatHashMap(keys.size).apply { for (i in keys.indices) put(keys[i], values[i]) }
        }
    }
}

/**
 * Open-addressing primitive `Int -> Double` map, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.IntDoubleHashMap`.
 */
public open class IntDoubleHashMap : Iterable<IntDoubleHashMap.IntDoubleCursor>, Accountable {
    public class IntDoubleCursor {
        public var index: Int = 0
        public var key: Int = 0
        public var value: Double = 0.0
        override fun toString(): String = "[cursor, index: $index, key: $key, value: $value]"
    }

    public var keys: IntArray = IntArray(0)
    public var values: DoubleArray = DoubleArray(0)
    protected var assigned: Int = 0
    protected var mask: Int = 0
    protected var resizeAt: Int = 0
    protected var hasEmptyKey: Boolean = false
    protected var loadFactor: Double = HppcHashContainers.DEFAULT_LOAD_FACTOR

    public constructor() : this(HppcHashContainers.DEFAULT_EXPECTED_ELEMENTS)
    public constructor(expectedElements: Int) : this(expectedElements, HppcHashContainers.DEFAULT_LOAD_FACTOR)
    public constructor(expectedElements: Int, loadFactor: Double) {
        this.loadFactor = HppcHashContainers.checkLoadFactor(loadFactor)
        allocateBuffers(HppcHashContainers.minBufferSize(expectedElements, this.loadFactor))
    }

    public constructor(map: IntDoubleHashMap) {
        keys = map.keys.copyOf()
        values = map.values.copyOf()
        assigned = map.assigned
        mask = map.mask
        resizeAt = map.resizeAt
        hasEmptyKey = map.hasEmptyKey
        loadFactor = map.loadFactor
    }

    public fun put(key: Int, value: Double): Double {
        val emptySlot = mask + 1
        if (key == 0) {
            val prev = if (hasEmptyKey) values[emptySlot] else 0.0
            hasEmptyKey = true
            values[emptySlot] = value
            return prev
        }
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0) {
            if (existing == key) {
                val prev = values[slot]
                values[slot] = value
                return prev
            }
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        if (assigned == resizeAt) allocateThenInsertThenRehash(slot, key, value)
        else {
            keys[slot] = key
            values[slot] = value
        }
        assigned++
        return 0.0
    }

    public fun putIfAbsent(key: Int, value: Double): Boolean {
        val idx = indexOf(key)
        if (!indexExists(idx)) {
            indexInsert(idx, key, value)
            return true
        }
        return false
    }

    public fun putOrAdd(key: Int, putValue: Double, incrementValue: Double): Double {
        val idx = indexOf(key)
        return if (indexExists(idx)) {
            val v = values[idx] + incrementValue
            values[idx] = v
            v
        } else {
            indexInsert(idx, key, putValue)
            putValue
        }
    }

    public fun addTo(key: Int, additionValue: Double): Double = putOrAdd(key, additionValue, additionValue)
    public fun get(key: Int): Double = getOrDefault(key, 0.0)
    public fun getOrDefault(key: Int, defaultValue: Double): Double {
        val idx = indexOf(key)
        return if (idx >= 0) values[idx] else defaultValue
    }

    public fun containsKey(key: Int): Boolean = indexOf(key) >= 0

    public fun indexOf(key: Int): Int {
        val emptySlot = mask + 1
        if (key == 0) return if (hasEmptyKey) emptySlot else -1 - emptySlot
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0) {
            if (existing == key) return slot
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        return -1 - slot
    }

    public fun indexExists(index: Int): Boolean = index >= 0
    public fun indexGet(index: Int): Double = values[index]

    public fun indexReplace(index: Int, newValue: Double): Double {
        val prev = values[index]
        values[index] = newValue
        return prev
    }

    public fun indexInsert(index: Int, key: Int, value: Double) {
        val slot = -1 - index
        if (key == 0) {
            hasEmptyKey = true
            values[mask + 1] = value
            return
        }
        if (assigned == resizeAt) allocateThenInsertThenRehash(slot, key, value)
        else {
            keys[slot] = key
            values[slot] = value
        }
        assigned++
    }

    public fun indexRemove(index: Int): Double {
        val prev = values[index]
        if (index == mask + 1) {
            hasEmptyKey = false
            values[index] = 0.0
        } else {
            shiftConflictingKeys(index)
            assigned--
        }
        return prev
    }

    public fun remove(key: Int): Double {
        val idx = indexOf(key)
        return if (idx >= 0) indexRemove(idx) else 0.0
    }

    public fun clear() {
        assigned = 0
        hasEmptyKey = false
        keys.fill(0)
    }

    public fun release() {
        assigned = 0
        hasEmptyKey = false
        allocateBuffers(HppcHashContainers.minBufferSize(0, loadFactor))
    }

    public fun size(): Int = assigned + if (hasEmptyKey) 1 else 0
    public fun isEmpty(): Boolean = size() == 0

    public fun keys(): Iterable<IntCursor> = Iterable {
        object : AbstractIterator<IntCursor>() {
            private val cursor = IntCursor()
            private val it = this@IntDoubleHashMap.iterator()
            override fun fetch(): IntCursor {
                if (!it.hasNext()) return done()
                val c = it.next()
                cursor.index = c.index
                cursor.value = c.key
                return cursor
            }
        }
    }

    public fun values(): Iterable<DoubleCursor> = Iterable {
        object : AbstractIterator<DoubleCursor>() {
            private val cursor = DoubleCursor()
            private val it = this@IntDoubleHashMap.iterator()
            override fun fetch(): DoubleCursor {
                if (!it.hasNext()) return done()
                val c = it.next()
                cursor.index = c.index
                cursor.value = c.value
                return cursor
            }
        }
    }

    public open fun clone(): IntDoubleHashMap = IntDoubleHashMap(this)

    private fun allocateBuffers(arraySize: Int) {
        keys = IntArray(arraySize + 1)
        values = DoubleArray(arraySize + 1)
        resizeAt = HppcHashContainers.expandAtCount(arraySize, loadFactor)
        mask = arraySize - 1
    }

    private fun allocateThenInsertThenRehash(slot: Int, key: Int, value: Double) {
        val oldK = keys
        val oldV = values
        allocateBuffers(HppcHashContainers.nextBufferSize(oldK.size - 1, size(), loadFactor))
        oldK[slot] = key
        oldV[slot] = value
        if (hasEmptyKey) values[mask + 1] = oldV[oldV.size - 1]
        for (i in 0 until oldK.size - 1) {
            val k = oldK[i]
            if (k == 0) continue
            var s = BitMixer.mixPhi(k) and mask
            while (keys[s] != 0) s = (s + 1) and mask
            keys[s] = k
            values[s] = oldV[i]
        }
    }

    private fun shiftConflictingKeys(gapSlot: Int) {
        var gap = gapSlot
        var distance = 0
        while (true) {
            distance++
            val slot = (gap + distance) and mask
            val existing = keys[slot]
            if (existing == 0) {
                keys[gap] = 0
                values[gap] = 0.0
                return
            }
            val idealDist = (slot - (BitMixer.mixPhi(existing) and mask)) and mask
            if (idealDist >= distance) {
                keys[gap] = existing
                values[gap] = values[slot]
                gap = slot
                distance = 0
            }
        }
    }

    override fun ramBytesUsed(): Long =
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + 32L + keys.size * 4L + values.size * 8L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IntDoubleHashMap || other.size() != size()) return false
        for (c in this) if (!other.containsKey(c.key) || other.get(c.key).toBits() != c.value.toBits()) return false
        return true
    }

    override fun hashCode(): Int {
        var h = if (hasEmptyKey) BitMixer.mixPhi(values[mask + 1]) else 0
        for (i in 0..mask) if (keys[i] != 0) h += BitMixer.mixPhi(keys[i]) xor BitMixer.mixPhi(values[i])
        return h
    }

    override fun iterator(): Iterator<IntDoubleCursor> = object : AbstractIterator<IntDoubleCursor>() {
        private val cursor = IntDoubleCursor()
        private var pos = -1
        override fun fetch(): IntDoubleCursor {
            val max = mask + 1
            if (pos == -1) {
                pos = 0
                if (hasEmptyKey) {
                    cursor.index = max
                    cursor.key = 0
                    cursor.value = values[max]
                    return cursor
                }
            }
            while (pos < max) {
                val k = keys[pos]
                if (k != 0) {
                    cursor.index = pos
                    cursor.key = k
                    cursor.value = values[pos++]
                    return cursor
                }
                pos++
            }
            return done()
        }
    }

    public companion object {
        public fun from(keys: IntArray, values: DoubleArray): IntDoubleHashMap {
            require(keys.size == values.size)
            return IntDoubleHashMap(keys.size).apply { for (i in keys.indices) put(keys[i], values[i]) }
        }
    }
}

/**
 * Open-addressing primitive `Int -> VType` map, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.IntObjectHashMap`.
 */
@Suppress("UNCHECKED_CAST")
public open class IntObjectHashMap<VType> : Iterable<IntObjectHashMap.IntObjectCursor<VType>>, Accountable {
    public class IntObjectCursor<VType> {
        public var index: Int = 0
        public var key: Int = 0
        public var value: VType? = null
        override fun toString(): String = "[cursor, index: $index, key: $key, value: $value]"
    }

    public var keys: IntArray = IntArray(0)
    public var values: Array<Any?> = emptyArray()
    protected var assigned: Int = 0
    protected var mask: Int = 0
    protected var resizeAt: Int = 0
    protected var hasEmptyKey: Boolean = false
    protected var loadFactor: Double = HppcHashContainers.DEFAULT_LOAD_FACTOR

    public constructor() : this(HppcHashContainers.DEFAULT_EXPECTED_ELEMENTS)
    public constructor(expectedElements: Int) : this(expectedElements, HppcHashContainers.DEFAULT_LOAD_FACTOR)
    public constructor(expectedElements: Int, loadFactor: Double) {
        this.loadFactor = HppcHashContainers.checkLoadFactor(loadFactor)
        allocateBuffers(HppcHashContainers.minBufferSize(expectedElements, this.loadFactor))
    }

    public constructor(map: IntObjectHashMap<VType>) {
        keys = map.keys.copyOf()
        values = map.values.copyOf()
        assigned = map.assigned
        mask = map.mask
        resizeAt = map.resizeAt
        hasEmptyKey = map.hasEmptyKey
        loadFactor = map.loadFactor
    }

    public fun put(key: Int, value: VType): VType? {
        val emptySlot = mask + 1
        if (key == 0) {
            val prev = if (hasEmptyKey) values[emptySlot] as VType? else null
            hasEmptyKey = true
            values[emptySlot] = value
            return prev
        }
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0) {
            if (existing == key) {
                val prev = values[slot] as VType?
                values[slot] = value
                return prev
            }
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        if (assigned == resizeAt) allocateThenInsertThenRehash(slot, key, value)
        else {
            keys[slot] = key
            values[slot] = value
        }
        assigned++
        return null
    }

    public fun putIfAbsent(key: Int, value: VType): Boolean {
        val idx = indexOf(key)
        if (!indexExists(idx)) {
            indexInsert(idx, key, value)
            return true
        }
        return false
    }

    public fun get(key: Int): VType? = getOrDefault(key, null)

    public fun getOrDefault(key: Int, defaultValue: VType?): VType? {
        val idx = indexOf(key)
        return if (idx >= 0) values[idx] as VType? else defaultValue
    }

    public fun containsKey(key: Int): Boolean = indexOf(key) >= 0

    public fun indexOf(key: Int): Int {
        val emptySlot = mask + 1
        if (key == 0) return if (hasEmptyKey) emptySlot else -1 - emptySlot
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0) {
            if (existing == key) return slot
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        return -1 - slot
    }

    public fun indexExists(index: Int): Boolean = index >= 0
    public fun indexGet(index: Int): VType? = values[index] as VType?

    public fun indexReplace(index: Int, newValue: VType): VType? {
        val prev = values[index] as VType?
        values[index] = newValue
        return prev
    }

    public fun indexInsert(index: Int, key: Int, value: VType) {
        val slot = -1 - index
        if (key == 0) {
            hasEmptyKey = true
            values[mask + 1] = value
            return
        }
        if (assigned == resizeAt) allocateThenInsertThenRehash(slot, key, value)
        else {
            keys[slot] = key
            values[slot] = value
        }
        assigned++
    }

    public fun indexRemove(index: Int): VType? {
        val prev = values[index] as VType?
        if (index == mask + 1) {
            hasEmptyKey = false
            values[index] = null
        } else {
            shiftConflictingKeys(index)
            assigned--
        }
        return prev
    }

    public fun remove(key: Int): VType? {
        val idx = indexOf(key)
        return if (idx >= 0) indexRemove(idx) else null
    }

    public fun clear() {
        assigned = 0
        hasEmptyKey = false
        keys.fill(0)
        values.fill(null)
    }

    public fun release() {
        assigned = 0
        hasEmptyKey = false
        allocateBuffers(HppcHashContainers.minBufferSize(0, loadFactor))
    }

    public fun size(): Int = assigned + if (hasEmptyKey) 1 else 0
    public fun isEmpty(): Boolean = size() == 0

    public fun keys(): Iterable<IntCursor> = Iterable {
        object : AbstractIterator<IntCursor>() {
            private val cursor = IntCursor()
            private val it = this@IntObjectHashMap.iterator()
            override fun fetch(): IntCursor {
                if (!it.hasNext()) return done()
                val c = it.next()
                cursor.index = c.index
                cursor.value = c.key
                return cursor
            }
        }
    }

    public fun values(): Iterable<ObjectCursor<VType>> = Iterable {
        object : AbstractIterator<ObjectCursor<VType>>() {
            private val cursor = ObjectCursor<VType>()
            private val it = this@IntObjectHashMap.iterator()
            override fun fetch(): ObjectCursor<VType> {
                if (!it.hasNext()) return done()
                val c = it.next()
                cursor.index = c.index
                cursor.value = c.value
                return cursor
            }
        }
    }

    public open fun clone(): IntObjectHashMap<VType> = IntObjectHashMap(this)

    private fun allocateBuffers(arraySize: Int) {
        keys = IntArray(arraySize + 1)
        values = arrayOfNulls(arraySize + 1)
        resizeAt = HppcHashContainers.expandAtCount(arraySize, loadFactor)
        mask = arraySize - 1
    }

    private fun allocateThenInsertThenRehash(slot: Int, key: Int, value: VType) {
        val oldK = keys
        val oldV = values
        allocateBuffers(HppcHashContainers.nextBufferSize(oldK.size - 1, size(), loadFactor))
        oldK[slot] = key
        oldV[slot] = value
        if (hasEmptyKey) values[mask + 1] = oldV[oldV.size - 1]
        for (i in 0 until oldK.size - 1) {
            val k = oldK[i]
            if (k == 0) continue
            var s = BitMixer.mixPhi(k) and mask
            while (keys[s] != 0) s = (s + 1) and mask
            keys[s] = k
            values[s] = oldV[i]
        }
    }

    private fun shiftConflictingKeys(gapSlot: Int) {
        var gap = gapSlot
        var distance = 0
        while (true) {
            distance++
            val slot = (gap + distance) and mask
            val existing = keys[slot]
            if (existing == 0) {
                keys[gap] = 0
                values[gap] = null
                return
            }
            val idealDist = (slot - (BitMixer.mixPhi(existing) and mask)) and mask
            if (idealDist >= distance) {
                keys[gap] = existing
                values[gap] = values[slot]
                gap = slot
                distance = 0
            }
        }
    }

    override fun ramBytesUsed(): Long =
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + 32L + keys.size * 4L + values.size * 8L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IntObjectHashMap<*> || other.size() != size()) return false
        for (c in this) if (!other.containsKey(c.key) || other.get(c.key) != c.value) return false
        return true
    }

    override fun hashCode(): Int {
        var h = if (hasEmptyKey) BitMixer.mixPhi(values[mask + 1]) else 0
        for (i in 0..mask) if (keys[i] != 0) h += BitMixer.mixPhi(keys[i]) xor BitMixer.mixPhi(values[i])
        return h
    }

    override fun iterator(): Iterator<IntObjectCursor<VType>> = object : AbstractIterator<IntObjectCursor<VType>>() {
        private val cursor = IntObjectCursor<VType>()
        private var pos = -1
        override fun fetch(): IntObjectCursor<VType> {
            val max = mask + 1
            if (pos == -1) {
                pos = 0
                if (hasEmptyKey) {
                    cursor.index = max
                    cursor.key = 0
                    cursor.value = values[max] as VType?
                    return cursor
                }
            }
            while (pos < max) {
                val k = keys[pos]
                if (k != 0) {
                    cursor.index = pos
                    cursor.key = k
                    cursor.value = values[pos++] as VType?
                    return cursor
                }
                pos++
            }
            return done()
        }
    }

    public companion object {
        public fun <VType> from(keys: IntArray, values: Array<VType>): IntObjectHashMap<VType> {
            require(keys.size == values.size)
            return IntObjectHashMap<VType>(keys.size).apply { for (i in keys.indices) put(keys[i], values[i]) }
        }
    }
}
