package com.oddlyclever.kucene.store.hppc

import com.oddlyclever.kucene.store.Accountable
import com.oddlyclever.kucene.store.RamUsageEstimator

/**
 * Open-addressing hash set storing primitive `Int` keys, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.IntHashSet`.
 */
public open class IntHashSet : Iterable<IntCursor>, Accountable {
    /** Backing hash slot keys (`0` indicates empty slot unless [hasEmptyKey] is set). */
    public var keys: IntArray = IntArray(0)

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

    public constructor(set: IntHashSet) {
        keys = set.keys.copyOf()
        assigned = set.assigned
        mask = set.mask
        resizeAt = set.resizeAt
        hasEmptyKey = set.hasEmptyKey
        loadFactor = set.loadFactor
    }

    /** Inserts [key], returning `true` if it was not already present. */
    public fun add(key: Int): Boolean {
        if (key == 0) {
            val added = !hasEmptyKey
            hasEmptyKey = true
            return added
        }
        var slot = hashKey(key) and mask
        var existing = keys[slot]
        while (existing != 0) {
            if (existing == key) return false
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        if (assigned == resizeAt) {
            allocateThenInsertThenRehash(slot, key)
        } else {
            keys[slot] = key
        }
        assigned++
        return true
    }

    /** Inserts all [elements], returning number newly added. */
    public fun addAll(vararg elements: Int): Int {
        var added = 0
        for (e in elements) {
            if (add(e)) added++
        }
        return added
    }

    /** Inserts all keys from [set], returning number newly added. */
    public fun addAll(set: IntHashSet): Int {
        var added = 0
        for (c in set) {
            if (add(c.value)) added++
        }
        return added
    }

    /** Returns `true` if [key] is present. */
    public fun contains(key: Int): Boolean {
        if (key == 0) return hasEmptyKey
        var slot = hashKey(key) and mask
        var existing = keys[slot]
        while (existing != 0) {
            if (existing == key) return true
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        return false
    }

    /** Removes [key], returning `true` if it was present. */
    public fun remove(key: Int): Boolean {
        if (key == 0) {
            val had = hasEmptyKey
            hasEmptyKey = false
            return had
        }
        var slot = hashKey(key) and mask
        var existing = keys[slot]
        while (existing != 0) {
            if (existing == key) {
                shiftConflictingKeys(slot)
                assigned--
                return true
            }
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        return false
    }

    /** Removes all keys present in [set], returning count removed. */
    public fun removeAll(set: IntHashSet): Int {
        var removed = 0
        for (c in set) {
            if (remove(c.value)) removed++
        }
        return removed
    }

    /** Clears all entries while retaining capacity. */
    public fun clear() {
        assigned = 0
        hasEmptyKey = false
        keys.fill(0)
    }

    /** Clears and shrinks backing buffers to minimal capacity. */
    public fun release() {
        assigned = 0
        hasEmptyKey = false
        allocateBuffers(HppcHashContainers.minBufferSize(0, loadFactor))
    }

    /** Returns `true` if the set is empty. */
    public fun isEmpty(): Boolean = size() == 0

    /** Ensures backing capacity for [expectedElements]. */
    public fun ensureCapacity(expectedElements: Int) {
        if (expectedElements > resizeAt) {
            val old = keys
            allocateBuffers(HppcHashContainers.minBufferSize(expectedElements, loadFactor))
            if (assigned > 0) rehash(old)
        }
    }

    /** Returns total distinct keys held. */
    public fun size(): Int = assigned + if (hasEmptyKey) 1 else 0

    /** Copies all keys into a fresh `IntArray`. */
    public fun toArray(): IntArray {
        val out = IntArray(size())
        var idx = 0
        if (hasEmptyKey) out[idx++] = 0
        for (k in keys) {
            if (k != 0) out[idx++] = k
        }
        return out
    }

    /** Returns an independent clone of this set. */
    public open fun clone(): IntHashSet = IntHashSet(this)

    protected fun hashKey(key: Int): Int = BitMixer.mixPhi(key)

    private fun allocateBuffers(arraySize: Int) {
        keys = IntArray(arraySize)
        resizeAt = HppcHashContainers.expandAtCount(arraySize, loadFactor)
        mask = arraySize - 1
    }

    private fun allocateThenInsertThenRehash(slot: Int, pendingKey: Int) {
        val oldKeys = keys
        allocateBuffers(HppcHashContainers.nextBufferSize(oldKeys.size, size(), loadFactor))
        oldKeys[slot] = pendingKey
        rehash(oldKeys)
    }

    private fun rehash(oldKeys: IntArray) {
        for (k in oldKeys) {
            if (k == 0) continue
            var slot = hashKey(k) and mask
            while (keys[slot] != 0) {
                slot = (slot + 1) and mask
            }
            keys[slot] = k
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
                return
            }
            val idealDist = (slot - (hashKey(existing) and mask)) and mask
            if (idealDist >= distance) {
                keys[gap] = existing
                gap = slot
                distance = 0
            }
        }
    }

    override fun ramBytesUsed(): Long = RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + 16L + keys.size * 4L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IntHashSet || other.size() != size()) return false
        for (c in this) {
            if (!other.contains(c.value)) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var h = if (hasEmptyKey) BitMixer.mixPhi(0) else 0
        for (k in keys) {
            if (k != 0) h += BitMixer.mixPhi(k)
        }
        return h
    }

    override fun iterator(): Iterator<IntCursor> = object : AbstractIterator<IntCursor>() {
        private val cursor = IntCursor()
        private var pos = -1
        override fun fetch(): IntCursor {
            if (pos == -1) {
                pos = 0
                if (hasEmptyKey) {
                    cursor.index = keys.size
                    cursor.value = 0
                    return cursor
                }
            }
            while (pos < keys.size) {
                val k = keys[pos]
                if (k != 0) {
                    cursor.index = pos++
                    cursor.value = k
                    return cursor
                }
                pos++
            }
            return done()
        }
    }

    public companion object {
        /** Creates an [IntHashSet] containing [elements]. */
        public fun from(vararg elements: Int): IntHashSet =
            IntHashSet(elements.size).apply { addAll(*elements) }
    }
}

/**
 * Open-addressing hash set storing primitive `Long` keys, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.LongHashSet`.
 */
public open class LongHashSet : Iterable<LongCursor>, Accountable {
    /** Backing hash slot keys (`0L` denotes empty slot unless [hasEmptyKey]). */
    public var keys: LongArray = LongArray(0)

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

