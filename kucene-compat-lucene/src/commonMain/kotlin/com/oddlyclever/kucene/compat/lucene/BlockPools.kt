package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.MSBRadixSorter

/**
 * Mutable 64-bit byte-usage counter used by pooled allocators and tracking arrays.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.Counter`.
 */
public class ByteCounter {
    private var count: Long = 0L

    /** Adds [delta] (positive or negative) and returns the updated counter value. */
    public fun addAndGet(delta: Long): Long {
        count += delta
        return count
    }

    /** Returns the current counter value in bytes. */
    public fun get(): Long = count
}

/**
 * Mutable builder for constructing and reusing [BytesRef] slices with amortized array growth.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.BytesRefBuilder`.
 */
public class BytesRefBuilder {
    private var data: ByteArray = ByteArray(0)
    private var len: Int = 0

    /** Returns the backing byte array (which may be larger than [length]). */
    public fun bytes(): ByteArray = data

    /** Returns the current valid length in bytes. */
    public fun length(): Int = len

    /** Sets the valid byte length to [length]. */
    public fun setLength(length: Int) {
        require(length >= 0 && length <= data.size) {
            "length=$length must be in 0..${data.size}"
        }
        len = length
    }

    /** Returns the byte at [offset]. */
    public fun byteAt(offset: Int): Byte = data[offset]

    /** Sets the byte at [offset] to [b]. */
    public fun setByteAt(offset: Int, b: Byte) {
        data[offset] = b
    }

    /** Ensures internal storage holds at least [capacity] bytes, preserving existing content `[0, len)`. */
    public fun grow(capacity: Int) {
        if (data.size < capacity) {
            val newSize = maxOf(capacity, (data.size * 3 + 1) ushr 1)
            data = data.copyOf(newSize)
        }
    }

    /** Ensures internal storage holds at least [capacity] bytes without preserving existing bytes. */
    public fun growNoCopy(capacity: Int) {
        if (data.size < capacity) {
            val newSize = maxOf(capacity, (data.size * 3 + 1) ushr 1)
            data = ByteArray(newSize)
        }
    }

    /** Resets [length] to `0`. */
    public fun clear() {
        len = 0
    }

    /** Appends a single byte [b]. */
    public fun append(b: Byte) {
        grow(len + 1)
        data[len++] = b
    }

    /** Appends [length] bytes from [b] starting at [offset]. */
    public fun append(b: ByteArray, offset: Int = 0, length: Int = b.size - offset) {
        if (length == 0) return
        grow(len + length)
        b.copyInto(data, destinationOffset = len, startIndex = offset, endIndex = offset + length)
        len += length
    }

    /** Appends the bytes in [ref]. */
    public fun append(ref: BytesRef) {
        append(ref.bytes, ref.offset, ref.length)
    }

    /** Appends the bytes currently held by [builder]. */
    public fun append(builder: BytesRefBuilder) {
        append(builder.data, 0, builder.len)
    }

    /** Replaces the builder's contents with [length] bytes from [b] starting at [offset]. */
    public fun copyBytes(b: ByteArray, offset: Int = 0, length: Int = b.size - offset) {
        clear()
        append(b, offset, length)
    }

    /** Replaces the builder's contents with the bytes in [ref]. */
    public fun copyBytes(ref: BytesRef) {
        clear()
        append(ref)
    }

    /** Replaces the builder's contents with the bytes currently held by [ref]. */
    public fun copyBytes(ref: BytesRefBuilder) {
        copyBytes(ref.get())
    }

    /** Replaces the builder's contents with the UTF-8 encoding of [text]. */
    public fun copyChars(text: CharSequence) {
        val utf8 = text.toString().encodeToByteArray()
        copyBytes(utf8, 0, utf8.size)
    }

    /**
     * Replaces the builder's contents with the UTF-8 encoding of `text[offset until offset + length]`,
     * matching Apache Lucene's `BytesRefBuilder.copyChars(char[], int, int)`.
     */
    public fun copyChars(text: CharArray, offset: Int, length: Int) {
        require(offset >= 0 && length >= 0 && offset + length <= text.size) {
            "offset=$offset length=$length out of bounds for size=${text.size}"
        }
        copyChars(text.concatToString(offset, offset + length))
    }

    /**
     * Replaces the builder's contents with the UTF-8 encoding of `text[offset until offset + length]`,
     * matching Apache Lucene's `BytesRefBuilder.copyChars(CharSequence, int, int)`.
     */
    public fun copyChars(text: CharSequence, offset: Int, length: Int) {
        require(offset >= 0 && length >= 0 && offset + length <= text.length) {
            "offset=$offset length=$length out of bounds for length=${text.length}"
        }
        copyChars(text.subSequence(offset, offset + length))
    }

