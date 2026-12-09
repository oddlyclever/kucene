package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IntroSorter
import com.oddlyclever.kucene.store.MSBRadixSorter

/**
 * Append-only logical byte buffer organized as fixed-size power-of-two pages (`1 shl blockBits`).
 *
 * Supports bulk copies from an [IndexInput] or sequential [DataOutput] writes followed by [freeze]
 * into an immutable [Reader] / [DataInput], as well as length-prefixed [BytesRef] writes.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.PagedBytes`.
 */
public class PagedBytes(
    private val blockBits: Int,
) {
    private val blockSize: Int
    private val blockMask: Int
    private var blocks: Array<ByteArray?> = arrayOfNulls(16)
    private var numBlocks: Int = 0
    private var didSkipBytes: Boolean = false
    private var frozen: Boolean = false
    private var upto: Int
    private var currentBlock: ByteArray? = null

    init {
        require(blockBits in 1..30) { "blockBits must be in 1..30, got $blockBits" }
        blockSize = 1 shl blockBits
        blockMask = blockSize - 1
        upto = blockSize
    }

    /**
     * Read-only view over a frozen [PagedBytes] instance.
     */
    public class Reader internal constructor(pagedBytes: PagedBytes) {
        private val blocks: Array<ByteArray?> = pagedBytes.blocks.copyOf(pagedBytes.numBlocks)
        private val blockBits: Int = pagedBytes.blockBits
        private val blockMask: Int = pagedBytes.blockMask
        private val blockSize: Int = pagedBytes.blockSize

        /**
         * Returns a [BytesRef] of [length] bytes starting at global offset [start], referencing
         * a single page directly or copying across a single page boundary when split.
         */
        public fun fillSlice(start: Long, length: Int): BytesRef {
            require(length >= 0) { "length must be >= 0, got $length" }
            require(length <= blockSize + 1) { "length ($length) exceeds blockSize + 1 (${blockSize + 1})" }
            if (length == 0) {
                return BytesRef.EMPTY
            }
            val index = (start ushr blockBits).toInt()
            val offset = (start and blockMask.toLong()).toInt()
            val block = blocks[index]!!
            return if (blockSize - offset >= length) {
                BytesRef(block, offset, length)
            } else {
                val out = ByteArray(length)
                val firstPart = blockSize - offset
                block.copyInto(out, destinationOffset = 0, startIndex = offset, endIndex = blockSize)
                blocks[index + 1]!!.copyInto(
                    out,
                    destinationOffset = firstPart,
                    startIndex = 0,
                    endIndex = length - firstPart,
                )
                BytesRef(out, 0, length)
            }
        }

        /** Returns the single byte at global offset [offset]. */
        public fun getByte(offset: Long): Byte {
            val index = (offset ushr blockBits).toInt()
            val pos = (offset and blockMask.toLong()).toInt()
            return blocks[index]!![pos]
        }

        /**
         * Reads a 1- or 2-byte big-endian length prefix stored via [copyUsingLengthPrefix] starting
         * at [start] and returns the payload [BytesRef].
         */
        public fun fill(start: Long): BytesRef {
            val index = (start ushr blockBits).toInt()
            val offset = (start and blockMask.toLong()).toInt()
            val block = blocks[index]!!
            val first = block[offset].toInt() and 0xFF
            return if ((first and 0x80) == 0) {
                BytesRef(block, offset + 1, first)
            } else {
                val length = ((first and 0x7F) shl 8) or (block[offset + 1].toInt() and 0xFF)
                BytesRef(block, offset + 2, length)
            }
        }
    }

    private fun addBlock(block: ByteArray) {
        if (numBlocks >= blocks.size) {
            val newSize = maxOf(numBlocks + 1, (blocks.size * 3 + 1) ushr 1)
            blocks = blocks.copyOf(newSize)
        }
        blocks[numBlocks++] = block
    }

    /** Copies [byteCount] sequential bytes from [input] into pages. */
    public fun copy(input: IndexInput, byteCount: Long) {
        require(byteCount >= 0L) { "byteCount must be >= 0, got $byteCount" }
        var remaining = byteCount
        while (remaining > 0L) {
            var left = blockSize - upto
            if (left == 0) {
                currentBlock?.let { addBlock(it) }
                currentBlock = ByteArray(blockSize)
                upto = 0
                left = blockSize
            }
            val block = currentBlock!!
            if (left.toLong() < remaining) {
                input.readBytes(block, upto, left)
                upto = blockSize
                remaining -= left.toLong()
            } else {
                val count = remaining.toInt()
                input.readBytes(block, upto, count)
                upto += count
                break
            }
        }
    }

    /**
     * Copies [bytes] into the current page and returns a [BytesRef] pointing into it. Throws if
     * `bytes.length > blockSize`. Callers using this method must not call [freeze].
     */
    public fun copy(bytes: BytesRef): BytesRef {
        val left = blockSize - upto
        if (bytes.length > left || currentBlock == null) {
            require(bytes.length <= blockSize) {
                "bytes length (${bytes.length}) exceeds blockSize ($blockSize)"
            }
            currentBlock?.let {
                addBlock(it)
                didSkipBytes = true
            }
            currentBlock = ByteArray(blockSize)
            upto = 0
        }
        val block = currentBlock!!
        val startOffset = upto
        bytes.bytes.copyInto(
            block,
            destinationOffset = upto,
            startIndex = bytes.offset,
            endIndex = bytes.offset + bytes.length,
        )
        upto += bytes.length
        return BytesRef(block, startOffset, bytes.length)
    }

    /**
     * Writes [bytes] preceded by a 1- or 2-byte big-endian length prefix into a single page and
     * returns the starting pointer before the length prefix.
     *
     * @throws IllegalArgumentException if `bytes.length >= 32768` or `bytes.length + 2 > blockSize`.
     */
    public fun copyUsingLengthPrefix(bytes: BytesRef): Long {
        if (bytes.length >= 32768) {
            throw IllegalArgumentException("max length is 32767 (got ${bytes.length})")
        }
        if (upto + bytes.length + 2 > blockSize) {
            if (bytes.length + 2 > blockSize) {
                throw IllegalArgumentException(
                    "block size $blockSize is too small to store length ${bytes.length} bytes"
                )
            }
            currentBlock?.let { addBlock(it) }
            currentBlock = ByteArray(blockSize)
            upto = 0
        }

        val pointer = getPointer()
        val block = currentBlock!!
        if (bytes.length < 128) {
            block[upto++] = bytes.length.toByte()
        } else {
            block[upto++] = ((bytes.length ushr 8) or 0x80).toByte()
            block[upto++] = (bytes.length and 0xFF).toByte()
        }
        bytes.bytes.copyInto(
            block,
            destinationOffset = upto,
            startIndex = bytes.offset,
            endIndex = bytes.offset + bytes.length,
        )
        upto += bytes.length
        return pointer
    }

    /**
     * Freezes this [PagedBytes] instance, optionally trimming the final page when [trim] is `true`,
     * and returns a [Reader] for random access.
     *
     * @throws IllegalStateException if already frozen or if [copy] (`BytesRef`) spilled pages.
     */
    public fun freeze(trim: Boolean): Reader {
        if (frozen) {
            throw IllegalStateException("already frozen")
        }
        if (didSkipBytes) {
            throw IllegalStateException("cannot freeze when copy(BytesRef) spilled across blocks")
        }
        var finalBlock = currentBlock
        if (finalBlock == null) {
            finalBlock = EMPTY_BYTES
        } else if (trim && upto < blockSize) {
            finalBlock = finalBlock.copyOf(upto)
        }
        addBlock(finalBlock)
        frozen = true
        currentBlock = null
        return Reader(this)
    }

    /** Returns the current total number of written bytes (ignoring page-alignment gaps). */
    public fun getPointer(): Long =
        if (currentBlock == null) 0L else (numBlocks.toLong() * blockSize) + upto

    /**
     * Sequential [DataInput] transparently spanning all frozen pages of this [PagedBytes].
     */
    public inner class PagedBytesDataInput internal constructor() : DataInput() {
        private var currentBlockIndex: Int = 0
        private var currentBlockUpto: Int = 0
        private var currentPage: ByteArray = blocks[0]!!

        /** Returns an independent clone positioned at the same byte offset. */
        public fun clone(): PagedBytesDataInput = getDataInput().also { it.setPosition(getPosition()) }

        /** Returns the current global byte position. */
        public fun getPosition(): Long =
            currentBlockIndex.toLong() * blockSize + currentBlockUpto

        /** Seeks to a global position [pos] previously obtained from [getPosition]. */
        public fun setPosition(pos: Long) {
            currentBlockIndex = (pos ushr blockBits).toInt()
            currentPage = blocks[currentBlockIndex]!!
            currentBlockUpto = (pos and blockMask.toLong()).toInt()
        }

        override fun readByte(): Byte {
            if (currentBlockUpto == blockSize) {
                nextBlock()
            }
            return currentPage[currentBlockUpto++]
        }

        override fun readBytes(dest: ByteArray, offset: Int, length: Int) {
            if (length == 0) return
            var outOffset = offset
            val offsetEnd = offset + length
            while (true) {
                val blockLeft = blockSize - currentBlockUpto
                val left = offsetEnd - outOffset
                if (blockLeft < left) {
                    currentPage.copyInto(
                        dest,
                        destinationOffset = outOffset,
                        startIndex = currentBlockUpto,
                        endIndex = currentBlockUpto + blockLeft,
                    )
                    nextBlock()
                    outOffset += blockLeft
                } else {
                    currentPage.copyInto(
                        dest,
                        destinationOffset = outOffset,
                        startIndex = currentBlockUpto,
                        endIndex = currentBlockUpto + left,
                    )
                    currentBlockUpto += left
                    break
                }
            }
        }

        override fun skipBytes(numBytes: Long) {
            if (numBytes < 0L) {
                throw IllegalArgumentException("numBytes must be >= 0, got $numBytes")
            }
            setPosition(getPosition() + numBytes)
        }

        private fun nextBlock() {
            currentBlockIndex++
            currentBlockUpto = 0
            currentPage = blocks[currentBlockIndex]!!
        }
    }

    /**
     * Sequential [DataOutput] spilling writes across fixed-size pages.
     */
    public inner class PagedBytesDataOutput internal constructor() : DataOutput() {
        override fun writeByte(b: Byte) {
            if (upto == blockSize) {
                currentBlock?.let { addBlock(it) }
                currentBlock = ByteArray(blockSize)
                upto = 0
            }
            currentBlock!![upto++] = b
        }

        override fun writeBytes(src: ByteArray, offset: Int, length: Int) {
            if (length == 0) return
            if (upto == blockSize) {
                currentBlock?.let { addBlock(it) }
                currentBlock = ByteArray(blockSize)
                upto = 0
            }
            var inOffset = offset
            val offsetEnd = offset + length
            while (true) {
                val left = offsetEnd - inOffset
                val blockLeft = blockSize - upto
                if (blockLeft < left) {
                    src.copyInto(
                        currentBlock!!,
                        destinationOffset = upto,
                        startIndex = inOffset,
                        endIndex = inOffset + blockLeft,
                    )
                    addBlock(currentBlock!!)
                    currentBlock = ByteArray(blockSize)
                    upto = 0
                    inOffset += blockLeft
                } else {
                    src.copyInto(
                        currentBlock!!,
                        destinationOffset = upto,
                        startIndex = inOffset,
                        endIndex = inOffset + left,
                    )
                    upto += left
                    break
                }
            }
        }

        /** Returns the current global byte position. */
        public fun getPosition(): Long = getPointer()
    }

    /**
     * Returns a [PagedBytesDataInput] reading sequentially from this frozen [PagedBytes].
     *
     * @throws IllegalStateException if [freeze] has not been called yet.
     */
    public fun getDataInput(): PagedBytesDataInput {
        if (!frozen) {
            throw IllegalStateException("must call freeze() before getDataInput")
        }
        return PagedBytesDataInput()
    }

    /**
     * Returns a [PagedBytesDataOutput] writing sequentially into pages before [freeze].
     *
     * @throws IllegalStateException if [freeze] has already been called.
     */
    public fun getDataOutput(): PagedBytesDataOutput {
        if (frozen) {
            throw IllegalStateException("cannot get DataOutput after freeze()")
        }
        return PagedBytesDataOutput()
    }

    private companion object {
        private val EMPTY_BYTES = ByteArray(0)
    }
}