    public constructor(set: LongHashSet) {
        keys = set.keys.copyOf()
        assigned = set.assigned
        mask = set.mask
        resizeAt = set.resizeAt
        hasEmptyKey = set.hasEmptyKey
        loadFactor = set.loadFactor
    }

    /** Inserts [key], returning `true` if newly added. */
    public fun add(key: Long): Boolean {
        if (key == 0L) {
            val added = !hasEmptyKey
            hasEmptyKey = true
            return added
        }
        var slot = hashKey(key) and mask
        var existing = keys[slot]
        while (existing != 0L) {
            if (existing == key) return false
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        if (assigned == resizeAt) {
            val old = keys
            allocateBuffers(HppcHashContainers.nextBufferSize(old.size, size(), loadFactor))
            old[slot] = key
            rehash(old)
        } else {
            keys[slot] = key
        }
        assigned++
        return true
    }

    /** Inserts all [elements], returning count newly added. */
    public fun addAll(vararg elements: Long): Int {
        var added = 0
        for (e in elements) if (add(e)) added++
        return added
    }

    /** Returns `true` if [key] is present. */
    public fun contains(key: Long): Boolean {
        if (key == 0L) return hasEmptyKey
        var slot = hashKey(key) and mask
        var existing = keys[slot]
        while (existing != 0L) {
            if (existing == key) return true
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        return false
    }

    /** Removes [key], returning `true` if present. */
    public fun remove(key: Long): Boolean {
        if (key == 0L) {
            val had = hasEmptyKey
            hasEmptyKey = false
            return had
        }
        var slot = hashKey(key) and mask
        var existing = keys[slot]
        while (existing != 0L) {
            if (existing == key) {
                shiftConflictingKeys(slot)
                assigned--
                return true
            }
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        return false
    }

    /** Clears entries retaining allocated capacity. */
    public fun clear() {
        assigned = 0
        hasEmptyKey = false
        keys.fill(0L)
    }

    /** Releases oversized buffers back to initial size. */
    public fun release() {
        assigned = 0
        hasEmptyKey = false
        allocateBuffers(HppcHashContainers.minBufferSize(0, loadFactor))
    }

    /** Returns `true` when empty. */
    public fun isEmpty(): Boolean = size() == 0

    /** Ensures capacity for [expectedElements]. */
    public fun ensureCapacity(expectedElements: Int) {
        if (expectedElements > resizeAt) {
            val old = keys
            allocateBuffers(HppcHashContainers.minBufferSize(expectedElements, loadFactor))
            if (assigned > 0) rehash(old)
        }
    }

    /** Returns element count. */
    public fun size(): Int = assigned + if (hasEmptyKey) 1 else 0

    /** Copies active keys to a fresh `LongArray`. */
    public fun toArray(): LongArray {
        val out = LongArray(size())
        var idx = 0
        if (hasEmptyKey) out[idx++] = 0L
        for (k in keys) if (k != 0L) out[idx++] = k
        return out
    }

    /** Returns an independent copy of this set. */
    public open fun clone(): LongHashSet = LongHashSet(this)

    protected fun hashKey(key: Long): Int = BitMixer.mixPhi(key)

    private fun allocateBuffers(arraySize: Int) {
        keys = LongArray(arraySize)
        resizeAt = HppcHashContainers.expandAtCount(arraySize, loadFactor)
        mask = arraySize - 1
    }

    private fun rehash(oldKeys: LongArray) {
        for (k in oldKeys) {
            if (k == 0L) continue
            var slot = hashKey(k) and mask
            while (keys[slot] != 0L) slot = (slot + 1) and mask
            keys[slot] = k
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
                return
            }
            val idealDist = (slot - (hashKey(existing) and mask)) and mask
            if (idealDist >= distance) {
                keys[gap] = existing
                gap = slot
                distance = 0
            }
        }
    }

    override fun ramBytesUsed(): Long = RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + 16L + keys.size * 8L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LongHashSet || other.size() != size()) return false
        for (c in this) if (!other.contains(c.value)) return false
        return true
    }

