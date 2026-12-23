package com.oddlyclever.kucene.store

/**
 * Stateless, position-indexed primitive read view over contiguous or chunked storage, matching
 * Apache Lucene's `org.apache.lucene.store.RandomAccessInput`.
 */
public interface RandomAccessInput {
    /** Total readable length in bytes. */
    public val length: Long

    /** Reads a single byte at absolute offset [pos]. */
    public fun readByte(pos: Long): Byte

    /** Copies [length] bytes starting at [pos] into [bytes] at [offset]. */
    public fun readBytes(pos: Long, bytes: ByteArray, offset: Int, length: Int) {
        var p = pos
        for (i in 0 until length) {
            bytes[offset + i] = readByte(p++)
        }
    }

    /** Reads a little-endian 16-bit integer starting at [pos]. */
    public fun readShort(pos: Long): Short {
        val b0 = readByte(pos).toInt() and 0xFF
        val b1 = readByte(pos + 1L).toInt() and 0xFF
        return ((b1 shl 8) or b0).toShort()
    }

    /** Reads a little-endian 32-bit integer starting at [pos]. */
    public fun readInt(pos: Long): Int {
        val b0 = readByte(pos).toInt() and 0xFF
        val b1 = readByte(pos + 1L).toInt() and 0xFF
        val b2 = readByte(pos + 2L).toInt() and 0xFF
        val b3 = readByte(pos + 3L).toInt() and 0xFF
        return (b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0
    }

    /** Reads a little-endian 64-bit integer starting at [pos]. */
    public fun readLong(pos: Long): Long {
        val lo = readInt(pos).toLong() and 0xFFFFFFFFL
        val hi = readInt(pos + 4L).toLong() shl 32
        return lo or hi
    }

    /**
     * Hints to the backing storage that `[offset, offset + length)` may soon be accessed, matching
     * Apache Lucene's `RandomAccessInput.prefetch`.
     */
    public fun prefetch(offset: Long, length: Long) {}

    /** Returns whether backing pages are resident in memory, or `null` if unknown. */
    public fun isLoaded(): Boolean? = null
}

/**
 * [RandomAccessInput] exposing sliceable off-heap / segment-backed random reads, matching Apache
 * Lucene's `org.apache.lucene.store.MemorySegmentAccessInput`.
 */
public interface MemorySegmentAccessInput : RandomAccessInput {
    /** Returns a bounded [MemorySegmentAccessInput] over `[offset, offset + length)`. */
    public fun slice(sliceDescription: String, offset: Long, length: Long): MemorySegmentAccessInput
}

/**
 * Buffers byte/integer updates before forwarding blocks to an underlying [Crc32] checksum, matching
 * Apache Lucene's `org.apache.lucene.store.BufferedChecksum`.
 */
public class BufferedChecksum(
    private val delegate: Crc32,
    bufferSize: Int = DEFAULT_BUFFERSIZE,
) {
    private val buffer: ByteArray = ByteArray(bufferSize)
    private var upto: Int = 0

    init {
        require(bufferSize > 0) { "bufferSize must be positive, got $bufferSize" }
    }

    /** Updates checksum with a single unsigned byte value ([b] masked to low 8 bits). */
    public fun update(b: Int) {
        if (upto == buffer.size) {
            flush()
        }
        buffer[upto++] = b.toByte()
    }

    /** Updates checksum with a single signed [Byte]. */
    public fun update(b: Byte) {
        update(b.toInt() and 0xFF)
    }

    /** Updates checksum with [len] bytes from [b] starting at [off]. */
    public fun update(b: ByteArray, off: Int = 0, len: Int = b.size - off) {
        if (len >= buffer.size) {
            flush()
            delegate.update(b, off, len)
        } else {
            if (upto + len > buffer.size) {
                flush()
            }
            b.copyInto(buffer, destinationOffset = upto, startIndex = off, endIndex = off + len)
            upto += len
        }
    }

    /** Flushes buffered updates and returns the current unsigned 32-bit CRC checksum. */
    public fun getValue(): Long {
        flush()
        return delegate.value
    }

    /** Resets both buffered state and the underlying [Crc32]. */
    public fun reset() {
        upto = 0
        delegate.reset()
    }

    private fun flush() {
        if (upto > 0) {
            delegate.update(buffer, 0, upto)
            upto = 0
        }
    }

    public companion object {
        /** Default internal buffer size in bytes (`256`). */
        public const val DEFAULT_BUFFERSIZE: Int = 256
    }
}

/**
 * [ChecksumIndexInput] using [BufferedChecksum] over an arbitrary [IndexInput], matching Apache
 * Lucene's `org.apache.lucene.store.BufferedChecksumIndexInput`.
 */
public open class BufferedChecksumIndexInput(
    /** Underlying random-access input stream. */
    protected val main: IndexInput,
) : ChecksumIndexInput(main) {
    private val digest: BufferedChecksum = BufferedChecksum(Crc32())

    override val checksum: Long
        get() = digest.getValue()

    override fun readByte(): Byte {
        val b = main.readByte()
        digest.update(b.toInt() and 0xFF)
        return b
    }

    override fun readBytes(dest: ByteArray, offset: Int, length: Int) {
        main.readBytes(dest, offset, length)
        if (length > 0) {
            digest.update(dest, offset, length)
        }
    }

    override fun readShort(): Short {
        val v = main.readShort()
        val iv = v.toInt()
        digest.update(iv and 0xFF)
        digest.update((iv ushr 8) and 0xFF)
        return v
    }

    override fun readInt(): Int {
        val v = main.readInt()
        digest.update(v and 0xFF)
        digest.update((v ushr 8) and 0xFF)
        digest.update((v ushr 16) and 0xFF)
        digest.update((v ushr 24) and 0xFF)
        return v
    }

    override fun readLong(): Long {
        val v = main.readLong()
        for (shift in 0 until 64 step 8) {
            digest.update(((v ushr shift) and 0xFFL).toInt())
        }
        return v
    }

    override fun close() {
        main.close()
    }
}

/**
 * Forwarding wrapper around another [IndexInput], matching Apache Lucene's
 * `org.apache.lucene.store.FilterIndexInput`.
 */
public open class FilterIndexInput protected constructor(
    resourceDescription: String,
    /** Wrapped delegate [IndexInput]. */
    protected val `in`: IndexInput,
) : IndexInput(resourceDescription) {
    /** Returns the wrapped delegate [IndexInput]. */
    public fun getDelegate(): IndexInput = `in`

    override val length: Long get() = `in`.length

    override val filePointer: Long get() = `in`.filePointer

    override fun seek(pos: Long): Unit = `in`.seek(pos)

    override fun readByte(): Byte = `in`.readByte()

    override fun readBytes(dest: ByteArray, offset: Int, length: Int): Unit =
        `in`.readBytes(dest, offset, length)

    override fun clone(): IndexInput = FilterIndexInput(resourceDescription, `in`.clone())

    override fun slice(sliceDescription: String, offset: Long, length: Long): IndexInput =
        FilterIndexInput(sliceDescription, `in`.slice(sliceDescription, offset, length))

    override fun prefetch(offset: Long, length: Long): Unit = `in`.prefetch(offset, length)

    override fun updateIOContext(context: IOContext): Unit = `in`.updateIOContext(context)

    override fun isEfficientFor(context: IOContext): Boolean = `in`.isEfficientFor(context)

    override fun isLoaded(): Boolean? = `in`.isLoaded()

    override fun close(): Unit = `in`.close()

    public companion object {
        /** Unwraps nested [FilterIndexInput] wrappers to recover the innermost [IndexInput]. */
        public fun unwrap(input: IndexInput): IndexInput {
            var current = input
            while (current is FilterIndexInput) {
                current = current.`in`
            }
            return current
        }
    }
}

/**
 * Forwarding wrapper around another [IndexOutput], matching Apache Lucene's
 * `org.apache.lucene.store.FilterIndexOutput`.
 */
public open class FilterIndexOutput protected constructor(
    resourceDescription: String,
    name: String,
    /** Wrapped delegate [IndexOutput]. */
    protected val out: IndexOutput,
) : IndexOutput(resourceDescription, name) {
    /** Returns the wrapped delegate [IndexOutput]. */
    public fun getDelegate(): IndexOutput = out

    override val filePointer: Long get() = out.filePointer

    override val checksum: Long get() = out.checksum

    override fun writeByte(b: Byte): Unit = out.writeByte(b)

    override fun writeBytes(src: ByteArray, offset: Int, length: Int): Unit =
        out.writeBytes(src, offset, length)

    override fun close(): Unit = out.close()

    public companion object {
        /** Unwraps nested [FilterIndexOutput] wrappers to recover the innermost [IndexOutput]. */
        public fun unwrap(output: IndexOutput): IndexOutput {
            var current = output
            while (current is FilterIndexOutput) {
                current = current.out
            }
            return current
        }
    }
}

/**
 * Expandable chunked in-memory [DataOutput] avoiding huge contiguous reallocations, matching Apache
 * Lucene's `org.apache.lucene.store.ByteBuffersDataOutput`.
 */
public class ByteBuffersDataOutput(
    minBitsPerBlock: Int = DEFAULT_MIN_BITS_PER_BLOCK,
    maxBitsPerBlock: Int = DEFAULT_MAX_BITS_PER_BLOCK,
) : DataOutput(), Accountable {
    public constructor(expectedSize: Long) : this(
        computeBlockSizeBits(expectedSize),
        DEFAULT_MAX_BITS_PER_BLOCK,
    )

    private val minBits: Int = minBitsPerBlock
    private val maxBits: Int = maxBitsPerBlock
    private val blocks: ArrayList<ByteArray> = ArrayList()
    private val blockUsed: ArrayList<Int> = ArrayList()
    private var currentBlockIndex: Int = -1

    init {
        require(minBitsPerBlock in LIMIT_MIN_BITS_PER_BLOCK..LIMIT_MAX_BITS_PER_BLOCK) {
            "minBitsPerBlock out of bounds: $minBitsPerBlock"
        }
        require(maxBitsPerBlock in minBitsPerBlock..LIMIT_MAX_BITS_PER_BLOCK) {
            "maxBitsPerBlock out of bounds: $maxBitsPerBlock"
        }
        appendBlock()
    }

    private fun nextBlockSize(): Int {
        val shifts = blocks.size / MAX_BLOCKS_BEFORE_BLOCK_EXPANSION
        val bits = minOf(maxBits, minBits + shifts)
        return 1 shl bits
    }

    private fun appendBlock() {
        if (currentBlockIndex + 1 < blocks.size) {
            currentBlockIndex++
            blockUsed[currentBlockIndex] = 0
        } else {
            blocks.add(ByteArray(nextBlockSize()))
            blockUsed.add(0)
            currentBlockIndex = blocks.size - 1
        }
    }

    override fun writeByte(b: Byte) {
        if (blockUsed[currentBlockIndex] == blocks[currentBlockIndex].size) {
            appendBlock()
        }
        val blk = blocks[currentBlockIndex]
        val pos = blockUsed[currentBlockIndex]
        blk[pos] = b
        blockUsed[currentBlockIndex] = pos + 1
    }

    override fun writeBytes(src: ByteArray, offset: Int, length: Int) {
        var off = offset
        var rem = length
        while (rem > 0) {
            if (blockUsed[currentBlockIndex] == blocks[currentBlockIndex].size) {
                appendBlock()
            }
            val blk = blocks[currentBlockIndex]
            val pos = blockUsed[currentBlockIndex]
            val chunk = minOf(rem, blk.size - pos)
            src.copyInto(blk, destinationOffset = pos, startIndex = off, endIndex = off + chunk)
            blockUsed[currentBlockIndex] = pos + chunk
            off += chunk
            rem -= chunk
        }
    }

    /** Convenience overload writing `[offset, src.size)` from [src]. */
    public fun writeBytes(src: ByteArray, offset: Int) {
        writeBytes(src, offset, src.size - offset)
    }

    /** Writes all bytes of [src]. */
    public fun writeBytes(src: ByteArray) {
        writeBytes(src, 0, src.size)
    }

    /** Returns read-only immutable chunk copies trimmed to written byte counts. */
    public fun toBufferList(): List<ByteArray> =
        (0..currentBlockIndex).map { i ->
            val used = blockUsed[i]
            val blk = blocks[i]
            if (used == blk.size) blk.copyOf() else blk.copyOf(used)
        }

    /** Returns an independent [ByteBuffersDataInput] positioned at offset `0`. */
    public fun toDataInput(): ByteBuffersDataInput = ByteBuffersDataInput(toBufferList())

    /** Copies all written bytes into one contiguous [ByteArray]. */
    public fun toArrayCopy(): ByteArray {
        val total = size().toInt()
        val out = ByteArray(total)
        var off = 0
        for (i in 0..currentBlockIndex) {
            val used = blockUsed[i]
            if (used > 0) {
                blocks[i].copyInto(out, destinationOffset = off, startIndex = 0, endIndex = used)
                off += used
            }
        }
        return out
    }

    /** Copies [numBytes] bytes from [input] into this output. */
    override fun copyBytes(input: DataInput, numBytes: Long) {
        var remaining = numBytes
        val buf = ByteArray(minOf(numBytes, 4096L).toInt().coerceAtLeast(1))
        while (remaining > 0L) {
            val chunk = minOf(remaining, buf.size.toLong()).toInt()
            input.readBytes(buf, 0, chunk)
            writeBytes(buf, 0, chunk)
            remaining -= chunk
        }
    }

    /** Copies all accumulated bytes into [output]. */
    public fun copyTo(output: DataOutput) {
        for (i in 0..currentBlockIndex) {
            val used = blockUsed[i]
            if (used > 0) {
                output.writeBytes(blocks[i], 0, used)
            }
        }
    }

    /** Total number of bytes currently written. */
    public fun size(): Long {
        var total = 0L
        for (i in 0..currentBlockIndex) {
            total += blockUsed[i].toLong()
        }
        return total
    }

    override fun ramBytesUsed(): Long {
        var bytes = 64L
        for (blk in blocks) {
            bytes += blk.size.toLong() + 16L
        }
        return bytes
    }

    /** Resets write cursor to `0` while retaining allocated blocks for reuse. */
    public fun reset() {
        for (i in blockUsed.indices) {
            blockUsed[i] = 0
        }
        currentBlockIndex = 0
    }

    override fun toString(): String = "ByteBuffersDataOutput(size=${size()}, blocks=${currentBlockIndex + 1})"

    public companion object {
        /** Default minimum block power-of-two exponent (`10`, 1 KB). */
        public const val DEFAULT_MIN_BITS_PER_BLOCK: Int = 10

        /** Default maximum block power-of-two exponent (`26`, 64 MB). */
        public const val DEFAULT_MAX_BITS_PER_BLOCK: Int = 26

        /** Minimum supported block power-of-two exponent (`10`). */
        public const val LIMIT_MIN_BITS_PER_BLOCK: Int = 10

        /** Maximum supported block power-of-two exponent (`31`). */
        public const val LIMIT_MAX_BITS_PER_BLOCK: Int = 31

        internal const val MAX_BLOCKS_BEFORE_BLOCK_EXPANSION: Int = 100

        /** Creates a resettable [ByteBuffersDataOutput]. */
        public fun newResettableInstance(): ByteBuffersDataOutput = ByteBuffersDataOutput()

        private fun computeBlockSizeBits(expectedSize: Long): Int {
            var bits = DEFAULT_MIN_BITS_PER_BLOCK
            while (bits < DEFAULT_MAX_BITS_PER_BLOCK && (1L shl bits) < expectedSize) {
                bits++
            }
            return bits
        }
    }
}

/**
 * Position-addressable [DataInput] and [RandomAccessInput] reading across a sequence of byte array
 * chunks, matching Apache Lucene's `org.apache.lucene.store.ByteBuffersDataInput`.
 */
public class ByteBuffersDataInput private constructor(
    private val buffers: List<ByteArray>,
    private val baseOffset: Long,
    override val length: Long,
) : DataInput(), Accountable, RandomAccessInput {
    public constructor(buffers: List<ByteArray>) : this(
        buffers = buffers.filter { it.isNotEmpty() },
        baseOffset = 0L,
        length = buffers.sumOf { it.size.toLong() },
    )

    private val blockOffsets: LongArray = LongArray(this.buffers.size + 1).also { off ->
        var acc = 0L
        for (i in this.buffers.indices) {
            off[i] = acc
            acc += this.buffers[i].size.toLong()
        }
        off[this.buffers.size] = acc
    }

    private var pos: Long = 0L

    override fun ramBytesUsed(): Long =
        64L + buffers.sumOf { it.size.toLong() + 16L }

    /** Returns the current sequential read cursor position in `[0, length]`. */
    public fun position(): Long = pos

    /** Moves sequential cursor to [pos]. */
    public fun seek(pos: Long) {
        if (pos < 0L || pos > length) {
            throw EndOfFileException("Seek out of bounds: pos=$pos, length=$length")
        }
        this.pos = pos
    }

    override fun skipBytes(numBytes: Long) {
        if (numBytes < 0L || pos + numBytes > length) {
            throw EndOfFileException("Skip past EOF: pos=$pos, numBytes=$numBytes, length=$length")
        }
        pos += numBytes
    }

    override fun readByte(): Byte {
        if (pos >= length) {
            throw EndOfFileException("Read past EOF at pos=$pos, length=$length")
        }
        val b = readByte(pos)
        pos++
        return b
    }

    override fun readBytes(dest: ByteArray, offset: Int, length: Int) {
        if (length == 0) return
        if (pos + length > this.length) {
            throw EndOfFileException("Read past EOF: pos=$pos, len=$length, length=${this.length}")
        }
        readBytes(pos, dest, offset, length)
        pos += length
    }

    /** Reads [len] floats (little-endian IEEE 754) sequentially into [floats] at [offset]. */
    override fun readFloats(floats: FloatArray, offset: Int, len: Int) {
        for (i in 0 until len) {
            floats[offset + i] = Float.fromBits(readInt())
        }
    }

    /** Reads [len] little-endian longs sequentially into [longs] at [offset]. */
    override fun readLongs(longs: LongArray, offset: Int, len: Int) {
        for (i in 0 until len) {
            longs[offset + i] = readLong()
        }
    }

    override fun readByte(pos: Long): Byte {
        if (pos < 0L || pos >= length) {
            throw EndOfFileException("Random read past EOF: pos=$pos, length=$length")
        }
        val absPos = baseOffset + pos
        val blkIdx = findBlock(absPos)
        val inBlk = (absPos - blockOffsets[blkIdx]).toInt()
        return buffers[blkIdx][inBlk]
    }

    override fun readBytes(pos: Long, bytes: ByteArray, offset: Int, length: Int) {
        if (length == 0) return
        if (pos < 0L || pos + length > this.length) {
            throw EndOfFileException("Random read past EOF: pos=$pos, len=$length, length=${this.length}")
        }
        var absPos = baseOffset + pos
        var dstOff = offset
        var rem = length
        var blkIdx = findBlock(absPos)
        while (rem > 0) {
            val blk = buffers[blkIdx]
            val inBlk = (absPos - blockOffsets[blkIdx]).toInt()
            val chunk = minOf(rem, blk.size - inBlk)
            blk.copyInto(bytes, destinationOffset = dstOff, startIndex = inBlk, endIndex = inBlk + chunk)
            dstOff += chunk
            absPos += chunk.toLong()
            rem -= chunk
            blkIdx++
        }
    }

    /** Returns a bounded independent [ByteBuffersDataInput] view over `[offset, offset + len)`. */
    public fun slice(offset: Long, len: Long): ByteBuffersDataInput {
        require(offset >= 0L && len >= 0L && offset + len <= this.length) {
            "Slice out of bounds: offset=$offset, len=$len, length=${this.length}"
        }
        return ByteBuffersDataInput(buffers, baseOffset + offset, len)
    }

    override fun toString(): String = "ByteBuffersDataInput(length=$length, pos=$pos)"

    private fun findBlock(absPos: Long): Int {
        var lo = 0
        var hi = buffers.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val start = blockOffsets[mid]
            val end = blockOffsets[mid + 1]
            if (absPos < start) {
                hi = mid - 1
            } else if (absPos >= end) {
                lo = mid + 1
            } else {
                return mid
            }
        }
        throw EndOfFileException("Offset out of bounds: $absPos")
    }
}