/**
 * Iterator over a sequence of [BytesRef] entries, returning `null` when exhausted.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.BytesRefIterator`.
 */
public interface BytesRefIterator {
    /** Advances to the next [BytesRef], or returns `null` when iteration finishes. */
    public fun next(): BytesRef?
}

/**
 * [BytesRefIterator] additionally exposing the original 0-based ordinal ([ord]) of each yielded
 * entry.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.IndexedBytesRefIterator`.
 */
public interface IndexedBytesRefIterator : BytesRefIterator {
    /** Returns the original 0-based index of the most recently returned [BytesRef]. */
    public fun ord(): Int
}

/**
 * Common interface for appendable arrays of [BytesRef] entries supporting sorted iteration.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.SortableBytesRefArray`.
 */
public interface SortableBytesRefArray {
    /** Clears all entries in this array. */
    public fun clear()

    /** Appends [bytes] and returns its 0-based index. */
    public fun append(bytes: BytesRef): Int

    /** Returns the number of entries stored in this array. */
    public fun size(): Int

    /** Returns a [BytesRefIterator] over all appended entries sorted by [comparator]. */
    public fun iterator(comparator: Comparator<BytesRef>): BytesRefIterator
}

/**
 * Append-only random-access array storing variable-length [BytesRef] payloads in a
 * [ByteBlockPool], supporting both natural radix sorting and comparator-based stable/unstable sorts.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.BytesRefArray`.
 */
