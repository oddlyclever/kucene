package com.oddlyclever.kucene.store.hppc

import com.oddlyclever.kucene.store.Accountable
import com.oddlyclever.kucene.store.RamUsageEstimator

/**
 * Open-addressing primitive `Long -> Int` map, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.LongIntHashMap`.
 */
public open class LongIntHashMap : Iterable<LongIntHashMap.LongIntCursor>, Accountable {
    public class LongIntCursor {
        public var index: Int = 0
        public var key: Long = 0L
        public var value: Int = 0
        override fun toString(): String = "[cursor, index: $index, key: $key, value: $value]"
    }

    public var keys: LongArray = LongArray(0)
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

    public constructor(map: LongIntHashMap) {
        keys = map.keys.copyOf()
        values = map.values.copyOf()
        assigned = map.assigned
        mask = map.mask
        resizeAt = map.resizeAt
        hasEmptyKey = map.hasEmptyKey
        loadFactor = map.loadFactor
    }

    public fun put(key: Long, value: Int): Int {
        val emptySlot = mask + 1
        if (key == 0L) {
            val prev = if (hasEmptyKey) values[emptySlot] else 0
            hasEmptyKey = true
            values[emptySlot] = value
            return prev
        }
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0L) {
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
        return 0
    }

    public fun putIfAbsent(key: Long, value: Int): Boolean {
        val idx = indexOf(key)
        if (!indexExists(idx)) {
            indexInsert(idx, key, value)
            return true
        }
        return false
    }

