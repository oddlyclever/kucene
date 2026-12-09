package com.oddlyclever.kucene

/**
 * Bounded access-ordered hash map evicting the least-recently-used entry when [removeEldestEntry]
 * returns `true` (by default whenever `size > maxSize`), matching Apache Lucene's
 * `org.apache.lucene.facet.taxonomy.LRUHashMap`.
 */
public open class LRUHashMap<K, V>(
    private var maxSize: Int,
) : AbstractMutableMap<K, V>() {
    private class Node<K, V>(
        override val key: K,
        override var value: V,
    ) : MutableMap.MutableEntry<K, V> {
        var prev: Node<K, V>? = null
        var next: Node<K, V>? = null

        override fun setValue(newValue: V): V {
            val old = value
            value = newValue
            return old
        }

        override fun equals(other: Any?): Boolean =
            other is Map.Entry<*, *> && key == other.key && value == other.value

        override fun hashCode(): Int = (key?.hashCode() ?: 0) xor (value?.hashCode() ?: 0)

        override fun toString(): String = "$key=$value"
    }

    private val table: HashMap<K, Node<K, V>> = HashMap()
    private var head: Node<K, V>? = null
    private var tail: Node<K, V>? = null

    /** Returns the maximum number of entries retained before eviction. */
    public fun getMaxSize(): Int = maxSize

    /** Updates the maximum entry limit applied on subsequent insertions. */
    public fun setMaxSize(maxSize: Int) {
        this.maxSize = maxSize
    }

    /**
     * Returns `true` if the eldest entry ([eldest]) should be removed immediately after an
     * insertion. Defaults to `size > maxSize`.
     */
    protected open fun removeEldestEntry(eldest: Map.Entry<K, V>): Boolean = size > maxSize

    /**
     * Returns a shallow copy preserving entries in their current access order and [getMaxSize],
     * corresponding to Apache Lucene's `LRUHashMap.clone()`.
     */
    public open fun copy(): LRUHashMap<K, V> {
        val copy = LRUHashMap<K, V>(maxSize)
        var cur = head
        while (cur != null) {
            copy.put(cur.key, cur.value)
            cur = cur.next
        }
        return copy
    }

    override val size: Int
        get() = table.size

    override fun containsKey(key: K): Boolean = table.containsKey(key)

    override operator fun get(key: K): V? {
        val node = table[key] ?: return null
        moveToTail(node)
        return node.value
    }

    override fun put(key: K, value: V): V? {
        val existing = table[key]
        if (existing != null) {
            val old = existing.value
            existing.value = value
            moveToTail(existing)
            val eldest = head
            if (eldest != null && removeEldestEntry(eldest)) {
                remove(eldest.key)
            }
            return old
        }
        val created = Node(key, value)
        table[key] = created
        linkLast(created)
        val eldest = head
        if (eldest != null && removeEldestEntry(eldest)) {
            remove(eldest.key)
        }
        return null
    }

    override fun remove(key: K): V? {
        val node = table.remove(key) ?: return null
        unlink(node)
        return node.value
    }

    override fun clear() {
        table.clear()
        head = null
        tail = null
    }

    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> =
        object : AbstractMutableSet<MutableMap.MutableEntry<K, V>>() {
            override val size: Int
                get() = table.size

            override fun add(element: MutableMap.MutableEntry<K, V>): Boolean =
                throw UnsupportedOperationException()

            override fun clear() {
                this@LRUHashMap.clear()
            }

            override fun iterator(): MutableIterator<MutableMap.MutableEntry<K, V>> =
                object : MutableIterator<MutableMap.MutableEntry<K, V>> {
                    private var nextNode: Node<K, V>? = head
                    private var lastReturned: Node<K, V>? = null

                    override fun hasNext(): Boolean = nextNode != null

                    override fun next(): MutableMap.MutableEntry<K, V> {
                        val current = nextNode ?: throw NoSuchElementException()
                        lastReturned = current
                        nextNode = current.next
                        return current
                    }

                    override fun remove() {
                        val target = checkNotNull(lastReturned)
                        lastReturned = null
                        table.remove(target.key)
                        unlink(target)
                    }
                }
        }

    private fun linkLast(node: Node<K, V>) {
        val last = tail
        tail = node
        if (last == null) {
            head = node
        } else {
            last.next = node
            node.prev = last
        }
    }

    private fun unlink(node: Node<K, V>) {
        val p = node.prev
        val n = node.next
        if (p == null) {
            head = n
        } else {
            p.next = n
            node.prev = null
        }
        if (n == null) {
            tail = p
        } else {
            n.prev = p
            node.next = null
        }
    }

    private fun moveToTail(node: Node<K, V>) {
        if (tail === node) return
        unlink(node)
        linkLast(node)
    }
}