public class BytesRefArray(
    private val bytesUsed: ByteCounter = ByteCounter(),
) : SortableBytesRefArray {

    /**
     * Immutable index permutation produced by [sort] and consumed by [iterator].
     */
    public class SortState internal constructor(internal val indices: IntArray)

    private val pool: ByteBlockPool = ByteBlockPool(ByteBlockPool.DirectTrackingAllocator(bytesUsed))
    private var offsets: IntArray = IntArray(1)
    private var lastElement: Int = 0
    private var currentOffset: Int = 0

    init {
        pool.nextBuffer()
    }

    override fun clear() {
        lastElement = 0
        currentOffset = 0
        offsets.fill(0)
        pool.reset(zeroFillBuffers = false, reuseFirst = true)
    }

    override fun append(bytes: BytesRef): Int {
        if (lastElement >= offsets.size) {
            val oldLen = offsets.size
            val newSize = maxOf(oldLen + 1, (oldLen * 3 + 1) ushr 1)
            offsets = offsets.copyOf(newSize)
            bytesUsed.addAndGet((offsets.size - oldLen).toLong() * Int.SIZE_BYTES)
        }
        pool.append(bytes)
        offsets[lastElement++] = currentOffset
        currentOffset += bytes.length
        return lastElement - 1
    }

    override fun size(): Int = lastElement

    /** Returns the [BytesRef] at 0-based [index]. */
    public fun get(index: Int): BytesRef {
        if (index < 0 || index >= lastElement) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $lastElement")
        }
        val offset = offsets[index]
        val length = if (index == lastElement - 1) currentOffset - offset else offsets[index + 1] - offset
        return pool.getBytesRef(offset.toLong(), length)
    }

    /**
     * Non-destructively computes a sorted [SortState] ordering elements by [comparator],
     * using MSB radix sorting when [comparator] is a [BytesRefComparator] (or [naturalOrder]) and
     * preserving relative order of equal elements when [stable] is `true`.
     */
    public fun sort(
        comparator: Comparator<BytesRef> = naturalOrder(),
        stable: Boolean = false,
    ): SortState {
        val count = size()
        val orderedEntries = IntArray(count) { it }
        if (count <= 1) {
            return SortState(orderedEntries)
        }
        val effectiveCmp = if (comparator == naturalOrder<BytesRef>()) BytesRefComparator.NATURAL else comparator
        if (stable) {
            val tmp = IntArray(count)
            object : StableStringSorter(effectiveCmp) {
                override fun get(builder: BytesRefBuilder, i: Int): BytesRef = get(orderedEntries[i])

                override fun swap(i: Int, j: Int) {
                    val t = orderedEntries[i]
                    orderedEntries[i] = orderedEntries[j]
                    orderedEntries[j] = t
                }

                override fun save(i: Int, j: Int) {
                    tmp[j] = orderedEntries[i]
                }

                override fun restore(i: Int, j: Int) {
                    tmp.copyInto(orderedEntries, destinationOffset = i, startIndex = i, endIndex = j)
                }
            }.sort(0, count)
        } else {
            object : StringSorter(effectiveCmp) {
                override fun get(builder: BytesRefBuilder, i: Int): BytesRef = get(orderedEntries[i])

                override fun swap(i: Int, j: Int) {
                    val t = orderedEntries[i]
                    orderedEntries[i] = orderedEntries[j]
                    orderedEntries[j] = t
                }
            }.sort(0, count)
        }
        return SortState(orderedEntries)
    }

    /** Returns an [IndexedBytesRefIterator] iterating entries in insertion order. */
    public fun iterator(): IndexedBytesRefIterator = iterator(null)

    override fun iterator(comparator: Comparator<BytesRef>): BytesRefIterator =
        iterator(sort(comparator, stable = false))

    /**
     * Returns an [IndexedBytesRefIterator] iterating entries in the order specified by [sortState],
     * or in insertion order when [sortState] is `null`.
     */
    public fun iterator(sortState: SortState?): IndexedBytesRefIterator {
        val total = size()
        val indices = sortState?.indices
        return object : IndexedBytesRefIterator {
            private var pos = -1
            private var currentOrd = 0

            override fun next(): BytesRef? {
                pos++
                if (pos < total) {
                    currentOrd = if (indices == null) pos else indices[pos]
                    return get(currentOrd)
                }
                return null
            }

            override fun ord(): Int = currentOrd
        }
    }
}