    /**
     * Returns a [BytesRef] view backed directly by this builder's buffer. Subsequent mutations
     * invalidate the returned view; use [toBytesRef] when an independent copy is needed.
     */
    public fun get(): BytesRef = BytesRef(data, 0, len)

    /** Returns an independent [BytesRef] copy of the current bytes. */
    public fun toBytesRef(): BytesRef = BytesRef(data.copyOf(len))
}

/**
 * Pool of fixed-size (`32 KiB`) byte blocks supporting append writes and random reads across block
 * boundaries.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.ByteBlockPool`.
 */
public class ByteBlockPool(
    private val allocator: Allocator = DirectAllocator(),
) {

    /**
     * Strategy for allocating and optionally recycling fixed-size byte blocks.
     */
    public abstract class Allocator protected constructor(
        /** Block size in bytes produced by [getByteBlock]. */
        protected val blockSize: Int,
    ) {
        /** Recycles blocks `blocks[start until end]`. */
        public abstract fun recycleByteBlocks(blocks: Array<ByteArray?>, start: Int, end: Int)

        /** Allocates and returns a byte block of size [blockSize]. */
        public open fun getByteBlock(): ByteArray = ByteArray(blockSize)
    }

    /** Simple [Allocator] that creates fresh blocks without recycling. */
    public class DirectAllocator : Allocator(BYTE_BLOCK_SIZE) {
        override fun recycleByteBlocks(blocks: Array<ByteArray?>, start: Int, end: Int) {}
    }

    /** Non-recycling [Allocator] tracking live byte allocations in [bytesUsed]. */
    public open class DirectTrackingAllocator(
        private val bytesUsed: ByteCounter,
    ) : Allocator(BYTE_BLOCK_SIZE) {
        override fun getByteBlock(): ByteArray {
            bytesUsed.addAndGet(blockSize.toLong())
            return ByteArray(blockSize)
        }

        override fun recycleByteBlocks(blocks: Array<ByteArray?>, start: Int, end: Int) {
            bytesUsed.addAndGet(-((end - start).toLong() * blockSize))
            for (i in start until end) {
                blocks[i] = null
            }
        }
    }

    private var buffers: Array<ByteArray?> = arrayOfNulls(10)
    private var bufferUpto: Int = -1

    /** Write offset within the current [buffer]. */
    public var byteUpto: Int = BYTE_BLOCK_SIZE

    /** Current active byte block, or `null` before [nextBuffer] or after resetting without reuse. */
    public var buffer: ByteArray? = null

    /**
     * Global byte offset at the start of [buffer] (`bufferUpto * BYTE_BLOCK_SIZE`).
     */
    public var byteOffset: Int = -BYTE_BLOCK_SIZE

    /**
     * Resets the pool, optionally zero-filling used bytes ([zeroFillBuffers]) and retaining the
     * first block ([reuseFirst]).
     */
    public fun reset(zeroFillBuffers: Boolean, reuseFirst: Boolean) {
        if (bufferUpto != -1) {
            if (zeroFillBuffers) {
                for (i in 0 until bufferUpto) {
                    buffers[i]?.fill(0)
                }
                buffers[bufferUpto]?.fill(0, 0, byteUpto)
            }

            if (bufferUpto > 0 || !reuseFirst) {
                val offset = if (reuseFirst) 1 else 0
                allocator.recycleByteBlocks(buffers, offset, 1 + bufferUpto)
                buffers.fill(null, offset, 1 + bufferUpto)
            }

            if (reuseFirst) {
                bufferUpto = 0
                byteUpto = 0
                byteOffset = 0
                buffer = buffers[0]
            } else {
                bufferUpto = -1
                byteUpto = BYTE_BLOCK_SIZE
                byteOffset = -BYTE_BLOCK_SIZE
                buffer = null
            }
        }
    }

    /** Allocates the next block and advances [buffer], [byteUpto], and [byteOffset]. */
    public fun nextBuffer() {
        if (1 + bufferUpto == buffers.size) {
            val newSize = maxOf(buffers.size + 1, (buffers.size * 3 + 1) ushr 1)
            buffers = buffers.copyOf(newSize)
        }
        val next = allocator.getByteBlock()
        buffers[1 + bufferUpto] = next
        buffer = next
        bufferUpto++
        byteUpto = 0
        val nextOffset = byteOffset.toLong() + BYTE_BLOCK_SIZE
        if (nextOffset > Int.MAX_VALUE) {
            throw IllegalStateException("ByteBlockPool byteOffset overflow")
        }
        byteOffset = nextOffset.toInt()
    }

    /** Appends all bytes in [bytes] to the pool. */
    public fun append(bytes: BytesRef) {
        append(bytes.bytes, bytes.offset, bytes.length)
    }

    /** Appends [length] bytes from [bytes] starting at [offset] to the pool. */
    public fun append(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        var bytesLeft = length
        var srcOffset = offset
        while (bytesLeft > 0) {
            val bufferLeft = BYTE_BLOCK_SIZE - byteUpto
            if (bytesLeft < bufferLeft) {
                val cur = buffer!!
                bytes.copyInto(cur, destinationOffset = byteUpto, startIndex = srcOffset, endIndex = srcOffset + bytesLeft)
                byteUpto += bytesLeft
                break
            } else {
                if (bufferLeft > 0) {
                    val cur = buffer!!
                    bytes.copyInto(cur, destinationOffset = byteUpto, startIndex = srcOffset, endIndex = srcOffset + bufferLeft)
                }
                nextBuffer()
                bytesLeft -= bufferLeft
                srcOffset += bufferLeft
            }
        }
    }

    /** Appends [length] bytes copied from [srcPool] starting at global [srcOffset]. */
    public fun append(srcPool: ByteBlockPool, srcOffset: Long, length: Int) {
        var bytesLeft = length
        var currentSrcOffset = srcOffset
        while (bytesLeft > 0) {
            val bufferLeft = BYTE_BLOCK_SIZE - byteUpto
            if (bytesLeft < bufferLeft) {
                appendBytesSingleBuffer(srcPool, currentSrcOffset, bytesLeft)
                break
            } else {
                if (bufferLeft > 0) {
                    appendBytesSingleBuffer(srcPool, currentSrcOffset, bufferLeft)
                    bytesLeft -= bufferLeft
                    currentSrcOffset += bufferLeft
                }
                nextBuffer()
            }
        }
    }

    private fun appendBytesSingleBuffer(srcPool: ByteBlockPool, srcOffset: Long, length: Int) {
        var remaining = length
        var offset = srcOffset
        val dest = buffer!!
        while (remaining > 0) {
            val srcBytes = srcPool.buffers[(offset ushr BYTE_BLOCK_SHIFT).toInt()]!!
            val srcPos = (offset and BYTE_BLOCK_MASK.toLong()).toInt()
            val bytesToCopy = minOf(remaining, BYTE_BLOCK_SIZE - srcPos)
            srcBytes.copyInto(dest, destinationOffset = byteUpto, startIndex = srcPos, endIndex = srcPos + bytesToCopy)
            remaining -= bytesToCopy
            offset += bytesToCopy
            byteUpto += bytesToCopy
        }
    }

    /** Reads [length] bytes starting at global [offset] into [dest] at [destOffset]. */
    public fun readBytes(offset: Long, dest: ByteArray, destOffset: Int = 0, length: Int = dest.size - destOffset) {
        var bytesLeft = length
        var bufferIndex = (offset ushr BYTE_BLOCK_SHIFT).toInt()
        var pos = (offset and BYTE_BLOCK_MASK.toLong()).toInt()
        var outOffset = destOffset
        while (bytesLeft > 0) {
            val src = buffers[bufferIndex++]!!
            val chunk = minOf(bytesLeft, BYTE_BLOCK_SIZE - pos)
            src.copyInto(dest, destinationOffset = outOffset, startIndex = pos, endIndex = pos + chunk)
            outOffset += chunk
            bytesLeft -= chunk
            pos = 0
        }
    }

    /** Returns the single byte at global [offset]. */
    public fun readByte(offset: Long): Byte {
        val bufferIndex = (offset ushr BYTE_BLOCK_SHIFT).toInt()
        val pos = (offset and BYTE_BLOCK_MASK.toLong()).toInt()
        return buffers[bufferIndex]!![pos]
    }

    /**
     * Returns a [BytesRef] over `[offset, offset + length)`, zero-copy when the slice lies in a
     * single block or copied into a fresh array across block boundaries.
     */
    public fun getBytesRef(offset: Long, length: Int): BytesRef {
        if (length == 0) return BytesRef.EMPTY
        val bufferIndex = (offset ushr BYTE_BLOCK_SHIFT).toInt()
        val buf = buffers[bufferIndex]!!
        val pos = (offset and BYTE_BLOCK_MASK.toLong()).toInt()
        return if (pos + length <= BYTE_BLOCK_SIZE) {
            BytesRef(buf, pos, length)
        } else {
            val copy = ByteArray(length)
            readBytes(offset, copy, 0, length)
            BytesRef(copy, 0, length)
        }
    }

    /** Returns the current total number of bytes appended to this pool. */
    public fun getPosition(): Long = bufferUpto.toLong() * BYTE_BLOCK_SIZE + byteUpto

    /** Returns the backing block at [bufferIndex]. */
    public fun getBuffer(bufferIndex: Int): ByteArray = buffers[bufferIndex]!!

    public companion object {
        /** Base-2 logarithm of [BYTE_BLOCK_SIZE]. */
        public const val BYTE_BLOCK_SHIFT: Int = 15

        /** Fixed size of each block (`32,768` bytes). */
        public const val BYTE_BLOCK_SIZE: Int = 1 shl BYTE_BLOCK_SHIFT

        /** Bitmask for computing offset within a block. */
        public const val BYTE_BLOCK_MASK: Int = BYTE_BLOCK_SIZE - 1
    }
}