/**
 * Cache mapping [FacetLabel] category paths to taxonomy ordinals during indexing, matching Apache
 * Lucene's `org.apache.lucene.facet.taxonomy.writercache.TaxonomyWriterCache`.
 */
public interface TaxonomyWriterCache : AutoCloseable {
    /** Releases resources held by this cache. */
    override fun close()

    /** Returns the cached ordinal for [categoryPath], or `-1` on a cache miss. */
    public fun get(categoryPath: FacetLabel): Int

    /**
     * Inserts `(categoryPath, ordinal)` into this cache. Returns `true` if adding the entry filled
     * the cache beyond capacity and triggered/indicated a capacity eviction.
     */
    public fun put(categoryPath: FacetLabel, ordinal: Int): Boolean

    /** Returns `true` if the cache currently holds [size] == maximum capacity entries. */
    public fun isFull(): Boolean

    /** Clears all cached entries. */
    public fun clear()

    /** Returns the number of entries currently stored in this cache. */
    public fun size(): Int
}

/**
 * Access-ordered [FacetLabel]-to-ordinal LRU cache storing full labels as map keys, matching Apache
 * Lucene's `org.apache.lucene.facet.taxonomy.writercache.NameIntCacheLRU`.
 */
public open class NameIntCacheLRU(
    private val maxCacheSize: Int,
) {
    /** Number of cache lookups resulting in a miss. */
    public var nMisses: Long = 0L

    /** Number of cache lookups resulting in a hit. */
    public var nHits: Long = 0L

    private val cache: MutableMap<Any, Int> =
        if (maxCacheSize < Int.MAX_VALUE) LRUHashMap(Int.MAX_VALUE) else HashMap()

    /** Returns the configured maximum number of entries before eviction. */
    public fun getMaxSize(): Int = maxCacheSize

    /** Returns the number of entries currently in the cache. */
    public fun getSize(): Int = cache.size

    /** Looks up [name] in the cache, updating [nHits]/[nMisses], returning `null` if absent. */
    public fun get(name: FacetLabel): Int? {
        val res = cache[key(name)]
        if (res == null) {
            nMisses++
        } else {
            nHits++
        }
        return res
    }

    internal open fun key(name: FacetLabel): Any = name

    internal open fun key(name: FacetLabel, prefixLen: Int): Any = name.subpath(prefixLen)

    /** Inserts `(name, value)` and returns `true` iff size now exceeds [getMaxSize]. */
    public fun put(name: FacetLabel, value: Int): Boolean {
        cache[key(name)] = value
        return isCacheFull()
    }

    /** Inserts `(name.subpath(prefixLen), value)` and returns `true` iff cache overflowed. */
    public fun put(name: FacetLabel, prefixLen: Int, value: Int): Boolean {
        cache[key(name, prefixLen)] = value
        return isCacheFull()
    }

    private fun isCacheFull(): Boolean = cache.size > maxCacheSize

    /** Clears all cached entries. */
    public fun clear() {
        cache.clear()
    }

    /** Returns a diagnostic hit/miss summary string. */
    public fun stats(): String = "#miss=$nMisses #hit=$nHits"

    /**
     * Evicts the oldest third of entries when size exceeds [getMaxSize], returning `true` if any
     * entries were removed.
     */
    public fun makeRoomLRU(): Boolean {
        if (!isCacheFull()) return false
        val n = cache.size - ((2L * maxCacheSize) / 3L).toInt()
        if (n <= 0) return false
        val it = cache.keys.iterator()
        var i = 0
        while (i < n && it.hasNext()) {
            it.next()
            it.remove()
            i++
        }
        return true
    }
}