/**
 * Compact [SortableBytesRefArray] specialization where every appended [BytesRef] has fixed length
 * [valueLength].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.FixedLengthBytesRefArray`.
 */
public class FixedLengthBytesRefArray(
    private val valueLength: Int,
) : SortableBytesRefArray {

    private val valuesPerBlock: Int
    private var size: Int = 0
    private var currentBlock: Int = -1
    private var nextEntry: Int
    private var blocks: Array<ByteArray?> = emptyArray()

    init {
        require(valueLength > 0) { "valueLength must be > 0, got $valueLength" }
        valuesPerBlock = maxOf(1, 32768 / valueLength)
        nextEntry = valuesPerBlock
    }

    override fun clear() {
        size = 0
        blocks = emptyArray()
        currentBlock = -1
        nextEntry = valuesPerBlock
    }

    override fun append(bytes: BytesRef): Int {
        if (bytes.length != valueLength) {
            throw IllegalArgumentException(
                "value length is ${bytes.length} but is supposed to always be $valueLength"
            )
        }
        if (nextEntry == valuesPerBlock) {
            currentBlock++
            if (currentBlock == blocks.size) {
                val nextSize = maxOf(currentBlock + 1, (blocks.size * 3 + 1) ushr 1)
                blocks = blocks.copyOf(nextSize)
            }
            blocks[currentBlock] = ByteArray(valuesPerBlock * valueLength)
            nextEntry = 0
        }
        bytes.bytes.copyInto(
            blocks[currentBlock]!!,
            destinationOffset = nextEntry * valueLength,
            startIndex = bytes.offset,
            endIndex = bytes.offset + valueLength,
        )
        nextEntry++
        return size++
    }

    /** Returns a [BytesRef] pointing to the fixed-length value at 0-based [index]. */
    public fun get(index: Int): BytesRef {
        if (index < 0 || index >= size) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $size")
        }
        val block = index / valuesPerBlock
        val pos = index % valuesPerBlock
        return BytesRef(blocks[block]!!, pos * valueLength, valueLength)
    }

    override fun size(): Int = size

    override fun iterator(comparator: Comparator<BytesRef>): BytesRefIterator {
        val count = size()
        val orderedEntries = IntArray(count) { it }
        if (count > 1) {
            if (comparator == naturalOrder<BytesRef>()) {
                object : MSBRadixSorter(valueLength) {
                    override fun byteAt(i: Int, k: Int): Int {
                        if (k >= valueLength) return -1
                        val idx = orderedEntries[i]
                        val block = blocks[idx / valuesPerBlock]!!
                        val off = (idx % valuesPerBlock) * valueLength + k
                        return block[off].toInt() and 0xFF
                    }

                    override fun swap(i: Int, j: Int) {
                        val t = orderedEntries[i]
                        orderedEntries[i] = orderedEntries[j]
                        orderedEntries[j] = t
                    }
                }.sort(0, count)
            } else {
                object : IntroSorter() {
                    private var pivotRef: BytesRef = BytesRef.EMPTY

                    override fun swap(i: Int, j: Int) {
                        val t = orderedEntries[i]
                        orderedEntries[i] = orderedEntries[j]
                        orderedEntries[j] = t
                    }

                    override fun setPivot(i: Int) {
                        pivotRef = get(orderedEntries[i])
                    }

                    override fun comparePivot(j: Int): Int =
                        comparator.compare(pivotRef, get(orderedEntries[j]))
                }.sort(0, count)
            }
        }
        return object : BytesRefIterator {
            private var pos = 0

            override fun next(): BytesRef? {
                if (pos < count) {
                    return get(orderedEntries[pos++])
                }
                return null
            }
        }
    }
}