/**
 * [IndexInput] backed by [ByteBuffersDataInput] supporting cloning, slicing, and [RandomAccessInput],
 * matching Apache Lucene's `org.apache.lucene.store.ByteBuffersIndexInput`.
 */
public class ByteBuffersIndexInput(
    private val input: ByteBuffersDataInput,
    resourceDescription: String,
    private val isClone: Boolean = false,
) : IndexInput(resourceDescription), RandomAccessInput {
    private var closed = false

    private fun ensureOpen() {
        if (closed) {
            throw AlreadyClosedException("Already closed: $this")
        }
    }

    override val length: Long
        get() {
            ensureOpen()
            return input.length
        }

    override val filePointer: Long
        get() {
            ensureOpen()
            return input.position()
        }

    override fun seek(pos: Long) {
        ensureOpen()
        input.seek(pos)
    }

    override fun readByte(): Byte {
        ensureOpen()
        return input.readByte()
    }

    override fun readBytes(dest: ByteArray, offset: Int, length: Int) {
        ensureOpen()
        input.readBytes(dest, offset, length)
    }

    override fun readByte(pos: Long): Byte {
        ensureOpen()
        return input.readByte(pos)
    }

    override fun readBytes(pos: Long, bytes: ByteArray, offset: Int, length: Int) {
        ensureOpen()
        input.readBytes(pos, bytes, offset, length)
    }

    override fun readShort(pos: Long): Short {
        ensureOpen()
        return input.readShort(pos)
    }

    override fun readInt(pos: Long): Int {
        ensureOpen()
        return input.readInt(pos)
    }

    override fun readLong(pos: Long): Long {
        ensureOpen()
        return input.readLong(pos)
    }

    override fun clone(): IndexInput {
        ensureOpen()
        val cloned = input.slice(0L, input.length)
        cloned.seek(input.position())
        return ByteBuffersIndexInput(cloned, resourceDescription, isClone = true)
    }

    override fun slice(sliceDescription: String, offset: Long, length: Long): IndexInput {
        ensureOpen()
        return ByteBuffersIndexInput(
            input.slice(offset, length),
            sliceDescription,
            isClone = true,
        )
    }

    /** Returns a bounded zero-seek [RandomAccessInput] slice over `[offset, offset + length)`. */
    override fun randomAccessSlice(offset: Long, length: Long): RandomAccessInput {
        ensureOpen()
        return input.slice(offset, length)
    }

    override fun prefetch(offset: Long, length: Long) {
        ensureOpen()
    }

    override fun isLoaded(): Boolean? {
        ensureOpen()
        return null
    }

    override fun close() {
        closed = true
    }
}