    public fun putOrAdd(key: Long, putValue: Int, incrementValue: Int): Int {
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

    public fun addTo(key: Long, additionValue: Int): Int = putOrAdd(key, additionValue, additionValue)
    public fun get(key: Long): Int = getOrDefault(key, 0)
    public fun getOrDefault(key: Long, defaultValue: Int): Int {
        val idx = indexOf(key)
        return if (idx >= 0) values[idx] else defaultValue
    }

    public fun containsKey(key: Long): Boolean = indexOf(key) >= 0

    public fun indexOf(key: Long): Int {
        val emptySlot = mask + 1
        if (key == 0L) return if (hasEmptyKey) emptySlot else -1 - emptySlot
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0L) {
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

    public fun indexInsert(index: Int, key: Long, value: Int) {
        val slot = -1 - index
        if (key == 0L) {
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

    public fun remove(key: Long): Int {
        val idx = indexOf(key)
        return if (idx >= 0) indexRemove(idx) else 0
    }

    public fun clear() {
        assigned = 0
        hasEmptyKey = false
        keys.fill(0L)
    }

    public fun release() {
        assigned = 0
        hasEmptyKey = false
        allocateBuffers(HppcHashContainers.minBufferSize(0, loadFactor))
    }

    public fun size(): Int = assigned + if (hasEmptyKey) 1 else 0
    public fun isEmpty(): Boolean = size() == 0

    public fun keys(): Iterable<LongCursor> = Iterable {
        object : AbstractIterator<LongCursor>() {
            private val cursor = LongCursor()
            private val it = this@LongIntHashMap.iterator()
            override fun fetch(): LongCursor {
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
            private val it = this@LongIntHashMap.iterator()
            override fun fetch(): IntCursor {
                if (!it.hasNext()) return done()
                val c = it.next()
                cursor.index = c.index
                cursor.value = c.value
                return cursor
            }
        }
    }

    public open fun clone(): LongIntHashMap = LongIntHashMap(this)

    private fun allocateBuffers(arraySize: Int) {
        keys = LongArray(arraySize + 1)
        values = IntArray(arraySize + 1)
        resizeAt = HppcHashContainers.expandAtCount(arraySize, loadFactor)
        mask = arraySize - 1
    }

    private fun allocateThenInsertThenRehash(slot: Int, key: Long, value: Int) {
        val oldK = keys
        val oldV = values
        allocateBuffers(HppcHashContainers.nextBufferSize(oldK.size - 1, size(), loadFactor))
        oldK[slot] = key
        oldV[slot] = value
        if (hasEmptyKey) values[mask + 1] = oldV[oldV.size - 1]
        for (i in 0 until oldK.size - 1) {
            val k = oldK[i]
            if (k == 0L) continue
            var s = BitMixer.mixPhi(k) and mask
            while (keys[s] != 0L) s = (s + 1) and mask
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
            if (existing == 0L) {
                keys[gap] = 0L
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
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + 32L + keys.size * 8L + values.size * 4L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LongIntHashMap || other.size() != size()) return false
        for (c in this) if (!other.containsKey(c.key) || other.get(c.key) != c.value) return false
        return true
    }

    override fun hashCode(): Int {
        var h = if (hasEmptyKey) BitMixer.mixPhi(values[mask + 1]) else 0
        for (i in 0..mask) if (keys[i] != 0L) h += BitMixer.mixPhi(keys[i]) xor BitMixer.mixPhi(values[i])
        return h
    }

    override fun iterator(): Iterator<LongIntCursor> = object : AbstractIterator<LongIntCursor>() {
        private val cursor = LongIntCursor()
        private var pos = -1
        override fun fetch(): LongIntCursor {
            val max = mask + 1
            if (pos == -1) {
                pos = 0
                if (hasEmptyKey) {
                    cursor.index = max
                    cursor.key = 0L
                    cursor.value = values[max]
                    return cursor
                }
            }
            while (pos < max) {
                val k = keys[pos]
                if (k != 0L) {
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
        public fun from(keys: LongArray, values: IntArray): LongIntHashMap {
            require(keys.size == values.size)
            return LongIntHashMap(keys.size).apply { for (i in keys.indices) put(keys[i], values[i]) }
        }
    }
}

/**
 * Open-addressing primitive `Long -> Float` map, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.LongFloatHashMap`.
 */
public open class LongFloatHashMap : Iterable<LongFloatHashMap.LongFloatCursor>, Accountable {
    public class LongFloatCursor {
        public var index: Int = 0
        public var key: Long = 0L
        public var value: Float = 0f
        override fun toString(): String = "[cursor, index: $index, key: $key, value: $value]"
    }

    public var keys: LongArray = LongArray(0)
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

    public constructor(map: LongFloatHashMap) {
        keys = map.keys.copyOf()
        values = map.values.copyOf()
        assigned = map.assigned
        mask = map.mask
        resizeAt = map.resizeAt
        hasEmptyKey = map.hasEmptyKey
        loadFactor = map.loadFactor
    }

    public fun put(key: Long, value: Float): Float {
        val emptySlot = mask + 1
        if (key == 0L) {
            val prev = if (hasEmptyKey) values[emptySlot] else 0f
            hasEmptyKey = true
            values[emptySlot] = value
            return prev
        }
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0L) {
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

    public fun putIfAbsent(key: Long, value: Float): Boolean {
        val idx = indexOf(key)
        if (!indexExists(idx)) {
            indexInsert(idx, key, value)
            return true
        }
        return false
    }

    public fun putOrAdd(key: Long, putValue: Float, incrementValue: Float): Float {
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

    public fun addTo(key: Long, additionValue: Float): Float = putOrAdd(key, additionValue, additionValue)
    public fun get(key: Long): Float = getOrDefault(key, 0f)
    public fun getOrDefault(key: Long, defaultValue: Float): Float {
        val idx = indexOf(key)
        return if (idx >= 0) values[idx] else defaultValue
    }

    public fun containsKey(key: Long): Boolean = indexOf(key) >= 0

    public fun indexOf(key: Long): Int {
        val emptySlot = mask + 1
        if (key == 0L) return if (hasEmptyKey) emptySlot else -1 - emptySlot
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0L) {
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

    public fun indexInsert(index: Int, key: Long, value: Float) {
        val slot = -1 - index
        if (key == 0L) {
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

    public fun remove(key: Long): Float {
        val idx = indexOf(key)
        return if (idx >= 0) indexRemove(idx) else 0f
    }

    public fun clear() {
        assigned = 0
        hasEmptyKey = false
        keys.fill(0L)
    }

    public fun release() {
        assigned = 0
        hasEmptyKey = false
        allocateBuffers(HppcHashContainers.minBufferSize(0, loadFactor))
    }

    public fun size(): Int = assigned + if (hasEmptyKey) 1 else 0
    public fun isEmpty(): Boolean = size() == 0

    public fun keys(): Iterable<LongCursor> = Iterable {
        object : AbstractIterator<LongCursor>() {
            private val cursor = LongCursor()
            private val it = this@LongFloatHashMap.iterator()
            override fun fetch(): LongCursor {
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
            private val it = this@LongFloatHashMap.iterator()
            override fun fetch(): FloatCursor {
                if (!it.hasNext()) return done()
                val c = it.next()
                cursor.index = c.index
                cursor.value = c.value
                return cursor
            }
        }
    }

    public open fun clone(): LongFloatHashMap = LongFloatHashMap(this)

    private fun allocateBuffers(arraySize: Int) {
        keys = LongArray(arraySize + 1)
        values = FloatArray(arraySize + 1)
        resizeAt = HppcHashContainers.expandAtCount(arraySize, loadFactor)
        mask = arraySize - 1
    }

    private fun allocateThenInsertThenRehash(slot: Int, key: Long, value: Float) {
        val oldK = keys
        val oldV = values
        allocateBuffers(HppcHashContainers.nextBufferSize(oldK.size - 1, size(), loadFactor))
        oldK[slot] = key
        oldV[slot] = value
        if (hasEmptyKey) values[mask + 1] = oldV[oldV.size - 1]
        for (i in 0 until oldK.size - 1) {
            val k = oldK[i]
            if (k == 0L) continue
            var s = BitMixer.mixPhi(k) and mask
            while (keys[s] != 0L) s = (s + 1) and mask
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
            if (existing == 0L) {
                keys[gap] = 0L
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
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + 32L + keys.size * 8L + values.size * 4L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LongFloatHashMap || other.size() != size()) return false
        for (c in this) if (!other.containsKey(c.key) || other.get(c.key).toBits() != c.value.toBits()) return false
        return true
    }

    override fun hashCode(): Int {
        var h = if (hasEmptyKey) BitMixer.mixPhi(values[mask + 1]) else 0
        for (i in 0..mask) if (keys[i] != 0L) h += BitMixer.mixPhi(keys[i]) xor BitMixer.mixPhi(values[i])
        return h
    }

    override fun iterator(): Iterator<LongFloatCursor> = object : AbstractIterator<LongFloatCursor>() {
        private val cursor = LongFloatCursor()
        private var pos = -1
        override fun fetch(): LongFloatCursor {
            val max = mask + 1
            if (pos == -1) {
                pos = 0
                if (hasEmptyKey) {
                    cursor.index = max
                    cursor.key = 0L
                    cursor.value = values[max]
                    return cursor
                }
            }
            while (pos < max) {
                val k = keys[pos]
                if (k != 0L) {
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
        public fun from(keys: LongArray, values: FloatArray): LongFloatHashMap {
            require(keys.size == values.size)
            return LongFloatHashMap(keys.size).apply { for (i in keys.indices) put(keys[i], values[i]) }
        }
    }
}

/**
 * Open-addressing primitive `Long -> VType` map, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.LongObjectHashMap`.
 */
@Suppress("UNCHECKED_CAST")
public open class LongObjectHashMap<VType> : Iterable<LongObjectHashMap.LongObjectCursor<VType>>, Accountable {
    public class LongObjectCursor<VType> {
        public var index: Int = 0
        public var key: Long = 0L
        public var value: VType? = null
        override fun toString(): String = "[cursor, index: $index, key: $key, value: $value]"
    }

    public var keys: LongArray = LongArray(0)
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

    public constructor(map: LongObjectHashMap<VType>) {
        keys = map.keys.copyOf()
        values = map.values.copyOf()
        assigned = map.assigned
        mask = map.mask
        resizeAt = map.resizeAt
        hasEmptyKey = map.hasEmptyKey
        loadFactor = map.loadFactor
    }

    public fun put(key: Long, value: VType): VType? {
        val emptySlot = mask + 1
        if (key == 0L) {
            val prev = if (hasEmptyKey) values[emptySlot] as VType? else null
            hasEmptyKey = true
            values[emptySlot] = value
            return prev
        }
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0L) {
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

    public fun putIfAbsent(key: Long, value: VType): Boolean {
        val idx = indexOf(key)
        if (!indexExists(idx)) {
            indexInsert(idx, key, value)
            return true
        }
        return false
    }

    public fun get(key: Long): VType? = getOrDefault(key, null)
    public fun getOrDefault(key: Long, defaultValue: VType?): VType? {
        val idx = indexOf(key)
        return if (idx >= 0) values[idx] as VType? else defaultValue
    }

    public fun containsKey(key: Long): Boolean = indexOf(key) >= 0

    public fun indexOf(key: Long): Int {
        val emptySlot = mask + 1
        if (key == 0L) return if (hasEmptyKey) emptySlot else -1 - emptySlot
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != 0L) {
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

    public fun indexInsert(index: Int, key: Long, value: VType) {
        val slot = -1 - index
        if (key == 0L) {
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

    public fun remove(key: Long): VType? {
        val idx = indexOf(key)
        return if (idx >= 0) indexRemove(idx) else null
    }

    public fun clear() {
        assigned = 0
        hasEmptyKey = false
        keys.fill(0L)
        values.fill(null)
    }

    public fun release() {
        assigned = 0
        hasEmptyKey = false
        allocateBuffers(HppcHashContainers.minBufferSize(0, loadFactor))
    }

    public fun size(): Int = assigned + if (hasEmptyKey) 1 else 0
    public fun isEmpty(): Boolean = size() == 0

    public fun keys(): Iterable<LongCursor> = Iterable {
        object : AbstractIterator<LongCursor>() {
            private val cursor = LongCursor()
            private val it = this@LongObjectHashMap.iterator()
            override fun fetch(): LongCursor {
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
            private val it = this@LongObjectHashMap.iterator()
            override fun fetch(): ObjectCursor<VType> {
                if (!it.hasNext()) return done()
                val c = it.next()
                cursor.index = c.index
                cursor.value = c.value
                return cursor
            }
        }
    }

    public open fun clone(): LongObjectHashMap<VType> = LongObjectHashMap(this)

    private fun allocateBuffers(arraySize: Int) {
        keys = LongArray(arraySize + 1)
        values = arrayOfNulls(arraySize + 1)
        resizeAt = HppcHashContainers.expandAtCount(arraySize, loadFactor)
        mask = arraySize - 1
    }

    private fun allocateThenInsertThenRehash(slot: Int, key: Long, value: VType) {
        val oldK = keys
        val oldV = values
        allocateBuffers(HppcHashContainers.nextBufferSize(oldK.size - 1, size(), loadFactor))
        oldK[slot] = key
        oldV[slot] = value
        if (hasEmptyKey) values[mask + 1] = oldV[oldV.size - 1]
        for (i in 0 until oldK.size - 1) {
            val k = oldK[i]
            if (k == 0L) continue
            var s = BitMixer.mixPhi(k) and mask
            while (keys[s] != 0L) s = (s + 1) and mask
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
            if (existing == 0L) {
                keys[gap] = 0L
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
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + 32L + keys.size * 8L + values.size * 8L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LongObjectHashMap<*> || other.size() != size()) return false
        for (c in this) if (!other.containsKey(c.key) || other.get(c.key) != c.value) return false
        return true
    }

    override fun hashCode(): Int {
        var h = if (hasEmptyKey) BitMixer.mixPhi(values[mask + 1]) else 0
        for (i in 0..mask) if (keys[i] != 0L) h += BitMixer.mixPhi(keys[i]) xor BitMixer.mixPhi(values[i])
        return h
    }

    override fun iterator(): Iterator<LongObjectCursor<VType>> = object : AbstractIterator<LongObjectCursor<VType>>() {
        private val cursor = LongObjectCursor<VType>()
        private var pos = -1
        override fun fetch(): LongObjectCursor<VType> {
            val max = mask + 1
            if (pos == -1) {
                pos = 0
                if (hasEmptyKey) {
                    cursor.index = max
                    cursor.key = 0L
                    cursor.value = values[max] as VType?
                    return cursor
                }
            }
            while (pos < max) {
                val k = keys[pos]
                if (k != 0L) {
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
        public fun <VType> from(keys: LongArray, values: Array<VType>): LongObjectHashMap<VType> {
            require(keys.size == values.size)
            return LongObjectHashMap<VType>(keys.size).apply { for (i in keys.indices) put(keys[i], values[i]) }
        }
    }
}

/**
 * Open-addressing primitive `Char -> VType` map, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.CharObjectHashMap`.
 */
@Suppress("UNCHECKED_CAST")
public open class CharObjectHashMap<VType> : Iterable<CharObjectHashMap.CharObjectCursor<VType>>, Accountable {
    public class CharObjectCursor<VType> {
        public var index: Int = 0
        public var key: Char = '\u0000'
        public var value: VType? = null
        override fun toString(): String = "[cursor, index: $index, key: $key, value: $value]"
    }

    public var keys: CharArray = CharArray(0)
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

    public constructor(map: CharObjectHashMap<VType>) {
        keys = map.keys.copyOf()
        values = map.values.copyOf()
        assigned = map.assigned
        mask = map.mask
        resizeAt = map.resizeAt
        hasEmptyKey = map.hasEmptyKey
        loadFactor = map.loadFactor
    }

    public fun put(key: Char, value: VType): VType? {
        val emptySlot = mask + 1
        if (key == '\u0000') {
            val prev = if (hasEmptyKey) values[emptySlot] as VType? else null
            hasEmptyKey = true
            values[emptySlot] = value
            return prev
        }
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != '\u0000') {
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

    public fun putIfAbsent(key: Char, value: VType): Boolean {
        val idx = indexOf(key)
        if (!indexExists(idx)) {
            indexInsert(idx, key, value)
            return true
        }
        return false
    }

    public fun get(key: Char): VType? = getOrDefault(key, null)
    public fun getOrDefault(key: Char, defaultValue: VType?): VType? {
        val idx = indexOf(key)
        return if (idx >= 0) values[idx] as VType? else defaultValue
    }

    public fun containsKey(key: Char): Boolean = indexOf(key) >= 0

    public fun indexOf(key: Char): Int {
        val emptySlot = mask + 1
        if (key == '\u0000') return if (hasEmptyKey) emptySlot else -1 - emptySlot
        var slot = BitMixer.mixPhi(key) and mask
        var existing = keys[slot]
        while (existing != '\u0000') {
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

    public fun indexInsert(index: Int, key: Char, value: VType) {
        val slot = -1 - index
        if (key == '\u0000') {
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

    public fun remove(key: Char): VType? {
        val idx = indexOf(key)
        return if (idx >= 0) indexRemove(idx) else null
    }

    public fun clear() {
        assigned = 0
        hasEmptyKey = false
        keys.fill('\u0000')
        values.fill(null)
    }

    public fun release() {
        assigned = 0
        hasEmptyKey = false
        allocateBuffers(HppcHashContainers.minBufferSize(0, loadFactor))
    }

    public fun size(): Int = assigned + if (hasEmptyKey) 1 else 0
    public fun isEmpty(): Boolean = size() == 0

    public fun keys(): Iterable<CharCursor> = Iterable {
        object : AbstractIterator<CharCursor>() {
            private val cursor = CharCursor()
            private val it = this@CharObjectHashMap.iterator()
            override fun fetch(): CharCursor {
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
            private val it = this@CharObjectHashMap.iterator()
            override fun fetch(): ObjectCursor<VType> {
                if (!it.hasNext()) return done()
                val c = it.next()
                cursor.index = c.index
                cursor.value = c.value
                return cursor
            }
        }
    }

    public open fun clone(): CharObjectHashMap<VType> = CharObjectHashMap(this)

    private fun allocateBuffers(arraySize: Int) {
        keys = CharArray(arraySize + 1)
        values = arrayOfNulls(arraySize + 1)
        resizeAt = HppcHashContainers.expandAtCount(arraySize, loadFactor)
        mask = arraySize - 1
    }

    private fun allocateThenInsertThenRehash(slot: Int, key: Char, value: VType) {
        val oldK = keys
        val oldV = values
        allocateBuffers(HppcHashContainers.nextBufferSize(oldK.size - 1, size(), loadFactor))
        oldK[slot] = key
        oldV[slot] = value
        if (hasEmptyKey) values[mask + 1] = oldV[oldV.size - 1]
        for (i in 0 until oldK.size - 1) {
            val k = oldK[i]
            if (k == '\u0000') continue
            var s = BitMixer.mixPhi(k) and mask
            while (keys[s] != '\u0000') s = (s + 1) and mask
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
            if (existing == '\u0000') {
                keys[gap] = '\u0000'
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
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + 32L + keys.size * 2L + values.size * 8L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CharObjectHashMap<*> || other.size() != size()) return false
        for (c in this) if (!other.containsKey(c.key) || other.get(c.key) != c.value) return false
        return true
    }

    override fun hashCode(): Int {
        var h = if (hasEmptyKey) BitMixer.mixPhi(values[mask + 1]) else 0
        for (i in 0..mask) if (keys[i] != '\u0000') h += BitMixer.mixPhi(keys[i]) xor BitMixer.mixPhi(values[i])
        return h
    }

    override fun iterator(): Iterator<CharObjectCursor<VType>> = object : AbstractIterator<CharObjectCursor<VType>>() {
        private val cursor = CharObjectCursor<VType>()
        private var pos = -1
        override fun fetch(): CharObjectCursor<VType> {
            val max = mask + 1
            if (pos == -1) {
                pos = 0
                if (hasEmptyKey) {
                    cursor.index = max
                    cursor.key = '\u0000'
                    cursor.value = values[max] as VType?
                    return cursor
                }
            }
            while (pos < max) {
                val k = keys[pos]
                if (k != '\u0000') {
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
        public fun <VType> from(keys: CharArray, values: Array<VType>): CharObjectHashMap<VType> {
            require(keys.size == values.size)
            return CharObjectHashMap<VType>(keys.size).apply { for (i in keys.indices) put(keys[i], values[i]) }
        }
    }
}