/**
 * Pool of fixed-size (`8,192` elements) integer blocks analogous to [ByteBlockPool].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.IntBlockPool`.
 */
public open class IntBlockPool(
    private val allocator: Allocator = DirectAllocator(),
) {

    /**
     * Strategy for allocating and optionally recycling fixed-size int blocks.
     */
    public abstract class Allocator protected constructor(
        /** Block size in ints produced by [getIntBlock]. */
        protected val blockSize: Int,
    ) {
        /** Recycles blocks `blocks[start until end]`. */
        public abstract fun recycleIntBlocks(blocks: Array<IntArray?>, start: Int, end: Int)

        /** Allocates and returns an int block of size [blockSize]. */
        public open fun getIntBlock(): IntArray = IntArray(blockSize)
    }

    /** Simple [Allocator] that creates fresh int blocks without recycling. */
    public class DirectAllocator : Allocator(INT_BLOCK_SIZE) {
        override fun recycleIntBlocks(blocks: Array<IntArray?>, start: Int, end: Int) {}
    }

    /** Backing array of allocated int blocks. */
    public var buffers: Array<IntArray?> = arrayOfNulls(10)

    private var bufferUpto: Int = -1

    /** Write offset within the current [buffer]. */
    public var intUpto: Int = INT_BLOCK_SIZE

    /** Current active int block, or `null` before [nextBuffer] or after resetting without reuse. */
    public var buffer: IntArray? = null

    /** Global int offset at the start of [buffer] (`bufferUpto * INT_BLOCK_SIZE`). */
    public var intOffset: Int = -INT_BLOCK_SIZE

    /**
     * Resets the pool, optionally zero-filling used entries ([zeroFillBuffers]) and retaining the
     * first block ([reuseFirst]).
     */
    public fun reset(zeroFillBuffers: Boolean, reuseFirst: Boolean) {
        if (bufferUpto != -1) {
            if (zeroFillBuffers) {
                for (i in 0 until bufferUpto) {
                    buffers[i]?.fill(0)
                }
                buffers[bufferUpto]?.fill(0, 0, intUpto)
            }

            if (bufferUpto > 0 || !reuseFirst) {
                val offset = if (reuseFirst) 1 else 0
                allocator.recycleIntBlocks(buffers, offset, 1 + bufferUpto)
                buffers.fill(null, offset, 1 + bufferUpto)
            }

            if (reuseFirst) {
                bufferUpto = 0
                intUpto = 0
                intOffset = 0
                buffer = buffers[0]
            } else {
                bufferUpto = -1
                intUpto = INT_BLOCK_SIZE
                intOffset = -INT_BLOCK_SIZE
                buffer = null
            }
        }
    }

    /** Allocates the next int block and advances [buffer], [intUpto], and [intOffset]. */
    public fun nextBuffer() {
        if (1 + bufferUpto == buffers.size) {
            val newBuffers = arrayOfNulls<IntArray?>((buffers.size * 1.5).toInt())
            buffers.copyInto(newBuffers)
            buffers = newBuffers
        }
        val next = allocator.getIntBlock()
        buffers[1 + bufferUpto] = next
        buffer = next
        bufferUpto++
        intUpto = 0
        val nextOffset = intOffset.toLong() + INT_BLOCK_SIZE
        if (nextOffset > Int.MAX_VALUE) {
            throw IllegalStateException("IntBlockPool intOffset overflow")
        }
        intOffset = nextOffset.toInt()
    }

    public companion object {
        /** Base-2 logarithm of [INT_BLOCK_SIZE]. */
        public const val INT_BLOCK_SHIFT: Int = 13

        /** Fixed size of each block (`8,192` ints). */
        public const val INT_BLOCK_SIZE: Int = 1 shl INT_BLOCK_SHIFT

        /** Bitmask for computing offset within an int block. */
        public const val INT_BLOCK_MASK: Int = INT_BLOCK_SIZE - 1
    }
}