    override fun hashCode(): Int {
        var h = if (hasEmptyKey) BitMixer.mixPhi(0L) else 0
        for (k in keys) if (k != 0L) h += BitMixer.mixPhi(k)
        return h
    }

    override fun iterator(): Iterator<LongCursor> = object : AbstractIterator<LongCursor>() {
        private val cursor = LongCursor()
        private var pos = -1
        override fun fetch(): LongCursor {
            if (pos == -1) {
                pos = 0
                if (hasEmptyKey) {
                    cursor.index = keys.size
                    cursor.value = 0L
                    return cursor
                }
            }
            while (pos < keys.size) {
                val k = keys[pos]
                if (k != 0L) {
                    cursor.index = pos++
                    cursor.value = k
                    return cursor
                }
                pos++
            }
            return done()
        }
    }

    public companion object {
        /** Creates a [LongHashSet] containing [elements]. */
        public fun from(vararg elements: Long): LongHashSet =
            LongHashSet(elements.size).apply { addAll(*elements) }
    }
}

/**
 * Open-addressing hash set storing primitive `Char` keys, matching Apache Lucene's
 * `org.apache.lucene.internal.hppc.CharHashSet`.
 */
public open class CharHashSet : Iterable<CharCursor>, Accountable {
    /** Backing hash slot keys (`'\u0000'` denotes empty slot unless [hasEmptyKey]). */
    public var keys: CharArray = CharArray(0)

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

    public constructor(set: CharHashSet) {
        keys = set.keys.copyOf()
        assigned = set.assigned
        mask = set.mask
        resizeAt = set.resizeAt
        hasEmptyKey = set.hasEmptyKey
        loadFactor = set.loadFactor
    }