/**
 * [NameIntCacheLRU] variant keying entries by 64-bit [FacetLabel.longHashCode] to reduce memory
 * overhead when hash collisions can be ruled out, matching Apache Lucene's
 * `org.apache.lucene.facet.taxonomy.writercache.NameHashIntCacheLRU`.
 */
public open class NameHashIntCacheLRU(
    maxCacheSize: Int,
) : NameIntCacheLRU(maxCacheSize) {
    override fun key(name: FacetLabel): Any = name.longHashCode()

    override fun key(name: FacetLabel, prefixLen: Int): Any = name.subpath(prefixLen).longHashCode()
}

/**
 * Bounded LRU [TaxonomyWriterCache] evicting one-third of oldest entries upon overflow, matching
 * Apache Lucene's `org.apache.lucene.facet.taxonomy.writercache.LruTaxonomyWriterCache`.
 */
public open class LruTaxonomyWriterCache(
    cacheSize: Int,
    lruType: LRUType = LRUType.LRU_STRING,
) : TaxonomyWriterCache {
    /** Key representation strategy used by [LruTaxonomyWriterCache]. */
    public enum class LRUType {
        /** Key by 64-bit `FacetLabel.longHashCode()` for lower memory usage. */
        LRU_HASHED,

        /** Key by full `FacetLabel` objects to avoid hash collision risk. */
        LRU_STRING,
    }

    private var cache: NameIntCacheLRU? = when (lruType) {
        LRUType.LRU_HASHED -> NameHashIntCacheLRU(cacheSize)
        LRUType.LRU_STRING -> NameIntCacheLRU(cacheSize)
    }

    override fun isFull(): Boolean {
        val c = checkNotNull(cache) { "Cache already closed" }
        return c.getSize() == c.getMaxSize()
    }

    override fun clear() {
        checkNotNull(cache) { "Cache already closed" }.clear()
    }

    override fun close() {
        cache?.clear()
        cache = null
    }

    override fun size(): Int = checkNotNull(cache) { "Cache already closed" }.getSize()

    override fun get(categoryPath: FacetLabel): Int =
        checkNotNull(cache) { "Cache already closed" }.get(categoryPath) ?: -1

    override fun put(categoryPath: FacetLabel, ordinal: Int): Boolean {
        val c = checkNotNull(cache) { "Cache already closed" }
        val ret = c.put(categoryPath, ordinal)
        if (ret) {
            c.makeRoomLRU()
        }
        return ret
    }
}

/**
 * Segmented growable character buffer avoiding single giant `CharArray` reallocations, matching
 * Apache Lucene's `org.apache.lucene.facet.taxonomy.writercache.CharBlockArray`.
 */