/**
 * Thrown when adding a [BytesRef] whose length exceeds [ByteBlockPool.BYTE_BLOCK_SIZE] - 2.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.BytesRefHash.MaxBytesLengthExceededException`.
 */
public class MaxBytesLengthExceededException(message: String) : RuntimeException(message)

/**
 * Length-prefixed [BytesRef] append pool backed by a [ByteBlockPool].
 *
 * Stores each added [BytesRef] with a 1- or 2-byte length prefix without crossing block boundaries
 * (up to [ByteBlockPool.BYTE_BLOCK_SIZE] - 2 bytes per entry).
 *
 * Ports Apache Lucene's `org.apache.lucene.util.BytesRefBlockPool`.
 */
public class BytesRefBlockPool(
    private val byteBlockPool: ByteBlockPool = ByteBlockPool(),
) {

    /** Resets the underlying [ByteBlockPool]. */
    public fun reset() {
        byteBlockPool.reset(zeroFillBuffers = false, reuseFirst = false)
    }

    /**
     * Reads the [BytesRef] stored at [start] into a zero-copy slice backed by the pool buffer.
     *
     * Note: Because Kucene's [BytesRef] is immutable, see [fillBytesRef] with a [BytesRefBuilder]
     * when reusing a caller buffer instead of Lucene's mutable `BytesRef`.
     */
    public fun getBytesRef(start: Int): BytesRef {
        val bytes = byteBlockPool.getBuffer(start ushr ByteBlockPool.BYTE_BLOCK_SHIFT)
        val pos = start and ByteBlockPool.BYTE_BLOCK_MASK
        val first = bytes[pos].toInt() and 0xFF
        return if ((first and 0x80) == 0) {
            BytesRef(bytes, pos + 1, first)
        } else {
            val len = ((first and 0x7F) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
            BytesRef(bytes, pos + 2, len)
        }
    }

    /**
     * Populates [term] with the bytes stored at pool offset [start], matching Lucene's
     * `BytesRefBlockPool.fillBytesRef`.
     */
    public fun fillBytesRef(term: BytesRefBuilder, start: Int) {
        val slice = getBytesRef(start)
        term.copyBytes(slice.bytes, slice.offset, slice.length)
    }

    /**
     * Appends [bytes] to the pool and returns its starting global offset for later retrieval via
     * [getBytesRef].
     *
     * @throws MaxBytesLengthExceededException if `bytes.length > BYTE_BLOCK_SIZE - 2`.
     */
    public fun addBytesRef(bytes: BytesRef): Int {
        val length = bytes.length
        val len2 = 2 + length
        if (len2 + byteBlockPool.byteUpto > ByteBlockPool.BYTE_BLOCK_SIZE) {
            if (len2 > ByteBlockPool.BYTE_BLOCK_SIZE) {
                throw MaxBytesLengthExceededException(
                    "bytes can be at most ${ByteBlockPool.BYTE_BLOCK_SIZE - 2} in length; got $length"
                )
            }
            byteBlockPool.nextBuffer()
        }
        val buffer = byteBlockPool.buffer!!
        val bufferUpto = byteBlockPool.byteUpto
        val textStart = bufferUpto + byteBlockPool.byteOffset
        if (length < 128) {
            buffer[bufferUpto] = length.toByte()
            byteBlockPool.byteUpto += length + 1
            bytes.bytes.copyInto(
                buffer,
                destinationOffset = bufferUpto + 1,
                startIndex = bytes.offset,
                endIndex = bytes.offset + length,
            )
        } else {
            buffer[bufferUpto] = ((length ushr 8) or 0x80).toByte()
            buffer[bufferUpto + 1] = (length and 0xFF).toByte()
            byteBlockPool.byteUpto += length + 2
            bytes.bytes.copyInto(
                buffer,
                destinationOffset = bufferUpto + 2,
                startIndex = bytes.offset,
                endIndex = bytes.offset + length,
            )
        }
        return textStart
    }

    internal fun hash(start: Int): Int {
        val bytes = byteBlockPool.getBuffer(start ushr ByteBlockPool.BYTE_BLOCK_SHIFT)
        val offset = start and ByteBlockPool.BYTE_BLOCK_MASK
        val first = bytes[offset].toInt() and 0xFF
        val len: Int
        val pos: Int
        if ((first and 0x80) == 0) {
            len = first
            pos = offset + 1
        } else {
            len = ((first and 0x7F) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
            pos = offset + 2
        }
        return BytesRefHash.doHash(bytes, pos, len)
    }

    internal fun equals(start: Int, other: BytesRef): Boolean {
        val bytes = byteBlockPool.getBuffer(start ushr ByteBlockPool.BYTE_BLOCK_SHIFT)
        val offset = start and ByteBlockPool.BYTE_BLOCK_MASK
        val first = bytes[offset].toInt() and 0xFF
        val len: Int
        val pos: Int
        if ((first and 0x80) == 0) {
            len = first
            pos = offset + 1
        } else {
            len = ((first and 0x7F) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
            pos = offset + 2
        }
        if (len != other.length) return false
        for (i in 0 until len) {
            if (bytes[pos + i] != other.bytes[other.offset + i]) return false
        }
        return true
    }
}

/**
 * Deduplicating hash table assigning contiguous 0-based integer IDs to unique [BytesRef] entries
 * stored inside a [ByteBlockPool].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.BytesRefHash`.
 */
public class BytesRefHash(
    rawPool: ByteBlockPool,
    capacity: Int,
    private val bytesStartArray: BytesStartArray,
) : AutoCloseable {

    /**
     * Manages allocation and growth of the `bytesStart` ID-to-pool-offset mapping array.
     */
    public abstract class BytesStartArray {
        /** Initializes and returns the `bytesStart` array. */
        public abstract fun init(): IntArray

        /** Grows `bytesStart` when capacity is reached and returns the resized array. */
        public abstract fun grow(): IntArray

        /** Clears `bytesStart` and returns it (or `null` when released until [init]). */
        public abstract fun clear(): IntArray?

        /** Returns the optional byte counter tracking allocations. */
        public abstract fun bytesUsed(): ByteCounter?
    }

    /** Default [BytesStartArray] implementation backed by a tracked [IntArray]. */
    public open class DirectBytesStartArray(
        private val initSize: Int,
        private val counter: ByteCounter = ByteCounter(),
    ) : BytesStartArray() {

        private var bytesStart: IntArray? = null

        override fun clear(): IntArray? {
            bytesStart = null
            return null
        }

        override fun grow(): IntArray {
            val existing = checkNotNull(bytesStart) { "bytesStart is not initialized" }
            val newSize = maxOf(existing.size + 1, (existing.size * 3 + 1) ushr 1)
            val grown = existing.copyOf(newSize)
            counter.addAndGet((grown.size - existing.size).toLong() * Int.SIZE_BYTES)
            bytesStart = grown
            return grown
        }

        override fun init(): IntArray {
            val arr = IntArray(maxOf(1, initSize))
            counter.addAndGet(arr.size.toLong() * Int.SIZE_BYTES)
            bytesStart = arr
            return arr
        }

        override fun bytesUsed(): ByteCounter? = counter
    }

    private val pool: BytesRefBlockPool = BytesRefBlockPool(rawPool)
    private var bytesStart: IntArray?
    private var hashSize: Int
    private var hashHalfSize: Int
    private var hashMask: Int
    private var highMask: Int
    private var count: Int = 0
    private var ids: IntArray?
    private val bytesUsed: ByteCounter

    /** Creates a new [BytesRefHash] backed by a default [ByteBlockPool]. */
    public constructor() : this(ByteBlockPool())

    /** Creates a new [BytesRefHash] backed by [pool]. */
    public constructor(pool: ByteBlockPool) : this(
        pool,
        DEFAULT_CAPACITY,
        DirectBytesStartArray(DEFAULT_CAPACITY),
    )

    init {
        require(capacity > 0) { "capacity must be greater than 0" }
        require((capacity and (capacity - 1)) == 0) {
            "capacity must be a power of two, got $capacity"
        }
        hashSize = capacity
        hashHalfSize = hashSize ushr 1
        hashMask = hashSize - 1
        highMask = hashMask.inv()
        val existingIds = IntArray(hashSize) { -1 }
        ids = existingIds
        bytesStart = bytesStartArray.init()
        bytesUsed = bytesStartArray.bytesUsed() ?: ByteCounter()
        bytesUsed.addAndGet(hashSize.toLong() * Int.SIZE_BYTES)
    }

    /** Returns the number of unique entries stored in this [BytesRefHash]. */
    public fun size(): Int = count

    /**
     * Returns the [BytesRef] assigned to [bytesID] (`0 <= bytesID < size()`).
     */
    public fun get(bytesID: Int): BytesRef {
        val starts = checkNotNull(bytesStart) { "bytesStart is null - not initialized" }
        return pool.getBytesRef(starts[bytesID])
    }

    /** Returns the pool byte-start offset stored for [bytesID]. */
    public fun byteStart(bytesID: Int): Int {
        val starts = checkNotNull(bytesStart) { "bytesStart is null - not initialized" }
        return starts[bytesID]
    }

    /**
     * Compacts the ID array destructively into `0 until size()` (`-1` thereafter) and returns it.
     * [clear] must be called before reusing this [BytesRefHash].
     */
    public fun compact(): IntArray {
        checkNotNull(bytesStart) { "bytesStart is null - not initialized" }
        val table = checkNotNull(ids) { "ids is null - not initialized" }
        for (i in 0 until count) {
            table[i] = i
        }
        table.fill(-1, count, hashSize)
        return table
    }

    /**
     * Destructively sorts all stored entries in unsigned lexicographical [BytesRef] order and
     * returns the array of sorted IDs in `0 until size()`. [clear] must be called before reusing
     * this [BytesRefHash].
     */
    public fun sort(): IntArray {
        val compact = compact()
        val starts = bytesStart!!
        object : MSBRadixSorter(ByteBlockPool.BYTE_BLOCK_SIZE) {
            override fun byteAt(i: Int, k: Int): Int {
                val ref = pool.getBytesRef(starts[compact[i]])
                return if (k < ref.length) ref.bytes[ref.offset + k].toInt() and 0xFF else -1
            }

            override fun swap(i: Int, j: Int) {
                val tmp = compact[i]
                compact[i] = compact[j]
                compact[j] = tmp
            }
        }.sort(0, count)
        return compact
    }

    /**
     * Clears this [BytesRefHash], optionally resetting the underlying [ByteBlockPool].
     */
    public fun clear(resetPool: Boolean = true) {
        if (resetPool) {
            pool.reset()
        }
        bytesStart = bytesStartArray.clear()
        val shrunk = shrink(count)
        count = 0
        if (!shrunk) {
            ids?.fill(-1)
        }
    }

    /** Reinitializes internal arrays after a previous [clear]. */
    public fun reinit() {
        if (bytesStart == null) {
            bytesStart = bytesStartArray.init()
        }
        if (ids == null) {
            ids = IntArray(hashSize) { -1 }
            bytesUsed.addAndGet(hashSize.toLong() * Int.SIZE_BYTES)
        }
    }

    /** Clears internal storage and frees arrays, matching Lucene's `BytesRefHash.close`. */
    override fun close() {
        clear()
    }

    private fun shrink(targetSize: Int): Boolean {
        var newSize = hashSize
        while (newSize >= 8 && newSize / 4 > targetSize) {
            newSize = newSize ushr 1
        }
        if (newSize != hashSize) {
            bytesUsed.addAndGet(Int.SIZE_BYTES.toLong() * -(hashSize - newSize))
            hashSize = newSize
            ids = IntArray(hashSize) { -1 }
            hashHalfSize = newSize ushr 1
            hashMask = newSize - 1
            highMask = hashMask.inv()
            return true
        }
        return false
    }

    /**
     * Adds [bytes], returning its newly assigned non-negative ID if absent, or `-(existingId + 1)`
     * if already present.
     *
     * @throws MaxBytesLengthExceededException if `bytes.length > BYTE_BLOCK_SIZE - 2`.
     */
    public fun add(bytes: BytesRef): Int {
        var starts = checkNotNull(bytesStart) { "bytesStart is null - not initialized" }
        val table = checkNotNull(ids) { "ids is null - not initialized" }
        val hashcode = doHash(bytes.bytes, bytes.offset, bytes.length)
        val hashPos = findHash(bytes, hashcode)
        val existing = table[hashPos]

        if (existing == -1) {
            if (count >= starts.size) {
                starts = bytesStartArray.grow()
                bytesStart = starts
            }
            starts[count] = pool.addBytesRef(bytes)
            val id = count++
            table[hashPos] = id or (hashcode and highMask)
            if (count == hashHalfSize) {
                rehash(2 * hashSize, hashOnData = true)
            }
            return id
        }
        return -((existing and hashMask) + 1)
    }

    /**
     * Looks up [bytes] and returns its assigned ID, or `-1` if absent.
     */
    public fun find(bytes: BytesRef): Int {
        val table = checkNotNull(ids) { "ids is null - not initialized" }
        val hashcode = doHash(bytes.bytes, bytes.offset, bytes.length)
        val entry = table[findHash(bytes, hashcode)]
        return if (entry == -1) -1 else entry and hashMask
    }

    private fun findHash(bytes: BytesRef, hashcode: Int): Int {
        val starts = bytesStart!!
        val table = ids!!
        var code = hashcode
        var hashPos = code and hashMask
        var e = table[hashPos]
        val highBits = hashcode and highMask

        while (e != -1 && ((e and highMask) != highBits || !pool.equals(starts[e and hashMask], bytes))) {
            code++
            hashPos = code and hashMask
            e = table[hashPos]
        }
        return hashPos
    }

    /**
     * Adds an already-stored pool byte offset [offset] directly without hashing payload bytes,
     * returning the new non-negative ID or `-(existingId + 1)` if already present.
     */
    public fun addByPoolOffset(offset: Int): Int {
        var starts = checkNotNull(bytesStart) { "bytesStart is null - not initialized" }
        val table = checkNotNull(ids) { "ids is null - not initialized" }
        var code = offset
        var hashPos = offset and hashMask
        var e = table[hashPos]

        while (e != -1 && starts[e] != offset) {
            code++
            hashPos = code and hashMask
            e = table[hashPos]
        }
        if (e == -1) {
            if (count >= starts.size) {
                starts = bytesStartArray.grow()
                bytesStart = starts
            }
            val id = count++
            starts[id] = offset
            table[hashPos] = id
            if (count == hashHalfSize) {
                rehash(2 * hashSize, hashOnData = false)
            }
            return id
        }
        return -(e + 1)
    }

    private fun rehash(newSize: Int, hashOnData: Boolean) {
        val newMask = newSize - 1
        val newHighMask = newMask.inv()
        val oldLen = ids!!.size
        bytesUsed.addAndGet(Int.SIZE_BYTES.toLong() * (newSize - oldLen))

        val newIds = IntArray(newSize) { -1 }
        val starts = bytesStart!!
        for (id in 0 until count) {
            val hashcode: Int
            var code: Int
            if (hashOnData) {
                hashcode = pool.hash(starts[id])
                code = hashcode
            } else {
                code = starts[id]
                hashcode = 0
            }
            var hashPos = code and newMask
            while (newIds[hashPos] != -1) {
                code++
                hashPos = code and newMask
            }
            newIds[hashPos] = id or (hashcode and newHighMask)
        }
        ids = newIds
        hashMask = newMask
        highMask = newHighMask
        hashSize = newSize
        hashHalfSize = newSize ushr 1
    }

    public companion object {
        /** Default initial hash table capacity. */
        public const val DEFAULT_CAPACITY: Int = 16

        private const val HASH_SEED: Int = 0x9747B28C.toInt()

        internal fun doHash(bytes: ByteArray, offset: Int, length: Int): Int {
            return murmurhash3X8632(bytes, offset, length, HASH_SEED)
        }

        internal fun murmurhash3X8632(data: ByteArray, offset: Int, len: Int, seed: Int): Int {
            val c1 = 0xcc9e2d51.toInt()
            val c2 = 0x1b873593

            var h1 = seed
            val roundedEnd = offset + (len and 0xfffffffc.toInt())

            var i = offset
            while (i < roundedEnd) {
                var k1 =
                    (data[i].toInt() and 0xff) or
                        ((data[i + 1].toInt() and 0xff) shl 8) or
                        ((data[i + 2].toInt() and 0xff) shl 16) or
                        (data[i + 3].toInt() shl 24)
                k1 *= c1
                k1 = (k1 shl 15) or (k1 ushr 17)
                k1 *= c2

                h1 = h1 xor k1
                h1 = (h1 shl 13) or (h1 ushr 19)
                h1 = h1 * 5 + 0xe6546b64.toInt()
                i += 4
            }

            var k1 = 0
            when (len and 0x03) {
                3 -> {
                    k1 = (data[roundedEnd + 2].toInt() and 0xff) shl 16
                    k1 = k1 or ((data[roundedEnd + 1].toInt() and 0xff) shl 8)
                    k1 = k1 or (data[roundedEnd].toInt() and 0xff)
                    k1 *= c1
                    k1 = (k1 shl 15) or (k1 ushr 17)
                    k1 *= c2
                    h1 = h1 xor k1
                }
                2 -> {
                    k1 = (data[roundedEnd + 1].toInt() and 0xff) shl 8
                    k1 = k1 or (data[roundedEnd].toInt() and 0xff)
                    k1 *= c1
                    k1 = (k1 shl 15) or (k1 ushr 17)
                    k1 *= c2
                    h1 = h1 xor k1
                }
                1 -> {
                    k1 = data[roundedEnd].toInt() and 0xff
                    k1 *= c1
                    k1 = (k1 shl 15) or (k1 ushr 17)
                    k1 *= c2
                    h1 = h1 xor k1
                }
            }

            h1 = h1 xor len
            h1 = h1 xor (h1 ushr 16)
            h1 *= 0x85ebca6b.toInt()
            h1 = h1 xor (h1 ushr 13)
            h1 *= 0xc2b2ae35.toInt()
            h1 = h1 xor (h1 ushr 16)
            return h1
        }
    }
}
