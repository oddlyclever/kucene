package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ToStringUtils

/**
 * [ByteBlockPool.Allocator] implementation that buffers up to [maxBufferedBlocks] recycled byte
 * blocks and tracks live byte allocations via [bytesUsedCounter], matching Apache Lucene 10.6's
 * `org.apache.lucene.util.RecyclingByteBlockAllocator`.
 */
public class RecyclingByteBlockAllocator(
    private val maxBufferedBlocks: Int = DEFAULT_BUFFERED_BLOCKS,
    private val bytesUsedCounter: ByteCounter = ByteCounter(),
) : ByteBlockPool.Allocator(ByteBlockPool.BYTE_BLOCK_SIZE) {
    init {
        require(maxBufferedBlocks >= 0) { "maxBufferedBlocks must be >= 0, got $maxBufferedBlocks" }
    }

    private var freeByteBlocks: Array<ByteArray?> = arrayOfNulls(maxBufferedBlocks)
    private var freeBlocksCount: Int = 0

    override fun getByteBlock(): ByteArray {
        if (freeBlocksCount == 0) {
            bytesUsedCounter.addAndGet(blockSize.toLong())
            return ByteArray(blockSize)
        }
        val b = freeByteBlocks[--freeBlocksCount]!!
        freeByteBlocks[freeBlocksCount] = null
        return b
    }

    override fun recycleByteBlocks(blocks: Array<ByteArray?>, start: Int, end: Int) {
        val numBlocks = minOf(maxBufferedBlocks - freeBlocksCount, end - start).coerceAtLeast(0)
        val size = freeBlocksCount + numBlocks
        if (size >= freeByteBlocks.size && size > 0) {
            val nextCap = maxOf(size, freeByteBlocks.size * 2)
            freeByteBlocks = freeByteBlocks.copyOf(nextCap)
        }
        val stop = start + numBlocks
        for (i in start until stop) {
            freeByteBlocks[freeBlocksCount++] = blocks[i]
            blocks[i] = null
        }
        for (i in stop until end) {
            blocks[i] = null
        }
        bytesUsedCounter.addAndGet(-((end - stop).toLong() * blockSize))
    }

    /** Returns the number of currently cached blocks available for reuse. */
    public fun numBufferedBlocks(): Int = freeBlocksCount

    /** Returns the number of bytes currently tracked as allocated by this allocator. */
    public fun bytesUsed(): Long = bytesUsedCounter.get()

    /** Returns the configured maximum number of cached blocks. */
    public fun maxBufferedBlocks(): Int = maxBufferedBlocks

    /** Removes up to [num] cached blocks from the pool and returns the number actually freed. */
    public fun freeBlocks(num: Int): Int {
        require(num >= 0) { "free blocks must be >= 0, got $num" }
        val count = minOf(num, freeBlocksCount)
        val stop = freeBlocksCount - count
        while (freeBlocksCount > stop) {
            freeByteBlocks[--freeBlocksCount] = null
        }
        bytesUsedCounter.addAndGet(-(count.toLong() * blockSize))
        return count
    }

    public companion object {
        /** Default maximum number of recycled byte blocks retained in the buffer (`64`). */
        public const val DEFAULT_BUFFERED_BLOCKS: Int = 64
    }
}

/**
 * [IntBlockPool.Allocator] implementation that buffers up to [maxBufferedBlocks] recycled `IntArray`
 * blocks and tracks live byte allocations (`blockSize * Int.SIZE_BYTES`) via [bytesUsedCounter],
 * matching Apache Lucene 10.6's `org.apache.lucene.util.RecyclingIntBlockAllocator`.
 */
public class RecyclingIntBlockAllocator(
    blockSize: Int = IntBlockPool.INT_BLOCK_SIZE,
    private val maxBufferedBlocks: Int = DEFAULT_BUFFERED_BLOCKS,
    private val bytesUsedCounter: ByteCounter = ByteCounter(),
) : IntBlockPool.Allocator(blockSize) {
    init {
        require(blockSize > 0) { "blockSize must be > 0, got $blockSize" }
        require(maxBufferedBlocks >= 0) { "maxBufferedBlocks must be >= 0, got $maxBufferedBlocks" }
    }

    private var freeIntBlocks: Array<IntArray?> = arrayOfNulls(maxBufferedBlocks)
    private var freeBlocksCount: Int = 0

    override fun getIntBlock(): IntArray {
        if (freeBlocksCount == 0) {
            bytesUsedCounter.addAndGet(blockSize.toLong() * Int.SIZE_BYTES)
            return IntArray(blockSize)
        }
        val b = freeIntBlocks[--freeBlocksCount]!!
        freeIntBlocks[freeBlocksCount] = null
        return b
    }

    override fun recycleIntBlocks(blocks: Array<IntArray?>, start: Int, end: Int) {
        val numBlocks = minOf(maxBufferedBlocks - freeBlocksCount, end - start).coerceAtLeast(0)
        val size = freeBlocksCount + numBlocks
        if (size >= freeIntBlocks.size && size > 0) {
            val nextCap = maxOf(size, freeIntBlocks.size * 2)
            freeIntBlocks = freeIntBlocks.copyOf(nextCap)
        }
        val stop = start + numBlocks
        for (i in start until stop) {
            freeIntBlocks[freeBlocksCount++] = blocks[i]
            blocks[i] = null
        }
        for (i in stop until end) {
            blocks[i] = null
        }
        bytesUsedCounter.addAndGet(-((end - stop).toLong() * blockSize * Int.SIZE_BYTES))
    }

    /** Returns the number of currently cached blocks available for reuse. */
    public fun numBufferedBlocks(): Int = freeBlocksCount

    /** Returns the number of bytes currently tracked as allocated by this allocator. */
    public fun bytesUsed(): Long = bytesUsedCounter.get()

    /** Returns the configured maximum number of cached blocks. */
    public fun maxBufferedBlocks(): Int = maxBufferedBlocks

    /** Removes up to [num] cached blocks from the pool and returns the number actually freed. */
    public fun freeBlocks(num: Int): Int {
        require(num >= 0) { "free blocks must be >= 0, got $num" }
        val count = minOf(num, freeBlocksCount)
        val stop = freeBlocksCount - count
        while (freeBlocksCount > stop) {
            freeIntBlocks[--freeBlocksCount] = null
        }
        bytesUsedCounter.addAndGet(-(count.toLong() * blockSize * Int.SIZE_BYTES))
        return count
    }

    public companion object {
        /** Default maximum number of recycled int blocks retained in the buffer (`64`). */
        public const val DEFAULT_BUFFERED_BLOCKS: Int = 64
    }
}

/**
 * Formats [b] as both decoded UTF-8 text (when valid) and hex bytes (matching
 * `ToStringUtils.bytesRefToString(BytesRef)` in Lucene 10.6).
 */
public fun bytesRefToString(b: BytesRef?): String {
    if (b == null) return "null"
    val slice = if (b.offset == 0 && b.length == b.bytes.size) b.bytes else b.toByteArray()
    return ToStringUtils.bytesRefToString(slice)
}

/** Formats the active bytes held in [b] via [bytesRefToString]. */
public fun bytesRefToString(b: BytesRefBuilder): String = bytesRefToString(b.get())