public open class CharBlockArray(
    private val blockSize: Int = DEFAULT_BLOCK_SIZE,
) : Appendable, CharSequence {
    private class Block(size: Int) {
        val chars: CharArray = CharArray(size)
        var length: Int = 0
    }

    private val blocks: ArrayList<Block> = ArrayList()
    private var current: Block
    private var totalLength: Int = 0

    init {
        require(blockSize > 0) { "blockSize must be positive: $blockSize" }
        current = addBlock()
    }

    private fun addBlock(): Block {
        if (blockSize.toLong() * (blocks.size + 1L) > Int.MAX_VALUE.toLong()) {
            throw IllegalStateException("cannot store more than 2 GB in CharBlockArray")
        }
        val b = Block(blockSize)
        blocks.add(b)
        return b
    }

    private fun blockIndex(index: Int): Int = index / blockSize

    private fun indexInBlock(index: Int): Int = index % blockSize

    override val length: Int
        get() = totalLength

    override fun get(index: Int): Char {
        if (index < 0 || index >= totalLength) {
            throw IndexOutOfBoundsException("index=$index length=$totalLength")
        }
        val b = blocks[blockIndex(index)]
        return b.chars[indexInBlock(index)]
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
        if (startIndex < 0 || endIndex < startIndex || endIndex > totalLength) {
            throw IndexOutOfBoundsException("subSequence($startIndex, $endIndex) for length $totalLength")
        }
        var remaining = endIndex - startIndex
        val sb = StringBuilder(remaining)
        var blockIdx = blockIndex(startIndex)
        var offsetInBlock = indexInBlock(startIndex)
        while (remaining > 0) {
            val b = blocks[blockIdx++]
            val toCopy = minOf(remaining, b.length - offsetInBlock)
            sb.appendRange(b.chars, offsetInBlock, offsetInBlock + toCopy)
            remaining -= toCopy
            offsetInBlock = 0
        }
        return sb.toString()
    }

    override fun append(value: Char): CharBlockArray {
        if (current.length == blockSize) {
            current = addBlock()
        }
        current.chars[current.length++] = value
        totalLength++
        return this
    }

    override fun append(value: CharSequence?): CharBlockArray {
        if (value == null) return this
        return append(value, 0, value.length)
    }

    override fun append(value: CharSequence?, startIndex: Int, endIndex: Int): CharBlockArray {
        val seq = value ?: return this
        var start = startIndex
        var remain = endIndex - start
        while (remain > 0) {
            if (current.length == blockSize) {
                current = addBlock()
            }
            var toCopy = remain
            val spaceLeft = blockSize - current.length
            if (toCopy > spaceLeft) {
                toCopy = spaceLeft
            }
            for (i in 0 until toCopy) {
                current.chars[current.length++] = seq[start++]
            }
            totalLength += toCopy
            remain -= toCopy
        }
        return this
    }

    /** Appends [len] characters from `chars[start until start + len)`. */
    public fun append(chars: CharArray, start: Int, len: Int): CharBlockArray {
        var srcPos = start
        var remain = len
        while (remain > 0) {
            if (current.length == blockSize) {
                current = addBlock()
            }
            val toCopy = minOf(remain, blockSize - current.length)
            chars.copyInto(
                current.chars,
                destinationOffset = current.length,
                startIndex = srcPos,
                endIndex = srcPos + toCopy,
            )
            current.length += toCopy
            totalLength += toCopy
            srcPos += toCopy
            remain -= toCopy
        }
        return this
    }

    /** Appends all characters of string [s]. */
    public fun append(s: String): CharBlockArray = append(s as CharSequence)

    override fun toString(): String = subSequence(0, totalLength).toString()

    private companion object {
        private const val DEFAULT_BLOCK_SIZE: Int = 32 * 1024
    }
}

/**
 * Abstract ordinal allocation table mapping [FacetLabel]s to integer ordinals, matching Apache
 * Lucene's `org.apache.lucene.facet.taxonomy.writercache.LabelToOrdinal`.
 */
public abstract class LabelToOrdinal {
    /** Monotonically incremented ordinal counter. */
    protected var counter: Int = 0

    /** Returns the current highest allocated ordinal bound (`counter`). */
    public fun getMaxOrdinal(): Int = counter

    /** Allocates and returns the next ordinal (`counter++`). */
    public fun getNextOrdinal(): Int = counter++

    /** Associates [label] with [ordinal]. */
    public abstract fun addLabel(label: FacetLabel, ordinal: Int)

    /** Returns the ordinal for [label], or [INVALID_ORDINAL] if absent. */
    public abstract fun getOrdinal(label: FacetLabel): Int

    public companion object {
        /** Sentinel ordinal returned when a label has not been registered (`-2`). */
        public const val INVALID_ORDINAL: Int = -2
    }
}