    /** Inserts [key], returning `true` if newly added. */
    public fun add(key: Char): Boolean {
        if (key == '\u0000') {
            val added = !hasEmptyKey
            hasEmptyKey = true
            return added
        }
        var slot = hashKey(key) and mask
        var existing = keys[slot]
        while (existing != '\u0000') {
            if (existing == key) return false
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        if (assigned == resizeAt) {
            val old = keys
            allocateBuffers(HppcHashContainers.nextBufferSize(old.size, size(), loadFactor))
            old[slot] = key
            rehash(old)
        } else {
            keys[slot] = key
        }
        assigned++
        return true
    }

    /** Inserts all [elements], returning count added. */
    public fun addAll(vararg elements: Char): Int {
        var added = 0
        for (e in elements) if (add(e)) added++
        return added
    }

    /** Returns `true` if [key] is present. */
    public fun contains(key: Char): Boolean {
        if (key == '\u0000') return hasEmptyKey
        var slot = hashKey(key) and mask
        var existing = keys[slot]
        while (existing != '\u0000') {
            if (existing == key) return true
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        return false
    }

    /** Removes [key], returning `true` if present. */
    public fun remove(key: Char): Boolean {
        if (key == '\u0000') {
            val had = hasEmptyKey
            hasEmptyKey = false
            return had
        }
        var slot = hashKey(key) and mask
        var existing = keys[slot]
        while (existing != '\u0000') {
            if (existing == key) {
                shiftConflictingKeys(slot)
                assigned--
                return true
            }
            slot = (slot + 1) and mask
            existing = keys[slot]
        }
        return false
    }

    /** Clears entries retaining capacity. */
    public fun clear() {
        assigned = 0
        hasEmptyKey = false
        keys.fill('\u0000')
    }

    /** Releases backing buffer back to initial size. */
    public fun release() {
        assigned = 0
        hasEmptyKey = false
        allocateBuffers(HppcHashContainers.minBufferSize(0, loadFactor))
    }

    /** Returns `true` when empty. */
    public fun isEmpty(): Boolean = size() == 0

    /** Returns element count. */
    public fun size(): Int = assigned + if (hasEmptyKey) 1 else 0

    /** Copies active keys to a fresh `CharArray`. */
    public fun toArray(): CharArray {
        val out = CharArray(size())
        var idx = 0
        if (hasEmptyKey) out[idx++] = '\u0000'
        for (k in keys) if (k != '\u0000') out[idx++] = k
        return out
    }

    /** Returns an independent copy of this set. */
    public open fun clone(): CharHashSet = CharHashSet(this)

    protected fun hashKey(key: Char): Int = BitMixer.mixPhi(key)

    private fun allocateBuffers(arraySize: Int) {
        keys = CharArray(arraySize)
        resizeAt = HppcHashContainers.expandAtCount(arraySize, loadFactor)
        mask = arraySize - 1
    }

    private fun rehash(oldKeys: CharArray) {
        for (k in oldKeys) {
            if (k == '\u0000') continue
            var slot = hashKey(k) and mask
            while (keys[slot] != '\u0000') slot = (slot + 1) and mask
            keys[slot] = k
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
                return
            }
            val idealDist = (slot - (hashKey(existing) and mask)) and mask
            if (idealDist >= distance) {
                keys[gap] = existing
                gap = slot
                distance = 0
            }
        }
    }

    override fun ramBytesUsed(): Long = RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() + 16L + keys.size * 2L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CharHashSet || other.size() != size()) return false
        for (c in this) if (!other.contains(c.value)) return false
        return true
    }

    override fun hashCode(): Int {
        var h = if (hasEmptyKey) BitMixer.mixPhi('\u0000') else 0
        for (k in keys) if (k != '\u0000') h += BitMixer.mixPhi(k)
        return h
    }

    override fun iterator(): Iterator<CharCursor> = object : AbstractIterator<CharCursor>() {
        private val cursor = CharCursor()
        private var pos = -1
        override fun fetch(): CharCursor {
            if (pos == -1) {
                pos = 0
                if (hasEmptyKey) {
                    cursor.index = keys.size
                    cursor.value = '\u0000'
                    return cursor
                }
            }
            while (pos < keys.size) {
                val k = keys[pos]
                if (k != '\u0000') {
                    cursor.index = pos++
                    cursor.value = k
                    return cursor
                }
                pos++
            }
            return done()
        }
    }

    public companion object {
        /** Creates a [CharHashSet] containing [elements]. */
        public fun from(vararg elements: Char): CharHashSet =
            CharHashSet(elements.size).apply { addAll(*elements) }
    }
}