/**
 * [IndexOutput] backed by [ByteBuffersDataOutput] maintaining a running [Crc32] checksum, matching
 * Apache Lucene's `org.apache.lucene.store.ByteBuffersIndexOutput`.
 */
public class ByteBuffersIndexOutput(
    private val delegate: ByteBuffersDataOutput,
    resourceDescription: String,
    name: String,
    private val onClose: ((ByteBuffersDataOutput) -> Unit)? = null,
) : IndexOutput(resourceDescription, name) {
    private val crc = Crc32()
    private var closed = false

    private fun ensureOpen() {
        if (closed) {
            throw AlreadyClosedException("Already closed: $this")
        }
    }

    override val filePointer: Long
        get() {
            ensureOpen()
            return delegate.size()
        }

    override val checksum: Long
        get() {
            ensureOpen()
            return crc.value
        }

    override fun writeByte(b: Byte) {
        ensureOpen()
        delegate.writeByte(b)
        crc.update(b)
    }

    override fun writeBytes(src: ByteArray, offset: Int, length: Int) {
        ensureOpen()
        delegate.writeBytes(src, offset, length)
        if (length > 0) {
            crc.update(src, offset, length)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        onClose?.invoke(delegate)
    }
}

/**
 * Chunked in-memory [BaseDirectory] backed by [ByteBuffersDataInput]/[ByteBuffersDataOutput],
 * matching Apache Lucene's `org.apache.lucene.store.ByteBuffersDirectory`.
 */
public class ByteBuffersDirectory(
    lockFactory: LockFactory = SingleInstanceLockFactory(),
) : BaseDirectory(lockFactory) {
    private val files = LinkedHashMap<String, ByteBuffersDataInput>()
    private var tempCounter = 0L

    /** Returns `true` if [name] currently exists in this directory. */
    public fun fileExists(name: String): Boolean {
        ensureOpen()
        return files.containsKey(name)
    }

    override fun listAll(): List<String> {
        ensureOpen()
        return files.keys.sorted()
    }

    override fun fileLength(name: String): Long {
        ensureOpen()
        val data = files[name] ?: throw FileNotFoundStoreException("File not found: $name")
        return data.length
    }

    override fun deleteFile(name: String) {
        ensureOpen()
        if (files.remove(name) == null) {
            throw FileNotFoundStoreException("File not found: $name")
        }
    }

    override fun openInput(name: String): IndexInput {
        ensureOpen()
        val data = files[name] ?: throw FileNotFoundStoreException("File not found: $name")
        return ByteBuffersIndexInput(data.slice(0L, data.length), name)
    }

    override fun createOutput(name: String): IndexOutput {
        ensureOpen()
        if (files.containsKey(name)) {
            throw FileAlreadyExistsStoreException("File already exists: $name")
        }
        return ByteBuffersIndexOutput(
            ByteBuffersDataOutput(),
            "ByteBuffersIndexOutput($name)",
            name,
        ) { out ->
            files[name] = out.toDataInput()
        }
    }

    override fun createTempOutput(prefix: String, suffix: String): IndexOutput {
        ensureOpen()
        while (true) {
            val id = tempCounter++
            val candidate = if (suffix.isEmpty()) "${prefix}_$id.tmp" else "${prefix}_${suffix}_$id.tmp"
            if (!files.containsKey(candidate)) {
                return createOutput(candidate)
            }
        }
    }

    override fun rename(source: String, dest: String) {
        ensureOpen()
        val content = files.remove(source) ?: throw FileNotFoundStoreException("File not found: $source")
        files[dest] = content
    }

    override fun sync(names: Collection<String>) {
        ensureOpen()
    }

    override fun syncMetaData() {
        ensureOpen()
    }

    override fun close() {
        isOpen = false
        files.clear()
    }
}

/**
 * Pure-Kotlin sequential byte-stream [DataInput] adapter, matching Apache Lucene's
 * `org.apache.lucene.store.InputStreamDataInput`.
 */
public open class InputStreamDataInput(
    private val readChunk: (ByteArray, Int, Int) -> Int,
    private val onClose: () -> Unit = {},
) : DataInput(), AutoCloseable {
    /** Convenience constructor reading sequentially from in-memory [bytes]. */
    public constructor(bytes: ByteArray) : this(createByteArrayChunkReader(bytes))

    private companion object {
        private fun createByteArrayChunkReader(bytes: ByteArray): (ByteArray, Int, Int) -> Int {
            var pos = 0
            return { dest, off, len ->
                if (pos >= bytes.size) {
                    -1
                } else {
                    val n = minOf(len, bytes.size - pos)
                    bytes.copyInto(dest, destinationOffset = off, startIndex = pos, endIndex = pos + n)
                    pos += n
                    n
                }
            }
        }
    }

    private val singleByte = ByteArray(1)

    override fun readByte(): Byte {
        val n = readChunk(singleByte, 0, 1)
        if (n < 0) throw EndOfFileException("EOF")
        return singleByte[0]
    }

    override fun readBytes(dest: ByteArray, offset: Int, length: Int) {
        var off = offset
        var rem = length
        while (rem > 0) {
            val n = readChunk(dest, off, rem)
            if (n < 0) throw EndOfFileException("EOF")
            off += n
            rem -= n
        }
    }

    override fun close() {
        onClose()
    }
}

/**
 * Pure-Kotlin sequential byte-stream [DataOutput] adapter, matching Apache Lucene's
 * `org.apache.lucene.store.OutputStreamDataOutput`.
 */
public open class OutputStreamDataOutput(
    private val writeChunk: (ByteArray, Int, Int) -> Unit,
    private val onClose: () -> Unit = {},
) : DataOutput(), AutoCloseable {
    private val singleByte = ByteArray(1)

    override fun writeByte(b: Byte) {
        singleByte[0] = b
        writeChunk(singleByte, 0, 1)
    }

    override fun writeBytes(src: ByteArray, offset: Int, length: Int) {
        if (length > 0) {
            writeChunk(src, offset, length)
        }
    }

    override fun close() {
        onClose()
    }
}

/**
 * Buffered [IndexOutput] streaming writes into a sink callback while tracking running CRC-32,
 * matching Apache Lucene's `org.apache.lucene.store.OutputStreamIndexOutput`.
 */
public open class OutputStreamIndexOutput(
    resourceDescription: String,
    name: String,
    private val writeChunk: (ByteArray, Int, Int) -> Unit,
    bufferSize: Int = 8192,
    private val onClose: () -> Unit = {},
) : IndexOutput(resourceDescription, name) {
    private val buffer = ByteArray(bufferSize.coerceAtLeast(1))
    private var bufPos = 0
    private var bytesWritten = 0L
    private val crc = Crc32()
    private var closed = false

    override val filePointer: Long
        get() = bytesWritten + bufPos

    override val checksum: Long
        get() = crc.value

    override fun writeByte(b: Byte) {
        if (bufPos == buffer.size) {
            flushBuffer()
        }
        buffer[bufPos++] = b
        crc.update(b)
    }

    override fun writeBytes(src: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        crc.update(src, offset, length)
        if (length >= buffer.size - bufPos) {
            flushBuffer()
            if (length >= buffer.size) {
                writeChunk(src, offset, length)
                bytesWritten += length.toLong()
                return
            }
        }
        src.copyInto(buffer, destinationOffset = bufPos, startIndex = offset, endIndex = offset + length)
        bufPos += length
    }

    private fun flushBuffer() {
        if (bufPos > 0) {
            writeChunk(buffer, 0, bufPos)
            bytesWritten += bufPos.toLong()
            bufPos = 0
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            flushBuffer()
        } finally {
            onClose()
        }
    }
}

/**
 * Abstract byte-throughput rate limiter used for I/O throttling, matching Apache Lucene's
 * `org.apache.lucene.store.RateLimiter`.
 */
public abstract class RateLimiter {
    /** Updates target throughput limit in megabytes per second. */
    public abstract fun setMBPerSec(mbPerSec: Double)

    /** Returns the configured throughput limit in megabytes per second. */
    public abstract fun getMBPerSec(): Double

    /** Pauses caller as needed after consuming [bytes], returning sleep time in nanoseconds. */
    public abstract fun pause(bytes: Long): Long

    /** Returns byte threshold interval between [pause] checks. */
    public abstract fun getMinPauseCheckBytes(): Long

    /** Simple token/time-budget [RateLimiter] implementation suitable for pure KMP environments. */
    public class SimpleRateLimiter(
        mbPerSec: Double,
        private val nanoTime: () -> Long = { 0L },
        private val sleepNanos: (Long) -> Unit = {},
    ) : RateLimiter() {
        private var mbPerSecLimit: Double = mbPerSec
        private var minPauseCheckBytes: Long = computeMinPauseCheckBytes(mbPerSec)
        private var lastNs: Long = nanoTime()

        init {
            setMBPerSec(mbPerSec)
        }

        override fun setMBPerSec(mbPerSec: Double) {
            require(mbPerSec > 0.0) { "mbPerSec must be positive, got $mbPerSec" }
            mbPerSecLimit = mbPerSec
            minPauseCheckBytes = computeMinPauseCheckBytes(mbPerSec)
        }

        override fun getMBPerSec(): Double = mbPerSecLimit

        override fun getMinPauseCheckBytes(): Long = minPauseCheckBytes

        override fun pause(bytes: Long): Long {
            if (bytes <= 0L) return 0L
            val now = nanoTime()
            val targetNs = lastNs + ((bytes.toDouble() / (mbPerSecLimit * 1024.0 * 1024.0)) * 1_000_000_000.0).toLong()
            val pauseNs = targetNs - now
            return if (pauseNs > 0L) {
                sleepNanos(pauseNs)
                lastNs = now + pauseNs
                pauseNs
            } else {
                lastNs = now
                0L
            }
        }

        private fun computeMinPauseCheckBytes(mb: Double): Long {
            val bytesPerSec = mb * 1024.0 * 1024.0
            return (bytesPerSec * 0.025).toLong().coerceAtLeast(1L)
        }
    }
}

/**
 * [FilterIndexOutput] throttling sequential writes via a [RateLimiter], matching Apache Lucene's
 * `org.apache.lucene.store.RateLimitedIndexOutput`.
 */
public class RateLimitedIndexOutput(
    private val rateLimiter: RateLimiter,
    delegate: IndexOutput,
) : FilterIndexOutput("RateLimitedIndexOutput($delegate)", delegate.name, delegate) {
    private var bytesSinceLastPause: Long = 0L
    private var currentMinPauseCheckBytes: Long = rateLimiter.getMinPauseCheckBytes()

    override fun writeByte(b: Byte) {
        bytesSinceLastPause++
        checkRate()
        out.writeByte(b)
    }

    override fun writeBytes(src: ByteArray, offset: Int, length: Int) {
        bytesSinceLastPause += length.toLong()
        checkRate()
        out.writeBytes(src, offset, length)
    }

    private fun checkRate() {
        if (bytesSinceLastPause >= currentMinPauseCheckBytes) {
            rateLimiter.pause(bytesSinceLastPause)
            bytesSinceLastPause = 0L
            currentMinPauseCheckBytes = rateLimiter.getMinPauseCheckBytes()
        }
    }
}
